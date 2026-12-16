package com.hf4all.game.bot;

import com.hf4all.game.api.Pendings;
import com.hf4all.game.api.ViewModel;
import com.hf4all.game.bot.goals.Goals;
import com.hf4all.game.bot.goals.leaf.AquasLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.Events;
import com.hf4all.game.engine.Movement;
import com.hf4all.game.engine.Politics;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.LogEntry;
import com.hf4all.game.model.Player;
import com.hf4all.game.util.Json;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Layer-4 Hybrid AI Bot (v4.2) combining:
 * <ul>
 *   <li>Exact multi-turn {@link GoalPlanner} DAG search ({@code horizon=3}, {@code planMemory}, {@code PlanPruning}, {@code ProgressWatch}, zero-Gson {@code StateCopy});</li>
 *   <li>{@link MilestoneManager} goal gating (reducing premature route searches);</li>
 *   <li>{@link StateEvaluator} {@code ΔEval} shaping toward TW, Dirtside Lab, Colonists, Rocket upgrades, and diverse Factories;</li>
 *   <li>Marginal {@link AuctionValuator} and late-game VP politics via {@link OutOfTurn};</li>
 *   <li>Normalized {@code tuneForHybrid} weights balancing all 5 long-term development pillars.</li>
 * </ul>
 */
public final class HybridBot implements BotPlayer, OutOfTurn.Advisor {

    private final class RealOps implements GameOps {
        private String lastRefusal;

        @Override public GameState state() { return channel.state(); }

        @Override public int me() { return pi; }

        @Override public String lastRefusal() { return lastRefusal; }

        @Override public boolean exec(Cmd c) {
            GameState g = channel.state();
            if (g.pending != null && Pendings.seat(g) != pi) {
                lastRefusal = "a decision of seat " + Pendings.seat(g) + " (" + g.pending.type + ") is open";
                return false;
            }
            boolean hard = false;
            for (Invariants.Violation v : invariants.check(g, pi, c, c.evidence())) {
                log.violation(g, pi, v, c);
                if (v.hard()) {
                    hard = true;
                    lastRefusal = "invariant " + v.rule() + ": " + v.message();
                }
            }
            if (hard) return false;
            LogEntry last = g.log.isEmpty() ? null : g.log.get(g.log.size() - 1);
            GameChannel.Result r = channel.send(pi, c);
            log.command(g, pi, c, r.refusal());
            lastRefusal = r.refusal();
            if (r.ok()) engineLines(channel.state(), last);
            return r.ok();
        }

        private void engineLines(GameState g, LogEntry last) {
            int from = 0;
            if (last != null) {
                for (int i = g.log.size() - 1; i >= 0; i--) {
                    if (g.log.get(i) == last) { from = i + 1; break; }
                }
            }
            for (int i = from; i < g.log.size(); i++) log.engine(g.log.get(i).text);
        }
    }

    private static final class TurnMemo {
        final String key;
        int stage;
        List<MacroAction> actions;
        int next;
        boolean replanned;
        Currency.Purse purse;
        TurnMemo(String key) { this.key = key; }
    }

    private final int pi;
    private final BotParams params;
    private final DecisionLog log;
    private final ContractEvaluator evaluator;
    private final Invariants invariants;
    private final OutOfTurn outOfTurn;
    private final StateEvaluator stateEvaluator;
    private final GoalPlanner planner;
    private final List<Goal> goals;
    private final ProgressWatch watch;
    private final RealOps ops = new RealOps();

    private final List<GoalPlanner.Scored> executed = new ArrayList<>();
    private final Map<MacroAction, GoalPlanner.Scored> scoredOf = new IdentityHashMap<>();
    private GameChannel channel;
    private TurnMemo memo = new TurnMemo("");
    private GoalPlanner.Plan plan;
    private int planTurn;
    private Set<String> planActive = Set.of();
    private int planAquas, planDemand;
    private Goal lastGoal;
    private final Map<String, Double> lastDistance = new HashMap<>();
    private final Map<String, Integer> still = new HashMap<>();
    private final Map<String, Integer> stuckSince = new HashMap<>();
    private final Set<String> proposedLastTurn = new HashSet<>();
    private final Set<String> actedLastTurn = new HashSet<>();
    private final Set<String> noOtherTarget = new HashSet<>();
    private String replanWhy;

