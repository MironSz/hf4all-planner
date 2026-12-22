package com.hf4all.game.bot.portfolio;

import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.ContractEvaluator;
import com.hf4all.game.bot.Engines;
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
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.Elevators;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Futures;
import com.hf4all.game.engine.Isobank;
import com.hf4all.game.engine.Isotope;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.Politics;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.ContractRec;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Advanced Module Builders:
 * <ul>
 *   <li>GW/TW Thruster pipeline (Acquire -> ET Produce -> ShipSwap -> Supports -> Isotope Refuel),</li>
 *   <li>M4 Contracts (fulfill held contract),</li>
 *   <li>Space Elevators (2x stock price, always FINAO!),</li>
 *   <li>Freighter acquisition & ET production,</li>
 *   <li>Ready Futures (always FINAO!),</li>
 *   <li>Endgame VP harvesting (free cubes -> delegates, Rocket figure, Hand Bernal figure, Isotope exchange).</li>
 * </ul>
 */
public final class AdvancedBuilders {

    private AdvancedBuilders() {}

    public static List<MpcProject> buildAll(
            GameState g, int seat, Regime regime, ShadowPrices prices, SpaceCraftHelper craft, ContractEvaluator contractEval) {
        List<MpcProject> out = new ArrayList<>();
        if (regime.m1) {
            MpcProject gw = buildGwProject(g, seat, regime, prices, craft);
            if (gw != null) out.add(gw);
            MpcProject elev = buildElevatorProject(g, seat, regime, prices);
            if (elev != null) out.add(elev);
            MpcProject fr = buildFreighterProject(g, seat, regime, prices);
            if (fr != null) out.add(fr);
        }
        if (regime.m4) {
            MpcProject ct = buildHeldContractProject(g, seat, regime, prices, craft, contractEval);
            if (ct != null) out.add(ct);
        }
        if (regime.futuresEnabled) {
            MpcProject fut = buildReadyFutureProject(g, seat, regime, prices);
            if (fut != null) out.add(fut);
        }
        if (regime.phase == Regime.Phase.ENDGAME) {
            out.addAll(buildEndgameProjects(g, seat, regime, prices));
        }
        return out;
    }

    /* ================================================================ 1. GW / TW PIPELINE */

