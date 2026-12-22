package com.hf4all.game.bot.portfolio;

import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.Flight;
import com.hf4all.game.bot.GameOps;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.Routes;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.bot.goals.ColonistUse;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.Actions;
import com.hf4all.game.engine.Augmentations;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.CardStats;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Colonists;
import com.hf4all.game.engine.FuelTrack;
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
import java.util.Map;
import java.util.Set;

/**
 * Builders for the 2nd Bernal (Outer-System Dirtside Lab), Home Bernal Lab Promotion,
 * Colonization / Homesteading, Batched Implants, and Colonist Profession Deployment.
 *
 * <p>Directly targets:
 * <ul>
 *   <li>2 Bernals, 1-2 Promoted (Labs -> up to 4 Colonists working simultaneously!),</li>
 *   <li>Outer-system Bernal anchored in Jupiter+ adjacent to 3+ high-hydration Factories,</li>
 *   <li>Heavy usage of Colonist free actions (Prospector, Industrialist, Miner, Engineer).</li>
 * </ul>
 */
public final class BernalAndColonistBuilders {

    private BernalAndColonistBuilders() {}

    public static List<MpcProject> buildAll(
            GameState g, int seat, Regime regime, ShadowPrices prices, SpaceCraftHelper craft,
            OuterClusterPlanner.Cluster outerCluster) {
        List<MpcProject> out = new ArrayList<>();
        if (regime.m2) {
            MpcProject promNow = buildImmediatePromotions(g, seat, regime, prices);
            if (promNow != null) out.add(promNow);

            MpcProject dirtside = buildSecondBernalProject(g, seat, regime, prices, craft, outerCluster);
            if (dirtside != null) out.add(dirtside);

            MpcProject homeLab = buildHomeBernalPromotion(g, seat, regime, prices, craft);
            if (homeLab != null) out.add(homeLab);
        }
        MpcProject col = buildColonyAndHomestead(g, seat, regime, prices, outerCluster);
        if (col != null) out.add(col);

        MpcProject imp = buildBatchedImplant(g, seat, regime, prices);
        if (imp != null) out.add(imp);

        return out;
    }

    /* ================================================================ 1. IMMEDIATE PROMOTIONS (Bernals / Colonists / Freighter / GW) */

    private static MpcProject buildImmediatePromotions(GameState g, int seat, Regime regime, ShadowPrices prices) {
        GameState sc = Sim.asCurrent(g, seat);
        List<Promotion.Opt> opts = Promotion.options(sc);
        if (opts.isEmpty()) return null;
        Player p = g.players.get(seat);

        int bestIdx = -1;
        double bestVal = 0.0;
        boolean bestFree = false;
        String bestLabel = null;
        String bestNode = null;
        for (int i = 0; i < opts.size(); i++) {
            Promotion.Opt o = opts.get(i);
            if (o.owner != null || o.block != null) continue;
            Stack st = p.stacks.get(o.key);
            if (st == null || o.idx >= st.cards.size()) continue;
            CardInst card = st.cards.get(o.idx);
            boolean free = ColonistUse.freeProspector(g, seat, o.node);
            double v;
            boolean isBernal = BernalStack.isBernalCard(card);
            if (isBernal) v = 28.0; // Lab! +1 Colonist + universal Promotion site + huge VP!
            else if (com.hf4all.game.engine.Isotope.isGw(card)) v = prices.cfg().twPromoValue;
            else if (com.hf4all.game.engine.FreighterStack.isFreighterCard(card)) v = 10.0;
            else v = 6.0; // Colonist promotion
            if (free) v += 4.0;
            if (v > bestVal) {
                bestVal = v;
                bestIdx = i;
                bestFree = free;
                bestNode = o.node;
                bestLabel = (free ? "[FREE Prospector] " : "") + "Promote " + GameData.get().cards.def(card.id).front().name + " at " + GameData.get().map.name(o.node);
            }
        }
        if (bestIdx < 0) return null;
        int idx = bestIdx;
        boolean free = bestFree;
        boolean isLabPromo = bestVal >= 24.0;
        return new MpcProject(
                "promote:now:" + idx, MpcProject.Kind.DIRTSIDE_LAB,
                isLabPromo ? MpcProject.PriorityClass.PRIMARY : MpcProject.PriorityClass.BACKGROUND,
                bestLabel, bestNode,
                Set.of(), Set.of(), Set.of(), 0, 0,
                bestVal, 6.0, 0.0, 1, free ? 0 : 1, !free,
                ops -> ops.exec(Cmd.of("ops.promote", idx, null, free).labeled("promote card")),
                s -> "promoted:" + idx);
    }

    /* ================================================================ 2. SECOND BERNAL (OUTER-SYSTEM DIRTSIDE LAB) */

