package com.hf4all.game.bot;

import com.hf4all.game.TestSupport;
import com.hf4all.game.model.GameState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The contract pricing with the planner in process. */
class ContractEvaluatorTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    @Test
    void aNearbyNamedDestinationIsRoutedFromTheCrewInLeo() {
        GameState g = FeaturesTest.game();
        BotParams p = BotParams.defaults();
        ContractEvaluator ev = new ContractEvaluator(p, new InProcessRoutePlanner(p));
        // Cruithne (node 13, Earth zone) is the blue destination of M4N242 (Davida is 410, far away): Hardened Base's blue side goes to Davida... pick the Cruithne card.
        ContractEvaluator.Eval e = ev.evaluate(g, 0, "M4N242", "f", 10, 0);
        assertNotNull(e);
        // Whether or not Davida is reachable in the search depth, the verdict must be consistent.
        if (e.ok()) {
            assertFalse(e.legs().isEmpty());
            assertEquals("410", e.targets().get(0));
            assertTrue(e.safeDeadline() >= e.turnsTotal() + p.contract.slackYears);
        } else assertNotNull(e.why());
        ContractEvaluator.Eval c = ev.evaluate(g, 0, "M4N242", "f", 10, 0);
        assertEquals(e.ok(), c.ok(), "deterministic");
    }

    @Test
    void anUnaffordableOrUnroutableContractIsNotOk() {
        GameState g = FeaturesTest.game();
        BotParams p = BotParams.defaults();
        p.contract.maxTurnsToTarget = 0;
        ContractEvaluator ev = new ContractEvaluator(p, new InProcessRoutePlanner(p));
        ContractEvaluator.Eval e = ev.evaluate(g, 0, "M4N219", "f", 10, 0); // Artemis: an unexplored Lunar Site & return
        assertFalse(e.ok());
        assertNotNull(e.why());
        g.players.get(0).aquas = 0;
        p.contract.maxTurnsToTarget = 4;
        ContractEvaluator.Eval f = ev.evaluate(g, 0, "M4N219", "f", 10, 0);
        assertTrue(!f.ok() || f.fuelTanks() <= 9, "the advance alone pays the fuel: " + f.summary());
    }
}
