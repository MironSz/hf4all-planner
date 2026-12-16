package com.hf4all.game.bot;

import com.hf4all.game.bot.goals.ClaimTourGoal;
import com.hf4all.game.bot.goals.ColonistUse;
import com.hf4all.game.bot.goals.DirtsideBernalGoal;
import com.hf4all.game.bot.goals.FactoryNetworkGoal;
import com.hf4all.game.bot.goals.GoodRocketGoal;
import com.hf4all.game.bot.goals.Goals;
import com.hf4all.game.bot.goals.GwRocketGoal;
import com.hf4all.game.bot.goals.RocketKit;
import com.hf4all.game.bot.goals.SaturnFactoriesGoal;
import com.hf4all.game.bot.goals.leaf.ColonyLeaf;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.CardStats;
import com.hf4all.game.engine.Colonists;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.Elevators;
import com.hf4all.game.engine.FreighterStack;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Futures;
import com.hf4all.game.engine.Isobank;
import com.hf4all.game.engine.Isotope;
import com.hf4all.game.engine.Movement;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.Politics;
import com.hf4all.game.engine.Promotion;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.SimHooks;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import com.hf4all.game.model.StateCopy;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Queue;
import java.util.Set;

/**
 * Layer-2 candidate mission generator.
 * Runs milestone-gated {@link Importances#propagate} ONCE per node (reusing one persistent {@link GoalContext}
 * across turns), accumulates synergy scores across goal/leaf proposals, and adds active Layer-2 tactical
 * generators for Freighter shuttle logistics, multi-card boost bundles, Elevators, Futures, Colonies, Homesteading,
 * and safe economic fallbacks.
 */
public final class MissionGenerator {

    private static final Set<String> HEAVY_DEPTH_SKIP = Set.of(
            FactoryNetworkGoal.ID, ClaimTourGoal.ID, DirtsideBernalGoal.ID, SaturnFactoriesGoal.ID);

    /** Candidate macro-action together with its DAG / tactical priority weight. */
    public record Proposal(MacroAction action, double guidance) {}

    private static final class ScoredAcc {
        final MacroAction action;
        double score;
        boolean dag;

        ScoredAcc(MacroAction action, double score, boolean dag) {
            this.action = action;
            this.score = score;
            this.dag = dag;
        }
    }

    private record RootProposal(MacroAction action, double score, boolean isFlight, String stackKey, String rootNode) {}

    private final BotParams params;
    private final RoutePlanner routes;
    private final ContractEvaluator evaluator;
    private final GoalRegistry registry;
    private final List<Goal> goals;
    private final List<Goal> helpers;
    private final BoostGraph graph;
    private final GoalContext ctx;
    private List<RootProposal> lastRootProposals = List.of();
    private int cardValYear = -1;
    private final Map<String, Double> cardValCache = new HashMap<>();

    public MissionGenerator(BotParams params, RoutePlanner routes, ContractEvaluator evaluator, DecisionLog log) {
        this.params = params;
        this.routes = routes;
        this.evaluator = evaluator;
        this.registry = new GoalRegistry(params.dag.instanceTtlTurns);
        Goals.registerFactories(this.registry, params);
        this.goals = Goals.standard(params);
        this.helpers = List.of(new GoodRocketGoal(params));
        this.graph = BoostGraph.of(goals, registry.factories());
        this.ctx = new GoalContext(null, params, new Currency(params), routes, evaluator, log);
        bindContext(goals);
    }

    /** Called at the start of a real Turn for {@code me} to maintain TTLs and turn memos. */
    public void startRealTurn(GameState g, int me) {
        String key = g.year + ":" + g.turnNo + ":" + me;
        registry.startTurn(key);
        ctx.memo().clear();
        cardValYear = g.year;
        cardValCache.clear();
        lastRootProposals = List.of();
        MilestoneManager.Snapshot ms = MilestoneManager.evaluate(g, me);
        bindContext(goals);
        for (Goal goal : goals) {
            if (!ms.allowGoal(goal.id())) continue;
            if (FactoryNetworkGoal.ID.equals(goal.id()) && !ms.homeBernal()) continue;
            goal.realTurn(g, me);
        }
    }

    /** Generates up to {@code maxCandidates} macro-actions plus trailing {@link MacroAction#NOTHING}. */
    public List<MacroAction> propose(GameState g, int me, int turnDepth, int step, int maxCandidates) {
        List<Proposal> scored = proposeScored(g, me, turnDepth, step, maxCandidates);
        List<MacroAction> out = new ArrayList<>(scored.size());
        for (Proposal p : scored) out.add(p.action());
        return out;
    }