    private static MpcProject buildSecondBernalProject(
            GameState g, int seat, Regime regime, ShadowPrices prices, SpaceCraftHelper craft,
            OuterClusterPlanner.Cluster outerCluster) {
        Player p = g.players.get(seat);
        boolean secondInSpace = hasSecondBernalInSpace(p, regime.homeBernalKey);
        boolean hasOuterFac = outerCluster != null && outerCluster.ownFactoriesHere() >= 1;
        // Wait until >= 2 Factories (or an Outer Cluster Factory!) before draining 10+ Aquas on 2nd Bernal (lets Factory economy snowball first!)
        if ((!regime.hasHomeBernal && !secondInSpace) || regime.hasSecondBernal || regime.yearsLeft < 6) return null;
        if (!secondInSpace && regime.factoryCount < 2 && !hasOuterFac) return null;
        String homeKey = regime.homeBernalKey != null ? regime.homeBernalKey : BernalStack.KALPANA;
        String secondKey = BernalStack.KALPANA.equals(homeKey) ? BernalStack.STANFORD : BernalStack.KALPANA;
        CardDb db = GameData.get().cards;

        // Choose target anchorage: anchorable right now (has own Factory adjacent), OR planned Outer Cluster for early prep (research/build/support)!
        String anchorable = chooseBestDirtsideAnchorage(g, seat, outerCluster);
        String prepTarget = anchorable != null ? anchorable : (outerCluster != null ? outerCluster.anchorage() : null);
        if (prepTarget == null) return null;
        String anchorage = prepTarget;
        boolean canAnchorAtTarget = anchorable != null && anchorable.equals(anchorage);
        GameMap map = GameData.get().map;
        boolean isOuter = OuterClusterPlanner.OUTER_ZONES.contains(map.zoneOf(anchorage));
        int dirtsideHyd = dirtsideHydrationAt(g, seat, anchorage);
        int dirtsideFacs = dirtsideFactoryCountAt(g, seat, anchorage);
        boolean isPlannedOuter = outerCluster != null && anchorage.equals(outerCluster.anchorage());
        double value = 6.0 + dirtsideHyd + (isOuter ? 12.0 : 2.0) + (isPlannedOuter ? 8.0 : 0.0)
                + prices.cfg().dirtsideLabBonus + prices.cfg().colonistValue;

        // Stage A: Unanchored 2nd Bernal already in space -> anchor if at anchorage (transferring any supports still on Rocket if colocated!)
        Stack b2 = p.stacks.get(secondKey);
        if (b2 != null && !b2.cards.isEmpty() && !BernalStack.isAnchored(b2)) {
            boolean push = StateOps.hasPowersat(g, p);
            boolean canAnchorNow = BernalStack.anchorOpt(g, p, secondKey, push).ok;
            boolean rocketColocated = p.stacks.rocket != null && b2.node != null && b2.node.equals(p.stacks.rocket.node);
            if (canAnchorNow || (rocketColocated && anchorage.equals(b2.node))) {
                boolean freeInd = ColonistUse.freeIndustrialist(g, seat, b2.node);
                return new MpcProject(
                        "dirtside:anchor", MpcProject.Kind.DIRTSIDE_LAB, MpcProject.PriorityClass.PRIMARY,
                        (freeInd ? "[FREE Industrialist] " : "") + "Anchor 2nd Bernal at " + map.name(b2.node), b2.node,
                        rocketColocated ? Set.of(secondKey, "rocket") : Set.of(secondKey), Set.of(), CoreBuilders.uidsOf(b2), 0, 0,
                        value, 6.0, 0.0, 1, freeInd ? 0 : 1, !freeInd,
                        ops -> {
                            GameState ng = ops.state();
                            Player np = ng.players.get(ops.me());
                            if (!BernalStack.anchorOpt(ng, np, secondKey, push).ok) {
                                transferMissingSupportsToBernal(ops, "rocket", secondKey, map.zoneOf(b2.node), push);
                            }
                            ng = ops.state();
                            np = ng.players.get(ops.me());
                            if (!BernalStack.anchorOpt(ng, np, secondKey, push).ok) return false;
                            boolean useFree = ColonistUse.freeIndustrialist(ng, ops.me(), b2.node);
                            return ops.exec(Cmd.of("ops.anchor", secondKey, push, useFree, false).labeled("anchor 2nd Bernal"));
                        },
                        s -> BernalStack.isAnchored(s.players.get(seat).stacks.get(secondKey)) ? "anchored" : b2.node);
            }
        }

        // Stage B: 2nd Bernal card already carried aboard Rocket -> verify non-solar supports for targetZone BEFORE departing Bank!
        Stack rocket = p.stacks.rocket;
        int bernalInRocket = rocket != null ? BernalStack.indexOfCard(rocket.cards) : -1;
        if (bernalInRocket >= 0) {
            String targetZone = map.zoneOf(anchorage);
            boolean push = StateOps.hasPowersat(g, p);
            if (StateOps.atBank(p, rocket.node) && !bernalOperationalInZone(rocket.cards, bernalInRocket, targetZone, push)) {
                MpcProject prepSupport = prepareSecondBernalSupport(g, seat, rocket.cards, bernalInRocket, targetZone, push, value, canAnchorAtTarget, prices);
                if (prepSupport != null) return prepSupport;
            }
            if (!canAnchorAtTarget) return null; // Wait until an adjacent Factory exists (2A5a) before flying 2nd Bernal out!
            if (anchorage.equals(rocket.node)) {
                return new MpcProject(
                        "dirtside:unload-anchor", MpcProject.Kind.DIRTSIDE_LAB, MpcProject.PriorityClass.PRIMARY,
                        "Unload & Anchor 2nd Bernal at " + map.name(anchorage), anchorage,
                        Set.of("rocket", secondKey), Set.of(), CoreBuilders.uidsOf(rocket), 0, 0,
                        value, 6.0, 0.0, 1, 1, true,
                        ops -> unloadAndAnchorSecondBernal(ops, secondKey),
                        s -> BernalStack.isAnchored(s.players.get(seat).stacks.get(secondKey)) ? "anchored" : "unloading");
            }
            int maxStrip = Math.max(0, FuelTrack.MAX_MASS - (rocket.fuel == null ? 1 : rocket.fuel.dry));
            int extraTanks = StateOps.atBank(p, rocket.node)
                    ? Math.min(prices.cfg().maxFuelTanksAtBank, Math.min(p.aquas, maxStrip))
                    : 0;
            int curSteps = rocket.fuel == null ? 0 : FuelTrack.fuelSteps(rocket.fuel);
            int dry = rocket.fuel != null ? rocket.fuel.dry : Math.max(1, StateOps.cargoMass(p, "rocket"));
            // Query ONE cached Routes tree (reused across all target orbits AND staging Factories!) so we never run 6 uncached searches!
            Routes carrierRoutes = craft.routesOf(g, seat, "rocket", extraTanks);
            List<String> targetOrbits = new ArrayList<>();
            targetOrbits.add(anchorage);
            for (String alt : listFallbackAnchorages(g, seat, anchorage)) targetOrbits.add(alt);
            String chosenOrb = null;
            RoutePlan rp = null;
            if (carrierRoutes != null) {
                for (String orb : targetOrbits) {
                    RoutePlan candRp = craft.bestRoute(carrierRoutes, orb, rocket, curSteps, prices, null, prices.cfg().maxBeltLossP);
                    if (candRp == null) {
                        candRp = craft.bestRoute(carrierRoutes, orb, rocket, curSteps, prices, null, 0.45);
                    }
                    if (candRp != null && candRp.legNow() != null) {
                        chosenOrb = orb;
                        rp = candRp;
                        break;
                    }
                }
            }
            if (rp != null && rp.legNow() != null && chosenOrb != null) {
                String destOrb = chosenOrb;
                RoutePlan.Leg leg = rp.legNow();
                int needTanks = StateOps.atBank(p, rocket.node) ? ShadowPrices.tanksForSteps(dry, curSteps, Math.max(0, rp.fuelSpent - curSteps)) : 0;
                int finao = rp.hazards * Actions.finaoCost(g, p);
                if (needTanks + finao <= p.aquas) {
                    Integer engUid = craft.engineUidForLeg(g, seat, "rocket", leg, needTanks);
                    if (engUid != null) {
                        int dHyd = dirtsideHydrationAt(g, seat, destOrb);
                        int dFacs = dirtsideFactoryCountAt(g, seat, destOrb);
                        return new MpcProject(
                                "dirtside:fly:" + destOrb, MpcProject.Kind.DIRTSIDE_LAB, MpcProject.PriorityClass.PRIMARY,
                                "Carry 2nd Bernal as Cargo to " + map.name(destOrb) + " (hyd=" + dHyd + ", facs=" + dFacs + ")", destOrb,
                                Set.of("rocket", secondKey), Set.of(), CoreBuilders.uidsOf(rocket),
                                needTanks + finao, 0,
                                value + 14.0, 6.0, prices.routeBeltLossP(rp, rocket) * prices.writeOffCost(rocket),
                                rp.turns + 1, 1, false,
                                ops -> {
                                    Player mp = ops.state().players.get(ops.me());
                                    if (StateOps.atBank(mp, mp.stacks.rocket.node) && needTanks > 0 && mp.aquas >= needTanks) {
                                        CoreBuilders.loadBankFuel(ops, "rocket", needTanks);
                                    }
                                    Flight.Outcome res = Flight.fly(ops, null, "rocket", leg, engUid);
                                    if (res == Flight.Outcome.FLOWN && destOrb.equals(ops.state().players.get(ops.me()).stacks.rocket.node)) {
                                        unloadAndAnchorSecondBernal(ops, secondKey);
                                    }
                                    return res != Flight.Outcome.NOT_STARTED;
                                },
                                s -> BernalStack.isAnchored(s.players.get(seat).stacks.get(secondKey)) ? "anchored" : CoreBuilders.stackLoc(s, seat, "rocket"));
                    }
                } else {
                    return CoreBuilders.fundraiseFor("dirtside:money-fuel", MpcProject.Kind.DIRTSIDE_LAB,
                            "Raise " + (needTanks + finao) + " Aq fuel to deliver 2nd Bernal to " + map.name(destOrb),
                            needTanks + finao, value + 10.0, Math.max(2, (needTanks + finao - p.aquas) / 2 + 1), Set.of("rocket", secondKey), Set.of());
                }
            }
            // If at Bank with low Aquas, check if full-tank Fuel Strip reaches anchorage -> fundraise for fuel!
            if (StateOps.atBank(p, rocket.node) && p.aquas < Math.min(prices.cfg().maxFuelTanksAtBank, maxStrip)) {
                int fullT = Math.min(prices.cfg().maxFuelTanksAtBank, maxStrip);
                Routes fullR = craft.routesTo(g, seat, "rocket", anchorage, fullT);
                RoutePlan fullRp = craft.bestRoute(fullR, anchorage, rocket, curSteps, prices, null, 0.45);
                if (fullRp != null && fullRp.legNow() != null) {
                    int nt = ShadowPrices.tanksForSteps(dry, curSteps, Math.max(0, fullRp.fuelSpent - curSteps));
                    int fa = fullRp.hazards * Actions.finaoCost(g, p);
                    if (nt <= fullT && nt + fa > p.aquas) {
                        return CoreBuilders.fundraiseFor("dirtside:money-fuel", MpcProject.Kind.DIRTSIDE_LAB,
                                "Raise " + (nt + fa) + " Aq fuel for 2nd Bernal flight to " + map.name(anchorage),
                                nt + fa, value + 10.0, Math.max(2, (nt + fa - p.aquas) / 2 + 1), Set.of("rocket", secondKey), Set.of());
                    }
                }
            }
            // If Rocket can refuel where it stands -> refuel!
            if (craft.canRefuelHere(g, seat, "rocket")) {
                return FactoryBuilders.buildLocalRefuelProject(g, seat, "dirtside:refuel", MpcProject.Kind.DIRTSIDE_LAB,
                        "Refuel 2nd Bernal Carrier", value, Set.of(), CoreBuilders.uidsOf(rocket));
            }
            // If an intermediate own Factory is reachable to stage & refuel toward anchorage -> stage there!
            Routes stageRoutes = carrierRoutes;
            if (stageRoutes != null) {
                String bestStage = null;
                RoutePlan bestStageRp = null;
                for (Map.Entry<String, Site> e : g.sites.entrySet()) {
                    Site st = e.getValue();
                    if (st == null || !st.factory || st.claim == null || st.claim != seat) continue;
                    String fid = e.getKey();
                    if (fid.equals(rocket.node)) continue;
                    RoutePlan srp = craft.bestRoute(stageRoutes, fid, rocket, curSteps, prices, null, 0.45);
                    if (srp == null || srp.legNow() == null) continue;
                    int nt = StateOps.atBank(p, rocket.node) ? ShadowPrices.tanksForSteps(dry, curSteps, Math.max(0, srp.fuelSpent - curSteps)) : 0;
                    if (nt + srp.hazards * Actions.finaoCost(g, p) > p.aquas) continue;
                    if (bestStageRp == null || srp.turns < bestStageRp.turns) { bestStageRp = srp; bestStage = fid; }
                }
                if (bestStage != null && bestStageRp != null) {
                    RoutePlan.Leg sleg = bestStageRp.legNow();
                    int nt = StateOps.atBank(p, rocket.node) ? ShadowPrices.tanksForSteps(dry, curSteps, Math.max(0, bestStageRp.fuelSpent - curSteps)) : 0;
                    Integer sEng = craft.engineUidForLeg(g, seat, "rocket", sleg, nt);
                    if (sEng != null) {
                        String stNode = bestStage;
                        return new MpcProject(
                                "dirtside:stage:" + stNode, MpcProject.Kind.DIRTSIDE_LAB, MpcProject.PriorityClass.PRIMARY,
                                "Stage 2nd Bernal Carrier via " + map.name(stNode) + " to refuel", stNode,
                                Set.of("rocket", secondKey), Set.of(), CoreBuilders.uidsOf(rocket), nt, 0,
                                value, 4.0, prices.routeBeltLossP(bestStageRp, rocket) * prices.writeOffCost(rocket),
                                bestStageRp.turns + 3, 1, false,
                                ops -> {
                                    Player mp = ops.state().players.get(ops.me());
                                    if (StateOps.atBank(mp, mp.stacks.rocket.node) && nt > 0 && mp.aquas >= nt) {
                                        CoreBuilders.loadBankFuel(ops, "rocket", nt);
                                    }
                                    return Flight.fly(ops, null, "rocket", sleg, sEng) != Flight.Outcome.NOT_STARTED;
                                },
                                s -> CoreBuilders.stackLoc(s, seat, "rocket"));
                    }
                }
            }
            // Safety valve: if Rocket is AT BANK carrying 2nd Bernal and STILL cannot reach ANY anchorage or staging Factory,
            // unload 2nd Bernal back to its Bernal stack so Rocket NEVER bricks in P=none!
            if (StateOps.atBank(p, rocket.node)) {
                return new MpcProject(
                        "dirtside:park-b2", MpcProject.Kind.DIRTSIDE_LAB, MpcProject.PriorityClass.PRIMARY,
                        "Park 2nd Bernal back at Home Bernal (Carrier needs better engine/range)", regime.bankNode,
                        Set.of("rocket", secondKey), Set.of(), Set.of(), 0, 0,
                        8.0, 2.0, 0.0, 1, 0, false,
                        ops -> {
                            GameState ng = ops.state();
                            Player np = ng.players.get(ops.me());
                            Stack nr = np.stacks.rocket;
                            if (nr == null) return false;
                            int biNow = BernalStack.indexOfCard(nr.cards);
                            if (biNow < 0) return false;
                            List<Integer> idxs = bernalSupportIndices(nr.cards, biNow, targetZone, push);
                            return ops.exec(Cmd.of("actions.transfer", "rocket", secondKey, idxs, 0, 0).labeled("park 2nd Bernal back at Bank"));
                        },
                        s -> "parked");
            }
            return null;
        }

        // Stage C: 2nd Bernal built at Home Bernal -> ensure non-solar supports exist across b2 + Bank + Rocket, then load onto Rocket!
        if (b2 != null && StateOps.atBank(p, b2.node)) {
            int bi2 = BernalStack.indexOfCard(b2.cards);
            String targetZone = map.zoneOf(anchorage);
            boolean push = StateOps.hasPowersat(g, p);
            if (bi2 >= 0) {
                List<CardInst> combined = new ArrayList<>(b2.cards);
                Stack bankSt = StateOps.bankStack(p);
                if (bankSt != null) {
                    for (CardInst c : bankSt.cards) {
                        if (c.crew == null && !BernalStack.isBernalCard(c)) combined.add(c);
                    }
                }
                if (rocket != null && StateOps.atBank(p, rocket.node)) combined.addAll(rocket.cards);
                if (!bernalOperationalInZone(combined, bi2, targetZone, push)) {
                    MpcProject prepSupport = prepareSecondBernalSupport(g, seat, combined, bi2, targetZone, push, value, canAnchorAtTarget, prices);
                    if (prepSupport != null) return prepSupport;
                }
            }
            if (!canAnchorAtTarget) return null; // 2nd Bernal + non-solar supports are ready at Home Bernal; wait until adjacent Factory is built (2A5a)!
            if (rocket != null && StateOps.atBank(p, rocket.node)) {
                return new MpcProject(
                        "dirtside:load-rocket", MpcProject.Kind.DIRTSIDE_LAB, MpcProject.PriorityClass.PRIMARY,
                        "Load 2nd Bernal + supports into Rocket for " + map.name(anchorage), anchorage,
                        Set.of("rocket", secondKey), Set.of(), CoreBuilders.uidsOf(b2), 4, 0,
                        value, 5.0, 0.0, 4, 1, false,
                        ops -> {
                            GameState ng = ops.state();
                            Player np = ng.players.get(ops.me());
                            Stack nb2 = np.stacks.get(secondKey);
                            Stack nr = np.stacks.rocket;
                            if (nb2 == null || nr == null) return false;
                            // 1. Unload non-Crew, non-Colonist, non-Thruster excess cargo (keeping best non-solar Thruster + its supports!)
                            //    so Rocket becomes a fast, lightweight 2nd Bernal Carrier (never exceeds Dry Mass 23 or Wet Mass 32!)
                            CardDb cdb = GameData.get().cards;
                            Set<Integer> keepIdxs = new HashSet<>();
                            int bestThIdx = -1;
                            double bestThFuel = 99.0;
                            Cards.Analysis rAn = Cards.analyze(nr.cards, targetZone, push, false);
                            for (int i = 0; i < nr.cards.size(); i++) {
                                CardInst c = nr.cards.get(i);
                                if (c.crew != null || Colonists.isColonist(c)) { keepIdxs.add(i); continue; }
                                if ("thruster".equals(cdb.deckOf(c.id)) && Cards.operational(rAn, i)) {
                                    CardStats ts = Cards.stats(c);
                                    if (ts != null && ts.thrust != null && ts.thrust.f < bestThFuel && (!Boolean.TRUE.equals(ts.solar) || push)) {
                                        bestThFuel = ts.thrust.f;
                                        bestThIdx = i;
                                    }
                                }
                            }
                            if (bestThIdx >= 0) {
                                List<Integer> thChain = Cards.chain(rAn, bestThIdx, null);
                                int thTherms = Cards.chainTherms(rAn, thChain);
                                int keepMass = 0;
                                Set<Integer> thKeep = new HashSet<>(thChain);
                                int gotT = 0;
                                for (int i = 0; i < nr.cards.size() && gotT < thTherms; i++) {
                                    CardStats st = rAn.st.get(i);
                                    if ("radiator".equals(st.deck) && !st.ab("fountain") && st.therms != null && st.therms > 0) {
                                        thKeep.add(i);
                                        gotT += st.therms;
                                    }
                                }
                                for (int ki : thKeep) keepMass += Cards.massOf(nr.cards.get(ki));
                                int baseKeepMass = 0;
                                for (int ki : keepIdxs) baseKeepMass += Cards.massOf(nr.cards.get(ki));
                                int b2EstMass = StateOps.cargoMass(np, secondKey);
                                if (baseKeepMass + keepMass + b2EstMass <= 20) keepIdxs.addAll(thKeep);
                            }
                            List<Integer> unloadIdxs = new ArrayList<>();
                            for (int i = 0; i < nr.cards.size(); i++) {
                                if (!keepIdxs.contains(i)) unloadIdxs.add(i);
                            }
                            if (!unloadIdxs.isEmpty() && homeKey != null && np.stacks.get(homeKey) != null) {
                                ops.exec(Cmd.of("actions.transfer", "rocket", homeKey, unloadIdxs, 0, 0).labeled("park non-Bernal cargo at Bank before loading 2nd Bernal"));
                            }
                            // 2. If Rocket holds fuel that would push Wet Mass past 32 when loading 2nd Bernal, convert excess fuel back into Bank FTs first!
                            ng = ops.state();
                            np = ng.players.get(ops.me());
                            nb2 = np.stacks.get(secondKey);
                            nr = np.stacks.rocket;
                            if (nb2 == null || nr == null) return false;
                            int b2Mass = StateOps.cargoMass(np, secondKey);
                            int rDry = nr.fuel != null ? nr.fuel.dry : StateOps.cargoMass(np, "rocket");
                            if (rDry + b2Mass > FuelTrack.MAX_DRY_TO_MOVE) return false;
                            if (nr.fuel != null) {
                                int curWet = FuelTrack.stepToPos(nr.fuel.wet).mass();
                                int over = curWet + b2Mass - FuelTrack.MAX_MASS;
                                if (over > 0) {
                                    int wf = CoreBuilders.wholeFts(nr);
                                    if (wf > 0) ops.exec(Cmd.of("actions.fuelToFt", Math.min(wf, over + 1), "rocket").labeled("unload excess fuel before 2nd Bernal transfer"));
                                }
                            }
                            nb2 = ops.state().players.get(ops.me()).stacks.get(secondKey);
                            if (nb2 == null) return false;
                            List<Integer> all = new ArrayList<>();
                            for (int i = 0; i < nb2.cards.size(); i++) all.add(i);
                            boolean ok = ops.exec(Cmd.of("actions.transfer", secondKey, "rocket", all, 0, 0).labeled("load 2nd Bernal as Rocket cargo"));
                            if (ok) {
                                transferMissingSupportsToBernal(ops, homeKey, "rocket", targetZone, push);
                                FactoryBuilders.boardHelpfulColonistsAtBank(ops, Set.of("industrialist", "prospector"));
                            }
                            return ok;
                        },
                        s -> "b2-in-rocket");
            }
            // If Rocket is away from Bank (and not carrying a kit), return it to pick up the 2nd Bernal!
            if (rocket != null && !StateOps.atBank(p, rocket.node)) {
                return FactoryBuilders.buildReturnToBank(g, seat, prices, craft, "dirtside:fetch-b2",
                        "Return Rocket to Bank to carry 2nd Bernal to " + map.name(anchorage), value, Set.of());
            }
            return null;
        }

        // 2nd Bernal card in Hand -> build at Home Bernal for 10 Aquas (free action 2A7c)!
        int bernalHandIdx = -1;
        for (int i = 0; i < p.hand.size(); i++) if ("bernal".equals(db.deckOf(p.hand.get(i)))) { bernalHandIdx = i; break; }
        if (bernalHandIdx >= 0) {
            String bId = p.hand.get(bernalHandIdx);
            if (p.aquas >= 10) {
                int idx = bernalHandIdx;
                return new MpcProject(
                        "dirtside:build:" + bId, MpcProject.Kind.DIRTSIDE_LAB, MpcProject.PriorityClass.BACKGROUND,
                        "Build 2nd Bernal at Home Bernal (10 Aq free action)", regime.bankNode,
                        Set.of(secondKey), Set.of(bId), Set.of(), 10, 0,
                        value, 4.0, 0.0, 4, 0, false,
                        ops -> ops.exec(Cmd.of("actions.buildBernal", idx, secondKey).labeled("build 2nd Bernal at Home Bernal")),
                        s -> s.players.get(seat).stacks.get(secondKey) != null ? "built" : "hand");
            }
            return CoreBuilders.fundraiseFor("dirtside:money", MpcProject.Kind.DIRTSIDE_LAB,
                    "Save 10 Aquas to build 2nd Bernal", 10, value, 3, Set.of(), Set.of(bId));
        }

        // Stage D: Research 2nd Bernal card early once we have >= 1 Factory (so it's built & prepped before Y45!)
        if (Operations.ownedCount(p, "bernal") < 2 && regime.factoryCount >= 1) {
            return CoreBuilders.researchDeckProject("dirtside:research", MpcProject.Kind.DIRTSIDE_LAB, MpcProject.PriorityClass.PRIMARY,
                    "Research 2nd Bernal for Outer Cluster Lab", "bernal", value * 0.75, 4, Set.of(), prices);
        }
        return null;
    }

