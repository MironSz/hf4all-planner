package com.hf4all.game.bot;

import com.hf4all.game.TestSupport;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.model.GameState;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * OT-01 (opening-tempo): no contract before the Home Bernal is anchored ({@code opening.contractAfterHome}). Fixtures: m1-s60918 Y6 (m0+m1+m2+m4,
 * no Home Bernal yet) and ct-s66680 Y24 (both Home Bernals anchored).
 */
class OpeningContractTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    static BotParams params(boolean afterHome) {
        BotParams p = ContractPlanTest.params(false);
        p.opening.contractAfterHome = afterHome;
        return p;
    }

    private static GameState fixture(String name) { return Json.read(TestSupport.fixture(name).toString(), GameState.class); }

    @Test
    void noContractIsValuedBeforeTheHomeBernal() {
        GameState g = fixture("ot-s60918-y06.json");
        int me = g.current;
        assertFalse(BernalStack.hasHome(g.players.get(me)), "no Home Bernal yet");
        GoalBot on = new GoalBot(me, params(true), new InProcessRoutePlanner(params(true)), new DecisionLog(false));
        GoalBot off = new GoalBot(me, params(false), new InProcessRoutePlanner(params(false)), new DecisionLog(false));
        on.valuingAllowed = true;
        off.valuingAllowed = true;
        int tops = 0;
        for (Map.Entry<String, List<String>> d : g.contracts.decks.entrySet()) {
            if (d.getValue().isEmpty()) continue;
            String top = d.getValue().get(0);
            String side = Contracts.deckSide(g, d.getKey(), top);
            ContractEvaluator.Eval ev = on.contractValue(g, top, side, 10);
            assertFalse(ev.ok(), "no bid before the Home Bernal: " + ev.summary());
            assertTrue(ev.why().contains("first (opening.contractAfterHome"), ev.why());
            assertFalse(off.contractValue(g, top, side, 10).why().contains("first (opening.contractAfterHome"), "off by default: valued as before");
            tops++;
        }
        assertTrue(tops > 0);
    }

    @Test
    void withTheHomeBernalAnchoredContractsAreValuedAsBefore() {
        GameState g = fixture("ct-s66680-y24.json");
        int me = g.current;
        assertTrue(BernalStack.hasHome(g.players.get(me)));
        GoalBot on = new GoalBot(me, params(true), new InProcessRoutePlanner(params(true)), new DecisionLog(false));
        on.valuingAllowed = true;
        for (Map.Entry<String, List<String>> d : g.contracts.decks.entrySet()) {
            if (d.getValue().isEmpty()) continue;
            String top = d.getValue().get(0);
            assertFalse(on.contractValue(g, top, Contracts.deckSide(g, d.getKey(), top), 10).why().contains("first (opening.contractAfterHome"));
            break; // one plan is enough (each costs seconds)
        }
    }
}
