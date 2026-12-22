package com.hf4all.game.bot;

import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Movement;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.Map;

/**
 * Flies one leg of a {@link RoutePlan} in the game or a simulation ({@link GameOps}): jettison and afterburn as planned, then every Space of the leg with
 * FINAO on each Hazard, and the end of the move. Each step is checked against the engine's move options before it is
 * sent; a step the game refuses ends the leg where the craft is (the project re-plans from there next Turn).
 */
public final class Flight {

    private Flight() {}

    public enum Outcome { FLOWN, STOPPED_EARLY, NOT_STARTED, LOST }

    /**
     * Change 275 (sim-vs-real-10, SVR-04): the Rocket's engine {@code idx} burns no fuel on this leg (the engine's reading: no fuel per Burn,
     * no afterburn fuel), so the grade in the tank does not matter (the grade check is only for a Burn that costs fuel) and the fuel pump is
     * not run: pumping the water into FTs for a GW (change 153) put its mass into the Dry Mass, left nothing for the route's jettison
     * to shed, and the stack stayed in its weight class. Seed 59807 g76 (bot-loop 78db495) P0 Y68-Y84: the Crew's Rocket at Hohmann #360 with
     * the Levitated Dipole 6Li-H Fusion (base 2, no fuel) planned home with one water step jettisoned (Tug to Transport, net 1); the
     * pump made the 6 water steps 6 FTs, net 0, "coasting: no Burns or Pivots allowed (H2b)", and the Rocket drifted between #360 and
     * #371 for 16 years.
     */
    static boolean burnsNothing(GameState g, int idx, boolean afterburn) {
        for (Movement.Plan pl : Movement.thrustOptions(g, null))
            if (pl.idx == idx) return pl.fuelCons <= 0 && (!afterburn || pl.abSteps <= 0);
        return false;
    }

    /** The stage-1 entry: the project context as a {@link GameOps}. */
    static Outcome fly(Bot.Ctx ctx, String key, RoutePlan.Leg leg, Integer engineUid) {
        GameOps ops = new GameOps() {
            @Override public GameState state() { return ctx.g(); }
            @Override public int me() { return ctx.pi; }
            @Override public boolean exec(Cmd c) { return ctx.exec(c); }
            @Override public String lastRefusal() { return null; }
        };
        return fly(ops, ctx.log, key, leg, engineUid);
    }

