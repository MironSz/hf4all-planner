package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.model.GameState;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 283 (HUB-11): the relief ship beside the parked Outpost is a rescue only while the merged ship has a way to a help point. Seed
 * 83235 g78 P0 Y66 (loop-games/g78-s83235/state-y66.json): the Crew and a Colonist in out1 at Lagrange #354, the relief Rocket (Dumbo) there
 * with 1 fuel step since Y61. The rescue read 0 ("rendezvous due"), the rendezvous scored -0.06 (the merged ship stuck again), and the
 * stranded relief Rocket's write-off (change 95) was never a variant: the kit at the Home Bernal waited for the Rocket slot Y61-Y69.
 */
class FailedRescueTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    @Test
    void aReliefShipThatCannotTakeTheMergedShipHomeIsNoRescue() {
        BotParams params = BotParams.defaults();
        StuckShipGoal stuck = new StuckShipGoal("rocket", params);
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        planner.begin(List.of(new HomeBernalGoal(params), new FactoryNetworkGoal(params), stuck));
        GameState g = Sim.asCurrent(Json.read(TestSupport.fixture("g78-s83235-y66.json").toString(), GameState.class), 0);
        assertEquals(g.players.get(0).stacks.rocket.node, g.players.get(0).stacks.out1.node, "the relief ship stands with the Outpost");
        List<StuckShipGoal.Variant> vs = stuck.variants(g, 0);
        assertTrue(vs.stream().noneMatch(v -> "rescue".equals(v.kind())), "no rendezvous: the merged ship has no way on: " + vs);
        assertTrue(!vs.isEmpty() && "write-off".equals(vs.get(0).kind()) && "rocket".equals(vs.get(0).out()), "the stranded relief Rocket's write-off frees the slot: " + vs);
    }
}
