package com.hf4all.game.bot.goals.leaf;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * FW-05 (the user's questions of 2026-11-12: "the Rocket into an Outpost and the Outpost into a Rocket", "the old engine and its supports
 * left behind to save mass"): the leaf {@code ship-swap[out=out1|out2]} - the Rocket standing on the Outpost {@code out} that holds our GW
 * hands it its FTs and every card but the old engine (each thruster aboard and its support chain; the kit's cards always go), then the two swap
 * slots (G1e, a free action): the Outpost with the GW is the Rocket, the old engine stays behind as the Outpost. The isotope FTs become the
 * new Rocket's Fuel. g82 P1 Y60-Y84 (FW-04): the GW Operational in out1 at Hertha, the Crew's Rocket beside it, never fetched.
 * Its distance is 0: GwRocketGoal prices the GW aboard (its fetch) and the projects' ETAs the lighter ship.
 */
public final class ShipSwapLeaf extends Leaf {

    public static final String NAME = "ship-swap";

    public ShipSwapLeaf(Map<String, String> args, BotParams params) { super(NAME, args, params); }

    public static GoalFactory factory(BotParams params) { return factory(NAME, p -> p, p -> new ShipSwapLeaf(p, params)); }

    private String out() { return arg("out", "out1"); }

    @Override public double distance(GameState g, int me) { return 0; }

    @Override public String status(GameState g, int me) { return "the GW in " + out() + " takes over the Rocket"; }

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        if (!ourTurn(g, me)) return out;
        Player p = g.players.get(me);
        Stack rocket = p.stacks.rocket, o = p.stacks.get(out());
        if (rocket == null || o == null || !rocket.node.equals(o.node) || o.cards.stream().noneMatch(com.hf4all.game.engine.Isotope::isGw)) return out;
        Set<Integer> kit = com.hf4all.game.bot.goals.NextFactory.kitCargo(ctx, g, me);
        List<Integer> carry = carried(g, rocket, kit);
        String key = out();
        out.add(new MacroAction(label("the GW in " + key + " becomes the Rocket (" + carry.size() + " card(s) carried, the old engine left)"), this, ops -> {
            RescueLeaf.fuelToFts(ops, "rocket");
            Stack r = ops.state().players.get(ops.me()).stacks.rocket;
            List<Integer> idxs = carried(ops.state(), r, kit);
            // FW-06b: the water FTs stay with the old engine - the GW ship burns only isotopes and never takes water into its tank (F4d);
            // g82 FW-06 P1 Y63 left the Bank with 2 water FTs as dead mass and 1 isotope step.
            if ((!idxs.isEmpty() || r.isoFtsOr0() > 0)
                    && !ops.exec(Cmd.of("actions.transfer", "rocket", key, idxs, 0, r.isoFtsOr0()).labeled("the isotope FTs and the cards but the old engine to the " + key))) return false;
            if (!ops.exec(Cmd.of("actions.swapRocket", key).labeled(key + " with the GW is the Rocket, the old engine stays as " + key + " (G1e)"))) return false;
            Stack n = ops.state().players.get(ops.me()).stacks.rocket;
            int iso = n == null ? 0 : n.isoFtsOr0();
            if (iso > 0) ops.exec(Cmd.of("actions.ftToFuel", iso, "isotope", "rocket").labeled("the isotope FTs become the GW's Fuel"));
            return true;
        }, null, null));
        return tagAll(out);
    }

    /**
     * The indices of the Rocket's cards the new ship takes: all but the old engine - each thruster aboard and its support chain
     * ({@link com.hf4all.game.engine.Cards#chain}) - and never a card the next Factory's kit ship flies with ({@code kit}: g82 Y61 probe,
     * leaving every engine-deck card behind broke the kit, eta:next-factory -0.49). The Crew is a card like any other (LOOP-RULES rule 10):
     * it goes along only because it is no engine card.
     */
    static List<Integer> carried(GameState g, Stack r, Set<Integer> kit) {
        List<Integer> out = new ArrayList<>();
        if (r == null) return out;
        com.hf4all.game.engine.Cards.Analysis an = com.hf4all.game.engine.Cards.analyze(r.cards, GameData.get().map.zoneOf(r.node));
        java.util.Set<Integer> engine = new java.util.HashSet<>();
        for (int i = 0; i < r.cards.size(); i++) {
            if (!"thruster".equals(GameData.get().cards.deckOf(r.cards.get(i).id))) continue;
            engine.add(i);
            engine.addAll(com.hf4all.game.engine.Cards.chain(an, i, null));
        }
        for (int i = 0; i < r.cards.size(); i++) {
            Integer uid = r.cards.get(i).uid;
            if (!engine.contains(i) || (uid != null && kit.contains(uid))) out.add(i);
        }
        return out;
    }
}
