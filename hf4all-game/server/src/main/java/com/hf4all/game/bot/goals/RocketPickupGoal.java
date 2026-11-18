package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.Routes;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.bot.goals.leaf.RefuelLeaf;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Fetch the upgrades bought for a Rocket that is elsewhere ({@code rocket-pickup}, the user's rule of 2026-11-05). The rocket goals price a card in the Hand as if it
 * flew, so they buy it wherever the Rocket is; this goal orders the pickup: with the Rocket away and the ship it could have better than the ship aboard by
 * {@code goodRocket.significantDrop} or more, the distance is the way to the nearest place that gives it: the Bank (the boost and the assembly happen there), or a Factory of
 * ours that makes Black-Sides of our cards, the Rocket's own included ({@link GoodRocketGoal#blackSides}; the production itself is the rocket goals' ask), plus the Turn it
 * takes - from the Bank too, against the ship the Bank gives. Never while the Rocket carries a factory kit: the mission comes first. LEO, with cards of a better kit lying there while the Bank stands elsewhere, is a place too: the Rocket takes them aboard there (change 85). Importance: {@code goodRocket.pickupPriority} x the rocket goals' fade and rich factor x the share of
 * {@code goodRocket.pickupFullGain} the upgrade is worth.
 */
public final class RocketPickupGoal implements Goal {

    public static final String ID = "rocket-pickup";

    private final BotParams params;
    private final Currency cur;
    private final GoodRocketGoal ship;
    private GoalContext ctx;

    /** A place that gives an upgrade worth {@code gain}; {@code black}: the Black-Sides a Factory makes there (null: the Bank); {@code route}: the way there, once priced. */
    private record Stop(String node, double gain, String what, GoodRocketGoal.BlackSide black, RoutePlan route) {
        Stop routed(RoutePlan route) { return new Stop(node, gain, what, black, route); }
    }

    public RocketPickupGoal(BotParams params) {
        this.params = params;
        this.cur = new Currency(params);
        this.ship = new GoodRocketGoal(params);
    }

    @Override public String id() { return ID; }

    @Override public int layer() { return CAPABILITY; }

    @Override public void begin(GoalContext ctx) {
        this.ctx = ctx;
        ship.begin(ctx);
    }

    @Override public boolean active(GameState g, int me) { return g.players.get(me).stacks.rocket != null; }

    @Override public Set<String> boostsTo() { return Set.of(RefuelLeaf.NAME, FlightLeaf.NAME, com.hf4all.game.bot.goals.leaf.TransferLeaf.NAME); }

