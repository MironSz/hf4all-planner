package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Framework A (FW-01, the user's order of 2026-11-11: projects with a cost of delay): the next Factory as a project with an ETA in Turns.
 *
 * <p>The greedy Turn choice scores each action by the distance it takes off the goals it serves. A project whose value comes at its end
 * (the Rocket's way home, then the kit's trip) gains little per step, so cheap steps of other goals won Turn after Turn (B026, B041, rocket-idle).
 * Here the next Factory is read as two chains that run side by side and meet at the kit's departure:
 * <ul>
 *   <li>the Operations chain: the kit's missing cards (a research each, one more to cycle a deck), the room in the Hand the academia limit asks
 *       for them, the Aquas short of the boost and its tanks ({@code projects.aquasPerOp} a Fundraise or a sale), the boost; one Operation a Turn;
 *   <li>the Rocket's chain: its refuels where it stands (Operations too) and its way home ({@link RoutePlan#turns}).
 * </ul>
 * The kit departs once both are done, then flies out, refuels on the way, prospects ({@code tries}) and industrializes. A step that shortens the
 * longer chain brings the Factory a Turn nearer; a step on the shorter one, or a Turn spent elsewhere, does not. The planner prices the change of
 * {@code eta - projects.turnsPerFactory x Factories} (the potential: building the Factory is not a loss although the next one opens far) at the
 * cost of delay of a Turn of the network ({@link #costOfDelay}).
 */
public final class NextFactory {
    private NextFactory() {}

    /**
     * The ETA in Turns (the Turn of this one counted as Turn 1 while its Operation is free) and its parts for the log: {@code ops} the
     * Operations before the departure, {@code home} the Turn the Rocket is home in (0: at the Bank), {@code depart} the Turn the kit leaves in,
     * {@code tail} the Turns after it (the flight out, its refuels, the prospect, the industrialization).
     */
    public record Eta(double turns, int ops, double home, double depart, double tail, int stage, String why) {
        public String line() {
            return String.format(Locale.ROOT, "ETA %.1f Turns (stage %d: ops %d, Rocket home in %.1f, departs in %.1f, then %.1f) %s", turns, stage, ops, home, depart, tail, why);
        }
    }

    static Eta eta(FactoryNetworkGoal net, GameState g, int me, BotParams params, Currency cur, GoalContext ctx) {
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        Object mk = m == null ? null : List.of("nextFactoryEta", RocketKit.stateKey(g, me), List.copyOf(g.players.get(me).hand), g.players.get(me).aquas,
                g.year, g.cyclePos, String.valueOf(g.turn.op), g.turn.moved, g.current);
        if (m != null && m.get(mk) instanceof Eta e) return e;
        Eta out = compute(net, g, me, params, cur, ctx);
        if (m != null) m.put(mk, out);
        return out;
    }

    private static Eta compute(FactoryNetworkGoal net, GameState g, int me, BotParams params, Currency cur, GoalContext ctx) {
        Player p = g.players.get(me);
        boolean mine = g.current == me;
        boolean opFree = mine && g.turn.op == null;
        boolean moveFree = mine && !g.turn.moved;
        int opStart = opFree ? 0 : 1; // the Turns before the next free Operation
        FactoryNetworkGoal.Assessment a = net.assess(g, me);
        int stage = a.stage();
        FactoryNetworkGoal.SiteChoice site = a.site();
        double tries = site != null ? site.tries() : FactoryNetworkGoal.EST_TRIES;
        StringBuilder why = new StringBuilder();
        if (stage >= 5) return new Eta(opStart + 1, 1, 0, 0, 0, stage, "[industrialize]");
        if (stage == 4) return new Eta(opStart + Math.max(1, tries) + 1, 0, 0, 0, Math.max(1, tries) + 1, stage, "[prospect, industrialize]");
        double out = site != null && site.out() != null ? site.out().turns : FactoryNetworkGoal.FLIGHT_TURNS;
        double tail = out + a.refuelTurns() + tries + 1;
        if (stage == 3) {
            // The kit waits for a ship (FactoryNetworkGoal.WAITS): the Rocket away comes home first, then the kit departs (the g82 Y50 gap:
            // "fly the Crew home" read the next Factory's ETA as unchanged, so the GW project's leg to its maker won the Turn).
            Home h = FactoryNetworkGoal.kitAboard(g, me) ? new Home(false, 0, 0, "home") : home(net, g, me, params, cur, ctx);
            double homeTurn = !h.away ? 0 : (h.refuels > 0 ? opStart + h.refuels - 1 : (moveFree ? 0 : 1)) + h.move;
            double depart = h.away ? homeTurn + 1 : (moveFree ? 0 : 1);
            double t = depart + tail;
            return new Eta(t, h.refuels, homeTurn, depart, tail, stage, String.format(Locale.ROOT, "[rocket %s; out %.0f, refuels %d, tries %.1f]", h.why, out, a.refuelTurns(), tries));
        }
        // Stages 1-2: the kit not on the map yet.
        int ops = 0;
        FactoryKitGoal.Kit kit = a.kit();
        int missing = 0;
        if (kit != null && stage <= 1) missing = kit.missing().size() + (kit.cycle() ? 1 : 0);
        ops += missing;
        int room = 0;
        if (missing > 0 && !Operations.canBid(g, me)) room = Math.max(0, Contracts.patentHand(p) - 3);
        ops += room;
        int quote = kit == null ? 0 : FactoryKitGoal.quote(g, me, kit, kit.complete() ? 0 : FactoryKitGoal.CARD_COST * kit.missing().size(), ctx);
        int tanks = site != null ? site.tanks() : params.factoryNetwork.maxFuelTanks / 2;
        int shortBy = Math.max(0, quote + tanks + params.economy.reserveAquas - p.aquas);
        int money = (int) Math.ceil(shortBy / Math.max(0.5, params.projects.aquasPerOp));
        ops += money;
        ops += 1; // the boost
        // The Rocket's way home: the refuels where it stands are Operations as well.
        Home h = home(net, g, me, params, cur, ctx);
        int allOps = ops + h.refuels;
        double opsDone = opStart + allOps; // the Turn the last Operation is done in
        double homeTurn = 0;
        if (h.away) {
            double start = h.refuels > 0 ? opStart + h.refuels - 1 : (moveFree ? 0 : 1); // a refuel and the leg after it in one Turn
            homeTurn = start + h.move;
        }
        double depart = Math.max(opsDone, h.away ? homeTurn + 1 : 0);
        double t = depart + tail;
        why.append(String.format(Locale.ROOT, "[research %d, room %d, money %d (short %d), boost 1; rocket %s; out %.0f, refuels %d, tries %.1f]",
                missing, room, money, shortBy, h.why, out, a.refuelTurns(), tries));
        return new Eta(t, allOps, homeTurn, depart, tail, stage, why.toString());
    }

    /** The Rocket's way to the Bank: the refuels where it stands and the Turns of the route. */
    record Home(boolean away, int refuels, double move, String why) {}

    static Home home(FactoryNetworkGoal net, GameState g, int me, BotParams params, Currency cur, GoalContext ctx) {
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        if (r == null || ctx == null || r.node.equals(StateOps.bankNode(p)) || FactoryNetworkGoal.kitAboard(g, me)) return new Home(false, 0, 0, "home");
        if (net.deadView(g, me) != null) {
            double w = WriteOff.cost(g, me, "rocket", cur, params) / cur.turns(1);
            return new Home(false, 0, 0, String.format(Locale.ROOT, "dead (write-off %.1f Turns)", w)); // the slot freed by a write-off: the kit flies on a new Rocket
        }
        if (g.current != me) return new Home(true, 0, FactoryNetworkGoal.FLIGHT_TURNS, "away (estimate)");
        RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
        if (ship != null) {
            RoutePlan home = RocketKit.returnHome(g, me, ctx, ship);
            if (home != null) return new Home(true, 0, home.turns, "home in " + home.turns);
            RocketKit.Refuelled rf = RocketKit.afterRefuels(g, me, ctx, ship, List.of(StateOps.bankNode(p)));
            if (rf != null) return new Home(true, rf.refuels(), rf.route().turns, rf.refuels() + " refuel(s), then " + rf.route().turns);
            CrewHomeGoal.Dropped d = CrewHomeGoal.dropped(g, me, ctx, params);
            if (d != null) return new Home(true, 1 + d.cards() + d.refuels(), d.turns(), "Crew alone: drop " + d.cards() + ", " + d.refuels() + " refuel(s), then " + d.turns());
        }
        double w = WriteOff.cost(g, me, "rocket", cur, params) / cur.turns(1);
        return new Home(false, 0, 0, String.format(Locale.ROOT, "no way home (write-off %.1f Turns)", w));
    }

    /**
     * What a Turn of the next Factory is worth in the planner's units: the network's importance x its value over the Turns a Factory takes,
     * x {@code projects.weight}.
     */
    public static double costOfDelay(double importance, BotParams params, Currency cur) {
        return params.projects.weight * importance * cur.vp(params.factoryNetwork.value) / Math.max(1, params.projects.turnsPerFactory);
    }

    /** FW-04: where the next Factory releases the Rocket - the Site it is built on (null without one chosen, or once the Rocket is not needed). */
    public static String release(FactoryNetworkGoal net, GameState g, int me) {
        FactoryNetworkGoal.Assessment a = net.assess(g, me);
        if (a.stage() != 3) return null; // only the kit's flight holds the Rocket: before it the kit is not ready, after it the kit stands on its Site
        return a.site() == null ? null : a.site().node();
    }

    /** FW-05: the uids the next Factory's kit ship flies with (its cargo and the kit's cards), empty without a Site chosen - not to be left behind. */
    public static java.util.Set<Integer> kitCargo(GoalContext ctx, GameState g, int me) {
        if (ctx == null || ctx.goals() == null) return java.util.Set.of();
        for (var x : ctx.goals()) if (x instanceof FactoryNetworkGoal net && net.active(g, me)) {
            FactoryNetworkGoal.Assessment a = net.assess(g, me);
            java.util.Set<Integer> out = new java.util.HashSet<>();
            if (a.site() != null && a.site().cargo() != null) out.addAll(a.site().cargo());
            // the kit's own cards (robonauts, refineries, their supports): g82 Y61 probe, the cargo set alone left 2 of them behind
            if (a.kit() != null) for (GoodRocketGoal.Owned o : a.kit().cards()) if (o.card() != null && o.card().uid != null) out.add(o.card().uid);
            return out;
        }
        return java.util.Set.of();
    }

    /** Our Factories (for the planner). */
    public static int factories(GameState g, int me) { return FactoryNetworkGoal.factories(g, me); }

    /** The potential the planner compares: the ETA less {@code turnsPerFactory} a Factory of ours. */
    public static double potential(Eta e, GameState g, int me, BotParams params) {
        return e.turns() - params.projects.turnsPerFactory * FactoryNetworkGoal.factories(g, me);
    }
}