    public HybridBot(int pi, BotParams params, RoutePlanner routes) {
        this(pi, params, routes, new DecisionLog());
    }

    public HybridBot(int pi, BotParams baseParams, RoutePlanner routes, DecisionLog log) {
        this(pi, baseParams, routes, log, true);
    }

    /** Creates a {@link HybridBot} using {@code exactParams} as-is (normalized, without re-applying {@link #tuneForHybrid}). */
    public static HybridBot withExactParams(int pi, BotParams exactParams, RoutePlanner routes, DecisionLog log) {
        return new HybridBot(pi, exactParams, routes, log, false);
    }

    /** Returns the normalized default parameter set of {@link HybridBot} (for external weight tuners). */
    public static BotParams hybridDefaults() {
        return tuneForHybrid(BotParams.defaults());
    }

    private HybridBot(int pi, BotParams baseParams, RoutePlanner routes, DecisionLog log, boolean applyHybridTune) {
        this.pi = pi;
        this.params = applyHybridTune
                ? tuneForHybrid(baseParams)
                : Normalizer.normalize(Json.GSON.fromJson(Json.GSON.toJson(baseParams), BotParams.class));
        this.log = log;
        this.evaluator = new ContractEvaluator(this.params, routes);
        this.invariants = new Invariants(this.params);
        this.outOfTurn = new OutOfTurn(this.params);
        this.stateEvaluator = new StateEvaluator(this.params);
        this.planner = new GoalPlanner(this.params, routes, evaluator, log);
        Goals.registerFactories(this.planner, this.params);
        this.goals = List.copyOf(Goals.standard(this.params));
        this.watch = new ProgressWatch(this.params.progress);

        this.planner.setDecider((g, pv) -> outOfTurn.decide(g, pi, pv, this, new ArrayList<>()));
        this.planner.setGoalFilter((g, goalId) -> MilestoneManager.evaluate(g, pi).allowGoal(goalId));
        this.planner.setFreePromotions(true);
    }

    private static BotParams tuneForHybrid(BotParams base) {
        BotParams p = Json.GSON.fromJson(Json.GSON.toJson(base), BotParams.class);
        p.planner.horizon = 3;
        p.endgame.priority *= 0.70;
        p.gwRocket.priority *= 1.50;
        p.gwRocket.holdYears = 14;
        p.promotions.priority *= 2.00;
        p.promotions.value = 4.0;
        p.promotions.twValue = 13.0;
        p.dirtside.priority *= 1.85;
        p.dirtside.minYearsLeft = 2;
        p.dirtside.value = 10.0;
        p.dirtside.stageValue.put("card", 1.4);
        p.dirtside.stageValue.put("built", 1.4);
        p.dirtside.stageValue.put("supported", 1.4);
        p.dirtside.stageValue.put("aboard", 1.4);
        p.dirtside.stageValue.put("atAnchorage", 1.2);
        p.dirtside.stageValue.put("anchored", 1.6);
        p.dirtside.stageValue.put("promoted", 1.6);
        p.dag.edges.put("dirtside-bernal->acquire-card", "high");
        p.dag.edges.put("dirtside-bernal->transfer", "high");
        p.dag.edges.put("dirtside-bernal->aquas", "mid");
        p.dag.edges.put("gw-rocket->ship-swap", "high");
        p.dag.edges.put("promotions->transfer", "high");
        p.dag.edges.put("promotions->boost", "high");
        p.dag.edges.put("promotions->et-produce", "high");
        p.dag.edges.put("promotions->support-chain", "high");
        p.siteMap.wType.put("mars", 2.5);
        p.siteMap.wType.put("ceres", 2.5);
        p.siteMap.wType.put("vesta", 2.5);
        p.siteMap.wSpec.put("M", 1.6);
        p.siteMap.wSpec.put("D", 1.5);
        p.siteMap.wHydration = 1.0;
        p.factoryNetwork.duplicateTypePenalty = 4.0;
        p.factoryNetwork.wantedTypeBonus = 1.8;
        p.factoryNetwork.blackSideTypeBonus = 6.0;
        p.factoryNetwork.planGwMaker = 8.0;
        p.factoryNetwork.planGwDome = 10.0;
        p.colonies.engineerPerFactoryYear = 0.08;
        p.colonies.prospectorPerYear = 0.10;
        p.colonies.industrialistPerYear = 0.08;
        p.goodRocket.minYearsLeft = 10;
        p.goodRocket.etTripTurns = 1;
        p.goodRocket.strongPriority *= 1.15;
        p.freighter.priority *= 1.35;
        Normalizer.normalize(p);
        return p;
    }