    private static MpcProject buildGwProject(GameState g, int seat, Regime regime, ShadowPrices prices, SpaceCraftHelper craft) {
        if (regime.factoryCount == 0 || regime.yearsLeft < 8) return null;
        Player p = g.players.get(seat);
        CardDb db = GameData.get().cards;

        // A. GW already Operational in Rocket -> mandatory isotope refuel up to 3 IF when at iso-standard Factory!
        Stack rocket = p.stacks.rocket;
        if (regime.hasOperationalGw && rocket != null && FuelPump.hasGw(rocket)) {
            if (FuelPump.isotopes(rocket) < 3.0 && regime.yearsLeft > 6) {
                GameState sc = Sim.asCurrent(g, seat);
                List<Operations.RefuelOpt> ropts = Operations.refuelOptions(sc);
                for (int i = 0; i < ropts.size(); i++) {
                    Operations.RefuelOpt o = ropts.get(i);
                    if ("rocket".equals(o.key) && "isotope".equals(o.grade)) {
                        int idx = i;
                        return new MpcProject(
                                "gw:iso-refuel", MpcProject.Kind.GW_TW, MpcProject.PriorityClass.PRIMARY,
                                "Isotope refuel Operational GW (" + String.format(java.util.Locale.ROOT, "%.1f", FuelPump.isotopes(rocket)) + "/3 IF)",
                                rocket.node,
                                Set.of("rocket"), Set.of(), CoreBuilders.uidsOf(rocket), 0, 0,
                                2.0, prices.cfg().gwBaseValue, 0.0, 2, 1, true,
                                ops -> {
                                    boolean ok = ops.exec(Cmd.of("ops.refuel", idx, "rocket", false, null).labeled("isotope refuel GW"));
                                    if (ok) FuelPump.to(ops, "rocket", "isotope");
                                    return ok;
                                },
                                s -> "iso:" + (int) FuelPump.isotopes(s.players.get(seat).stacks.rocket));
                    }
                }
            }
            return null;
        }

        // B. GW card in Hand -> ET produce at matching Factory!
        int gwHandIdx = -1;
        String gwId = null;
        for (int i = 0; i < p.hand.size(); i++) {
            if ("gw".equals(db.deckOf(p.hand.get(i)))) { gwHandIdx = i; gwId = p.hand.get(i); break; }
        }
        if (gwId != null) {
            String spec = ShadowPrices.blackSpec(db, gwId);
            String makerNode = findOwnFactoryOfSpec(g, seat, spec);
            if (makerNode != null) {
                boolean rocketHere = rocket != null && makerNode.equals(rocket.node);
                String targetKey = rocketHere ? "rocket" : (SpaceCraftHelper.freeOutpostKey(p) != null ? "new" : null);
                List<String> bernals = BernalStack.bernalsServing(g, seat, makerNode);
                if (!rocketHere && !bernals.isEmpty()) targetKey = bernals.get(0);
                // Also allow producing into an existing Outpost already standing at makerNode
                if (targetKey == null) {
                    for (String ok : List.of("out1", "out2")) {
                        Stack os = p.stacks.get(ok);
                        if (os != null && makerNode.equals(os.node)) { targetKey = ok; break; }
                    }
                }
                if (targetKey != null) {
                    int hIdx = gwHandIdx;
                    String tk = targetKey;
                    String id = gwId;
                    return new MpcProject(
                            "gw:et:" + id, MpcProject.Kind.GW_TW, MpcProject.PriorityClass.BACKGROUND,
                            "ET produce GW " + id + " at " + GameData.get().map.name(makerNode), makerNode,
                            Set.of(), Set.of(id), Set.of(), 0, 0,
                            2.0, prices.cfg().gwBaseValue, 0.0, 2, 1, true,
                            ops -> ops.exec(Cmd.of("ops.etProduce", makerNode, hIdx, tk, null, null, null).labeled("ET produce GW " + id)),
                            s -> Isotope.gwInSpace(s.players.get(seat)) != null ? "in-space" : "hand");
                }
            }
            return null;
        }

        // C. GW in an Outpost -> fly Rocket there and ShipSwap ONLY if combining Rocket + Outpost makes the GW Operational!
        for (String outKey : List.of("out1", "out2")) {
            Stack os = p.stacks.get(outKey);
            if (os == null || !FuelPump.hasGw(os)) continue;
            // Verify GW would actually be Operational once combined with Rocket (never fly to pick up an unsupported GW!)
            boolean gwWouldBeOp = false;
            if (rocket != null) {
                List<CardInst> combined = new ArrayList<>(os.cards);
                for (CardInst c : rocket.cards) if (c.crew == null && !BernalStack.isBernalCard(c)) combined.add(c);
                Cards.Analysis an = Cards.analyze(combined, "jupiter", StateOps.hasPowersat(g, p), false);
                for (int ci = 0; ci < combined.size(); ci++) {
                    if (Isotope.isGw(combined.get(ci)) && Cards.operational(an, ci)) { gwWouldBeOp = true; break; }
                }
            }
            if (!gwWouldBeOp) continue;
            if (rocket != null && os.node.equals(rocket.node)) {
                return new MpcProject(
                        "gw:ship-swap:" + outKey, MpcProject.Kind.GW_TW, MpcProject.PriorityClass.PRIMARY,
                        "ShipSwap Rocket with GW Outpost " + outKey, os.node,
                        Set.of("rocket"), Set.of(), CoreBuilders.uidsOf(os), 0, 0,
                        4.0, prices.cfg().gwBaseValue + 8.0, 0.0, 1, 0, false,
                        ops -> executeShipSwap(ops, outKey),
                        s -> FuelPump.hasGw(s.players.get(seat).stacks.rocket) ? "swapped" : "outpost");
            }
            if (rocket != null && os.node != null && !os.node.equals(rocket.node)) {
                int extraTanks = StateOps.atBank(p, rocket.node)
                        ? Math.min(prices.cfg().maxFuelTanksAtBank, Math.min(p.aquas, Math.max(0, FuelTrack.MAX_MASS - (rocket.fuel == null ? 1 : rocket.fuel.dry))))
                        : 0;
                Routes rts = craft.routesTo(g, seat, "rocket", os.node, extraTanks);
                int curSteps = rocket.fuel == null ? 0 : FuelTrack.fuelSteps(rocket.fuel);
                RoutePlan rp = craft.bestRoute(rts, os.node, rocket, curSteps, prices, null, prices.cfg().maxBeltLossP);
                if (rp != null && rp.legNow() != null) {
                    int dry = rocket.fuel != null ? rocket.fuel.dry : Math.max(1, StateOps.cargoMass(p, "rocket"));
                    int needTanks = StateOps.atBank(p, rocket.node) ? ShadowPrices.tanksForSteps(dry, curSteps, Math.max(0, rp.fuelSpent - curSteps)) : 0;
                    int finao = rp.hazards * Actions.finaoCost(g, p);
                    if (needTanks + finao <= p.aquas) {
                        RoutePlan.Leg leg = rp.legNow();
                        Integer engUid = craft.engineUidForLeg(g, seat, "rocket", leg, needTanks);
                        if (engUid != null) {
                            String targetNode = os.node;
                            String okKey = outKey;
                            return new MpcProject(
                                    "gw:fetch:" + okKey, MpcProject.Kind.GW_TW, MpcProject.PriorityClass.PRIMARY,
                                    "Fly Rocket to pick up GW Thruster at " + GameData.get().map.name(targetNode), targetNode,
                                    Set.of("rocket"), Set.of(), CoreBuilders.uidsOf(os), needTanks + finao, 0,
                                    4.0, prices.cfg().gwBaseValue + 10.0, prices.routeBeltLossP(rp, rocket) * prices.writeOffCost(rocket),
                                    rp.turns + 1, 1, false,
                                    ops -> {
                                        Player mp = ops.state().players.get(ops.me());
                                        if (mp.stacks.rocket != null && StateOps.atBank(mp, mp.stacks.rocket.node) && needTanks > 0) {
                                            CoreBuilders.loadBankFuel(ops, "rocket", needTanks);
                                        }
                                        Flight.Outcome res = Flight.fly(ops, null, "rocket", leg, engUid);
                                        if (res == Flight.Outcome.FLOWN && ops.state().players.get(ops.me()).stacks.rocket != null
                                                && targetNode.equals(ops.state().players.get(ops.me()).stacks.rocket.node)) {
                                            executeShipSwap(ops, okKey);
                                        }
                                        return res != Flight.Outcome.NOT_STARTED;
                                    },
                                    s -> FuelPump.hasGw(s.players.get(seat).stacks.rocket) ? "swapped" : CoreBuilders.stackLoc(s, seat, "rocket"));
                        }
                    }
                }
            }
        }

        // D. No GW owned yet -> research top GW card if one of our Factories can build it!
        if (!regime.hasGwCard && Operations.ownedCount(p, "gw") == 0) {
            List<String> deck = g.decks.get("gw");
            if (deck != null && !deck.isEmpty()) {
                String top = deck.get(0);
                String sp = ShadowPrices.blackSpec(db, top);
                if (regime.factorySpecs.contains(sp)) {
                    return CoreBuilders.researchDeckProject("gw:research:" + top, MpcProject.Kind.GW_TW, MpcProject.PriorityClass.PRIMARY,
                            "Research matching GW thruster " + top + " (" + sp + ")", "gw", prices.cfg().gwBaseValue, 4, Set.of(), prices);
                }
            }
        }
        return null;
    }

