package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.goals.leaf.AcquireCardLeaf;
import com.hf4all.game.bot.goals.leaf.AquasLeaf;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 233 (opening-04, OPN-03): on our Turn right before a yellow-season Event Roll no sale leaves patent cards in the Hand but no spare
 * one, so Budget Cuts (one Hand card of our choice) take the cheap card instead of a kept one. Seed 91215 P0 Y29-Y30 (g39): Solar Stirling sold, then
 * Budget Cuts took the factory kit's radiator from a Hand of kit cards only.
 */
class BudgetCutsShieldTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();

    /** A cycle position whose next year has (true) or has not (false) the yellow Event Roll. */
    private static int cyclePos(GameState g, boolean beforeRoll) {
        int saved = g.cyclePos;
        try {
            for (int pos = 0; pos < 12; pos++) {
                g.cyclePos = pos;
                if ((AcquireCardLeaf.turnsBeforeBudgetCuts(g) == 0) == beforeRoll) return pos;
            }
        } finally {
            g.cyclePos = saved;
        }
        throw new AssertionError("no such cycle position");
    }

    private static List<String> sales(GameState g, int me) {
        AquasLeaf leaf = new AquasLeaf(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, null, null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(leaf));
        return leaf.propose(g, me, planner.context()).stream().map(MacroAction::label).filter(l -> l.startsWith("sell hand")).toList();
    }

    @Test
    void theLastSpareStaysThroughTheYellowEventRoll() {
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        p.hand.clear();
        p.hand.add(g.decks.get("bernal").remove(0));    // kept: a Bernal card is never spare
        p.hand.add(g.decks.get("generator").remove(0)); // no goal values it: the one spare
        p.aquas = 50; // a full purse: no research to sell crowds the sale out of the proposals (goals.maxProposals)
        assertEquals(List.of(1), AquasLeaf.spareCards(g, me, null), "the generator is the one spare");

        g.cyclePos = cyclePos(g, true);
        assertTrue(AquasLeaf.budgetCutsShield(g, me, List.of(1), 1));
        assertTrue(sales(g, me).isEmpty(), "before the roll the last spare is not sold: " + sales(g, me));

        g.cyclePos = cyclePos(g, false);
        assertFalse(AquasLeaf.budgetCutsShield(g, me, List.of(1), 1));
        assertEquals(1, sales(g, me).size(), "after the roll (or far from it) the spare sells: " + sales(g, me));
    }

    @Test
    void noShieldWithoutAKeptCardOrWithTwoSpares() {
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        g.cyclePos = cyclePos(g, true);
        p.hand.clear();
        p.hand.add(g.decks.get("generator").remove(0));
        assertFalse(AquasLeaf.budgetCutsShield(g, me, List.of(0), 0), "alone in the Hand: Budget Cuts take it anyway, its sale is free money");
        p.hand.add(g.decks.get("generator").remove(0));
        assertFalse(AquasLeaf.budgetCutsShield(g, me, List.of(0, 1), 0), "two spares: one may go, the other shields");
        // g39 Y29: no spare at all (every card valued by some goal): the least valued one is the Budget Cuts discard, not a sale
        assertTrue(AquasLeaf.budgetCutsShield(g, me, List.of(), 1), "the least valued of valued cards waits for the roll");
        g.cyclePos = cyclePos(g, false);
        assertFalse(AquasLeaf.budgetCutsShield(g, me, List.of(), 1), "far from the roll it sells");
    }
}
