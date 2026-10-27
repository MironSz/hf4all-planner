package com.hf4all.game.bot;

import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.Actions;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.Destinations;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.ContractRec;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import com.hf4all.planner.api.EngineSpec;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Prices a contract for the contract loop (WNIOSKI 4): the destination steps are turned into candidate Spaces by asking the
 * engine's own destination checks on the Stack that will carry the card (the Crew's Rocket), the route to the best
 * candidate of every step (and back to the Bank when the card says "& return") comes from the planner, and the result
 * is a safe deadline in years, the cost in Aquas and the utility. A contract without a route is never ok.
 *
 * <p>Two cases: a contract still to win (the Rocket is synthesized at the Bank from the Crew and the card), and the
 * player's own contract already aboard the Rocket (the route continues from where the Rocket stands, past the steps
 * already announced).
 */
public final class ContractEvaluator {

    /** The verdict on one contract side; {@code legs} holds one route per remaining destination step, then the return. */
    public record Eval(String id, String side, String name, int vp, int advance, int mass, int lateFee, boolean ok, String why, int turnsOut, int turnsTotal,
                       int safeDeadline, int hazards, int worstBelt, int fuelTanks, int boostCost, double utility, List<RoutePlan> legs, List<String> targets,
                       String startNode, int dryMass, int fuelSteps, Integer engineUid) {
        public String summary() {
            return name + (ok ? " ok" : " no") + " vp" + vp + " adv" + advance + " T" + turnsOut + "/" + turnsTotal + " safe" + safeDeadline + " haz" + hazards
                    + " fuel+" + fuelTanks + " boost" + boostCost + " u=" + String.format(java.util.Locale.ROOT, "%.2f", utility) + (why != null ? " (" + why + ")" : "")
                    + (targets.isEmpty() ? "" : " via " + targets);
        }
    }

    private final BotParams params;
    private final RoutePlanner planner;
    private final Map<RoutePlanner.Query, Routes> memo = new HashMap<>();

    public ContractEvaluator(BotParams params, RoutePlanner planner) {
        this.params = params;
        this.planner = planner;
    }

    /** Forget the routes of the previous decision (the position changed). */
    public void reset() { memo.clear(); }

    Routes routes(RoutePlanner.Query q) {
        Routes r = memo.get(q);
        if (r == null) { r = planner.routes(q); memo.put(q, r); }
        return r;
    }

    private static int massOr0(CardDb.ContractSide cs) { return cs.mass == null ? 0 : cs.mass; }

    private static Eval no(String id, String side, CardDb.ContractSide cs, String why) {
        return new Eval(id, side, cs.name, cs.vp, cs.adv, massOr0(cs), cs.late, false, why, 0, 0, 0, 0, 0, 0, 0, -1e9, List.of(), List.of(), null, 0, 0, null);
    }

    public Eval evaluate(GameState g, int pi, String id, String side, int maxYears, int extraTurnsBeforeFlight) {
        return evaluate(g, pi, id, side, maxYears, extraTurnsBeforeFlight, 0);
    }

