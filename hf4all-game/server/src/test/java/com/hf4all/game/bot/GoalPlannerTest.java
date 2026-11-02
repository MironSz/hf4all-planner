package com.hf4all.game.bot;

import com.hf4all.game.TestSupport;
import com.hf4all.game.model.GameState;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

/** The greedy goal planner on a dry simulation: a 10-Turn plan, scored by the goals' distances, the real game untouched. */
class GoalPlannerTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    @Test
    void anAquasGoalPlansTenTurnsOfIncome() {
        GameState g = FeaturesTest.game();
        int me = g.current;
        BotParams params = BotParams.defaults();
        String before = Json.write(g);
        DecisionLog log = new DecisionLog();
        com.hf4all.game.bot.goals.leaf.AquasLeaf goal = new com.hf4all.game.bot.goals.leaf.AquasLeaf(30, params);
        GoalPlanner planner = new GoalPlanner(params, null, null, log);
        GoalPlanner.Plan plan = planner.plan(g, me, List.of(goal), null);
        assertNull(plan.stopped(), "the plan ran its horizon");
        assertEquals(10, plan.turns().size());
        assertTrue(plan.turns().get(0).macroActions().stream().anyMatch(a -> a.label().equals("fundraise") || a.label().contains(" to sell")),
                "the first Turn takes an income (a Fundraise or a research to sell): " + plan.turns().get(0).macroActions());
        assertTrue(plan.finalDistances().get(goal.id()) < plan.initialDistances().get(goal.id()), "closer to 30 Aquas: " + plan.initialDistances() + " -> " + plan.finalDistances());
        assertEquals(before, Json.write(g), "the real game is untouched");
        String text = log.text();
        assertTrue(text.contains("plan: 10 Turns"), text);
        assertTrue(text.contains("* 1 "), "the chosen candidate is marked: " + text);
        assertTrue(text.contains("fundraise"), "the Fundraise is a candidate: " + text);
        assertTrue(text.contains(goal.id() + " +"), "the goal's contribution is on the candidate line: " + text);
        assertTrue(text.contains("nothing"), "the candidate nothing is logged");
        assertFalse(text.contains("REFUSED"));
    }

    @Test
    void theContinuationBonusRaisesTheLastGoal() {
        BotParams params = BotParams.defaults();
        GameState g = FeaturesTest.game();
        com.hf4all.game.bot.goals.leaf.AquasLeaf goal = new com.hf4all.game.bot.goals.leaf.AquasLeaf(30, params);
        GoalPlanner planner = new GoalPlanner(params, null, null, null);
        double own = planner.importances(g, 0, List.of(goal), null).get(goal.id());
        assertEquals(1.0, own, 1e-9, "the only goal: the whole unit sum");
        assertEquals(own * (1 + params.planner.continuationBonus), planner.importances(g, 0, List.of(goal), goal).get(goal.id()), 1e-9,
                "the bonus is a share of the continued goal's own importance");
    }

    /** The deck tops after the top card of {@code deck} went to the bottom (a new card shows). */
    private static java.util.Set<String> withNewTop(GameState g, String deck) {
        GameState c = com.hf4all.game.bot.Sim.copy(g);
        List<String> d = c.decks.get(deck);
        d.add(d.remove(0));
        return Simulator.visibleTops(c);
    }

    @Test
    void aStoredPlanSurvivesANewTopOnADeckItDoesNotUse() {
        GameState g = FeaturesTest.game();
        int me = g.current;
        g.players.get(me).hand.clear();
        g.players.get(me).aquas = 2;
        BotParams params = BotParams.defaults();
        GoalPlanner.Plan plan = new GoalPlanner(params, null, null, null).plan(g, me, List.of(new com.hf4all.game.bot.goals.leaf.AquasLeaf(params)), null);
        assertFalse(plan.usedDecks().isEmpty(), "the plan researches: " + plan.turns().get(0).macroActions());
        String used = plan.usedDecks().iterator().next();
        String unused = null;
        for (String d : com.hf4all.game.engine.StateOps.patentDecks(g)) if (!plan.usedDecks().contains(d) && g.decks.get(d) != null && g.decks.get(d).size() > 1) { unused = d; break; }
        java.util.Set<String> a = GoalBot.changedDecks(plan.visibleTops(), withNewTop(g, unused));
        assertEquals(java.util.Set.of(unused), a);
        a.retainAll(plan.usedDecks());
        assertTrue(a.isEmpty(), "a new top on " + unused + " keeps the plan");
        java.util.Set<String> b = GoalBot.changedDecks(plan.visibleTops(), withNewTop(g, used));
        b.retainAll(plan.usedDecks());
        assertEquals(java.util.Set.of(used), b, "a new top on " + used + " drops it");
    }
}
