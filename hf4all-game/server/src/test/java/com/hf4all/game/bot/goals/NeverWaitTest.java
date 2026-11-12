package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.Simulator;
import com.hf4all.game.bot.goals.leaf.AcquireCardLeaf;
import com.hf4all.game.bot.goals.leaf.AquasLeaf;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

/** Fragment 10: "a player never waits while they can buy cards", and the Bernal support set validated by its loaded flight. */
class NeverWaitTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();

    private static GameState twoAquas() {
        GameState g = HomeBernalGoalTest.game();
        Player p = g.players.get(g.current);
        p.hand.clear();
        p.aquas = 2;
        return g;
    }

    @Test
    void withTwoAquasTheResearchToSellBeatsTheFundraise() {
        GameState g = twoAquas();
        int me = g.current;
        AquasLeaf goal = new AquasLeaf(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, null, null, null);
        Goals.registerFactories(planner, PARAMS);
        GoalPlanner.Plan plan = planner.plan(g, me, List.of(goal), null);
        List<MacroAction> first = plan.turns().get(0).macroActions();
        assertFalse(first.isEmpty(), "the first Turn is not \"nothing\"");
        assertTrue(first.get(0).label().startsWith("research ") && first.get(0).label().contains(" to sell"), "a research to sell: " + first);

        // The distance: a research (and the sale on the next Turn) against Fundraises.
        planner.begin(List.of(goal));
        Simulator research = new Simulator(g, me, PARAMS);
        MacroAction r = AcquireCardLeaf.researchToSell(goal, g, me, PARAMS, 1).get(0);
        assertTrue(r.run(research));
        research.resolvePending();
        Simulator fundraise = new Simulator(g, me, PARAMS);
        assertTrue(fundraise.exec(Cmd.of("ops.fundraise", (Object) null)));
        fundraise.resolvePending();
        double afterResearch = goal.distance(research.state(), me), afterFundraise = goal.distance(fundraise.state(), me);
        assertTrue(afterResearch < afterFundraise, "research " + afterResearch + " < Fundraise " + afterFundraise);

        research.endTurn();
        fundraise.endTurn();
        assertTrue(research.exec(Cmd.of("ops.sellHand", 0)), research.lastRefusal());
        assertTrue(fundraise.exec(Cmd.of("ops.fundraise", (Object) null)));
        fundraise.resolvePending();
        double sold = goal.distance(research.state(), me), twice = goal.distance(fundraise.state(), me);
        assertTrue(sold < twice, "research + sale " + sold + " < two Fundraises " + twice);
    }

    /**
     * HUB-10: since 66b5633 (2026-11-03) a Fundraise ends the search ("never worse than an empty Turn"), so the rule takes the research only
     * when no Fundraise pays - here the Paleoconservative Directive without glory chits (O5b, the case of change 83 / seed 67); with a
     * paying Fundraise the Fundraise is taken (below).
     */
    @Test
    void whenNothingWinsTheNeverWaitRuleTakesTheResearch() {
        GameState g = twoAquas();
        int me = g.current;
        assertTrue(com.hf4all.game.engine.Politics.fundraiseIncome(g, me) > 0);
        GoalPlanner.Plan paid = new GoalPlanner(PARAMS, null, null, null).plan(g, me, List.of(new AquasLeaf(0, PARAMS)), null);
        assertEquals(AquasLeaf.FUNDRAISE, paid.turns().get(0).actions().get(0).action().label(), "a paying Fundraise is never worse than an empty Turn");
        assertNotNull(g.assembly);
        g.assembly.law = "honor";
        g.players.get(me).glories.clear();
        assertEquals(0, com.hf4all.game.engine.Politics.fundraiseIncome(g, me), "the Paleoconservative Directive without glory chits: the Fundraise pays nothing");
        AquasLeaf satisfied = new AquasLeaf(0, PARAMS); // distance 0 whatever happens: every candidate scores 0
        GoalPlanner planner = new GoalPlanner(PARAMS, null, null, null);
        Goals.registerFactories(planner, PARAMS);
        GoalPlanner.Plan plan = planner.plan(g, me, List.of(satisfied), null);
        GoalPlanner.TurnPlan t = plan.turns().get(0);
        assertFalse(t.actions().isEmpty(), "not \"nothing\": " + plan.stopped() + " " + t.decisions().get(0).candidates());
        assertTrue(t.actions().get(0).contributions().containsKey(GoalPlanner.NEVER_WAIT), "taken by the rule: " + t.actions().get(0));
        assertTrue(t.actions().get(0).action().label().startsWith("research "), t.actions().get(0).action().label());

        BotParams off = BotParams.defaults();
        off.planner.neverWait = false;
        GoalPlanner.Plan waits = new GoalPlanner(off, null, null, null).plan(g, me, List.of(new AquasLeaf(0, off)), null);
        assertTrue(waits.turns().get(0).actions().isEmpty(), "without the rule \"nothing\" wins");
    }

    /** L2 Collimator Bernal, Photon Tether Rectenna and Rankine Solar Dynamic with Magnetocaloric Refrigerator (11 P1). */
    private static final String L2 = "M2B173", RECTENNA = "CG109", RANKINE = "CG113", MAGNETOCALORIC = "CD099";

    private static HomeBernalGoal bernal() {
        HomeBernalGoal goal = new HomeBernalGoal(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(goal));
        return goal;
    }

    private static GameState hand(String... ids) {
        GameState g = HomeBernalGoalTest.game();
        Player p = g.players.get(g.current);
        p.hand.clear();
        for (String id : ids) {
            for (List<String> d : g.decks.values()) d.remove(id);
            p.hand.add(id);
        }
        p.aquas = 30;
        // A rival's Bernal holds the Cycler (91): the next free Home Orbits need more fuel than one Burn's 3 tanks (11 P1).
        Player rival = g.players.get((g.current + 1) % g.players.size());
        com.hf4all.game.model.Stack s = com.hf4all.game.model.Stack.at("91");
        s.cards.add(com.hf4all.game.model.CardInst.patent(g.decks.get("bernal").remove(0), "w", 990100));
        rival.stacks.stanford = s;
        return g;
    }

    @Test
    void aSupportSetWithoutNetThrustWhenLoadedIsRejected() {
        HomeBernalGoal goal = bernal();
        GameState g = hand(L2, RECTENNA);
        int me = g.current;
        BernalKit.Bundle empty = BernalKit.bestBundle(g, me);
        assertNotNull(empty, "the set flies empty (net 1)");
        assertNull(goal.kit().bundle(g, me), "but not with the fuel of its flight: rejected");
        HomeBernalGoal.Assessment a = goal.assess(g, me);
        assertEquals(2, a.stage(), a.detail());
        assertEquals("generator", a.missingDeck(), "another generator: " + a.detail());

        GameState h = hand(L2, RECTENNA, RANKINE, MAGNETOCALORIC);
        BernalKit.Bundle other = goal.kit().bundle(h, me);
        assertNotNull(other, "another configuration: " + BernalKit.bundles(h, me));
        assertFalse(other.names().contains("Photon Tether Rectenna"), other.names().toString());
        assertEquals(3, goal.assess(h, me).stage(), goal.assess(h, me).detail());
    }
}
