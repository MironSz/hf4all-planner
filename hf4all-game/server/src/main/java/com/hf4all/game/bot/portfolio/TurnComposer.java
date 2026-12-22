package com.hf4all.game.bot.portfolio;

import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.ContractEvaluator;
import com.hf4all.game.bot.Features;
import com.hf4all.game.bot.Flight;
import com.hf4all.game.bot.FreeActions;
import com.hf4all.game.bot.GameOps;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.Routes;
import com.hf4all.game.bot.goals.ColonistUse;
import com.hf4all.game.bot.goals.FlareShelter;
import com.hf4all.game.bot.goals.Sungrazer;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Colonists;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Movement;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.Promotion;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Layer 4 — Turn Composer & Opportunistic Filler (Synergy Type 3):
 * <ol>
 *   <li>Runs unconditional {@link FreeActions} (Glitch repair, Glory pickup, Isotope FT->Fuel, Prospector free prospect/promote,
 *       Industrialist free industrialize/anchor).</li>
 *   <li>Executes Primary + compatible Parallel projects in safe intra-turn order.</li>
 *   <li>Fills any unused Turn capacity (unused Operation, idle Rocket, idle Freighter) using portfolio-wide {@link ShadowPrices}
 *       while respecting {@link Reservations}.</li>
 *   <li>Performs pre-{@code endTurn} safety checks (Flare Shelter, Kreutz perihelion escape, Budget Cuts trim) and ends the turn.</li>
 * </ol>
 */
public final class TurnComposer {

    private TurnComposer() {}

    /** Tracks intra-turn progress so mid-turn pending decisions (auctions) resume cleanly. */
    public static final class TurnSession {
        public final String key;
        public boolean freeStartDone;
        public final Set<String> executedProjectIds = new HashSet<>();
        public boolean fillerDone;
        public boolean safetyDone;
        public int colonistFreeActionsThisTurn;

        public TurnSession(String key) { this.key = key; }
    }

    public static void composeTurn(GameOps ops,
                                   TurnSession session,
                                   Regime reg,
                                   ShadowPrices sp,
                                   PortfolioConfig cfg,
                                   SpaceCraftHelper craft,
                                   ContractEvaluator contractEval,
                                   PortfolioScheduler scheduler,
                                   PortfolioScheduler.Schedule schedule) {
        int seat = ops.me();

        // 0. Close any stray unfinished movement
        if (ops.state().move != null) {
            ops.exec(Cmd.of("movement.end").labeled("finish open movement"));
            if (shouldYield(ops, seat)) return;
        }

        // 1. Start-of-turn Free Actions (including Prospector & Industrialist free actions + auto-boarding useful Colonists onto Rocket at Bank!)
        if (!session.freeStartDone) {
            runAllFreeActions(ops, session);
            if (reg.hasHomeBernal && ops.state().players.get(seat).stacks.rocket != null
                    && StateOps.atBank(ops.state().players.get(seat), ops.state().players.get(seat).stacks.rocket.node)) {
                FactoryBuilders.boardHelpfulColonistsAtBank(ops, Set.of("prospector", "industrialist", "miner", "engineer"));
            }
            session.freeStartDone = true;
            if (shouldYield(ops, seat)) return;
        }

        // 2. Execute scheduled Portfolio projects (Primary + Parallels)
        List<MpcProject> ordered = orderProjectsForTurn(schedule);
        for (MpcProject proj : ordered) {
            if (session.executedProjectIds.contains(proj.id())) continue;
            // Guard against double-Operation when resuming after a mid-turn pending decision (D1b)
            if (proj.usesOperationThisTurn() && ops.state().turn != null && ops.state().turn.op != null) {
                session.executedProjectIds.add(proj.id());
                continue;
            }
            // Guard against moving a Rocket twice (H1b)
            if (proj.requiredSlots().contains("rocket") && !proj.usesOperationThisTurn()
                    && ops.state().turn != null && StateOps.hasMoved(ops.state(), "rocket")) {
                session.executedProjectIds.add(proj.id());
                continue;
            }
            session.executedProjectIds.add(proj.id());

            boolean ok;
            try {
                ok = proj.executor().execute(ops);
            } catch (RuntimeException e) {
                ok = false;
            }
            if (shouldYield(ops, seat)) return;

            if (ops.state().move != null) {
                ops.exec(Cmd.of("movement.end").labeled("close movement after " + proj.id()));
                if (shouldYield(ops, seat)) return;
            }

            runAllFreeActions(ops, session);
            if (shouldYield(ops, seat)) return;

            if (!ok && proj == schedule.primary() && ops.lastRefusal() != null) {
                scheduler.markFailed(proj.id(), ops.state().turnNo);
            }
        }

        // 3. Synergy Type 3: Opportunistic Filler for unused Operation / idle Rocket / idle Freighter
        if (!session.fillerDone) {
            session.fillerDone = true;
            fillUnusedOperation(ops, reg, sp, cfg, contractEval, schedule.reservations());
            if (shouldYield(ops, seat)) return;

            fillIdleRocket(ops, reg, sp, cfg, craft);
            if (shouldYield(ops, seat)) return;

            fillIdleFreighter(ops, sp, cfg, craft);
            if (shouldYield(ops, seat)) return;

            runAllFreeActions(ops, session);
            if (shouldYield(ops, seat)) return;
        }

        // 4. Pre-endTurn Safety (Kreutz perihelion escape, Solar Flare shelter, Budget Cuts trim)
        if (!session.safetyDone) {
            session.safetyDone = true;
            preEndTurnSafety(ops, reg, sp, cfg, craft, schedule.reservations());
            if (shouldYield(ops, seat)) return;
        }

        // 5. End Turn
        if (ops.state().move != null) {
            ops.exec(Cmd.of("movement.end").labeled("close movement before endTurn"));
            if (shouldYield(ops, seat)) return;
        }
        if (ops.state().current == seat && ops.state().pending == null && ops.state().gameOver == null) {
            ops.exec(Cmd.of("events.endTurn").labeled("end turn"));
        }
    }

