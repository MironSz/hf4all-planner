package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.BeltRisk;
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
import java.util.function.IntUnaryOperator;

/**
 * A Bernal Stack's engines and its routes to a free Home Orbit (v2's HomeBernalGoal, shared since BOT-KONCEPCJA-3 fragment 4 by
 * the Home Bernal, the Bernal kit and the Transport): the Bernal card's dirt-rocket triangle (never the Crew's, which only coasts
 * a belt), the tank options at the Bank, the belt risk priced roll by roll by what each roll takes ({@link #lossPrice}), with a limit
 * for the Bernal card alone ({@code homeBernal.maxBeltLossP}), the preferred and the remote orbits. Answers are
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

    /** What the cards {@code lost} of stack {@code key} cost when a Belt Roll takes them at Space {@code at}. */
    public interface LossPrice { double of(GameState g, int me, String key, String at, List<CardInst> lost); }

    private LossPrice lossPrice;

    /** The price of a loss: the Home Bernal's, which knows the ferry and the rebuild. Without it any loss costs the whole Home. */
    public void lossPrice(LossPrice price) { this.lossPrice = price; }

    private Map<Object, Object> memo() { return ctx == null ? null : ctx.memo(); }

    /** The best route of the Bernal Stack to a free Home Orbit with the tanks it needs. */
    /**
     * {@code pLoss}: the probability that a Belt Roll of the route takes a card of the stack ({@link BeltRisk});
     * {@code risk}: what that is expected to cost ({@link #lossPrice}).
     */
    public record HomeRoute(String orbit, RoutePlan plan, int load, Engines.Handle engine, List<Integer> uids, double pLoss, double risk) {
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
        Object mk = List.of("engine", me, key, com.hf4all.game.model.StateCopy.fingerprint(s), g.cyclePos);
        Map<Object, Object> m = memo();
        if (m != null && m.containsKey(mk)) return (Engines.Handle) m.get(mk);
        GameState c = Sim.asCurrent(g, me);
        Stack cs = c.players.get(me).stacks.get(key);
        if (cs.cards.stream().anyMatch(x -> x != FactoryKitGoal.afterFirstUse(x))) { // a fountain at its 1 Therm
            cs.cards.replaceAll(FactoryKitGoal::afterFirstUse);
            StateOps.syncFuelDry(c.players.get(me), key);
        }
        if (FuelTrack.fuelSteps(cs.fuel) == 0) { // an empty tank hides the engine: read it with one tank of dirt fuel
            if (cs.fuel == null) cs.fuel = FuelTrack.preview(Math.max(1, StateOps.cargoMass(c.players.get(me), key)));
            if (FuelTrack.stepToPos(cs.fuel.wet).mass() < FuelTrack.MAX_MASS) FuelTrack.addFuel(cs.fuel, 1, "dirt");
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
        Object v = m == null ? null : m.get(List.of("crewEngine", List.of("engine", me, key, com.hf4all.game.model.StateCopy.fingerprint(s), g.cyclePos)));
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
    public HomeRoute homeRoute(GameState g, int me, String key, Engines.Handle eng, boolean affordable, boolean safe) { return search(g, me, key, eng, affordable, safe, true); }

    /**
     * The route of a Bernal not flying yet, for choosing the bundle: {@code homeBernal.maxBeltLossP} and this year's season hold for
     * the flight, not for the set. Rejected on them, a set that crosses on the Crew's triangle or in another season was never boosted
     * (GoalBotTest, seed 7: one Home Bernal by year 30).
     */
    public HomeRoute plannedRoute(GameState g, int me, String key, Engines.Handle eng) { return search(g, me, key, eng, false, false, false); }

    private HomeRoute search(GameState g, int me, String key, Engines.Handle eng, boolean affordable, boolean safe, boolean flying) {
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
                    IntUnaryOperator now = flying ? BeltRisk.now(g, p, r, firstLegNet(r, eng, crew)) : null;
                    double pLoss = BeltRisk.pFailOfWorst(s.cards, r.worstBelt);
                    if (now != null) pLoss = Math.max(pLoss, BeltRisk.pFail(s.cards, now, null));
                    double pBernal = r.worstBelt <= 0 ? 0 : BeltRisk.pFailOf(s.cards, BeltRisk.ofWorst(r.worstBelt), BernalStack::isBernalCard);
                    if (now != null) pBernal = Math.max(pBernal, BeltRisk.pFailOf(s.cards, now, BernalStack::isBernalCard));
                    if (flying && pBernal >= params.homeBernal.maxBeltLossP) { // never gamble the Bernal card: wait for another season or orbit, or take the Crew's thrust; a support's loss is priced
                        if (refused == null) refused = "home flight to " + orbit + " via a belt refused: Bernal card loss p=" + String.format(java.util.Locale.ROOT, "%.2f", pBernal);
                        continue;
                    }
                    // OT-06 (opening.beltCalm): in the red season a Bernal whose first leg crosses a belt now waits for the season to turn when the
                    // Belt Roll takes a card less often then (+2 to the roll in red, at most four years). f1-s82717 P1: "fly 90 -> 80, belt loss
                    // p=0.17" in Y17-Y18 with the tanks' Aquas short, flown in the red Y20 at p=0.50, the reactor lost at 93, the Home Bernal anchored
                    // in Y38 after 17 years of a ferry without the Crew; m1-s83469 P1 Y35 (p=0.67 against 1.00 the years before): no Home Bernal at all.
                    if (flying && now != null && params.opening.beltCalm && "red".equalsIgnoreCase(StateOps.season(g))) {
                        double red = BeltRisk.pFail(s.cards, now, null), calm = BeltRisk.pFailCalm(g, p, s.cards, r, firstLegNet(r, eng, crew));
                        if (red > calm + 1e-9) {
                            if (refused == null) refused = String.format(java.util.Locale.ROOT, "home flight to %s waits for the red season to end: belt loss p=%.2f now, %.2f after", orbit, red, calm);
                            continue;
                        }
                    }
                    double risk = pLoss <= 0 ? 0 : params.planner.riskWeight * expectedLoss(g, me, key, r, now);
                    RoutePlan.Leg leg = r.movingLegs().isEmpty() ? null : r.movingLegs().get(0);
                    int need = Math.max(1, r.fuelSpent + (leg != null && leg.afterburn() ? eng.abSteps() : 0));
                    int load = 0;
                    if (need > fuelSteps) {
                        if (!atBank) continue;
                        Integer wet = FuelTrack.requiredWet(dry, need);
                        load = wet == null ? tanks : Math.min(tanks, Math.max(1, wet - wetMass));
                    }
                    // The price: Turns, tanks, the belt risk; the card's own orbit first (a Turn's worth).
                    double cost = cur.turns(r.turns) + cur.aquas(load) + risk + (orbit.equals(preferred) ? -cur.turns(1) : 0)
                            + (safe ? risk : 0);
                    if (best == null || cost < bestCost - 1e-9 || (Math.abs(cost - bestCost) < 1e-9 && Routes.SAFEST_FASTEST.compare(r, best.plan()) < 0)) {
                        best = new HomeRoute(orbit, r, load, eng, uids, pLoss, risk);
                        bestCost = cost;
                    }
                }
            }
        }
        lastRefusal = best == null ? refused : null;
        return best;
    }

    /** Why the last {@link #homeRoute} found nothing although routes exist (on every one a belt can take the Bernal card, {@code homeBernal.maxBeltLossP}), or null. */
    private String lastRefusal;

    /** Why the last {@link #homeRoute} found nothing although routes exist, or null. */
    public String lastRefusal() { return lastRefusal; }

    /** The net thrust of the route's first moving leg: the Crew's triangle when the leg coasts on it ({@code RoutePlan.Leg.engine} 1, see {@link #search}), else the Bernal card's. */
    private static int firstLegNet(RoutePlan r, Engines.Handle eng, Engines.Handle crew) {
        return !r.movingLegs().isEmpty() && r.movingLegs().get(0).engine() == 1 && crew != null ? crew.net() : eng.net();
    }

    /** {@link #expectedLoss(GameState, int, String, RoutePlan, IntUnaryOperator)} for a flight about to start: the engine of its first leg decides the rolls flown now. */
    public double expectedLoss(GameState g, int me, String key, RoutePlan r) {
        Engines.Handle eng = bestEngine(g, me, key);
        return expectedLoss(g, me, key, r, eng == null ? null : BeltRisk.now(g, g.players.get(me), r, firstLegNet(r, eng, crewEngine(g, me, key))));
    }

    /** The belt risk of a flight on route {@code r}, before {@code riskWeight}: the average over the six rolls of what each takes, the planner's rolls or, when worse, those of the first leg flown now ({@code now}, may be null). */
    private double expectedLoss(GameState g, int me, String key, RoutePlan r, IntUnaryOperator now) {
        double planned = r.worstBelt <= 0 ? 0 : overRolls(g, me, key, r, BeltRisk.ofWorst(r.worstBelt));
        return Math.max(planned, now == null ? 0 : overRolls(g, me, key, r, now));
    }

    private double overRolls(GameState g, int me, String key, RoutePlan r, IntUnaryOperator severityOfRoll) {
        Stack s = g.players.get(me).stacks.get(key);
        String belt = BeltRisk.firstBelt(r.legs);
        double sum = 0;
        for (int roll = 1; roll <= 6; roll++) {
            List<CardInst> lost = BeltRisk.lost(s.cards, severityOfRoll.applyAsInt(roll));
            if (!lost.isEmpty()) sum += lossPrice == null ? cur.vp(params.homeBernal.homeValue) : lossPrice.of(g, me, key, belt == null ? s.node : belt, lost);
        }
        return sum / 6;
    }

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
            int fuel = RocketKit.stepsAfter(0, FuelTrack.massToStep(crew.dry()), params.factoryNetwork.maxFuelTanks);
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
