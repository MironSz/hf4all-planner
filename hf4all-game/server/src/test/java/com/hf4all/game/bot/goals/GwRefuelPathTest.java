package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.model.GameState;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * FW-13 (framework scenario 2c, 2026-11-14): P1's Rocket with the non-Operational Amat-catalyzed Fission-fusion on our Ganymede Factory
 * (Size 9), its exotic reactor made only at our Io: Gish Bar Mons Factory (#615). Io needs ~22 water steps; the Rocket holds few and the
 * Factory's water refuel gives 7 FTs - more refuels than the old look-ahead of 4. With the projects' plans on: the trip is seen (with its
 * refuels), the GW model reads the full path, and stuck-ship leaves the Rocket alone (it wrote it off at Y52 before).
 */
class GwRefuelPathTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState load() throws Exception {
        GameState g = Json.read(new String(GwRefuelPathTest.class.getClassLoader().getResourceAsStream("fixtures/gw-scn2c-y52.json").readAllBytes(),
                StandardCharsets.UTF_8), GameState.class);
        g.pending = null;
        g.current = 1;
        return g;
    }

    private static GwRocketGoal goal(GoalPlanner planner, BotParams params) {
        GwRocketGoal goal = new GwRocketGoal(params);
        StuckShipGoal stuck = new StuckShipGoal("rocket", params);
        Goals.registerFactories(planner, params);
        planner.begin(List.of(goal, stuck));
        goal.begin(planner.context());
        stuck.begin(planner.context());
        return goal;
    }

    @Test
    void withThePlansOnTheTripToTheSupportIsSeenWithItsRefuelsAndTheRocketIsNotWrittenOff() throws Exception {
        GameState g = load();
        int me = 1;
        BotParams params = BotParams.defaults();
        params.projects.gw.enabled = true;
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        GwRocketGoal gw = goal(planner, params);
        assertEquals("rocket", GwRocketGoal.gwStack(g, me), "the GW is in the Rocket");
        assertFalse(GwRocketGoal.operational(g, me), "not Operational yet");
        GwRocketGoal.Trip trip = gw.tripTo(g, me, List.of("615"));
        assertNotNull(trip, "the trip to Io is seen");
        assertTrue(trip.refuels() > 0, "after refuels at Ganymede: " + trip.refuels());
        GwProject.Eta e = gw.eta(g, me);
        assertTrue(e.open() && e.full(), "the full path: " + e.line());
        assertFalse(StuckShipGoal.stuck(g, me, planner.context(), "rocket", params), "the GW Rocket on its full path is not stuck");
    }

    @Test
    void withThePlansOffTheOldLookAheadSeesNoTrip() throws Exception {
        GameState g = load();
        int me = 1;
        BotParams params = BotParams.defaults();
        params.projects.gw.enabled = false;
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        GwRocketGoal gw = goal(planner, params);
        assertNull(gw.tripTo(g, me, List.of("615")), "four refuels do not reach Io (the base bot's reading)");
    }
}
