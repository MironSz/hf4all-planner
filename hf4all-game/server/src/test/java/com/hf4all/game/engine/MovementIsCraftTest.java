package com.hf4all.game.engine;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * FW-01 (hub, 2026-11-13): GoalPlanner.standingFlares asked the engine of an Outpost; Movement.resolveCraft threw
 * "No such Spacecraft: out1." and ended the game (seed 36509 g87 from state-y48, Y62). The flare check now skips the stacks
 * {@link Movement#isCraft} rejects.
 */
class MovementIsCraftTest {

    @Test
    void outpostsAndLeoAreNoSpacecraftTheRocketIs() {
        assertTrue(Movement.isCraft(null), "null is the Rocket");
        assertTrue(Movement.isCraft("rocket"));
        assertFalse(Movement.isCraft("out1"));
        assertFalse(Movement.isCraft("out2"));
        assertFalse(Movement.isCraft("leo"));
        assertThrows(RuleError.class, () -> Movement.resolveCraft("out1"), "resolveCraft still refuses an Outpost");
    }
}