    @Override public int seat() { return pi; }

    @Override public boolean act(GameChannel channel) {
        this.channel = channel;
        GameState g = channel.state();
        if (g.gameOver != null) return false;
        if (g.pending != null) {
            if (Pendings.seat(g) != pi) return false;
            return decide();
        }
        if (g.current != pi) return false;
        if (g.move != null) {
            if (g.move.path.size() == 1) return ops.exec(Cmd.of("movement.cancel").labeled("stray move"));
            if (Movement.canEnd(g).ok) return ops.exec(Cmd.of("movement.end").labeled("stray move"));
            log.note(g, pi, "a move is open and cannot end at " + g.move.node);
            return false;
        }
        return turn();
    }

    private boolean decide() {
        GameState g = channel.state();
        Pendings.View pv = ViewModel.of(g).pending;
        if (pv == null || pv.cmd() == null) return false;
        List<DecisionLog.Candidate> why = new ArrayList<>();
        Cmd c = outOfTurn.decide(g, pi, pv, this, why);
        log.choice(g, pi, "decision " + pv.type(), why, c.label() == null ? c.cmd() : c.label());
        if (ops.exec(c)) return true;
        Pendings.Choice first = pv.choices().get(0);
        return ops.exec(new Cmd(first.cmd(), Json.GSON.toJsonTree(first.args()).getAsJsonArray(), "fallback: first valid choice", null));
    }

    private boolean turn() {
        GameState g = channel.state();
        String key = g.year + ":" + g.turnNo + ":" + g.current;
        if (!memo.key.equals(key)) {
            memo = new TurnMemo(key);
            executed.clear();
            scoredOf.clear();
            evaluator.reset();
            log.turn(g, pi, Features.of(g, pi).summary());
            planner.startRealTurn(g);
            planner.begin(goals);
            MilestoneManager.Snapshot ms = MilestoneManager.evaluate(g, pi);
            for (Goal goal : goals) {
                if (!ms.allowGoal(goal.id())) continue;
                goal.realTurn(g, pi);
                if (!goal.active(g, pi)) continue;
                String st = goal.status(g, pi);
                if (st != null) log.note(g, pi, goal.id() + ": " + st);
            }
            stuckCheck(g, ms);
            progressCheck(g);
            memo.purse = planner.purse(g, pi);
        }
        Currency.freeze(memo.purse);
        try {
            return turnStages();
        } finally {
            Currency.freeze(null);
        }
    }

