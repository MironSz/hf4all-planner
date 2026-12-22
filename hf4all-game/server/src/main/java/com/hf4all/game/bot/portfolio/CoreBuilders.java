package com.hf4all.game.bot.portfolio;

import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.Engines;
import com.hf4all.game.bot.EpicHazards;
import com.hf4all.game.bot.Flight;
import com.hf4all.game.bot.FuelPump;
import com.hf4all.game.bot.GameOps;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.Routes;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Actions;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.CardStats;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Colonists;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Core Project Builders:
 * <ol>
 *   <li>{@link #buildRecovery} — Emergency recovery for stuck/dead rockets or unanchored Bernals.</li>
 *   <li>{@link #buildHomeBernal} — Anchoring the Home Bernal early (unlocks privilege, +1 Aqua/turn, Colonist #1).</li>
 *   <li>{@link #buildShipUpgrades} — Assembling/upgrading the Rocket at Bank or via ShipTrip ET-remake at a Factory.</li>
 * </ol>
 */
public final class CoreBuilders {

    private CoreBuilders() {}

    /* ================================================================ 1. RECOVERY */

    public static List<MpcProject> buildRecovery(GameState g, int seat, Regime regime, ShadowPrices prices, SpaceCraftHelper craft) {
        List<MpcProject> out = new ArrayList<>();
        Player p = g.players.get(seat);

        // Case A: Dead Rocket sitting on an own Factory (blocks the single Rocket slot!)
        if (craft.isDeadRocketAtFactory(g, seat)) {
            Stack r = p.stacks.rocket;
            String outKey = SpaceCraftHelper.freeOutpostKey(p);
            String clearableOutpost = outKey == null ? findClearableOutpost(g, p) : null;
            boolean hasDecommable = false;
            for (CardInst c : r.cards) {
                if (c.crew == null && !Colonists.isHuman(g, c) && !com.hf4all.game.engine.Contracts.isContractCard(c)) {
                    hasDecommable = true;
                    break;
                }
            }
            if (outKey != null || clearableOutpost != null || hasDecommable) {
                Set<Integer> uids = uidsOf(r);
                MpcProject.TurnExecutor exec = ops -> {
                    Player mp = ops.state().players.get(ops.me());
                    Stack mr = mp.stacks.rocket;
                    if (mr == null) return false;
                    String okNow = outKey;
                    if (okNow == null && clearableOutpost != null) {
                        Stack os = mp.stacks.get(clearableOutpost);
                        if (os != null) {
                            for (int i = os.cards.size() - 1; i >= 0; i--) {
                                ops.exec(Cmd.of("actions.voluntaryDecommission", clearableOutpost, i).labeled("clear abandoned outpost " + clearableOutpost));
                            }
                            okNow = SpaceCraftHelper.freeOutpostKey(ops.state().players.get(ops.me()));
                        }
                    }
                    if (okNow != null) {
                        mr = ops.state().players.get(ops.me()).stacks.rocket;
                        if (mr != null && mr.fuel != null && FuelTrack.fuelSteps(mr.fuel) > 0 && !"dirt".equals(mr.fuel.grade)) {
                            int wf = wholeFts(mr);
                            if (wf > 0) ops.exec(Cmd.of("actions.fuelToFt", wf, "rocket").labeled("save fuel before parking dead rocket"));
                        }
                        return ops.exec(Cmd.of("actions.swapRocket", okNow).labeled("park dead rocket as " + okNow + " to free Rocket slot"));
                    }
                    // Decommission non-human cards to Hand to clear slot
                    boolean any = false;
                    for (int i = mr.cards.size() - 1; i >= 0; i--) {
                        CardInst c = mr.cards.get(i);
                        if (c.crew == null && !Colonists.isHuman(ops.state(), c) && !com.hf4all.game.engine.Contracts.isContractCard(c)) {
                            if (ops.exec(Cmd.of("actions.voluntaryDecommission", "rocket", i).labeled("scrap dead rocket card"))) any = true;
                        }
                    }
                    return any;
                };
                out.add(new MpcProject(
                        "recover:dead-rocket", MpcProject.Kind.RECOVER, MpcProject.PriorityClass.EMERGENCY,
                        "Free dead Rocket slot at " + GameData.get().map.name(r.node), r.node,
                        Set.of("rocket"), Set.of(), uids, 0, 0,
                        8.0, 4.0, 0.0, 1, 0, false, exec,
                        s -> s.players.get(seat).stacks.rocket == null ? "freed" : s.players.get(seat).stacks.rocket.node));
            }
        }

        // Case B: Stuck Rocket in open space / foreign site
        if (craft.isStuck(g, seat, "rocket")) {
            Stack r = p.stacks.rocket;
            // Variant 1: Can we fly to an ISRU refuel site?
            String isruSite = findReachableIsruSite(g, seat, r, craft);
            if (isruSite != null) {
                Routes routes = craft.routesTo(g, seat, "rocket", isruSite, 0);
                RoutePlan rp = routes != null ? routes.best(isruSite) : null;
                if (rp != null && rp.legNow() != null) {
                    RoutePlan.Leg leg = rp.legNow();
                    Integer engUid = craft.engineUidForLeg(g, seat, "rocket", leg, 0);
                    out.add(new MpcProject(
                            "recover:water:" + isruSite, MpcProject.Kind.RECOVER, MpcProject.PriorityClass.EMERGENCY,
                            "Fly stuck Rocket to ISRU refuel at " + GameData.get().map.name(isruSite), isruSite,
                            Set.of("rocket"), Set.of(), uidsOf(r), rp.hazards * Actions.finaoCost(g, p), 0,
                            prices.writeOffCost(r), 2.0, 0.0, rp.turns + 1, 1, false,
                            ops -> engUid != null && Flight.fly(ops, null, "rocket", leg, engUid) != Flight.Outcome.NOT_STARTED,
                            s -> stackLoc(s, seat, "rocket")));
                }
            }
            // Variant 2: Drop heavy cargo so Crew / lightweight Rocket can fly home, or park as Outpost, or write-off
            if (out.isEmpty()) {
                String outKey = SpaceCraftHelper.freeOutpostKey(p);
                boolean hasDecommable = false;
                for (CardInst c : r.cards) {
                    if (c.crew == null && !Colonists.isHuman(g, c) && !com.hf4all.game.engine.Contracts.isContractCard(c)) {
                        hasDecommable = true;
                        break;
                    }
                }
                // Check if an abandoned outpost can be cleared to free a slot for swapRocket
                String clearableOutpost = outKey == null ? findClearableOutpost(g, p) : null;
                if (outKey != null || hasDecommable || clearableOutpost != null) {
                    out.add(new MpcProject(
                            "recover:unstick-rocket", MpcProject.Kind.RECOVER, MpcProject.PriorityClass.EMERGENCY,
                            "Recover stuck Rocket at " + GameData.get().map.name(r.node), r.node,
                            Set.of("rocket"), Set.of(), Set.of(), 0, 0,
                            4.0, 2.0, 0.0, 1, 0, false,
                            ops -> recoverStuckRocket(ops, outKey, clearableOutpost),
                            s -> stackLoc(s, seat, "rocket")));
                }
            }
        }

        return out;
    }

    private static String findClearableOutpost(GameState g, Player p) {
        for (String ok : List.of("out1", "out2")) {
            Stack os = p.stacks.get(ok);
            if (os == null || os.cards.isEmpty()) continue;
            // Only clear an Outpost that has NO Crew, NO Human Colonist, NO Bernal, and NO Contract card
            boolean safe = true;
            for (CardInst c : os.cards) {
                if (c.crew != null || Colonists.isHuman(g, c) || BernalStack.isBernalCard(c)
                        || com.hf4all.game.engine.Contracts.isContractCard(c)) {
                    safe = false;
                    break;
                }
            }
            if (safe) return ok;
        }
        return null;
    }

    private static boolean recoverStuckRocket(GameOps ops, String outKey, String clearableOutpost) {
        GameState g = ops.state();
        Player p = g.players.get(ops.me());
        Stack r = p.stacks.rocket;
        if (r == null) return false;
        // CRITICAL: If Rocket carries our irreplaceable Crew AND still has fuel steps, first try shedding heavy non-crew cargo
        // so Crew can fly itself home instead of stranding Crew permanently in out1!
        boolean hasCrew = r.cards.stream().anyMatch(c -> c.crew != null);
        int fuelSteps = r.fuel != null ? FuelTrack.fuelSteps(r.fuel) : 0;
        if (hasCrew && fuelSteps > 0) {
            boolean shedAny = false;
            for (int i = r.cards.size() - 1; i >= 0; i--) {
                CardInst c = r.cards.get(i);
                if (c.crew == null && !Colonists.isHuman(ops.state(), c) && !com.hf4all.game.engine.Contracts.isContractCard(c)
                        && !BernalStack.isBernalCard(c)) {
                    if (ops.exec(Cmd.of("actions.voluntaryDecommission", "rocket", i).labeled("shed cargo so Crew can fly home"))) shedAny = true;
                }
            }
            if (shedAny) return true;
        }
        // If both Outpost slots are full, first clear a safe non-human Outpost so swapRocket can rescue us!
        if (outKey == null && clearableOutpost != null) {
            Stack os = p.stacks.get(clearableOutpost);
            if (os != null) {
                for (int i = os.cards.size() - 1; i >= 0; i--) {
                    ops.exec(Cmd.of("actions.voluntaryDecommission", clearableOutpost, i).labeled("clear abandoned outpost " + clearableOutpost));
                }
                outKey = SpaceCraftHelper.freeOutpostKey(ops.state().players.get(ops.me()));
            }
        }
        // First try parking as Outpost so a new Rocket can be built at the Bank
        if (outKey != null) {
            r = ops.state().players.get(ops.me()).stacks.rocket;
            if (r != null && r.fuel != null && FuelTrack.fuelSteps(r.fuel) > 0 && !"dirt".equals(r.fuel.grade)) {
                int wf = wholeFts(r);
                if (wf > 0) ops.exec(Cmd.of("actions.fuelToFt", wf, "rocket").labeled("save fuel into FTs"));
            }
            if (ops.exec(Cmd.of("actions.swapRocket", outKey).labeled("park stuck Rocket as " + outKey))) return true;
        }
        // Otherwise voluntarily decommission non-human cards to Hand
        boolean any = false;
        r = ops.state().players.get(ops.me()).stacks.rocket;
        if (r == null) return false;
        for (int i = r.cards.size() - 1; i >= 0; i--) {
            CardInst c = r.cards.get(i);
            if (c.crew == null && !Colonists.isHuman(ops.state(), c) && !com.hf4all.game.engine.Contracts.isContractCard(c)) {
                if (ops.exec(Cmd.of("actions.voluntaryDecommission", "rocket", i).labeled("write off stuck card"))) any = true;
            }
        }
        return any;
    }

    private static String findReachableIsruSite(GameState g, int seat, Stack r, SpaceCraftHelper craft) {
        int bestIsru = bestOperationalIsru(g, r);
        if (bestIsru > 4) return null;
        Routes routes = craft.routesOf(g, seat, "rocket", 0);
        if (routes == null) return null;
        var map = GameData.get().map;
        String best = null;
        int bestTurns = 99;
        for (String nid : routes.reachable()) {
            var n = map.node(nid);
            if (n == null || !n.isSite() || n.water < bestIsru) continue;
            RoutePlan rp = routes.best(nid);
            if (rp != null && rp.turns < bestTurns) { bestTurns = rp.turns; best = nid; }
        }
        return best;
    }

    /* ================================================================ 2. HOME BERNAL */

    public static MpcProject buildHomeBernal(GameState g, int seat, Regime regime, ShadowPrices prices, SpaceCraftHelper craft) {
        if (!regime.m2 || regime.hasHomeBernal) return null;
        // If we already have >= 2 Factories and an unanchored Bernal flying to a Colony Promotion Orbit (HomeLab!), don't drag it back to Earth!
        if (regime.factoryCount >= 2 && regime.colonyCount >= 1) {
            Player mp = g.players.get(seat);
            for (String bk : BernalStack.KEYS) {
                Stack bs = mp.stacks.get(bk);
                if (bs != null && !bs.cards.isEmpty() && !BernalStack.isAnchored(bs) && !GameData.get().map.leo.equals(bs.node)) {
                    return null;
                }
            }
        }
        Player p = g.players.get(seat);
        CardDb db = GameData.get().cards;
        double value = prices.cfg().homeBernalValue + Math.min(20, regime.yearsLeft) * 0.25;

        // Stage A: Unanchored Bernal already in space!
        for (String bk : BernalStack.KEYS) {
            Stack bs = p.stacks.get(bk);
            if (bs == null || bs.cards.isEmpty() || BernalStack.isAnchored(bs)) continue;
            // Check if already in a free Home Orbit -> ANCHOR!
            if (BernalStack.isHomeOrbit(bs.node) && !SpaceCraftHelper.bernalOccupied(g, bs.node)) {
                boolean epic = com.hf4all.game.engine.BernalAbilities.anchoringNeedsEpicHazard(g, p, bk);
                int finao = epic ? Actions.epicFinaoCost(g, p) : 0;
                boolean freeInd = com.hf4all.game.bot.goals.ColonistUse.freeIndustrialist(g, seat, bs.node);
                boolean canPay = !epic || Actions.finaoPurse(g, p, true) >= finao;
                boolean push = StateOps.hasPowersat(g, p);
                BernalStack.AnchorOpt opt = BernalStack.anchorOpt(g, p, bk, push);
                if (opt.ok && canPay) {
                    MpcProject.TurnExecutor exec = ops -> {
                        // CRITICAL HF4 RULE (2B3a): Move Crew sitting in Rocket at LEO into LEO Stack first so Home Bernal anchoring carries Crew!
                        evacuateLeoCrewBeforeHomeAnchor(ops);
                        boolean useFree = com.hf4all.game.bot.goals.ColonistUse.freeIndustrialist(ops.state(), ops.me(), bs.node);
                        return ops.exec(Cmd.of("ops.anchor", bk, push, useFree, epic).labeled("anchor Home Bernal at " + GameData.get().map.name(bs.node)));
                    };
                    return new MpcProject(
                            "home-bernal", MpcProject.Kind.HOME_BERNAL, MpcProject.PriorityClass.PRIMARY,
                            "Anchor Home Bernal at " + GameData.get().map.name(bs.node), bs.node,
                            Set.of(bk), Set.of(), uidsOf(bs), finao, 0,
                            value, 6.0, 0.0, 1, freeInd ? 0 : 1, !freeInd, exec,
                            s -> BernalStack.hasHome(s.players.get(seat)) ? "anchored" : bs.node);
                }
                if (epic && !canPay) {
                    return fundraiseFor("home-bernal", MpcProject.Kind.HOME_BERNAL, "Save FINAO for Home Bernal anchor", finao, value, 2, Set.of(bk), Set.of());
                }
            }

            // Otherwise fly the Bernal from LEO / current Space to a free Home Orbit!
            List<String> orbits = SpaceCraftHelper.freeHomeOrbits(g);
            int maxTanks = StateOps.atBank(p, bs.node) ? Math.min(p.aquas, Math.max(0, FuelTrack.MAX_MASS - (bs.fuel == null ? 10 : bs.fuel.dry))) : 0;
            Routes routes = craft.routesOf(g, seat, bk, maxTanks);
            String bestOrb = null;
            RoutePlan bestRp = null;
            if (routes != null) {
                for (String orb : orbits) {
                    RoutePlan rp = craft.bestRoute(routes, orb, bs, bs.fuel == null ? 0 : FuelTrack.fuelSteps(bs.fuel), prices, null, prices.cfg().maxHomeBernalBeltP);
                    if (rp != null && (bestRp == null || rp.turns < bestRp.turns)) { bestRp = rp; bestOrb = orb; }
                }
            }
            if (bestRp != null && bestRp.legNow() != null) {
                RoutePlan.Leg leg = bestRp.legNow();
                int dry = bs.fuel != null ? bs.fuel.dry : Math.max(1, StateOps.cargoMass(p, bk));
                int curSteps = bs.fuel != null ? FuelTrack.fuelSteps(bs.fuel) : 0;
                int needTanks = ShadowPrices.tanksForSteps(dry, curSteps, Math.max(0, bestRp.fuelSpent - curSteps));
                int epicFinao = com.hf4all.game.engine.BernalAbilities.anchoringNeedsEpicHazard(g, p, bk) ? Actions.epicFinaoCost(g, p) : 0;
                int needAquas = needTanks + bestRp.hazards * Actions.finaoCost(g, p) + epicFinao;
                if (p.aquas >= needTanks + bestRp.hazards * Actions.finaoCost(g, p)) {
                    String targetOrb = bestOrb;
                    RoutePlan plan = bestRp;
                    Integer engUid = craft.engineUidForLeg(g, seat, bk, leg, needTanks);
                    MpcProject.TurnExecutor exec = ops -> {
                        if (needTanks > 0 && StateOps.atBank(ops.state().players.get(ops.me()), bs.node)) {
                            loadBankFuel(ops, bk, needTanks);
                        }
                        if (engUid == null) return false;
                        Flight.Outcome res = Flight.fly(ops, null, bk, leg, engUid);
                        if (res == Flight.Outcome.FLOWN) {
                            // Anchor immediately in the same Turn if we arrived at Home Orbit and can pay Epic FINAO!
                            GameState ng = ops.state();
                            Player np = ng.players.get(ops.me());
                            Stack nbs = np.stacks.get(bk);
                            if (nbs != null && targetOrb.equals(nbs.node) && ng.turn.op == null) {
                                boolean ep = com.hf4all.game.engine.BernalAbilities.anchoringNeedsEpicHazard(ng, np, bk);
                                int ef = ep ? Actions.epicFinaoCost(ng, np) : 0;
                                boolean push = StateOps.hasPowersat(ng, np);
                                if ((!ep || Actions.finaoPurse(ng, np, true) >= ef) && BernalStack.anchorOpt(ng, np, bk, push).ok) {
                                    evacuateLeoCrewBeforeHomeAnchor(ops);
                                    ops.exec(Cmd.of("ops.anchor", bk, push, false, ep).labeled("anchor Home Bernal same turn"));
                                }
                            }
                        }
                        return res != Flight.Outcome.NOT_STARTED;
                    };
                    return new MpcProject(
                            "home-bernal", MpcProject.Kind.HOME_BERNAL, MpcProject.PriorityClass.PRIMARY,
                            "Fly Home Bernal to " + GameData.get().map.name(targetOrb), targetOrb,
                            Set.of(bk), Set.of(), uidsOf(bs), needAquas, 0,
                            value, 6.0, prices.routeBeltLossP(plan, bs) * prices.writeOffCost(bs),
                            plan.turns + 1, 1, plan.turns <= 1, exec,
                            s -> BernalStack.hasHome(s.players.get(seat)) ? "anchored" : stackLoc(s, seat, bk));
                } else {
                    return fundraiseFor("home-bernal", MpcProject.Kind.HOME_BERNAL, "Raise Aquas for Home Bernal flight", needAquas, value, 2, Set.of(bk), Set.of());
                }
            }

            // Bernal in LEO: check for overweight dry mass (> 23 cannot move!), then fundraise if opHere, else repair!
            if (StateOps.atBank(p, bs.node)) {
                int dryMass = bs.fuel != null ? bs.fuel.dry : Math.max(1, StateOps.cargoMass(p, bk));
                if (dryMass > FuelTrack.MAX_DRY_TO_MOVE) {
                    int dropIdx = -1, dropMass = -1;
                    for (int ci = 0; ci < bs.cards.size(); ci++) {
                        CardInst c = bs.cards.get(ci);
                        if (BernalStack.isBernalCard(c) || c.crew != null || Colonists.isHuman(g, c)) continue;
                        int m = Cards.massOf(c);
                        if (m > dropMass) { dropMass = m; dropIdx = ci; }
                    }
                    if (dropIdx >= 0) {
                        int di = dropIdx;
                        return new MpcProject(
                                "home-bernal", MpcProject.Kind.HOME_BERNAL, MpcProject.PriorityClass.PRIMARY,
                                "Trim overweight Home Bernal at LEO (dry=" + dryMass + ")", bs.node,
                                Set.of(bk), Set.of(), Set.of(), 0, 0,
                                value, 6.0, 0.0, 1, 0, false,
                                ops -> ops.exec(Cmd.of("actions.voluntaryDecommission", bk, di).labeled("trim overweight Bernal card")),
                                s -> "trim:" + dryMass);
                    }
                }
                int bi = BernalStack.indexOfCard(bs.cards);
                boolean opHere = bi >= 0 && Cards.operational(Cards.analyze(bs.cards, "earth", false, true), bi);
                if (opHere && p.aquas < 5) {
                    return fundraiseFor("home-bernal", MpcProject.Kind.HOME_BERNAL,
                            "Raise Aquas for Home Bernal fuel in LEO", 5, value, 2, Set.of(bk), Set.of());
                }
                MpcProject repair = repairBernalAtLeo(g, seat, bk, bs, value, prices);
                if (repair != null) return repair;
            } else {
                // Unanchored Bernal stranded away from LEO (e.g. Epic Hazard Glitch knocked its support back to Hand at GEO!) -> recall to Hand to re-boost!
                int bi = BernalStack.indexOfCard(bs.cards);
                String bZone = GameData.get().map.zoneOf(bs.node);
                boolean opHere = bi >= 0 && Cards.operational(Cards.analyze(bs.cards, bZone, StateOps.hasPowersat(g, p), true), bi);
                if (!opHere && bi >= 0) {
                    int bIdx = bi;
                    return new MpcProject(
                            "home-bernal", MpcProject.Kind.HOME_BERNAL, MpcProject.PriorityClass.PRIMARY,
                            "Recall glitched unanchored Bernal from " + GameData.get().map.name(bs.node) + " to Hand", bs.node,
                            Set.of(bk), Set.of(), Set.of(), 0, 0,
                            value, 5.0, 0.0, 1, 0, false,
                            ops -> ops.exec(Cmd.of("actions.voluntaryDecommission", bk, bIdx).labeled("recall glitched Home Bernal to Hand")),
                            s -> "recalled:" + bk);
                }
            }
        }

        // Stage B: Bernal card in Hand -> check flyable bundle!
        SpaceCraftHelper.BernalBundle bundle = craft.findHomeBernalBundle(g, seat, prices, null);
        if (bundle != null) {
            boolean epic = false;
            CardStats bFront = Cards.sideStats(bundle.bernalId(), "w");
            if (bFront != null && bFront.ab("homeNoDouble")) epic = true;
            int epicFinao = epic ? Actions.epicFinaoCost(g, p) : 0;
            int totalNeed = bundle.boostCost() + bundle.fuelTanks() + bundle.route().hazards * Actions.finaoCost(g, p) + epicFinao;
            Set<String> resCards = new HashSet<>(bundle.handCardIds());
            if (p.aquas >= totalNeed) {
                MpcProject.TurnExecutor exec = ops -> {
                    Player mp = ops.state().players.get(ops.me());
                    List<Integer> idxs = SpaceCraftHelper.matchHandIndices(mp, bundle.handCardIds());
                    if (idxs.size() != bundle.handCardIds().size()) return false;
                    List<Map<String, Object>> items = new ArrayList<>();
                    for (int hi : idxs) items.add(Map.of("handIdx", hi));
                    List<String> figs = BernalStack.freeFigures(mp);
                    if (figs.isEmpty()) return false;
                    String fig = figs.get(0);
                    if (!ops.exec(Cmd.of("ops.boost", items, fig, false).labeled("boost Home Bernal bundle (" + bundle.boostCost() + " Aq)"))) return false;
                    // Fly immediately in the same Turn! (Boost does not count as movement, H1b)
                    GameState ng = ops.state();
                    Player np = ng.players.get(ops.me());
                    Stack nbs = np.stacks.get(fig);
                    if (nbs != null && bundle.fuelTanks() > 0 && np.aquas >= bundle.fuelTanks()) {
                        loadBankFuel(ops, fig, bundle.fuelTanks());
                    }
                    RoutePlan.Leg leg = bundle.route().legNow();
                    if (leg != null) {
                        Integer uid = craft.engineUidForLeg(ops.state(), ops.me(), fig, leg, 0);
                        if (uid != null) Flight.fly(ops, null, fig, leg, uid);
                    }
                    return true;
                };
                return new MpcProject(
                        "home-bernal", MpcProject.Kind.HOME_BERNAL, MpcProject.PriorityClass.PRIMARY,
                        "Boost & launch Home Bernal to " + GameData.get().map.name(bundle.targetOrbit()), bundle.targetOrbit(),
                        Set.of("kalpana"), resCards, Set.of(), totalNeed + epicFinao, 0,
                        value, 6.0, bundle.beltP() * 14.0, bundle.route().turns + 1, 2, true, exec,
                        s -> BernalStack.hasHome(s.players.get(seat)) ? "anchored" : (s.players.get(seat).stacks.kalpana != null ? "in-space" : "hand:" + s.players.get(seat).aquas));
            }
            // Before spending 8-10 turns fundraising 22-26 Aq for a heavy Home Bernal bundle, check if 1 turn of researching a visible
            // generator/bernal cuts totalNeed by >= 5 Aquas!
            if (totalNeed >= 21 && p.aquas < totalNeed - 4 && Operations.canBid(g, seat)) {
                String cheaperDeck = null;
                int bestNeed = totalNeed - 5;
                for (String d : List.of("generator", "bernal")) {
                    if (Operations.bidBlock(g, seat, d) != null) continue;
                    Operations.ResearchOffer offer = Operations.researchOffer(g, d);
                    if (offer == null || offer.cards.isEmpty()) continue;
                    GameState sim = Sim.copy(g);
                    sim.players.get(seat).hand.addAll(offer.cards);
                    SpaceCraftHelper.BernalBundle b2 = craft.findHomeBernalBundle(sim, seat, prices, null);
                    if (b2 != null) {
                        int n2 = b2.boostCost() + b2.fuelTanks() + b2.route().hazards * Actions.finaoCost(g, p);
                        if (n2 <= bestNeed) { bestNeed = n2; cheaperDeck = d; }
                    }
                }
                if (cheaperDeck != null) {
                    return researchDeckProject("home-bernal", MpcProject.Kind.HOME_BERNAL, MpcProject.PriorityClass.PRIMARY,
                            "Research cheaper " + cheaperDeck + " for Home Bernal (" + totalNeed + " -> " + bestNeed + " Aq!)",
                            cheaperDeck, value, 4, Set.of(bundle.bernalId()), prices);
                }
            }
            return fundraiseFor("home-bernal", MpcProject.Kind.HOME_BERNAL,
                    "Raise " + totalNeed + " Aquas for Home Bernal boost+fuel (have " + p.aquas + ")",
                    totalNeed + epicFinao, value, Math.max(2, (totalNeed - p.aquas) / 2 + 2), Set.of(), resCards);
        }

        // Stage C: Need Bernal card or its missing support deck! Use 1-step public-top-card lookahead!
        String ownedBernal = null;
        for (String id : p.hand) if ("bernal".equals(db.deckOf(id))) { ownedBernal = id; break; }
        String deckToResearch = ownedBernal == null ? "bernal" : pickHomeBernalSupportDeck(g, seat, p, ownedBernal, prices, craft);
        if (deckToResearch == null) return null;
        // Protect ONLY the Home Bernal card + AT MOST 1 matching gen + 1 reactor/radiator (cap <= 3 so Academia NEVER deadlocks!)
        Set<String> resCards = new HashSet<>();
        if (ownedBernal != null) {
            resCards.add(ownedBernal);
            CardStats bst = Cards.sideStats(ownedBernal, "w");
            boolean gotGen = false, gotReac = false, gotRad = false;
            for (String id : p.hand) {
                if (resCards.size() >= 3) break;
                String d = db.deckOf(id);
                CardStats st = Cards.sideStats(id, "w");
                if (st == null || st.ab("fountain")) continue;
                if (!gotGen && "generator".equals(d) && bst != null && bst.req != null && bst.req.gen != null && Cards.provides(st, "gen", bst.req.gen)) {
                    resCards.add(id); gotGen = true;
                } else if (!gotReac && "reactor".equals(d) && !"reactor".equals(deckToResearch)) {
                    resCards.add(id); gotReac = true;
                } else if (!gotRad && "radiator".equals(d) && !"radiator".equals(deckToResearch)) {
                    resCards.add(id); gotRad = true;
                }
            }
        }
        return researchDeckProject("home-bernal", MpcProject.Kind.HOME_BERNAL, MpcProject.PriorityClass.PRIMARY,
                "Research " + deckToResearch + " for Home Bernal", deckToResearch, value, 5, resCards, prices);
    }

    private static void evacuateLeoCrewBeforeHomeAnchor(GameOps ops) {
        GameState g = ops.state();
        Player p = g.players.get(ops.me());
        Stack r = p.stacks.rocket;
        if (r == null || !GameData.get().map.leo.equals(r.node)) return;
        int crewIdx = -1;
        for (int i = 0; i < r.cards.size(); i++) if (r.cards.get(i).crew != null) { crewIdx = i; break; }
        if (crewIdx >= 0) {
            ops.exec(Cmd.of("actions.transfer", "rocket", "leo", List.of(crewIdx), 0, 0).labeled("move Crew to LEO before Home Bernal anchor (2B3a)"));
        }
    }

    private static MpcProject repairBernalAtLeo(GameState g, int seat, String bk, Stack bs, double value, ShadowPrices prices) {
        Player p = g.players.get(seat);
        CardDb db = GameData.get().cards;
        int curDry = bs.fuel != null ? bs.fuel.dry : Math.max(1, StateOps.cargoMass(p, bk));
        // Try boosting a Hand generator/reactor/radiator that makes bs Operational without exceeding MAX_DRY_TO_MOVE!
        for (int i = 0; i < p.hand.size(); i++) {
            String id = p.hand.get(i);
            String d = db.deckOf(id);
            if (!"generator".equals(d) && !"reactor".equals(d) && !"radiator".equals(d)) continue;
            CardStats st = Cards.sideStats(id, "w");
            if (st != null && st.ab("fountain")) continue;
            int m = st != null && st.mass != null ? st.mass : 1;
            if (curDry + m > FuelTrack.MAX_DRY_TO_MOVE) continue;
            int cost = m * Operations.boostFactor(g, p);
            if (p.aquas < cost) continue;
            List<CardInst> test = new ArrayList<>(bs.cards);
            test.add(CardInst.patent(id, "w", 99999));
            int bi = BernalStack.indexOfCard(test);
            if (bi >= 0 && Cards.operational(Cards.analyze(test, "earth", false, true), bi)) {
                int handIdx = i;
                return new MpcProject(
                        "home-bernal", MpcProject.Kind.HOME_BERNAL, MpcProject.PriorityClass.PRIMARY,
                        "Boost support " + id + " into Bernal at LEO", bs.node,
                        Set.of(bk), Set.of(id), uidsOf(bs), cost, 0,
                        value, 5.0, 0.0, 2, 2, true,
                        ops -> {
                            if (!ops.exec(Cmd.of("ops.boost", List.of(Map.of("handIdx", handIdx)), null, false).labeled("boost Bernal support"))) return false;
                            Stack leo = ops.state().players.get(ops.me()).stacks.leo;
                            if (leo != null && !leo.cards.isEmpty()) {
                                int idx = leo.cards.size() - 1;
                                ops.exec(Cmd.of("actions.transfer", "leo", bk, List.of(idx), 0, 0).labeled("transfer support to Bernal"));
                            }
                            return true;
                        },
                        s -> "repair:" + bs.cards.size());
            }
        }
        // Check which exact support deck makes bs Operational in Earth zone (never spin "generator" 25 times!)
        String needDeck = null;
        int bi = BernalStack.indexOfCard(bs.cards);
        if (bi >= 0) {
            for (String d : List.of("generator", "reactor", "radiator", "bernal")) {
                Operations.ResearchOffer offer = Operations.researchOffer(g, d);
                if (offer == null || offer.cards.isEmpty()) continue;
                List<CardInst> test = new ArrayList<>(bs.cards);
                int uidC = 99950;
                for (String cid : offer.cards) test.add(CardInst.patent(cid, "w", uidC++));
                if (Cards.operational(Cards.analyze(test, "earth", false, true), bi)) {
                    needDeck = d;
                    break;
                }
            }
            if (needDeck == null) {
                needDeck = missingBernalSupportDeck(p, bs.cards.get(bi).id);
            }
        }
        if (needDeck == null) needDeck = "generator";
        return researchDeckProject("home-bernal", MpcProject.Kind.HOME_BERNAL, MpcProject.PriorityClass.PRIMARY,
                "Research " + needDeck + " support for Home Bernal", needDeck, value, 4, Set.of(), prices);
    }

    private static String pickHomeBernalSupportDeck(GameState g, int seat, Player p, String bernalId, ShadowPrices prices, SpaceCraftHelper craft) {
        // 1-step public-top-card lookahead: if any visible support deck top (+ I2g pack!) IMMEDIATELY yields a flyable Home Bernal bundle, take it!
        String bestDeck = null;
        double bestCost = Double.POSITIVE_INFINITY;
        for (String d : List.of("generator", "reactor", "radiator", "bernal")) {
            List<String> dc = g.decks.get(d);
            if (dc == null || dc.isEmpty()) continue;
            Operations.ResearchOffer offer = Operations.researchOffer(g, d);
            if (offer == null || offer.cards.isEmpty()) continue;
            GameState sim = Sim.copy(g);
            sim.players.get(seat).hand.addAll(offer.cards);
            SpaceCraftHelper.BernalBundle b = craft.findHomeBernalBundle(sim, seat, prices, null);
            if (b != null) {
                double sc = b.boostCost() + b.fuelTanks() + b.route().turns * 1.5;
                if (sc < bestCost) { bestCost = sc; bestDeck = d; }
            }
        }
        if (bestDeck != null) return bestDeck;
        return missingBernalSupportDeck(p, bernalId);
    }

    private static String missingBernalSupportDeck(Player p, String bernalId) {
        CardStats st = Cards.sideStats(bernalId, "w");
        if (st == null || st.req == null) return "generator";
        CardDb db = GameData.get().cards;
        // 1. Check direct generator requirement
        CardStats chosenGen = null;
        if (st.req.gen != null && !st.req.gen.isEmpty()) {
            for (String id : p.hand) {
                if ("generator".equals(db.deckOf(id))) {
                    CardStats gs = Cards.sideStats(id, "w");
                    if (gs != null && !gs.ab("fountain") && Cards.provides(gs, "gen", st.req.gen)) {
                        chosenGen = gs;
                        break;
                    }
                }
            }
            if (chosenGen == null) return "generator";
        }
        // 2. Check direct reactor requirement OR reactor required by our generator!
        List<String> needReactors = new ArrayList<>();
        if (st.req.reactor != null) needReactors.addAll(st.req.reactor);
        if (chosenGen != null && chosenGen.req != null && chosenGen.req.reactor != null) needReactors.addAll(chosenGen.req.reactor);
        CardStats chosenReac = null;
        if (!needReactors.isEmpty()) {
            for (String id : p.hand) {
                if ("reactor".equals(db.deckOf(id))) {
                    CardStats rs = Cards.sideStats(id, "w");
                    if (rs != null && !rs.ab("fountain") && Cards.provides(rs, "reactor", needReactors)) {
                        chosenReac = rs;
                        break;
                    }
                }
            }
            if (chosenReac == null) return "reactor";
        }
        // 3. Check total therms needed by Bernal + generator + reactor against non-fountain radiators ALREADY in Hand!
        int needTherms = (st.req.therms != null ? st.req.therms : 0)
                + (chosenGen != null && chosenGen.req != null && chosenGen.req.therms != null ? chosenGen.req.therms : 0)
                + (chosenReac != null && chosenReac.req != null && chosenReac.req.therms != null ? chosenReac.req.therms : 0);
        if (needTherms > 0) {
            int handTherms = 0;
            for (String id : p.hand) {
                if ("radiator".equals(db.deckOf(id))) {
                    CardStats rds = Cards.sideStats(id, "w");
                    if (rds != null && !rds.ab("fountain") && rds.therms != null) handTherms += rds.therms;
                }
            }
            if (handTherms < needTherms) return "radiator";
        }
        return "generator";
    }

    /* ================================================================ 3. SHIP UPGRADES */

    public static List<MpcProject> buildShipUpgrades(GameState g, int seat, Regime regime, ShadowPrices prices, SpaceCraftHelper craft) {
        List<MpcProject> out = new ArrayList<>();
        if (regime.homeComesFirst(prices.cfg())) return out;
        Player p = g.players.get(seat);
        CardDb db = GameData.get().cards;

        // A. Upgrade Rocket at Bank with a NON-SOLAR thrifty thruster (fast unlock for Jupiter/Saturn!)
        Stack rocket = p.stacks.rocket;
        boolean rocketAtBank = rocket == null || StateOps.atBank(p, rocket.node);
        if (rocketAtBank && (regime.factoryCount >= 1 || p.aquas >= 10)) {
            MpcProject bankUpgrade = findBankThrusterUpgrade(g, seat, regime, prices, craft);
            if (bankUpgrade != null) out.add(bankUpgrade);
        }
        // Research a non-solar thrifty thruster EVEN WHILE Rocket is in space so it's ready to boost/ET-produce!
        if (regime.hasHomeBernal && (regime.factoryCount >= 1 || p.aquas >= 12) && regime.yearsLeft >= 12) {
            MpcProject resTh = findThriftyThrusterResearch(g, seat, regime, prices);
            if (resTh != null) out.add(resTh);
        }

        // B. ShipTrip ET-upgrade: if we own a Factory and have Hand cards (thrusters/robonauts/supports) whose Black-Side is much stronger
        if (regime.factoryCount >= 1 && rocket != null && !Engines.of(Sim.asCurrent(g, seat), "rocket").isEmpty()) {
            MpcProject etUpgrade = findFactoryEtUpgrade(g, seat, regime, prices, craft);
            if (etUpgrade != null) out.add(etUpgrade);
        }

        // C. Recall cards stranded in LEO after Home Bernal anchored
        if (regime.hasHomeBernal && p.stacks.leo != null && !p.stacks.leo.cards.isEmpty()) {
            int usefulInLeo = 0;
            for (CardInst c : p.stacks.leo.cards) {
                if (c.crew == null && !BernalStack.isBernalCard(c) && prices.cardUtility(c.id) >= 2.0) usefulInLeo++;
            }
            if (usefulInLeo > 0 && p.hand.size() + usefulInLeo <= 5) {
                out.add(new MpcProject(
                        "ship:recall-leo", MpcProject.Kind.SHIP_UPGRADE, MpcProject.PriorityClass.BACKGROUND,
                        "Recall " + usefulInLeo + " useful card(s) left in LEO", p.stacks.leo.node,
                        Set.of(), Set.of(), Set.of(), 0, 0,
                        1.0, usefulInLeo * 2.0, 0.0, 1, 0, false,
                        ops -> {
                            Stack leo = ops.state().players.get(ops.me()).stacks.leo;
                            if (leo == null) return false;
                            boolean any = false;
                            for (int i = leo.cards.size() - 1; i >= 0; i--) {
                                CardInst c = leo.cards.get(i);
                                if (c.crew == null && !BernalStack.isBernalCard(c) && prices.cardUtility(c.id) >= 2.0) {
                                    if (ops.exec(Cmd.of("actions.voluntaryDecommission", "leo", i).labeled("recall card from LEO to Hand"))) any = true;
                                }
                            }
                            return any;
                        },
                        s -> "leo:" + (s.players.get(seat).stacks.leo == null ? 0 : s.players.get(seat).stacks.leo.cards.size())));
            }
        }
        return out;
    }

    /** Best NON-SOLAR engine fuel consumption currently Operational on Rocket (ignores Crew and ignores solar sails!). */
    public static double bestNonSolarRocketFuel(GameState g, int seat) {
        Player p = g.players.get(seat);
        Stack rocket = p.stacks.rocket;
        if (rocket == null) return 99.0;
        double best = 99.0;
        for (Engines.Handle h : Engines.of(Sim.asCurrent(g, seat), "rocket")) {
            if (!h.spec().solarPowered() && h.spec().baseThrust() >= 2) {
                best = Math.min(best, h.fuelCons());
            }
        }
        return best;
    }

    private static MpcProject findBankThrusterUpgrade(GameState g, int seat, Regime regime, ShadowPrices prices, SpaceCraftHelper craft) {
        Player p = g.players.get(seat);
        CardDb db = GameData.get().cards;
        double currentBestNonSolar = bestNonSolarRocketFuel(g, seat);
        if (currentBestNonSolar <= 3.0) return null; // ALREADY have a non-solar Jupiter/Saturn-capable cruise engine!

        Stack rocket = p.stacks.rocket;
        boolean toHome = BernalStack.hasHome(p);
        int factor = (toHome ? BernalStack.HOME_BOOST_FACTOR : 1) * Operations.boostFactor(g, p);
        boolean hasPush = StateOps.hasPowersat(g, p);
        for (int i = 0; i < p.hand.size(); i++) {
            String id = p.hand.get(i);
            if (!"thruster".equals(db.deckOf(id))) continue;
            CardStats st = Cards.sideStats(id, "w");
            if (st == null || st.thrust == null || st.thrust.f > 3.0 || st.thrust.t < 2) continue;
            // CRITICAL: REJECT solar-powered thrusters for Jupiter/Saturn unless Powersat push is active (and avoids slow 3-engine sail blowups!)
            if (Boolean.TRUE.equals(st.solar) && !hasPush) continue;
            // Check if thruster is ALREADY supported in JUPITER zone by cards on Rocket/Bank, OR by a non-solar support chain in Hand!
            List<Integer> bestChain = null;
            List<CardInst> testSpace = new ArrayList<>();
            testSpace.add(CardInst.patent(id, "w", 99991));
            if (rocket != null && StateOps.atBank(p, rocket.node)) {
                for (CardInst c : rocket.cards) if (c.crew == null && !BernalStack.isBernalCard(c)) testSpace.add(c);
            }
            Stack bankSt = StateOps.bankStack(p);
            if (bankSt != null) {
                for (CardInst c : bankSt.cards) if (c.crew == null && !BernalStack.isBernalCard(c)) testSpace.add(c);
            }
            if (Cards.operational(Cards.analyze(testSpace, "jupiter", hasPush, false), 0)) {
                bestChain = List.of(i);
            } else {
                List<List<Integer>> chains = craft.findSupportChainsInHand(p, i, false);
                for (List<Integer> ch : chains) {
                    List<CardInst> chCards = new ArrayList<>();
                    int uidC = 99900;
                    for (int hi : ch) chCards.add(CardInst.patent(p.hand.get(hi), "w", uidC++));
                    if (Cards.operational(Cards.analyze(chCards, "jupiter", hasPush, false), 0)) {
                        bestChain = ch;
                        break;
                    }
                }
            }
            if (bestChain == null) continue;
            List<String> ids = new ArrayList<>();
            int cost = 0;
            for (int hi : bestChain) {
                String cid = p.hand.get(hi);
                ids.add(cid);
                CardStats cs = Cards.sideStats(cid, "w");
                cost += (cs != null && cs.mass != null ? cs.mass : 1) * factor;
            }
            if (cost > p.aquas) {
                if (regime.factoryCount >= 1 && cost <= 14) {
                    return fundraiseFor("ship:money-thruster:" + id, MpcProject.Kind.SHIP_UPGRADE,
                            "Raise " + cost + " Aq to boost non-solar thruster " + st.name,
                            cost, 16.0, Math.max(2, (cost - p.aquas) / 2 + 1), Set.of("rocket"), new HashSet<>(ids));
                }
                continue;
            }
            if (regime.factoryCount == 0 && cost > 6) continue; // don't drain startup Aquas before Factory #1!
            double gain = Math.min(18.0, (Math.min(9.0, currentBestNonSolar) - st.thrust.f) * 1.8 + (st.thrust.f <= 1.5 ? 7.0 : 4.0));
            return new MpcProject(
                    "ship:boost-thruster:" + id, MpcProject.Kind.SHIP_UPGRADE, MpcProject.PriorityClass.PRIMARY,
                    "Boost non-solar thruster " + st.name + " (" + st.thrust.f + "/burn, " + cost + " Aq)", regime.bankNode,
                    Set.of("rocket"), new HashSet<>(ids), Set.of(), cost, 0,
                    0.5, gain, 0.0, 1, 1, true,
                    ops -> {
                        Player mp = ops.state().players.get(ops.me());
                        List<Integer> idxs = SpaceCraftHelper.matchHandIndices(mp, ids);
                        if (idxs.size() != ids.size()) return false;
                        List<Map<String, Object>> items = new ArrayList<>();
                        for (int hi : idxs) items.add(Map.of("handIdx", hi));
                        boolean home = BernalStack.hasHome(mp);
                        if (!ops.exec(Cmd.of("ops.boost", items, null, home).labeled("boost thruster upgrade " + st.name))) return false;
                        return transferCardsFromBankToRocket(ops, ids);
                    },
                    s -> "thruster:" + id);
        }
        // If we ALREADY hold a non-solar thrifty thruster in Hand that just needs 1 visible support card to become operational in Jupiter -> research that support!
        if (regime.factoryCount >= 1) {
            for (int i = 0; i < p.hand.size(); i++) {
                String id = p.hand.get(i);
                if (!"thruster".equals(db.deckOf(id))) continue;
                CardStats st = Cards.sideStats(id, "w");
                if (st == null || st.thrust == null || st.thrust.f > 2.5 || st.thrust.t < 2 || (Boolean.TRUE.equals(st.solar) && !hasPush)) continue;
                for (String supDeck : List.of("generator", "reactor", "radiator")) {
                    Operations.ResearchOffer offer = Operations.researchOffer(g, supDeck);
                    if (offer == null || offer.cards.isEmpty()) continue;
                    List<CardInst> pool = new ArrayList<>();
                    pool.add(CardInst.patent(id, "w", 99700));
                    int uidC = 99701;
                    for (String cid : offer.cards) pool.add(CardInst.patent(cid, "w", uidC++));
                    for (String hid : p.hand) if (!hid.equals(id)) pool.add(CardInst.patent(hid, "w", uidC++));
                    if (rocket != null && StateOps.atBank(p, rocket.node)) {
                        for (CardInst c : rocket.cards) if (c.crew == null && !BernalStack.isBernalCard(c)) pool.add(c);
                    }
                    Stack bankSt = StateOps.bankStack(p);
                    if (bankSt != null) {
                        for (CardInst c : bankSt.cards) if (c.crew == null && !BernalStack.isBernalCard(c)) pool.add(c);
                    }
                    if (Cards.operational(Cards.analyze(pool, "jupiter", hasPush, true), 0)) {
                        return researchDeckProject("ship:res-thruster-supp:" + supDeck, MpcProject.Kind.SHIP_UPGRADE,
                                MpcProject.PriorityClass.PRIMARY,
                                "Research " + supDeck + " support for non-solar thruster " + st.name,
                                supDeck, 14.0, 2, Set.of(id), prices);
                    }
                }
            }
        }
        return null;
    }

    /** Actively researches a NON-SOLAR thrifty thruster (fuel/burn <= 2.5, thrust >= 2) once Home Bernal is anchored! */
    private static MpcProject findThriftyThrusterResearch(GameState g, int seat, Regime regime, ShadowPrices prices) {
        Player p = g.players.get(seat);
        CardDb db = GameData.get().cards;
        double bestFuel = bestNonSolarRocketFuel(g, seat);
        if (bestFuel <= 3.0) return null; // already have a Jupiter/Saturn-capable non-solar thruster!
        boolean hasPush = StateOps.hasPowersat(g, p);
        for (String id : p.hand) {
            if ("thruster".equals(db.deckOf(id))) {
                CardStats st = Cards.sideStats(id, "w");
                if (st != null && st.thrust != null && st.thrust.f <= 3.0 && st.thrust.t >= 2 && (!Boolean.TRUE.equals(st.solar) || hasPush)) return null;
                CardStats sb = db.def(id) != null && db.def(id).b != null ? Cards.sideStats(id, "b") : null;
                if (sb != null && sb.thrust != null && sb.thrust.f <= 3.0 && sb.thrust.t >= 2
                        && (!Boolean.TRUE.equals(sb.solar) || hasPush) && sb.spec != null && regime.factorySpecs.contains(sb.spec)) return null;
            }
        }
        List<String> deck = g.decks.get("thruster");
        if (deck == null || deck.isEmpty()) return null;
        String topId = deck.get(0);
        CardStats topSt = Cards.sideStats(topId, "w");
        CardStats topBlack = db.def(topId) != null && db.def(topId).b != null ? Cards.sideStats(topId, "b") : null;
        boolean whiteThrifty = topSt != null && topSt.thrust != null && topSt.thrust.f <= 3.0 && topSt.thrust.t >= 2
                && (!Boolean.TRUE.equals(topSt.solar) || hasPush);
        boolean blackEtThrifty = topBlack != null && topBlack.thrust != null && topBlack.thrust.f <= 3.0 && topBlack.thrust.t >= 2
                && (!Boolean.TRUE.equals(topBlack.solar) || hasPush)
                && topBlack.spec != null && regime.factorySpecs.contains(topBlack.spec);
        if (!whiteThrifty && !blackEtThrifty) {
            // Deck-cycling + I2g cash: if top thruster is a Solar Sail / heavy thruster blocking the deck, buy & flip it once we have >= 1 Factory!
            boolean sellable = Operations.freeMarketBlock(db.def(topId)) == null;
            if (regime.factoryCount >= 1 && regime.yearsLeft >= 24 && sellable && p.hand.size() <= 3 && Operations.canBid(g, seat)) {
                return researchDeckProject("ship:cycle-thruster:" + topId, MpcProject.Kind.SHIP_UPGRADE,
                        MpcProject.PriorityClass.PRIMARY,
                        "Cycle thruster deck (" + (topSt != null ? topSt.name : topId) + ") to uncover <=3/burn non-solar thruster",
                        "thruster", 9.5, 2, Set.of(), prices);
            }
            return null;
        }
        // Accept a white-side non-solar thruster if it is operational now (with I2g pack) OR needs <= 1 single support (gen/reactor/rad) that is easy to acquire!
        if (whiteThrifty && !blackEtThrifty) {
            List<CardInst> pool = new ArrayList<>();
            pool.add(CardInst.patent(topId, "w", 99800));
            Operations.ResearchOffer offer = Operations.researchOffer(g, "thruster");
            int uidC = 99801;
            if (offer != null) {
                for (int k = 1; k < offer.cards.size(); k++) pool.add(CardInst.patent(offer.cards.get(k), "w", uidC++));
            }
            for (String hid : p.hand) pool.add(CardInst.patent(hid, "w", uidC++));
            if (p.stacks.rocket != null) {
                for (CardInst c : p.stacks.rocket.cards) if (c.crew == null && !BernalStack.isBernalCard(c)) pool.add(c);
            }
            Stack bankSt = StateOps.bankStack(p);
            if (bankSt != null) {
                for (CardInst c : bankSt.cards) if (c.crew == null && !BernalStack.isBernalCard(c)) pool.add(c);
            }
            boolean opNow = Cards.operational(Cards.analyze(pool, "jupiter", hasPush, true), 0);
            int reqCount = (topSt.req == null ? 0
                    : ((topSt.req.gen != null && !topSt.req.gen.isEmpty() ? 1 : 0)
                    + (topSt.req.reactor != null && !topSt.req.reactor.isEmpty() ? 1 : 0)
                    + (topSt.req.therms != null && topSt.req.therms > 0 ? 1 : 0)));
            if (!opNow && reqCount > 1) {
                return null;
            }
        }
        double f = whiteThrifty ? topSt.thrust.f : topBlack.thrust.f;
        double val = Math.min(18.0, (Math.min(9.0, bestFuel) - f) * 1.8 + (blackEtThrifty ? 7.0 : 5.0));
        return researchDeckProject("ship:research-thruster:" + topId, MpcProject.Kind.SHIP_UPGRADE,
                MpcProject.PriorityClass.PRIMARY,
                "Research non-solar thruster " + (topSt != null ? topSt.name : topId) + " (" + f + "/burn" + (blackEtThrifty ? ", 0-Aq ET!" : "") + ")",
                "thruster", val, 2, Set.of(), prices);
    }

    private static MpcProject findFactoryEtUpgrade(GameState g, int seat, Regime regime, ShadowPrices prices, SpaceCraftHelper craft) {
        Player p = g.players.get(seat);
        CardDb db = GameData.get().cards;
        GameState sc = Sim.asCurrent(g, seat);
        List<Operations.EtOpt> etOpts = Operations.etOptions(sc);
        for (Operations.EtOpt opt : etOpts) {
            if (opt.owner != null) continue; // never ET-produce at a rival's Factory without permission (N6)
            // Look for valuable Black-Side thruster/robonaut/generator/reactor/refinery in Hand (lower threshold when serving an Outer Bernal!)
            List<String> bernals = BernalStack.bernalsServing(g, seat, opt.node);
            double minUtil = !bernals.isEmpty() ? 1.2 : 2.2;
            List<Integer> matching = new ArrayList<>();
            for (var hc : opt.cards) {
                String d = db.deckOf(hc.cid);
                if ("thruster".equals(d) || "robonaut".equals(d) || "refinery".equals(d) || "generator".equals(d) || "reactor".equals(d) || "radiator".equals(d)) {
                    if (prices.cardUtility(hc.cid) >= minUtil || "robonaut".equals(d) || "refinery".equals(d)) matching.add(hc.i);
                }
            }
            if (matching.isEmpty()) continue;
            // Can ET-produce directly into Rocket if Rocket is here, or into Dirtside Bernal, or into a new Outpost ("new")!
            Stack r = p.stacks.rocket;
            boolean rocketHere = r != null && opt.node.equals(r.node);
            String targetKey = rocketHere ? "rocket" : (SpaceCraftHelper.freeOutpostKey(p) != null ? "new" : null);
            // If a Bernal serves this Factory, ET produce straight to the Bernal! (2A7e)
            if (!rocketHere && !bernals.isEmpty()) targetKey = bernals.get(0);
            if (targetKey == null) continue;
            String tk = targetKey;
            int firstIdx = matching.get(0);
            String firstCid = p.hand.get(firstIdx);
            List<Integer> extras = new ArrayList<>();
            int engCount = opt.engineers; // 2C1d: Engineer produces +1 extra card per Engineer!
            for (int k = 1; k < matching.size() && extras.size() < engCount; k++) extras.add(matching.get(k));

            return new MpcProject(
                    "ship:et:" + opt.node + ":" + firstCid, MpcProject.Kind.SHIP_UPGRADE, MpcProject.PriorityClass.BACKGROUND,
                    "ET produce " + firstCid + (extras.isEmpty() ? "" : " (+" + extras.size() + " Engineer bonus!)") + " at " + GameData.get().map.name(opt.node),
                    opt.node,
                    Set.of(), Set.of(firstCid), Set.of(), 0, 0,
                    0.5, 4.5 + extras.size() * 3.5, 0.0, 1, 1, true,
                    ops -> ops.exec(Cmd.of("ops.etProduce", opt.node, firstIdx, tk, null, null, extras.isEmpty() ? null : extras)
                            .labeled("ET produce Black-Side " + firstCid + (extras.isEmpty() ? "" : " +Engineer"))),
                    s -> "et:" + opt.node + ":" + s.players.get(seat).hand.size());
        }
        return null;
    }

    /* ================================================================ SHARED HELPERS */

    public static MpcProject fundraiseFor(String id, MpcProject.Kind kind, String label, int needAquas, double value, int eta, Set<String> slots, Set<String> resCards) {
        return new MpcProject(
                id, kind, MpcProject.PriorityClass.PRIMARY, label, null,
                slots, resCards, Set.of(), needAquas, 0,
                value, 2.0, 0.0, eta, Math.max(1, eta - 1), true,
                ops -> executeIncomeOrSell(ops, resCards, needAquas),
                s -> "aquas:" + s.players.get(s.current).aquas);
    }

    public static MpcProject researchDeckProject(String id, MpcProject.Kind kind, MpcProject.PriorityClass pc,
                                                 String label, String deck, double value, int eta, Set<String> resCards, ShadowPrices prices) {
        return new MpcProject(
                id, kind, pc, label, null,
                Set.of(), resCards, Set.of(), 1, 0,
                value, 3.0, 0.0, eta, Math.max(2, eta - 1), true,
                ops -> executeResearch(ops, deck, resCards),
                s -> "hand:" + s.players.get(s.current).hand.size());
    }

    /**
     * Loads water fuel from the Bank purse (ALWAYS source {@code "leo"} in HF4 engine, even when Bank is Home Bernal!)
     * capped to the Fuel Strip's remaining capacity ({@code FuelTrack.MAX_MASS - wetMass}).
     */
    public static boolean loadBankFuel(GameOps ops, String targetKey, int tanks) {
        if (tanks <= 0) return true;
        Player mp = ops.state().players.get(ops.me());
        Stack st = mp.stacks.get(targetKey);
        if (st == null || !StateOps.atBank(mp, st.node)) return false;
        int wetMass = st.fuel == null ? Math.max(1, StateOps.cargoMass(mp, targetKey)) : FuelTrack.stepToPos(st.fuel.wet).mass();
        int cap = Math.min(mp.aquas, Math.max(0, FuelTrack.MAX_MASS - wetMass));
        int load = Math.min(tanks, cap);
        if (load <= 0) return false;
        return ops.exec(Cmd.of("actions.loadFuel", "leo", load, "water", targetKey).labeled("load " + load + " tanks from Bank"));
    }

    /** Executes Research (solitaire/grants or auction), clearing Hand via free discard loop if Academia limit blocks. */
    public static boolean executeResearch(GameOps ops, String deck, Set<String> keepCards) {
        GameState g = ops.state();
        int me = ops.me();
        if (g.turn == null || g.turn.op != null) return false;
        List<String> d = g.decks.get(deck);
        if (d == null || d.isEmpty()) return false;

        // If blocked by Academia Hand limit (4+ patents), free-discard spare cards until below limit!
        for (int guard = 0; guard < 6; guard++) {
            g = ops.state();
            String block = Operations.bidBlock(g, me, deck);
            if (block == null) break;
            if (!block.toLowerCase(java.util.Locale.ROOT).contains("hand")) return false;
            Player p = g.players.get(me);
            int spare = pickDisposableHandIdx(p, keepCards);
            if (spare < 0) spare = pickDisposableHandIdx(p, Set.of()); // anti-deadlock fallback: never stall 70 turns under Academia!
            if (spare < 0) return false;
            if (!ops.exec(Cmd.of("actions.discardHand", spare).labeled("discard spare card to clear Academia Hand limit"))) return false;
        }
        g = ops.state();
        if (Operations.bidBlock(g, me, deck) != null) return false;
        if (Operations.solitaire(g)) {
            if (ops.exec(Cmd.of("ops.research", deck).labeled("research " + deck))) return true;
        }
        return ops.exec(Cmd.of("ops.startAuction", deck).labeled("start auction for " + deck));
    }

    /** Raises Aquas: sells an unreserved spare card (3 Aq, or 5 Aq for 2 under Free Trade!), does I2g Pack Arbitrage, or sells 1 support to open Academia room when >= 8 Aq short! */
    public static boolean executeIncomeOrSell(GameOps ops, Set<String> keepCards) {
        return executeIncomeOrSell(ops, keepCards, 0);
    }

    public static boolean executeIncomeOrSell(GameOps ops, Set<String> keepCards, int targetAquas) {
        GameState g = ops.state();
        int me = ops.me();
        Player p = g.players.get(me);
        // Protect Budget Cuts shield right before yellow event!
        int nextPos = (g.cyclePos + 1) % 12;
        boolean yellowEvent = GameData.get().rules.cycle.get(nextPos).event() && "yellow".equals(GameData.get().rules.seasonAt(nextPos));

        List<Integer> spares = new ArrayList<>();
        boolean needNonSolarThruster = bestNonSolarRocketFuel(g, me) > 2.5;
        for (int i = 0; i < p.hand.size(); i++) {
            String cid = p.hand.get(i);
            if (com.hf4all.game.engine.Contracts.isContract(cid)) continue;
            if (keepCards != null && keepCards.contains(cid)) continue;
            String d = GameData.get().cards.deckOf(cid);
            if ("bernal".equals(d)) continue;
            // NEVER sell a non-solar thrifty thruster we need to reach Jupiter/Saturn!
            if (needNonSolarThruster && "thruster".equals(d)) {
                CardStats ts = Cards.sideStats(cid, "w");
                if (ts != null && ts.thrust != null && ts.thrust.f <= 2.5 && ts.thrust.t >= 2 && !Boolean.TRUE.equals(ts.solar)) continue;
            }
            if (Operations.freeMarketBlock(GameData.get().cards.def(cid)) == null) spares.add(i);
        }
        // Keep 1 spare card as Budget Cuts shield if yellow event is next and we have reserved cards in Hand
        int minKeepSpares = (yellowEvent && p.hand.size() > spares.size()) ? 1 : 0;
        if (spares.size() > minKeepSpares) {
            if (com.hf4all.game.engine.Politics.lawInForce(g, me, "freedom") && spares.size() - minKeepSpares >= 2) {
                if (ops.exec(Cmd.of("ops.sellHand", spares.get(0), spares.get(1)).labeled("Free Trade sell 2 spare cards (5 Aq)"))) return true;
            }
            if (ops.exec(Cmd.of("ops.sellHand", spares.get(0)).labeled("sell spare card (3 Aq)"))) return true;
        }
        // Academia Room-Clearing (HomeBernalGoal sellForRoomShort): if Hand is full (>= 4) blocking I2g Pack Arbitrage
        // AND we are STILL >= 8 Aquas short of targetAquas -> sell 1 replaceable non-bernal card for 3 Aq so next turn I2g Pack yields 6-12 Aq!
        if (!Operations.canBid(g, me) && targetAquas - p.aquas >= 8 && !yellowEvent) {
            int sellIdx = -1;
            for (int i = 0; i < p.hand.size(); i++) {
                String cid = p.hand.get(i);
                String d = GameData.get().cards.deckOf(cid);
                if (com.hf4all.game.engine.Contracts.isContract(cid) || "bernal".equals(d) || "gw".equals(d)) continue;
                if (Operations.freeMarketBlock(GameData.get().cards.def(cid)) == null) {
                    if ("generator".equals(d) || "reactor".equals(d) || "radiator".equals(d)) { sellIdx = i; break; }
                    if (sellIdx < 0) sellIdx = i;
                }
            }
            if (sellIdx >= 0) {
                if (ops.exec(Cmd.of("ops.sellHand", sellIdx).labeled("sell card for 3 Aq & Academia room (I2g)"))) return true;
            }
        }
        // I2g Pack Arbitrage: whenever raising Aquas and bidding is NOT blocked by Academia, pick the visible deck top yielding the BIGGEST I2g bonus-support pack (2-4 cards = 6-12 Aquas on Free Market!)
        if (StateOps.hasModule(g, "m0") || p.hand.size() < 3) {
            boolean zeroFundraise = StateOps.hasModule(g, "m0")
                    && com.hf4all.game.engine.Politics.lawInForce(g, me, "honor")
                    && com.hf4all.game.engine.Politics.gloryChits(g, me) == 0;
            if (Operations.canBid(g, me) && (zeroFundraise || !yellowEvent)) {
                String bestDeck = null;
                int bestSellable = 0;
                for (String d : List.of("thruster", "robonaut", "refinery", "generator", "reactor", "radiator")) {
                    if (Operations.bidBlock(g, me, d) != null) continue;
                    Operations.ResearchOffer offer = Operations.researchOffer(g, d);
                    if (offer == null || offer.cards.isEmpty()) continue;
                    int sellable = 0;
                    for (String cid : offer.cards) {
                        if (Operations.freeMarketBlock(GameData.get().cards.def(cid)) == null) sellable++;
                    }
                    if (sellable > bestSellable) {
                        bestSellable = sellable;
                        bestDeck = d;
                    }
                }
                // Researching a 2-4 card I2g pack yields 6-12 Aquas! Even a 1-card auction (0 Aq -> 3 Aq) beats +1 Fundraise when Equality isn't charging 1 Aq!
                boolean freeAuctions = !com.hf4all.game.engine.Politics.lawInForce(g, me, "equality");
                if (bestDeck != null && (bestSellable >= 2 || zeroFundraise || (freeAuctions && p.hand.size() <= 3))) {
                    if (executeResearch(ops, bestDeck, keepCards)) return true;
                }
            }
            if (zeroFundraise && !spares.isEmpty()) {
                if (ops.exec(Cmd.of("ops.sellHand", spares.get(0)).labeled("sell spare card under Paleoconservative (3 Aq)"))) return true;
            }
            if (StateOps.hasModule(g, "m0")) return executeSmartFundraise(ops);
        }
        return ops.exec(Cmd.of("ops.income").labeled("income (+1 Aq)"));
    }

    /** Module 0 Fundraise: elects a delegate ONLY with comfortable surplus cubes (keeps >= 5-6 cubes for Factories!), else takes income only. */
    public static boolean executeSmartFundraise(GameOps ops) {
        GameState g = ops.state();
        int me = ops.me();
        Player p = g.players.get(me);
        String elect = null;
        int yearsLeft = Math.max(0, g.config.cycles * 12 - g.year);
        int minCubes = yearsLeft <= 6 ? 1 : 6;
        if (com.hf4all.game.engine.Politics.cubesFree(g, me) >= minCubes) {
            String own = com.hf4all.game.engine.Politics.factionIdeology(p);
            List<String> electable = com.hf4all.game.engine.Politics.electable(g, me);
            // CRITICAL: NEVER elect into "honor" (Paleoconservative Directive drops fundraise to +0 Aq!) unless we have >= 2 Glory Chits!
            boolean allowHonor = com.hf4all.game.engine.Politics.gloryChits(g, me) >= 2;
            if (electable.contains(own) && (!"honor".equals(own) || allowHonor)) elect = own;
            else if (electable.contains("freedom")) elect = "freedom";
            else if (electable.contains("equality")) elect = "equality";
            else if (electable.contains("individuality")) elect = "individuality";
            else if (electable.contains("unity")) elect = "unity";
            else if (allowHonor && electable.contains("honor")) elect = "honor";
        }
        return ops.exec(Cmd.of("ops.fundraise", elect, null, null).labeled("fundraise" + (elect != null ? " +delegate " + elect : "")));
    }

    public static int pickDisposableHandIdx(Player p, Set<String> keepCards) {
        CardDb db = GameData.get().cards;
        // Count cards per deck in Hand so we NEVER discard our only bernal/gw/robonaut/refinery/support!
        Map<String, Integer> deckCounts = new HashMap<>();
        for (String id : p.hand) {
            String d = db.deckOf(id);
            if (d != null) deckCounts.merge(d, 1, Integer::sum);
        }
        boolean hasHome = BernalStack.hasHome(p);
        // Pass 1: prefer discarding a duplicate deck card (INCLUDING a duplicate bernal card so Academia NEVER deadlocks!)
        for (int i = 0; i < p.hand.size(); i++) {
            String id = p.hand.get(i);
            if (com.hf4all.game.engine.Contracts.isContract(id)) continue;
            if (keepCards != null && keepCards.contains(id)) continue;
            String d = db.deckOf(id);
            if ("gw".equals(d)) continue;
            if (deckCounts.getOrDefault(d, 0) >= 2) return i;
        }
        // Pass 2: any unreserved non-essential card (protect sole bernal/gw/robonaut/refinery and pre-Home sole gen/reactor/radiator!)
        for (int i = 0; i < p.hand.size(); i++) {
            String id = p.hand.get(i);
            if (com.hf4all.game.engine.Contracts.isContract(id)) continue;
            if (keepCards != null && keepCards.contains(id)) continue;
            String d = db.deckOf(id);
            if ("bernal".equals(d) || "gw".equals(d) || "robonaut".equals(d) || "refinery".equals(d)) continue;
            if (!hasHome && ("generator".equals(d) || "reactor".equals(d) || "radiator".equals(d))) continue;
            return i;
        }
        // Pass 3 (anti-deadlock under Academia): discard any non-contract, non-gw card NOT in keepCards (allowing extra bernal too)
        int worst = -1, worstMass = -1;
        for (int i = 0; i < p.hand.size(); i++) {
            String id = p.hand.get(i);
            if (com.hf4all.game.engine.Contracts.isContract(id)) continue;
            if (keepCards != null && keepCards.contains(id)) continue;
            String d = db.deckOf(id);
            if ("gw".equals(d)) continue;
            if ("bernal".equals(d) && deckCounts.getOrDefault("bernal", 0) < 2) continue;
            CardStats st = Cards.sideStats(id, "w");
            int m = st != null && st.mass != null ? st.mass : 0;
            if (m > worstMass) { worstMass = m; worst = i; }
        }
        return worst;
    }

    public static boolean transferCardsFromBankToRocket(GameOps ops, List<String> cardIds) {
        GameState g = ops.state();
        Player p = g.players.get(ops.me());
        // Never attempt transfer if Rocket exists and is NOT colocated with the Bank!
        if (p.stacks.rocket != null && !StateOps.atBank(p, p.stacks.rocket.node)) return false;
        String bankKey = BernalStack.hasHome(p) ? BernalStack.homeKey(p) : "leo";
        Stack bank = p.stacks.get(bankKey);
        if (bank == null) return false;
        List<Integer> idxs = new ArrayList<>();
        Set<String> need = new HashSet<>(cardIds);
        int addMass = 0;
        for (int i = 0; i < bank.cards.size(); i++) {
            CardInst c = bank.cards.get(i);
            if (c.crew != null && p.stacks.rocket == null) { idxs.add(i); addMass += Cards.massOf(c); }
            else if (need.remove(c.id)) { idxs.add(i); addMass += Cards.massOf(c); }
        }
        if (idxs.isEmpty()) return false;
        // Guard against Dry Mass > 32 or Wet Mass > 32 before transferring onto an existing Rocket!
        Stack r = p.stacks.rocket;
        if (r != null) {
            int curDry = r.fuel != null ? r.fuel.dry : StateOps.cargoMass(p, "rocket");
            if (curDry + addMass > FuelTrack.MAX_MASS) return false;
            if (r.fuel != null) {
                int curWet = FuelTrack.stepToPos(r.fuel.wet).mass();
                int over = curWet + addMass - FuelTrack.MAX_MASS;
                if (over > 0) {
                    int wf = wholeFts(r);
                    if (wf > 0) ops.exec(Cmd.of("actions.fuelToFt", Math.min(wf, over + 1), "rocket").labeled("unload excess fuel before card transfer"));
                    // Re-check after unloading fuel
                    Stack r2 = ops.state().players.get(ops.me()).stacks.rocket;
                    if (r2 != null && r2.fuel != null && FuelTrack.stepToPos(r2.fuel.wet).mass() + addMass > FuelTrack.MAX_MASS) return false;
                }
            }
        }
        return ops.exec(Cmd.of("actions.transfer", bankKey, "rocket", idxs, 0, 0).labeled("load cards into Rocket at Bank"));
    }

    public static int bestOperationalIsru(GameState g, Stack s) {
        if (s == null || s.cards.isEmpty()) return 99;
        String zone = s.node != null ? GameData.get().map.zoneOf(s.node) : "earth";
        Cards.Analysis an = Cards.analyze(s.cards, zone);
        int best = 99;
        for (int i = 0; i < s.cards.size(); i++) {
            if (!Cards.operational(an, i)) continue;
            CardStats st = an.st.get(i);
            if (st.isru != null) best = Math.min(best, st.isru.r);
        }
        return best;
    }

    public static Set<Integer> uidsOf(Stack s) {
        Set<Integer> out = new HashSet<>();
        if (s != null) for (CardInst c : s.cards) if (c.uid != null) out.add(c.uid);
        return out;
    }

    public static int wholeFts(Stack s) {
        if (s == null || s.fuel == null) return 0;
        int n = 0;
        while (s.fuel.dry + n + 1 <= FuelTrack.MAX_MASS && s.fuel.wet >= FuelTrack.massToStep(s.fuel.dry + n + 1)) n++;
        return n;
    }

    public static String stackLoc(GameState g, int seat, String key) {
        Stack s = g.players.get(seat).stacks.get(key);
        return s == null ? "none" : (s.node + ":" + s.cards.size());
    }
}
