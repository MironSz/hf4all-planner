package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.model.GameState;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 273 (expansion-11, ECO-03, B050): seed 26883 g70 P0 Y60 - the Crew's Rocket home at the Bank (91) with its last trip's 8 cards, the
 * type H/M kit and the good rocket's kit on the Home Bernal there. The whole load is Dry Mass 25 over the limit 23 (F2a): every engine refused,
 * and the network read "the kit waits for a ship" from Y56 to Y75. The kit ship flies lean: the kit, the good rocket's kit and the Colonist;
 * the Rocket's other 5 cards are unloaded onto the Home Bernal first.
 */
class LeanKitShipTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    @Test
    void theKitFliesLeanWhenTheWholeLoadIsGrounded() {
        GameState g = Sim.asCurrent(Json.read(TestSupport.fixture("g70-s26883-y60.json").toString(), GameState.class), 0); // loop-games/g70-s26883/state-y60.json
        int me = 0;
        assertEquals("91", g.players.get(me).stacks.rocket.node);
        BotParams params = BotParams.defaults();
        FactoryNetworkGoal goal = new FactoryNetworkGoal(params);
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        planner.begin(List.of(new HomeBernalGoal(params), goal, new GoodRocketGoal(params)));
        GoalContext ctx = planner.context();
        FactoryNetworkGoal.Assessment a = goal.assess(g, me);
        assertNotNull(a.kit(), "the boosted kit");
        assertFalse(a.detail().startsWith("the kit waits for a ship"), "a ship for the kit: " + a.detail());
        List<FactoryNetworkGoal.KitShip> ships = FactoryNetworkGoal.kitShips(g, me, a.kit(), ctx);
        assertFalse(ships.isEmpty(), "the lean ship flies");
        Set<Integer> cargo = ships.get(0).cargo();
        assertTrue(cargo.contains(1018) && cargo.contains(1041) && cargo.contains(1008), "the kit's radiator, the good rocket's generator and the Colonist fly: " + cargo);
        assertEquals("kalpana", FactoryNetworkGoal.stowKey(g, me));
        assertEquals(Set.of(1024, 1031, 1009, 1028, 1040), Set.copyOf(FactoryNetworkGoal.leanExtras(g, me, cargo)), "the Rocket's other cards stay at the Bank");
    }
}