    private static boolean unloadAndAnchorSecondBernal(GameOps ops, String secondKey) {
        GameState g = ops.state();
        int me = ops.me();
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        if (r == null) return false;
        int bi = BernalStack.indexOfCard(r.cards);
        if (bi < 0) return false;
        // Transfer the Bernal card PLUS its required supports AND radiators (Cards.chain excludes radiators!) into secondKey!
        String zone = GameData.get().map.zoneOf(r.node);
        boolean push = StateOps.hasPowersat(g, p);
        List<Integer> transferIdxs = bernalSupportIndices(r.cards, bi, zone, push);
        if (!ops.exec(Cmd.of("actions.transfer", "rocket", secondKey, transferIdxs, 0, 0).labeled("unload 2nd Bernal + supports + radiators"))) return false;
        g = ops.state();
        p = g.players.get(me);
        if (BernalStack.anchorOpt(g, p, secondKey, push).ok) {
            boolean freeInd = ColonistUse.freeIndustrialist(g, me, r.node);
            if (freeInd || g.turn.op == null) {
                ops.exec(Cmd.of("ops.anchor", secondKey, push, freeInd, false).labeled("anchor 2nd Bernal at Dirtside"));
            }
        }
        return true;
    }

    /**
     * Returns indices in {@code cards} for the Bernal card at {@code bernalIdx}, its support chain ({@link Cards#chain}),
     * AND non-fountain Radiators needed to satisfy {@link Cards#chainTherms} (matching {@link BernalStack#anchorOpt}!).
     */
    private static List<Integer> bernalSupportIndices(List<CardInst> cards, int bernalIdx, String zone, boolean push) {
        List<Integer> out = new ArrayList<>();
        if (bernalIdx < 0 || bernalIdx >= cards.size()) return out;
        Cards.Analysis an = Cards.analyze(cards, zone, push, true);
        List<Integer> chain = Cards.chain(an, bernalIdx, null);
        if (chain != null && !chain.isEmpty()) out.addAll(chain);
        else out.add(bernalIdx);
        int needTherms = Cards.chainTherms(an, out);
        if (needTherms > 0) {
            int haveTherms = 0;
            for (int i = 0; i < cards.size() && haveTherms < needTherms; i++) {
                if (out.contains(i)) continue;
                CardInst c = cards.get(i);
                if (c.crew != null || BernalStack.isBernalCard(c) || Colonists.isColonist(c)) continue;
                CardStats st = an.st.get(i);
                if (st != null && "radiator".equals(st.deck) && !st.ab("fountain") && st.therms != null && st.therms > 0) {
                    out.add(i);
                    haveTherms += st.therms;
                }
            }
        }
        out.sort(null);
        return out;
    }