    /** Generates up to {@code maxCandidates} scored proposals plus trailing {@link MacroAction#NOTHING}. */
    public List<Proposal> proposeScored(GameState g, int me, int turnDepth, int step, int maxCandidates) {
        MilestoneManager.Snapshot ms = MilestoneManager.evaluate(g, me);
        Map<String, ScoredAcc> acc = new LinkedHashMap<>();

        if (turnDepth == 0 && step == 0) {
            List<Goal> active = new ArrayList<>();
            for (Goal goal : goals) {
                if (!ms.allowGoal(goal.id())) continue;
                if (goal.active(g, me)) active.add(goal);
            }

            bindContext(active);
            Importances imps = Importances.propagate(g, me, active, null, 0.0, graph, registry, params.dag, ctx);

            // Pre-warm cardValCache while ctx.memo() is hot so beam rollouts never invoke Pathfinder via cardValue().
            Player rootPlayer = g.players.get(me);
            for (String id : rootPlayer.hand) cardValCache.put(id, computeCardValue(g, me, id));
            for (String deck : StateOps.patentDecks(g)) {
                List<String> cards = g.decks.get(deck);
                if (cards != null && !cards.isEmpty()) cardValCache.put(cards.get(0), computeCardValue(g, me, cards.get(0)));
            }

            for (Goal goal : imps.goals()) {
                double imp = imps.values().getOrDefault(goal.id(), 0.0);
                if (imp <= 0.0) continue;
                List<MacroAction> mine = goal.propose(g, me, ctx);
                if (mine == null || mine.isEmpty()) continue;
                int lim = Math.min(mine.size(), params.goals.maxProposals);
                for (int i = 0; i < lim; i++) {
                    MacroAction a = mine.get(i);
                    if (a == null || a.isNothing()) continue;
                    String lbl = a.label();
                    boolean isWriteOff = lbl != null && (lbl.contains("write-off") || lbl.contains("Suicide")
                            || lbl.contains("decommission") || lbl.contains("swapRocket"));
                    if (isWriteOff) {
                        if ((lbl.contains("stanford") && DirtsideBernalGoal.atAnchorage(g, me, BernalStack.STANFORD, params))
                                || (lbl.contains("kalpana") && DirtsideBernalGoal.atAnchorage(g, me, BernalStack.KALPANA, params))) {
                            continue;
                        }
                        if (!lbl.contains("stanford") && !lbl.contains("kalpana") && rootPlayer.stacks.rocket != null) {
                            String rNode = StateOps.stackNode(rootPlayer, "rocket");
                            Site rSite = rNode == null ? null : g.sites.get(rNode);
                            boolean onOwnFactory = rSite != null && rSite.factory && rSite.claim != null && rSite.claim == me;
                            if (onOwnFactory || FuelPump.hasGw(rootPlayer.stacks.rocket)) continue;
                        }
                    }
                    boolean isRefuel = lbl != null && lbl.startsWith("refuel ");
                    if (isRefuel && rootPlayer.stacks.rocket != null) {
                        Stack r = rootPlayer.stacks.rocket;
                        int rSteps = r.fuel == null ? 0 : FuelTrack.fuelSteps(r.fuel);
                        boolean rHasGw = FuelPump.hasGw(r);
                        if (rHasGw && !lbl.contains("isotope")
                                && (GwRocketGoal.operational(g, me) || (r.fuel != null && "isotope".equals(r.fuel.grade)))) {
                            continue;
                        }
                        if (!rHasGw && rSteps >= 12) continue;
                    }
                    boolean isFlight = a.source() instanceof FlightLeaf
                            || (a.evidence() != null && a.evidence().containsKey(GoalPlanner.EV_FLIGHT_TO));
                    boolean isSellOrDiscard = lbl != null && (lbl.startsWith("sell ") || lbl.contains("sell ") || lbl.startsWith("discard "));
                    if (isSellOrDiscard && isStrategicHandSaleBlocked(g, me, rootPlayer, ms, lbl)) {
                        continue;
                    }
                    double w;
                    if ("fundraise".equals(lbl) || isWriteOff) {
                        w = 0.0;
                    } else if (isFlight) {
                        w = 1.60 + 2.80 * imp;
                    } else if (isRefuel && !lbl.contains("isotope")) {
                        w = 0.25 * imp;
                    } else if (isSellOrDiscard) {
                        w = 0.15 * imp;
                    } else {
                        w = 0.80 + 2.20 * imp;
                    }
                    mergeProposal(acc, a, w, true);
                }
            }
            List<RootProposal> rootList = new ArrayList<>(acc.size());
            for (ScoredAcc sa : acc.values()) {
                MacroAction a = sa.action;
                boolean isFlight = a.source() instanceof FlightLeaf
                        || (a.evidence() != null && a.evidence().containsKey(GoalPlanner.EV_FLIGHT_TO));
                String stackKey = a.evidence() != null && a.evidence().get(GoalPlanner.EV_FLIGHT_STACK) instanceof String s
                        ? s : "rocket";
                String rootNode = isFlight ? StateOps.stackNode(rootPlayer, stackKey) : null;
                rootList.add(new RootProposal(a, sa.score, isFlight, stackKey, rootNode));
            }
            rootList.sort(Comparator.comparingDouble(RootProposal::score).reversed());
            lastRootProposals = rootList;
        } else {
            double discount = turnDepth > 0 ? 0.85 : 1.0;
            Player curPlayer = g.players.get(me);
            for (RootProposal rp : lastRootProposals) {
                if (rp.isFlight()) {
                    // Never re-offer FlightLeaf in turn 2 (its stored route started in turn 0 and would invoke Pathfinder).
                    if (turnDepth > 0) continue;
                    if (step > 0 && (!Objects.equals(StateOps.stackNode(curPlayer, rp.stackKey()), rp.rootNode())
                            || StateOps.hasMoved(g, rp.stackKey()))) {
                        continue;
                    }
                }
                if (rp.action().invalid(g, me) == null) {
                    mergeProposal(acc, rp.action(), rp.score() * discount, true);
                }
            }
        }

        if (g.current == me && g.move == null && g.pending == null) {
            addLocalFastOps(g, me, ms, acc);
            addFreighterLogistics(g, me, ms, acc);
            if (g.turn.op == null) addBundledBoost(g, me, ms, acc);
            addTacticalActions(g, me, ms, acc);
            if (g.turn.op == null) addSafeFallbacks(g, me, ms, acc);
        }

        // Reserve up to 5 dedicated slots for top DAG leaf proposals so local fallbacks cannot crowd them out.
        List<ScoredAcc> dagRanked = new ArrayList<>();
        List<ScoredAcc> allRanked = new ArrayList<>(acc.values());
        for (ScoredAcc s : allRanked) {
            if (s.dag) dagRanked.add(s);
        }
        dagRanked.sort(Comparator.comparingDouble((ScoredAcc s) -> s.score).reversed());
        allRanked.sort(Comparator.comparingDouble((ScoredAcc s) -> s.score).reversed());

        List<ScoredAcc> chosen = new ArrayList<>(maxCandidates);
        Set<String> seenLabels = new HashSet<>();
        int dagReserve = Math.min(Math.min(5, maxCandidates), dagRanked.size());
        for (int i = 0; i < dagReserve; i++) {
            ScoredAcc s = dagRanked.get(i);
            String key = proposalKey(s.action);
            if (seenLabels.add(key)) chosen.add(s);
        }
        for (ScoredAcc s : allRanked) {
            if (chosen.size() >= maxCandidates) break;
            String key = proposalKey(s.action);
            if (seenLabels.add(key)) chosen.add(s);
        }
        chosen.sort(Comparator.comparingDouble((ScoredAcc s) -> s.score).reversed());

        List<Proposal> out = new ArrayList<>(chosen.size() + 1);
        for (ScoredAcc s : chosen) {
            double gVal = "fundraise".equals(s.action.label()) ? 0.0 : s.score;
            out.add(new Proposal(s.action, gVal));
        }
        out.add(new Proposal(MacroAction.NOTHING, 0.0));
        return out;
    }

    /** Heuristic value of keeping {@code cardId} (zero Pathfinder during simulations). */
    public double cardValue(GameState g, int me, String cardId) {
        if (g.sim != null) {
            Double cached = cardValCache.get(cardId);
            if (cached != null) return cached;
            return adjustedCardValue(g, me, cardId, 0.0);
        }
        if (g.year != cardValYear) {
            cardValYear = g.year;
            cardValCache.clear();
        }
        Double cached = cardValCache.get(cardId);
        if (cached != null) return cached;
        double v = adjustedCardValue(g, me, cardId, computeCardValue(g, me, cardId));
        cardValCache.put(cardId, v);
        return v;
    }

    private double adjustedCardValue(GameState g, int me, String cardId, double base) {
        Player p = g.players.get(me);
        String deck = GameData.get().cards.deckOf(cardId);
        if ("bernal".equals(deck)) {
            int owned = countOwnedDeck(p, "bernal");
            if ((!BernalStack.hasHome(p) && owned >= 1) || owned >= 2) return 0.0;
            if (!BernalStack.freeFigures(p).isEmpty() && Currency.yearsLeft(g) > 12) return Math.max(base, 1.0);
            return base;
        }
        if ("gw".equals(deck)) {
            if (hasCardInDeck(p, "gw")) return base;
            if (Currency.yearsLeft(g) > 12) return Math.max(base, 1.5);
            return base;
        }
        if ("freighter".equals(deck) && Currency.yearsLeft(g) > 12 && !hasCardInDeck(p, "freighter")) {
            return Math.max(base, 1.5);
        }
        return base;
    }

