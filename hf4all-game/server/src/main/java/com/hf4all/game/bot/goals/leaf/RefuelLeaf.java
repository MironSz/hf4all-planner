package com.hf4all.game.bot.goals.leaf;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.goals.RocketKit;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Fuel for a stack, the leaf {@code refuel[stack=KEY, ...]} (BOT-KONCEPCJA-3, section 3), in one of four ways:
 * <ul>
 *   <li>{@code steps=n} at the Bank: the water tanks that bring the fuel aboard to {@code n} steps;
 *       distance {@code aquas(tanks still to load)};</li>
 *   <li>{@code fts=n} at the Bank: {@code n} water FTs bought as cargo (for a stack elsewhere); distance {@code aquas(FTs missing)};</li>
 *   <li>{@code fts=n, from=R}: {@code n} FTs handed over from our stack {@code R} on the same Space and turned into Fuel (G2a);
 *       distance {@code aquas(FTs still in R)};</li>
 *   <li>nothing else: every refuel option where the stack stands (our Factory, an ISRU card on a watered Site, I5b), each with
 *       the FTs turned into Fuel; distance 0 - the boosters' distances score the fuel, as the way home it opens.</li>
 * </ul>
 */
public final class RefuelLeaf extends Leaf {

    public static final String NAME = "refuel";

    public RefuelLeaf(Map<String, String> args, BotParams params) { super(NAME, args, params); }

    public static GoalFactory factory(BotParams params) { return factory(NAME, p -> p, p -> new RefuelLeaf(p, params)); }

    private String key() { return arg("stack", "rocket"); }

    @Override public boolean active(GameState g, int me) { return g.players.get(me).stacks.get(key()) != null; }

    @Override public double distance(GameState g, int me) {
        Player p = g.players.get(me);
        Stack s = p.stacks.get(key());
        if (s == null) return 0;
        int fts = intArg("fts", -1);
        String from = arg("from", null);
        if (from != null) {
            Stack r = p.stacks.get(from);
            return r == null ? 0 : cur.fullAquas(Math.min(Math.max(0, fts), r.ftsOr0())); // water moved, no money
        }
        if (fts >= 0) return cur.aquas(Math.max(0, fts - s.ftsOr0()));
        int steps = intArg("steps", -1);
        return steps < 0 ? 0 : cur.aquas(tanks(s, steps));
    }

    /** The water tanks that bring the stack's fuel to {@code steps}. */
    private static int tanks(Stack s, int steps) {
        int dry = s.fuel != null ? s.fuel.dry : 1;
        int wet = s.fuel != null ? FuelTrack.stepToPos(s.fuel.wet).mass() : dry;
        if (FuelTrack.fuelSteps(s.fuel) >= steps) return 0;
        int t = RocketKit.tanksFor(dry, wet, steps);
        return t == Integer.MAX_VALUE ? 0 : t;
    }