    /** True if card {@code bernalIdx} in {@code cards} has all its supports Operational in {@code targetZone}. */
    private static boolean bernalOperationalInZone(List<CardInst> cards, int bernalIdx, String targetZone, boolean push) {
        if (bernalIdx < 0 || bernalIdx >= cards.size() || targetZone == null) return false;
        Cards.Analysis an = Cards.analyze(cards, targetZone, push, true);
        return Cards.operational(an, bernalIdx);
    }

    /** Transfers any non-solar support AND radiator cards from {@code srcKey} to {@code dstKey} needed to make the Bernal operational in {@code targetZone}. */
    private static boolean transferMissingSupportsToBernal(GameOps ops, String srcKey, String dstKey, String targetZone, boolean push) {
        GameState g = ops.state();
        Player p = g.players.get(ops.me());
        Stack src = p.stacks.get(srcKey);
        Stack dst = p.stacks.get(dstKey);
        if (src == null || dst == null || srcKey.equals(dstKey)) return false;
        int bi = BernalStack.indexOfCard(dst.cards);
        if (bi < 0) return false;
        if (bernalOperationalInZone(dst.cards, bi, targetZone, push)) return false;
        List<CardInst> combined = new ArrayList<>(dst.cards);
        int baseLen = combined.size();
        for (CardInst c : src.cards) {
            if (c.crew == null && !BernalStack.isBernalCard(c) && !Colonists.isColonist(c)) combined.add(c);
        }
        Cards.Analysis an = Cards.analyze(combined, targetZone, push, true);
        if (!Cards.operational(an, bi)) return false;
        List<Integer> fullNeed = bernalSupportIndices(combined, bi, targetZone, push);
        List<Integer> srcIdxs = new ArrayList<>();
        int addMass = 0;
        for (int ci : fullNeed) {
            if (ci >= baseLen) {
                CardInst needed = combined.get(ci);
                for (int si = 0; si < src.cards.size(); si++) {
                    if (src.cards.get(si).uid == needed.uid && !srcIdxs.contains(si)) {
                        srcIdxs.add(si);
                        addMass += Cards.massOf(src.cards.get(si));
                        break;
                    }
                }
            }
        }
        if (srcIdxs.isEmpty()) return false;
        // Guard Wet/Dry Mass <= 32 if dst is fueled (e.g. rocket!)
        if (dst.fuel != null) {
            if (dst.fuel.dry + addMass > FuelTrack.MAX_MASS) return false;
            int over = FuelTrack.stepToPos(dst.fuel.wet).mass() + addMass - FuelTrack.MAX_MASS;
            if (over > 0) {
                int wf = CoreBuilders.wholeFts(dst);
                if (wf > 0) ops.exec(Cmd.of("actions.fuelToFt", Math.min(wf, over + 1), dstKey).labeled("unload fuel before Bernal support transfer"));
            }
        }
        return ops.exec(Cmd.of("actions.transfer", srcKey, dstKey, srcIdxs, 0, 0).labeled("transfer 2nd Bernal support(s) + radiator"));
    }

