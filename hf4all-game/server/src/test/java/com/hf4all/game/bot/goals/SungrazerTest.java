package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.model.GameState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 171 (expansion-02): the Kreutz Sungrazer melts its Factory and the stacks on it when the yellow season ends. Seed 95254 loop g25
 * P1 (8ac4803): Factories made there at Y53 and Y64 (cycle space 5 and 4) were lost at the year-ends of Y54 and Y66, with the Crew's Rocket.
 */
class SungrazerTest {

    private static final BotParams PARAMS = BotParams.defaults();

    @BeforeAll
    static void data() { TestSupport.data(); }

    @Test
    void thePerihelionComesAtTheEndOfTheYellowSeason() {
        GameState g = FactoryNetworkGoalTest.home();
        g.cyclePos = 5; // Y54 of g25 (the Y48 dump stands on space 11)
        assertEquals(0, Sungrazer.yearsToMelt(g), "Y54: it melts at this year's end");
        g.cyclePos = 4; // Y53
        assertEquals(1, Sungrazer.yearsToMelt(g));
        g.cyclePos = 6;
        assertEquals(11, Sungrazer.yearsToMelt(g), "just after a perihelion the next is a cycle away");
    }

    @Test
    void itIsTheLeastWantedSiteAndPaysAHugePenaltyWhileItStillMelts() {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        String kreutz = Sungrazer.node();
        assertNotNull(kreutz);
        g.year = 53; // g25 P1's industrialization: lost at the end of the next year
        g.cyclePos = 4;
        assertFalse(Sungrazer.factoryLasts(g));
        java.util.Map<String, Double> want = new FactoryNetworkGoal(PARAMS).siteMap(g, me, null);
        assertTrue(want.containsKey(kreutz), "still a last resort");
        for (java.util.Map.Entry<String, Double> e : want.entrySet())
            if (!e.getKey().equals(kreutz)) assertTrue(want.get(kreutz) < e.getValue(), "the lowest want of all: " + e);
        assertEquals(Sungrazer.PENALTY, Sungrazer.penalty(g, kreutz), 1e-9, "the huge penalty while a perihelion comes");
        assertTrue(Sungrazer.PENALTY >= 20, "huge: more than any Site's price");
        String other = want.keySet().iterator().next();
        assertEquals(0, Sungrazer.penalty(g, other), 1e-9, "no other Site pays it");
        g.year = g.config.cycles * 12 - 5; // after the last perihelion
        g.cyclePos = 6;
        assertTrue(Sungrazer.factoryLasts(g));
        assertEquals(0, Sungrazer.penalty(g, kreutz), 1e-9, "after the last perihelion its Factory stands at the end");
    }
}
