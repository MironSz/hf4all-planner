package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

/** Hand hygiene: Budget Cuts before a yellow Event Roll, the academia limit, Skunkworks ends the goal. */
class HandHygieneGoalTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();

    /** The game with the Sunspot Cube one space before a yellow Event Roll. */
    private static GameState beforeYellow() {
        GameState g = HomeBernalGoalTest.game();
        for (int c = 0; c < 12; c++) {
            g.cyclePos = c;
            if (HandHygieneGoal.budgetCutsNextYear(g)) return g;
        }
        throw new IllegalStateException("no yellow Event Roll in the cycle");
    }

    /** Move {@code n} sellable cards of {@code deck} into the Hand. */
    private static void give(GameState g, Player p, String deck, int n) {
        for (String id : List.copyOf(g.decks.get(deck))) {
            if (n == 0) return;
            if (Operations.freeMarketBlock(GameData.get().cards.def(id)) != null) continue;
            g.decks.get(deck).remove(id);
            p.hand.add(id);
            n--;
        }
    }

    @Test
    void onePatentIsFineThreeAreNot() {
        HandHygieneGoal goal = new HandHygieneGoal(PARAMS);
        GameState g = beforeYellow();
        int me = g.current;
        Player p = g.players.get(me);
        give(g, p, "thruster", 1);
        assertEquals(0, goal.distance(g, me), 1e-9);
        give(g, p, "thruster", 2);
        assertTrue(goal.distance(g, me) > 0);
        assertTrue(goal.active(g, me));
    }

    @Test
    void skunkworksMakesTheGoalInactive() {
        HandHygieneGoal goal = new HandHygieneGoal(PARAMS);
        GameState g = beforeYellow();
        int me = g.current;
        Player p = g.players.get(me);
        p.privilege = "skunkworks";
        g.config.modules = List.of("m0", "m1"); // without Module 2 the Crew's privilege needs no Home Bernal
        assertFalse(goal.active(g, me));
    }

    @Test
    void theLeastValuedCardIsSold() {
        HandHygieneGoal goal = new HandHygieneGoal(PARAMS);
        HomeBernalGoal bernal = new HomeBernalGoal(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, null, null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(bernal, goal));
        GameState g = beforeYellow();
        int me = g.current;
        Player p = g.players.get(me);
        give(g, p, "bernal", 1);
        give(g, p, "thruster", 2);
        String bernalName = GameData.get().cards.def(p.hand.get(0)).front().name;
        List<MacroAction> ps = Proposals.of(goal, g, me, planner.context());
        assertEquals(1, ps.size(), "proposals: " + ps);
        assertTrue(ps.get(0).label().startsWith("sell "), ps.get(0).label());
        assertFalse(ps.get(0).label().contains(bernalName), "never the Bernal: " + ps.get(0).label());
    }
}