    private boolean turnStages() {
        if (memo.stage == 0) {
            fulfilContract();
            FreeActions.glitchRepairs(ops);
            FreeActions.freeProspects(ops);
            FreeActions.isotopeFuel(ops);
            FreeActions.isotopeRefuel(ops);
            FreeActions.gloryPickup(ops);
            FreeActions.freePromotions(ops);
            memo.stage = 1;
            if (channel.state().pending != null) return true;
        }
        if (memo.stage == 1) {
            if (memo.actions == null) {
                memo.actions = turnActions();
                log.turnChosen(pi, frozen(memo.actions));
            }
            while (memo.next < memo.actions.size()) {
                MacroAction a = memo.actions.get(memo.next++);
                String why = memo.next > 1 ? a.invalid(channel.state(), pi) : null;
                if (why == null && !a.run(ops)) why = "failed (" + ops.lastRefusal() + ")";
                if (why != null) {
                    log.note(channel.state(), pi, "plan invalidated: " + a.label() + ": " + why);
                    plan = null;
                    if (memo.replanned || channel.state().pending != null) break;
                    memo.replanned = true;
                    memo.actions = turnActions();
                    memo.next = 0;
                    log.turnChosen(pi, frozen(memo.actions));
                    continue;
                }
                FreeActions.gloryPickup(ops);
                FreeActions.freePromotions(ops);
                GoalPlanner.Scored done = scoredOf.get(a);
                if (done != null) executed.add(done);
                if (channel.state().pending != null) return true;
            }
            memo.stage = 2;
        }
        if (memo.stage == 2) {
            fulfilContract();
            if (channel.state().pending != null) return true;
            GameState now = channel.state();
            if (!Events.endTurnProblems(now).isEmpty()) {
                log.note(now, pi, "cannot end the Turn: " + Events.endTurnProblems(now));
                return false;
            }
            watch.turnEnd(now, pi, executed);
            boolean ok = ops.exec(Cmd.of("events.endTurn"));
            memo.stage = 3;
            return ok;
        }
        return false;
    }

    private List<MacroAction> turnActions() {
        GameState g = channel.state();
        MilestoneManager.Snapshot ms = MilestoneManager.evaluate(g, pi);
        if (plan != null && planTurn < plan.turns().size() && params.planner.planMemory) {
            Set<String> changed = changedDecks(plan.visibleTops(), Simulator.visibleTops(g));
            changed.retainAll(plan.usedDecks());
            GoalPlanner.TurnPlan next = plan.turns().get(planTurn);
            String why = !changed.isEmpty() ? "new cards are visible on the decks " + changed + " (planned without them)" : changedGoals(planActive, activeIds(g, ms));
            if (why == null) why = replanWhy;
            if (why == null) why = aquasArrived(planAquas, planDemand, g.players.get(pi).aquas);
            if (why == null) why = stale(next, g, pi, params.aquas.fadeYears);
            if (why == null) why = invalid(next);
            if (why == null) {
                log.note(g, pi, "plan memory: Turn " + (planTurn + 1) + " of the stored plan is still valid (" + PhaseManager.phaseName(g) + ")");
                return take();
            }
            log.note(g, pi, (why.startsWith(INVARIANT) ? "stored plan dropped: " : "plan invalidated: ") + why);
        }
        plan = planner.plan(g, pi, goals, lastGoal);
        planActive = activeIds(g, ms);
        planAquas = g.players.get(pi).aquas;
        planDemand = 0;
        planner.importances(g, pi, goals.stream().filter(x -> ms.allowGoal(x.id()) && x.active(g, pi)).toList(), lastGoal);
        for (Goal goal : goals) if (goal instanceof AquasLeaf a) planDemand = Math.max(planDemand, a.demand());
        if (planDemand > planAquas) log.note(g, pi, "plan memory: " + planDemand + " Aquas asked for, " + planAquas + " in the Bank - the plan ends when they arrive");
        replanWhy = null;
        planTurn = 0;
        return take();
    }

