package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.engine.Actions;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.model.GameState;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 240 (HUB-09): each refuel toward our Claim saves its Turn. Seed 14375 g74 P0 Y36 (loop-games/g74-s14375/state-y36.json): the Crew's
 * Rocket with the laser kit on Busted Minerva (#349), our Claim on Ceres one ISRU refuel away. "1 refuel, then our Claim on Ceres" read 0.50,
 * after the refuel "fly the kit to Ceres (out 1 Turns)" read 0.50 as well: the refuel scored 0.000 every Turn Y33-Y84, no Factory all game.
 */
class ClaimRefuelTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final int ME = 0;

    @Test
    void theRefuelTowardOurClaimLowersTheNetworksDistance() {
        BotParams params = BotParams.defaults();
        FactoryNetworkGoal network = new FactoryNetworkGoal(params);
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        planner.begin(List.of(new HomeBernalGoal(params), network, new GoodRocketGoal(params)));
        GameState g = Sim.asCurrent(Json.read(TestSupport.fixture("g74-s14375-y36.json").toString(), GameState.class), ME);
        List<Operations.RefuelOpt> opts = Operations.refuelOptions(g);
        int idx = -1;
        for (int i = 0; i < opts.size(); i++) if ("rocket".equals(opts.get(i).key)) idx = i;
        assertTrue(idx >= 0, "Minerva refuels the Rocket (ISRU)");
        GameState after = Sim.copy(g);
        Operations.refuel(after, idx, "rocket", false, null);
        Actions.ftToFuel(after, after.players.get(ME).stacks.rocket.ftsOr0(), "water", "rocket");
        double before = network.distance(g, ME), now = network.distance(after, ME);
        assertTrue(now < before - 0.1, "the refuel saves its Turn: " + before + " -> " + now + " (" + network.assess(g, ME).detail() + " -> " + network.assess(after, ME).detail() + ")");
    }
}