    private static boolean executeShipSwap(GameOps ops, String outKey) {
        GameState g = ops.state();
        Player p = g.players.get(ops.me());
        Stack r = p.stacks.rocket;
        if (r == null) return false;
        // Save water fuel to FTs before swap (G1e flushes fuel strip!), transfer Crew + Colonists + FTs to GW outpost, then swap!
        if (r.fuel != null && FuelTrack.fuelSteps(r.fuel) > 0 && !"dirt".equals(r.fuel.grade)) {
            int wf = CoreBuilders.wholeFts(r);
            if (wf > 0) ops.exec(Cmd.of("actions.fuelToFt", wf, "rocket").labeled("save fuel before ShipSwap"));
        }
        r = ops.state().players.get(ops.me()).stacks.rocket;
        List<Integer> carry = new ArrayList<>();
        for (int i = 0; i < r.cards.size(); i++) {
            CardInst c = r.cards.get(i);
            if (c.crew != null || com.hf4all.game.engine.Colonists.isColonist(c) || "robonaut".equals(GameData.get().cards.deckOf(c.id))
                    || "refinery".equals(GameData.get().cards.deckOf(c.id)) || "generator".equals(GameData.get().cards.deckOf(c.id))
                    || "reactor".equals(GameData.get().cards.deckOf(c.id)) || "radiator".equals(GameData.get().cards.deckOf(c.id))) {
                carry.add(i);
            }
        }
        if (!carry.isEmpty() || r.allFts() > 0) {
            ops.exec(Cmd.of("actions.transfer", "rocket", outKey, carry, r.ftsOr0(), r.isoFtsOr0()).labeled("move crew/kit/supports to GW outpost"));
        }
        return ops.exec(Cmd.of("actions.swapRocket", outKey).labeled("swapRocket to GW stack"));
    }

