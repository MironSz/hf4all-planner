package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.bot.goals.leaf.RefuelLeaf;
import com.hf4all.game.bot.goals.leaf.WriteOffLeaf;
import com.hf4all.game.engine.Actions;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;

/**
 * Bring the Crew home (WNIOSKI 5: never strand a Human), the goal {@code crew-home} ("home" is any of the player's Banks in the
 * sense of {@link StateOps#bankNode}: the anchored Home Bernal, else LEO): when the Crew's Rocket stands away from that node, the
 * distance is the one stored route there ({@link RocketKit#returnToBank}: the remembered rest of the flight first, LEO's fuel for
 * the last hop when it stands in LEO), {@code turns(back) + aquas(tanks + FINAO per Hazard)}, flown leg by leg by the flight leaf
 * (an intermediate stop only where the stored route goes on with the fuel aboard); with no such route a refuel where it stands
 * and the way home after it ({@code turns(1 + route)}), else the write-off; 0 at the Bank node. The goals that fly the Crew out (claims and glory, the first factory)
 * outweigh it while they still gain; once their target is done, this goal flies the Crew home. Importance:
 * {@code crewHome.priority}, 0 while the Crew has a target worth its round trip or carries a factory kit (a Crew turned back halfway
 * by this goal's own distance parked for 42 years, seed 19 P0 Y19-Y61).
 */
public final class CrewHomeGoal implements Goal {

    public static final String ID = "crew-home";

    private final BotParams params;
    private final Currency cur;
    private GoalContext ctx;

    public CrewHomeGoal(BotParams params) {
        this.params = params;
        this.cur = new Currency(params);
    }

    @Override public String id() { return ID; }

    /** The goal's factory (BOT-KONCEPCJA-3, layer 2, {@code crew-home[bank=any]}): one instance, the standing one in the goal list. */
    public static com.hf4all.game.bot.GoalFactory factory(BotParams params) {
        return new com.hf4all.game.bot.GoalFactory() {
            @Override public String name() { return ID; }
            @Override public int layer() { return CAPABILITY; }
            @Override public java.util.Set<String> boostsTo() { return java.util.Set.of(RefuelLeaf.NAME, FlightLeaf.NAME); }
            @Override public java.util.Map<String, String> identity(java.util.Map<String, String> p) { return java.util.Map.of(); }
            @Override public Goal create(java.util.Map<String, String> p) { return new CrewHomeGoal(params); }
        };
    }

    /** v2 adapter: layer 2 of the goal DAG (BOT-KONCEPCJA-3, section 8, fragment 1). */
    @Override public int layer() { return CAPABILITY; }

    @Override public void begin(GoalContext ctx) { this.ctx = ctx; }

    /** Active with the Crew in play, unless its Rocket is stuck or parked for a rescue: then {@link StuckShipGoal} owns it (one owner per cost). */
    @Override public boolean active(GameState g, int me) {
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        return loc != null && !RocketKit.inOutpost(loc) && !("rocket".equals(loc.key()) && StuckShipGoal.stuck(g, me, ctx, "rocket", params));
    }

    /** 0 while the Crew flies for a target or with a kit: the way home is in the price of that trip (one owner per cost). */
    @Override public double importance(GameState g, int me) { return busy(g, me) ? 0 : params.crewHome.priority; }

    /** The Crew has a target worth its round trip ({@link ClaimsGloryGoal#chasing}) or carries a factory kit. */
    private boolean busy(GameState g, int me) {
        if (FactoryNetworkGoal.kitWithCrew(g, me)) return true;
        if (ctx != null) for (Goal goal : ctx.goals()) if (goal instanceof ClaimsGloryGoal cg && cg.active(g, me) && cg.chasing(g, me)) return true;
        return false;
    }

    /** The Crew in its Rocket away from the Bank (null otherwise). */
    private RocketKit.Ship away(GameState g, int me) {
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        if (loc == null || !"rocket".equals(loc.key())) return null;
        Player p = g.players.get(me);
        if (StateOps.bankNode(p).equals(loc.node())) return null;
        return RocketKit.shipOf(g, me, "rocket", ctx);
    }

    @Override public double distance(GameState g, int me) { return raw(g, me) + Glitches.penalty(g, me, cur, params, "rocket"); }

    @Override public java.util.Set<String> boostsTo() { return java.util.Set.of(RefuelLeaf.NAME, FlightLeaf.NAME); }

