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

    /** A leaf whose distance falls by {@code perAqua} per Aqua, proposing a Fundraise; {@code group}: its {@link Goal#alternatives}. */
    private record Income(String id, String group, double perAqua) implements Goal {
        @Override public String alternatives() { return group; }
        @Override public boolean active(GameState g, int me) { return true; }
        @Override public double importance(GameState g, int me) { return 1; }
        @Override public double distance(GameState g, int me) { return perAqua * (100 - g.players.get(me).aquas); }
        @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) { return List.of(MacroAction.of("fundraise", this, Cmd.of("ops.fundraise", (Object) null))); }
    }

    private static GoalPlanner.Scored fundraise(GameState g, int me, Goal... goals) {
        return new GoalPlanner(BotParams.defaults(), null, null, null).plan(g, me, List.of(goals), null).turns().get(0).decisions().get(0).chosen();
    }

    @Test
    void ofAlternativeInstancesOnlyTheLargestGainCounts() {
        GameState g = FeaturesTest.game();
        int me = g.current;
        GoalPlanner.Scored apart = fundraise(g, me, new Income("a", "a", 2), new Income("b", "b", 1));
        assertEquals(java.util.Set.of("a", "b"), apart.contributions().keySet(), "different goals both count: " + apart);
        GoalPlanner.Scored alternatives = fundraise(g, me, new Income("a", "x", 2), new Income("b", "x", 1));
        assertEquals(java.util.Set.of("a"), alternatives.contributions().keySet(), "one action serves the alternatives once: " + alternatives);
        assertEquals(apart.contributions().get("a"), alternatives.score(), 1e-9);
    }

    /** A trip of stack {@code stack}: its distance falls by {@code gain} per Aqua (or rises, negative), proposing a Fundraise only with {@code proposes}. */
    private record Trip(String id, String stack, double gain, boolean proposes) implements Goal {
        @Override public String carries() { return stack; }
        @Override public boolean active(GameState g, int me) { return true; }
        @Override public double importance(GameState g, int me) { return 1; }
        @Override public double distance(GameState g, int me) { return 300 - gain * g.players.get(me).aquas; }
        @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) { return proposes ? List.of(MacroAction.of("fundraise", this, Cmd.of("ops.fundraise", (Object) null))) : List.of(); }
    }

    @Test
    void aMoveForOneTripOfAStackIsNotScoredOnItsOtherTrips() {
        GameState g = FeaturesTest.game();
        int me = g.current;
        Goal served = new Trip("served", "rocket", 2, true), taxed = new Trip("taxed", "rocket", -1, false), paid = new Trip("paid", "rocket", 5, false), other = new Trip("other", "kalpana", -1, false);
        GoalPlanner.Scored s = fundraise(g, me, served, taxed, paid, other);
        assertEquals(java.util.Set.of("served", "other"), s.contributions().keySet(), "its own trip and another stack's count, no matter the sign: " + s);

        GoalPlanner.Scored untouched = fundraise(g, me, new Income("money", "money", 2), new Trip("taxed", "rocket", -1, false));
        assertTrue(untouched.contributions().containsKey("taxed"), "an action that serves no trip of the stack still sees what it costs it: " + untouched);

        BotParams full = BotParams.defaults();
        full.planner.foreignFlightWeight = 1;
        GoalPlanner.Scored weighted = new GoalPlanner(full, null, null, null).plan(g, me, List.of(served, taxed), null).turns().get(0).decisions().get(0).chosen();
        assertEquals(java.util.Set.of("served", "taxed"), weighted.contributions().keySet(), "the weight is the parameter's: " + weighted);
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