    /**
     * Fly {@code leg} with the stack {@code key} of the seat {@code ops.me()} using the engine card {@code engineUid}, on the
     * real game or a simulation alike. Returns where it ended; {@link Outcome#LOST} when the stack is gone. {@code log} may be null.
     */
    public static Outcome fly(GameOps ctx, DecisionLog log, String key, RoutePlan.Leg leg, Integer engineUid) {
        GameState g = ctx.state();
        Player p = g.players.get(ctx.me());
        Stack s = p.stacks.get(key);
        if (s == null || !leg.from().equals(s.node)) { ctx.refuse("the " + key + " stands at " + (s == null ? "none" : s.node) + ", the leg starts at " + leg.from()); return Outcome.NOT_STARTED; }
        int idx = Engines.indexOf(s, engineUid);
        if (idx < 0) { ctx.refuse("the leg's engine " + engineUid + " is not in the " + key); return Outcome.NOT_STARTED; }
        // Change 153: the fuel pumped to the grade this leg's engine burns - a GW leg flies on the isotopes with the water as FTs, a water
        // engine beside a GW keeps the isotopes as FTs (FuelPump). Free actions, the card indices do not move.
        if ("rocket".equals(key) && FuelPump.hasGw(s) && !burnsNothing(g, idx, leg.afterburn())) {
            CardInst eng = s.cards.get(idx);
            String grade = eng.crew == null && com.hf4all.game.engine.Isotope.isGw(eng) ? "isotope" : FuelPump.hasWater(s) ? "water" : null;
            if (grade != null && !FuelPump.ready(s, grade) && !FuelPump.to(ctx, key, grade)) { ctx.refuse("the fuel pump to " + grade + " was refused: " + ctx.lastRefusal()); return Outcome.NOT_STARTED; }
            g = ctx.state();
            p = g.players.get(ctx.me());
            s = p.stacks.get(key);
        }
        if (leg.jettison() > 0 && s.fuel != null) {
            int have = FuelTrack.fuelSteps(s.fuel);
            int target = leg.fuelAfter(); // the plan's fuel after the Turn is what matters; jettison only the surplus above the plan's start
            int planned = Math.max(0, have - leg.jettison());
            if (planned < have && planned >= target) ctx.exec(Cmd.of("actions.jettisonFuel", have - planned, key).labeled("jettison to a lighter weight class"));
        }
        // F2a: the ship readings count a heatsink fountain on its light side (FactoryKitGoal.afterFirstUse); over Dry Mass 23 the heavy ones are
        // rotated to light before the activation (G1g, a free action). Hand b20 s28605 P1 Y56-Y71: Dry Mass 24 with a heavy fountain, every leg refused.
        com.hf4all.game.bot.goals.RocketKit.fountainsToLight(ctx, key, FuelTrack.MAX_DRY_TO_MOVE);
        Cmd start = key.equals("rocket") ? Cmd.of("movement.start", idx, leg.afterburn(), Map.of()) : Cmd.of("movement.start", idx, leg.afterburn(), Map.of(), key);
        if (!ctx.exec(start.labeled("leg " + leg.turn() + " " + String.join(" ", leg.steps())))) return Outcome.NOT_STARTED;
        boolean all = true;
        for (String to : leg.steps()) {
            g = ctx.state();
            if (g.move == null) { all = false; break; } // landed, or the craft is gone
            Movement.MoveOption opt = null;
            for (Movement.MoveOption o : Movement.options(g)) if (o.to.equals(to)) { opt = o; break; }
            if (opt == null || !opt.legal) {
                if (log != null) log.note(g, ctx.me(), "step to " + to + " is not legal now" + (opt != null ? ": " + opt.reason : "") + " - the leg ends here");
                all = false;
                break;
            }
            boolean finao = opt.hazard != null || Boolean.TRUE.equals(opt.hazardRoll);
            Cmd step = Cmd.of("movement.step", to, finao ? Map.of("finao", true) : Map.of());
            if (!ctx.exec(step)) { all = false; break; }
        }
        g = ctx.state();
        p = g.players.get(ctx.me());
        if (p.stacks.get(key) == null) return Outcome.LOST;
        if (g.move != null && g.move.path.size() == 1) {
            // Change 128: nothing flown is no leg started - the caller drops the remembered route (seed 103 fix121 P0 Y59-Y62: a remembered
            // leg's first step refused, "insufficient Fuel (H5d)", every Turn, the memory kept because the leg counted as stopped early).
            ctx.exec(Cmd.of("movement.cancel").labeled("nothing flown"));
            ctx.refuse("the leg " + leg.from() + " -> " + leg.to() + " flew no Space: its first step is not legal");
            return Outcome.NOT_STARTED;
        }
        if (g.move != null) {
            if (g.move.path.size() == 1) ctx.exec(Cmd.of("movement.cancel").labeled("nothing flown"));
            else if (Movement.canEnd(g).ok) ctx.exec(Cmd.of("movement.end"));
            else { // on a lander burn: the only legal way out is onward; take the first legal step that can stop
                for (Movement.MoveOption o : Movement.options(g)) {
                    if (!o.legal || Boolean.TRUE.equals(o.cantStop)) continue;
                    boolean finao = o.hazard != null || Boolean.TRUE.equals(o.hazardRoll);
                    if (ctx.exec(Cmd.of("movement.step", o.to, finao ? Map.of("finao", true) : Map.of()).labeled("leave the lander burn"))) break;
                }
                if (ctx.state().move != null && Movement.canEnd(ctx.state()).ok) ctx.exec(Cmd.of("movement.end"));
            }
        }
        g = ctx.state();
        p = g.players.get(ctx.me());
        if (p.stacks.get(key) == null) return Outcome.LOST;
        return all && leg.to().equals(p.stacks.get(key).node) ? Outcome.FLOWN : Outcome.STOPPED_EARLY;
    }
}
