package com.hf4all.game.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.hf4all.planner.model.FuelStrip;
import org.junit.jupiter.api.Test;

/** The planner's F2b chit move ({@link FuelStrip#fuelStepsAfterCargo}) against the game's, over the whole strip. */
class FuelStripParityTest {

    @Test
    void thePlannerMovesTheChitsAsTheGameDoes() {
        for (int dry = 1; dry <= 23; dry++) {
            int dryStep = FuelStrip.stepsBetween(1, dry);
            for (int fuel = 0; dryStep + fuel <= FuelStrip.stepsBetween(1, FuelStrip.MAX_WET_MASS); fuel++) {
                for (int newDry = 1; newDry <= FuelStrip.MAX_WET_MASS; newDry++) {
                    int planner = FuelStrip.fuelStepsAfterCargo(dry, fuel, newDry);
                    if (FuelStrip.wetMassAt(dry, fuel) + newDry - dry > FuelStrip.MAX_WET_MASS) {
                        assertEquals(-1, planner, dry + "/" + fuel + " to " + newDry);
                        continue;
                    }
                    int wet = Math.max(FuelTrack.redShift(dryStep + fuel, newDry - dry), FuelStrip.stepsBetween(1, newDry));
                    assertEquals(wet - FuelStrip.stepsBetween(1, newDry), planner, dry + "/" + fuel + " to " + newDry);
                }
            }
        }
    }
}