    private List<Stop> stops(GameState g, int me) {
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        if (r == null || FactoryNetworkGoal.kitAboard(g, me)) return List.of();
        // Nor while a factory kit boosted waits on the map for the Rocket (change 160, seed 131 P0 Y35: the kit went up to the Home Bernal, the same
        // Turn the Rocket set out for a Black-Side at Mars, and the Crew's way home brought it back a Turn later).
        if (FactoryKitGoal.kit(g, me, ctx).onMap()) return List.of();
        boolean atBank = StateOps.bankNode(p).equals(r.node);
        GoodRocketGoal.Kit aboard = ship.bestKitAboard(g, me), best = ship.bestKit(g, me, List.of());
        if (aboard == null || best == null) return List.of();
        double margin = params.goodRocket.significantDrop;
        List<Stop> out = new ArrayList<>();
        if (!atBank && aboard.distance() - best.distance() >= margin) out.add(new Stop(StateOps.bankNode(p), aboard.distance() - best.distance(), "the Bank", null, null));
        // A Factory making Black-Sides (the user's rule of 2026-11-06): from the Bank too, against the ship the Bank gives (the Hand boosted), the cards the Rocket flies included.
        double from = atBank ? Math.min(aboard.distance(), best.distance()) : aboard.distance();
        Map<String, Stop> factories = new java.util.LinkedHashMap<>(); // the best set per Factory: one route each
        GoodRocketGoal.Kit fromKit = atBank && best.distance() < aboard.distance() ? best : aboard;
        double flying = Math.max(1, ship.flyingLeft(g));
        for (GoodRocketGoal.BlackSide b : ship.blackSides(g, me)) {
            if (b.kit().inHand() || !ship.makeable(g, me, b)) continue; // a White-Side Hand card of that ship is boosted at the Bank first; change 271: a set the leaf refuses where the Rocket stands
            // SQ-06: the set's worth in VP over the horizon on the whole ship (review p. 1-2); the stop's gain a rate again, as the Bank's and LEO's
            double worth = ship.setWorth(g, fromKit, b), gain = worth / flying;
            // The Factory where the Rocket stands is a stop too (change 160): one Turn away, its ET production. Left out, the Bank's farther
            // upgrade pulled the Rocket away past it (seed 131 P0 Y31: the flight home scored rocket-pickup +0.047 over Buckyball C60 at Mars).
            if (worth >= params.goodRocket.upgradeMinVp && (!factories.containsKey(b.node()) || factories.get(b.node()).gain() < gain))
                factories.put(b.node(), new Stop(b.node(), gain, "the Factory for " + b.name(), b, null));
        }
        out.addAll(factories.values());
        // The kit's cards lying in LEO while the Bank stands elsewhere (change 85): the Rocket flies there and takes them aboard.
        GoodRocketGoal.Kit withLeo = ship.bestKitWithLeo(g, me);
        if (withLeo != null && from - withLeo.distance() >= margin)
            out.add(new Stop(StateOps.stackNode(p, "leo"), from - withLeo.distance(), LEO, null, null));
        return out;
    }

    private static final String LEO = "the rocket kit's cards in LEO";

    /** SU-04: the factory kit boosted and waiting on the map for the Rocket. */
    public boolean kitWaits(GameState g, int me) { return FactoryKitGoal.kit(g, me, ctx).onMap(); }

    /**
     * SQ-05: a Factory of ours away from the Rocket where our cards make a Black-Side ship better by {@code goodRocket.significantDrop} - the
     * {@code ship-trip} project's start. Seed 11485 q3 P0 Y44-Y47: Photon Heliogyro in the Hand made Electric Sail at our Arsia Mons Factory (the
     * cruise distance 3.07 -> 1.08), the stop waited four years behind the committed Factory plan, which then boosted the card to the Home
     * Bernal for room in the Hand - the upgrade was gone.
     */
    public boolean factoryStopAway(GameState g, int me) {
        Stack r = g.players.get(me).stacks.rocket;
        GoodRocketGoal.BlackSide b = bestFactorySet(g, me);
        return r != null && b != null && !b.node().equals(r.node);
    }

    /** SQ-05: the Black-Side set of the best Factory stop (the most gain), the Factory where the Rocket stands included; null when none. */
    public GoodRocketGoal.BlackSide bestFactorySet(GameState g, int me) {
        List<GoodRocketGoal.BlackSide> all = factorySets(g, me);
        return all.isEmpty() ? null : all.get(0);
    }

    /**
     * SQ-05 (the user's word of 2026-11-14: a plan of one card or of more is one kind of plan): every Black-Side set at a Factory of ours that
     * betters the ship by {@code goodRocket.significantDrop}, of one card or of several, the most gain first - the trip takes the first one
     * its plan reaches within the horizon.
     */
    public List<GoodRocketGoal.BlackSide> factorySets(GameState g, int me) {
        Map<Object, Object> memo = ctx == null ? null : ctx.memo();
        Object mk = List.of("factorySets", me, RocketKit.stateKey(g, me), List.copyOf(g.players.get(me).hand), g.cyclePos);
        if (memo != null && memo.containsKey(mk)) {
            @SuppressWarnings("unchecked") List<GoodRocketGoal.BlackSide> hit = (List<GoodRocketGoal.BlackSide>) memo.get(mk);
            return hit;
        }
        List<GoodRocketGoal.BlackSide> out = computeFactorySets(g, me);
        if (memo != null) memo.put(mk, out);
        return out;
    }