    /** Prepares missing non-solar support card(s) for the 2nd Bernal by walking its ACTUAL missing requirement tree against {@code existingCards}! */
    private static MpcProject prepareSecondBernalSupport(
            GameState g, int seat, List<CardInst> existingCards, int bernalIdx, String targetZone, boolean push, double value, boolean canAnchorNow, ShadowPrices prices) {
        Player p = g.players.get(seat);
        CardDb db = GameData.get().cards;
        boolean outer = OuterClusterPlanner.OUTER_ZONES.contains(targetZone);
        if (bernalIdx < 0 || bernalIdx >= existingCards.size()) return null;
        CardStats bs = Cards.stats(existingCards.get(bernalIdx));
        if (bs == null || bs.req == null) return null;
        // Scale down prep priority when we don't even have an adjacent Factory to anchor at yet (so Factory #2/#3 ALWAYS win!)
        double effVal = canAnchorNow ? value * 0.85 : value * 0.35;
        int prepEta = canAnchorNow ? 2 : 5;

        // 1. Check if Bank stack already holds a matching support card that just needs transferring to Rocket!
        Stack bankSt = StateOps.bankStack(p);
        Stack rocket = p.stacks.rocket;
        if (bankSt != null && rocket != null && StateOps.atBank(p, rocket.node)) {
            List<CardInst> test = new ArrayList<>(rocket.cards);
            int bi = BernalStack.indexOfCard(test);
            if (bi >= 0) {
                for (CardInst c : bankSt.cards) {
                    if (c.crew == null && !BernalStack.isBernalCard(c)) test.add(c);
                }
                if (bernalOperationalInZone(test, bi, targetZone, push)) {
                    String hk = BernalStack.hasHome(p) ? BernalStack.homeKey(p) : "leo";
                    return new MpcProject(
                            "dirtside:load-supports", MpcProject.Kind.DIRTSIDE_LAB, MpcProject.PriorityClass.PRIMARY,
                            "Load 2nd Bernal non-solar supports onto Rocket", StateOps.bankNode(p),
                            Set.of("rocket"), Set.of(), Set.of(), 0, 0,
                            value, 5.0, 0.0, 2, 0, false,
                            ops -> transferMissingSupportsToBernal(ops, hk, "rocket", targetZone, push),
                            s -> "supports-loaded");
                }
            }
        }

        // 2. Walk the ACTUAL missing requirement tree against existingCards (so we NEVER boost duplicate generators when only a reactor/radiator is missing!)
        boolean needGen = false;
        CardStats chosenGen = null;
        if (bs.req.gen != null && !bs.req.gen.isEmpty()) {
            for (CardInst c : existingCards) {
                if (c.crew != null || BernalStack.isBernalCard(c)) continue;
                CardStats st = Cards.stats(c);
                if (st == null || !"generator".equals(st.deck)) continue;
                if (outer && !push && Boolean.TRUE.equals(st.solar)) continue;
                if (Cards.provides(st, "gen", bs.req.gen)) { chosenGen = st; break; }
            }
            needGen = (chosenGen == null);
        }
        List<String> reqReactors = new ArrayList<>();
        if (bs.req.reactor != null) reqReactors.addAll(bs.req.reactor);
        if (chosenGen != null && chosenGen.req != null && chosenGen.req.reactor != null) reqReactors.addAll(chosenGen.req.reactor);
        CardStats chosenReac = null;
        boolean needReac = false;
        if (!reqReactors.isEmpty()) {
            for (CardInst c : existingCards) {
                if (c.crew != null || BernalStack.isBernalCard(c)) continue;
                CardStats st = Cards.stats(c);
                if (st == null || !"reactor".equals(st.deck)) continue;
                if (outer && !push && Boolean.TRUE.equals(st.solar)) continue;
                if (Cards.provides(st, "reactor", reqReactors)) { chosenReac = st; break; }
            }
            needReac = (chosenReac == null);
        }
        int totalThermsNeeded = (bs.req.therms != null ? bs.req.therms : 0)
                + (chosenGen != null && chosenGen.req != null && chosenGen.req.therms != null ? chosenGen.req.therms : 0)
                + (chosenReac != null && chosenReac.req != null && chosenReac.req.therms != null ? chosenReac.req.therms : 0);
        int haveTherms = 0;
        for (CardInst c : existingCards) {
            if (c.crew != null || BernalStack.isBernalCard(c)) continue;
            CardStats st = Cards.stats(c);
            if (st != null && "radiator".equals(st.deck) && !st.ab("fountain") && st.therms != null) haveTherms += st.therms;
        }
        boolean needRad = totalThermsNeeded > haveTherms;

        List<Integer> handBoost = new ArrayList<>();
        List<String> handIds = new ArrayList<>();
        int cost = 0;
        int factor = (BernalStack.hasHome(p) ? BernalStack.HOME_BOOST_FACTOR : 1) * Operations.boostFactor(g, p);

        for (int i = 0; i < p.hand.size(); i++) {
            String id = p.hand.get(i);
            String d = db.deckOf(id);
            CardStats st = Cards.sideStats(id, "w");
            if (st == null || st.ab("fountain")) continue;
            if (outer && !push && Boolean.TRUE.equals(st.solar)) continue; // CRITICAL 2A5c: solar generators don't work in Jupiter+!
            boolean match = (needGen && "generator".equals(d) && Cards.provides(st, "gen", bs.req.gen))
                    || (needReac && "reactor".equals(d) && Cards.provides(st, "reactor", reqReactors))
                    || (needRad && "radiator".equals(d) && st.therms != null && st.therms > 0);
            if (match) {
                handBoost.add(i);
                handIds.add(id);
                cost += (st.mass != null ? st.mass : 1) * factor;
                if ("generator".equals(d)) needGen = false;
                if ("reactor".equals(d)) needReac = false;
                if ("radiator".equals(d)) { haveTherms += st.therms; needRad = totalThermsNeeded > haveTherms; }
            }
        }
        if (!handBoost.isEmpty()) {
            // Verify we don't boost duplicates when a matching card already sits in existingCards!
            if (p.aquas >= cost) {
                int c = cost;
                return new MpcProject(
                        "dirtside:boost-supp:" + handIds.get(0), MpcProject.Kind.DIRTSIDE_LAB, MpcProject.PriorityClass.PRIMARY,
                        "Boost 2nd Bernal non-solar support (" + c + " Aq)", StateOps.bankNode(p),
                        Set.of(), new HashSet<>(handIds), Set.of(), c, 0,
                        effVal, 4.0, 0.0, prepEta, 1, true,
                        ops -> {
                            Player mp = ops.state().players.get(ops.me());
                            List<Integer> idxs = SpaceCraftHelper.matchHandIndices(mp, handIds);
                            if (idxs.isEmpty()) return false;
                            List<Map<String, Object>> items = new ArrayList<>();
                            for (int hi : idxs) items.add(Map.of("handIdx", hi));
                            if (!ops.exec(Cmd.of("ops.boost", items, null, BernalStack.hasHome(mp)).labeled("boost 2nd Bernal support"))) return false;
                            Player np = ops.state().players.get(ops.me());
                            // Immediately transfer boosted support into 2nd Bernal stack (if built at Bank) OR Rocket (if carrying 2nd Bernal at Bank)
                            // so FactoryBuilders NEVER steals it from Home Bernal!
                            String hkNow = BernalStack.hasHome(np) ? BernalStack.homeKey(np) : "leo";
                            String skNow = BernalStack.KALPANA.equals(hkNow) ? BernalStack.STANFORD : BernalStack.KALPANA;
                            if (np.stacks.rocket != null && StateOps.atBank(np, np.stacks.rocket.node)
                                    && BernalStack.indexOfCard(np.stacks.rocket.cards) >= 0) {
                                CoreBuilders.transferCardsFromBankToRocket(ops, handIds);
                            } else if (np.stacks.get(skNow) != null && StateOps.atBank(np, np.stacks.get(skNow).node)) {
                                Stack bank = np.stacks.get(hkNow);
                                if (bank != null) {
                                    List<Integer> tIdxs = new ArrayList<>();
                                    Set<String> want = new HashSet<>(handIds);
                                    for (int bi = 0; bi < bank.cards.size(); bi++) {
                                        CardInst bc = bank.cards.get(bi);
                                        if (bc.crew == null && !BernalStack.isBernalCard(bc) && want.remove(bc.id)) tIdxs.add(bi);
                                    }
                                    if (!tIdxs.isEmpty()) {
                                        ops.exec(Cmd.of("actions.transfer", hkNow, skNow, tIdxs, 0, 0).labeled("store 2nd Bernal support in " + skNow));
                                    }
                                }
                            }
                            return true;
                        },
                        s -> "boosted-supp:" + handIds.get(0));
            }
            return CoreBuilders.fundraiseFor("dirtside:money-supp", MpcProject.Kind.DIRTSIDE_LAB,
                    "Raise Aquas for 2nd Bernal support (" + cost + " Aq)", cost, effVal, prepEta + 1, Set.of(), new HashSet<>(handIds));
        }

        // 3. Otherwise research the missing support deck ONLY if the visible top card actually satisfies our non-solar requirement!
        String missingDeck = needGen ? "generator" : needReac ? "reactor" : needRad ? "radiator" : null;
        if (missingDeck != null) {
            List<String> deckCards = g.decks.get(missingDeck);
            if (deckCards != null && !deckCards.isEmpty()) {
                String topId = deckCards.get(0);
                CardStats topSt = Cards.sideStats(topId, "w");
                boolean topOk = topSt != null && !topSt.ab("fountain") && !(outer && !push && Boolean.TRUE.equals(topSt.solar));
                if (topOk && "generator".equals(missingDeck)) topOk = Cards.provides(topSt, "gen", bs.req.gen);
                if (topOk && "reactor".equals(missingDeck)) topOk = Cards.provides(topSt, "reactor", reqReactors);
                if (topOk) {
                    return CoreBuilders.researchDeckProject("dirtside:res-supp:" + missingDeck, MpcProject.Kind.DIRTSIDE_LAB,
                            MpcProject.PriorityClass.PRIMARY, "Research non-solar " + missingDeck + " (" + topSt.name + ") for 2nd Bernal",
                            missingDeck, effVal, prepEta + 2, Set.of(), prices);
                }
            }
        }
        return null;
    }

    /* ================================================================ 3. HOME BERNAL PROMOTION (2nd Lab -> 4 Colonists!) */

