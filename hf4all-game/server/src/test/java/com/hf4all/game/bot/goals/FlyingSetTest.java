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

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Review p11 (ship-quality, q9-s11485 Y60 P0): the Rocket at the Bank, the Colliding Beam H-B Fusion set at our D Factory on Hyperion was lost - the
 * best kit of all the cards took a White-Side Hand card, or the Hand's kit left the flips out, and the set was dropped. Rated on the cards that
 * fly (the Rocket's, the flips, no White-Side Hand card) it is a Factory set worth more than a VP over the horizon; it was never made.
 */
class FlyingSetTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static BotParams params() {
        BotParams p = BotParams.defaults();
        p.goodRocket.qModel = true;
        p.goodRocket.qPerTurn = true;
        p.goodRocket.qOneEngine = true;
        p.goodRocket.strongFuel = 1;
        return p;
    }

    @Test
    void aSetIsRatedOnTheCardsThatFly() {
        BotParams params = params();
        int me = 0;
        GameState g = Sim.asCurrent(Json.read(TestSupport.fixture("q9-s11485-y60.json").toString(), GameState.class), me);
        g.turn = com.hf4all.game.model.Turn.fresh();
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        GoodRocketGoal ship = new GoodRocketGoal(params);
        RocketPickupGoal pickup = new RocketPickupGoal(params);
        planner.begin(List.of(new HomeBernalGoal(params), new FactoryNetworkGoal(params), ship, pickup));
        ship.begin(planner.context());
        pickup.begin(planner.context());
        List<GoodRocketGoal.BlackSide> sets = pickup.factorySets(g, me);
        assertTrue(sets.stream().anyMatch(b -> b.name().contains("Colliding Beam") && "1147".equals(b.node())), "the Hyperion set: " + sets);
        for (GoodRocketGoal.BlackSide b : sets) assertFalse(b.kit().inHand(), "a Factory set flies without a Hand boost: " + b);
    }
}
