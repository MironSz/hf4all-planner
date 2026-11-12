package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.model.GameState;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 313 (expansion-19, the user's rule of 2026-11-12): the type plan. A type we already have a Factory of adds no new Black-Sides; the
 * plan keeps its type until another beats it by planMargin. Seed 54290 (loop g94) Y48: P1 holds Factories of C and M; the rocket goal's own wish
 * still asked for C, a duplicate.
 */
class TypePlanTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    @Test
    void aTypeWeHaveScoresNoUpgradeAndThePlanTakesANewOne() {
        int me = 1;
        GameState g = Sim.asCurrent(Json.read(TestSupport.fixture("g94-s54290-y48.json").toString(), GameState.class), me); // loop-games/g94-s54290/state-y48.json
        BotParams params = BotParams.defaults();
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        List<Goal> goals = Goals.standard(params);
        planner.begin(goals);
        FactoryNetworkGoal net = null;
        for (Goal x : goals) if (x instanceof FactoryNetworkGoal fn) net = fn;
        assertTrue(FactoryNetworkGoal.ownsFactory(g, me, "C") != null && FactoryNetworkGoal.ownsFactory(g, me, "M") != null, "Factories of C and M");
        Map<String, Double> s = TypePlan.scores(g, me, planner.context(), params);
        assertTrue(s.get("C") <= 0 && s.get("M") <= 0, "our types score nothing to make: " + s);
        String plan = net.planType(g, me);
        assertTrue(!"C".equals(plan) && !"M".equals(plan), "a new type: " + plan + " " + s);
        assertEquals(plan, net.wantedType(g, me), "the network wants the plan's type");
    }

    @Test
    void thePlanSwitchesOnlyByTheMargin() {
        Map<String, Double> s = new LinkedHashMap<>();
        s.put("C", 3.0);
        s.put("V", 3.6);
        assertEquals("V", TypePlan.choose(s, null, 1.0), "no plan yet: the best");
        assertEquals("C", TypePlan.choose(s, "C", 1.0), "0.6 better is no reason to switch");
        s.put("V", 4.1);
        assertEquals("V", TypePlan.choose(s, "C", 1.0), "1.1 better switches");
        s.remove("C");
        assertEquals("V", TypePlan.choose(s, "C", 1.0), "a type with no open Site left is dropped");
    }
}
