package com.hf4all.game.bot;

import com.hf4all.game.TestSupport;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.model.GameState;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * CT-01 (contracts session): a contract in an auction is valued by the plan framework's plan of the project "contract" on the position as if
 * won. Fixture: seed 66680 Y24 (m0+m1+m2+m4, noIsobank, noPromotionImplants), both Home Bernals anchored, no Factory yet.
 */
class ContractPlanTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    static BotParams params(boolean never) {
        BotParams p = BotParams.defaults();
        p.projects.enabled = true;
        p.projects.gw.enabled = true;
        p.projects.commit.enabled = true;
        p.contractPlans.enabled = true;
        p.contractPlans.never = never;
        return p;
    }

    static GameState fixture() throws Exception {
        return Json.read(Files.readString(Path.of("src/test/resources/fixtures/ct-s66680-y24.json")), GameState.class);
    }

    @Test
    void everyTopCardIsValuedAndTheOffArmNeverBids() throws Exception {
        GameState g = fixture();
        int me = g.current;
        GoalBot bot = new GoalBot(me, params(false), new InProcessRoutePlanner(params(false)), new DecisionLog(false));
        GoalBot off = new GoalBot(me, params(true), new InProcessRoutePlanner(params(true)), new DecisionLog(false));
        bot.valuingAllowed = true; // as in a real decision
        off.valuingAllowed = true;
        int ok = 0;
        for (Map.Entry<String, List<String>> d : g.contracts.decks.entrySet()) {
            if (d.getValue().isEmpty()) continue;
            String top = d.getValue().get(0);
            String side = Contracts.deckSide(g, d.getKey(), top);
            ContractEvaluator.Eval ev = bot.contractValue(g, top, side, 10);
            System.out.println("CT " + d.getKey() + ": " + ev.summary());
            assertNotNull(ev.why());
            if (ev.ok()) {
                ok++;
                assertTrue(ev.safeDeadline() >= ev.turnsTotal(), "the bid never below the plan's Turns");
                assertTrue(ev.utility() > bot.params.contractPlans.minValueVp);
            }
            assertFalse(off.contractValue(g, top, side, 10).ok(), "contracts off: never a bid");
        }
        System.out.println("CT ok " + ok);
        bot.log.writeTo(Path.of(System.getProperty("ct.log", "target/ct-plan.log")));
    }
}