    private static boolean shouldYield(GameOps ops, int seat) {
        GameState g = ops.state();
        return g.gameOver != null || g.pending != null || g.current != seat;
    }

    private static List<MpcProject> orderProjectsForTurn(PortfolioScheduler.Schedule schedule) {
        List<MpcProject> all = schedule.allProjects();
        List<MpcProject> out = new ArrayList<>(all.size());
        // Non-Rocket Operation prep first, then Primary, then remaining Parallels
        for (MpcProject p : all) {
            if (!p.requiredSlots().contains("rocket") && p.usesOperationThisTurn()) out.add(p);
        }
        for (MpcProject p : all) {
            if (!out.contains(p) && p == schedule.primary()) out.add(p);
        }
        for (MpcProject p : all) {
            if (!out.contains(p)) out.add(p);
        }
        return out;
    }

    /* ---------------------------------------------------------------- Free Actions (incl. Colonists) */

    public static void runAllFreeActions(GameOps ops, TurnSession session) {
        int seat = ops.me();
        if (shouldYield(ops, seat) || ops.state().move != null) return;

        FreeActions.glitchRepairs(ops);
        if (shouldYield(ops, seat)) return;

        FreeActions.gloryPickup(ops);
        if (shouldYield(ops, seat)) return;

        FreeActions.isotopeFuel(ops);
        if (shouldYield(ops, seat)) return;

        session.colonistFreeActionsThisTurn += FreeActions.freeProspects(ops);
        if (shouldYield(ops, seat)) return;

        session.colonistFreeActionsThisTurn += FreeActions.freePromotions(ops);
        if (shouldYield(ops, seat)) return;

        session.colonistFreeActionsThisTurn += runFreeIndustrialistActions(ops);
        if (shouldYield(ops, seat)) return;

        // Proactively board idle Prospector/Industrialist Colonists colocated with Rocket at Bank or Anchored Bernal (maximizes 2C1 free actions!)
        boardColocatedActionColonists(ops);
        if (shouldYield(ops, seat)) return;

        FreeActions.gloryPickup(ops);
    }

