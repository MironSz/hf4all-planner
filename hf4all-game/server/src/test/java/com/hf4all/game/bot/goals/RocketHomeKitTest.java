package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Stack;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 246 (expansion-09, HUB-02 round 17): seed 71417 g57 P0 Y52-Y60 - the Rocket and the Crew on our Factory on Elara with 13 fuel steps,
 * the next kit in the Hand. Away from the Bank no kit ship was priced: the kit's trip read as the flat estimate, cheaper than its real price
 * at the Bank with the fuel the way home leaves, so flying home read as a loss for the network and the Rocket stood there 8 years.
 */
class RocketHomeKitTest {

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
    void theRocketComingHomeBringsTheNextFactoryCloser() {
        GameState g = Json.read(TestSupport.fixture("g57-s71417-y54.json").toString(), GameState.class); // loop-games/g57-s71417/state-y54.json
        int me = 0;
        Stack r = g.players.get(me).stacks.rocket;
        assertEquals("1079", r.node);
        FactoryNetworkGoal away = goal();
        assertEquals(2, away.assess(g, me).stage());
        GameState home = away.homeView(g, me);
        assertNotNull(home, "a way home");
        Stack h = home.players.get(me).stacks.rocket;
        assertEquals(StateOps.bankNode(home.players.get(me)), h.node);
        assertTrue(FuelTrack.fuelSteps(h.fuel) < FuelTrack.fuelSteps(r.fuel), "the way home spends fuel");
        double d0 = away.distance(g, me);
        double d1 = goal().distance(home, me);
        assertTrue(d1 < d0, "the Rocket at the Bank is closer to the next Factory: " + d0 + " -> " + d1);
    }
}
