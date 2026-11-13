package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Change 314: {@link CardSideValue} rates each side by its deck's role, so a Factory type is worth the Black-Sides of our cards it makes. */
class CardSideValueTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState game() {
        return StateOps.newGame(11, 7, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)),
                List.of("m0", "m1", "m2", "m4"), false, true);
    }

    private static double maxGain(GameState g, String deck) {
        double m = 0;
        for (CardDb.CardDef d : GameData.get().cards.deck(deck)) m = Math.max(m, CardSideValue.ratedGain(g, 0, d.id));
        return m;
    }

    /** Change 315, the first step: every card with both sides gains {@code FLAT_GAIN} (5), a card with no White-Side 0. */
    @Test
    void firstStepFlatGain() {
        GameState g = game();
        for (String id : List.of("CB065", "CD098", "CT045", "CF076", "CG120", "CX089")) assertEquals(5.0, CardSideValue.upgradeGain(g, 0, id), id);
        assertEquals(0, CardSideValue.upgradeGain(g, 0, "M1W156"));
        assertEquals(0, CardSideValue.upgradeGain(g, 0, "M1F163"));
    }

    /** Quantum Cascade Laser (CB065's Black-Side, C): ISRU 0 at Mass 1, from ISRU 2 at Mass 3 - a large gain, above any thruster's or radiator's. */
    @Test
    void lightIsruZeroRobonautGainsMuch() {
        GameState g = game();
        double gain = CardSideValue.ratedGain(g, 0, "CB065");
        assertTrue(gain >= 1.5, "gain " + gain);
        assertTrue(gain > maxGain(g, "thruster") && gain > maxGain(g, "radiator"), "gain " + gain);
    }

    /** Nanobot (CB062's Black-Side): ISRU 1 with a buggy, Mass 0, works with no support - worth more than the MET Steamer's thrust it loses. */
    @Test
    void aloneRobonautBeatsItsThrust() {
        GameState g = game();
        assertTrue(CardSideValue.ratedGain(g, 0, "CB062") > 2, "gain " + CardSideValue.ratedGain(g, 0, "CB062"));
    }

    /** Mo / Li Heat Pipe -> Tin Droplet (CD098, M): the same therms, a point of Mass less - a small gain. */
    @Test
    void radiatorGainsLittle() {
        GameState g = game();
        double gain = CardSideValue.ratedGain(g, 0, "CD098");
        assertTrue(gain > 0 && gain < 0.25, "gain " + gain);
        assertTrue(gain < CardSideValue.ratedGain(g, 0, "CB065") / 5, "gain " + gain);
    }

    /** Hall Effect -> Ion Drive (CT045, C): 2 fuel per Burn to 0.5 at a point of thrust less - a moderate gain. */
    @Test
    void thriftierThrusterGains() {
        GameState g = game();
        double gain = CardSideValue.ratedGain(g, 0, "CT045");
        assertTrue(gain > 0.3 && gain < 1.5, "gain " + gain);
        assertTrue(CardSideValue.value(g, 0, "CT045", "b") > CardSideValue.value(g, 0, "CT045", "w"));
    }

    /** A refinery whose Black-Side needs no generator and has an ET ability (Froth Flotation -> Femtochemistry, scavenging). */
    @Test
    void aloneRefineryGains() {
        GameState g = game();
        assertTrue(CardSideValue.ratedGain(g, 0, "CF076") > 1, "gain " + CardSideValue.ratedGain(g, 0, "CF076"));
    }

    /** GW and Freighter cards have no White-Side: no upgrade; a GW's Black-Side is rated as a thruster, a Freighter's not at all. */
    @Test
    void noWhiteSideNoGain() {
        GameState g = game();
        assertEquals(0, CardSideValue.value(g, 0, "M1W156", "w"));
        assertTrue(CardSideValue.value(g, 0, "M1W156", "b") > 0);
        assertEquals(0, CardSideValue.ratedGain(g, 0, "M1W156"));
        assertEquals(0, CardSideValue.value(g, 0, "M1F163", "b"));
        assertEquals(0, CardSideValue.ratedGain(g, 0, "M1F163"));
    }

    /** Every gain is finite and at least 0; the Sites an ISRU opens fall as the ISRU rises, all of them at ISRU 0. */
    @Test
    void gainsAndOpenShares() {
        GameState g = game();
        for (String deck : CardSideValue.RATED)
            for (CardDb.CardDef d : GameData.get().cards.deck(deck)) {
                double v = CardSideValue.ratedGain(g, 0, d.id);
                assertTrue(v >= 0 && Double.isFinite(v), d.id + " " + v);
            }
        assertEquals(1, CardSideValue.open(0));
        for (int r = 1; r <= 6; r++) assertTrue(CardSideValue.open(r) <= CardSideValue.open(r - 1));
        assertTrue(CardSideValue.open(1) < 1);
    }
}