    private static void boardColocatedActionColonists(GameOps ops) {
        GameState g = ops.state();
        int seat = ops.me();
        if (shouldYield(ops, seat) || g.move != null) return;
        Player p = g.players.get(seat);
        Stack r = p.stacks.rocket;
        if (r == null || r.node == null || r.cards.isEmpty()) return;
        // Don't overload a Rocket actively carrying a 2nd Bernal card or already heavy!
        if (BernalStack.indexOfCard(r.cards) >= 0) return;
        int curDry = r.fuel != null ? r.fuel.dry : StateOps.cargoMass(p, "rocket");
        if (curDry >= 15) return;
        Set<String> want = Set.of("prospector", "industrialist", "miner", "engineer");
        Set<String> have = new HashSet<>();
        for (CardInst c : r.cards) {
            if (Colonists.isColonist(c) && Cards.stats(c) != null && Cards.stats(c).profession != null) {
                have.add(Cards.stats(c).profession);
            }
        }
        if (have.containsAll(want)) return;
        for (String key : StateOps.STACKS) {
            if ("rocket".equals(key)) continue;
            Stack s = p.stacks.get(key);
            if (s == null || s.cards.isEmpty() || !r.node.equals(StateOps.stackNode(p, key))) continue;
            for (int i = 0; i < s.cards.size(); i++) {
                CardInst c = s.cards.get(i);
                if (!Colonists.isColonist(c)) continue;
                String prof = Cards.stats(c).profession;
                if (prof != null && want.contains(prof) && !have.contains(prof) && curDry + Cards.massOf(c) <= 16) {
                    if (ops.exec(Cmd.of("actions.transfer", key, "rocket", List.of(i), 0, 0)
                            .labeled("board " + prof + " onto Rocket for 2C1 free actions"))) {
                        have.add(prof);
                        curDry += Cards.massOf(c);
                        break;
                    }
                }
            }
        }
    }

    private static int runFreeIndustrialistActions(GameOps ops) {
        int count = 0;
        int seat = ops.me();
        for (int guard = 0; guard < 4; guard++) {
            GameState g = ops.state();
            if (shouldYield(ops, seat) || g.move != null) return count;
            Player p = g.players.get(seat);
            boolean acted = false;

            // 1. Free Industrialize (Industrialist 2C1c or Jellybots)
            List<Operations.IndustrializeOpt> indOpts = Operations.industrializeOptions(g);
            for (int i = 0; i < indOpts.size(); i++) {
                Operations.IndustrializeOpt opt = indOpts.get(i);
                if (!Boolean.TRUE.equals(opt.free)) continue;
                if (FactoryBuilders.executeSafeIndustrialize(ops, i)) {
                    count++;
                    acted = true;
                    break;
                }
            }
            if (acted) continue;

            // 2. Free Anchor of a Bernal at Home Orbit or any valid Dirtside anchorage with Colocated Industrialist
            for (String bk : BernalStack.KEYS) {
                boolean push = StateOps.hasPowersat(g, p);
                BernalStack.AnchorOpt ao = BernalStack.anchorOpt(g, p, bk, push);
                if (ao == null || !ao.ok || ao.node == null) continue;
                if (!ColonistUse.freeIndustrialist(g, seat, ao.node)) continue;
                boolean isHome = ao.home;
                boolean validDirtside = !isHome && !ao.dirtsides.isEmpty();
                if ((isHome && !BernalStack.hasHome(p)) || validDirtside) {
                    if (ops.exec(Cmd.of("ops.anchor", ao.key, push, true, false)
                            .labeled("Industrialist free anchor of " + ao.key + " at " + GameData.get().map.name(ao.node)))) {
                        count++;
                        acted = true;
                        break;
                    }
                }
            }
            if (!acted) break;
        }
        return count;
    }

    /* ---------------------------------------------------------------- Synergy Type 3: Opportunistic Filler */

