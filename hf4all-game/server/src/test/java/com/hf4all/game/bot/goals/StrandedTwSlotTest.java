package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.engine.Isotope;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Stack;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 306 (expansion-17, B057): seed 54290 (loop g94, 4e692a9) P0 Y72 - the Crew, the Operational TW Dusty Plasma (gw-rocket left []), a
 * non-Operational VASIMR and two radiators on our Factory at Enceladus (#660), no way home on any fuel. Change 136's guard (a GW Rocket on our
 * Factory waits there for its supports) read it never stuck, so it held the Rocket slot and the kit in the Hand "waited for a ship" from Y73
 * to the end. With nothing of the GW's to make here, a Rocket no fuel takes home waits for nothing: it is stuck.
 */
class StrandedTwSlotTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    @Test
    void aDoneTwRocketWithNoWayHomeIsStuck() {
        int me = 0;
        GameState g = Sim.asCurrent(Json.read(TestSupport.fixture("g94-s54290-y72.json").toString(), GameState.class), me); // loop-games/g94-s54290/state-y72.json
        Stack r = g.players.get(me).stacks.rocket;
        assertEquals("660", r.node, "the Rocket on our Factory at Enceladus");
        assertTrue(r.cards.stream().anyMatch(c -> c.crew != null) && r.cards.stream().anyMatch(Isotope::isGw), "the Crew and the TW aboard");
        BotParams params = BotParams.defaults();
        params.factoryNetwork.typePlan = false; // change 313: this goal list has no rocket goal for the type plan to read (the full bot's reading at Y72 is the same: stuck)
        GwRocketGoal gw = new GwRocketGoal(params);
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        planner.begin(List.of(new HomeBernalGoal(params), new FactoryNetworkGoal(params), gw, new StuckShipGoal("rocket", params)));
        GoalContext ctx = planner.context();
        assertTrue(gw.stagesLeft(g, me).isEmpty(), "the TW is done: " + gw.stagesLeft(g, me));
        assertTrue(StuckShipGoal.crewMarooned(g, me, ctx, r, params), "no way home on any fuel");
        assertFalse(StuckShipGoal.gwFixHere(g, me, ctx, r.node), "nothing of the GW's made here");
        assertTrue(StuckShipGoal.stuck(g, me, ctx, "rocket", params), "the Rocket slot is held for good: stuck");
    }
}