    /**
     * SQ-06 (ship-upgrade-review-01, p. 5): the Hand cards of the best Black-Side set worth making at a Factory of ours - kept in the Hand
     * (hand hygiene boosts no such card to the Bernal for room: q3 Y47 P0, Photon Heliogyro went to the Home Bernal for room while Electric
     * Sail waited at our Arsia Mons Factory, and the upgrade was gone).
     */
    public java.util.Set<String> upgradeHandCards(GameState g, int me) {
        java.util.Set<String> out = new java.util.HashSet<>();
        List<GoodRocketGoal.BlackSide> sets = factorySets(g, me);
        if (!sets.isEmpty()) for (GoodRocketGoal.Owned o : sets.get(0).flips()) if (o.handIdx() >= 0) out.add(o.card().id);
        return out;
    }

    private List<GoodRocketGoal.BlackSide> computeFactorySets(GameState g, int me) {
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        if (r == null || FactoryNetworkGoal.kitAboard(g, me)) return List.of();
        if (params.goodRocket.upKitWaitTurns <= 0 && FactoryKitGoal.kit(g, me, ctx).onMap()) return List.of(); // SU-04: a short trip while the kit waits
        GoodRocketGoal.Kit aboard = ship.bestKitAboard(g, me), best = ship.bestKit(g, me, List.of());
        if (aboard == null || best == null) return List.of();
        boolean atBank = StateOps.bankNode(p).equals(r.node);
        GoodRocketGoal.Kit fromKit = atBank && best.distance() < aboard.distance() ? best : aboard;
        record Gain(GoodRocketGoal.BlackSide b, double gain) {}
        List<Gain> out = new ArrayList<>();
        for (GoodRocketGoal.BlackSide b : ship.blackSides(g, me)) {
            if (b.kit().inHand() || !ship.makeable(g, me, b)) continue;
            double worth = ship.setWorth(g, fromKit, b); // SQ-06: VP over the horizon, the whole ship (review p. 1-2, and the single part off)
            if (worth >= ship.minWorth(g, me, b)) out.add(new Gain(b, worth)); // SU-06: the lower bar where the Rocket stands
        }
        out.sort(java.util.Comparator.comparingDouble(Gain::gain).reversed());
        List<GoodRocketGoal.BlackSide> sets = new ArrayList<>();
        for (Gain x : out) sets.add(x.b());
        return sets;
    }
    /** The uids of the LEO cards in the best kit of the Rocket's and LEO's cards ({@link GoodRocketGoal#bestKitWithLeo}). */
    private List<Integer> leoUids(GameState g, int me) {
        GoodRocketGoal.Kit k = ship.bestKitWithLeo(g, me);
        Stack leo = g.players.get(me).stacks.leo;
        List<Integer> out = new ArrayList<>();
        if (k == null || leo == null) return out;
        for (GoodRocketGoal.Owned o : k.cards()) if (o.card().uid != null && leo.cards.contains(o.card())) out.add(o.card().uid);
        return out;
    }

    /**
     * The stops with their routes found (memoised per plan). Their gains are not netted against the trip (the user's rule of 2026-11-06: the
     * upgrade is a goal worth investing in; the Turns there are this goal's distance, which the planner weighs against the other goals).
     */
    private List<Stop> worth(GameState g, int me) {
        Map<Object, Object> memo = ctx == null ? null : ctx.memo();
        Object mk = List.of(ID, me, RocketKit.stateKey(g, me), List.copyOf(g.players.get(me).hand), g.cyclePos);
        if (memo != null && memo.containsKey(mk)) {
            @SuppressWarnings("unchecked") List<Stop> hit = (List<Stop>) memo.get(mk);
            return hit;
        }
        List<Stop> out = new ArrayList<>();
        List<Stop> stops = stops(g, me);
        RocketKit.Ship rocket = stops.isEmpty() ? null : RocketKit.shipOf(g, me, "rocket", ctx);
        for (Stop s : stops) out.add(rocket == null ? s : s.routed(route(g, me, rocket, s)));
        if (memo != null) memo.put(mk, out);
        return out;
    }

