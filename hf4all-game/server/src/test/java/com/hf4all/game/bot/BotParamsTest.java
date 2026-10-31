package com.hf4all.game.bot;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The parameter file: the starting values of WNIOSKI-GRA3 and the round trip through JSON. */
class BotParamsTest {

    @Test
    void theBundledDefaultsFollowWnioski() {
        BotParams p = BotParams.defaults();
        assertEquals(7, p.homeBernal.maxYear, "Home Bernal anchored by year 7 (WNIOSKI 1)");
        assertEquals("91", p.homeBernal.homeOrbits.get(0), "Cycler first");
        assertEquals("80", p.homeBernal.homeOrbits.get(1), "L1 second");
        assertFalse(p.contract.loanAllowed, "the advance is not a loan (WNIOSKI 4)");
        assertEquals(0.0, p.hazard.maxPWithoutFinao, "never roll with the last ship (WNIOSKI 11)");
        assertEquals(1, p.hand.maxCardsYellowEven, "WNIOSKI 12");
        assertEquals(12, p.endgame.years, "WNIOSKI 17");
        assertEquals("off", p.terawatt.mode);
        assertTrue(p.weights.vp > 0 && p.weights.turn > 0 && p.weights.aqua > 0 && p.weights.risk > 0);
    }

    @Test
    void aPartialFileKeepsTheDefaults() {
        BotParams p = BotParams.parse("{\"contract\": {\"maxTurnsToTarget\": 2}, \"weights\": {\"vp\": 2.5}}");
        assertEquals(2, p.contract.maxTurnsToTarget);
        assertEquals(2.5, p.weights.vp);
        assertEquals(BotParams.defaults().homeBernal.maxYear, p.homeBernal.maxYear);
        BotParams back = BotParams.parse(p.toJson());
        assertEquals(2, back.contract.maxTurnsToTarget);
    }

    @Test
    void configurationKeysAreNotTunable() {
        BotParams p = BotParams.defaults();
        assertFalse(p.isTunable("planner.horizon"));
        assertFalse(p.isTunable("goals.maxProposals"));
        assertTrue(p.isTunable("weights.turn"));
        assertEquals(10, p.planner.horizon);
        assertEquals(3, p.goals.maxProposals);
    }
}
