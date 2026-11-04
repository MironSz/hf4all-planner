package com.hf4all.game.bot.goals;

import com.hf4all.game.api.Rpc;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Turn;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Fixtures of a Home Bernal for the goal tests: a flyable bundle in the Hand, the Home anchored at 91. */
final class HomeFixtures {

    private HomeFixtures() {}

    private static void run(GameState g, Cmd c) { Rpc.call(g, c.cmd(), c.args()); }

    /** Bernal and a generator that makes it fly into the Hand, with 40 Aquas: stage 3 of the Home Bernal goal. */
    static BernalKit.Bundle bundleInHand(GameState g, int me) {
        Player p = g.players.get(me);
        p.aquas = 40;
        String bernal = g.decks.get("bernal").remove(0);
        p.hand.add(bernal);
        for (String id : new ArrayList<>(g.decks.get("generator"))) {
            if (!BernalKit.goodGenerator(g, p, id)) continue;
            p.hand.add(id);
            if (BernalKit.bestBundle(g, me) != null) { g.decks.get("generator").remove(id); break; }
            p.hand.remove(id);
        }
        BernalKit.Bundle b = BernalKit.bestBundle(g, me);
        assertNotNull(b, "a flyable Bernal bundle");
        return b;
    }

    /** The Home Bernal anchored at 91, 30 Aquas at the Bank. */
    static void anchorHome(GameState g, int me) {
        Player p = g.players.get(me);
        BernalKit.Bundle b = bundleInHand(g, me);
        String fig = BernalStack.freeFigures(p).get(0);
        List<Map<String, Integer>> items = new ArrayList<>();
        for (int i : b.handIdxs()) items.add(Map.of("handIdx", i));
        run(g, Cmd.of("ops.boost", items, fig));
        p.stacks.get(fig).node = "91";
        g.turn = Turn.fresh();
        run(g, Cmd.of("ops.anchor", fig, Map.of(), false, false));
        assertTrue(BernalStack.hasHome(p));
        p.aquas = 30;
        g.turn = Turn.fresh();
        g.pending = null; // an exomigration choice the anchoring may open (2A5f)
    }
}
