package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Engines;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.RoutePlanner;
import com.hf4all.game.bot.Routes;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import com.hf4all.game.util.Json;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * A Bernal Stack's engines and its routes to a free Home Orbit (v2's HomeBernalGoal, shared since BOT-KONCEPCJA-3 fragment 4 by
 * the Home Bernal, the Bernal kit and the Transport): the Bernal card's dirt-rocket triangle (never the Crew's, which only coasts
 * a belt), the tank options at the Bank, the belt risk with the Crew aboard, the preferred and the remote orbits. Answers are
 * memoised in the context's memo.
 */
public final class HomeRoutes {

    private final BotParams params;
    private final Currency cur;
    private GoalContext ctx;

    public HomeRoutes(BotParams params) {
        this.params = params;
        this.cur = new Currency(params);
    }

    /** Bind to the planner's context (its route planner and memo). */
    public void begin(GoalContext ctx) { this.ctx = ctx; }

    private Map<Object, Object> memo() { return ctx == null ? null : ctx.memo(); }

    /** The best route of the Bernal Stack to a free Home Orbit with the tanks it needs. */
    /** {@code pLoss}: the probability that a Belt Roll of the route takes a card of the stack ({@link com.hf4all.game.bot.BeltRisk}). */
    public record HomeRoute(String orbit, RoutePlan plan, int load, Engines.Handle engine, List<Integer> uids, double pLoss) {
        /** The card uid of the engine a leg activates ({@code RoutePlan.Leg.engine} indexes the request's engines). */
        public Integer uidOf(RoutePlan.Leg leg) { return leg.engine() >= 0 && leg.engine() < uids.size() ? uids.get(leg.engine()) : engine.uid(); }
    }


    /**
     * The Bernal card's engine (never the triangle of a Crew riding in the stack), read on a copy where we are current with a fresh
     * Turn and some fuel (memoised).
     */
    public Engines.Handle bestEngine(GameState g, int me, String key) {
        Player p = g.players.get(me);
        Stack s = p.stacks.get(key);
        if (s == null) return null;
        Object mk = List.of("engine", me, key, Json.write(s), g.cyclePos);
        Map<Object, Object> m = memo();
        if (m != null && m.containsKey(mk)) return (Engines.Handle) m.get(mk);
        GameState c = Sim.asCurrent(g, me);
        Stack cs = c.players.get(me).stacks.get(key);
        if (FuelTrack.fuelSteps(cs.fuel) == 0) { // an empty tank hides the engine: read it with one tank of dirt fuel
            if (cs.fuel == null) cs.fuel = FuelTrack.create(Math.max(1, StateOps.cargoMass(c.players.get(me), key)));
            FuelTrack.addFuel(cs.fuel, 1, "dirt");
        }
        Engines.Handle best = null, crew = null;
        for (Engines.Handle h : Engines.of(c, key)) {
            // The Bernal card's triangle is the dirt rocket; a Crew riding along has its own, used only to coast (crewEngine).
            if (h.idx() < cs.cards.size() && cs.cards.get(h.idx()).crew != null) { crew = h; continue; }
            if (h.idx() >= cs.cards.size() || !BernalStack.isBernalCard(cs.cards.get(h.idx()))) continue;
            if (best == null || h.net() > best.net()) best = h;
        }
        if (m != null) { m.put(mk, best); m.put(List.of("crewEngine", mk), crew == null ? "none" : crew); }
        return best;
    }

    /** The triangle of a Crew riding in the Bernal Stack (coast only for the planner), or null. */
    public Engines.Handle crewEngine(GameState g, int me, String key) {
        Stack s = g.players.get(me).stacks.get(key);
        if (s == null || s.cards.stream().noneMatch(c -> c.crew != null)) return null;
        bestEngine(g, me, key);
        Map<Object, Object> m = memo();
        Object v = m == null ? null : m.get(List.of("crewEngine", List.of("engine", me, key, Json.write(s), g.cyclePos)));
        return v instanceof Engines.Handle h ? h : null;
    }

    /** The fastest route to a free Home Orbit with the fuel the stack has or (at the Bank) can load; null when none is reachable. */
    public HomeRoute homeRoute(GameState g, int me, String key, Engines.Handle eng) { return homeRoute(g, me, key, eng, false); }

