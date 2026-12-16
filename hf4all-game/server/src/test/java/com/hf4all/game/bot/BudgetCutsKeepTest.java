package com.hf4all.game.bot;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.goals.CruiseEngineGoal;
import com.hf4all.game.bot.goals.GoodRocketGoal;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code hand.cutsKeepPlanned} (the user's rule, 2026-11-18): Budget Cuts take a card outside our plans first - not one of the ship a rocket
 * goal pursues, the factory kit, the Home Bernal's kit, nor (with the Home Bernal anchored and a Factory of ours) our GW's. h3-s96047 P0 Y28:
 * every card valued 0.00, the first of the Hand went - Ablative Plate, the cruise-engine's target "Ablative Plate in the Hand + D-D Fusion".
 */
class BudgetCutsKeepTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    /** A rocket goal that pursues the ship of {@code planned} and values {@code valued} at 5 (every other card 0). */
    private static GoodRocketGoal rocket(BotParams params, String planned, String valued) {
        return new GoodRocketGoal(Map.of(), params) {
            @Override public boolean planned(GameState g, int me, String cardId) { return cardId.equals(planned); }
            @Override public double cardValue(GameState g, int me, String cardId) { return cardId.equals(valued) ? 5 : 0; }
        };
    }

    private static GameState g82() { return Sim.asCurrent(Json.read(TestSupport.fixture("g82-s47937-y25.json").toString(), GameState.class), 0); }

    @Test
    void aCardOfThePlannedShipOutlastsAValuedCardOutsideThePlans() {
        GameState g = g82();
        int me = 0;
        Player p = g.players.get(me);
        p.hand.clear();
        String ship = g.decks.get("thruster").remove(0), spare = g.decks.get("thruster").remove(0), other = g.decks.get("radiator").remove(0);
        p.hand.addAll(List.of(ship, spare, other));
        BotParams off = BotParams.defaults();
        BotParams on = BotParams.defaults();
        on.hand.cutsKeepPlanned = true;
        GoalBot before = new GoalBot(me, off, null, null, List.of(rocket(off, ship, other)));
        GoalBot after = new GoalBot(me, on, null, null, List.of(rocket(on, ship, other)));
        assertEquals(0, before.budgetCutValue(g, ship), 1e-9, "off: the card value alone");
        assertEquals(before.cardValue(g, other), before.budgetCutValue(g, other), 1e-9);
        assertTrue(after.budgetCutValue(g, ship) > after.budgetCutValue(g, other), "on: the planned ship's card is kept over a valued spare");
        assertTrue(after.budgetCutValue(g, other) > after.budgetCutValue(g, spare), "the rest by their value");
        assertEquals(0, after.budgetCutValue(g, spare), 1e-9, "outside the plans and unvalued: the card that goes");
    }

    /** loop g82-s47937 Y25, P0: the Home Bernal anchored (the rocket goals on), no Factory. */
    @Test
    void theRocketGoalsPlannedCardsAreItsTargetShips() {
        int me = 0;
        GameState g = g82();
        BotParams params = BotParams.defaults();
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        com.hf4all.game.bot.goals.Goals.registerFactories(planner, params);
        CruiseEngineGoal cruise = new CruiseEngineGoal(params);
        planner.begin(List.of(cruise));
        assertTrue(cruise.active(g, me), "the rocket goal is on");
        GoodRocketGoal.Target t = cruise.target(g, me);
        assertNotNull(t, "a ship to pursue");
        assertTrue(cruise.planned(g, me, t.thrusterId()), "its thruster: " + t.text());
        for (String id : t.chain()) if (!id.startsWith("generic:")) assertTrue(cruise.planned(g, me, id), "its support " + id);
        String bernal = g.decks.get("bernal").get(0);
        assertFalse(cruise.planned(g, me, bernal), "a Bernal card is no ship card");
    }
}