    @Override public double importance(GameState g, int me) {
        double gain = 0;
        for (Stop s : worth(g, me)) gain = Math.max(gain, s.gain());
        return params.goodRocket.pickupPriority * ship.fadeFor(g, me) * ship.richFactor(g, me) * ship.firstKitFactor(g, me) * Math.min(1, gain / Math.max(1e-9, params.goodRocket.pickupFullGain));
    }

    /** The way to {@code s}: the stored way home to the Bank, else the safest route (to a Factory: the search for that one target). */
    private RoutePlan route(GameState g, int me, RocketKit.Ship rocket, Stop s) {
        if (s.route() != null) return s.route();
        if (s.node().equals(StateOps.bankNode(g.players.get(me)))) return RocketKit.returnToBank(g, me, ctx, rocket, params.factoryNetwork.maxFuelTanks);
        Routes rt = RocketKit.routesTo(ctx, rocket, rocket.node(), rocket.fuelSteps(), g.cyclePos, s.node());
        return rt == null ? null : RoutePrice.of(g, me, ctx, rocket, params).best(rt, s.node());
    }

    @Override public double distance(GameState g, int me) {
        List<Stop> stops = worth(g, me);
        if (stops.isEmpty()) return 0;
        RocketKit.Ship rocket = RocketKit.shipOf(g, me, "rocket", ctx);
        if (rocket == null) return cur.turns(1 + params.planner.horizon);
        RoutePrice price = RoutePrice.of(g, me, ctx, rocket, params);
        Double best = null;
        for (Stop s : stops) {
            if (s.node().equals(rocket.node())) { best = 0.0; continue; } // there: the hand-over is a free action
            RoutePlan r = route(g, me, rocket, s);
            if (r != null && (best == null || price.turns(r) < best)) best = price.turns(r);
        }
        if (best != null) return cur.turns(1 + best);
        RocketKit.Refuelled after = RocketKit.afterRefuels(g, me, ctx, rocket, stops.stream().map(Stop::node).toList());
        return cur.turns(1 + (after != null ? after.refuels() + price.turns(after.route()) : params.planner.horizon));
    }

    /** With an upgrade waiting: every refuel where the Rocket stands, the flight to each place that gives it. */
    @Override public List<Boost> boosts(GameState g, int me, GoalContext c) {
        List<Boost> out = new ArrayList<>();
        if (g.current != me || g.move != null || g.pending != null) return out;
        List<Stop> stops = worth(g, me);
        if (stops.isEmpty()) return out;
        RocketKit.Ship rocket = RocketKit.shipOf(g, me, "rocket", ctx);
        if (rocket == null) return out;
        for (Stop s : stops) {
            if (!LEO.equals(s.what()) || !s.node().equals(rocket.node())) continue;
            List<Integer> uids = leoUids(g, me);
            if (!uids.isEmpty()) out.add(Asks.transfer(this, params, "leo", "rocket", uids, "take the rocket kit's cards from LEO aboard"));
        }
        out.add(Asks.refuel(this, params, "rocket", Map.of(), "refuel to fetch the upgrades"));
        if (StateOps.hasMoved(g, "rocket")) return out;
        for (Stop s : stops) {
            if (s.node().equals(rocket.node())) continue;
            RoutePlan r = route(g, me, rocket, s);
            if (r != null) out.add(Asks.flight(this, params, "rocket", s.node(), null, FlightLeaf.Plan.of(r, CrewHomeGoal.tanks(g, me, rocket, r), null), "fly the Rocket to " + s.what() + " for the upgrades"));
        }
        return out;
    }

    @Override public String status(GameState g, int me) {
        List<Stop> stops = worth(g, me);
        if (stops.isEmpty()) return null;
        return String.format(java.util.Locale.ROOT, "upgrades wait at %s (distance %.2f)", stops.stream().map(Stop::what).toList(), distance(g, me));
    }
}
