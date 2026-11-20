package com.hf4all.game.bot;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * DP-07 (dirtside.pathFillerWait): the second Bernal's step may take the Operation of an action that is not the committed plan's own -
 * never of one for our GW / TW or the contract (the user's rule of 2026-11-17). Round j5-s44217 P1 Y52-Y54: the Factory plan waited and its
 * free Operation went to "research a GW thruster" (kept), "cycle the thruster deck for a strong thrifty engine" and a boost for the Hand's
 * room (given up after the wait).
 */
class DirtsideFillerTest {

    private static MacroAction action(String label) { return new MacroAction(label, null, ops -> false, null, null); }

    @Test
    void theGwAndTheContractKeepTheirOperation() {
        assertTrue(GoalBot.keepsOperation(action("research a GW thruster")));
        assertTrue(GoalBot.keepsOperation(action("cycle the GW deck (research VISTA D-T Inertial Fusion to sell) toward a GW our Factory makes")));
        assertTrue(GoalBot.keepsOperation(action("boost [D-T Gun Fusion] to the Home Bernal").serving(List.of("gw-rocket"))));
        assertTrue(GoalBot.keepsOperation(action("boost the contract Mosquito").serving(List.of("contract"))));
    }

    @Test
    void aFillersChoiceGivesItsOperationUp() {
        assertFalse(GoalBot.keepsOperation(action("cycle the thruster deck for a strong thrifty engine")));
        assertFalse(GoalBot.keepsOperation(action("boost [Monatomic Plug Nozzle, Solar Stirling] to the Home Bernal (room in the Hand)")));
        assertFalse(GoalBot.keepsOperation(action("research Dumbo for a better rocket").serving(List.of("good-rocket"))));
    }
}