    /* ================================================================ 2. SPACE ELEVATORS */

    private static MpcProject buildElevatorProject(GameState g, int seat, Regime regime, ShadowPrices prices) {
        GameState sc = Sim.asCurrent(g, seat);
        List<Elevators.Opt> opts = Elevators.options(sc);
        if (opts.isEmpty()) return null;
        Player p = g.players.get(seat);
        int finao = Actions.epicFinaoCost(g, p);
        if (Actions.finaoPurse(g, p, true) < finao) return null; // always FINAO on Epic Hazard!
        Elevators.Opt o = opts.get(0);
        if (o.units == null || o.units.isEmpty()) return null;
        Elevators.Unit u = o.units.get(0);
        return new MpcProject(
                "elevator:" + o.elevator, MpcProject.Kind.ELEVATOR, MpcProject.PriorityClass.BACKGROUND,
                "Build Space Elevator " + o.name + " (FINAO)", u.node,
                Set.of(), Set.of(), Set.of(), finao, 0,
                8.0, 4.0, 0.0, 1, 1, true,
                ops -> ops.exec(Cmd.of("ops.epicHazard", o.elevator, u.key, true).labeled("build Space Elevator " + o.name)),
                s -> Elevators.built(s, o.elevator) ? "built" : "open");
    }

    /* ================================================================ 3. FREIGHTER */

    private static MpcProject buildFreighterProject(GameState g, int seat, Regime regime, ShadowPrices prices) {
        if (regime.factoryCount == 0 || regime.hasFreighter || regime.yearsLeft < 10) return null;
        Player p = g.players.get(seat);
        CardDb db = GameData.get().cards;
        for (int i = 0; i < p.hand.size(); i++) {
            String id = p.hand.get(i);
            if (!"freighter".equals(db.deckOf(id))) continue;
            String sp = ShadowPrices.blackSpec(db, id);
            String maker = "ANY".equals(sp) ? findAnyOwnFactory(g, seat) : findOwnFactoryOfSpec(g, seat, sp);
            if (maker != null) {
                int hIdx = i;
                return new MpcProject(
                        "freighter:et:" + id, MpcProject.Kind.FREIGHTER, MpcProject.PriorityClass.BACKGROUND,
                        "ET produce Freighter " + id + " at " + GameData.get().map.name(maker), maker,
                        Set.of(), Set.of(id), Set.of(), 0, 0,
                        1.5, prices.cfg().freighterValue, 0.0, 2, 1, true,
                        ops -> ops.exec(Cmd.of("ops.etProduce", maker, hIdx, "freighter", null, null, null).labeled("ET produce Freighter")),
                        s -> s.players.get(seat).stacks.freighter != null ? "built" : "hand");
            }
        }
        return null;
    }

    /* ================================================================ 4. HELD M4 CONTRACT */

