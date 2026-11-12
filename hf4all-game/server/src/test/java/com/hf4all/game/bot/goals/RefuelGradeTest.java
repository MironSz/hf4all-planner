package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.engine.Actions;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Stack;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 239 (SS-03): a refuel is priced on the grade it leaves in the tank. Seed 73125 g67 P1 Y66 (loop-games/g67-s73125/state-y66.json):
 * the Crew's Rocket with the Operational Amat-catalyzed GW and the kit on our Factory at Dione, its isotope tank empty. "1 refuel, then fly the
 * kit to Oberon" (1.36) was read on the GW; the Factory's refuel is water, after it Hyperion is the way on (2.28), and the refuel scored a loss
 * every year to Y76.
 */
class RefuelGradeTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final int ME = 1;

    @Test
    void waterIntoAnEmptyIsotopeTankIsWaterFuel() {
        GameState g = Sim.asCurrent(Json.read(TestSupport.fixture("g67-s73125-y66.json").toString(), GameState.class), ME);
        Stack r = g.players.get(ME).stacks.rocket;
        assertEquals("isotope", r.fuel.grade);
        Operations.RefuelOpt best = RocketKit.bestRefuel(g, ME, "rocket");
        assertNotNull(best, "the Factory refuels the Rocket");
        assertEquals("water", RocketKit.gradeAfterRefuel(r, best), "the Factory's water becomes the Fuel of the empty tank");
        r.fuel.wet += 3; // isotopes left in the tank: the water stays FTs (change 153), no Fuel
        assertNull(RocketKit.gradeAfterRefuel(r, best));
    }

    @Test
    void theFactoryRefuelIsAGainOfTheNetwork() {
        BotParams params = BotParams.defaults();
        FactoryNetworkGoal network = new FactoryNetworkGoal(params);
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        planner.begin(List.of(new HomeBernalGoal(params), network, new GoodRocketGoal(params), new GwRocketGoal(params)));
        GameState g = Sim.asCurrent(Json.read(TestSupport.fixture("g67-s73125-y66.json").toString(), GameState.class), ME);
        List<Operations.RefuelOpt> opts = Operations.refuelOptions(g);
        int idx = -1;
        for (int i = 0; i < opts.size(); i++) if ("rocket".equals(opts.get(i).key) && "factory".equals(opts.get(i).kind)) idx = i;
        assertTrue(idx >= 0, "the Factory refuel: " + opts.size());
        GameState after = Sim.copy(g);
        Operations.refuel(after, idx, "rocket", false, null);
        Actions.ftToFuel(after, after.players.get(ME).stacks.rocket.ftsOr0(), "water", "rocket");
        double before = network.distance(g, ME), now = network.distance(after, ME);
        assertTrue(now < before, "the refuel the network's plan names lowers its distance: " + before + " -> " + now + " (" + network.assess(g, ME).detail() + " -> " + network.assess(after, ME).detail() + ")");
    }
}
