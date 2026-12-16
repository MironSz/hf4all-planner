package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.ContractEvaluator;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.Routes;
import com.hf4all.game.bot.goals.leaf.BoostLeaf;
import com.hf4all.game.bot.goals.leaf.ContractStepLeaf;
import com.hf4all.game.bot.goals.leaf.TransferLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.Destinations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.ContractRec;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * GT-04 (gw-to-tw, 2026-11-17): the contract project's plan built from the contract itself, as {@link GwPlanBuilder} builds the GW's - for the
 * Rocket we have, on the ship model the other trips fly on ({@link RocketKit#shipOf}: every engine of the Rocket, its isotopes, the tanks
 * bought at the Bank, the refuels on a Site of ours; {@link GwRocketGoal#tripTo}).
 *
 * <p>The contract plans of CT-01 fly the route of {@link ContractEvaluator}: the Crew's Rocket with its strongest engine on water. In the
 * second half of the game that ship reaches nothing - in rounds m1 and m2 (12 games) no contract was planned after Y40, and a probe of all 38
 * cards of the four decks on m1-s73047 Y54 (two seats with an Operational GW Rocket) found no plan for any. Under Module 4 a GW is promoted
 * only with a completed gold-side or Exodus contract (4C7e): no late contract, no TW.
 *
 * <p>The steps, Turn by Turn on a simulator:
 * <ul>
 *   <li>a destination step met (or the contract back at the Bank): its announcement ({@link ContractStepLeaf}, a free action);</li>
 *   <li>the card in the Hand: boosted into the Rocket at the Bank; with the Rocket away, boosted to the Bank now and the Rocket flown home;</li>
 *   <li>the card in a stack at the Bank: handed over to the Rocket there;</li>
 *   <li>the card aboard: the Rocket to the nearest Space that meets the next step (its refuels where it stands first), then, for
 *       "& Return", back to the Bank.</li>
 * </ul>
 * The plan is kept only when it reaches {@code done} within the horizon. Without a Rocket the builder gives none (CT-01's own search assembles
 * the Crew's).
 */
public final class ContractPlanBuilder {
    private ContractPlanBuilder() {}

    /** The most candidate Spaces of a step a steered route search is made for (the nearest ones of a plain search when there are more). */
    static final int MAX_SITES = 12;

    /**
     * The share of a destination trip's fuel loaded on top at the Bank for the way back ({@link Diag#spare}), tried first: without it the
     * Rocket ends the contract dry (r5-s73047 P0: Y59-Y62 on Icarus; r13-s43769 P0: fulfilled Y67, six Turns to the promotion Colony on
     * one fuel step). The heavier Rocket does not always fly the route (the fixture of ContractBuiltPlanTest: 6 tanks for Icarus, one fuel
     * step left after the first leg) - the build then fails on the simulator and the caller builds again without the spare.
     */
    public static final double RETURN_SPARE = 1.0;

    /** The Turns in a row the plan may wait with no step (a season's window) before the build gives up. */
    static final int MAX_IDLE_TURNS = 3;

    /** What a failed build ran into: {@code fuelShort} - no trip for the Rocket of an Operational GW (more isotopes may open one); {@code hopeless} - no Space meets the next step at all. */
    public static final class Diag {
        public boolean fuelShort, hopeless;
        /** The share of a destination trip's fuel loaded on top at the Bank (the way back); 0: none. */
        public double spare;
        Boolean sitesChecked;
    }

    /** The plan's Turns (each a list of steps), or null when it does not reach {@code done} within {@code horizon} Turns. */
    public static List<List<MacroAction>> build(ContractGoal cg, GwRocketGoal gw, int me, GoalContext ctx, BotParams params, GwPlanBuilder.Sim sim, Predicate<GameState> done, int horizon) {
        return build(cg, gw, me, ctx, params, sim, done, horizon, 0);
    }

    /**
     * {@link #build}; {@code isoFirst}: the isotope FTs the Rocket of an Operational GW takes on first, at our iso Factory (the flight there
     * when it stands elsewhere) - an isotope tank takes no water at the Bank, and a Factory refuel gives one isotope FT an Operation
     * (m1-s73047 P1 Y54: the Amat-catalyzed Rocket, Dry Mass 14, came home for the card with one fuel step and stood there).
     */
    public static List<List<MacroAction>> build(ContractGoal cg, GwRocketGoal gw, int me, GoalContext ctx, BotParams params, GwPlanBuilder.Sim sim, Predicate<GameState> done, int horizon, int isoFirst) {
        return build(cg, gw, me, ctx, params, sim, done, horizon, isoFirst, new Diag());
    }

    /** {@link #build}; {@code diag}: what a failed build ran into (the caller's next try). */
    public static List<List<MacroAction>> build(ContractGoal cg, GwRocketGoal gw, int me, GoalContext ctx, BotParams params, GwPlanBuilder.Sim sim, Predicate<GameState> done, int horizon, int isoFirst, Diag diag) {
        Stack r0 = sim.ops().state().players.get(me).stacks.rocket;
        double isoWant = isoFirst <= 0 || r0 == null ? 0 : com.hf4all.game.bot.FuelPump.isotopes(r0) + isoFirst;
        List<List<MacroAction>> turns = new ArrayList<>();
        int idle = 0;
        boolean dbg = "contractplan".equals(System.getProperty("fw.debug"));
        for (int t = 0; t < horizon; t++) {
            List<MacroAction> turn = new ArrayList<>();
            for (int step = 0; step < 6; step++) {
                GameState s = sim.ops().state();
                if (done.test(s)) break;
                MacroAction a = next(cg, gw, s, me, ctx, params, isoWant, diag);
                if (diag.hopeless) return null;
                if (dbg) System.err.println("CTPLAN T" + (t + 1) + " Y" + s.year + " step " + step + ": " + (a == null ? "(none)" : a.label()) + " | rocket@"
                        + (s.players.get(me).stacks.rocket == null ? "-" : s.players.get(me).stacks.rocket.node) + " op " + s.turn.op + " moved " + StateOps.hasMoved(s, "rocket"));
                if (a == null) break;
                String why = sim.run(a);
                if (dbg && why != null) System.err.println("CTPLAN    refused: " + why);
                if (why != null) break;
                turn.add(a);
            }
            turns.add(turn);
            if (done.test(sim.ops().state())) return turns;
            idle = turn.isEmpty() ? idle + 1 : 0;
            if (idle > MAX_IDLE_TURNS) return null; // nothing to do for Turns on end (no trip, no refuel here): a season may open one, not within a bid
            if (!sim.nextTurn()) return null;
        }
        return null;
    }

    /** The next step of the contract's way, given what this Turn still allows (an Operation, the Rocket's move); null when none. */
    static MacroAction next(ContractGoal cg, GwRocketGoal gw, GameState g, int me, GoalContext ctx, BotParams params) { return next(cg, gw, g, me, ctx, params, 0); }

    /** {@link #next}; {@code isoWant}: the isotope FTs the Operational GW's Rocket holds before it sets out (0: as it is). */
    static MacroAction next(ContractGoal cg, GwRocketGoal gw, GameState g, int me, GoalContext ctx, BotParams params, double isoWant) { return next(cg, gw, g, me, ctx, params, isoWant, new Diag()); }

    static MacroAction next(ContractGoal cg, GwRocketGoal gw, GameState g, int me, GoalContext ctx, BotParams params, double isoWant, Diag diag) {
        Player p = g.players.get(me);
        ContractRec r = ContractGoal.held(g, me, params);
        if (r == null || g.current != me || g.move != null || g.pending != null) return null;
        MacroAction announce = GwPlanBuilder.first(GwPlanBuilder.leaf(new ContractStepLeaf(Map.of(), params), g, me, ctx));
        if (announce != null) return announce;
        Stack rocket = p.stacks.rocket;
        if (rocket == null || rocket.cards.isEmpty()) return null;
        boolean opFree = g.turn.op == null, moveFree = !StateOps.hasMoved(g, "rocket");
        String bank = StateOps.bankNode(p);
        boolean home = StateOps.atBank(p, rocket.node);
        String to = BernalStack.hasHome(p) ? "home" : "leo";
        ContractGoal.Where where = ContractGoal.where(p, r);
        if (diag.sitesChecked == null && where != ContractGoal.Where.AWAY) { // once a build: does any Space meet the next step for this Rocket with the card aboard?
            diag.sitesChecked = !stepSites(aboard(g, me, r), me, r).isEmpty() || Boolean.TRUE.equals(r.reached) || r.stepsDone() >= Contracts.dest(r.id, r.side).steps();
            if (!diag.sitesChecked) { diag.hopeless = true; return null; }
        }
        if (where == ContractGoal.Where.HAND) {
            if (r.isLate()) return null; // a late contract cannot be boosted (4B5c)
            if (opFree) {
                MacroAction b = GwPlanBuilder.first(GwPlanBuilder.leaf(new BoostLeaf(BoostLeaf.args(List.of(r.id), to, home ? "rocket" : null), params), g, me, ctx));
                if (b != null) return b;
            }
        }
        if (isoWant > 0 && "rocket".equals(GwRocketGoal.gwStack(g, me)) && GwRocketGoal.operational(g, me) && com.hf4all.game.bot.FuelPump.isotopes(rocket) < isoWant - 1e-9) {
            List<String> iso = GwRocketGoal.isoFactories(g, me);
            if (iso.isEmpty()) return null;
            if (iso.contains(rocket.node)) return opFree ? GwPlanBuilder.refuel(g, me, ctx, params, false) : null;
            return toward(cg, gw, g, me, ctx, params, iso, opFree, moveFree, diag);
        }
        switch (where) {
            case HAND -> { return home ? null : toward(cg, gw, g, me, ctx, params, List.of(bank), opFree, moveFree, diag); }
            case BANK -> {
                if (!home) return toward(cg, gw, g, me, ctx, params, List.of(bank), opFree, moveFree, diag);
                StateOps.CrewLoc at = Contracts.locate(p, r.id);
                CardInst c = at == null ? null : p.stacks.get(at.key()).cards.get(at.idx());
                if (c == null || c.uid == null) return null;
                return GwPlanBuilder.first(GwPlanBuilder.leaf(new TransferLeaf(TransferLeaf.args(at.key(), "rocket", List.of(c.uid)), params), g, me, ctx));
            }
            case ROCKET -> {
                Contracts.Dest d = Contracts.dest(r.id, r.side);
                boolean reached = Boolean.TRUE.equals(r.reached) || r.stepsDone() >= d.steps();
                if (reached) return home ? null : toward(cg, gw, g, me, ctx, params, List.of(bank), opFree, moveFree, diag);
                List<String> sites = stepSites(g, me, r);
                if (sites.isEmpty()) { diag.hopeless = true; return null; }
                if (sites.contains(rocket.node)) return null;
                return toward(cg, gw, g, me, ctx, params, sites, opFree, moveFree, diag, diag.spare);
            }
            default -> { return null; }
        }
    }

    /** The Rocket's next step toward one of {@code sites}: the trip's refuels where it stands, then its flight; with no trip a refuel (more fuel may open one). */
    private static MacroAction toward(ContractGoal cg, GwRocketGoal gw, GameState g, int me, GoalContext ctx, BotParams params, List<String> sites, boolean opFree, boolean moveFree, Diag diag) {
        return toward(cg, gw, g, me, ctx, params, sites, opFree, moveFree, diag, 0);
    }

    /** {@link #toward}; {@code spare}: the share of the route's fuel loaded on top at the Bank (the way back from a destination). */
    private static MacroAction toward(ContractGoal cg, GwRocketGoal gw, GameState g, int me, GoalContext ctx, BotParams params, List<String> sites, boolean opFree, boolean moveFree, Diag diag, double spare) {
        GwRocketGoal.Trip trip = trip(gw, g, me, ctx, sites, spare);
        if (trip == null && "rocket".equals(GwRocketGoal.gwStack(g, me)) && GwRocketGoal.operational(g, me)) diag.fuelShort = true;
        if ("contractplan".equals(System.getProperty("fw.debug")))
            System.err.println("CTPLAN    trip " + (trip == null ? "none" : trip.site() + " turns " + trip.turns() + " refuels " + trip.refuels() + " tanks " + trip.tanks() + " route " + (trip.route() != null)) + " of " + sites.size() + " site(s)");
        if (trip == null) return opFree ? GwPlanBuilder.refuel(g, me, ctx, params, !GwRocketGoal.operational(g, me)) : null;
        if (trip.route() == null) return null;
        if (trip.refuels() > 0) return opFree ? GwPlanBuilder.refuel(g, me, ctx, params, !"isotope".equals(GwRocketGoal.flyGrade(g, me))) : null;
        return moveFree ? GwPlanBuilder.sheltered(GwPlanBuilder.flight(cg, g, me, ctx, params, trip)) : null; // GT-07: this Turn to a flare shelter when one is due
    }

    /** The Rocket's trip to one of {@code sites} on the GW model's ship ({@link GwRocketGoal#tripTo}); of many, the nearest of a plain search. */
    static GwRocketGoal.Trip trip(GwRocketGoal gw, GameState g, int me, GoalContext ctx, List<String> sites) { return trip(gw, g, me, ctx, sites, 0); }

    static GwRocketGoal.Trip trip(GwRocketGoal gw, GameState g, int me, GoalContext ctx, List<String> sites, double spare) {
        if (sites.size() > MAX_SITES) {
            RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
            if (ship == null) return null;
            Player p = g.players.get(me);
            int fuel = ship.atBank() && RocketKit.takesFuel(ship)
                    ? RocketKit.stepsAfter(ship.fuelSteps(), ship.wetStep(), Math.max(0, Math.min(ctx.params().factoryNetwork.maxFuelTanks, p.aquas - ctx.params().economy.reserveAquas))) : ship.fuelSteps();
            Routes rt = RocketKit.routes(ctx, ship, ship.node(), fuel, g.cyclePos);
            if (rt == null) return null;
            List<String> near = new ArrayList<>();
            for (String s : sites) if (rt.best(s) != null) near.add(s);
            near.sort((a, b) -> Routes.SAFEST_FASTEST.compare(rt.best(a), rt.best(b)));
            sites = near.size() > MAX_SITES ? new ArrayList<>(near.subList(0, MAX_SITES)) : near;
            if (sites.isEmpty()) return null;
        }
        GwRocketGoal.Trip out = gw.tripTo(g, me, sites, spare);
        if (out == null && "contractplan".equals(System.getProperty("fw.debug"))) {
            RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
            StringBuilder b = new StringBuilder("CTPLAN    no trip: ship " + (ship == null ? "none" : "net " + ship.engine().net() + " cons " + ship.engine().fuelCons() + " dry " + ship.dry() + " fuel " + ship.fuelSteps()
                    + " atBank " + ship.atBank() + " engines " + ship.engines().size() + " grade " + GwRocketGoal.flyGrade(g, me)));
            if (ship != null) for (String s : sites.subList(0, Math.min(3, sites.size()))) {
                Routes rt = RocketKit.routesTo(ctx, ship, ship.node(), ship.fuelSteps(), g.cyclePos, s);
                int n = 0, safe = 0, open = 0;
                if (rt != null) for (RoutePlan r : rt.all(s)) { n++; if (RocketKit.landsSafely(g, me, ship, r, ctx.params())) safe++; if (GoalContext.legsOpen(r, g.cyclePos)) open++; }
                b.append(" | ").append(s).append(" (").append(GameData.get().map.name(s)).append(") routes ").append(n).append(" safe ").append(safe).append(" open ").append(open);
            }
            System.err.println(b);
        }
        return out;
    }

    /** The Spaces where the Rocket with the contract aboard would meet the contract's next destination step (the engine's own check). */
    public static List<String> stepSites(GameState g, int me, ContractRec r) {
        Destinations.Def def = Destinations.of(r.id, r.side);
        List<String> out = new ArrayList<>();
        if (def == null || r.stepsDone() >= def.steps().size()) return out;
        Destinations.Step step = def.steps().get(r.stepsDone());
        GameState sc = g.current == me ? g : com.hf4all.game.bot.Sim.asCurrent(g, me);
        Player sp = sc.players.get(me);
        Stack stack = sp.stacks.rocket;
        if (stack == null) return out;
        GameMap map = GameData.get().map;
        for (GameMap.Node n : map.nodes().values()) if (ContractEvaluator.meets(sc, sp, r, stack, step, n.id)) out.add(n.id);
        return out;
    }

    /** A copy of {@code g} with the contract card put into the Rocket (as it will fly it); {@code g} itself when it is aboard or there is no Rocket. */
    static GameState aboard(GameState g, int me, ContractRec r) {
        Player p = g.players.get(me);
        if (p.stacks.rocket == null || ContractGoal.where(p, r) == ContractGoal.Where.ROCKET) return g;
        GameState c = com.hf4all.game.bot.Sim.copy(g);
        Player cp = c.players.get(me);
        StateOps.CrewLoc at = Contracts.locate(cp, r.id);
        if (at != null) cp.stacks.get(at.key()).cards.remove(at.idx()); else cp.hand.remove(r.id);
        cp.stacks.rocket.cards.add(CardInst.patent(r.id, r.side, 728540));
        try { RocketKit.syncDryJettison(cp); } catch (RuntimeException e) { return g; }
        return c;
    }
}
