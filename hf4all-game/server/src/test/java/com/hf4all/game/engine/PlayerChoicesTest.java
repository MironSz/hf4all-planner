package com.hf4all.game.engine;

import com.hf4all.game.TestSupport;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Choices the player makes instead of the engine: the supports decommissioned with an industrialization (I7, J1c), and the cards of the
 * player's stacks offered to an ET production (I8 after a voluntary decommission, G6).
 */
class PlayerChoicesTest {

    private static final String NANOBOT_B = "CB062:b";      // robonaut, buggy ISRU 1, no supports; Black-Side spectral type C
    private static final String FLUIDIZED_BED = "CF071";    // refinery, needs an electric generator
    private static final String RAINBOW_CORRAL = "CG116:b"; // electric generator, no restriction
    private static final String RADIOISOTOPE = "CG119";     // Radioisotope Stirling: electric generator, no restriction

    private int uid = 9000;

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameMap map() { return GameData.get().map; }

    private static GameState game() {
        return StateOps.newGame(11, 4, List.of(new StateOps.PlayerConfig("A", "CY", 1), new StateOps.PlayerConfig("B", "CW", 0)));
    }

    private CardInst card(String spec) {
        String id = spec.replace(":b", "");
        return CardInst.patent(id, spec.endsWith(":b") ? "b" : "w", uid++);
    }

    private Stack stack(GameState g, String key, String node, String... cards) {
        Stack s = Stack.at(node);
        for (String id : cards) s.cards.add(card(id));
        g.players.get(g.current).stacks.set(key, s);
        return s;
    }

    private static String site(Predicate<GameMap.Node> f) {
        for (GameMap.Node n : map().nodes().values()) if (n.isSite() && f.test(n)) return n.id;
        throw new AssertionError("no such Site");
    }

    private static boolean outer(GameMap.Node n) {
        return !List.of("mercury", "venus", "earth", "neptune").contains(n.z) && !Operations.isLuna(n.id);
    }

    @Test
    void theSupportsDecommissionedWithAnIndustrializationAreThePlayersPick() {
        GameState g = game();
        Player p = g.players.get(g.current);
        String node = site(PlayerChoicesTest::outer);
        StateOps.site(g, node).claim = p.idx;
        stack(g, "out1", node, NANOBOT_B, FLUIDIZED_BED, RAINBOW_CORRAL, RADIOISOTOPE);
        Operations.IndustrializeOpt o = Operations.industrializeOptions(g).get(0);
        int ref = o.refs.get(0);
        // The robonaut is no generator: a pick it cannot fill is refused.
        assertThrows(RuleError.class, () -> Operations.industrialize(g, 0, o.robos.get(0), ref, Map.of(ref + ":gen", o.robos.get(0))));

        Operations.industrialize(g, 0, o.robos.get(0), ref, Map.of(ref + ":gen", 3));
        assertTrue(g.sites.get(node).factory);
        assertTrue(p.hand.contains("CG119"), "the picked generator is decommissioned");
        assertEquals(List.of("CG116"), p.stacks.out1.cards.stream().map(c -> c.id).toList(), "the other one stays");
    }

    @Test
    void anEtProductionOffersTheCardsOfTheStacksToo() {
        GameState g = game();
        Player p = g.players.get(g.current);
        String factory = site(n -> outer(n) && "C".equals(n.spec));
        StateOps.site(g, factory).claim = p.idx;
        StateOps.site(g, factory).factory = true;
        String elsewhere = site(n -> outer(n) && !n.id.equals(factory));
        stack(g, "out2", elsewhere, "CB062", FLUIDIZED_BED); // Nanobot (White-Side up): its Black-Side is type C
        p.hand.clear();

        Operations.EtOpt o = Operations.etOptions(g).stream().filter(x -> x.node.equals(factory)).findFirst().orElseThrow();
        assertTrue(o.cards.isEmpty());
        assertEquals(1, o.stackCards.size());
        assertEquals("out2", o.stackCards.get(0).key);
        assertEquals(0, (int) o.stackCards.get(0).idx);
        assertEquals(0, o.engineers);

        // The client's step: the voluntary decommission (G6), then the Operation with the card at the end of the Hand.
        Actions.voluntaryDecommission(g, "out2", 0);
        Operations.etProduce(g, factory, p.hand.size() - 1, "new", null, null);
        assertFalse(p.hand.contains("CB062"));
        assertTrue(StateOps.stacksAt(g, factory).stream().anyMatch(x -> x.stack().cards.stream().anyMatch(c -> c.id.equals("CB062") && "b".equals(c.side))));
        assertEquals("etProduction", g.turn.op);
    }
}
