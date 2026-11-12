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

    /** A leaf whose distance falls by {@code perAqua} per Aqua, proposing a Fundraise for itself and goals {@code a} and {@code b}; {@code group}: its {@link Goal#alternatives}. */
    private record Income(String id, String group, double perAqua) implements Goal {
        @Override public String alternatives() { return group; }
        @Override public boolean active(GameState g, int me) { return true; }
        @Override public double importance(GameState g, int me) { return 1; }
        @Override public double distance(GameState g, int me) { return perAqua * (100 - g.players.get(me).aquas); }
        @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) { return List.of(MacroAction.of("fundraise", this, Cmd.of("ops.fundraise", (Object) null)).serving(List.of("a", "b"))); }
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

    /** A goal whose distance falls by {@code gain} per Aqua (or rises, negative), proposing a Fundraise only with {@code proposes}; {@code resource}: {@link Goal#resource}. */
    private record Trip(String id, double gain, boolean proposes, boolean resource) implements Goal {
        Trip(String id, double gain, boolean proposes) { this(id, gain, proposes, false); }
        @Override public boolean active(GameState g, int me) { return true; }
        @Override public double importance(GameState g, int me) { return 1; }
        @Override public double distance(GameState g, int me) { return 300 - gain * g.players.get(me).aquas; }
        @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) { return proposes ? List.of(MacroAction.of("fundraise", this, Cmd.of("ops.fundraise", (Object) null))) : List.of(); }
    }

    @Test
    void anActionIsScoredOnTheGoalsItServesAndTheResources() {
        GameState g = FeaturesTest.game();
        int me = g.current;
        GoalPlanner.Scored s = fundraise(g, me, new Trip("served", 2, true), new Trip("away", -1, false), new Trip("nearer", 5, false));
        assertEquals(java.util.Set.of("served"), s.contributions().keySet(), "another goal's change is what the Turn was not spent on: " + s);

        GoalPlanner.Scored r = fundraise(g, me, new Trip("served", 2, true), new Trip("purse", -1, false, true));
        assertEquals(java.util.Set.of("served", "purse"), r.contributions().keySet(), "a resource counts for every action: " + r);
    }

    /** {@code served} proposes a Fundraise, {@code parent} boosts it; the parent's distance follows {@code perAqua}. */
    private record Parent(double perAqua, Goal served) implements Goal {
        @Override public String id() { return "parent"; }
        @Override public int layer() { return STRATEGIC; }
        @Override public boolean active(GameState g, int me) { return true; }
        @Override public double importance(GameState g, int me) { return 1; }
        @Override public double distance(GameState g, int me) { return 300 - perAqua * g.players.get(me).aquas; }
        @Override public java.util.Set<String> boostsTo() { return java.util.Set.of(served.id()); }
        @Override public List<Boost> boosts(GameState g, int me, GoalContext ctx) { return List.of(Boost.of(GoalId.of(this), served.id(), java.util.Map.of(), Boost.Strength.HIGH, null)); }
    }

    @Test
    void aGoalAboveCountsItsGainNotItsLoss() {
        GameState g = FeaturesTest.game();
        int me = g.current;
        Goal leaf = new Trip("served", 2, true);
        assertTrue(fundraise(g, me, new Parent(1, leaf), leaf).contributions().containsKey("parent"), "the boosting goal gains through the step");
        assertFalse(fundraise(g, me, new Parent(-1, leaf), leaf).contributions().containsKey("parent"), "a measure of the goal above that moves away is not the step's loss");
    }

    /** Proposes the sale of the first Hand card; its distance falls with the Aquas. */
    private record Seller(String id) implements Goal {
        @Override public boolean active(GameState g, int me) { return true; }
        @Override public double importance(GameState g, int me) { return 1; }
        @Override public double distance(GameState g, int me) { return 100 - g.players.get(me).aquas; }
        @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) { return g.players.get(me).hand.isEmpty() ? List.of() : List.of(MacroAction.of("sell", this, Cmd.of("ops.sellHand", 0))); }
    }

    /** Its distance rises with every card less in the Hand. */
    private record NeedsCards(String id) implements Goal {
        @Override public boolean active(GameState g, int me) { return true; }
        @Override public double importance(GameState g, int me) { return 1; }
        @Override public double distance(GameState g, int me) { return 50 - g.players.get(me).hand.size(); }
    }

    @Test
    void aCardLostIsALossOfEveryGoalCountingOnIt() {
        GameState g = FeaturesTest.game();
        int me = g.current;
        g.players.get(me).hand.clear();
        g.players.get(me).hand.add(g.decks.get(com.hf4all.game.engine.StateOps.patentDecks(g).get(0)).remove(0));
        GoalPlanner.Scored s = new GoalPlanner(BotParams.defaults(), null, null, null).plan(g, me, List.of(new Seller("seller"), new NeedsCards("needs")), null).turns().get(0).decisions().get(0).candidates()
                .stream().filter(x -> x.action().label().equals("sell")).findFirst().orElseThrow();
        assertTrue(s.contributions().get("needs") < 0, "the sale costs the goal that needs the card: " + s);
    }

    /** Its distance falls with a Fundraise but the purse (a resource) falls by more. */
    @Test
    void anActionThatHelpsBeatsWastingTheTurnEvenAtAPrice() {
        GameState g = FeaturesTest.game();
        int me = g.current;
        Goal helps = new Trip("helps", 1, true);
        Goal dear = new Trip("purse", -1.01, false, true);
        GoalPlanner.Decision d = new GoalPlanner(BotParams.defaults(), null, null, null).plan(g, me, List.of(helps, dear), null).turns().get(0).decisions().get(0);
        assertTrue(d.chosen().score() < 0, "it costs a little more than it gains: " + d.chosen());
        assertEquals("fundraise", d.chosen().action().label(), "still better than a wasted Turn");

        BotParams free = BotParams.defaults();
        free.planner.idleTurns = 0;
        GoalPlanner.Decision idle = new GoalPlanner(free, null, null, null).plan(g, me, List.of(helps, dear), null).turns().get(0).decisions().get(0);
        assertTrue(idle.chosen().action().isNothing(), "a Turn that costs nothing is kept: " + idle.chosen());

        GoalPlanner.Decision noHelp = new GoalPlanner(BotParams.defaults(), null, null, null).plan(g, me, List.of(new Trip("useless", 0, true)), null).turns().get(0).decisions().get(0);
        assertTrue(noHelp.chosen().action().isNothing(), "an action that helps no goal does not beat it: " + noHelp.chosen());
    }

    /** Seed 7 P0 Y28-Y36: with the purse full the Fundraise helps no goal, and "nothing" won nine Turns in a row. */
    @Test
    void aFundraiseBeatsAnEmptyTurnWithThePurseFull() {
        GameState g = FeaturesTest.game();
        int me = g.current;
        g.players.get(me).aquas = 60;
        BotParams params = BotParams.defaults();
        Goal aquas = new com.hf4all.game.bot.goals.leaf.AquasLeaf(30, params);
        GoalPlanner.Decision d = new GoalPlanner(params, null, null, null).plan(g, me, List.of(aquas, new Trip("other", 0, false)), null).turns().get(0).decisions().get(0);
        assertEquals("fundraise", d.chosen().action().label(), "better than a wasted Turn: " + d.candidates());
        assertEquals(0, d.chosen().score(), 1e-9);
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

    @Test
    void aGlitchRollIsPricedOnTheGainTheOtherRollsOnTheStake() {
        // Change 134 (seed 131 fix127 P1 Y47-Y59): a 1/3 Glitch Roll of a site refuel cost the whole factory-network distance and the
        // refuel lost for 13 years; a glitch sends one card to the Hand (or fails the refuel), the path stays.
        List<com.hf4all.game.model.SimHooks.RiskEntry> rolls = List.of(
                new com.hf4all.game.model.SimHooks.RiskEntry("Hazard Roll", 1.0 / 6, "rocket"),
                new com.hf4all.game.model.SimHooks.RiskEntry("Glitch Roll (site refuel)", 1.0 / 3, "AMTEC"),
                new com.hf4all.game.model.SimHooks.RiskEntry("Belt Roll", 0.5, "earlier, not this trial's"));
        assertEquals(5.0 / 6, GoalPlanner.restSuccess(rolls.subList(0, 2), 0), 1e-12, "the glitch left out");
        assertEquals(1.0, GoalPlanner.restSuccess(rolls, 3), 1e-12, "only the trial's rolls");
        double pBefore = 1, stake = 1.0, gain = 0.1;
        double glitchOnly = GoalPlanner.risk(0.7, pBefore, pBefore * 2 / 3, pBefore, stake, gain);
        assertEquals(0.7 * (1.0 / 3) * gain, glitchOnly, 1e-12, "a glitch costs the gain");
        double hazardOnly = GoalPlanner.risk(0.7, pBefore, pBefore * 5 / 6, pBefore * 5 / 6, stake, gain);
        assertEquals(0.7 * (1.0 / 6) * stake, hazardOnly, 1e-12, "a Hazard costs the stake");
        double both = GoalPlanner.risk(0.7, pBefore, pBefore * 5 / 6 * 2 / 3, pBefore * 5 / 6, stake, gain);
        assertEquals(0.7 * ((1.0 / 6) * stake + (5.0 / 6) * (1.0 / 3) * gain), both, 1e-12, "the glitch after a passed Hazard");
        assertEquals(0.7 * 1.0 / 3 * gain, GoalPlanner.risk(0.7, 1, 0, 1, stake, gain) / 3, 1e-12, "every rad value hit: P(glitch) 1, still the gain");
    }
    /** Change 224 (HUB-08): a goal that asks the engine on the ended game's copy met "The game is over."; the final distances read it as if it went on. */
    @Test
    void theFinalDistancesReadAnEndedGameAsIfItWentOn() {
        GameState g = FeaturesTest.game();
        assertTrue(GoalPlanner.finalView(g) == g, "a game under way is read as it is");
        g.gameOver = new GameState.GameOver();
        GameState v = GoalPlanner.finalView(g);
        assertNull(v.gameOver, "the view goes on");
        assertTrue(g.gameOver != null, "the simulation's own state keeps its end");
        com.hf4all.game.engine.RuleError e = org.junit.jupiter.api.Assertions.assertThrows(com.hf4all.game.engine.RuleError.class,
                () -> com.hf4all.game.engine.Actions.voluntaryDecommission(Sim.asCurrent(g, g.current), "leo", 0));
        assertEquals("The game is over.", e.getMessage());
        assertEquals("No such card.", org.junit.jupiter.api.Assertions.assertThrows(com.hf4all.game.engine.RuleError.class,
                () -> com.hf4all.game.engine.Actions.voluntaryDecommission(Sim.asCurrent(v, v.current), "leo", 99)).getMessage(), "on the view the engine reads the command itself");
    }
}
