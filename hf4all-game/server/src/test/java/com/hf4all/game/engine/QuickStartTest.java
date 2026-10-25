package com.hf4all.game.engine;

import com.google.gson.JsonParser;
import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.api.ViewModel;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The Quick Start variant (Appendix V1): the 12-year draft, the bonus round and the start of the core game. */
class QuickStartTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final List<StateOps.PlayerConfig> TWO = List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0));

    private static GameState game(List<String> modules) { return StateOps.newGame(5, 4, TWO, modules, true); }

    private static Object rpc(GameState g, String name, String json) { return Rpc.call(g, name, JsonParser.parseString(json).getAsJsonArray()); }

    @Test
    void setupStartsTheDraftWithNoAquas() {
        GameState g = game(null);
        assertEquals(QuickStart.DRAFT, g.quickStart);
        assertEquals(Boolean.TRUE, g.config.quickStart);
        for (Player p : g.players) assertEquals(0, p.aquas);
        assertEquals(4, g.seniority);
        // Not for solitaire, nor for games too short to have a cycle after the draft.
        assertThrows(RuleError.class, () -> StateOps.newGame(5, 4, TWO.subList(0, 1), null, true));
        assertThrows(RuleError.class, () -> StateOps.newGame(5, 2, TWO, null, true));
        // A game without the variant carries neither field.
        GameState plain = StateOps.newGame(5, 4, TWO, null);
        assertNull(plain.quickStart);
        assertNull(plain.config.quickStart);
    }

    @Test
    void draftBlocksEverythingElse() {
        GameState g = game(null);
        assertThrows(RuleError.class, () -> rpc(g, "ops.income", "[]"));
        assertThrows(RuleError.class, () -> rpc(g, "events.endTurn", "[]"));
        assertThrows(RuleError.class, () -> rpc(g, "negotiation.giveAquas", "[0,1,1]"));
        assertThrows(RuleError.class, () -> rpc(g, "qs.sell", "[0]"));
        assertThrows(RuleError.class, () -> rpc(g, "qs.pass", "[]"), "a pass only when no deck is open");
    }

    @Test
    void twelveDraftYearsThenBonusRoundThenTheCoreGame() {
        GameState g = game(null);
        int first = g.firstPlayer;
        for (int year = 1; year <= 12; year++) {
            assertEquals(year, g.year);
            for (int k = 0; k < 2; k++) {
                String d = QuickStart.draftable(g).get((year + k) % 3);
                String top = g.decks.get(d).get(0);
                Player p = g.me();
                rpc(g, "qs.draft", "[\"" + d + "\"]");
                assertEquals(top, p.hand.get(p.hand.size() - 1), "the top card goes into the Hand, no bonus supports");
            }
        }
        for (Player p : g.players) assertEquals(12, p.hand.size(), "12 cards each: no academia hand limit");
        assertEquals(QuickStart.BONUS, g.quickStart);
        assertEquals(first, g.current);
        assertEquals(4, g.seniority, "no threshold crossed in the draft");
        assertTrue(g.rolls.isEmpty(), "no event rolls");
        ViewModel v = ViewModel.of(g);
        assertNotNull(v.sellBlocks);
        assertNull(v.draftBlocks);

        Player p = g.me();
        String sold = p.hand.get(0);
        String second = p.hand.get(1);
        rpc(g, "qs.sell", "[0]");
        rpc(g, "qs.sell", "[0]");
        assertEquals(2, p.aquas, "1 Aqua per card");
        assertEquals(10, p.hand.size());
        List<String> deck = g.decks.get(StateOps.data().cards.deckOf(sold));
        List<String> deck2 = g.decks.get(StateOps.data().cards.deckOf(second));
        assertEquals(second, deck2.get(deck2.size() - 1), "sold cards go to the bottom of their deck");
        assertTrue(deck.contains(sold));
        assertThrows(RuleError.class, () -> rpc(g, "qs.draft", "[\"thruster\"]"));
        rpc(g, "qs.done", "[]");
        rpc(g, "qs.done", "[]");

        assertNull(g.quickStart);
        assertEquals(3, g.seniority, "the first Seniority Disk is discarded");
        assertEquals(0, g.cyclePos, "the sunspot cube is on the start slot");
        assertEquals(13, g.year);
        assertEquals(first, g.current);
        rpc(g, "ops.income", "[]"); // the core game goes on as normal
    }

    @Test
    void moduleCardLimitsStayInTheDraft() {
        GameState g = game(List.of("m1"));
        Player p = g.me();
        rpc(g, "qs.draft", "[\"freighter\"]");
        rpc(g, "qs.draft", "[\"thruster\"]");
        assertEquals(p.idx, g.current);
        assertNotNull(ViewModel.of(g).draftBlocks.get("freighter"), "one Freighter card only (1A4)");
        assertThrows(RuleError.class, () -> rpc(g, "qs.draft", "[\"freighter\"]"));
    }
}
