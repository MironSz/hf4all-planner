package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.Engines;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.bot.goals.leaf.AcquireCardLeaf;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A Bernal bundle that flies home, the goal {@code bernal-kit[card=ID]} (BOT-KONCEPCJA-3, section 3, layer 2; v2's bundle choice
 * of HomeBernalGoal): every flyable set of the Bernal card {@code ID} and the Hand's supports ({@link BernalKit#bundles}), cheapest
 * first, validated by its route - the set boosted on a copy must reach a free Home Orbit with the fuel its flight loads, after
 * the weight class ({@link HomeRoutes#homeRoute}). Satisfied while such a bundle is in the Hand (or the Bernal is in space).
 * One owner per cost (fragment 6): the support decks of the chain are priced by {@code support-chain[card=ID]} alone, the boost
 * by {@link TransportGoal} and the Aquas in hand by {@code aquas} (the goal is done before the boost is paid: a cost in this distance
 * would vanish unpaid with the last card); this goal prices the Bernal card and the generator that makes a supported Bernal fly
 * (when every supported set is rejected by its route):
 * <pre>
 *   distance = card(1) without the Bernal card
 *            or card(1) (+ turns(1) to cycle a useless top) for the generator that makes it fly
 *            0 with a valid bundle, and while a support is missing (the chain's)
 * </pre>
 * Boosts: the support chain ({@code support-chain[card=ID]} HIGH) while a support is missing, else the generator that makes it
 * fly ({@code acquire-card[generator]} MID, a cycle of a useless top).
 */
public final class BernalKitGoal extends Capability {

    public static final String NAME = "bernal-kit";

    private final HomeRoutes routes;

    public BernalKitGoal(Map<String, String> args, BotParams params) {
        super(NAME, args, params);
        this.routes = new HomeRoutes(params);
    }

    public static GoalFactory factory(BotParams params) {
        return factory(NAME, Set.of(SupportChainGoal.NAME, AcquireCardLeaf.NAME), p -> p, p -> new BernalKitGoal(p, params));
    }

    @Override public Set<String> boostsTo() { return Set.of(SupportChainGoal.NAME, AcquireCardLeaf.NAME); }

    @Override public void begin(GoalContext ctx) {
        super.begin(ctx);
        routes.begin(ctx);
    }

    private Map<Object, Object> memo() { return ctx == null ? null : ctx.memo(); }

    /** The Bernal card's Hand index, or -1. */
    private int handIdx(GameState g, int me) { return arg("card", null) == null ? -1 : g.players.get(me).hand.indexOf(arg("card", null)); }

    @Override public boolean satisfies(GameState g, int me, Map<String, String> p) {
        return BernalKit.bernalStack(g.players.get(me)) != null || bundle(g, me) != null;
    }

    /** The support deck the Bernal needs next: a generator when every flyable set is rejected by its route, else the chain's first. */
    String missingDeck(GameState g, int me) {
        Player p = g.players.get(me);
        int bi = handIdx(g, me);
        if (bi < 0) return null;
        if (BernalKit.bestBundle(g, me, memo()) != null) return "generator";
        return HomeBernalGoal.missingChain(g, p, p.hand, bi).get(0);
    }

    @Override public double distance(GameState g, int me) {
        if (satisfies(g, me, params())) return 0;
        Player p = g.players.get(me);
        int bi = handIdx(g, me);
        if (bi < 0) return cur.card(1, params.research.assumedCost);
        if (!ownDeck(g, me)) return 0; // a support is missing: the support chain prices it
        String d = missingDeck(g, me);
        return cur.card(1, params.research.assumedCost) + (d != null && BernalKit.uselessTop(g, p, d) ? cur.turns(1) : 0);
    }

    /**
     * Is the next deck this goal's own (a generator that makes a supported Bernal fly, or a deck the engine's support analysis
     * does not see missing), rather than the support chain's?
     */
    private boolean ownDeck(GameState g, int me) {
        if (BernalKit.bestBundle(g, me, memo()) != null) return true;
        SupportChainGoal chain = new SupportChainGoal(Map.of("card", arg("card", null)), params);
        return chain.satisfies(g, me, chain.params());
    }

    @Override public String status(GameState g, int me) {
        BernalKit.Bundle b = bundle(g, me);
        return b != null ? "bundle " + b.names() + " for " + b.cost() : "missing a " + missingDeck(g, me);
    }

    @Override public List<Boost> boosts(GameState g, int me, GoalContext c) {
        List<Boost> out = new ArrayList<>();
        if (!ourTurn(g, me) || satisfies(g, me, params())) return out;
        Player p = g.players.get(me);
        String d = missingDeck(g, me);
        if (d == null || !AcquireCardLeaf.researchable(g, me, d)) return out;
        if (ownDeck(g, me)) { // supported, but no set flies home: the deck the Bernal needs (a generator that makes it fly)
            if (!BernalKit.uselessTop(g, p, d)) out.add(ask(AcquireCardLeaf.NAME, Map.of("deck", d), Boost.Strength.MID, "research a " + d + " for the Bernal"));
            else if (Contracts.patentHand(p) < 3) out.add(ask(AcquireCardLeaf.NAME, Map.of("deck", d, "cycle", "yes"), Boost.Strength.MID, "cycle the " + d + " deck (research the useless " + BernalKit.topName(g, d) + " to sell)"));
        } else {
            out.add(ask(SupportChainGoal.NAME, Map.of("card", arg("card", null)), Boost.Strength.HIGH, "the Bernal's " + d));
        }
        return out;
    }

    /* ---------------------------------------------------------------- the bundle choice (v2 HomeBernalGoal) */

    /** The fuel money assumed before a bundle is known: 2 tanks and the reserve. */
    public static int fuelMoney(BotParams params) { return 2 + params.economy.reserveAquas; }

    /**
     * The fuel money of the bundle's flight: the tanks its route to the best free Home Orbit loads (the bundle boosted on a copy,
     * no dice) plus the reserve; {@link #fuelMoney(BotParams)} when no route is known. Memoised per plan.
     */
    public int fuelMoney(GameState g, int me, BernalKit.Bundle b) {
        HomeRoutes.HomeRoute r = route(g, me, b);
        return r == null ? fuelMoney(params) : r.load() + params.economy.reserveAquas;
    }

    /**
     * The route the bundle's boosted stack would fly home (boosted on a copy, no dice, the Crew not aboard), as the Home Bernal
     * goal prices it once the stack is in LEO; null when none is known. Memoised per plan.
     */
    /** The price of a Belt Roll's loss for the routes of this goal ({@link HomeRoutes#lossPrice}). */
    void lossPrice(HomeRoutes.LossPrice price) { routes.lossPrice(price); }

    public HomeRoutes.HomeRoute route(GameState g, int me, BernalKit.Bundle b) {
        Player p = g.players.get(me);
        if (ctx == null || ctx.routes() == null || BernalStack.freeFigures(p).isEmpty()) return null;
        StringBuilder taken = new StringBuilder();
        for (String o : params.homeBernal.homeOrbits) if (HomeRoutes.taken(g, o, me)) taken.append(o).append(',');
        Object mk = List.of("bernalRoute", me, List.copyOf(p.hand), b.handIdxs(), g.cyclePos, taken.toString());
        Map<Object, Object> m = memo();
        if (m != null && m.containsKey(mk)) return m.get(mk) instanceof HomeRoutes.HomeRoute r ? r : null;
        HomeRoutes.HomeRoute r = null;
        try {
            GameState c = Sim.asCurrent(g, me);
            Player cp = c.players.get(me);
            cp.aquas = 999;
            String fig = BernalStack.freeFigures(cp).get(0);
            List<Operations.BoostItem> items = new ArrayList<>();
            for (int i : b.handIdxs()) items.add(new Operations.BoostItem(i, null));
            Operations.boost(c, items, fig, false, null);
            cp.aquas = p.aquas;
            Engines.Handle eng = routes.bestEngine(c, me, fig);
            r = eng == null ? null : routes.plannedRoute(c, me, fig, eng);
        } catch (RuntimeException e) {
            // no route known
        }
        if (m != null) m.put(mk, r == null ? "none" : r);
        return r;
    }

    /** Sets already logged as rejected (each once per game). */
    private final java.util.Set<String> rejectedLogged = new java.util.HashSet<>();

    /** Bundles tried by their route before the goal gives up on the Hand's sets and asks for another generator. */
    private static final int BUNDLE_TRIES = 6;

    /**
     * The cheapest flyable bundle whose boosted stack reaches a free Home Orbit with the fuel its flight loads ({@link HomeRoutes#homeRoute}
     * on a copy: the route search applies the weight class with the fuel aboard and the supports' thrust modifiers, the
     * engine's own numbers). A set that flies empty but not loaded (11 P1: L2 Collimator + Photon Tether Rectenna, net 1 empty,
     * 0 with 6 tanks) is rejected and the next one tried; null when none of the first {@link #BUNDLE_TRIES} passes. Without a
     * route planner the cheapest flyable set. Memoised per plan.
     */
    public BernalKit.Bundle bundle(GameState g, int me) {
        List<BernalKit.Bundle> all = BernalKit.bundles(g, me);
        if (all.isEmpty() || ctx == null || ctx.routes() == null) return all.isEmpty() ? null : all.get(0);
        Player p = g.players.get(me);
        StringBuilder taken = new StringBuilder();
        for (String o : params.homeBernal.homeOrbits) if (HomeRoutes.taken(g, o, me)) taken.append(o).append(',');
        Object mk = List.of("validBundle", me, List.copyOf(p.hand), BernalStack.freeFigures(p), g.cyclePos, taken.toString());
        Map<Object, Object> m = memo();
        if (m != null && m.containsKey(mk)) { Object v = m.get(mk); return v instanceof BernalKit.Bundle b ? b : null; }
        BernalKit.Bundle ok = null;
        for (int i = 0; i < all.size() && i < BUNDLE_TRIES && ok == null; i++) {
            BernalKit.Bundle b = all.get(i);
            String why = rejection(g, me, b);
            if (why == null) { ok = b; break; }
            if (ctx.log() != null && g.sim == null && rejectedLogged.add(b.names().toString())) ctx.log().note(g, me, HomeBernalGoal.ID + ": set " + b.names() + " rejected: " + why);
        }
        if (m != null) m.put(mk, ok == null ? "none" : ok);
        return ok;
    }

    /** Why the bundle's boosted stack cannot fly home (no free Home Orbit with any fuel load), or null when it can. */
    private String rejection(GameState g, int me, BernalKit.Bundle b) {
        try {
            GameState c = Sim.asCurrent(g, me);
            Player cp = c.players.get(me);
            cp.aquas = 999;
            String fig = BernalStack.freeFigures(cp).get(0);
            List<Operations.BoostItem> items = new ArrayList<>();
            for (int i : b.handIdxs()) items.add(new Operations.BoostItem(i, null));
            Operations.boost(c, items, fig, false, null);
            c.turn = com.hf4all.game.model.Turn.fresh();
            Engines.Handle eng = routes.bestEngine(c, me, fig);
            if (eng != null && eng.net() >= params.homeBernal.minNetThrust && routes.plannedRoute(c, me, fig, eng) != null) return null;
            // The reading for the log: the Bernal's triangle with the flight's fuel aboard.
            String wc = "";
            try {
                com.hf4all.game.api.Rpc.call(c, "actions.loadFuel", Cmd.of("actions.loadFuel", "leo", HomeBernalGoal.FLIGHT_TANKS, "water", fig).args());
                for (var pl : com.hf4all.game.engine.Movement.thrustOptions(c, null, fig))
                    if (pl.ok) { wc = ", net " + pl.net + " at weight class " + pl.weightClass + " with " + HomeBernalGoal.FLIGHT_TANKS + " tanks"; break; }
            } catch (RuntimeException e) {
                // no loaded reading
            }
            return "net " + (eng == null ? 0 : eng.net()) + " empty" + wc + ": no free Home Orbit in reach";
        } catch (RuntimeException e) {
            return "the boost fails on a copy: " + e.getMessage();
        }
    }
}