    private static MpcProject buildHomeBernalPromotion(GameState g, int seat, Regime regime, ShadowPrices prices, SpaceCraftHelper craft) {
        Player p = g.players.get(seat);
        GameMap map = GameData.get().map;

        // Stage 0: If an unanchored Bernal (e.g. unanchored Home Bernal mid-HomeLab flight!) is in space -> fly it to its matching Colony orbit & anchor!
        if (regime.factoryCount >= 2 && regime.colonyCount >= 1) {
            for (String bk : BernalStack.KEYS) {
                Stack bs = p.stacks.get(bk);
                if (bs == null || bs.cards.isEmpty() || BernalStack.isAnchored(bs) || map.leo.equals(bs.node)) continue;
                int bi = BernalStack.indexOfCard(bs.cards);
                if (bi < 0 || "p".equals(bs.cards.get(bi).side)) continue;
                CardStats bst = Cards.stats(bs.cards.get(bi));
                if (bst == null || bst.dome == null) continue;
                String promoOrbit = findMatchingColonyOrbit(g, seat, bst.dome, bs.node);
                if (promoOrbit == null) continue;
                boolean push = StateOps.hasPowersat(g, p);
                if (promoOrbit.equals(bs.node) && BernalStack.anchorOpt(g, p, bk, push).ok) {
                    boolean freeInd = ColonistUse.freeIndustrialist(g, seat, bs.node);
                    return new MpcProject(
                            "homelab:anchor:" + promoOrbit, MpcProject.Kind.DIRTSIDE_LAB, MpcProject.PriorityClass.PRIMARY,
                            "Anchor Bernal at " + map.name(promoOrbit) + " for Lab Promotion!", promoOrbit,
                            Set.of(bk), Set.of(), CoreBuilders.uidsOf(bs), 0, 0,
                            18.0, 8.0, 0.0, 1, freeInd ? 0 : 1, !freeInd,
                            ops -> ops.exec(Cmd.of("ops.anchor", bk, push, freeInd, false).labeled("anchor Bernal at Colony for Lab")),
                            s -> BernalStack.isAnchored(s.players.get(seat).stacks.get(bk)) ? "anchored" : "flying");
                }
                Routes rts = craft.routesTo(g, seat, bk, promoOrbit, 0);
                int curSteps = bs.fuel != null ? FuelTrack.fuelSteps(bs.fuel) : 0;
                RoutePlan rp = craft.bestRoute(rts, promoOrbit, bs, curSteps, prices, null, prices.cfg().maxHomeBernalBeltP);
                if (rp != null && rp.legNow() != null) {
                    RoutePlan.Leg leg = rp.legNow();
                    Integer uid = craft.engineUidForLeg(g, seat, bk, leg, 0);
                    if (uid != null) {
                        return new MpcProject(
                                "homelab:fly:" + promoOrbit, MpcProject.Kind.DIRTSIDE_LAB, MpcProject.PriorityClass.PRIMARY,
                                "Fly Bernal to Colony orbit " + map.name(promoOrbit) + " for Lab Promotion", promoOrbit,
                                Set.of(bk), Set.of(), CoreBuilders.uidsOf(bs), 0, 0,
                                17.0, 8.0, prices.routeBeltLossP(rp, bs) * 10.0, rp.turns + 1, 1, false,
                                ops -> {
                                    Flight.Outcome res = Flight.fly(ops, null, bk, leg, uid);
                                    GameState ng = ops.state();
                                    Player np = ng.players.get(ops.me());
                                    Stack nb = np.stacks.get(bk);
                                    if (res == Flight.Outcome.FLOWN && nb != null && promoOrbit.equals(nb.node) && ng.turn.op == null
                                            && BernalStack.anchorOpt(ng, np, bk, push).ok) {
                                        ops.exec(Cmd.of("ops.anchor", bk, push, false, false).labeled("anchor Bernal at Colony same turn"));
                                    }
                                    return res != Flight.Outcome.NOT_STARTED;
                                },
                                s -> CoreBuilders.stackLoc(s, seat, bk));
                    }
                }
            }
        }

        if (!regime.hasHomeBernal || regime.yearsLeft < 10) return null;
        String hk = regime.homeBernalKey;
        // Wait until 2nd Bernal is ALREADY ANCHORED (so we keep 2 Bernals!) OR late game <= 22 years left!
        if (!regime.hasSecondBernal && regime.yearsLeft > 22) return null;
        Stack home = p.stacks.get(hk);
        if (home == null) return null;
        int bi = BernalStack.indexOfCard(home.cards);
        if (bi < 0 || "p".equals(home.cards.get(bi).side)) return null; // already Promoted!
        // Require a Colony matching Home Bernal's Dome + >= 2 Factories + M4 implants satisfied (if enabled)
        if (regime.colonyCount == 0 || regime.factoryCount < 2) return null;
        if (regime.promotionImplants && regime.implantedShapes.size() < 3) return null;
        CardStats bs = Cards.stats(home.cards.get(bi));
        if (bs == null || bs.dome == null) return null;

        String promoOrbit = findMatchingColonyOrbit(g, seat, bs.dome, null);
        if (promoOrbit == null) return null;

        String targetZone = map.zoneOf(promoOrbit);
        boolean push = StateOps.hasPowersat(g, p);
        // Check if Home Bernal ALREADY has its required supports aboard in targetZone AND a verified <=4-turn route exists after SIMULATED unanchor (free dirt fuel!)
        if (bernalOperationalInZone(home.cards, bi, targetZone, push)) {
            int freeTanks = Math.min(8, BernalStack.maxDirtTanks(p, hk));
            GameState sim = Sim.asCurrent(g, seat);
            sim.pending = null;
            sim.move = null;
            if (sim.turn != null) { sim.turn.op = null; sim.turn.moved = false; }
            try {
                BernalStack.unanchor(sim, hk, freeTanks, List.of());
            } catch (RuntimeException ex) {
                return null;
            }
            Stack simHome = sim.players.get(seat).stacks.get(hk);
            Routes testRoutes = craft.routesTo(sim, seat, hk, promoOrbit, 0);
            int simSteps = simHome != null && simHome.fuel != null ? FuelTrack.fuelSteps(simHome.fuel) : 0;
            double maxHomeBp = "red".equals(StateOps.season(g)) ? prices.cfg().maxHomeBernalBeltP : 0.45;
            RoutePlan testRp = craft.bestRoute(testRoutes, promoOrbit, simHome, simSteps, prices, null, maxHomeBp);
            if (testRp == null || testRp.turns > 7 || testRp.legNow() == null) return null;
            String orb = promoOrbit;
            int useTanks = Math.min(freeTanks, Math.max(2, ShadowPrices.tanksForSteps(simHome.fuel.dry, 0, testRp.fuelSpent) + 1));
            return new MpcProject(
                    "homelab:unanchor:" + orb, MpcProject.Kind.DIRTSIDE_LAB, MpcProject.PriorityClass.PRIMARY,
                    "Unanchor Home Bernal to promote into Lab at " + map.name(orb) + " (" + testRp.turns + "T)", orb,
                    Set.of(hk), Set.of(), CoreBuilders.uidsOf(home), 0, 0,
                    16.0, 8.0, 1.0, testRp.turns + 1, 2, false,
                    ops -> {
                        int maxT = BernalStack.maxDirtTanks(ops.state().players.get(ops.me()), hk);
                        int tanks = Math.min(useTanks, maxT);
                        if (!ops.exec(Cmd.of("actions.unanchor", hk, tanks, List.of()).labeled("unanchor Home Bernal for Lab promotion (" + tanks + " free dirt)"))) return false;
                        // Fly first leg toward promoOrbit on the same turn!
                        GameState ng = ops.state();
                        Routes rts = craft.routesTo(ng, ops.me(), hk, orb, 0);
                        Stack nb = ng.players.get(ops.me()).stacks.get(hk);
                        int cur = nb != null && nb.fuel != null ? FuelTrack.fuelSteps(nb.fuel) : 0;
                        RoutePlan rp = craft.bestRoute(rts, orb, nb, cur, prices, null, prices.cfg().maxHomeBernalBeltP);
                        if (rp != null && rp.legNow() != null) {
                            Integer uid = craft.engineUidForLeg(ng, ops.me(), hk, rp.legNow(), 0);
                            if (uid != null) Flight.fly(ops, null, hk, rp.legNow(), uid);
                        }
                        return true;
                    },
                    s -> BernalStack.isAnchored(s.players.get(seat).stacks.get(hk)) ? "anchored" : "flying");
        }

        // Otherwise boost a matching support (generator/reactor/radiator) from Hand to Home Bernal so it can unanchor next turn!
        CardDb db = GameData.get().cards;
        boolean outer = OuterClusterPlanner.OUTER_ZONES.contains(targetZone);
        int suppIdx = -1;
        for (int i = 0; i < p.hand.size(); i++) {
            String id = p.hand.get(i);
            String d = db.deckOf(id);
            if (!"generator".equals(d) && !"reactor".equals(d) && !"radiator".equals(d)) continue;
            CardStats st = Cards.sideStats(id, "w");
            if (st == null || st.ab("fountain") || (outer && !push && Boolean.TRUE.equals(st.solar))) continue;
            List<CardInst> test = new ArrayList<>(home.cards);
            test.add(CardInst.patent(id, "w", 99777));
            if (bernalOperationalInZone(test, bi, targetZone, push)) {
                suppIdx = i;
                break;
            }
        }
        if (suppIdx < 0) {
            // If Home Bernal still lacks a support card in Hand for Lab Promotion, research the missing support deck!
            MpcProject resSupp = prepareSecondBernalSupport(g, seat, home.cards, bi, targetZone, push, 14.0, true, prices);
            return resSupp;
        }
        int gIdx = suppIdx;
        String orb = promoOrbit;
        CardStats sSt = Cards.sideStats(p.hand.get(gIdx), "w");
        int bCost = (sSt != null && sSt.mass != null ? sSt.mass : 2) * BernalStack.HOME_BOOST_FACTOR * Operations.boostFactor(g, p);
        if (p.aquas < bCost) {
            return CoreBuilders.fundraiseFor("homelab:money:" + orb, MpcProject.Kind.DIRTSIDE_LAB,
                    "Raise " + bCost + " Aq for HomeLab support boost", bCost, 14.0, 2, Set.of(hk), Set.of(p.hand.get(gIdx)));
        }
        return new MpcProject(
                "homelab:boost-gen:" + orb, MpcProject.Kind.DIRTSIDE_LAB, MpcProject.PriorityClass.PRIMARY,
                "Boost support to Home Bernal for Lab promotion at " + map.name(orb), orb,
                Set.of(hk), Set.of(p.hand.get(gIdx)), Set.of(), bCost, 0,
                16.0, 6.0, 1.0, 4, 2, true,
                ops -> ops.exec(Cmd.of("ops.boost", List.of(Map.of("handIdx", gIdx)), null, true).labeled("boost support for HomeLab promotion")),
                s -> "homelab-prep:" + s.players.get(seat).stacks.get(hk).cards.size());
    }

    /* ================================================================ 4. COLONIZATION & HOMESTEADING */