    private static int countOwnedDeck(Player p, String deck) {
        int c = 0;
        for (String id : p.hand) if (deck.equals(GameData.get().cards.deckOf(id))) c++;
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null) continue;
            for (CardInst ci : s.cards) if (ci.crew == null && deck.equals(GameData.get().cards.deckOf(ci.id))) c++;
        }
        return c;
    }

    private static boolean isStrategicHandSaleBlocked(GameState g, int me, Player p, MilestoneManager.Snapshot ms, String lbl) {
        if (Currency.yearsLeft(g) <= 10) return false;
        boolean needGw = !hasGwInSpace(p);
        boolean needFreighter = p.stacks.freighter == null;
        boolean needSecondBernal = ms.allowDirtsideBernal() && !BernalStack.freeFigures(p).isEmpty();
        for (String id : p.hand) {
            if (Contracts.isContract(id)) continue;
            String deck = GameData.get().cards.deckOf(id);
            if (!("gw".equals(deck) || "freighter".equals(deck) || "bernal".equals(deck))) continue;
            String frontName = GameData.get().cards.def(id).front().name;
            if (frontName == null || !lbl.contains(frontName)) continue;
            if ("gw".equals(deck) && needGw) return true;
            if ("freighter".equals(deck) && needFreighter) return true;
            if ("bernal".equals(deck) && needSecondBernal) {
                CardDb.CardDef def = GameData.get().cards.def(id);
                if (def != null && def.w != null && hasDirtsideAnchorage(g, me, def.w.dome)) return true;
            }
        }
        return false;
    }

    private static boolean hasGwInSpace(Player p) {
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null) continue;
            for (CardInst ci : s.cards) if (Isotope.isGw(ci)) return true;
        }
        return false;
    }

    private double computeCardValue(GameState g, int me, String cardId) {
        double v = 0.0;
        for (Goal goal : goals) v = Math.max(v, goal.cardValue(g, me, cardId));
        for (Goal h : helpers) v = Math.max(v, h.cardValue(g, me, cardId));
        return v;
    }

    /** Advisor view backed by this generator for {@link OutOfTurn}. */
    public OutOfTurn.Advisor advisor(int seat) {
        return new OutOfTurn.Advisor() {
            @Override public boolean wantsCard(GameState g, String cardId, String deck) {
                return MissionGenerator.this.cardValue(g, seat, cardId) > 0.0;
            }
            @Override public String wantedIdeology(GameState g) {
                return Politics.factionIdeology(g.players.get(seat));
            }
            @Override public double cardValue(GameState g, String cardId) {
                return MissionGenerator.this.cardValue(g, seat, cardId);
            }
            @Override public boolean timepieceBusy(GameState g, int s) {
                return g.contracts != null && g.players.get(s).contract != null;
            }
            @Override public ContractEvaluator.Eval contractEval(GameState g, String cardId, String side, int maxYears) {
                return evaluator.evaluate(g, seat, cardId, side, maxYears, 0, 0);
            }
        };
    }

    private void bindContext(List<Goal> listed) {
        List<Goal> known = new ArrayList<>(listed);
        for (Goal h : helpers) {
            if (listed.stream().noneMatch(x -> x.name().equals(h.name()))) known.add(h);
        }
        ctx.setGoals(known);
        for (Goal g : known) g.begin(ctx);
    }

    private static String proposalKey(MacroAction a) {
        return a.label() == null ? Integer.toHexString(System.identityHashCode(a)) : a.label();
    }

    private static void mergeProposal(Map<String, ScoredAcc> acc, MacroAction a, double score) {
        mergeProposal(acc, a, score, false);
    }

    private static void mergeProposal(Map<String, ScoredAcc> acc, MacroAction a, double score, boolean dag) {
        String key = proposalKey(a);
        ScoredAcc prev = acc.get(key);
        if (prev == null) acc.put(key, new ScoredAcc(a, score, dag));
        else {
            prev.score += score;
            if (dag) prev.dag = true;
        }
    }

    /* ---------------------------------------------------------------- Layer-2 Zero-Pathfinder Local Fast Ops */

    private void addLocalFastOps(GameState g, int me, MilestoneManager.Snapshot ms, Map<String, ScoredAcc> acc) {
        Player p = g.players.get(me);

        // Industrialize claimed Site (including free Industrialist action)
        List<Operations.IndustrializeOpt> indOpts = Operations.industrializeOptions(g);
        for (int i = 0; i < indOpts.size(); i++) {
            Operations.IndustrializeOpt o = indOpts.get(i);
            boolean free = Boolean.TRUE.equals(o.free);
            if (g.turn.op != null && !free) continue;
            if (o.refs.isEmpty() || (o.robos.isEmpty() && o.arcology.isEmpty())) continue;
            Integer roboIdx = o.robos.isEmpty() ? null : o.robos.get(0);
            int refIdx = o.robos.isEmpty() ? o.arcology.get(0) : o.refs.get(0);
            String label = "industrialize " + GameData.get().map.name(o.node);
            mergeProposal(acc, MacroAction.of(label, null, Cmd.of("ops.industrialize", i, roboIdx, refIdx).labeled(label)),
                    free ? 1.25 : 0.95);
        }

        // Promote eligible cards on our own Colony / Lab (prioritize Lab Bernal, operational TW, and Colonists)
        if (StateOps.hasModule(g, "m1") || StateOps.hasModule(g, "m2")) {
            List<Promotion.Opt> promoOpts = Promotion.options(g);
            for (int i = 0; i < promoOpts.size(); i++) {
                Promotion.Opt o = promoOpts.get(i);
                if (o.owner != null || o.block != null) continue;
                boolean free = StateOps.hasModule(g, "m2") && Colonists.freeUnused(g, p, o.node, "prospector") != null;
                if (g.turn.op != null && !free) continue;
                Stack st = p.stacks.get(o.key);
                if (st == null || o.idx < 0 || o.idx >= st.cards.size()) continue;
                CardInst ci = st.cards.get(o.idx);
                if (Isotope.isGw(ci) && Currency.yearsLeft(g) > 4) {
                    List<CardInst> tw = new ArrayList<>(st.cards);
                    tw.set(o.idx, CardInst.patent(ci.id, "p", ci.uid));
                    if (GwRocketGoal.lack(tw, GameData.get().map.zoneOf(o.node)) > 0) continue;
                }
                double w;
                if (Isotope.isGw(ci)) w = 1.30;
                else if (BernalStack.isBernalCard(ci)) w = 1.25;
                else if (Colonists.isColonist(ci)) w = 1.08;
                else w = 0.95;
                if (free) w += 0.15;
                String label = "promote " + GameData.get().cards.def(ci.id).front().name + " at " + GameData.get().map.name(o.node);
                mergeProposal(acc, MacroAction.of(label, null, Cmd.of("ops.promote", i, null, free).labeled(label)), w);
            }
        }

        // Build matching 2nd Bernal at Home Bernal (free action)
        if (StateOps.hasModule(g, "m2") && ms.homeBernal() && ms.firstFactory()
                && !BernalStack.freeFigures(p).isEmpty() && p.aquas >= BernalStack.BUILD_COST) {
            int buildIdx = -1;
            for (int i = 0; i < p.hand.size(); i++) {
                String id = p.hand.get(i);
                if (Contracts.isContract(id) || !"bernal".equals(GameData.get().cards.deckOf(id))) continue;
                CardDb.CardDef def = GameData.get().cards.def(id);
                if (def != null && def.w != null && hasDirtsideAnchorage(g, me, def.w.dome)) {
                    buildIdx = i;
                    break;
                }
            }
            if (buildIdx >= 0) {
                String fig = BernalStack.freeFigures(p).get(0);
                String name = GameData.get().cards.def(p.hand.get(buildIdx)).front().name;
                String label = "build " + name + " at home bernal";
                mergeProposal(acc, MacroAction.of(label, null, Cmd.of("actions.buildBernal", buildIdx, fig).labeled(label)), 1.05);
            }
        }

        // Anchor Bernal (including free Industrialist action and Epic Hazard Home Orbits like GEO Elevator / Lofstrom Loop)
        if (StateOps.hasModule(g, "m2")) {
            boolean push = StateOps.hasPowersat(g, p);
            for (String bk : BernalStack.KEYS) {
                BernalStack.AnchorOpt opt = BernalStack.anchorOpt(g, p, bk, false);
                if (opt != null && opt.ok) {
                    boolean free = Colonists.freeUnused(g, p, opt.node, "industrialist") != null;
                    if (g.turn.op != null && !free) continue;
                    boolean finao = false;
                    if (opt.epicHazard) {
                        EpicHazards.Choice ch = EpicHazards.choose(g, me, 0);
                        if (ch == EpicHazards.Choice.WAIT) continue;
                        finao = ch == EpicHazards.Choice.PAY;
                    }
                    String label = "anchor " + bk + " at " + GameData.get().map.name(opt.node);
                    double w = (opt.home ? 1.25 : 1.15) + (free ? 0.15 : 0.0);
                    mergeProposal(acc, MacroAction.of(label, null, Cmd.of("ops.anchor", bk, Map.of("push", push), free, finao).labeled(label)), w);
                }
            }
        }

        // Load a Colonist from Home Bernal onto Rocket at Bank (free action) so Colonists ride on missions
        if (StateOps.hasModule(g, "m2") && ms.homeBernal() && p.stacks.rocket != null) {
            String homeKey = BernalStack.homeKey(p);
            String homeNode = BernalStack.homeNode(p);
            Stack homeStack = homeKey == null ? null : p.stacks.get(homeKey);
            if (homeStack != null && homeNode != null && homeNode.equals(p.stacks.rocket.node)
                    && StateOps.cargoMass(p, "rocket") <= 10) {
                boolean rocketHasColonist = p.stacks.rocket.cards.stream().anyMatch(Colonists::isColonist);
                if (!rocketHasColonist) {
                    int bestColIdx = -1;
                    int bestProfRank = -1;
                    for (int i = 0; i < homeStack.cards.size(); i++) {
                        CardInst c = homeStack.cards.get(i);
                        if (!Colonists.isColonist(c)) continue;
                        String prof = Cards.stats(c).profession;
                        int rank = switch (prof == null ? "" : prof) {
                            case "prospector" -> 4;
                            case "industrialist" -> 3;
                            case "engineer" -> 2;
                            case "miner" -> 1;
                            default -> 0;
                        };
                        if (rank > bestProfRank) {
                            bestProfRank = rank;
                            bestColIdx = i;
                        }
                    }
                    if (bestColIdx >= 0) {
                        String colName = Cards.stats(homeStack.cards.get(bestColIdx)).name;
                        String label = "board Colonist " + colName + " onto rocket";
                        mergeProposal(acc, MacroAction.of(label, null,
                                Cmd.of("actions.transfer", homeKey, "rocket", List.of(bestColIdx), 0, 0).labeled(label)), 0.85);
                    }
                }
            }
        }

        // Load unanchored 2nd Bernal (and its supports) from Home Bernal onto Rocket at Bank (free action)
        if (StateOps.hasModule(g, "m2") && ms.homeBernal() && ms.firstFactory() && p.stacks.rocket != null) {
            String homeKey = BernalStack.homeKey(p);
            String homeNode = BernalStack.homeNode(p);
            if (homeNode != null && homeNode.equals(p.stacks.rocket.node)
                    && BernalStack.indexOfCard(p.stacks.rocket.cards) < 0) {
                for (String bk : BernalStack.KEYS) {
                    if (bk.equals(homeKey)) continue;
                    Stack bs = p.stacks.get(bk);
                    if (bs == null || BernalStack.isAnchored(bs) || !homeNode.equals(bs.node)) continue;
                    int bi = BernalStack.indexOfCard(bs.cards);
                    if (bi < 0) continue;
                    List<Integer> cargo = new ArrayList<>();
                    cargo.add(bi);
                    for (int i = 0; i < bs.cards.size() && cargo.size() < 4; i++) {
                        if (i == bi || bs.cards.get(i).crew != null) continue;
                        cargo.add(i);
                    }
                    String label = "load 2nd Bernal " + bk + " onto rocket";
                    mergeProposal(acc, MacroAction.of(label, null,
                            Cmd.of("actions.transfer", bk, "rocket", cargo, 0, 0).labeled(label)), 1.10);
                    break;
                }
            }
        }

        // Unload 2nd Bernal from Rocket into free Bernal figure at valid Dirtside anchorage (free action)
        if (StateOps.hasModule(g, "m2") && ms.homeBernal() && ms.firstFactory()
                && p.stacks.rocket != null && !BernalStack.freeFigures(p).isEmpty()) {
            Stack rocket = p.stacks.rocket;
            int bi = BernalStack.indexOfCard(rocket.cards);
            if (bi >= 0) {
                CardDb.Dome bDome = Cards.stats(rocket.cards.get(bi)).dome;
                if (isNodeValidDirtsideAnchorage(g, me, rocket.node, bDome)) {
                    String freeFig = BernalStack.freeFigures(p).get(0);
                    List<Integer> unload = selectBernalUnloadIndices(g, p, rocket, bi);
                    String label = "unload 2nd Bernal to " + freeFig + " at " + GameData.get().map.name(rocket.node);
                    mergeProposal(acc, MacroAction.of(label, null,
                            Cmd.of("actions.transfer", "rocket", freeFig, unload, 0, 0).labeled(label)), 1.25);
                }
            }
        }

        if (g.turn.op != null) return;

        // ET-produce Black-Side equipment at own Factories (using colocated Engineers; skip duplicate card IDs)
        if (StateOps.hasModule(g, "m1")) {
            Set<String> spaceCids = ownedSpaceCardIds(p);
            String rocketNode = StateOps.stackNode(p, "rocket");
            boolean rocketHasUnopGw = p.stacks.rocket != null && FuelPump.hasGw(p.stacks.rocket) && !GwRocketGoal.operational(g, me);
            for (Operations.EtOpt o : Operations.etOptions(g)) {
                if (o.owner != null || o.cards.isEmpty()) continue;
                boolean rocketHere = p.stacks.rocket != null && o.node.equals(rocketNode);
                List<Operations.EtCard> ranked = new ArrayList<>();
                for (Operations.EtCard ec : o.cards) {
                    String deck = GameData.get().cards.deckOf(ec.cid);
                    if (deck == null || "colonist".equals(deck) || "spaceborn".equals(deck) || "m4robot".equals(deck)) continue;
                    boolean neededForUnopGw = rocketHere && rocketHasUnopGw
                            && ("generator".equals(deck) || "reactor".equals(deck) || "radiator".equals(deck));
                    if (spaceCids.contains(ec.cid) && !neededForUnopGw) continue;
                    ranked.add(ec);
                }
                if (ranked.isEmpty()) continue;
                ranked.sort((a, b) -> Double.compare(etWeight(b.cid, rocketHere), etWeight(a.cid, rocketHere)));
                Operations.EtCard bestCard = ranked.get(0);
                double bestScore = etWeight(bestCard.cid, rocketHere);
                String bestDeck = GameData.get().cards.deckOf(bestCard.cid);
                boolean intoRocket = rocketHere && ("gw".equals(bestDeck) || "freighter".equals(bestDeck)
                        || "thruster".equals(bestDeck) || "robonaut".equals(bestDeck) || "refinery".equals(bestDeck)
                        || "generator".equals(bestDeck) || "reactor".equals(bestDeck) || "radiator".equals(bestDeck));
                String into = "freighter".equals(bestDeck) && p.stacks.freighter == null
                        ? FreighterStack.KEY
                        : (intoRocket ? "rocket" : "new");
                if ("new".equals(into) && p.stacks.out1 != null && p.stacks.out2 != null) continue;

                List<Integer> extra = new ArrayList<>();
                int eng = StateOps.hasModule(g, "m2") ? ColonistUse.engineersAt(g, me, o.node) : 0;
                for (int ei = 1; ei < ranked.size() && extra.size() < eng; ei++) {
                    Operations.EtCard ec = ranked.get(ei);
                    if (ec.i != bestCard.i && !extra.contains(ec.i)) extra.add(ec.i);
                }

                String cardName = GameData.get().cards.def(bestCard.cid).front().name;
                String label = "ET-produce " + cardName + (extra.isEmpty() ? "" : " +" + extra.size() + " eng") + " at " + GameData.get().map.name(o.node);
                mergeProposal(acc, MacroAction.of(label, null, Cmd.of("ops.etProduce", o.node, bestCard.i, into, null, null, extra).labeled(label)),
                        bestScore + 0.12 * extra.size());
            }
        }

        // Prospect unclaimed Site under a stack
        for (String key : StateOps.STACKS) {
            Stack st = p.stacks.get(key);
            if (st == null || "leo".equals(key)) continue;
            String node = StateOps.stackNode(p, key);
            GameMap.Node N = node == null ? null : GameData.get().map.node(node);
            if (N == null || !N.isSite()) continue;
            Site site = g.sites.get(node);
            if (site != null && (site.claim != null || Boolean.TRUE.equals(site.busted))) continue;
            Integer opt = FreeActions.prospectOption(g, me, node);
            if (opt != null) {
                String label = "prospect " + GameData.get().map.name(node);
                mergeProposal(acc, MacroAction.of(label, null, Cmd.of("ops.prospect", opt, List.of(node), false, null, null, false).labeled(label)), 0.80);
            }
        }

        // Assemble a fresh Rocket at Bank if none exists and Bank holds thruster + kit card
        if (p.stacks.rocket == null) {
            String bankKey = BernalStack.homeKey(p) != null ? BernalStack.homeKey(p) : "leo";
            Stack bank = p.stacks.get(bankKey);
            if (bank != null && bank.cards.size() >= 2) {
                List<Integer> parts = new ArrayList<>();
                boolean hasThruster = false, hasPayload = false;
                for (int i = 0; i < bank.cards.size() && parts.size() < 4; i++) {
                    CardInst c = bank.cards.get(i);
                    if (c.crew != null || BernalStack.isBernalCard(c)) continue;
                    String deck = GameData.get().cards.deckOf(c.id);
                    if ("thruster".equals(deck) && !hasThruster) {
                        hasThruster = true;
                        parts.add(i);
                    } else if ("robonaut".equals(deck) || "refinery".equals(deck)
                            || "generator".equals(deck) || "reactor".equals(deck) || "radiator".equals(deck)) {
                        if ("robonaut".equals(deck) || "refinery".equals(deck)) hasPayload = true;
                        parts.add(i);
                    }
                }
                if (hasThruster && hasPayload && parts.size() >= 2) {
                    String label = "assemble Rocket at " + bankKey;
                    mergeProposal(acc, MacroAction.of(label, null, Cmd.of("actions.transfer", bankKey, "rocket", parts, 0, 0).labeled(label)), 0.72);
                }
            }
        }

        // Load produced Black-Side equipment onto colocated Freighter for logistics delivery
        if (StateOps.hasModule(g, "m1") && p.stacks.freighter != null) {
            Stack fr = p.stacks.freighter;
            int freeLoad = FreighterStack.loadLimit(fr.cards) - FreighterStack.load(fr);
            if (freeLoad > 0) {
                for (String outKey : List.of("out1", "out2")) {
                    Stack out = p.stacks.get(outKey);
                    if (out == null || !fr.node.equals(out.node)) continue;
                    for (int i = 0; i < out.cards.size(); i++) {
                        CardInst c = out.cards.get(i);
                        if (c.crew != null || !"b".equals(c.side) || FreighterStack.isFreighterCard(c)) continue;
                        if (Cards.massOf(c) <= freeLoad) {
                            String label = "load " + GameData.get().cards.def(c.id).front().name + " onto freighter";
                            mergeProposal(acc, MacroAction.of(label, null,
                                    Cmd.of("actions.transfer", outKey, FreighterStack.KEY, List.of(i), 0, 0).labeled(label)), 0.72);
                            break;
                        }
                    }
                }
            }
        }

        // Fuel unanchored Home Bernal candidate at LEO ONLY before Home Bernal exists
        if (StateOps.hasModule(g, "m2") && !BernalStack.hasHome(p) && p.aquas >= 6) {
            for (String bk : BernalStack.KEYS) {
                Stack bs = p.stacks.get(bk);
                if (bs == null || BernalStack.isAnchored(bs)) continue;
                int steps = bs.fuel == null ? 0 : FuelTrack.fuelSteps(bs.fuel);
                if (steps < 4 && RocketKit.sellsFuel(p, bs.node)) {
                    String label = "fuel 2 tanks for " + bk;
                    mergeProposal(acc, new MacroAction(label, null, ops -> RocketKit.loadFuel(ops, bk, 2), null, Map.of()), 0.62);
                }
            }
        }

        // Refuel rocket or flying Bernal with low fuel (strictly block water ISRU loops on operational/isotope GW)
        List<Operations.RefuelOpt> refOpts = Operations.refuelOptions(g);
        for (int i = 0; i < refOpts.size(); i++) {
            Operations.RefuelOpt o = refOpts.get(i);
            if (!"rocket".equals(o.key) && !BernalStack.isKey(o.key)) continue;
            Stack st = p.stacks.get(o.key);
            if (st == null) continue;
            int steps = st.fuel == null ? 0 : FuelTrack.fuelSteps(st.fuel);
            boolean hasGw = st.cards.stream().anyMatch(Isotope::isGw);
            boolean isoTank = st.fuel != null && "isotope".equals(st.fuel.grade) && steps > 0;
            if (hasGw) {
                if ("isotope".equals(o.grade)) {
                    double iso = FuelPump.isotopes(st);
                    if (iso < 4.5) {
                        String label = "refuel " + o.key + " (isotope)";
                        mergeProposal(acc, MacroAction.of(label, null, Cmd.of("ops.refuel", i, o.key, false, null).labeled(label)),
                                iso < 3.0 ? 0.95 : 0.65);
                    }
                } else {
                    Cards.Analysis an = Cards.analyze(st.cards, GameData.get().map.zoneOf(o.node), StateOps.hasPowersat(g, p));
                    boolean opGw = false;
                    for (int j = 0; j < st.cards.size(); j++) {
                        if (Isotope.isGw(st.cards.get(j)) && Cards.operational(an, j)) {
                            opGw = true;
                            break;
                        }
                    }
                    if (!isoTank && !opGw && steps < 5 && st.ftsOr0() < 2) {
                        String label = "refuel " + o.key + " (" + o.grade + ")";
                        mergeProposal(acc, MacroAction.of(label, null, Cmd.of("ops.refuel", i, o.key, false, null).labeled(label)), 0.40);
                    }
                }
            } else if (steps < 5 && st.ftsOr0() < 3) {
                String label = "refuel " + o.key + " (" + o.grade + ")";
                mergeProposal(acc, MacroAction.of(label, null, Cmd.of("ops.refuel", i, o.key, false, null).labeled(label)), 0.45);
            }
        }
    }

    private static double etWeight(String cid, boolean rocketHere) {
        String deck = GameData.get().cards.deckOf(cid);
        if (deck == null) return 0.5;
        return switch (deck) {
            case "gw" -> 0.98;
            case "freighter" -> 0.90;
            case "thruster", "robonaut", "refinery" -> rocketHere ? 0.88 : 0.80;
            case "generator", "reactor", "radiator" -> rocketHere ? 0.80 : 0.72;
            default -> 0.70;
        };
    }

    private static boolean hasDirtsideAnchorage(GameState g, int me, CardDb.Dome dome) {
        if (dome == null) return false;
        GameMap map = GameData.get().map;
        Player p = g.players.get(me);
        Set<String> taken = new HashSet<>();
        for (BernalStack.Dirtside d : BernalStack.dirtsides(g)) taken.add(d.site());
        for (String siteId : StateOps.siteIds(g)) {
            Site s = g.sites.get(siteId);
            if (s == null || !s.factory || s.claim == null || s.claim != me || taken.contains(siteId)) continue;
            if (Operations.isLuna(siteId) && (p.isoStd == null || !p.isoStd.equals(map.node(siteId).spec))) continue;
            if (Promotion.colonyKind(dome, map.node(siteId)) == null) continue;
            for (String n : map.adj(siteId)) {
                GameMap.Node node = map.node(n);
                if (node == null || node.isSite() || node.land > 0 || node.haz != null
                        || "radhaz".equals(node.t) || "decorative".equals(node.t) || BernalStack.isHomeOrbit(n)) continue;
                boolean occupied = false;
                for (Player q : g.players) {
                    for (String k : BernalStack.KEYS) {
                        Stack t = q.stacks.get(k);
                        if (BernalStack.isAnchored(t) && n.equals(t.node)) { occupied = true; break; }
                    }
                    if (occupied) break;
                }
                if (!occupied) return true;
            }
        }
        return false;
    }

    private static Set<String> ownedSpaceCardIds(Player p) {
        Set<String> out = new HashSet<>();
        for (String k : StateOps.STACKS) {
            if ("leo".equals(k)) continue;
            Stack st = p.stacks.get(k);
            if (st == null) continue;
            for (CardInst ci : st.cards) {
                if (ci.crew == null && ci.id != null) out.add(ci.id);
            }
        }
        return out;
    }

    private static boolean hasMatchingSecondBernalInHand(GameState g, int me, Player p) {
        for (String id : p.hand) {
            if (Contracts.isContract(id) || !"bernal".equals(GameData.get().cards.deckOf(id))) continue;
            CardDb.CardDef def = GameData.get().cards.def(id);
            if (def != null && def.w != null && hasDirtsideAnchorage(g, me, def.w.dome)) return true;
        }
        return false;
    }

    private static boolean isNodeValidDirtsideAnchorage(GameState g, int me, String node, CardDb.Dome dome) {
        if (node == null || BernalStack.isHomeOrbit(node)) return false;
        GameMap map = GameData.get().map;
        GameMap.Node N = map.node(node);
        if (N == null || N.isSite() || N.land > 0 || N.haz != null || "radhaz".equals(N.t) || "decorative".equals(N.t)) return false;
        for (Player q : g.players) {
            for (String k : BernalStack.KEYS) {
                Stack t = q.stacks.get(k);
                if (BernalStack.isAnchored(t) && node.equals(t.node)) return false;
            }
        }
        Player p = g.players.get(me);
        for (String sid : map.adjacentSites(node)) {
            Site s = g.sites.get(sid);
            if (s == null || !s.factory || s.claim == null || s.claim != me) continue;
            if (Operations.isLuna(sid) && (p.isoStd == null || !p.isoStd.equals(map.node(sid).spec))) continue;
            if (!BernalStack.bernalsServing(g, me, sid).isEmpty()) continue;
            if (dome == null || Promotion.colonyKind(dome, map.node(sid)) != null) return true;
        }
        return false;
    }

    private static List<Integer> selectBernalUnloadIndices(GameState g, Player p, Stack rocket, int bernalIdx) {
        List<Integer> out = new ArrayList<>();
        out.add(bernalIdx);
        String zone = GameData.get().map.zoneOf(rocket.node);
        boolean pushed = StateOps.hasPowersat(g, p);
        for (int i = 0; i < rocket.cards.size() && out.size() < 4; i++) {
            if (i == bernalIdx) continue;
            CardInst c = rocket.cards.get(i);
            if (c.crew != null || Isotope.isGw(c) || BernalStack.isBernalCard(c) || Colonists.isColonist(c)) continue;
            String deck = GameData.get().cards.deckOf(c.id);
            if (!"generator".equals(deck) && !"reactor".equals(deck) && !"radiator".equals(deck)) continue;
            // Only unload support cards if the Rocket still keeps an operational thruster without them
            List<CardInst> remaining = new ArrayList<>();
            for (int j = 0; j < rocket.cards.size(); j++) {
                if (j != i && !out.contains(j)) remaining.add(rocket.cards.get(j));
            }
            Cards.Analysis an = Cards.analyze(remaining, zone, pushed);
            boolean rocketStillFlies = false;
            for (int j = 0; j < remaining.size(); j++) {
                if (remaining.get(j).crew == null && an.st.get(j).thrust != null && Cards.operational(an, j)) {
                    rocketStillFlies = true;
                    break;
                }
            }
            if (rocketStillFlies) out.add(i);
        }
        return out;
    }

    /* ---------------------------------------------------------------- Layer-2 Active Logistics & Bundles */

    private void addFreighterLogistics(GameState g, int me, MilestoneManager.Snapshot ms, Map<String, ScoredAcc> acc) {
        if (!StateOps.hasModule(g, "m1")) return;
        Player p = g.players.get(me);
        Stack fr = p.stacks.freighter;
        if (fr == null || StateOps.hasMoved(g, FreighterStack.KEY)) return;
        Movement.Plan fp = Movement.freighterPlan(g, null);
        if (!fp.ok) return;

        boolean hasCargo = fr.allFts() > 0 || fr.cards.stream().anyMatch(c -> "b".equals(c.side) && !FreighterStack.isFreighterCard(c));
        if (!hasCargo) return; // Avoid futile empty shuttle loops between factories
        String target = null;
        if (!StateOps.atBank(p, fr.node)) {
            target = StateOps.bankNode(p);
        } else {
            for (String id : StateOps.siteIds(g)) {
                Site s = g.sites.get(id);
                if (s != null && s.factory && s.claim != null && s.claim == me && !id.equals(fr.node)) {
                    target = id;
                    break;
                }
            }
        }
        if (target == null || target.equals(fr.node)) return;
        Map<String, Integer> dist = bfsDistTo(target);
        Integer d0 = dist.get(fr.node);
        if (d0 == null || d0 == 0) return;

        final String dst = target;
        String label = "move freighter toward " + GameData.get().map.name(dst);
        MacroAction action = new MacroAction(
                label,
                null,
                ops -> executeFreighterMove(ops, dst, dist),
                (gg, pi) -> {
                    Player q = gg.players.get(pi);
                    if (gg.move != null) return "already moving";
                    if (q.stacks.freighter == null || StateOps.hasMoved(gg, FreighterStack.KEY)) return "freighter unavailable";
                    return Movement.freighterPlan(gg, null).ok ? null : "freighter cannot start";
                },
                Map.of());
        mergeProposal(acc, action, 0.35 + (ms.firstFactory() ? 0.25 : 0.0));
    }

    private static boolean executeFreighterMove(GameOps ops, String target, Map<String, Integer> dist) {
        if (!ops.exec(Cmd.of("movement.startFreighter", Map.of()).labeled("start Freighter move"))) return false;
        boolean moved = false;
        for (int s = 0; s < 6; s++) {
            GameState now = ops.state();
            if (now.move == null) break;
            int curDist = dist.getOrDefault(now.move.node, Integer.MAX_VALUE);
            Movement.MoveOption best = null;
            int bestD = curDist;
            for (Movement.MoveOption o : Movement.options(now)) {
                if (!o.legal) continue;
                if (o.hazard != null || Boolean.TRUE.equals(o.hazardRoll)) continue;
                int nd = dist.getOrDefault(o.to, Integer.MAX_VALUE);
                if (nd < bestD) {
                    bestD = nd;
                    best = o;
                }
            }
            if (best == null) break;
            if (!ops.exec(Cmd.of("movement.step", best.to, Map.of()).labeled("Freighter step to " + GameData.get().map.name(best.to)))) break;
            moved = true;
            if (target.equals(best.to) && ops.state().move != null && Movement.canEnd(ops.state()).ok) {
                ops.exec(Cmd.of("movement.end").labeled("end Freighter move at " + GameData.get().map.name(target)));
                break;
            }
        }
        GameState after = ops.state();
        if (after.move != null) {
            if (moved && Movement.canEnd(after).ok) return ops.exec(Cmd.of("movement.end").labeled("end Freighter move"));
            ops.exec(Cmd.of("movement.cancel").labeled("cancel unproductive Freighter move"));
            return false;
        }
        return moved;
    }

    private static Map<String, Integer> bfsDistTo(String target) {
        GameMap map = GameData.get().map;
        Map<String, Integer> dist = new HashMap<>();
        Queue<String> q = new ArrayDeque<>();
        dist.put(target, 0);
        q.add(target);
        while (!q.isEmpty()) {
            String cur = q.poll();
            int d = dist.get(cur) + 1;
            if (d > 14) continue;
            for (String nb : map.adj(cur)) {
                if (!dist.containsKey(nb)) {
                    dist.put(nb, d);
                    q.add(nb);
                }
            }
        }
        return dist;
    }

    private void addBundledBoost(GameState g, int me, MilestoneManager.Snapshot ms, Map<String, ScoredAcc> acc) {
        Player p = g.players.get(me);
        if (p.hand.size() < 2) return;

        boolean hasHome = ms.homeBernal();
        boolean bernalOnMap = p.stacks.get(BernalStack.KALPANA) != null || p.stacks.get(BernalStack.STANFORD) != null;
        if (!hasHome && bernalOnMap) return; // HomeBernalGoal is completing the Bernal Stack in LEO
        int leoCards = p.stacks.leo == null ? 0 : p.stacks.leo.cards.size();
        if (leoCards >= 5 && !hasHome) return; // Don't dump extra hand cards into LEO without flying first

        List<Integer> idxs = new ArrayList<>();
        boolean containsBernal = false;
        for (int i = 0; i < p.hand.size() && idxs.size() < 3; i++) {
            String id = p.hand.get(i);
            if (Contracts.isContract(id)) continue;
            String deck = GameData.get().cards.deckOf(id);
            if ("bernal".equals(deck)) {
                // Only boost 1st Home Bernal via ops.boost; 2nd Bernal builds at Home Bernal & flies as Rocket cargo
                if (!hasHome && !bernalOnMap && !BernalStack.freeFigures(p).isEmpty()) {
                    containsBernal = true;
                    idxs.add(i);
                }
                continue;
            }
            if (cardValue(g, me, id) >= 0.5) idxs.add(i);
        }
        if (idxs.size() < 2) return;

        // Enforce WNIOSKI 9 invariant before offering a Bernal bundle
        if (containsBernal) {
            idxs.removeIf(idx -> "generator".equals(GameData.get().cards.deckOf(p.hand.get(idx))));
            if (idxs.size() < 2) return;
        }

        boolean toHome = hasHome && !containsBernal;
        String figure = containsBernal ? BernalStack.freeFigures(p).get(0) : null;
        List<Operations.BoostItem> items = new ArrayList<>();
        List<Map<String, Integer>> cmdItems = new ArrayList<>();
        for (int idx : idxs) {
            items.add(new Operations.BoostItem(idx, null));
            cmdItems.add(Map.of("handIdx", idx));
        }

        int cost;
        try {
            cost = Operations.boostQuote(g, items, toHome, null);
        } catch (RuntimeException e) {
            return;
        }
        int reserve = containsBernal ? 1 : (p.aquas >= 15 ? 1 : 3);
        if (!containsBernal && hasHome && ms.firstFactory() && !BernalStack.freeFigures(p).isEmpty()
                && hasMatchingSecondBernalInHand(g, me, p)) {
            reserve = Math.max(reserve, BernalStack.BUILD_COST);
        }
        if (cost < 0 || cost + reserve > p.aquas) return;

        String destLabel = containsBernal ? figure : (toHome ? "home" : "leo");
        Cmd boostCmd = containsBernal
                ? Cmd.of("ops.boost", cmdItems, figure)
                : (toHome ? Cmd.of("ops.boost", cmdItems, null, true) : Cmd.of("ops.boost", cmdItems));
        String label = "bundle boost " + idxs.size() + " cards to " + destLabel + " (" + cost + " Aq)";
        MacroAction action = new MacroAction(label, null,
                ops -> ops.exec(boostCmd.labeled(label)),
                (gg, pi) -> {
                    if (gg.turn.op != null) return "operation already used";
                    Player q = gg.players.get(pi);
                    if (q.hand.size() < idxs.size()) return "hand changed";
                    return q.aquas < cost ? "insufficient aquas" : null;
                }, Map.of());
        mergeProposal(acc, action, (toHome ? 0.25 : 0.20) + 0.06 * idxs.size());
    }

    private void addTacticalActions(GameState g, int me, MilestoneManager.Snapshot ms, Map<String, ScoredAcc> acc) {
        Player p = g.players.get(me);

        // Build Colony when Crew (no glory) or eligible Human Colonist stands on uncolonized own Factory
        StateOps.CrewLoc crewLoc = RocketKit.crew(g, me);
        boolean crewNoGlory = ColonyLeaf.crewMayFound(g, me);
        int yearsLeft = Currency.yearsLeft(g);
        for (String id : StateOps.siteIds(g)) {
            Site s = g.sites.get(id);
            if (s == null || !s.factory || s.colony || s.claim == null || s.claim != me) continue;
            boolean neededPromo = unlocksImmediatePromotion(g, me, p, id);
            if (crewNoGlory && crewLoc != null && id.equals(crewLoc.node())) {
                String label = "found Colony at " + GameData.get().map.name(id) + " (Crew)";
                double w = neededPromo ? 1.05 : (ms.preferColonies() ? 0.90 : 0.45);
                mergeProposal(acc, MacroAction.of(label, null, Cmd.of("actions.buildColony").labeled(label)), w);
                continue;
            }
            if (StateOps.hasModule(g, "m2")) {
                boolean crewThere = crewLoc != null && id.equals(crewLoc.node());
                for (Colonists.Held h : Colonists.inPlay(p)) {
                    CardInst col = h.card();
                    if (!Colonists.isHuman(g, col) || !id.equals(StateOps.stackNode(p, h.key()))) continue;
                    if (Colonists.isPromoted(col) && yearsLeft > 8) continue;
                    String prof = Cards.stats(col).profession;
                    if ("engineer".equals(prof) || "prospector".equals(prof) || "industrialist".equals(prof)) {
                        if (yearsLeft > 18 && (!neededPromo || crewThere)) continue;
                    } else if (!ColonistUse.founds(g, me, col, id, params) && !neededPromo) {
                        continue;
                    }
                    String label = "found Colony at " + GameData.get().map.name(id) + " (Colonist)";
                    mergeProposal(acc, MacroAction.of(label, null, Cmd.of("actions.buildColony", col.uid).labeled(label)),
                            (ms.preferColonies() || neededPromo) ? 0.85 : 0.42);
                    break;
                }
            }
        }

        if (g.turn.op != null) return;

        // Ready Future (Epic Hazard with FINAO / endgame allowance)
        if (ms.allowFuturesPlanning() && Futures.enabled(g)) {
            List<Futures.View> views = Futures.views(g);
            if (views != null) {
                for (Futures.View v : views) {
                    if (v.done || !v.ok || v.units == null || v.units.isEmpty()) continue;
                    boolean uplift = "uplift".equals(v.name);
                    if (uplift && p.aquas < 20) continue;
                    EpicHazards.Choice ch = EpicHazards.choose(g, me, uplift && !Isobank.on(g) ? 20 : 0);
                    if (ch == EpicHazards.Choice.WAIT) continue;
                    boolean finao = ch == EpicHazards.Choice.PAY;
                    Futures.Unit u = v.units.get(0);
                    String label = "attempt Future " + v.title + (finao ? " (FINAO)" : " (rolled)");
                    mergeProposal(acc, MacroAction.of(label, null, Cmd.of("ops.epicFuture", v.key, v.idx, u.key(), u.idx(), finao).labeled(label)),
                            0.85 + 0.08 * v.vp);
                }
            }
        }

        // Space Elevator
        for (Elevators.Opt o : Elevators.options(g)) {
            if (o.units.isEmpty()) continue;
            EpicHazards.Choice ch = EpicHazards.choose(g, me, 0);
            if (ch == EpicHazards.Choice.WAIT) continue;
            boolean finao = ch == EpicHazards.Choice.PAY;
            String label = "build " + o.name + " Space Elevator";
            mergeProposal(acc, MacroAction.of(label, null, Cmd.of("ops.epicHazard", o.elevator, o.units.get(0).key, finao).labeled(label)),
                    0.75);
            break;
        }

        // Homesteading in Colony preference window
        if (ms.preferColonies() && StateOps.hasModule(g, "m2")) {
            Colonists.HomesteadInfo hi = Colonists.homesteadInfo(g, p);
            if (!hi.cards.isEmpty() && !hi.sites.isEmpty() && !hi.colonists.isEmpty()) {
                Colonists.HomesteadInfo.Card sacrificial = pickHomesteadCard(p, hi.cards);
                if (sacrificial != null) {
                    String site = hi.sites.get(0).site();
                    Colonists.HomesteadInfo.Who who = hi.colonists.get(0);
                    String label = "homestead Colony at " + GameData.get().map.name(site);
                    mergeProposal(acc, MacroAction.of(label, null, Cmd.of("ops.homestead", sacrificial.key(), sacrificial.idx(), site, who.uid()).labeled(label)),
                            0.50);
                }
            }
        }
    }

    private static Colonists.HomesteadInfo.Card pickHomesteadCard(Player p, List<Colonists.HomesteadInfo.Card> cards) {
        for (Colonists.HomesteadInfo.Card c : cards) {
            if ("rocket".equals(c.key())) continue;
            Stack s = p.stacks.get(c.key());
            if (s == null || c.idx() < 0 || c.idx() >= s.cards.size()) continue;
            CardStats st = Cards.stats(s.cards.get(c.idx()));
            if (st != null && st.thrust == null && !BernalStack.isBernalCard(s.cards.get(c.idx()))) return c;
        }
        return null;
    }

    private void addSafeFallbacks(GameState g, int me, MilestoneManager.Snapshot ms, Map<String, ScoredAcc> acc) {
        Player p = g.players.get(me);

        // Fundraise (+ delegate if cubes free)
        String elect = Politics.active(g) && Politics.cubesFree(g, me) >= params.politics.minFreeCubesForDelegate
                ? Politics.factionIdeology(p)
                : null;
        Cmd fundraiseCmd = Cmd.of("ops.fundraise", elect).labeled("fundraise");
        mergeProposal(acc, MacroAction.of("fundraise", null, fundraiseCmd), p.aquas < 4 ? 0.08 : 0.0);

        // Never sell strategic progression cards before endgame
        int patents = Contracts.patentHand(p);
        int bestSellIdx = -1;
        double lowestVal = Double.MAX_VALUE;
        boolean notEndgame = Currency.yearsLeft(g) > 12;
        for (int i = 0; i < p.hand.size(); i++) {
            String id = p.hand.get(i);
            if (Contracts.isContract(id)) continue;
            String deck = GameData.get().cards.deckOf(id);
            if (notEndgame && ("gw".equals(deck) || "freighter".equals(deck))) continue;
            if (notEndgame && "bernal".equals(deck) && !BernalStack.freeFigures(p).isEmpty()) continue;
            double v = cardValue(g, me, id);
            if (v < lowestVal) {
                lowestVal = v;
                bestSellIdx = i;
            }
        }
        if (bestSellIdx >= 0) {
            boolean overLimit = !StateOps.academiaExempt(g, p) && patents >= 4;
            if (overLimit || lowestVal <= 0.0) {
                String cardName = GameData.get().cards.def(p.hand.get(bestSellIdx)).front().name;
                String label = "sell " + cardName;
                mergeProposal(acc, MacroAction.of(label, null, Cmd.of("ops.sellHand", bestSellIdx).labeled(label)),
                        overLimit ? 0.25 : 0.05);
            }
        }

        // Research top card of best wanted patent deck (actively seek GW/Freighter/2nd Bernal once 1st Factory stands)
        if (StateOps.academiaExempt(g, p) || patents < 4) {
            if (ms.firstFactory() && !ms.endgame() && StateOps.hasModule(g, "m1")) {
                if (!hasCardInDeck(p, "gw") && g.decks.get("gw") != null && !g.decks.get("gw").isEmpty()) {
                    mergeProposal(acc, MacroAction.of("research gw", null, Cmd.of("ops.startAuction", "gw").labeled("research gw")), 0.38);
                }
                if (p.stacks.freighter == null && !hasCardInDeck(p, "freighter")
                        && g.decks.get("freighter") != null && !g.decks.get("freighter").isEmpty()) {
                    mergeProposal(acc, MacroAction.of("research freighter", null, Cmd.of("ops.startAuction", "freighter").labeled("research freighter")), 0.38);
                }
                if (ms.allowDirtsideBernal() && !BernalStack.freeFigures(p).isEmpty() && !hasSecondBernal(p)
                        && g.decks.get("bernal") != null && !g.decks.get("bernal").isEmpty()) {
                    String top = g.decks.get("bernal").get(0);
                    double bScore = 0.32;
                    if (SimHooks.visible(g, top)) {
                        CardDb.CardDef def = GameData.get().cards.def(top);
                        if (def != null && def.w != null && hasDirtsideAnchorage(g, me, def.w.dome)) bScore = 0.38;
                    }
                    mergeProposal(acc, MacroAction.of("research dirtside bernal", null, Cmd.of("ops.startAuction", "bernal").labeled("research dirtside bernal")), bScore);
                }
            }
            String bestDeck = null;
            double bestDeckVal = 0.0;
            for (String deck : StateOps.patentDecks(g)) {
                List<String> cards = g.decks.get(deck);
                if (cards == null || cards.isEmpty()) continue;
                double v = cardValue(g, me, cards.get(0));
                if (v > bestDeckVal) {
                    bestDeckVal = v;
                    bestDeck = deck;
                }
            }
            if (bestDeck != null) {
                String label = "research " + bestDeck;
                mergeProposal(acc, MacroAction.of(label, null, Cmd.of("ops.startAuction", bestDeck).labeled(label)), 0.15);
            }
        }
    }

    private static boolean unlocksImmediatePromotion(GameState g, int me, Player p, String siteId) {
        GameMap.Node siteNode = GameData.get().map.node(siteId);
        if (siteNode == null) return false;
        for (String k : StateOps.STACKS) {
            Stack st = p.stacks.get(k);
            if (st == null || "leo".equals(k)) continue;
            String stNode = StateOps.stackNode(p, k);
            for (CardInst ci : st.cards) {
                if (ci.crew != null) continue;
                if (Isotope.isGw(ci) && "b".equals(ci.side)) {
                    CardDb.Dome d = Promotion.domeOf(ci);
                    if (d != null && Promotion.colonyKind(d, siteNode) != null) return true;
                }
                if (siteId.equals(stNode) && (Colonists.isColonist(ci) || FreighterStack.isFreighterCard(ci)) && !"p".equals(ci.side)) {
                    CardDb.Dome d = Promotion.domeOf(ci);
                    if (d != null && Promotion.colonyKind(d, siteNode) != null) return true;
                }
            }
        }
        String homeKey = BernalStack.homeKey(p);
        for (String bk : BernalStack.KEYS) {
            if (bk.equals(homeKey)) continue;
            Stack bs = p.stacks.get(bk);
            if (!BernalStack.isAnchored(bs) || !BernalStack.isDirtsideOf(g, me, bk, siteId)) continue;
            int bi = BernalStack.indexOfCard(bs.cards);
            if (bi >= 0 && !"p".equals(bs.cards.get(bi).side)) {
                CardDb.Dome d = Cards.stats(bs.cards.get(bi)).dome;
                if (d != null && Promotion.colonyKind(d, siteNode) != null) return true;
            }
        }
        return false;
    }

    private static boolean hasCardInDeck(Player p, String deck) {
        for (String id : p.hand) if (deck.equals(GameData.get().cards.deckOf(id))) return true;
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null) continue;
            for (CardInst c : s.cards) if (c.crew == null && deck.equals(GameData.get().cards.deckOf(c.id))) return true;
        }
        return false;
    }

    private static boolean hasSecondBernal(Player p) {
        int count = 0;
        for (String id : p.hand) if ("bernal".equals(GameData.get().cards.deckOf(id))) count++;
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null) continue;
            for (CardInst c : s.cards) if (BernalStack.isBernalCard(c)) count++;
        }
        return count >= 2;
    }
}
