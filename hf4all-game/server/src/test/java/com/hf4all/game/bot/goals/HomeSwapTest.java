package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.goals.leaf.BoostLeaf;
import com.hf4all.game.bot.goals.leaf.WriteOffLeaf;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import com.hf4all.game.model.Turn;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 96: a Bernal at the Bank that reaches no free Home Orbit with one support, but does with another from the Hand, swaps that
 * support instead of being written off whole (seed 97 P1 Y14, 2026-11-08: L1 Climate Control Bernal + Photon Tether Rectenna, the Cycler
 * taken; written off and boosted again for 10 Aquas, while H2-O2 Fuel Cell in the Hand flew it to L1 #80).
 */
class HomeSwapTest {

    private static final BotParams PARAMS = BotParams.defaults();
    private static final String BERNAL = "M2B172", RECTENNA = "CG109", FUEL_CELL = "CG112";

    @BeforeAll
    static void data() { TestSupport.data(); }

    /** The Bernal with the Rectenna boosted to LEO, the Cycler held by a rival, the Fuel Cell in the Hand. */
    private static GameState atLeo() {
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        p.hand.clear();
        for (String id : List.of(BERNAL, RECTENNA, FUEL_CELL)) { for (List<String> d : g.decks.values()) d.remove(id); p.hand.add(id); }
        p.aquas = 40;
        String fig = BernalStack.freeFigures(p).get(0);
        Rpc.call(g, "ops.boost", Cmd.of("ops.boost", List.of(Map.of("handIdx", 0), Map.of("handIdx", 1)), fig).args());
        Player rival = g.players.get((me + 1) % g.players.size());
        Stack s = Stack.at("91");
        s.cards.add(CardInst.patent(g.decks.get("bernal").remove(0), "w", 990300));
        s.anchored = 990301;
        rival.stacks.stanford = s;
        g.turn = Turn.fresh();
        return g;
    }

    private static HomeBernalGoal goal() {
        HomeBernalGoal goal = new HomeBernalGoal(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(goal));
        goal.begin(planner.context());
        return goal;
    }

    @Test
    void aSupportThatReachesNoFreeOrbitIsSwappedForOneThatDoes() {
        GameState g = atLeo();
        int me = g.current;
        Player p = g.players.get(me);
        HomeBernalGoal goal = goal();
        HomeBernalGoal.Assessment a = goal.assess(g, me);
        String key = a.key();
        assertNotNull(key, "a Bernal Stack: " + a);
        assertEquals(List.of(FUEL_CELL), p.hand, "the Fuel Cell in the Hand");
        HomeBernalGoal.Swap sw = goal.swapAtBank(g, me, key);
        assertNotNull(sw, "a swap: " + a);
        assertEquals(RECTENNA, sw.out());
        assertEquals(FUEL_CELL, sw.in());
        assertEquals(-1, a.stage(), a.toString());
        assertTrue(a.detail().contains("swap"), a.detail());
        List<Boost> asks = goal.boosts(g, me, null);
        assertTrue(asks.stream().anyMatch(b -> WriteOffLeaf.NAME.equals(b.to()) && String.valueOf(sw.uid()).equals(b.params().get("uids"))), "the Rectenna out: " + asks);
        assertTrue(asks.stream().anyMatch(b -> BoostLeaf.NAME.equals(b.to())), "the Fuel Cell in: " + asks);
        // The Rectenna out: the bare Bernal at the Bank boosts the Hand's support that reaches a free Home Orbit, not the first one.
        Stack s = p.stacks.get(key);
        s.cards.removeIf(c -> Integer.valueOf(sw.uid()).equals(c.uid));
        p.hand.add(0, RECTENNA);
        assertEquals(1, goal.homeSupportInHand(g, me, "generator", key), "the Fuel Cell, not the Rectenna: " + p.hand);
    }
}