    /**
     * Price contract {@code id} on {@code side} for player {@code pi}. {@code maxYears}: the most the bid may be (the starting bid), or the
     * years left to a held contract's deadline; {@code extraTurnsBeforeFlight}: Turns that pass before the boost (a Home Bernal still to
     * anchor); {@code reservedAquas}: money another project keeps aside.
     */
    public Eval evaluate(GameState g, int pi, String id, String side, int maxYears, int extraTurnsBeforeFlight, int reservedAquas) {
        CardDb.ContractSide cs = Contracts.side(id, side);
        Player p = g.players.get(pi);
        ContractRec held = p.contract != null && p.contract.id.equals(id) ? p.contract : null;
        if (held == null && cs.adv < params.contract.minAdvance && !params.contract.loanAllowed) return no(id, side, cs, "advance below " + params.contract.minAdvance);
        CardInst crew = Features.crewCard(p);
        if (crew == null) return no(id, side, cs, "no Crew");
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        if (loc == null || loc.pi() != pi) return no(id, side, cs, "the Crew is not in one of our stacks");
        StateOps.CrewLoc cardLoc = held == null ? null : Contracts.locate(p, id);
        boolean aboard = held != null && cardLoc != null && "rocket".equals(cardLoc.key()) && "rocket".equals(loc.key());
        String bank = StateOps.bankNode(p);
        GameState sc = Sim.asCurrent(g, pi);
        Player sp = sc.players.get(pi);
        int boostCost = 0;
        int existingFuel = 0;
        String start;
        if (aboard) {
            start = sp.stacks.rocket.node;
            existingFuel = FuelTrack.fuelSteps(sp.stacks.rocket.fuel);
        } else {
            if (!StateOps.atBank(p, loc.node())) return no(id, side, cs, "the Crew is away from the Bank (" + loc.node() + ")");
            // The scenario: the Crew's Rocket at the Bank with the contract card aboard.
            StateOps.CrewLoc sl = StateOps.crewLocation(sc, sp);
            CardInst sCrew = sp.stacks.get(sl.key()).cards.remove(sl.idx());
            Stack r = Stack.at(loc.node());
            r.cards.add(sCrew);
            r.cards.add(CardInst.patent(id, side, Operations.newUid(sc)));
            if (sp.stacks.rocket != null && !sp.stacks.rocket.cards.isEmpty()) {
                if (!loc.node().equals(sp.stacks.rocket.node)) return no(id, side, cs, "the Rocket is away from the Crew");
                for (CardInst c : sp.stacks.rocket.cards) if (c.crew == null && !id.equals(c.id)) r.cards.add(c);
                existingFuel = FuelTrack.fuelSteps(sp.stacks.rocket.fuel);
            }
            sp.stacks.rocket = r;
            StateOps.syncRocketDry(sp);
            start = loc.node();
            if (held == null || cardLoc == null) { // the card still has to be boosted (held in the Hand, or not won yet)
                boolean toHome = BernalStack.hasHome(p) && params.contract.boostToHome;
                boostCost = massOr0(cs) * (toHome ? BernalStack.HOME_BOOST_FACTOR : 1) * Operations.boostFactor(g, p);
            }
        }
        Stack r = sp.stacks.rocket;
        if (r.fuel == null) r.fuel = FuelTrack.create(Math.max(1, StateOps.cargoMass(sp, "rocket")));
        int dry = r.fuel.dry;
        if (dry > FuelTrack.MAX_DRY_TO_MOVE) return no(id, side, cs, "Dry Mass " + dry + " too high");
        List<Engines.Handle> engines = Engines.of(sc, "rocket").stream().filter(h -> h.net() >= 1).toList();
        if (engines.isEmpty()) return no(id, side, cs, "no usable engine");
        Engines.Handle eng = engines.get(0);
        for (Engines.Handle h : engines) if (h.net() > eng.net()) eng = h;
        List<EngineSpec> specs = List.of(eng.spec());
        int finao = Actions.finaoCost(g, p);
        int advance = held == null ? cs.adv : 0;
        // The money: what we have plus the advance, less the boost, the reserves and what another project keeps aside; while the
        // flight is still Turns away the Fundraise income of those Turns counts too (one Aqua a Turn, conservatively).
        int savingTurnsAllowed = held == null ? Math.max(0, maxYears - params.contract.slackYears - extraTurnsBeforeFlight) : 0;
        int budget = p.aquas + advance - boostCost - params.economy.reserveAquas - params.contract.finaoReserve - reservedAquas;
        boolean canLoad = StateOps.atBank(p, start);
        int wetMass = FuelTrack.stepToPos(r.fuel.wet).mass();
        int tanksMax = !canLoad ? 0 : Math.max(0, Math.min(Math.min(params.contract.maxFuelTanks, budget + savingTurnsAllowed + extraTurnsBeforeFlight), FuelTrack.MAX_MASS - wetMass));
        int fuelSteps = existingFuel + (FuelTrack.massToStep(wetMass + tanksMax) - r.fuel.wet);
        if (fuelSteps <= 0) return no(id, side, cs, "no fuel affordable (budget " + budget + ")");
        int reserve = (int) Math.ceil(eng.fuelCons() - 1e-9) * params.landing.minBurnsReserve;
        // One route per remaining destination step, greedily from the previous target; then back to the Bank (the Crew always comes home).
        Destinations.Def def = Destinations.of(id, side);
        if (def == null) return no(id, side, cs, "unknown destination");
        ContractRec rec = new ContractRec();
        rec.id = id;
        rec.side = side;
        rec.at = new ArrayList<>(held != null && held.at != null ? held.at : List.of());
        int firstStep = held != null ? held.stepsDone() : 0;
        boolean reached = held != null && Boolean.TRUE.equals(held.reached);
        List<RoutePlan> legs = new ArrayList<>();
        List<String> targets = new ArrayList<>();
        String at = start;
        int fuel = fuelSteps;
        int cycle = g.cyclePos + (aboard ? 0 : 1) + extraTurnsBeforeFlight; // a card not yet aboard flies next year at the earliest
        int turnsOut = 0, hazards = 0, worstBelt = 0, spent = 0;
        GameMap map = GameData.get().map;
        if (!reached) for (int si = firstStep; si < def.steps().size(); si++) {
            Destinations.Step step = def.steps().get(si);
            Routes rt = routes(new RoutePlanner.Query(at, specs, dry, fuel, cycle));
            RoutePlan best = null;
            String bestNode = null;
            for (String node : rt.reachable()) {
                if (!meets(sc, sp, rec, r, step, node)) continue;
                GameMap.Node n = map.node(node);
                boolean site = n != null && n.isSite() && n.size > 0;
                RoutePlan plan = null;
                for (RoutePlan cand : rt.all(node)) {
                    if (site && cand.fuelLeft < reserve) continue; // WNIOSKI 5: fuel for the liftoff
                    if (plan == null || Routes.SAFEST_FASTEST.compare(cand, plan) < 0) plan = cand;
                }
                if (plan == null) continue;
                if (best == null || Routes.SAFEST_FASTEST.compare(plan, best) < 0) { best = plan; bestNode = node; }
            }
            if (best == null) return no(id, side, cs, "no route to \"" + step.text() + "\" from " + at + " within " + params.planner.maxTurns + " Turns");
            legs.add(best);
            targets.add(bestNode);
            rec.at.add(bestNode);
            at = bestNode;
            fuel = best.fuelLeft;
            spent += best.fuelSpent;
            cycle += best.turns;
            turnsOut += best.turns;
            hazards += best.hazards;
            worstBelt = Math.max(worstBelt, best.worstBelt);
            if (held == null && turnsOut > params.contract.maxTurnsToTarget) return no(id, side, cs, "destination " + turnsOut + " Turns away, limit " + params.contract.maxTurnsToTarget);
        }
        int backTurns = 0;
        if (!(at.equals(bank) || at.equals(map.leo))) {
            Routes rt = routes(new RoutePlanner.Query(at, specs, dry, fuel, cycle));
            RoutePlan back = null;
            for (String node : List.of(bank, map.leo)) {
                RoutePlan plan = rt.best(node);
                if (plan != null && (back == null || Routes.SAFEST_FASTEST.compare(plan, back) < 0)) back = plan;
            }
            if (back == null) return no(id, side, cs, "no route back to the Bank from " + at);
            legs.add(back);
            backTurns = back.turns;
            spent += back.fuelSpent;
            hazards += back.hazards;
            worstBelt = Math.max(worstBelt, back.worstBelt);
        }
        int turnsTotal = turnsOut + backTurns;
        int turnsDeadline = turnsOut + (def.ret() ? backTurns : 0);
        if (held == null && turnsTotal > params.contract.maxTurnsTotal) return no(id, side, cs, "the whole trip takes " + turnsTotal + " Turns, limit " + params.contract.maxTurnsTotal);
        if (hazards > params.contract.maxHazards) return no(id, side, cs, hazards + " Hazards on the way, limit " + params.contract.maxHazards);
        // The tanks to load: the whole trip's fuel (the return leg holds the liftoff; a lighter class than planned never hurts).
        int needSteps = Math.max(1, spent - existingFuel);
        Integer wetNeeded = FuelTrack.requiredWet(wetMass, needSteps);
        int tanksNeeded = wetNeeded == null ? Integer.MAX_VALUE : Math.max(0, wetNeeded - wetMass);
        int tanks = !canLoad ? 0 : Math.min(tanksMax, tanksNeeded);
        if (canLoad && existingFuel < spent + reserve && tanks < tanksNeeded) return no(id, side, cs, "the tanks the trip needs (" + tanksNeeded + ") are not affordable");
        int cash = budget - tanks - hazards * finao;
        int savingTurns = cash >= 0 ? 0 : -cash; // one Aqua a Turn of Fundraise until the trip is affordable
        if (held == null && savingTurns > savingTurnsAllowed) return no(id, side, cs, "the trip costs " + (tanks + hazards * finao + boostCost) + " Aquas: " + savingTurns + " Turns of saving would be needed");
        if (hazards * finao > budget - tanks + params.contract.finaoReserve + savingTurns) return no(id, side, cs, "FINAO for " + hazards + " Hazards unaffordable");
        int safe = turnsDeadline + extraTurnsBeforeFlight + savingTurns + params.contract.slackYears;
        if (held == null && safe > maxYears) return no(id, side, cs, "safe deadline " + safe + " years beyond the starting bid " + maxYears);
        BotParams.Weights w = params.weights;
        double utility = w.vp * cs.vp + w.aqua * (advance - boostCost - tanks - hazards * finao) - w.turn * (turnsTotal + (held == null ? 1 : 0) + extraTurnsBeforeFlight + savingTurns)
                - w.risk * (hazards + (worstBelt > 0 ? 1 : 0));
        return new Eval(id, side, cs.name, cs.vp, cs.adv, massOr0(cs), cs.late, true, null, turnsOut, turnsTotal, safe, hazards, worstBelt, tanks, boostCost, utility,
                legs, targets, start, dry, fuelSteps, eng.uid());
    }

    /** Does a Stack standing at (and having entered) {@code node} meet the destination step? */
    private static boolean meets(GameState sc, Player sp, ContractRec rec, Stack stack, Destinations.Step step, String node) {
        GameMap map = GameData.get().map;
        GameMap.Node n = map.node(node);
        if (n == null || "decorative".equals(n.t) || !map.canStop(node)) return false;
        try {
            Destinations.Ctx c = new Destinations.Ctx(sc, sp, rec, "rocket", stack, node, List.of(node, node));
            return step.check().test(c).met();
        } catch (RuntimeException e) {
            return false;
        }
    }
}
