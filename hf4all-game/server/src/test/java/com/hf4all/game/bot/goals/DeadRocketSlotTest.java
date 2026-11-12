package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.engine.Actions;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Stack;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 237: the Rocket without the Crew, dead on our Factory away from the Bank, holds the Rocket slot the kit waits for. Seed 28137 g62 Y30
 * P0 (loop-games/g62-s28137/state-y30.json): the industrialization at Eichsfeldia took the reactor and generator of the Rocket's Pulsed
 * Inductive; the kit at the Home Bernal "waits for a ship". That wait was priced on the estimate of a trip (3.64), the kit's real trip after
 * the write-off dearer (5.03), so the write-off (and the park) read as a loss for 13 years.
 */
class DeadRocketSlotTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static FactoryNetworkGoal network(BotParams params) {
        FactoryNetworkGoal goal = new FactoryNetworkGoal(params);
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        planner.begin(List.of(new HomeBernalGoal(params), goal, new GoodRocketGoal(params), new StuckShipGoal("rocket", params)));
        return goal;
    }

    @Test
    void theDeadRocketsWriteOffAndParkLowerTheNetworksPrice() {
        BotParams params = BotParams.defaults();
        FactoryNetworkGoal goal = network(params);
        int me = 0;
        GameState g = Sim.asCurrent(Json.read(TestSupport.fixture("g62-s28137-y30.json").toString(), GameState.class), me);
        assertNotNull(goal.deadView(g, me), "the crewless Rocket with no engine on Eichsfeldia");
        FactoryNetworkGoal.Assessment now = goal.assess(g, me);
        assertTrue(now.detail().contains("the dead Rocket"), now.detail());

        GameState written = Sim.copy(g);
        Stack r = written.players.get(me).stacks.rocket;
        for (int i = r.cards.size() - 1; i >= 0; i--) Actions.voluntaryDecommission(written, "rocket", i);
        GameState parked = Sim.copy(g);
        Actions.swapRocket(parked, "out1");
        for (GameState after : List.of(written, parked)) {
            assertNull(goal.deadView(after, me));
            FactoryNetworkGoal.Assessment a = goal.assess(after, me);
            assertTrue(a.price() < now.price() - 0.1, "freeing the slot is a gain: " + a.price() + " (" + a.detail() + ") vs " + now.price());
        }
        // The planner reads the distances after the Turn, the rival current: the write-off still moves the distance (rocketHome beside the cap).
        double cost = WriteOff.cost(g, me, "rocket", new Currency(params), params);
        assertTrue(goal.rocketHome(g, me) > 0, "the dead Rocket's write-off in the way home");
        GameState rivalNow = Sim.copy(g), rivalAfter = Sim.copy(written);
        rivalNow.current = 1;
        rivalAfter.current = 1;
        double gain = goal.distance(rivalNow, me) - goal.distance(rivalAfter, me);
        assertTrue(gain > 0.5 * cost, "the write-off's gain with the rival current: " + gain + " vs " + cost);
    }

    /**
     * Change 285: a parked Outpost does not hide the dead Rocket. Seed 83235 g78fix3 Y60 P0 (a replay of loop-games/g78-s83235 from state-y54
     * with change 284): the kit industrialized on #350 left the Rocket engineless there, the Crew waits in out1 at Lagrange #354; stuck's
     * shield read the Rocket as the Outpost's relief ship, so the next kit "waited in the Hand" Y60-Y71.
     */
    @Test
    void theDeadRocketBesideAParkedOutpostHoldsTheSlot() {
        BotParams params = BotParams.defaults();
        FactoryNetworkGoal goal = network(params);
        GameState g = Sim.asCurrent(Json.read(TestSupport.fixture("g78fix3-s83235-y60.json").toString(), GameState.class), 0);
        assertNotNull(g.players.get(0).stacks.out1, "the Crew's Outpost is parked");
        assertNotNull(goal.deadView(g, 0), "the engineless Rocket on #350 holds the Rocket slot");
        assertTrue(goal.boosts(g, 0, null).stream().anyMatch(b -> "write-off".equals(b.to()) && "rocket".equals(b.params().get("stack"))), "the network asks its write-off");
    }

    @Test
    void aRocketAtTheBankIsNoDeadRocket() {
        BotParams params = BotParams.defaults();
        FactoryNetworkGoal goal = network(params);
        GameState g = Json.read(TestSupport.fixture("g37-s3327-y24.json").toString(), GameState.class);
        assertNull(goal.deadView(Sim.asCurrent(g, 1), 1));
    }
}