    private void stuckCheck(GameState g, MilestoneManager.Snapshot ms) {
        Set<String> bonus = new HashSet<>(), stuckIds = new HashSet<>();
        int n = Math.max(1, params.planner.stuckTurns);
        replanWhy = null;
        for (Goal goal : goals) {
            String id = goal.id();
            if (!ms.allowGoal(id) || !goal.active(g, pi)) {
                still.remove(id);
                stuckSince.remove(id);
                lastDistance.remove(id);
                continue;
            }
            double d = goal.distance(g, pi);
            Double prev = lastDistance.put(id, d);
            if (replanWhy == null) replanWhy = stageChanged(goal, prev, d);
            if (goal.waiting(g, pi)) {
                still.put(id, 0);
                stuckSince.remove(id);
                noOtherTarget.remove(id);
                continue;
            }
            boolean same = prev != null && Math.abs(prev - d) < 1e-9 && !actedLastTurn.contains(id) && proposedLastTurn.contains(id) && d > 0;
            int k = same ? still.getOrDefault(id, 0) + 1 : 0;
            still.put(id, k);
            if (k == 0) {
                stuckSince.remove(id);
                noOtherTarget.remove(id);
                continue;
            }
            if (k == n) {
                stuckSince.put(id, g.year - n);
                boolean changed = goal.retarget(g, pi, planner.context());
                if (!changed) noOtherTarget.add(id);
                log.note(g, pi, "stuck: " + id + " since Y" + (g.year - n) + (changed ? " - re-targeted" : " - no other target: its write-off gets the stuck bonus"));
                if (replanWhy == null) replanWhy = id + " is stuck since Y" + (g.year - n) + " (the stored plan has no way out)";
            }
            if (k >= n) stuckIds.add(id);
            if (k >= 2 * n || (k >= n && noOtherTarget.contains(id))) {
                bonus.add(id);
                if (k == 2 * n) {
                    log.note(g, pi, "stuck: " + id + " since Y" + stuckSince.get(id) + " - its write-off gets the stuck bonus");
                    if (replanWhy == null) replanWhy = id + " is stuck since Y" + stuckSince.get(id) + ": its write-off gets the stuck bonus now";
                }
            }
        }
        planner.setStuck(stuckIds, bonus);
        actedLastTurn.clear();
        proposedLastTurn.clear();
    }

    private void progressCheck(GameState g) {
        watch.turnStart(g, pi);
        StringBuilder why = new StringBuilder();
        ProgressWatch.Stall st = watch.check(g, pi, planDemand > g.players.get(pi).aquas, ProgressWatch.plannedLater(plan, planTurn), why);
        planner.setStall(st);
        if (st == null) return;
        log.note(g, pi, "progress: " + why);
        if (replanWhy == null) replanWhy = "the seat is stalled (progress watch)";
    }

    private Set<String> activeIds(GameState g, MilestoneManager.Snapshot ms) {
        Set<String> out = new TreeSet<>();
        for (Goal goal : goals) if (!goal.isLeaf() && ms.allowGoal(goal.id()) && goal.active(g, pi)) out.add(goal.id());
        return out;
    }

    private static String aquasArrived(int planAquas, int demand, int now) {
        if (demand <= planAquas || now < demand) return null;
        return "the " + demand + " Aquas asked for are in the Bank now (" + planAquas + " when planned)";
    }

    private static String stageChanged(Goal goal, Double prev, double d) {
        if (goal.layer() != Goal.STRATEGIC || prev == null || Math.abs(prev - d) < 1 - 1e-9) return null;
        return goal.id() + (d < prev ? " completed a stage" : " lost a stage") + String.format(Locale.ROOT, " (distance %.2f -> %.2f) since the last Turn", prev, d);
    }

    private static String changedGoals(Set<String> planned, Set<String> now) {
        if (planned.equals(now)) return null;
        Set<String> woke = new TreeSet<>(now), gone = new TreeSet<>(planned);
        woke.removeAll(planned);
        gone.removeAll(now);
        return "the active goals changed since the plan" + (woke.isEmpty() ? "" : ": " + woke + " woke up") + (gone.isEmpty() ? "" : "; " + gone + " went away");
    }

    private static String stale(GoalPlanner.TurnPlan next, GameState g, int me, int fadeYears) {
        if (next.actions().isEmpty()) return "the stored Turn does nothing";
        if (fadeYears > 0 && Currency.yearsLeft(g) <= fadeYears && frozen(next.macroActions())) return "the stored Turn only fundraises (the Aquas fade)";
        return next.hand() != null && !next.hand().equals(GoalPlanner.sortedHand(g, me)) ? "the Hand is not the one planned with" : null;
    }

    private static boolean frozen(List<MacroAction> actions) {
        for (MacroAction a : actions) if (!a.isNothing() && !AquasLeaf.FUNDRAISE.equals(a.label())) return false;
        return true;
    }

