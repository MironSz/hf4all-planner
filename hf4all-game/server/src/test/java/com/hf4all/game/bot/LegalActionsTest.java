package com.hf4all.game.bot;

import com.hf4all.game.TestSupport;
import com.hf4all.game.model.GameState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Layer 6: the legal commands of a Turn, confirmed by the engine. */
class LegalActionsTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    static boolean has(List<LegalActions.Action> as, String cmd, String firstArg) {
        for (LegalActions.Action a : as) if (a.cmd().cmd().equals(cmd) && (firstArg == null || firstArg.equals(a.cmd().str(0)))) return true;
        return false;
    }

    @Test
    void theFirstTurnOffersTheOpeningMoves() {
        GameState g = FeaturesTest.game();
        List<LegalActions.Action> as = LegalActions.list(g);
        assertTrue(has(as, "events.endTurn", null));
        assertTrue(has(as, "ops.fundraise", null), "Module 0: Fundraise, not Income");
        assertFalse(has(as, "ops.income", null));
        assertTrue(has(as, "ops.startAuction", "bernal"));
        assertTrue(has(as, "ops.startAuction", "thruster"));
        assertFalse(has(as, "ops.sellHand", null), "nothing in the Hand");
        assertFalse(has(as, "movement.start", null), "no Rocket");
        assertTrue(has(as, "actions.transfer", "leo"), "the Crew can form a Rocket in LEO");
        assertFalse(has(as, "contracts.startAuction", null), "the contract step needs a Fundraise first");
        // Every listed command is accepted by the engine on a copy.
        for (LegalActions.Action a : as) if (!a.kind().contains("dice")) assertTrue(Sim.refusal(g, a.cmd()) == null, a.cmd().toString());
    }

    @Test
    void afterAnOperationOnlyFreeActionsAndTheTurnEndRemain() {
        GameState g = FeaturesTest.game();
        g.turn.op = "fundraise";
        List<LegalActions.Action> as = LegalActions.list(g);
        assertTrue(has(as, "events.endTurn", null));
        assertFalse(has(as, "ops.fundraise", null));
        assertFalse(has(as, "ops.startAuction", null));
        assertTrue(has(as, "contracts.abandon", null) || has(as, "contracts.startAuction", null), "the contract step of the Fundraise");
    }
}