    private static MpcProject buildColonyAndHomestead(GameState g, int seat, Regime regime, ShadowPrices prices, OuterClusterPlanner.Cluster outerCluster) {
        Player p = g.players.get(seat);
        GameMap map = GameData.get().map;

        // A. Direct free-action Colony build if our Human Colonist or Crew (NOT carrying Glory!) sits on a bare Factory!
        for (String key : List.of("rocket", "out1", "out2")) {
            Stack s = p.stacks.get(key);
            if (s == null || s.node == null) continue;
            Site st = g.sites.get(s.node);
            if (st == null || !st.factory || st.colony || st.claim == null || st.claim != seat) continue;
            if ("Kreutz Sungrazer".equals(map.name(s.node))) continue; // felony!
            GameMap.Node sn = map.node(s.node);
            // Prefer Human Colonist first (triggers Exomigration -> fresh Colonist + 2 delegates!), else Crew in endgame / first BEO colony
            Integer colUid = null;
            boolean crewSafe = false;
            for (CardInst c : s.cards) {
                if (Colonists.isColonist(c) && Colonists.isHuman(g, c)) {
                    CardStats cs = Cards.stats(c);
                    // Keep core field professions (Prospector/Industrialist/Miner) alive on Rocket for 2C1 free actions!
                    // Cycle Engineers / other professions via Exomigration (spawns fresh Colonist + 2 delegates + Colony!), OR consume any Colonist to unlock a Lab Dome or in Endgame!
                    boolean unlocksBernal = isDirtsideOfUnpromotedBernal(g, seat, s.node) || matchesUnpromotedBernalDome(g, seat, s.node);
                    boolean coreFieldProf = cs != null && ("prospector".equals(cs.profession) || "industrialist".equals(cs.profession)
                            || "miner".equals(cs.profession));
                    if (unlocksBernal || regime.phase == Regime.Phase.ENDGAME || !coreFieldProf) {
                        colUid = c.uid;
                        break;
                    }
                }
                if (c.crew != null && c.glory == null) crewSafe = true;
            }
            boolean useCrew = colUid == null && crewSafe && (regime.phase == Regime.Phase.ENDGAME || isDirtsideOfUnpromotedBernal(g, seat, s.node));
            if (colUid != null || useCrew) {
                Integer uid = colUid;
                boolean unlocksLabNow = isDirtsideOfUnpromotedBernal(g, seat, s.node) && matchesUnpromotedBernalDome(g, seat, s.node);
                double vp = 1.0 + (sn.sub ? 2.0 : 0.0) + (sn.astro ? 1.0 : 0.0)
                        + (unlocksLabNow ? 22.0 : isDirtsideOfUnpromotedBernal(g, seat, s.node) ? 8.0 : 0.0);
                return new MpcProject(
                        "colony:build:" + s.node, MpcProject.Kind.COLONY_IMPLANT,
                        unlocksLabNow ? MpcProject.PriorityClass.PRIMARY : MpcProject.PriorityClass.BACKGROUND,
                        "Build Colony at " + map.name(s.node) + (uid != null ? " (Colonist)" : " (Crew)"), s.node,
                        Set.of(), Set.of(), Set.of(), 0, 0,
                        vp, 3.0, 0.0, 1, 0, false,
                        ops -> ops.exec(Cmd.of("actions.buildColony", uid).labeled("build Colony at " + map.name(s.node))),
                        st2 -> {
                            Site ns = st2.sites.get(s.node);
                            return ns != null && ns.colony ? "colonized" : "bare";
                        });
            }
        }

        // B. Homesteading (2A4): surrender a Black-Side card at Bank to place a Colony on ANY bare Factory (great for outer Dirtsides!)
        if (regime.m2 && regime.colonistCount > 0) {
            GameState sc = Sim.asCurrent(g, seat);
            var hi = Colonists.homesteadInfo(sc, sc.players.get(seat));
            if (!hi.cards.isEmpty() && !hi.sites.isEmpty() && !hi.colonists.isEmpty()) {
                // Pick bare Factory that unlocks a Bernal Promotion Dome (HUGE PRIORITY!), or Submarine (+2), or Astrobiology (+1)
                Colonists.HomesteadInfo.Site bestSite = null;
                double bestVp = -1.0;
                for (var hs : hi.sites) {
                    GameMap.Node sn = map.node(hs.site());
                    if (sn == null) continue;
                    boolean unlocksBernal = matchesUnpromotedBernalDome(g, seat, hs.site());
                    boolean isDirt = isDirtsideOfUnpromotedBernal(g, seat, hs.site());
                    double v = 1.0 + (sn.sub ? 2.0 : 0.0) + (sn.astro ? 1.0 : 0.0)
                            + (unlocksBernal && isDirt ? 26.0 : unlocksBernal ? 18.0 : 0.0)
                            + (isDirt ? 6.0 : 0.0)
                            + (regime.beoColonyCount == 0 ? 4.0 : 0.0);
                    if (v > bestVp) { bestVp = v; bestSite = hs; }
                }
                if (bestSite != null && bestVp >= 3.0) {
                    // CRITICAL: Pick a SAFE expendable Black-Side card to surrender! NEVER sacrifice the Rocket's sole Robonaut/Refinery/Thruster!
                    Colonists.HomesteadInfo.Card chosenCard = pickSafeHomesteadCard(g, p, hi.cards);
                    if (chosenCard != null) {
                        var card = chosenCard;
                        var who = hi.colonists.get(0);
                        String chosenSite = bestSite.site();
                        boolean labUnlock = bestVp >= 18.0;
                        return new MpcProject(
                                "colony:homestead:" + chosenSite, MpcProject.Kind.COLONY_IMPLANT,
                                labUnlock ? MpcProject.PriorityClass.PRIMARY : MpcProject.PriorityClass.BACKGROUND,
                                "Homestead Colony on " + map.name(chosenSite) + (labUnlock ? " [LAB UNLOCK!]" : ""), chosenSite,
                                Set.of(), Set.of(), Set.of(), 0, 0,
                                bestVp, 4.0, 0.0, 1, 1, true,
                                ops -> ops.exec(Cmd.of("ops.homestead", card.key(), card.idx(), chosenSite, who.uid()).labeled("homestead " + map.name(chosenSite))),
                                st2 -> st2.sites.get(chosenSite) != null && st2.sites.get(chosenSite).colony ? "colonized" : "bare");
                    }
                }
            }
        }
        return null;
    }

    /* ================================================================ 5. BATCHED IMPLANT (M4) */

    private static MpcProject buildBatchedImplant(GameState g, int seat, Regime regime, ShadowPrices prices) {
        if (!Augmentations.on(g)) return null;
        GameState sc = Sim.asCurrent(g, seat);
        Augmentations.View v = Augmentations.view(sc);
        if (!v.ok() || v.places().isEmpty() || v.portfolio().isEmpty()) return null;

        for (Augmentations.Place pl : v.places()) {
            if (pl.owner() != null || pl.colonists().isEmpty()) continue;
            // Batch ALL new augmentation shapes available in portfolio onto colocated Colonists in ONE Operation!
            List<String> placements = new ArrayList<>();
            Set<String> alreadyPlaced = new HashSet<>(regime.implantedShapes);
            int colIdx = 0;
            for (String shape : v.portfolio()) {
                if (alreadyPlaced.contains(shape) || !v.reserve().contains(shape)) continue;
                // Find an eligible colonist at this place (Heart requires canHeart)
                Augmentations.ColView chosen = null;
                for (int k = 0; k < pl.colonists().size(); k++) {
                    Augmentations.ColView cv = pl.colonists().get((colIdx + k) % pl.colonists().size());
                    if ("heart".equals(shape) && !cv.canHeart()) continue;
                    chosen = cv;
                    colIdx = (colIdx + k + 1) % pl.colonists().size();
                    break;
                }
                if (chosen != null) {
                    placements.add(chosen.uid() + ":" + shape + ":" + shape);
                    alreadyPlaced.add(shape);
                }
            }
            if (placements.isEmpty()) continue;
            double vp = 0.0;
            for (String s : placements) {
                String shape = s.split(":")[1];
                vp += prices.cyberIconValue(shape);
            }
            boolean free = pl.free() != null;
            return new MpcProject(
                    "implant:batch:" + pl.node(), MpcProject.Kind.COLONY_IMPLANT, MpcProject.PriorityClass.BACKGROUND,
                    "Batch Implant " + placements.size() + " augmentation(s) at " + pl.name(), pl.node(),
                    Set.of(), Set.of(), Set.of(), 0, 0,
                    vp, placements.size() * 2.0, 0.0, 1, free ? 0 : 1, !free,
                    ops -> ops.exec(Cmd.of("ops.implant", pl.node(), null, false, pl.free(), List.of(), placements)
                            .labeled("batch implant " + placements.size() + " aug(s)")),
                    s -> "implants:" + Augmentations.used(s.players.get(seat)).size());
        }
        return null;
    }

    /* ================================================================ HELPERS */

