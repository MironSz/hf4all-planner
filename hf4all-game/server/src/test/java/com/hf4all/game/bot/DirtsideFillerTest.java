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
 * <p>DP-07b: nor of one for the Factories, their kit or the Rocket's upgrades (d9-s84815 P0 Y40: an ET production into the factory kit given
 * up); and a step that only turns the decks over takes a spare Operation alone (d9-s95556 P1 Y47-Y60: nine Bernals researched and sold).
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
    }

    @Test
    void theFactoriesAndTheRocketsUpgradesKeepTheirOperation() {
        assertTrue(GoalBot.keepsOperation(action("research Dumbo for a better rocket").serving(List.of("good-rocket"))));
        assertTrue(GoalBot.keepsOperation(action("ET-produce Nanobot into the Rocket: a better factory kit [MET Steamer, Supercritical Drying]")));
        assertTrue(GoalBot.keepsOperation(action("boost [Solar Stirling] to the Home Bernal").serving(List.of("factory-network"))));
    }

    @Test
    void aStepThatOnlyTurnsTheDecksIsAChurnStep() {
        assertTrue(GoalBot.churnStep(action("sell L2 Collimator Bernal")));
        assertTrue(GoalBot.churnStep(action("sell hand 3 (Mass Driver, spare: room for the second Bernal's research)")));
        assertTrue(GoalBot.churnStep(action("the second Bernal's card: no Factory of ours promotes SSO Diplomatic, cycled toward one that does - cycle the bernal deck (research SSO Diplomatic to sell)")));
        assertTrue(GoalBot.churnStep(action("cycle the radiator deck past ETHER Charged Dust: the second Bernal's radiator")));
        assertFalse(GoalBot.churnStep(action("the second Bernal's card: discard [Rankine Solar Dynamic] and research L4 Antimatter Factory")));
        assertFalse(GoalBot.churnStep(action("boost a reactor into the second Bernal")));
        assertFalse(GoalBot.churnStep(action("construct the second Bernal at the Home Bernal")));
    }
}
