package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Flight;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.engine.Actions;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.model.Stack;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;

import java.util.ArrayList;
import java.util.List;

/**
 * Bring the Crew home (WNIOSKI 5: never strand a Human): when the Crew's Rocket stands away from the Bank, the distance is
 * the way back with the fuel aboard, {@code turns(back) + aquas(FINAO per Hazard)} ({@link RocketKit#returnHome}),
 * unreachable when there is none; 0 at the Bank. The goals that fly the Crew out (claims and glory, the first factory)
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

    /** The dependency on the Glitch repair for the stacks this goal relies on ({@link Glitches#boost}). */
    @Override public java.util.Map<String, Double> boosts(GameState g, int me) { return Glitches.boost(g, me, () -> importance(g, me), params, "rocket"); }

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
        RoutePlan back = RocketKit.returnHome(g, me, ctx, ship);
        if (back == null && crewOnly != null)
            back = RocketKit.returnHome(g, me, ctx, new RocketKit.Ship("rocket", ship.node(), crewOnly.engine(), crewOnly.dry(), ship.fuelSteps(), ship.wetStep(), false));
        if (back == null) return WriteOff.cost(g, me, "rocket", cur, params); // stranded: the price of giving the Rocket up
        return cur.turns(back.turns) + cur.aquas(back.hazards * Actions.finaoCost(g, g.players.get(me)));
    }

    @Override public String status(GameState g, int me) {
        double d = distance(g, me);
        return d > 0 ? String.format(java.util.Locale.ROOT, "the Crew is away (distance %.2f)", d) : null;
    }

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        if (g.current != me || g.move != null || g.pending != null) return out;
        RocketKit.Ship ship = away(g, me);
        if (ship == null) return out;
        // A sure fuel source where the Rocket stands (our Factory, an ISRU card on a watered Site): refuel.
        if (g.turn.op == null) {
            List<com.hf4all.game.engine.Operations.RefuelOpt> opts = com.hf4all.game.engine.Operations.refuelOptions(g);
            for (int i = 0; i < opts.size(); i++) {
                if (!"rocket".equals(opts.get(i).key)) continue;
                out.add(MacroAction.of("refuel the Rocket at " + ship.node() + " (" + opts.get(i).kind + ")", this, com.hf4all.game.bot.Cmd.of("ops.refuel", i, "rocket", false, null)));
                break;
            }
        }
        if (RocketKit.returnHome(g, me, ctx, ship) == null) { // no way home: the write-off is the alternative
            MacroAction w = WriteOff.action(g, me, "rocket", this, "no way home");
            if (w != null) out.add(w);
        }
        if (ctx.stuck(ID)) { // stuck: the way home it sees is no usable one - the Crew's Suicide brings it to the Bank
            MacroAction w = WriteOff.crewAction(g, me, this, "crew-home stuck");
            if (w != null) out.add(w);
        }
        if (StateOps.hasMoved(g, "rocket")) return out;
        String from = ship.node();
        out.add(new MacroAction("fly the Crew home from " + from, this, ops -> {
            RocketKit.Ship s = away(ops.state(), me);
            if (s == null) return false;
            RoutePlan back = RocketKit.returnHome(ops.state(), me, this.ctx, s);
            return RocketKit.flyTo(ops, this.ctx == null ? null : this.ctx.log(), "rocket", back, s.engine()) != Flight.Outcome.NOT_STARTED;
        }, RocketKit.legValidity("rocket", from, ship.engine().uid()), null));
        return out;
    }
}
