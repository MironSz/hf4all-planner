package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.DecisionLog;
import com.hf4all.game.bot.Engines;
import com.hf4all.game.bot.Flight;
import com.hf4all.game.bot.GameOps;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.RoutePlanner;
import com.hf4all.game.bot.Routes;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Actions;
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
import java.util.function.Predicate;

/**
 * The Crew's Rocket for the goals that fly it: assembling it at the Bank, its engines (also of a hypothetical Rocket), route
 * searches memoised in {@link GoalContext#memo()}, fuel, flying a leg and the way home. Static helpers: the state lives in
 * the game and the memo.
 */
public final class RocketKit {

    private RocketKit() {}

    /** A craft as the route search sees it: where, the best engine, Dry Mass, fuel steps aboard, the Wet Mass chit's step. */
    public record Ship(String key, String node, Engines.Handle engine, int dry, int fuelSteps, int wetStep, boolean atBank) {
        public int wetMass() { return FuelTrack.stepToPos(wetStep).mass(); }
    }

    /** The best thrust option of a Rocket: its engine, net thrust, fuel per Burn and Dry Mass. */
    public record EngineInfo(Engines.Handle engine, int net, double fuelPerBurn, int dry) {}

    /* ---------------------------------------------------------------- the Rocket at the Bank */