    /** {@code affordable}: only the tanks the Bank's Aquas pay for now (above {@code economy.reserveAquas}), for the real flight. */
    public HomeRoute homeRoute(GameState g, int me, String key, Engines.Handle eng, boolean affordable) { return homeRoute(g, me, key, eng, affordable, false); }

    /**
     * {@code safe}: rank by the expected belt loss weighed against Turns ({@link BeltRisk#riskAware}) instead of belt-free first,
     * then the fewest Turns. The planner gets the Bernal's engine and, with the Crew aboard, the Crew's coast-only triangle.
     */
    public HomeRoute homeRoute(GameState g, int me, String key, Engines.Handle eng, boolean affordable, boolean safe) {
        RoutePlanner planner = ctx == null ? null : ctx.routes();
        if (planner == null) return null;
        Player p = g.players.get(me);
        Stack s = p.stacks.get(key);
        int dry = s.fuel != null ? s.fuel.dry : Math.max(1, StateOps.cargoMass(p, key));
        int fuelSteps = FuelTrack.fuelSteps(s.fuel);
        int wetStep = s.fuel != null ? s.fuel.wet : FuelTrack.massToStep(dry);
        int wetMass = FuelTrack.stepToPos(wetStep).mass();
        boolean atBank = RocketKit.sellsFuel(p, s.node);
        // At the Bank: a few tank counts up to twice bernal.maxFuelTanks (a heavy Bernal needs more fuel, but more fuel is heavier).
        int max = 2 * params.homeBernal.maxFuelTanks;
        int cap = affordable ? Math.min(max, p.aquas - params.economy.reserveAquas) : max;
        cap = atBank ? Math.max(0, Math.min(cap, FuelTrack.MAX_MASS - wetMass)) : 0;
        java.util.TreeSet<Integer> options = new java.util.TreeSet<>();
        if (fuelSteps > 0) options.add(0);
        for (int t = 2; t < cap; t += 2) options.add(t);
        if (cap > 0) options.add(cap);
        HomeRoute best = null;
        Engines.Handle crew = crewEngine(g, me, key);
        List<com.hf4all.planner.api.EngineSpec> specs = crew == null ? List.of(eng.spec()) : List.of(eng.spec(), Engines.coastOnly(crew.spec()));
        List<Integer> uids = crew == null ? java.util.Collections.singletonList(eng.uid()) : java.util.Arrays.asList(eng.uid(), crew.uid());
        boolean crewAboard = s.cards.stream().anyMatch(c -> c.crew != null);
        String preferred = preferredOrbit(s);
        lastGame = g;
        lastMe = me;
        double bestCost = Double.MAX_VALUE;
        String refused = null;
        for (int tanks : options) {
            int steps = fuelSteps + (FuelTrack.massToStep(wetMass + tanks) - wetStep);
            if (steps <= 0) continue;
            Routes routes = ctx.routes(new RoutePlanner.Query(s.node, specs, dry, steps, g.cyclePos % 12));
            for (String orbit : orbits(preferred)) {
                if (!BernalStack.isHomeOrbit(orbit) || taken(g, orbit, me)) continue;
                for (RoutePlan r : routes.all(orbit)) {
                    double pLoss = com.hf4all.game.bot.BeltRisk.pFailOfWorst(s.cards, r.worstBelt);
                    if (crewAboard && pLoss >= params.homeBernal.maxBeltLossP) { // never gamble the Home Bernal with the Crew aboard
                        if (refused == null) refused = "home flight to " + orbit + " via a belt refused: belt loss p=" + String.format(java.util.Locale.ROOT, "%.2f", pLoss);
                        continue;
                    }
                    RoutePlan.Leg leg = r.movingLegs().isEmpty() ? null : r.movingLegs().get(0);
                    int need = Math.max(1, r.fuelSpent + (leg != null && leg.afterburn() ? eng.abSteps() : 0));
                    int load = 0;
                    if (need > fuelSteps) {
                        if (!atBank) continue;
                        Integer wet = FuelTrack.requiredWet(dry, need);
                        load = wet == null ? tanks : Math.min(tanks, Math.max(1, wet - wetMass));
                    }
                    // The price: Turns, tanks, the belt risk to the whole Home; the card's own orbit first (a Turn's worth).
                    double cost = cur.turns(r.turns) + cur.aquas(load) + beltRisk(pLoss) + (orbit.equals(preferred) ? -cur.turns(1) : 0)
                            + (safe ? beltRisk(pLoss) : 0);
                    if (best == null || cost < bestCost - 1e-9 || (Math.abs(cost - bestCost) < 1e-9 && Routes.SAFEST_FASTEST.compare(r, best.plan()) < 0)) {
                        best = new HomeRoute(orbit, r, load, eng, uids, pLoss);
                        bestCost = cost;
                    }
                }
            }
        }
        lastRefusal = best == null ? refused : null;
        return best;
    }

