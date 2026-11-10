package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The better-rocket goal: a better thruster and its support lower the distance, boosting lowers it again, the deck top is valued. */
class GoodRocketGoalTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();

    private static GoodRocketGoal goal() {
        GoodRocketGoal goal = new GoodRocketGoal(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, null, null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(goal));
        return goal;
    }

    /** The thruster (and at most one support) that improves the Crew's ship most when held in the Hand; ids, or null. */
    static List<String> bestPair(GoodRocketGoal goal, GameState g, int me) {
        Player p = g.players.get(me);
        double base = goal.distance(g, me);
        List<String> best = null;
        double bestD = base;
        List<String> supports = new ArrayList<>();
        supports.add(null);
        for (String d : GoodRocketGoal.SUPPORTS) supports.addAll(g.decks.get(d));
        for (String t : g.decks.get("thruster")) {
            for (String s : supports) {
                List<String> ids = s == null ? List.of(t) : List.of(t, s);
                p.hand.addAll(ids);
                double d = goal.distance(g, me);
                p.hand.removeAll(ids);
                if (d < bestD - 1e-9) { bestD = d; best = ids; }
            }
        }
        return best;
    }

    /** The thruster that does not fly alone and its support that improve the Crew's ship most in the Hand; ids, or null. */
    private static List<String> bestWithSupport(GoodRocketGoal goal, GameState g, int me) {
        Player p = g.players.get(me);
        List<String> best = null;
        double bestD = goal.distance(g, me);
        for (String t : g.decks.get("thruster")) {
            if (RocketKit.enginesOf(g, me, List.of(com.hf4all.game.model.CardInst.patent(t, "w", 998000))).stream().anyMatch(e -> e.engine().idx() == 1 && e.net() >= 1)) continue;
            for (String d : GoodRocketGoal.SUPPORTS) for (String s : g.decks.get(d)) {
                p.hand.addAll(List.of(t, s));
                double dist = goal.distance(g, me);
                p.hand.removeAll(List.of(t, s));
                if (dist < bestD - 1e-9) { bestD = dist; best = List.of(t, s); }
            }
        }
        return best;
    }

    @Test
    void aBetterThrusterLowersTheDistanceAndBoostingLowersItAgain() {
        GoodRocketGoal goal = goal();
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        p.aquas = 40;
        double crewOnly = goal.distance(g, me);
        List<String> pair = bestPair(goal, g, me);
        assertNotNull(pair, "some thruster (with a support) beats the Crew's engine");
        for (String id : pair) { g.decks.get(GameData.get().cards.deckOf(id)).remove(id); p.hand.add(id); }
        double inHand = goal.distance(g, me);
        assertTrue(inHand < crewOnly, inHand + " < " + crewOnly);
        GoodRocketGoal.Kit kit = goal.bestKit(g, me, List.of());
        assertEquals(pair.get(0), kit.thrusterId());
        List<Map<String, Integer>> items = new ArrayList<>();
        for (int i : kit.handIdxs()) items.add(Map.of("handIdx", i));
        Rpc.call(g, "ops.boost", Cmd.of("ops.boost", items).args());
        double boosted = goal.distance(g, me);
        assertTrue(boosted < inHand, boosted + " < " + inHand);

        CardDb.CardDef def = GameData.get().cards.def(pair.get(0));
        assertEquals(def.b.spec, goal.wantedFactoryType(g, me));
    }

    @Test
    void aBetterThrusterOnTheDeckIsValued() {
        GoodRocketGoal goal = goal();
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        HomeFixtures.anchorHome(g, me); // opening-01: the rocket goals value no card before the Home Bernal
        List<String> pair = bestPair(goal, g, me);
        assertNotNull(pair);
        // The support in the Hand, the thruster on top of its deck.
        if (pair.size() > 1) { g.decks.get(GameData.get().cards.deckOf(pair.get(1))).remove(pair.get(1)); p.hand.add(pair.get(1)); }
        g.decks.get("thruster").remove(pair.get(0));
        g.decks.get("thruster").add(0, pair.get(0));
        assertTrue(goal.cardValue(g, me, pair.get(0)) > 0, "the thruster is worth bidding for");
    }

    @Test
    void aTopThrusterWithItsGeneratorLowersTheDistanceWhenWonAndAgainWhenBoosted() {
        // The best thruster + support pair (as in the tests above), both on top of their decks.
        GameState probe = HomeBernalGoalTest.game();
        List<String> pair = bestWithSupport(goal(), probe, probe.current);
        assertNotNull(pair, "a thruster that needs a support");
        GoodRocketGoal goal = goal();
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        p.aquas = 40;
        for (String id : pair) {
            List<String> deck = g.decks.get(GameData.get().cards.deckOf(id));
            deck.remove(id);
            deck.add(0, id);
        }
        double before = goal.distance(g, me);
        GoodRocketGoal.Target tg = goal.target(g, me);
        assertEquals(pair.get(0), tg.thrusterId(), "the target is the top thruster: " + tg);
        assertTrue(tg.chain().contains(pair.get(1)), "its support is the top of its deck: " + tg);
        // The research auction won: the thruster and its bonus support in the Hand (I2g).
        for (String id : pair) { g.decks.get(GameData.get().cards.deckOf(id)).remove(id); p.hand.add(id); }
        double won = goal.distance(g, me);
        assertTrue(won < before, won + " < " + before);
        List<Map<String, Integer>> items = new ArrayList<>();
        for (int i = 0; i < p.hand.size(); i++) items.add(Map.of("handIdx", i));
        Rpc.call(g, "ops.boost", Cmd.of("ops.boost", items).args());
        double boosted = goal.distance(g, me);
        assertTrue(boosted < won, boosted + " < " + won);
    }

    @Test
    void theTargetIsKeptForAMarginallyBetterCandidate() {
        GoodRocketGoal.Target a = new GoodRocketGoal.Target("A", true, false, List.of(), 1.0, 0.0, 1.0, "A", 1);
        GoodRocketGoal.Target b = new GoodRocketGoal.Target("B", true, false, List.of(), 0.8, 0.0, 0.8, "B", 1);
        GoodRocketGoal.Target c = new GoodRocketGoal.Target("C", true, false, List.of(), 0.6, 0.0, 0.6, "C", 1);
        GoodRocketGoal.Target d = new GoodRocketGoal.Target("D", false, false, List.of(), 0.2, 0.0, 0.2, "D", 0.36);
        double margin = 0.3, now = 2;
        assertEquals("A", GoodRocketGoal.keep(a, b, margin, now).thrusterId(), "0.2 better: kept");
        assertEquals("C", GoodRocketGoal.keep(a, c, margin, now).thrusterId(), "0.4 better: switched");
        assertEquals("A", GoodRocketGoal.keep(a, d, margin, now).thrusterId(), "change 206: a far better ship of two cards not held gains less than the held one");
    }
}
