package com.hf4all.game.bot;

import com.hf4all.game.TestSupport;
import com.hf4all.game.data.GameData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 162 (seed 23 P1 Y38, the last blue year): a route's later leg is checked against the season of the Turn it is flown in - the Venus flyby
 * #33 is open only in blue (H8c).
 */
class SeasonLegsTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static boolean blue(int pos) { return "blue".equalsIgnoreCase(GameData.get().rules.seasonAt(((pos % 12) + 12) % 12)); }

    /** A Sunspot space whose season is blue ({@code nextBlue}: the next one's too, or not). */
    private static int bluePos(boolean nextBlue) {
        for (int p = 0; p < 12; p++) if (blue(p) && blue(p + 1) == nextBlue) return p;
        throw new AssertionError("no such Sunspot space");
    }

    private static RoutePlan.Leg leg(int turn, String from, String... steps) {
        return new RoutePlan.Leg(turn, from, 0, false, 0, List.of(steps), steps[steps.length - 1], 0, 0);
    }

    @Test
    void aLaterLegOverTheVenusFlybyNeedsBlueInItsOwnTurn() {
        RoutePlan later = new RoutePlan("1", "38", 2, 0, 0, 0, 0, List.of(leg(1, "1", "7"), leg(2, "7", "33", "38")));
        assertFalse(GoalContext.legsOpen(later, bluePos(false)), "the second Turn is not blue");
        assertTrue(GoalContext.legsOpen(later, bluePos(true)), "both Turns blue");
        RoutePlan first = new RoutePlan("1", "38", 1, 0, 0, 0, 0, List.of(leg(1, "1", "7", "33", "38")));
        assertTrue(GoalContext.legsOpen(first, bluePos(false)), "the flyby in the last blue Turn");
    }
}