    /** The Crew card of the player wherever it is in their stacks, or null. */
    public static CardInst crewCard(Player p) {
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null) continue;
            for (CardInst c : s.cards) if (c.crew != null && c.crew.equals(p.crew)) return c;
        }
        return null;
    }

    /** Is the Crew in one of the player's own stacks (not lost, not aboard a rival's craft)? */
    public static StateOps.CrewLoc crew(GameState g, int me) {
        StateOps.CrewLoc loc = StateOps.crewLocation(g, g.players.get(me));
        return loc != null && loc.pi() == me ? loc : null;
    }

    /**
     * The Crew and the cards {@code want} accepts, from the stacks at the Crew's Space into the Rocket there (created when
     * missing; the Rocket may already stand there). False when nothing moved or the Rocket stands elsewhere.
     */
    public static boolean assemble(GameOps ops, Predicate<CardInst> want) {
        GameState g = ops.state();
        int me = ops.me();
        StateOps.CrewLoc loc = crew(g, me);
        if (loc == null) return false;
        Player p = g.players.get(me);
        if (p.stacks.rocket != null && !p.stacks.rocket.node.equals(loc.node())) return false;
        boolean did = false;
        for (String from : StateOps.STACKS) {
            if (from.equals("rocket")) continue;
            Player np = ops.state().players.get(me);
            Stack s = np.stacks.get(from);
            if (s == null || !loc.node().equals(StateOps.stackNode(np, from))) continue;
            if (BernalStack.isKey(from) && !BernalStack.isAnchored(s) && !from.equals(loc.key())) continue;
            List<Integer> idxs = new ArrayList<>();
            for (int i = 0; i < s.cards.size(); i++) {
                CardInst c = s.cards.get(i);
                boolean crewCard = c.crew != null && c.crew.equals(np.crew);
                if (crewCard || (c.crew == null && !BernalStack.isBernalCard(c) && want.test(c))) idxs.add(i);
            }
            if (idxs.isEmpty()) continue;
            if (ops.exec(Cmd.of("actions.transfer", from, "rocket", idxs, 0, 0).labeled("assemble the Rocket: " + from + " -> rocket"))) did = true;
        }
        return did;
    }

    /* ---------------------------------------------------------------- engines */

    /** The best engine (net thrust) of stack {@code key}, read on a copy where we are current with some fuel aboard (memoised). */
    public static Engines.Handle bestEngine(GameState g, int me, String key, GoalContext ctx) {
        Stack s = g.players.get(me).stacks.get(key);
        if (s == null) return null;
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        Object mk = List.of("rocketEngine", me, key, Json.write(s), g.cyclePos);
        if (m != null && m.containsKey(mk)) return (Engines.Handle) m.get(mk);
        GameState c = Sim.asCurrent(g, me);
        Stack cs = c.players.get(me).stacks.get(key);
        withFuel(c.players.get(me), key, cs);
        Engines.Handle best = null;
        for (Engines.Handle h : Engines.of(c, key)) {
            // A Bernal Stack flies on the Bernal card's triangle (the dirt rocket), never on a Crew riding along.
            if (BernalStack.isKey(key) && (h.idx() >= cs.cards.size() || !BernalStack.isBernalCard(cs.cards.get(h.idx())))) continue;
            if (best == null || h.net() > best.net()) best = h;
        }
        if (m != null) m.put(mk, best);
        return best;
    }

    private static void withFuel(Player p, String key, Stack s) {
        if (FuelTrack.fuelSteps(s.fuel) > 0) return; // an empty tank hides the engine: one tank shows it
        if (s.fuel == null) s.fuel = FuelTrack.create(Math.max(1, StateOps.cargoMass(p, key)));
        FuelTrack.addFuel(s.fuel, 1, BernalStack.isKey(key) ? "dirt" : "water");
    }

    /**
     * Every thrust option of a hypothetical Rocket at the Bank: the Crew and {@code cards} (copies; Hand cards as their
     * White-Side), on a copy of the game with one tank aboard. Empty when nothing flies.
     */
    public static List<EngineInfo> enginesOf(GameState g, int me, List<CardInst> cards) {
        GameState c = Sim.asCurrent(g, me);
        Player p = c.players.get(me);
        CardInst crew = crewCard(p);
        List<EngineInfo> out = new ArrayList<>();
        if (crew == null) return out;
        Stack r = Stack.at(StateOps.bankNode(p));
        r.cards.add(Json.read(Json.write(crew), CardInst.class));
        for (CardInst x : cards) r.cards.add(Json.read(Json.write(x), CardInst.class));
        p.stacks.rocket = r;
        if (StateOps.cargoMass(p, "rocket") >= FuelTrack.MAX_MASS) return out; // no room on the Fuel Strip for the kit and a tank (F2a, F3a): nothing flies
        StateOps.syncRocketDry(p);
        withFuel(p, "rocket", r);
        int dry = r.fuel.dry;
        for (Engines.Handle h : Engines.of(c, "rocket")) out.add(new EngineInfo(h, h.net(), h.fuelCons(), dry));
        return out;
    }

    /** The Crew's Rocket with nothing else aboard (memoised per plan): its best engine and Dry Mass, or null. */
    public static EngineInfo crewOnly(GameState g, int me, GoalContext ctx) {
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        Object mk = List.of("crewOnly", me, String.valueOf(crewCard(g.players.get(me)) == null ? null : crewCard(g.players.get(me)).id));
        if (m != null && m.containsKey(mk)) return (EngineInfo) m.get(mk);
        EngineInfo e = bestEngineOf(g, me, List.of());
        if (m != null) m.put(mk, e);
        return e;
    }

    /** The best thrust option (highest net thrust) of the hypothetical Rocket, or null. */
    public static EngineInfo bestEngineOf(GameState g, int me, List<CardInst> cards) {
        EngineInfo best = null;
        for (EngineInfo e : enginesOf(g, me, cards)) if (best == null || e.net() > best.net()) best = e;
        return best;
    }

    /* ---------------------------------------------------------------- the Crew's craft and routes */

    /**
     * The craft the Crew would fly: the Rocket with the Crew aboard, or at the Bank the Rocket the Crew and the Rocket's
     * cards there would make (synthesized on a copy). Null when the Crew is lost, away without the Rocket, or nothing flies.
     */
    public static Ship crewShip(GameState g, int me, GoalContext ctx) {
        Map<Object, Object> memo = ctx == null ? null : ctx.memo();
        Object sk = memo == null ? null : List.of("crewShipOf", stateKey(g, me));
        if (memo != null && memo.containsKey(sk)) return (Ship) memo.get(sk);
        Ship s = crewShipNow(g, me, ctx);
        if (memo != null) memo.put(sk, s);
        return s;
    }

    /**
     * A cheap identity of the player's position for the per-plan memo: the year, the Turn, the player's stacks (hash of their
     * JSON), Aquas, the Operation and the move. The goals ask for the same ship many times per planner decision.
     */
    public static Object stateKey(GameState g, int me) {
        Player p = g.players.get(me);
        return List.of(g.year, g.turnNo, me, Json.write(p.stacks).hashCode(), p.aquas, String.valueOf(g.turn == null ? null : g.turn.op), g.move == null);
    }

    private static Ship crewShipNow(GameState g, int me, GoalContext ctx) {
        StateOps.CrewLoc loc = crew(g, me);
        if (loc == null) return null;
        Player p = g.players.get(me);
        if ("rocket".equals(loc.key())) return shipOf(g, me, "rocket", ctx);
        if (!StateOps.bankNode(p).equals(loc.node())) return null;
        List<CardInst> extra = new ArrayList<>();
        int fuel = 0;
        if (p.stacks.rocket != null) {
            if (!p.stacks.rocket.node.equals(loc.node())) return null;
            for (CardInst c : p.stacks.rocket.cards) if (c.crew == null) extra.add(c);
            fuel = FuelTrack.fuelSteps(p.stacks.rocket.fuel);
        }
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        Object mk = List.of("crewShip", me, loc.node(), Json.write(extra), g.cyclePos);
        EngineInfo e;
        if (m != null && m.containsKey(mk)) e = (EngineInfo) m.get(mk);
        else {
            e = bestEngineOf(g, me, extra);
            if (m != null) m.put(mk, e);
        }
        if (e == null) return null;
        // A Cargo transfer moves both markers (F2b): the fuel steps stay, the Wet Mass chit stands that many steps above the new Dry Mass.
        return new Ship(null, loc.node(), e.engine(), e.dry(), fuel, FuelTrack.massToStep(e.dry()) + fuel, true);
    }

    private static boolean bankNode(Player p, String node) { return StateOps.bankNode(p).equals(node); }

    /** Routes of {@code ship} with {@code fuelSteps} aboard from {@code node} at Sunspot position {@code cyclePos} (memoised; null without a planner). */
    public static Routes routes(GoalContext ctx, Ship ship, String node, int fuelSteps, int cyclePos) {
        RoutePlanner planner = ctx == null ? null : ctx.routes();
        if (planner == null || fuelSteps <= 0) return null;
        return ctx.routes(new RoutePlanner.Query(node, List.of(ship.engine().spec()), ship.dry(), fuelSteps, cyclePos % 12));
    }

    /** The routes of the stack {@code key} from where it stands, with {@code fuelStepsAssumed} aboard (memoised). */
    public static Routes routes(GameState g, int me, GoalContext ctx, String key, int fuelStepsAssumed) {
        Ship s = shipOf(g, me, key, ctx);
        return s == null ? null : routes(ctx, s, s.node(), fuelStepsAssumed, g.cyclePos);
    }

    /** Stack {@code key} as a {@link Ship}, or null when it does not fly. */
    public static Ship shipOf(GameState g, int me, String key, GoalContext ctx) {
        Map<Object, Object> memo = ctx == null ? null : ctx.memo();
        Object sk = memo == null ? null : List.of("shipOf", key, stateKey(g, me));
        if (memo != null && memo.containsKey(sk)) return (Ship) memo.get(sk);
        Ship s = shipOfNow(g, me, key, ctx);
        if (memo != null) memo.put(sk, s);
        return s;
    }

    private static Ship shipOfNow(GameState g, int me, String key, GoalContext ctx) {
        Player p = g.players.get(me);
        Stack s = p.stacks.get(key);
        if (s == null) return null;
        Engines.Handle e = bestEngine(g, me, key, ctx);
        if (e == null) return null;
        int dry = s.fuel != null ? s.fuel.dry : Math.max(1, StateOps.cargoMass(p, key));
        return new Ship(key, s.node, e, dry, FuelTrack.fuelSteps(s.fuel), s.fuel != null ? s.fuel.wet : FuelTrack.massToStep(dry), bankNode(p, s.node));
    }

    /* ---------------------------------------------------------------- fuel */

    /** Tanks to load so a craft of {@code dry} with its Wet Mass chit at mass {@code wetMassNow} holds {@code stepsNeeded} fuel steps (0 when it does). */
    public static int tanksFor(int dry, int wetMassNow, int stepsNeeded) {
        if (stepsNeeded <= 0) return 0;
        Integer wet = FuelTrack.requiredWet(dry, stepsNeeded);
        if (wet == null) return Integer.MAX_VALUE;
        return Math.max(0, wet - wetMassNow);
    }

    /** Fuel steps after loading {@code tanks} onto a craft whose Wet Mass chit stands at step {@code wetStep}. */
    public static int stepsAfter(int fuelSteps, int wetStep, int tanks) {
        int mass = FuelTrack.stepToPos(wetStep).mass();
        return fuelSteps + (FuelTrack.massToStep(Math.min(FuelTrack.MAX_MASS, mass + tanks)) - wetStep);
    }

    /** Load {@code tanks} of water from the Bank into the Rocket standing at the Bank; true when done or nothing to load. */
    public static boolean loadFuel(GameOps ops, String key, int tanks) {
        if (tanks <= 0) return true;
        return ops.exec(Cmd.of("actions.loadFuel", "leo", tanks, "water", key).labeled("fuel: " + tanks + " tanks"));
    }

    /* ---------------------------------------------------------------- flight */

    /**
     * Fly the next leg of {@code plan} with the Rocket (FINAO on every Hazard, see {@link Flight}). The plan must start where
     * the Rocket stands. Returns the outcome.
     */
    /**
     * The Rocket's refuels where it stands (our Factory, an ISRU card on a watered Site), one macro-action per option: the refuel
     * puts FTs into the stack as cargo (I5b), so the same macro-action turns them into Fuel (G2a). The planner scores each by the
     * difference of the goals' distances without and with that fuel (the route search sees the new Fuel).
     */
    public static List<com.hf4all.game.bot.MacroAction> refuels(com.hf4all.game.bot.Goal source, GameState g, int me) {
        List<com.hf4all.game.bot.MacroAction> out = new ArrayList<>();
        if (g.turn.op != null || g.current != me || g.move != null || g.pending != null) return out;
        Stack r = g.players.get(me).stacks.rocket;
        if (r == null) return out;
        List<com.hf4all.game.engine.Operations.RefuelOpt> opts = com.hf4all.game.engine.Operations.refuelOptions(g);
        for (int i = 0; i < opts.size(); i++) {
            com.hf4all.game.engine.Operations.RefuelOpt o = opts.get(i);
            if (!"rocket".equals(o.key)) continue;
            int idx = i;
            boolean iso = "isotope".equals(o.grade);
            out.add(new com.hf4all.game.bot.MacroAction("refuel the Rocket at " + r.node + " (" + o.kind + ")", source, ops -> {
                if (!ops.exec(com.hf4all.game.bot.Cmd.of("ops.refuel", idx, "rocket", false, null).labeled("refuel the Rocket (" + o.kind + ")"))) return false;
                Stack s = ops.state().players.get(me).stacks.rocket;
                int n = s == null ? 0 : (iso ? s.isoFtsOr0() : s.ftsOr0());
                if (n > 0) ops.exec(com.hf4all.game.bot.Cmd.of("actions.ftToFuel", n, iso ? "isotope" : "water", "rocket").labeled("the FTs become the Rocket's Fuel"));
                return true;
            }, null, null));
        }
        return out;
    }

    /** {@link #flyTo(GameOps, DecisionLog, String, RoutePlan, Engines.Handle)}, remembering the rest of the route ({@link GoalContext#remember}). */
    public static Flight.Outcome flyTo(GameOps ops, GoalContext ctx, String key, RoutePlan plan, Engines.Handle engine) {
        Stack before = ops.state().players.get(ops.me()).stacks.get(key);
        String from = before == null ? null : before.node;
        int fuelBefore = before == null ? 0 : FuelTrack.fuelSteps(before.fuel);
        Flight.Outcome o = flyTo(ops, ctx == null ? null : ctx.log(), key, plan, engine);
        if (ctx != null && o == Flight.Outcome.NOT_STARTED && from != null) ctx.forget(key, from, fuelBefore); // re-search next time
        if (ctx != null && o == Flight.Outcome.FLOWN) {
            Stack s = ops.state().players.get(ops.me()).stacks.get(key);
            if (s != null) ctx.remember(key, s.node, FuelTrack.fuelSteps(s.fuel), ops.state().cyclePos, plan.rest());
        }
        return o;
    }

    public static Flight.Outcome flyTo(GameOps ops, DecisionLog log, String key, RoutePlan plan, Engines.Handle engine) {
        if (plan == null || plan.movingLegs().isEmpty()) return Flight.Outcome.NOT_STARTED;
        RoutePlan.Leg leg = plan.movingLegs().get(0);
        GameState g = ops.state();
        Player p = g.players.get(ops.me());
        if (leg.hazards() * Actions.finaoCost(g, p) > Actions.finaoPurse(g, p)) {
            if (log != null && g.sim == null) log.note(g, ops.me(), "FINAO for the leg " + leg.from() + " -> " + leg.to() + " is not in the purse");
            return Flight.Outcome.NOT_STARTED;
        }
        return Flight.fly(ops, log, key, leg, engine.uid());
    }

    /** A {@link MacroAction.Validity} for a leg: the stack stands at {@code from}, has not moved, and still has the engine card. */
    public static MacroAction.Validity legValidity(String key, String from, Integer engineUid) {
        return (g, me) -> {
            Stack s = g.players.get(me).stacks.get(key);
            if (s == null || !from.equals(s.node)) return "the " + key + " is not at " + from;
            if (StateOps.hasMoved(g, key)) return "the " + key + " moved this Turn";
            if (engineUid != null && Engines.indexOf(s, engineUid) < 0) return "the engine card left the " + key;
            return null;
        };
    }

    /** The fastest safe way back to the Bank (or LEO) for {@code ship} with the fuel aboard, or null. */
    /**
     * Can the Crew collect a kit boosted now (to LEO or the Home Bernal): it stands at a Bank or its ship has a way back to one.
     * A kit written off while the Crew is stranded is not boosted again (11 P2 Y70).
     */
    public static boolean crewCanCollect(GameState g, int me, GoalContext ctx) {
        StateOps.CrewLoc loc = crew(g, me);
        if (loc == null) return false;
        if (StateOps.atBank(g.players.get(me), loc.node())) return true;
        Ship ship = crewShip(g, me, ctx);
        return ship != null && returnHome(g, me, ctx, ship) != null;
    }

    public static RoutePlan returnHome(GameState g, int me, GoalContext ctx, Ship ship) {
        Player p = g.players.get(me);
        List<String> banks = List.of(StateOps.bankNode(p), GameData.get().map.leo);
        if (ctx != null) for (String node : banks) { // the route the flight home was chosen on, continued
            RoutePlan m = ctx.remembered(ship.key(), ship.node(), ship.fuelSteps(), g.cyclePos, node);
            if (m != null) return m;
        }
        Routes rt = routes(ctx, ship, ship.node(), ship.fuelSteps(), g.cyclePos);
        if (rt == null) return null;
        RoutePlan back = null;
        for (String node : banks) {
            RoutePlan r = rt.best(node);
            if (r != null && (back == null || Routes.SAFEST_FASTEST.compare(r, back) < 0)) back = r;
        }
        if (back == null || back.movingLegs().size() <= 1) return back;
        // A one-leg route home, when there is one no riskier: no stop from which nothing continues (7 P0 Y71: 482 -> 80 in one Burn).
        RoutePlan one = null;
        for (String node : banks) for (RoutePlan r : rt.all(node)) {
            if (r.movingLegs().size() != 1 || r.hazards > back.hazards || r.worstBelt > back.worstBelt) continue;
            if (one == null || Routes.SAFEST_FASTEST.compare(r, one) < 0) one = r;
        }
        return one != null ? one : back;
    }
}