    /**
     * The dependency on the Glitch repair for the stacks this goal relies on ({@link Glitches#boost}) and, with the Crew's Rocket
     * away, the asks: every refuel where it stands (each scored as the difference of the way home without and with its fuel), the
     * flight home. No write-off: a Rocket with no way home is stuck, and {@link StuckShipGoal} decides (fragment 9).
     */
    @Override public List<Boost> boosts(GameState g, int me, GoalContext c) {
        List<Boost> out = new ArrayList<>(Glitches.boost(g, me, this, params, "rocket"));
        if (g.current != me || g.move != null || g.pending != null) return out;
        RocketKit.Ship ship = away(g, me);
        if (ship == null) return out;
        out.add(Asks.refuel(this, params, "rocket", java.util.Map.of(), "refuel for the way home"));
        RoutePlan back = home(g, me, ship);
        if (back != null && !StateOps.hasMoved(g, "rocket"))
            out.add(Asks.flight(this, params, "rocket", StateOps.bankNode(g.players.get(me)), null, FlightLeaf.Plan.of(back, tanks(g, me, ship, back), null), "fly the Crew home from " + ship.node()));
        return out;
    }

    /** The distance without the Glitch penalty of the stacks the goal relies on ({@link Glitches}). */
    double raw(GameState g, int me) {
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        if (loc == null || StateOps.bankNode(g.players.get(me)).equals(loc.node())) return 0;
        Stack held = g.players.get(me).stacks.get(loc.key());
        if (BernalStack.isKey(loc.key()) && !BernalStack.isAnchored(held)) return 0; // riding in the Bernal Stack: the Home Bernal goal brings it home
        RocketKit.Ship ship = away(g, me);
        if (ship == null) return WriteOff.cost(g, me, loc.key(), cur, params);
        // The Crew alone with the fuel aboard: a kit that stays at a Factory is left behind (dropping cargo keeps the fuel steps, F2b).
        RocketKit.EngineInfo crewOnly = RocketKit.crewOnly(g, me, ctx);
        RoutePlan back = home(g, me, ship);
        if (back == null && crewOnly != null)
            back = home(g, me, new RocketKit.Ship("rocket", ship.node(), crewOnly.engine(), crewOnly.dry(), ship.fuelSteps(), ship.wetStep(), false));
        if (back == null) { // a refuel where it stands (an ISRU card on a watered Site, the Crew's own) first, then the way home
            RoutePlan after = afterRefuel(g, me, ship);
            if (after != null) return cur.turns(1 + after.turns) + cur.aquas(after.hazards * Actions.finaoCost(g, g.players.get(me)));
            return WriteOff.cost(g, me, "rocket", cur, params); // stranded: the price of giving the Rocket up (stuck-ship decides)
        }
        return cur.turns(back.turns) + cur.aquas(tanks(g, me, ship, back) + back.hazards * Actions.finaoCost(g, g.players.get(me)));
    }

    /**
     * The way home after the best refuel where the Rocket stands (the most FTs of the engine's refuel options, turned into Fuel), or
     * null without a refuel or a way home after it. Before fragment 9 a stranded Crew was priced {@code writeOff.strandedCrew} 6 and
     * outweighed any refuel; at 2.5 the refuel and the way home must be priced as such (7 P2 Y32-Y45 sat on Mars with its ISRU).
     */
    private RoutePlan afterRefuel(GameState g, int me, RocketKit.Ship ship) {
        if (g.current != me) return null;
        int fts = 0;
        for (com.hf4all.game.engine.Operations.RefuelOpt o : com.hf4all.game.engine.Operations.refuelOptions(g)) if ("rocket".equals(o.key)) fts = Math.max(fts, o.fts);
        if (fts <= 0) return null;
        com.hf4all.game.bot.Routes rt = RocketKit.routes(ctx, ship, ship.node(), RocketKit.stepsAfter(ship.fuelSteps(), ship.wetStep(), fts), g.cyclePos);
        return rt == null ? null : rt.best(StateOps.bankNode(g.players.get(me)));
    }

    /** The one stored route to the Bank node ({@link RocketKit#returnToBank}, tanks bought where the Rocket stands at a Bank). */
    private RoutePlan home(GameState g, int me, RocketKit.Ship ship) { return RocketKit.returnToBank(g, me, ctx, ship, params.claimsGlory.maxFuelTanks); }

    /** The tanks the route needs beyond the fuel aboard (bought where the Bank sells fuel, {@link RocketKit#sellsFuel}), 0 elsewhere. */
    private static int tanks(GameState g, int me, RocketKit.Ship ship, RoutePlan back) {
        return RocketKit.sellsFuel(g.players.get(me), ship.node()) && back.fuelSpent > ship.fuelSteps() ? RocketKit.tanksFor(ship.dry(), ship.wetMass(), back.fuelSpent) : 0;
    }

    @Override public String status(GameState g, int me) {
        double d = distance(g, me);
        return d > 0 ? String.format(java.util.Locale.ROOT, "the Crew is away (distance %.2f)", d) : null;
    }

}
