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
 * (an intermediate stop only where the stored route goes on with the fuel aboard); with no such route the write-off; 0 at the
 * Bank node. The goals that fly the Crew out (claims and glory, the first factory)
 * outweigh it while they still gain; once their target is done, this goal flies the Crew home. Importance:
 * {@code crewHome.priority}.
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
            @Override public java.util.Set<String> boostsTo() { return java.util.Set.of(RefuelLeaf.NAME, WriteOffLeaf.NAME, FlightLeaf.NAME); }
            @Override public java.util.Map<String, String> identity(java.util.Map<String, String> p) { return java.util.Map.of(); }
            @Override public Goal create(java.util.Map<String, String> p) { return new CrewHomeGoal(params); }
        };
    }

    /** v2 adapter: layer 2 of the goal DAG (BOT-KONCEPCJA-3, section 8, fragment 1). */
    @Override public int layer() { return CAPABILITY; }

    @Override public void begin(GoalContext ctx) { this.ctx = ctx; }

    @Override public boolean active(GameState g, int me) { return RocketKit.crew(g, me) != null; }

    @Override public double importance(GameState g, int me) { return params.crewHome.priority; }

    /** The Crew in its Rocket away from the Bank (null otherwise). */
    private RocketKit.Ship away(GameState g, int me) {
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        if (loc == null || !"rocket".equals(loc.key())) return null;
        Player p = g.players.get(me);
        if (StateOps.bankNode(p).equals(loc.node())) return null;
        return RocketKit.shipOf(g, me, "rocket", ctx);
    }

    @Override public double distance(GameState g, int me) { return raw(g, me) + Glitches.penalty(g, me, cur, params, "rocket"); }

    @Override public java.util.Set<String> boostsTo() { return java.util.Set.of(RefuelLeaf.NAME, WriteOffLeaf.NAME, FlightLeaf.NAME); }

    /**
     * The dependency on the Glitch repair for the stacks this goal relies on ({@link Glitches#boost}) and, with the Crew's Rocket
     * away, the asks: every refuel where it stands (each scored as the difference of the way home without and with its fuel),
     * the write-off when no way home is left, the Crew's write-off when the goal is stuck (the way home it sees is no usable
     * one), the flight home.
     */
    @Override public List<Boost> boosts(GameState g, int me, GoalContext c) {
        List<Boost> out = new ArrayList<>(Glitches.boost(g, me, this, params, "rocket"));
        if (g.current != me || g.move != null || g.pending != null) return out;
        RocketKit.Ship ship = away(g, me);
        if (ship == null) return out;
        out.add(Asks.refuel(this, params, "rocket", java.util.Map.of(), "refuel for the way home"));
        RoutePlan back = home(g, me, ship);
        if (back == null) out.add(Asks.writeOff(this, params, "rocket", true, "no way home"));
        if (ctx != null && ctx.stuck(ID)) out.add(Asks.writeOffCrew(this, params, "crew-home stuck"));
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
        if (back == null) return WriteOff.cost(g, me, "rocket", cur, params); // stranded: the price of giving the Rocket up
        return cur.turns(back.turns) + cur.aquas(tanks(g, me, ship, back) + back.hazards * Actions.finaoCost(g, g.players.get(me)));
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
