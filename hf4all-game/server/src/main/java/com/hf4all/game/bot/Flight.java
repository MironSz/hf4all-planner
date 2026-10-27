package com.hf4all.game.bot;

import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Movement;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.Map;

/**
 * Flies one leg of a {@link RoutePlan} in the game: jettison and afterburn as planned, then every Space of the leg with
 * FINAO on each Hazard, and the end of the move. Each step is checked against the engine's move options before it is
 * sent; a step the game refuses ends the leg where the craft is (the project re-plans from there next Turn).
 */
final class Flight {

    private Flight() {}

    enum Outcome { FLOWN, STOPPED_EARLY, NOT_STARTED, LOST }

    /**
     * Fly {@code leg} with the stack {@code key} of the current player using the engine card {@code engineUid}.
     * Returns where it ended; {@link Outcome#LOST} when the stack is gone.
     */
    static Outcome fly(Bot.Ctx ctx, String key, RoutePlan.Leg leg, Integer engineUid) {
        GameState g = ctx.g();
        Player p = g.players.get(ctx.pi);
        Stack s = p.stacks.get(key);
        if (s == null || !leg.from().equals(s.node)) return Outcome.NOT_STARTED;
        int idx = Engines.indexOf(s, engineUid);
        if (idx < 0) return Outcome.NOT_STARTED;
        if (leg.jettison() > 0 && s.fuel != null) {
            int have = FuelTrack.fuelSteps(s.fuel);
            int target = leg.fuelAfter(); // the plan's fuel after the Turn is what matters; jettison only the surplus above the plan's start
            int planned = Math.max(0, have - leg.jettison());
            if (planned < have && planned >= target) ctx.exec(Cmd.of("actions.jettisonFuel", have - planned, key).labeled("jettison to a lighter weight class"));
        }
        Cmd start = key.equals("rocket") ? Cmd.of("movement.start", idx, leg.afterburn(), Map.of()) : Cmd.of("movement.start", idx, leg.afterburn(), Map.of(), key);
        if (!ctx.exec(start.labeled("leg " + leg.turn() + " " + String.join(" ", leg.steps())))) return Outcome.NOT_STARTED;
        boolean all = true;
        for (String to : leg.steps()) {
            g = ctx.g();
            if (g.move == null) { all = false; break; } // landed, or the craft is gone
            Movement.MoveOption opt = null;
            for (Movement.MoveOption o : Movement.options(g)) if (o.to.equals(to)) { opt = o; break; }
            if (opt == null || !opt.legal) {
                ctx.log.note(g, ctx.pi, "step to " + to + " is not legal now" + (opt != null ? ": " + opt.reason : "") + " - the leg ends here");
                all = false;
                break;
            }
            boolean finao = opt.hazard != null || Boolean.TRUE.equals(opt.hazardRoll);
            Cmd step = Cmd.of("movement.step", to, finao ? Map.of("finao", true) : Map.of());
            if (!ctx.exec(step)) { all = false; break; }
        }
        g = ctx.g();
        p = g.players.get(ctx.pi);
        if (p.stacks.get(key) == null) return Outcome.LOST;
        if (g.move != null) {
            if (g.move.path.size() == 1) ctx.exec(Cmd.of("movement.cancel").labeled("nothing flown"));
            else if (Movement.canEnd(g).ok) ctx.exec(Cmd.of("movement.end"));
            else { // on a lander burn: the only legal way out is onward; take the first legal step that can stop
                for (Movement.MoveOption o : Movement.options(g)) {
                    if (!o.legal || Boolean.TRUE.equals(o.cantStop)) continue;
                    boolean finao = o.hazard != null || Boolean.TRUE.equals(o.hazardRoll);
                    if (ctx.exec(Cmd.of("movement.step", o.to, finao ? Map.of("finao", true) : Map.of()).labeled("leave the lander burn"))) break;
                }
                if (ctx.g().move != null && Movement.canEnd(ctx.g()).ok) ctx.exec(Cmd.of("movement.end"));
            }
        }
        g = ctx.g();
        p = g.players.get(ctx.pi);
        if (p.stacks.get(key) == null) return Outcome.LOST;
        return all && leg.to().equals(p.stacks.get(key).node) ? Outcome.FLOWN : Outcome.STOPPED_EARLY;
    }
}
