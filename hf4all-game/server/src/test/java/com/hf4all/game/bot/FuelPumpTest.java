package com.hf4all.game.bot;

import com.hf4all.game.TestSupport;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** sim-vs-real 03: the whole FTs of a tank filled to the end of the Fuel Strip (seed 87247 g18 replay: the count looped for ever). */
class FuelPumpTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    @Test
    void aTankFilledToTheLastStepHasAFiniteNumberOfWholeFts() {
        for (int dry = 1; dry <= 20; dry++) {
            Stack s = Stack.at("91");
            s.fuel = FuelTrack.create(dry);
            s.fuel.grade = "water";
            s.fuel.wet = FuelTrack.MAX_STEP;
            int d = dry;
            int n = assertTimeoutPreemptively(Duration.ofSeconds(2), () -> FuelPump.wholeFts(s), "dry " + d);
            assertEquals(Math.max(0, FuelTrack.MAX_MASS - Math.max(dry, s.fuel.dry)), n, "dry " + dry + ": the Dry Mass chit walks to the end of the Strip");
        }
    }

    @Test
    void aPartTankCountsTheFtsItsWetMassAllows() {
        Stack s = Stack.at("91");
        s.fuel = FuelTrack.create(5);
        FuelTrack.addFuel(s.fuel, 3, "water");
        int n = FuelPump.wholeFts(s);
        assertTrue(n >= 0 && s.fuel.wet >= FuelTrack.massToStep(s.fuel.dry + n) && s.fuel.wet < FuelTrack.massToStep(s.fuel.dry + n + 1), "n " + n);
    }
}