    private static MpcProject buildHeldContractProject(
            GameState g, int seat, Regime regime, ShadowPrices prices, SpaceCraftHelper craft, ContractEvaluator contractEval) {
        Player p = g.players.get(seat);
        ContractRec rec = p.contract;
        if (rec == null) return null;
        CardDb.ContractSide cs = Contracts.side(rec.id, rec.side);
        double iconVal = 0.0;
        if (cs.icons != null) for (String shape : cs.icons) iconVal += prices.cyberIconValue(shape);
        double stake = cs.vp + iconVal + prices.cfg().contractDefaultPenaltyVp;

        // A. Can announce/fulfill step RIGHT NOW? (Free action!)
        GameState sc = Sim.asCurrent(g, seat);
        for (Contracts.FulfillOpt fo : Contracts.fulfillOptions(sc, sc.players.get(seat))) {
            if (fo.ok() && fo.reached()) {
                return new MpcProject(
                        "contract:step:" + rec.id, MpcProject.Kind.CONTRACT, MpcProject.PriorityClass.BACKGROUND,
                        "Fulfill/announce Contract step for " + cs.name, null,
                        Set.of(), Set.of(rec.id), Set.of(), 0, 0,
                        stake, 2.0, 0.0, 1, 0, false,
                        ops -> ops.exec(Cmd.of("contracts.fulfill", fo.key(), fo.idx()).labeled("announce/fulfill contract " + cs.name)),
                        s -> s.players.get(seat).contract == null ? "done" : "step:" + s.players.get(seat).contract.step);
            }
        }

        // B. Contract still in Hand -> boost to Bank & load onto Rocket!
        StateOps.CrewLoc loc = Contracts.locate(p, rec.id);
        if (loc == null) {
            int hi = p.hand.indexOf(rec.id);
            if (hi >= 0) {
                boolean toHome = BernalStack.hasHome(p);
                int cost = (cs.mass == null ? 0 : cs.mass) * (toHome ? BernalStack.HOME_BOOST_FACTOR : 1) * Operations.boostFactor(g, p);
                if (p.aquas >= cost) {
                    int idx = hi;
                    return new MpcProject(
                            "contract:boost:" + rec.id, MpcProject.Kind.CONTRACT, MpcProject.PriorityClass.PRIMARY,
                            "Boost Contract " + cs.name + " (" + cost + " Aq)", regime.bankNode,
                            Set.of("rocket"), Set.of(rec.id), Set.of(), cost + 2, 0,
                            stake, 1.0, 0.0, 3, 1, true,
                            ops -> {
                                if (!ops.exec(Cmd.of("ops.boost", List.of(Map.of("handIdx", idx)), null, toHome).labeled("boost contract " + cs.name))) return false;
                                CoreBuilders.transferCardsFromBankToRocket(ops, List.of(rec.id));
                                return true;
                            },
                            s -> Contracts.locate(s.players.get(seat), rec.id) != null ? "boosted" : "hand");
                }
                return CoreBuilders.fundraiseFor("contract:money:" + rec.id, MpcProject.Kind.CONTRACT,
                        "Raise Aquas to boost Contract " + cs.name, cost, stake, 2, Set.of(), Set.of(rec.id));
            }
            return null;
        }

        // C. Contract in Bank stack (not Rocket) -> load onto Rocket!
        if (!"rocket".equals(loc.key())) {
            Stack r = p.stacks.rocket;
            if (r == null || StateOps.atBank(p, r.node)) {
                return new MpcProject(
                        "contract:load:" + rec.id, MpcProject.Kind.CONTRACT, MpcProject.PriorityClass.PRIMARY,
                        "Load Contract " + cs.name + " onto Rocket", regime.bankNode,
                        Set.of("rocket"), Set.of(rec.id), Set.of(), 2, 0,
                        stake, 1.0, 0.0, 2, 0, false,
                        ops -> CoreBuilders.transferCardsFromBankToRocket(ops, List.of(rec.id)),
                        s -> {
                            var cl = Contracts.locate(s.players.get(seat), rec.id);
                            return cl != null ? cl.key() : "hand";
                        });
            }
            return FactoryBuilders.buildReturnToBank(g, seat, prices, craft, "contract:fetch:" + rec.id,
                    "Return Rocket to Bank to pick up Contract " + cs.name, stake, Set.of(rec.id));
        }

        // D. Contract aboard Rocket -> fly next destination leg (or return to Bank)!
        ContractEvaluator.Eval ev = contractEval.evaluate(g, seat, rec.id, rec.side, 12, 0);
        if (ev.ok() && !ev.legs().isEmpty()) {
            RoutePlan rp = ev.legs().get(0);
            RoutePlan.Leg leg = rp.legNow();
            if (leg != null) {
                Stack r = p.stacks.rocket;
                int curSteps = r.fuel == null ? 0 : FuelTrack.fuelSteps(r.fuel);
                int dry = r.fuel == null ? Math.max(1, StateOps.cargoMass(p, "rocket")) : r.fuel.dry;
                int needTanks = StateOps.atBank(p, r.node) ? ShadowPrices.tanksForSteps(dry, curSteps, Math.max(0, rp.fuelSpent - curSteps)) : 0;
                if (needTanks <= p.aquas) {
                    Integer engUid = craft.engineUidForLeg(g, seat, "rocket", leg, needTanks);
                    if (engUid != null) {
                        return new MpcProject(
                                "contract:fly:" + rec.id, MpcProject.Kind.CONTRACT, MpcProject.PriorityClass.PRIMARY,
                                "Fly Contract " + cs.name + " -> " + GameData.get().map.name(rp.end), rp.end,
                                Set.of("rocket"), Set.of(rec.id), CoreBuilders.uidsOf(r), needTanks + rp.hazards * Actions.finaoCost(g, p), 0,
                                stake, 1.0, prices.routeBeltLossP(rp, r) * prices.writeOffCost(r), ev.turnsTotal(), 0, false,
                                ops -> {
                                    Player mp = ops.state().players.get(ops.me());
                                    if (needTanks > 0 && StateOps.atBank(mp, mp.stacks.rocket.node)) {
                                        CoreBuilders.loadBankFuel(ops, "rocket", needTanks);
                                    }
                                    Flight.Outcome res = Flight.fly(ops, null, "rocket", leg, engUid);
                                    if (res == Flight.Outcome.FLOWN) {
                                        GameState after = ops.state();
                                        for (Contracts.FulfillOpt fo : Contracts.fulfillOptions(after, after.players.get(ops.me()))) {
                                            if (fo.ok() && fo.reached()) {
                                                ops.exec(Cmd.of("contracts.fulfill", fo.key(), fo.idx()).labeled("fulfill contract step"));
                                                break;
                                            }
                                        }
                                    }
                                    return res != Flight.Outcome.NOT_STARTED;
                                },
                                s -> s.players.get(seat).contract == null ? "done" : CoreBuilders.stackLoc(s, seat, "rocket"));
                    }
                }
            }
        }
        return null;
    }