    private static void fillUnusedOperation(GameOps ops, Regime reg, ShadowPrices sp, PortfolioConfig cfg,
                                            ContractEvaluator contractEval, Reservations res) {
        GameState g = ops.state();
        int seat = ops.me();
        if (shouldYield(ops, seat) || g.move != null || g.turn == null || g.turn.op != null) return;
        Player p = g.players.get(seat);

        // 1. Mandatory GW Isotope Refuel if Operational GW has < 3 IF
        if (FreeActions.isotopeRefuel(ops)) return;

        // 2. Paid Promotion of any ready Bernal/Card right here
        List<Promotion.Opt> promOpts = Promotion.options(g);
        for (int i = 0; i < promOpts.size(); i++) {
            Promotion.Opt o = promOpts.get(i);
            if (o.owner != null || o.block != null) continue;
            Stack st = p.stacks.get(o.key);
            if (st == null || o.idx < 0 || o.idx >= st.cards.size()) continue;
            CardInst c = st.cards.get(o.idx);
            boolean free = ColonistUse.freeProspector(g, seat, o.node);
            if (ops.exec(Cmd.of("ops.promote", i, null, free)
                    .labeled("opportunistic promote " + GameData.get().cards.def(c.id).front().name))) return;
        }

        // 3. Immediate Safe Industrialize if Rocket stands on an unindustrialized claimed site with a kit
        List<Operations.IndustrializeOpt> indOpts = Operations.industrializeOptions(g);
        for (int i = 0; i < indOpts.size(); i++) {
            if (FactoryBuilders.executeSafeIndustrialize(ops, i)) return;
        }

        // 4. Immediate Prospect on/above an unclaimed site
        Stack rocket = p.stacks.rocket;
        if (rocket != null && rocket.node != null) {
            Site site = g.sites.get(rocket.node);
            if (site != null && site.claim == null && !site.busted) {
                Integer pOpt = FreeActions.prospectOption(g, seat, rocket.node);
                if (pOpt != null && ops.exec(Cmd.of("ops.prospect", pOpt, List.of(rocket.node), g.firstPlayer == seat, null, null, false)
                        .labeled("opportunistic prospect " + GameData.get().map.name(rocket.node)))) return;
            }
            Integer rayOpt = FreeActions.raygunOption(g, seat, "rocket");
            if (rayOpt != null) {
                List<Operations.ProspectOpt> allP = Operations.prospectOptions(g);
                if (rayOpt < allP.size()) {
                    List<String> targets = new ArrayList<>();
                    for (String tid : allP.get(rayOpt).targets) {
                        if (!Operations.isLuna(tid) || g.firstPlayer == seat) targets.add(tid);
                    }
                    if (!targets.isEmpty() && ops.exec(Cmd.of("ops.prospect", rayOpt, targets, g.firstPlayer == seat, null, targets, false)
                            .labeled("opportunistic raygun prospect " + targets.size() + " sites"))) return;
                }
            }
        }

        // 5. Research highest demand-aggregated deck top (Synergy Type 1 + Type 3!)
        int patentCount = Contracts.patentHand(p);
        boolean handSafe = !(reg.budgetCutsNextYear && patentCount >= 2) && patentCount < 5;
        int freeAquas = res.freeAquas(p.aquas);
        if (handSafe && (freeAquas >= 1 || p.aquas >= 2)) {
            String bestDeck = null;
            double bestUtil = 0.85;
            for (var entry : g.decks.entrySet()) {
                List<String> dCards = entry.getValue();
                if (dCards == null || dCards.isEmpty()) continue;
                double u = sp.cardUtility(dCards.get(0));
                if (u > bestUtil) {
                    bestUtil = u;
                    bestDeck = entry.getKey();
                }
            }
            if (bestDeck != null && CoreBuilders.executeResearch(ops, bestDeck, res.reservedCardIds())) return;
        }

        // 6. Start a profitable M4 Contract auction if timepiece free and Rocket at Bank
        if (reg.m4 && p.contract == null && contractEval != null
                && rocket != null && StateOps.atBank(p, rocket.node) && g.contracts != null && g.contracts.decks != null) {
            String bestDeck = null;
            ContractEvaluator.Eval bestEval = null;
            for (var entry : g.contracts.decks.entrySet()) {
                List<String> stack = entry.getValue();
                if (stack == null || stack.isEmpty()) continue;
                String cid = stack.get(0);
                String side = Contracts.deckSide(g, entry.getKey(), cid);
                if (side == null) continue;
                int startBid = Contracts.startBid(g);
                if (startBid <= 0) continue;
                ContractEvaluator.Eval ev = contractEval.evaluate(g, seat, cid, side, startBid, 0, res.reservedAquas());
                if (ev.ok() && ev.utility() >= 2.0 && startBid >= ev.safeDeadline()) {
                    if (bestEval == null || ev.utility() > bestEval.utility()) {
                        bestEval = ev;
                        bestDeck = entry.getKey();
                    }
                }
            }
            if (bestDeck != null && bestEval != null) {
                if (ops.exec(Cmd.of("contracts.startAuction", bestDeck)
                        .labeled("opportunistic contract auction " + bestEval.name())
                        .withEvidence(bestEval))) return;
            }
        }

        // 7. Income or Free Market sale of unreserved spare cards (respecting Budget Cuts & Honor!)
        if (CoreBuilders.executeIncomeOrSell(ops, res.reservedCardIds())) return;

        // 8. Smart Fundraise fallback
        CoreBuilders.executeSmartFundraise(ops);
    }

