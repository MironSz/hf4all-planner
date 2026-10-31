package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.FreeActions;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.Routes;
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
 * that rely on a glitched stack (each its own importance x {@code glitch.dependencyFactor}, {@link Glitches#boost}): the repair
 * trip is worth as much as the goals it unblocks.
 */
public final class GlitchRepairGoal implements Goal {

    public static final String ID = "glitch-repair";

    /** The Crew's flight to a glitched stack: the stack, its Space, the route and the tanks to load. */
    record Visit(String key, String node, RoutePlan plan, int tanks, RocketKit.Ship ship) {}

    private final BotParams params;
    private final Currency cur;
    private GoalContext ctx;

    public GlitchRepairGoal(BotParams params) {
        this.params = params;
        this.cur = new Currency(params);
    }

    @Override public String id() { return ID; }

    /** v2 adapter: layer 2 of the goal DAG (BOT-KONCEPCJA-3, section 8, fragment 1). */
    @Override public int layer() { return CAPABILITY; }

    @Override public void begin(GoalContext ctx) { this.ctx = ctx; }

    @Override public boolean active(GameState g, int me) { return !FreeActions.glitched(g, me).isEmpty(); }

    @Override public double importance(GameState g, int me) { return params.glitchRepair.priority; }

    @Override public double distance(GameState g, int me) {
        double d = 0;
        for (String key : FreeActions.glitched(g, me)) {
            if (!FreeActions.needsVisit(g, me, key)) continue; // repaired at once by the free action
            Visit v = visit(g, me, key);
            if (v == null) { d += WriteOff.cost(g, me, key, cur, params); continue; } // the Crew cannot get there: the stack is written off
            d += cur.turns(v.plan().turns + 1) + cur.aquas(v.tanks());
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
        int fuel = ship.atBank() ? RocketKit.stepsAfter(ship.fuelSteps(), ship.wetStep(), params.claimsGlory.maxFuelTanks) : ship.fuelSteps();
        Routes rt = RocketKit.routes(ctx, ship, ship.node(), fuel, g.cyclePos);
        RoutePlan plan = rt == null ? null : rt.best(node);
        if (plan == null) return null;
        int tanks = ship.atBank() && plan.fuelSpent > ship.fuelSteps() ? RocketKit.tanksFor(ship.dry(), ship.wetMass(), plan.fuelSpent) : 0;
        return new Visit(key, node, plan, tanks, ship);
    }

    /** The Crew's flight toward a glitched stack with no Human there, when the Crew is free (at the Bank). */
    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        if (g.current != me || g.move != null || g.pending != null) return out;
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        Player p = g.players.get(me);
        if (loc == null || !StateOps.bankNode(p).equals(loc.node()) || (StateOps.hasMoved(g, "rocket"))) return out;
        for (String key : FreeActions.glitched(g, me)) {
            if (!FreeActions.needsVisit(g, me, key)) continue;
            Visit v = visit(g, me, key);
            if (v == null) continue;
            String from = loc.node();
            out.add(new MacroAction("fly the Crew to the glitched " + key + " at " + v.node(), this, ops -> {
                boolean did = false;
                StateOps.CrewLoc l = RocketKit.crew(ops.state(), me);
                if (l == null) return false;
                if (!"rocket".equals(l.key())) {
                    if (!RocketKit.assemble(ops, c -> false)) return false;
                    did = true;
                }
                Visit now = visit(ops.state(), me, key);
                if (now == null) return did;
                RocketKit.Ship ship = RocketKit.shipOf(ops.state(), me, "rocket", this.ctx);
                if (ship == null) return did;
                Player pp = ops.state().players.get(me);
                if (now.tanks() > 0 && ship.atBank()) {
                    if (pp.aquas - params.economy.reserveAquas < now.tanks() || !RocketKit.loadFuel(ops, "rocket", now.tanks())) return did;
                    did = true;
                }
                if (RocketKit.flyTo(ops, this.ctx == null ? null : this.ctx.log(), "rocket", now.plan(), ship.engine()) != com.hf4all.game.bot.Flight.Outcome.NOT_STARTED) did = true;
                FreeActions.glitchRepairs(ops);
                return did;
            }, (gg, pi) -> {
                StateOps.CrewLoc l = RocketKit.crew(gg, pi);
                return l == null || !l.node().equals(from) ? "the Crew is not at " + from : null;
            }, null));
            if (out.size() >= ctx.maxProposals()) break;
        }
        return out;
    }
}