    /* ================================================================ 5. READY FUTURES */

    private static MpcProject buildReadyFutureProject(GameState g, int seat, Regime regime, ShadowPrices prices) {
        Player p = g.players.get(seat);
        int finao = Actions.epicFinaoCost(g, p);
        if (Actions.finaoPurse(g, p, true) < finao) return null;
        GameState sc = Sim.asCurrent(g, seat);
        List<Futures.View> views = Futures.views(sc);
        if (views == null) return null;
        for (Futures.View fv : views) {
            if (!fv.ok || fv.done || fv.units == null || fv.units.isEmpty()) continue;
            if (fv.casus) continue; // avoid accidental War unless explicitly wanted
            Futures.Unit u = fv.units.get(0);
            return new MpcProject(
                    "future:" + fv.card, MpcProject.Kind.FUTURE, MpcProject.PriorityClass.BACKGROUND,
                    "Attempt Ready Future " + fv.title + " (" + fv.vp + " VP, FINAO)", null,
                    Set.of(), Set.of(), Set.of(), finao, 0,
                    fv.vp, 3.0, 0.0, 1, 1, true,
                    ops -> ops.exec(Cmd.of("ops.epicFuture", fv.key, fv.idx, u.key(), u.idx(), true).labeled("complete Future " + fv.title)),
                    s -> "stars:" + s.players.get(seat).stars.size());
        }
        return null;
    }

    /* ================================================================ 6. ENDGAME HARVEST */

