package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.bot.goals.leaf.EtProduceLeaf;
import com.hf4all.game.model.GameState;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 271 (EXP-12): seed 1451 g69 P0 Y55-Y61 - the Crew's Rocket on our new Factory at Dione (V) kept "ET-produce Pulsed Plasmoid at
 * Dione" (the Rocket's CT047 remade on its Black-Side) as its cruise target: leaving read as losing it, but EtProduceLeaf refuses the remake
 * (change 167: after it only the Crew gets home, the whole ship does before it), so it was never made - 7 years at Dione. The set the leaf
 * refuses is no target, no ask and no stop now.
 */
class StrandingRemakeTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    @Test
    void aRemakeThatLeavesOnlyTheCrewAWayHomeIsNoTarget() {
        BotParams params = BotParams.defaults();
        int me = 0;
        GameState g = Sim.asCurrent(Json.read(TestSupport.fixture("g69-s1451-y60.json").toString(), GameState.class), me);
        g.turn = com.hf4all.game.model.Turn.fresh();
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        GoodRocketGoal rocket = new GoodRocketGoal(params);
        CruiseEngineGoal cruise = new CruiseEngineGoal(params);
        RocketPickupGoal pickup = new RocketPickupGoal(params);
        planner.begin(List.of(new HomeBernalGoal(params), new FactoryNetworkGoal(params), rocket, cruise, pickup, new CrewHomeGoal(params)));
        assertFalse(CrewHomeGoal.onlyCrewGetsHome(g, me, planner.context(), params), "the whole ship gets home from Dione now");
        GoodRocketGoal.BlackSide plasmoid = rocket.blackSides(g, me).stream().filter(b -> b.name().contains("Pulsed Plasmoid")).findFirst().orElseThrow();
        assertFalse(rocket.makeable(g, me, plasmoid), "made, only the Crew gets home: the leaf refuses it");
        assertFalse(cruise.status(g, me).contains("Pulsed Plasmoid"), cruise.status(g, me));
        List<Boost> asks = cruise.boosts(g, me, planner.context());
        assertTrue(asks.stream().noneMatch(b -> EtProduceLeaf.NAME.equals(b.to()) && "1044".equals(b.params().get("uid"))), "no remake asked: " + asks.stream().map(Boost::note).toList());
        assertFalse(pickup.status(g, me).contains("Pulsed Plasmoid"), "no stop for it: " + pickup.status(g, me));
    }
}
