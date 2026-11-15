package com.hf4all.game.bot.goals;

import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * FW-05 (framework, 2026-11-15): StuckShipGoal.fuelAsFts and RescueLeaf.fuelToFts counted FTs with
 * {@code while (wet >= massToStep(dry + n + 1)) n++}, which never ends on a full Fuel Strip (massToStep saturates at Wet Mass 32);
 * g84 from Y48 hung for hours in a ShipSwapLeaf planner trial. Both loops now stop at FuelTrack.MAX_MASS, like FuelPump.wholeFts.
 */
class FullStripFtsTest {

    @Test
    void aFullStripGivesAFiniteFtCount() throws Exception {
        Method m = StuckShipGoal.class.getDeclaredMethod("fuelAsFts", Stack.class);
        m.setAccessible(true);
        for (int dry = 1; dry <= 20; dry++) {
            Stack s = Stack.at("91");
            s.fuel = FuelTrack.create(dry);
            s.fuel.grade = "water";
            s.fuel.wet = FuelTrack.MAX_STEP;
            int d = dry;
            int n = assertTimeoutPreemptively(Duration.ofSeconds(2), () -> (Integer) m.invoke(null, s), "dry " + d);
            assertEquals(Math.max(0, FuelTrack.MAX_MASS - s.fuel.dry), n, "dry " + dry + ": the Dry Mass chit walks to the end of the Strip");
        }
    }
}
