package com.hf4all.game.engine;

import com.hf4all.game.TestSupport;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The solitaire research (Appendix V4c): the top card and its bonus supports for one Aqua per card, no auction. */
class SolitaireResearchTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState solo(int crewIdx, int face) {
        CardDb.Crew crew = GameData.get().cards.crews().get(crewIdx);
        return StateOps.newGame(7, 4, List.of(new StateOps.PlayerConfig("Solo", crew.id, face)));
    }

    /** A solo game whose player has (or has not) the Marketeer privilege. */
    private static GameState solo(boolean marketeer) {
        List<CardDb.Crew> crews = GameData.get().cards.crews();
        for (int i = 0; i < crews.size(); i++)
            for (int f = 0; f < 2; f++) {
                GameState g = solo(i, f);
                if (StateOps.privilegeActive(g, g.players.get(0), "marketeer") == marketeer) return g;
            }
        throw new AssertionError("no crew face with marketeer=" + marketeer);
    }

    /** Put a card with the given number of bonus-support decks on top of the thruster deck. */
    private static String topWithSupports(GameState g, int supports) {
        List<String> deck = g.decks.get("thruster");
        for (String id : new ArrayList<>(deck)) {
            CardDb.Req r = GameData.get().cards.def(id).front().req;
            int n = r == null ? 0 : (r.gen != null && !r.gen.isEmpty() ? 1 : 0) + (r.reactor != null && !r.reactor.isEmpty() ? 1 : 0) + (r.therms != null && r.therms != 0 ? 1 : 0);
            if (n == supports) {
                deck.remove(id);
                deck.add(0, id);
                return id;
            }
        }
        throw new AssertionError("no thruster with " + supports + " supports");
    }

    @Test
    void researchTakesTheTopCardAndItsBonusSupportsForOneAquaEach() {
        GameState g = solo(false);
        String top = topWithSupports(g, 2);
        Player p = g.players.get(0);
        int aquas = p.aquas;
        Operations.ResearchOffer o = Operations.researchOffer(g, "thruster");
        assertEquals(top, o.cards.get(0));
        assertEquals(3, o.cards.size());
        assertEquals(3, o.cost);
        Operations.research(g, "thruster");
        assertEquals(aquas - 3, p.aquas);
        assertEquals(o.cards, p.hand);
        assertNull(g.pending, "no auction");
        assertEquals("auction", g.turn.op, "it is the Research Operation of the turn");
        assertThrows(RuleError.class, () -> Operations.research(g, "robonaut"), "one Operation per turn");
    }

    @Test
    void aCardWithoutSupportsCostsOneAqua() {
        GameState g = solo(false);
        topWithSupports(g, 0);
        assertEquals(1, Operations.researchOffer(g, "thruster").cost);
    }

    @Test
    void marketeerPaysOneLessForThreeOrMoreCards() {
        GameState g = solo(true);
        topWithSupports(g, 2);
        assertEquals(2, Operations.researchOffer(g, "thruster").cost);
        GameState g1 = solo(true);
        topWithSupports(g1, 1);
        assertEquals(2, Operations.researchOffer(g1, "thruster").cost, "two cards: no discount");
    }

    @Test
    void notEnoughAquasOrTheAcademiaLimitRefuse() {
        GameState g = solo(false);
        topWithSupports(g, 2);
        g.players.get(0).aquas = 2;
        assertThrows(RuleError.class, () -> Operations.research(g, "thruster"));
        GameState h = solo(false);
        h.players.get(0).hand.addAll(List.of(h.decks.get("robonaut").remove(0), h.decks.get("robonaut").remove(0),
                h.decks.get("robonaut").remove(0), h.decks.get("robonaut").remove(0)));
        assertThrows(RuleError.class, () -> Operations.research(h, "thruster"), "academia hand limit (I2a)");
    }

    @Test
    void auctionsAreNotUsedSoloAndResearchIsSoloOnly() {
        GameState g = solo(false);
        assertThrows(RuleError.class, () -> Operations.startAuction(g, "thruster"));
        List<CardDb.Crew> crews = GameData.get().cards.crews();
        GameState two = StateOps.newGame(7, 4, List.of(new StateOps.PlayerConfig("A", crews.get(0).id, 0), new StateOps.PlayerConfig("B", crews.get(1).id, 0)));
        assertThrows(RuleError.class, () -> Operations.research(two, "thruster"));
        assertNull(com.hf4all.game.api.ViewModel.of(two).research);
        assertNotNull(com.hf4all.game.api.ViewModel.of(g).research.get("thruster"));
    }
}