    private static Set<String> changedDecks(Set<String> before, Set<String> now) {
        Set<String> out = new TreeSet<>();
        Set<String> diff = new HashSet<>(before);
        diff.addAll(now);
        Set<String> both = new HashSet<>(before);
        both.retainAll(now);
        diff.removeAll(both);
        for (String id : diff) {
            String deck = GameData.get().cards.deckOf(id);
            out.add(deck == null ? "contract" : deck);
        }
        return out;
    }

    private List<MacroAction> take() {
        if (plan.turns().isEmpty()) { plan = null; return List.of(); }
        GoalPlanner.TurnPlan tp = plan.turns().get(planTurn++);
        GoalPlanner.Scored best = null;
        for (GoalPlanner.Scored s : tp.actions()) if (best == null || s.score() > best.score()) best = s;
        lastGoal = best == null ? null : best.action().source();
        for (GoalPlanner.Scored s : tp.actions()) scoredOf.put(s.action(), s);
        List<MacroAction> out = tp.macroActions();
        for (MacroAction a : out) actedLastTurn.addAll(a.servedIds());
        if (!tp.decisions().isEmpty()) for (GoalPlanner.Scored s : tp.decisions().get(0).candidates()) proposedLastTurn.addAll(s.action().servedIds());
        if (!params.planner.planMemory || planTurn >= plan.turns().size()) plan = null;
        return out;
    }

    private String invalid(GoalPlanner.TurnPlan tp) {
        Simulator sim = new Simulator(channel.state(), pi, params);
        sim.setDecider(pv -> outOfTurn.decide(sim.state(), pi, pv, this, new ArrayList<>()));
        return dryRun(sim, pi, tp.macroActions());
    }

    private static final String INVARIANT = "invariant ";

    private static String dryRun(Simulator sim, int pi, List<MacroAction> actions) {
        for (MacroAction a : actions) {
            String why = a.invalid(sim.state(), pi);
            if (why != null) return a.label() + ": " + why;
            int hit = sim.hardViolations().size();
            try {
                boolean ok = a.run(sim);
                if (sim.hardViolations().size() > hit) return sim.hardViolations().get(hit) + " (" + a.label() + ")";
                if (!ok) return a.label() + " refused in the dry run: " + sim.lastRefusal();
                sim.resolvePending();
            } catch (IllegalStateException e) {
                return a.label() + ": " + e.getMessage();
            }
        }
        return null;
    }

    private void fulfilContract() {
        for (int guard = 0; guard < 4; guard++) {
            GameState g = channel.state();
            if (g.contracts == null || g.pending != null || g.move != null) return;
            Player p = g.players.get(pi);
            boolean did = false;
            for (Contracts.FulfillOpt f : Contracts.fulfillOptions(g, p)) {
                if (!f.ok()) continue;
                if (ops.exec(Cmd.of("contracts.fulfill", f.key(), f.idx())
                        .labeled("announce step " + (f.step() + 1) + "/" + f.steps() + (f.reached() ? " (back at the Bank)" : "")))) {
                    did = true;
                }
                break;
            }
            if (!did) return;
        }
    }

    /* ---------------------------------------------------------------- OutOfTurn.Advisor */

    @Override public double cardValue(GameState g, String cardId) {
        double v = 0.0;
        for (Goal goal : goals) v = Math.max(v, goal.cardValue(g, pi, cardId));
        return v;
    }

    @Override public boolean wantsCard(GameState g, String cardId, String deck) {
        return cardValue(g, cardId) > 0.0;
    }

    @Override public int freeAquas(GameState g, int seat) {
        return AquasLeaf.free(g, seat, planner.context(), null);
    }

    @Override public String wantedIdeology(GameState g) {
        return Politics.factionIdeology(g.players.get(pi));
    }

    @Override public boolean timepieceBusy(GameState g, int seat) {
        return g.contracts != null && g.players.get(seat).contract != null;
    }

    @Override public ContractEvaluator.Eval contractEval(GameState g, String cardId, String side, int maxYears) {
        return evaluator.evaluate(g, pi, cardId, side, maxYears, 0, 0);
    }
}