    @Override public String status(GameState g, int me) { return "the " + key() + " " + params(); }

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        Player p = g.players.get(me);
        String key = key();
        Stack s = p.stacks.get(key);
        if (!ourTurn(g, me) || s == null) return out;
        int fts = intArg("fts", -1);
        String from = arg("from", null);
        if (from != null) {
            Stack r = p.stacks.get(from);
            if (r == null || !r.node.equals(s.node) || r.ftsOr0() <= 0) return out;
            int n = Math.min(r.ftsOr0(), fts < 0 ? r.ftsOr0() : fts);
            out.add(new MacroAction(label("hand " + n + " FTs from the " + from + " to the " + key), this, ops ->
                    ops.exec(Cmd.of("actions.transfer", from, key, List.of(), n, 0).labeled("hand " + n + " FTs to the " + key))
                            && ops.exec(Cmd.of("actions.ftToFuel", n, "water", key).labeled("the FTs become the " + key + "'s fuel")), null, null));
        } else if (fts >= 0) {
            int n = fts - s.ftsOr0();
            if (n <= 0 || !RocketKit.sellsFuel(p, s.node) || p.aquas - params.economy.reserveAquas < n) return out;
            out.add(new MacroAction(label(n + " FTs as cargo for the " + key), this,
                    ops -> ops.exec(Cmd.of("actions.transfer", "leo", key, List.of(), n, 0).labeled(n + " FTs as cargo for the " + key)), null, null));
        } else if (intArg("steps", -1) >= 0) {
            int t = tanks(s, intArg("steps", -1));
            if (t <= 0 || !RocketKit.sellsFuel(p, s.node) || p.aquas - params.economy.reserveAquas < t) return out;
            out.add(new MacroAction(label("fuel: " + t + " tanks for the " + key), this, ops -> RocketKit.loadFuel(ops, key, t), null, null));
        } else {
            out.addAll(siteRefuels(g, me, key));
        }
        return tagAll(out);
    }

    /** Every refuel option of the stack where it stands (an Operation), the FTs turned into Fuel in the same macro-action. */
    private List<MacroAction> siteRefuels(GameState g, int me, String key) {
        List<MacroAction> out = new ArrayList<>();
        if (g.turn.op != null) return out;
        Stack st = g.players.get(me).stacks.get(key);
        List<Operations.RefuelOpt> opts = Operations.refuelOptions(g);
        for (int i = 0; i < opts.size(); i++) {
            Operations.RefuelOpt o = opts.get(i);
            if (!key.equals(o.key)) continue;
            int idx = i;
            boolean iso = "isotope".equals(o.grade);
            boolean water = iso && st.fuel != null && FuelTrack.fuelSteps(st.fuel) > 0 && !"isotope".equals(st.fuel.grade);
            if (water) {
                // 2026-11-08: isotopes into a tank of water mix down to water (F4d) and the GW burns only isotopes. The FTs stay cargo
                // (FreeActions.isotopeFuel makes them Fuel once the water is burnt); with a GW aboard also: the water jettisoned (G1f) first.
                out.add(new MacroAction("refuel the " + key + " at " + st.node + " (" + o.kind + ", the isotope FTs kept as cargo)", this,
                        ops -> ops.exec(Cmd.of("ops.refuel", idx, key, false, null).labeled("refuel the " + key + " (" + o.kind + ", isotope FTs as cargo)")), null, null));
                if (st.cards.stream().anyMatch(com.hf4all.game.engine.Isotope::isGw))
                    // Change 153: the water pumped into FTs (G2b), not jettisoned (seeds 131 P0 Y72 and 139 P1 Y75: 3 and 1 water steps lost).
                    out.add(new MacroAction("refuel the " + key + " at " + st.node + " (" + o.kind + ", the water pumped into FTs for the GW)", this, ops -> {
                        if (!ops.exec(Cmd.of("ops.refuel", idx, key, false, null).labeled("refuel the " + key + " (" + o.kind + ")"))) return false;
                        com.hf4all.game.bot.FuelPump.to(ops, key, "isotope");
                        return true;
                    }, null, null));
                continue;
            }
            // Change 153: water for a Rocket committed to its GW, or with isotopes in the tank, stays FTs (it would mix them down, F4d).
            boolean keepWater = !iso && st.fuel != null && FuelTrack.fuelSteps(st.fuel) > 0 && "isotope".equals(st.fuel.grade);
            out.add(new MacroAction("refuel the " + key + " at " + st.node + " (" + o.kind + (keepWater ? ", the water kept as FTs" : "") + ")", this, ops -> {
                if (!ops.exec(Cmd.of("ops.refuel", idx, key, false, null).labeled("refuel the " + key + " (" + o.kind + ")"))) return false;
                Stack s = ops.state().players.get(me).stacks.get(key);
                if (keepWater) return true;
                int n = s == null ? 0 : (iso ? s.isoFtsOr0() : s.ftsOr0());
                if (n > 0) ops.exec(Cmd.of("actions.ftToFuel", n, iso ? "isotope" : "water", key).labeled("the FTs become the " + key + "'s Fuel"));
                return true;
            }, null, null));
        }
        return out;
    }
}
