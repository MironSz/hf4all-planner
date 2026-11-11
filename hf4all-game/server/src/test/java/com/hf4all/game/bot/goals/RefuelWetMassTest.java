package com.hf4all.game.bot.goals;

import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.RuleError;
import com.hf4all.game.model.Fuel;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 235: a refuel where the craft stands puts all its FTs aboard as cargo, and the engine refuses it when the Wet Mass chit would pass
 * 32 on the red line (F3a). Seed 91215 g42 P1 Y58-Y76: Wet Mass 26, 7 FTs a Factory refuel. The bot read "1 refuel, then home", and the Crew
 * waited 18 years for refuels the engine refused.
 */
class RefuelWetMassTest {

    /** The engine's own F3a check: the FTs taken aboard as cargo ({@code setDry} on the red line). */
    private static boolean engineTakes(int dry, int wetStep, int fts) {
        Fuel f = new Fuel(dry, wetStep, "water");
        try {
            FuelTrack.setDry(f, dry + fts, "red");
            return true;
        } catch (RuleError e) {
            return false;
        }
    }

    @Test
    void aRefuelGainsFuelExactlyWhenTheEngineTakesItsFts() {
        for (int dry = 1; dry <= 20; dry++)
            for (int wetMass = dry; wetMass <= FuelTrack.MAX_MASS; wetMass++)
                for (int fts = 1; fts <= 8; fts++) {
                    int wetStep = FuelTrack.massToStep(wetMass);
                    int steps = wetStep - FuelTrack.massToStep(dry);
                    boolean gains = RocketKit.stepsAfterRefuels(steps, wetStep, fts, 1) > steps;
                    assertEquals(engineTakes(dry, wetStep, fts), gains, "dry " + dry + " wet mass " + wetMass + " fts " + fts);
                }
    }

    @Test
    void theG42RocketGetsNoFuelFromItsFactoryRefuel() {
        int wetStep = FuelTrack.massToStep(26);
        assertEquals(35, RocketKit.stepsAfterRefuels(35, wetStep, 7, 4), "26 + 7 passes 32: refused, no refuel adds fuel");
        assertTrue(RocketKit.stepsAfter(35, wetStep, 7) > 35, "while the capped Bank load still reads a gain");
    }

    @Test
    void theRefuelsStopAtTheFirstOneThatDoesNotFit() {
        int wetStep = FuelTrack.massToStep(10);
        assertEquals(RocketKit.stepsAfter(0, wetStep, 21), RocketKit.stepsAfterRefuels(0, wetStep, 7, 4), "10 + 7 + 7 + 7 = 31 fits, the fourth does not");
        assertEquals(RocketKit.stepsAfter(0, wetStep, 14), RocketKit.stepsAfterRefuels(0, wetStep, 7, 2), "two refuels as before");
    }
}
