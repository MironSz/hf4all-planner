package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.model.GameState;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 227 (expansion-06, HUB-02): seed 50103 g45 P0 Y65-Y72 - the laser kit's Rocket on Radiation Belt #95 with 5 fuel steps, Luna
 * (Shackleton, Size 9) in the laser's reach but no landing on it on that fuel. Read by thrust alone it was a sure Size 6: the network asked
 * for that prospect only and the plan scored it below nothing every Turn, so the kit stood there 8 years.
 */
class HubFuelTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    @Test
    void aHubWithNoLandingOnTheFuelAboardIsNoHub() {
        GameState g = Json.read(TestSupport.fixture("g45-s50103-y66.json").toString(), GameState.class); // loop-games/g45-s50103/state-y66.json
        int me = 0;
        assertEquals("95", g.players.get(me).stacks.rocket.node);
        assertEquals(0, (int) g.firstPlayer, "Luna is ours to prospect");
        BotParams params = BotParams.defaults();
        FactoryNetworkGoal goal = new FactoryNetworkGoal(params);
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        planner.begin(List.of(new HomeBernalGoal(params), goal, new GoodRocketGoal(params)));
        FactoryNetworkGoal.Assessment a = goal.assess(g, me);
        assertNotEquals(4, a.stage(), "no prospect from #95: " + a.detail());
        assertTrue(a.detail().startsWith("fly the kit to"), a.detail());
    }
}
