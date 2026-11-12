package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.Routes;
import com.hf4all.game.data.GameData;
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
 * Change 268 (expansion-10): seed 1451 g69 P0 Y45 - the laser kit's Rocket at Hohmann #523 with 5 fuel steps, on the route to Lagrange #646 (Helene,
 * Dione) it was launched on, which arrives there with no fuel left. In the plan the remembered hub read a Q of 0 (no landing on that fuel) and was
 * dropped; the fresh search chose another hub year by year and the flight off the remembered route paid its switch (Y45-Y50; with the change the
 * replay from state-y42 holds #646, arrives Y49 and builds Dione Y52, was Y54). At the hub the step after the prospect is Helene's ISRU refuel for
 * the Claim on Dione: the trip goes on.
 */
class HubRefuelStepTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    @Test
    void theStepAfterTheHubRefuelsForTheClaim() {
        GameState g = Json.read(TestSupport.fixture("g69-s1451-y45.json").toString(), GameState.class); // loop-games/g69-s1451/state-y42.json resumed to Y45
        int me = 0;
        Stack r = g.players.get(me).stacks.rocket;
        assertEquals("523", r.node);
        BotParams params = BotParams.defaults();
        FactoryNetworkGoal goal = new FactoryNetworkGoal(params);
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        planner.begin(List.of(new HomeBernalGoal(params), goal, new GoodRocketGoal(params)));
        GoalContext ctx = planner.context();
        RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
        assertNotNull(ship);
        Routes rt = RocketKit.routesTo(ctx, ship, r.node, ship.fuelSteps(), g.cyclePos, "646");
        assertNotNull(rt, "a route to Lagrange #646 on the fuel aboard");
        RoutePlan rest = null;
        for (RoutePlan c : rt.all("646")) if (c.fuelLeft == 0 && (rest == null || c.turns < rest.turns)) rest = c;
        assertNotNull(rest, "a route that leaves no fuel at the hub");
        FactoryKitGoal.Kit kit = FactoryKitGoal.kitIn(g, me, r, GameData.get().map.zoneOf(r.node));
        assertNotNull(kit, "the kit aboard");
        ProspectOdds.Reading wide = ProspectOdds.planned(g, me, kit, r.cards).read("646", FactoryNetworkGoal.byThrust(ship));
        assertTrue(wide.targets().containsAll(List.of("644", "658")), "Dione and Helene in the laser's reach: " + wide.targets());
        Double step = goal.stepAfterHub(g, me, rest, wide);
        assertNotNull(step, "the step after the prospect goes on to the Claim");
        assertTrue(step > 0, "and is priced: " + step);
    }
}