    private static List<MpcProject> buildEndgameProjects(GameState g, int seat, Regime regime, ShadowPrices prices) {
        List<MpcProject> out = new ArrayList<>();
        Player p = g.players.get(seat);

        // 1. Last year: form Rocket figure on the map (+1 Token VP, free action!) — NEVER move a Bernal card out of its Bernal!
        if (regime.yearsLeft <= 2 && p.stacks.rocket == null) {
            String bankKey = BernalStack.hasHome(p) ? BernalStack.homeKey(p) : "leo";
            Stack bank = p.stacks.get(bankKey);
            int movableIdx = -1;
            if (bank != null) {
                for (int i = 0; i < bank.cards.size(); i++) {
                    if (!BernalStack.isBernalCard(bank.cards.get(i))) { movableIdx = i; break; }
                }
            }
            if (movableIdx >= 0) {
                int idx = movableIdx;
                out.add(new MpcProject(
                        "endgame:rocket-figure", MpcProject.Kind.ENDGAME, MpcProject.PriorityClass.BACKGROUND,
                        "Form Rocket Figure for +1 Token VP", regime.bankNode,
                        Set.of("rocket"), Set.of(), Set.of(), 0, 0,
                        1.0, 0.0, 0.0, 1, 0, false,
                        ops -> ops.exec(Cmd.of("actions.transfer", bankKey, "rocket", List.of(idx), 0, 0).labeled("form Rocket figure (+1 VP)")),
                        s -> s.players.get(seat).stacks.rocket != null ? "done" : "none"));
            }
        }

        // 2. Last 4 years: convert free cubes into Delegates (+1 Token VP each!)
        if (regime.m0 && regime.yearsLeft <= 5 && regime.freeCubes > 0) {
            List<String> electable = Politics.electable(g, seat);
            if (!electable.isEmpty()) {
                out.add(new MpcProject(
                        "endgame:delegate", MpcProject.Kind.ENDGAME, MpcProject.PriorityClass.BACKGROUND,
                        "Fundraise Delegate (+1 Token VP)", null,
                        Set.of(), Set.of(), Set.of(), 0, 0,
                        1.5, 0.0, 0.0, 1, 1, true,
                        ops -> {
                            List<String> el = Politics.electable(ops.state(), ops.me());
                            if (el.isEmpty()) return false;
                            String own = Politics.factionIdeology(ops.state().players.get(ops.me()));
                            String pick = el.contains(own) ? own : el.get(0);
                            return ops.exec(Cmd.of("ops.fundraise", pick, null, null).labeled("endgame delegate (+1 VP)"));
                        },
                        s -> "cubes:" + Politics.cubesFree(s, seat)));
            }
        }

        // 3. Last 4 years: if we hold a Hand Bernal and >= 10 Aquas with free Bernal figure -> build for +1 Token VP!
        if (regime.m2 && regime.hasHomeBernal && regime.yearsLeft <= 4 && p.aquas >= 10 && !BernalStack.freeFigures(p).isEmpty()) {
            CardDb db = GameData.get().cards;
            for (int i = 0; i < p.hand.size(); i++) {
                if ("bernal".equals(db.deckOf(p.hand.get(i)))) {
                    int hi = i;
                    String fig = BernalStack.freeFigures(p).get(0);
                    out.add(new MpcProject(
                            "endgame:bernal-fig", MpcProject.Kind.ENDGAME, MpcProject.PriorityClass.BACKGROUND,
                            "Build Hand Bernal figure (+1 Token VP)", regime.bankNode,
                            Set.of(fig), Set.of(), Set.of(), 10, 0,
                            1.0, 0.0, 0.0, 1, 0, false,
                            ops -> ops.exec(Cmd.of("actions.buildBernal", hi, fig).labeled("endgame Bernal figure (+1 VP)")),
                            s -> "built"));
                    break;
                }
            }
        }
        return out;
    }

    private static String findOwnFactoryOfSpec(GameState g, int seat, String spec) {
        if (spec == null) return null;
        var map = GameData.get().map;
        for (Map.Entry<String, Site> e : g.sites.entrySet()) {
            Site s = e.getValue();
            if (s != null && s.factory && s.claim != null && s.claim == seat) {
                var n = map.node(e.getKey());
                if (n != null && spec.equals(n.spec)) return e.getKey();
            }
        }
        return null;
    }

    private static String findAnyOwnFactory(GameState g, int seat) {
        for (Map.Entry<String, Site> e : g.sites.entrySet()) {
            Site s = e.getValue();
            if (s != null && s.factory && s.claim != null && s.claim == seat) return e.getKey();
        }
        return null;
    }
}