    private static void fillIdleRocket(GameOps ops, Regime reg, ShadowPrices sp, PortfolioConfig cfg, SpaceCraftHelper craft) {
        GameState g = ops.state();
        int seat = ops.me();
        if (shouldYield(ops, seat) || g.move != null || g.turn == null) return;
        if (StateOps.hasMoved(g, "rocket")) return;
        Player p = g.players.get(seat);
        Stack rocket = p.stacks.rocket;
        if (rocket == null || rocket.cards.isEmpty() || rocket.node == null) return;

        // If carrying a Glory chit away from Bank -> fly home to Parade!
        CardInst crew = Features.crewCard(p);
        boolean crewOnRocket = crew != null && rocket.cards.stream().anyMatch(c -> c.uid == crew.uid);
        String bank = StateOps.bankNode(p);
        int curSteps = rocket.fuel == null ? 0 : FuelTrack.fuelSteps(rocket.fuel);
        if (crewOnRocket && crew.glory != null && !StateOps.atBank(p, rocket.node)) {
            Routes rts = craft.routesTo(g, seat, "rocket", bank, 0);
            RoutePlan home = craft.bestRoute(rts, bank, rocket, curSteps, sp, null, cfg.maxBeltLossP);
            if (home != null && home.legNow() != null
                    && (home.hazards == 0 || com.hf4all.game.engine.Actions.finaoPurse(g, p, false) >= home.hazards * com.hf4all.game.engine.Actions.finaoCost(g, p))) {
                Integer engUid = craft.engineUidForLeg(g, seat, "rocket", home.legNow(), 0);
                if (engUid != null) {
                    Flight.fly(ops, null, "rocket", home.legNow(), engUid);
                    return;
                }
            }
        }

        // If Rocket carries a Prospector away from Bank -> quick 1-turn ClaimTour to a nearby high-value unclaimed site!
        boolean hasProsp = rocket.cards.stream().anyMatch(c -> Colonists.isColonist(c) && "prospector".equals(Cards.stats(c).profession));
        if (hasProsp && !StateOps.atBank(p, rocket.node) && curSteps > 0) {
            Routes rts = craft.routesOf(g, seat, "rocket", 0);
            GameMap map = GameData.get().map;
            RoutePlan bestPlan = null;
            double bestVal = 0.0;
            int finaoPurse = com.hf4all.game.engine.Actions.finaoPurse(g, p, false);
            int finaoEach = com.hf4all.game.engine.Actions.finaoCost(g, p);
            for (String sid : StateOps.siteIds(g)) {
                Site st = g.sites.get(sid);
                if (st != null && (st.claim != null || st.busted)) continue;
                if (Operations.isLuna(sid) && g.firstPlayer != seat) continue;
                GameMap.Node n = map.node(sid);
                if (n == null || n.water < 2) continue;
                RoutePlan rp = craft.bestRoute(rts, sid, rocket, curSteps, sp, null, cfg.maxBeltLossP);
                if (rp == null || rp.turns > 1 || rp.legNow() == null) continue;
                if (rp.hazards > 0 && finaoPurse < rp.hazards * finaoEach) continue;
                if (!SpaceCraftHelper.canLiftOffAfter(g, seat, rocket, sid, curSteps - rp.fuelSpent)) continue;
                double val = sp.siteFactoryValue(sid, false) - rp.fuelSpent * 0.25;
                if (val > bestVal) { bestVal = val; bestPlan = rp; }
            }
            if (bestPlan != null) {
                Integer engUid = craft.engineUidForLeg(g, seat, "rocket", bestPlan.legNow(), 0);
                if (engUid != null) Flight.fly(ops, null, "rocket", bestPlan.legNow(), engUid);
            }
        }
    }

    private static void fillIdleFreighter(GameOps ops, ShadowPrices sp, PortfolioConfig cfg, SpaceCraftHelper craft) {
        GameState g = ops.state();
        int seat = ops.me();
        if (shouldYield(ops, seat) || g.move != null || g.turn == null) return;
        if (StateOps.hasMoved(g, "freighter")) return;
        Player p = g.players.get(seat);
        Stack fr = p.stacks.freighter;
        if (fr == null || fr.cards.isEmpty() || fr.node == null) return;
        String bank = StateOps.bankNode(p);
        int curSteps = fr.fuel == null ? 0 : FuelTrack.fuelSteps(fr.fuel);
        if (!StateOps.atBank(p, fr.node) && fr.cards.size() >= 2 && curSteps > 0) {
            Routes rts = craft.routesTo(g, seat, "freighter", bank, 0);
            RoutePlan rp = craft.bestRoute(rts, bank, fr, curSteps, sp, null, cfg.maxBeltLossP);
            if (rp != null && rp.legNow() != null) {
                Integer engUid = craft.engineUidForLeg(g, seat, "freighter", rp.legNow(), 0);
                if (engUid != null) Flight.fly(ops, null, "freighter", rp.legNow(), engUid);
            }
        }
    }

