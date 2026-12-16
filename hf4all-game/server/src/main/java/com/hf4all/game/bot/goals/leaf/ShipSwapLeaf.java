package com.hf4all.game.bot.goals.leaf;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.goals.FactoryKitGoal;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Isotope;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Change 318 (gw-tw-17): the leaf {@code ship-swap[out=out1|out2]} - the Rocket standing on the Outpost {@code out} that holds our GW hands it its
 * FTs and every card but its own engine (each thruster aboard and its support chain; the factory kit's cards always go), then the two swap
 * slots (G1e, a free action): the Outpost with the GW is the Rocket, the old engine stays behind as the Outpost; the isotope FTs become its
 * Fuel. A plain transfer of the GW aboard was never chosen in the framework session's runs (its FW-05, from which this is taken); the swap was.
 * Its distance is 0: GwRocketGoal prices the GW taken over (its fetch). The Crew is a card like any other (LOOP-RULES rule 10).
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
        String key = out();
        Stack rocket = p.stacks.rocket, o = p.stacks.get(key);
        if (o == null || o.cards.stream().noneMatch(Isotope::isGw)) return out;
        if (rocket != null && !rocket.node.equals(o.node)) return out;
        Set<Integer> kit = kitUids(g, me, ctx);
        int n = rocket == null ? 0 : carried(rocket, kit).size();
        String label = rocket == null
                ? label("the GW in " + key + " becomes the Rocket")
                : label("the GW in " + key + " becomes the Rocket (" + n + " card(s) carried, the old engine left)");
        out.add(new MacroAction(label, this, ops -> {
            if (ops.state().players.get(ops.me()).stacks.rocket != null) {
                RescueLeaf.fuelToFts(ops, "rocket");
                Stack r = ops.state().players.get(ops.me()).stacks.rocket;
                List<Integer> idxs = carried(r, kit);
                if ((!idxs.isEmpty() || r.allFts() > 0)
                        && !ops.exec(Cmd.of("actions.transfer", "rocket", key, idxs, r.ftsOr0(), r.isoFtsOr0()).labeled("the FTs and the cards but the old engine to the " + key))) return false;
            }
            if (!ops.exec(Cmd.of("actions.swapRocket", key).labeled(key + " with the GW is the Rocket (G1e)"))) return false;
            Stack s = ops.state().players.get(ops.me()).stacks.rocket;
            int iso = s == null ? 0 : s.isoFtsOr0();
            if (iso > 0) ops.exec(Cmd.of("actions.ftToFuel", iso, "isotope", "rocket").labeled("the isotope FTs become the GW's Fuel"));
            else if (s != null && s.ftsOr0() > 0) // the swap flushed the Fuel (G1e): the water comes back as the Fuel the old engine and the GW's afterburn burn
                ops.exec(Cmd.of("actions.ftToFuel", s.ftsOr0(), "water", "rocket").labeled("the water FTs back into the tank"));
            return true;
        }, null, null));
        return tagAll(out);
    }

    private static Set<Integer> kitUids(GameState g, int me, GoalContext ctx) { return FactoryKitGoal.kitUidsOnMap(g, me, ctx); }

    /** The indices of the Rocket's cards the new ship takes: all but the old engine (each thruster and its support chain), never a kit card left. */
    static List<Integer> carried(Stack r, Set<Integer> kit) {
        List<Integer> out = new ArrayList<>();
        if (r == null) return out;
        // On a Site the old engine goes along: a GW that burns nothing per Burn lifts no ship off it (g71 replay o71-N2, #365: the swapped
        // Levitated Dipole, base 2, read marooned and every stage lost, gw-rocket -0.79 - the swap was never taken).
        com.hf4all.game.data.GameMap.Node n = GameData.get().map.node(r.node);
        if (n != null && n.isSite()) {
            for (int i = 0; i < r.cards.size(); i++) out.add(i);
            return out;
        }
        Cards.Analysis an = Cards.analyze(r.cards, GameData.get().map.zoneOf(r.node));
        Set<Integer> engine = new HashSet<>();
        for (int i = 0; i < r.cards.size(); i++) {
            if (!"thruster".equals(GameData.get().cards.deckOf(r.cards.get(i).id))) continue;
            engine.add(i);
            engine.addAll(Cards.chain(an, i, null));
        }
        for (int i = 0; i < r.cards.size(); i++) {
            Integer uid = r.cards.get(i).uid;
            if (!engine.contains(i) || (uid != null && kit.contains(uid))) out.add(i);
        }
        return out;
    }
}
