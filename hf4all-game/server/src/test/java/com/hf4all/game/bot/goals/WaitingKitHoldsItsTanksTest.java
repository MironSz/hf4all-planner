package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.bot.goals.leaf.AquasLeaf;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 288 (economy-03, EXP-09): seed 83235 g78 P1 Y49 - the boosted type-V kit at the Bank, the Rocket away (off to Hygiea for a GW's
 * supports): "the kit waits for a ship" asked only the Rocket home, so the 11 Aquas of its leg to Dione were held by nothing; a boost for room
 * in the Hand took 5 and the second Bernal 10. The waiting kit now holds maxFuelTanks + the reserve as a soft ask: in the money leaf's demand
 * (its price of a spend), never in {@link AquasLeaf#free} (no boost blocked - the ship's own engine still goes up).
 */
class WaitingKitHoldsItsTanksTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    @Test
    void theWaitingKitAsksItsTanksSoftly() {
        GameState g = Sim.asCurrent(Json.read(TestSupport.fixture("g78-s83235-y48.json").toString(), GameState.class), 1); // loop-games/g78-s83235/state-y48.json
        int me = 1;
        Player p = g.players.get(me);
        p.stacks.rocket.node = "72"; // Y49: the Rocket away from the Bank (80), the kit's cards on the Home Bernal there
        BotParams params = BotParams.defaults();
        FactoryNetworkGoal network = new FactoryNetworkGoal(params);
        AquasLeaf money = new AquasLeaf(params);
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        planner.begin(List.of(new HomeBernalGoal(params), network, new GoodRocketGoal(params), new CrewHomeGoal(params), money));
        GoalContext ctx = planner.context();
        assertTrue(network.assess(g, me).detail().startsWith(FactoryNetworkGoal.WAITS), network.assess(g, me).detail());

        List<Boost> asks = network.boosts(g, me, ctx);
        Boost soft = asks.stream().filter(b -> AquasLeaf.NAME.equals(b.to())).findFirst().orElseThrow(() -> new AssertionError("an Aquas ask: " + asks));
        int amount = params.factoryNetwork.maxFuelTanks + params.economy.reserveAquas;
        assertEquals(String.valueOf(amount), soft.params().get("amount"), soft.toString());
        assertEquals(AquasLeaf.SOFT, soft.params().get("hold"));

        money.receive(g, me, List.of(soft));
        assertEquals(amount, money.demand(), "a spend is priced against the waiting kit's tanks");
        assertEquals(p.aquas, AquasLeaf.free(g, me, ctx, null), "no boost is blocked by a soft ask");
    }
}
