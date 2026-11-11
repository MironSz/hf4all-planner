package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Site;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 234 (expansion-07, HUB-02): seed 50103 g51 P0 Y51-Y80 - the laser kit's Rocket at Lagrange #1061 with 0 fuel steps, the Jupiter
 * Sites a leg away. The hub's stage 4 priced the landing after the prospect a bare Turn, the Claim's stage 3 the one-way landing that
 * strands the Crew: the prospect raised the distance (2.03 -> 3.10), the plan never took it and the kit stood there 30 years.
 */
class HubLandingTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static FactoryNetworkGoal goal() {
        BotParams params = BotParams.defaults();
        FactoryNetworkGoal goal = new FactoryNetworkGoal(params);
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        planner.begin(List.of(new HomeBernalGoal(params), goal, new GoodRocketGoal(params)));
        return goal;
    }

    @Test
    void theProspectFromTheHubBringsTheFactoryCloser() {
        GameState g = Json.read(TestSupport.fixture("g51-s50103-y54.json").toString(), GameState.class); // loop-games/g51-s50103/state-y54.json
        int me = 0;
        assertEquals("1061", g.players.get(me).stacks.rocket.node);
        FactoryNetworkGoal before = goal();
        FactoryNetworkGoal.Assessment a = before.assess(g, me);
        assertEquals(4, a.stage(), a.detail());
        double d0 = before.distance(g, me);
        GameState claimed = Json.read(TestSupport.fixture("g51-s50103-y54.json").toString(), GameState.class);
        Site s = new Site();
        s.claim = me;
        claimed.sites.put("1078", s); // Himalia, the best of the laser's targets
        FactoryNetworkGoal after = goal();
        assertEquals(3, after.assess(claimed, me).stage(), after.assess(claimed, me).detail());
        double d1 = after.distance(claimed, me);
        assertTrue(d1 < d0, "the Claim brings the Factory closer: " + d0 + " -> " + d1);
    }
}
