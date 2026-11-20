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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * DP-06 (dirtside.pathFundraise): loop round d7-s64369, state-y60. P0's second Bernal stands at the Home Bernal (Lagrange #91) with its
 * supports short of a generator; "boost a generator into the second Bernal" is asked with 5 Aquas held, the boost leaf proposes nothing
 * and the way read "no step" for 7 Turns. The Aquas the paid step lacks are what the Fundraise is taken for.
 */
class DirtsideFundraiseTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();
    static { PARAMS.dirtside.pathEnabled = true; PARAMS.dirtside.pathBuilt = true; PARAMS.dirtside.pathFundraise = true; }

    private static GameState load(String name) throws Exception {
        GameState g = Json.read(new String(DirtsideFundraiseTest.class.getClassLoader().getResourceAsStream("fixtures/" + name).readAllBytes(),
                StandardCharsets.UTF_8), GameState.class);
        g.pending = null;
        g.current = 0;
        return g;
    }

    private static DirtsideBernalGoal goal(GoalPlanner planner) {
        DirtsideBernalGoal goal = new DirtsideBernalGoal(PARAMS);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(goal));
        goal.begin(planner.context());
        return goal;
    }

    @Test
    void theSupportsBoostShortOfAquasIsReadAsTheAquasItLacks() throws Exception {
        GameState g = load("dirtside-short-y60.json");
        int me = 0;
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        DirtsideBernalGoal goal = goal(planner);
        assertEquals("supported", goal.stagesLeft(g, me).get(0));
        int shortBy = goal.aquasShort(g, me);
        assertTrue(shortBy > 0, "5 Aquas do not pay the generator's boost into the second Bernal (short by " + shortBy + ")");

        GameState richer = Json.copy(g, GameState.class);
        richer.players.get(me).aquas += shortBy;
        assertEquals(0, goal.aquasShort(richer, me), "with the Aquas it lacked the boost is paid for");
    }
}