    private static String chooseBestDirtsideAnchorage(GameState g, int seat, OuterClusterPlanner.Cluster outerCluster) {
        GameMap map = GameData.get().map;
        Player p = g.players.get(seat);
        CardDb.Dome secondDome = OuterClusterPlanner.secondBernalDome(p);
        // Prefer our planned 3+ site Outer Cluster (avg hyd >= 3) as soon as we have at least 1 Factory adjacent to it!
        if (outerCluster != null && outerCluster.ownFactoriesHere() >= 1) {
            return outerCluster.anchorage();
        }
        // Otherwise look for any valid anchorage with >= 1 own Factory (STRONGLY preferring ones matching 2nd Bernal's Promotion Dome for instant Lab!)
        String best = null;
        double bestScore = -1.0;
        int yearsLeft = g.config.cycles * 12 - g.year;
        for (GameMap.Node n : map.nodes().values()) {
            if (n.isSite() || "decorative".equals(n.t) || n.haz != null || n.land > 0) continue;
            if (BernalStack.isHomeOrbit(n.id) || SpaceCraftHelper.bernalOccupied(g, n.id)) continue;
            int facs = dirtsideFactoryCountAt(g, seat, n.id);
            if (facs == 0) continue;
            int hyd = dirtsideHydrationAt(g, seat, n.id);
            boolean outer = OuterClusterPlanner.OUTER_ZONES.contains(n.z);
            int adjSites = map.adjacentSites(n.id).size();
            // Do NOT settle for a 1-site Trojan or inner orbit while we still have time to build our 3-site Outer Cluster!
            if ((!outer || adjSites < 3) && outerCluster != null && yearsLeft > 28) continue;
            boolean domeMatch = false;
            if (secondDome != null) {
                for (String sid : map.adjacentSites(n.id)) {
                    Site st = g.sites.get(sid);
                    if (st != null && st.factory && st.claim != null && st.claim == seat
                            && OuterClusterPlanner.matchesDome(map.node(sid), secondDome)) {
                        domeMatch = true;
                        break;
                    }
                }
            }
            double sc = hyd * 2.0 + facs * 4.0 + (outer ? 16.0 : 0.0) + (adjSites >= 3 ? 10.0 : 0.0) + (domeMatch ? 45.0 : 0.0);
            if (sc > bestScore) { bestScore = sc; best = n.id; }
        }
        return best;
    }

    /** Fallback list of all valid anchorable orbits (adjacent to >= 1 own Factory) sorted by Outer + Dome + Hydration. */
    private static List<String> listFallbackAnchorages(GameState g, int seat, String exclude) {
        GameMap map = GameData.get().map;
        Player p = g.players.get(seat);
        CardDb.Dome secondDome = OuterClusterPlanner.secondBernalDome(p);
        record OrbScore(String id, double sc) {}
        List<OrbScore> cands = new ArrayList<>();
        for (GameMap.Node n : map.nodes().values()) {
            if (n.id.equals(exclude) || n.isSite() || "decorative".equals(n.t) || n.haz != null || n.land > 0) continue;
            if (BernalStack.isHomeOrbit(n.id) || SpaceCraftHelper.bernalOccupied(g, n.id)) continue;
            int facs = dirtsideFactoryCountAt(g, seat, n.id);
            if (facs == 0) continue;
            int hyd = dirtsideHydrationAt(g, seat, n.id);
            boolean outer = OuterClusterPlanner.OUTER_ZONES.contains(n.z);
            boolean dome = false;
            if (secondDome != null) {
                for (String sid : map.adjacentSites(n.id)) {
                    Site st = g.sites.get(sid);
                    if (st != null && st.factory && st.claim != null && st.claim == seat && OuterClusterPlanner.matchesDome(map.node(sid), secondDome)) {
                        dome = true; break;
                    }
                }
            }
            cands.add(new OrbScore(n.id, hyd * 2.0 + facs * 4.0 + (outer ? 16.0 : 0.0) + (dome ? 40.0 : 0.0)));
        }
        cands.sort((a, b) -> Double.compare(b.sc, a.sc));
        List<String> out = new ArrayList<>();
        for (int i = 0; i < Math.min(4, cands.size()); i++) out.add(cands.get(i).id);
        return out;
    }

    private static String findMatchingColonyOrbit(GameState g, int seat, CardDb.Dome dome, String preferNode) {
        GameMap map = GameData.get().map;
        String fallback = null;
        for (Map.Entry<String, Site> e : g.sites.entrySet()) {
            Site st = e.getValue();
            if (st == null || !st.colony || st.claim == null || st.claim != seat) continue;
            GameMap.Node sn = map.node(e.getKey());
            if (!OuterClusterPlanner.matchesDome(sn, dome)) continue;
            for (GameMap.Node cand : map.nodes().values()) {
                if (cand.isSite() || "decorative".equals(cand.t) || cand.haz != null || cand.land > 0) continue;
                if (BernalStack.isHomeOrbit(cand.id) || SpaceCraftHelper.bernalOccupied(g, cand.id)) continue;
                if (map.adjacentSites(cand.id).contains(e.getKey())) {
                    if (cand.id.equals(preferNode)) return cand.id;
                    if (fallback == null) fallback = cand.id;
                }
            }
        }
        return fallback;
    }

    private static boolean matchesUnpromotedBernalDome(GameState g, int seat, String siteId) {
        Player p = g.players.get(seat);
        GameMap.Node sn = GameData.get().map.node(siteId);
        if (sn == null) return false;
        CardDb db = GameData.get().cards;
        // Check ALL owned unpromoted Bernals (anchored, unanchored at Home Bernal, aboard Rocket, AND in Hand!)
        for (String sk : List.of(BernalStack.KALPANA, BernalStack.STANFORD, "rocket")) {
            Stack bs = p.stacks.get(sk);
            if (bs == null) continue;
            int bi = BernalStack.indexOfCard(bs.cards);
            if (bi < 0 || "p".equals(bs.cards.get(bi).side)) continue;
            CardStats cs = Cards.stats(bs.cards.get(bi));
            if (cs != null && OuterClusterPlanner.matchesDome(sn, cs.dome)) return true;
        }
        for (String cid : p.hand) {
            if ("bernal".equals(db.deckOf(cid))) {
                CardStats cs = Cards.sideStats(cid, "w");
                if (cs != null && OuterClusterPlanner.matchesDome(sn, cs.dome)) return true;
            }
        }
        return false;
    }

    private static int dirtsideHydrationAt(GameState g, int seat, String node) {
        int sum = 0;
        GameMap map = GameData.get().map;
        for (String sid : map.adjacentSites(node)) {
            if (Operations.isLuna(sid)) continue;
            Site st = g.sites.get(sid);
            if (st != null && st.factory) {
                GameMap.Node sn = map.node(sid);
                if (sn != null) sum += sn.water;
            }
        }
        return sum;
    }

    private static int dirtsideFactoryCountAt(GameState g, int seat, String node) {
        int c = 0;
        GameMap map = GameData.get().map;
        for (String sid : map.adjacentSites(node)) {
            if (Operations.isLuna(sid)) continue;
            Site st = g.sites.get(sid);
            if (st != null && st.factory && st.claim != null && st.claim == seat) c++;
        }
        return c;
    }

    private static boolean isDirtsideOfUnpromotedBernal(GameState g, int seat, String siteId) {
        Player p = g.players.get(seat);
        for (String bk : BernalStack.KEYS) {
            Stack bs = p.stacks.get(bk);
            if (bs == null || !BernalStack.isAnchored(bs)) continue;
            int bi = BernalStack.indexOfCard(bs.cards);
            if (bi < 0 || "p".equals(bs.cards.get(bi).side)) continue;
            if (BernalStack.isDirtsideOf(g, seat, bk, siteId)) return true;
        }
        return false;
    }

    private static boolean hasSecondBernalInSpace(Player p, String homeKey) {
        String secondKey = BernalStack.KALPANA.equals(homeKey) ? BernalStack.STANFORD : BernalStack.KALPANA;
        Stack b2 = p.stacks.get(secondKey);
        if (b2 != null && !b2.cards.isEmpty() && !BernalStack.isAnchored(b2)) return true;
        return p.stacks.rocket != null && BernalStack.indexOfCard(p.stacks.rocket.cards) >= 0;
    }

    /** Picks an expendable Black-Side card to surrender for Homesteading without cannibalizing Rocket's active Kit or Thruster! */
    private static Colonists.HomesteadInfo.Card pickSafeHomesteadCard(
            GameState g, Player p, List<Colonists.HomesteadInfo.Card> cards) {
        CardDb db = GameData.get().cards;
        // Pass 1: prefer cards NOT on Rocket (e.g. stored in Bank / Outpost / Bernal)!
        for (var hc : cards) {
            if ("rocket".equals(hc.key())) continue;
            Stack s = p.stacks.get(hc.key());
            if (s == null || hc.idx() >= s.cards.size()) continue;
            CardInst c = s.cards.get(hc.idx());
            if (BernalStack.isBernalCard(c)) continue;
            // Don't break an Anchored Bernal's operational support if it's in that Bernal stack
            if (BernalStack.isKey(hc.key())) {
                int bi = BernalStack.indexOfCard(s.cards);
                if (bi >= 0) {
                    List<CardInst> without = new ArrayList<>(s.cards);
                    without.remove(hc.idx());
                    int nbi = BernalStack.indexOfCard(without);
                    if (nbi >= 0 && !Cards.operational(Cards.analyze(without, GameData.get().map.zoneOf(s.node), StateOps.hasPowersat(g, p), true), nbi)) continue;
                }
            }
            return hc;
        }
        // Pass 2: if only on Rocket, ONLY surrender a duplicate/spare card (NEVER sole robonaut/refinery/thruster/needed support!)
        Stack r = p.stacks.rocket;
        if (r != null) {
            int robos = 0, refs = 0, thrusters = 0;
            for (CardInst c : r.cards) {
                if (c.crew != null) continue;
                String d = db.deckOf(c.id);
                if ("robonaut".equals(d)) robos++;
                else if ("refinery".equals(d)) refs++;
                else if ("thruster".equals(d)) thrusters++;
            }
            for (var hc : cards) {
                if (!"rocket".equals(hc.key()) || hc.idx() >= r.cards.size()) continue;
                CardInst c = r.cards.get(hc.idx());
                String d = db.deckOf(c.id);
                if ("robonaut".equals(d) && robos <= 1) continue;
                if ("refinery".equals(d) && refs <= 1) continue;
                if ("thruster".equals(d) && thrusters <= 1) continue;
                if ("generator".equals(d) || "reactor".equals(d) || "radiator".equals(d)) continue;
                return hc;
            }
        }
        return null;
    }
}
