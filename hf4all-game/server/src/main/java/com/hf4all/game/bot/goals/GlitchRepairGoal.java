package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.FreeActions;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalId;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.Routes;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;

import java.util.ArrayList;
import java.util.List;

/**
 * Glitch repair (G7), a small goal that helps the others. A Glitch where a Human of ours stands is repaired at once as a free
 * action at the start of every Turn ({@link FreeActions#glitchRepairs}), so it costs nothing here (distance 0). A glitched stack
 * with no Human of ours on its Space needs the Crew: {@code turns(route Turns of the Crew's Rocket to that Space + 1) +
 * aquas(tanks)}, unreachable when the Crew cannot get there. Importance {@code glitchRepair.priority} plus the boosts of the goals
 * that rely on a glitched stack (weighted edges, {@link Glitches#boost}): the repair
 * trip is worth as much as the goals it unblocks.
 */
public final class GlitchRepairGoal implements Goal {

    public static final String ID = "glitch-repair";

    /** The Crew's flight to a glitched stack: the stack, its Space, the route and the tanks to load. */
    record Visit(String key, String node, RoutePlan plan, int tanks, RocketKit.Ship ship) {}

    private final BotParams params;
    /** The one stack of this instance, or null for every stack. */
    private final String stack;
    private final Currency cur;
    private GoalContext ctx;

    /** The standing instance: every glitched stack of ours. */
    public GlitchRepairGoal(BotParams params) { this(params, null); }

    /** The instance of one stack ({@code glitch-repair[stack=KEY]}), null for every stack. */
    public GlitchRepairGoal(BotParams params, String stack) {
        this.stack = stack;
        this.params = params;
        this.cur = new Currency(params);
    }

    @Override public String id() { return stack == null ? ID : GoalId.of(ID, params()).toString(); }
    @Override public String name() { return ID; }
    @Override public java.util.Map<String, String> params() { return stack == null ? java.util.Map.of() : java.util.Map.of("stack", stack); }

    /** The goal's factory (BOT-KONCEPCJA-3, layer 2): an instance per stack; the standing one in the goal list takes the boosts. */
    public static com.hf4all.game.bot.GoalFactory factory(BotParams params) {
        return new com.hf4all.game.bot.GoalFactory() {
            @Override public String name() { return ID; }
            @Override public int layer() { return CAPABILITY; }
            @Override public java.util.Set<String> boostsTo() { return java.util.Set.of(FlightLeaf.NAME); }
            @Override public Goal create(java.util.Map<String, String> p) { return new GlitchRepairGoal(params, p.get("stack")); }
        };
    }

    /** The glitched stacks this instance looks after. */
    private List<String> glitched(GameState g, int me) {
        List<String> all = FreeActions.glitched(g, me);
        return stack == null ? all : all.stream().filter(stack::equals).toList();
    }

    /** v2 adapter: layer 2 of the goal DAG (BOT-KONCEPCJA-3, section 8, fragment 1). */
    @Override public int layer() { return CAPABILITY; }

    @Override public void begin(GoalContext ctx) { this.ctx = ctx; }

    @Override public boolean active(GameState g, int me) { return !glitched(g, me).isEmpty(); }

    @Override public double importance(GameState g, int me) { return params.glitchRepair.priority; }

    @Override public double distance(GameState g, int me) {
        double d = 0;
        for (String key : glitched(g, me)) {
            if (!FreeActions.needsVisit(g, me, key)) continue; // repaired at once by the free action
            Visit v = visit(g, me, key);
            if (v == null) { d += WriteOff.cost(g, me, key, cur, params); continue; } // the Crew cannot get there: the stack is written off
            d += cur.turns(1 + RoutePrice.of(g, me, ctx, v.ship(), params).turns(v.plan()));
        }
        return d;
    }

    @Override public String status(GameState g, int me) {
        List<String> keys = FreeActions.glitched(g, me);
        return keys.isEmpty() ? null : "glitched " + keys + String.format(java.util.Locale.ROOT, " (distance %.2f)", distance(g, me));
    }

    /** The Crew's Rocket to the glitched stack's Space (with the tanks the Bank can load), or null. */
    Visit visit(GameState g, int me, String key) {
        Player p = g.players.get(me);
        String node = StateOps.stackNode(p, key);
        RocketKit.Ship ship = RocketKit.crewShip(g, me, ctx);
        if (ship == null || node == null) return null;
        int fuel = ship.atBank() ? RocketKit.stepsAfter(ship.fuelSteps(), ship.wetStep(), params.factoryNetwork.maxFuelTanks) : ship.fuelSteps();
        Routes rt = RocketKit.routes(ctx, ship, ship.node(), fuel, g.cyclePos);
        RoutePlan plan = rt == null ? null : RoutePrice.of(g, me, ctx, ship, params).best(rt, node);
        if (plan == null) return null;
        int tanks = ship.atBank() && plan.fuelSpent > ship.fuelSteps() ? RocketKit.tanksFor(ship.dry(), ship.wetMass(), plan.fuelSpent) : 0;
        return new Visit(key, node, plan, tanks, ship);
    }

    @Override public java.util.Set<String> boostsTo() { return java.util.Set.of(FlightLeaf.NAME); }

    /**
     * The Crew's flight toward each glitched stack with no Human there, when the Crew is free (at the Bank): it boards the Rocket
     * and the tanks are loaded first; the repair on arrival is the free action.
     */
    @Override public List<com.hf4all.game.bot.Boost> boosts(GameState g, int me, GoalContext c) {
        List<com.hf4all.game.bot.Boost> out = new ArrayList<>();
        if (g.current != me || g.move != null || g.pending != null) return out;
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        Player p = g.players.get(me);
        if (loc == null || !StateOps.bankNode(p).equals(loc.node()) || StateOps.hasMoved(g, "rocket")) return out;
        java.util.function.Predicate<com.hf4all.game.model.CardInst> board = "rocket".equals(loc.key()) ? null : RocketKit.crewKit(g, me, ctx);
        for (String key : glitched(g, me)) {
            if (!FreeActions.needsVisit(g, me, key)) continue;
            Visit v = visit(g, me, key);
            if (v == null) continue;
            out.add(Asks.flight(this, params, "rocket", v.node(), null, FlightLeaf.Plan.of(v.plan(), v.tanks(), board), "fly the Crew to the glitched " + key + " at " + v.node()));
            if (out.size() >= params.goals.maxProposals) break;
        }
        return out;
    }
}