    /* ---------------------------------------------------------------- Pre-EndTurn Safety */

    private static void preEndTurnSafety(GameOps ops, Regime reg, ShadowPrices sp, PortfolioConfig cfg,
                                         SpaceCraftHelper craft, Reservations res) {
        GameState g = ops.state();
        int seat = ops.me();
        if (shouldYield(ops, seat) || g.move != null) return;
        Player p = g.players.get(seat);

        // 1. Kreutz Sungrazer perihelion escape
        String kreutz = Sungrazer.node();
        if (kreutz != null && Sungrazer.yearsToMelt(g) == 0) {
            Stack r = p.stacks.rocket;
            if (r != null && kreutz.equals(r.node) && !StateOps.hasMoved(g, "rocket")) {
                escapeOneStep(ops, "rocket");
                if (shouldYield(ops, seat)) return;
            }
        }

        // 2. Solar Flare Shelter before red Event Roll
        if (FlareShelter.flareComing(g, seat)) {
            Stack r = p.stacks.rocket;
            if (r != null && r.node != null && !r.cards.isEmpty()
                    && !StateOps.hasMoved(g, "rocket")
                    && FlareShelter.exposed(p, r.cards, r.node, cfg.flareSafeRad) > 0) {
                seekFlareShelter(ops, p, "rocket", sp, cfg, craft);
                if (shouldYield(ops, seat)) return;
            }
        }

        // 3. Budget Cuts hand trim if still over limit and Operation unused
        g = ops.state();
        if (reg.budgetCutsNextYear && g.turn != null && g.turn.op == null && Contracts.patentHand(g.players.get(seat)) > 2) {
            CoreBuilders.executeIncomeOrSell(ops, res.reservedCardIds());
        }
    }

    private static void escapeOneStep(GameOps ops, String stackKey) {
        if (!ops.exec(Cmd.of("movement.begin", stackKey).labeled("emergency liftoff from Kreutz"))) return;
        GameState g = ops.state();
        if (g.move == null) return;
        for (Movement.MoveOption o : Movement.options(g)) {
            if (o.legal && !Boolean.TRUE.equals(o.cantStop)) {
                ops.exec(Cmd.of("movement.step", o.to).labeled("escape Kreutz to " + o.to));
                break;
            }
        }
        if (ops.state().move != null) ops.exec(Cmd.of("movement.end").labeled("end Kreutz escape"));
    }

    private static void seekFlareShelter(GameOps ops, Player p, String stackKey, ShadowPrices sp,
                                         PortfolioConfig cfg, SpaceCraftHelper craft) {
        GameState g = ops.state();
        GameMap map = GameData.get().map;
        Stack s = p.stacks.get(stackKey);
        if (s == null || s.node == null) return;
        int curSteps = s.fuel == null ? 0 : FuelTrack.fuelSteps(s.fuel);
        if (curSteps <= 0) return;

        Routes rts = craft.routesOf(g, ops.me(), stackKey, 0);
        List<String> candidates = new ArrayList<>();
        candidates.add(map.leo);
        if (GameData.get().rules.cycler != null) candidates.add(GameData.get().rules.cycler);
        for (String bk : BernalStack.KEYS) {
            Stack bs = p.stacks.get(bk);
            if (bs != null && BernalStack.isAnchored(bs) && bs.node != null) candidates.add(bs.node);
        }
        for (GameMap.Route route : map.routes(s.node)) {
            if (FlareShelter.sheltered(p, route.to)) candidates.add(route.to);
        }
        RoutePlan best = null;
        for (String target : candidates) {
            if (target == null || target.equals(s.node)) continue;
            RoutePlan rp = craft.bestRoute(rts, target, s, curSteps, sp, null, cfg.maxBeltLossP);
            if (rp != null && rp.turns <= 1 && rp.legNow() != null) {
                if (best == null || rp.fuelSpent < best.fuelSpent) best = rp;
            }
        }
        if (best != null) {
            Integer engUid = craft.engineUidForLeg(g, ops.me(), stackKey, best.legNow(), 0);
            if (engUid != null) Flight.fly(ops, null, stackKey, best.legNow(), engUid);
        }
    }
}
