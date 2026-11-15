package com.hf4all.game.bot.goals.leaf;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.GameOps;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.goals.StuckShipGoal;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The two free actions of the rescue mission (BOT-KONCEPCJA-3, section 9, variant 1), the leaf {@code rescue[out=out1|out2]}
 * (G1e, G2a, G2b):
 * <ul>
 *   <li><b>park</b>: the stuck Rocket becomes Outpost {@code out} where it stands - its Fuel changed into FTs first (G2b: a swap
 *       flushes the Fuel Strip), then {@code actions.swapRocket} (G1e, legal anywhere, any Turn, no Operation: the Rocket and
 *       Outpost slots exchange their stacks with the cards, the Crew, the Glitches and the FTs). The Rocket slot is free for the
 *       relief ship;</li>
 *   <li><b>rendezvous</b>: the relief Rocket stands on the Outpost's Space - its Fuel into FTs, its cards and FTs handed to the
 *       Outpost (G1d), the swap into the empty Rocket slot (the Outpost is the Rocket again, with the relief ship's cards aboard),
 *       the FTs into Fuel (G2a).</li>
 * </ul>
 * Its distance is 0: the stuck-ship goal prices the mission and scores each step by its stages.
 */
public final class RescueLeaf extends Leaf {

    public static final String NAME = "rescue";

    public RescueLeaf(Map<String, String> args, BotParams params) { super(NAME, args, params); }

    public static GoalFactory factory(BotParams params) { return factory(NAME, p -> p, p -> new RescueLeaf(p, params)); }

    private String out() { return arg("out", "out1"); }

    @Override public double distance(GameState g, int me) { return 0; }

    @Override public String status(GameState g, int me) { return "rescue via " + out(); }

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        if (!ourTurn(g, me)) return out;
        Player p = g.players.get(me);
        Stack rocket = p.stacks.rocket, parked = p.stacks.get(out());
        if (parked == null && rocket != null && "park".equals(arg("step", null)))
            // Change 299: the swap first, then the drop from the Outpost - a decommission may open a decision (a Representation) that holds
            // every later command of the macro, and the free Rocket slot is the part that must not fail.
            out.add(new MacroAction(label("park the stuck Rocket as " + out()), this, ops -> {
                boolean fuel = fuelToFts(ops, "rocket");
                boolean swap = ops.exec(Cmd.of("actions.swapRocket", out()).labeled("the stuck Rocket becomes " + out() + " (G1e)"));
                return fuel & swap && dropKit(ops, out());
            }, null, null));
        if (parked != null && rocket != null && rocket.node.equals(parked.node) && "rendezvous".equals(arg("step", null)))
            out.add(new MacroAction(label("the relief ship meets " + out()), this, ops -> rendezvous(ops, out()), null, null));
        return tagAll(out);
    }

    /**
     * Change 238: with {@code drop=gw} the kit's cards of the GW Rocket ({@link StuckShipGoal#gwParkDrop}) to the Hand before the park; change
     * 299: with {@code drop=crew} every card the Crew's Outpost does not need ({@link StuckShipGoal#crewParkDrop}).
     */
    private boolean dropKit(GameOps ops, String key) {
        String drop = arg("drop", null);
        if (!"gw".equals(drop) && !"crew".equals(drop)) return true;
        for (int i = cards(ops, key) - 1; i >= 0; i--) {
            Stack r = ops.state().players.get(ops.me()).stacks.get(key);
            if (r == null || i >= r.cards.size()) continue;
            if ("gw".equals(drop) ? StuckShipGoal.gwParkDrop(r.cards.get(i)) : StuckShipGoal.crewParkDrop(r.cards.get(i)))
                ops.exec(Cmd.of("actions.voluntaryDecommission", key, i).labeled("the kit's card to the Hand from the Outpost"));
        }
        return true;
    }

    private static int cards(GameOps ops, String key) {
        Stack r = ops.state().players.get(ops.me()).stacks.get(key);
        return r == null ? 0 : r.cards.size();
    }

    /** All the Fuel of stack {@code key} into FTs carried as cargo (G2b); true when some was changed, or there was none. */
    static boolean fuelToFts(GameOps ops, String key) {
        Stack s = ops.state().players.get(ops.me()).stacks.get(key);
        if (s == null || s.fuel == null || "dirt".equals(s.fuel.grade)) return true;
        int n = 0;
        // FW-05: massToStep caps at Wet Mass 32 - on a full Strip the condition held for every n and the loop never ended (g84 FW-17 Y?:
        // the planner's ship-swap trial hung the game for hours); at most the mass the Strip holds above the Dry Mass.
        while (s.fuel.dry + n + 1 <= FuelTrack.MAX_MASS && s.fuel.wet >= FuelTrack.massToStep(s.fuel.dry + n + 1)) n++;
        return n == 0 || ops.exec(Cmd.of("actions.fuelToFt", n, key).labeled("the " + key + "'s Fuel into " + n + " FTs (G2b)"));
    }

    /** The relief ship's Fuel and FTs to the Outpost, the swap back, the FTs into Fuel. */
    private static boolean rendezvous(GameOps ops, String outKey) {
        fuelToFts(ops, "rocket");
        Stack r = ops.state().players.get(ops.me()).stacks.rocket;
        if (r != null) { // every card and FT of the relief ship into the Outpost: nothing is left behind
            List<Integer> idxs = new ArrayList<>();
            for (int i = 0; i < r.cards.size(); i++) idxs.add(i);
            if (!ops.exec(Cmd.of("actions.transfer", "rocket", outKey, idxs, r.ftsOr0(), 0).labeled("the relief ship's cards and FTs to " + outKey))) return false;
        }
        if (!ops.exec(Cmd.of("actions.swapRocket", outKey).labeled(outKey + " is the Rocket again (G1e)"))) return false;
        Stack back = ops.state().players.get(ops.me()).stacks.rocket;
        int n = back == null ? 0 : back.ftsOr0();
        if (n > 0) ops.exec(Cmd.of("actions.ftToFuel", n, "water", "rocket").labeled("the FTs become the Rocket's Fuel"));
        return true;
    }
}