    /** Why the last {@link #homeRoute} found nothing although routes exist (every one crosses a belt too risky with the Crew aboard), or null. */
    private String lastRefusal;

    /** Why the last {@link #homeRoute} found nothing although routes exist, or null. */
    public String lastRefusal() { return lastRefusal; }

    /** The belt risk of a home flight: {@code riskWeight x P(loss) x bernal.homeValue} (the whole Home is at stake). */
    public double beltRisk(double pLoss) { return params.planner.riskWeight * pLoss * cur.vp(params.homeBernal.homeValue); }

    /** The Home Orbit the stack's Bernal card prefers ({@code homeBernal.cardOrbits}), or null. */
    private String preferredOrbit(Stack s) {
        for (CardInst c : s.cards) {
            if (!BernalStack.isBernalCard(c)) continue;
            String name = GameData.get().cards.def(c.id).front().name;
            return params.homeBernal.cardOrbits == null ? null : params.homeBernal.cardOrbits.get(name);
        }
        return null;
    }

    /** {@code homeBernal.homeOrbits}, the preferred one first. */
    private List<String> orbits(String preferred) {
        List<String> out = new ArrayList<>();
        if (preferred != null) out.add(preferred);
        for (String o : params.homeBernal.homeOrbits) if (!o.equals(preferred) && (!params.homeBernal.remoteOrbits.contains(o) || sitesInReach(o))) out.add(o);
        return out;
    }

    /**
     * From a remote orbit, does the Crew's own engine (fuel loaded at the Bank) reach some Site within {@code planner.maxTurns}?
     * A Home there with no target in reach leaves the Crew idle (7 P1 on 957). Memoised per plan.
     */
    private boolean sitesInReach(String orbit) {
        if (ctx == null || ctx.routes() == null || lastGame == null) return true;
        GameState g = lastGame;
        int me = lastMe;
        Map<Object, Object> m = memo();
        Object mk = List.of("sitesInReach", me, orbit, g.cyclePos);
        if (m != null && m.containsKey(mk)) return (Boolean) m.get(mk);
        boolean ok = false;
        RocketKit.EngineInfo crew = RocketKit.crewOnly(g, me, ctx);
        if (crew != null) {
            int fuel = RocketKit.stepsAfter(0, FuelTrack.massToStep(crew.dry()), params.claimsGlory.maxFuelTanks);
            RocketKit.Ship ship = new RocketKit.Ship("rocket", orbit, crew.engine(), crew.dry(), fuel, FuelTrack.massToStep(crew.dry()), true);
            com.hf4all.game.bot.Routes rt = RocketKit.routes(ctx, ship, orbit, fuel, g.cyclePos);
            if (rt != null) for (String n : rt.reachable()) {
                com.hf4all.game.data.GameMap.Node node = GameData.get().map.node(n);
                if (node == null || !node.isSite()) continue;
                RoutePlan r = rt.best(n);
                if (r != null && r.turns <= params.planner.maxTurns) { ok = true; break; }
            }
        }
        if (m != null) m.put(mk, ok);
        return ok;
    }

    /** The position {@link #homeRoute} prices (for {@link #sitesInReach}). */
    private GameState lastGame;
    private int lastMe;

    /** An orbit with an Anchored Bernal, or with a rival's Bernal Stack that will anchor there first. */
    public static boolean taken(GameState g, String orbit, int me) {
        for (Player q : g.players) for (String k : BernalStack.KEYS) {
            Stack t = q.stacks.get(k);
            if (t == null || !orbit.equals(t.node)) continue;
            if (BernalStack.isAnchored(t) || (q.idx != me && BernalStack.holdsCard(t))) return true;
        }
        return false;
    }
}
