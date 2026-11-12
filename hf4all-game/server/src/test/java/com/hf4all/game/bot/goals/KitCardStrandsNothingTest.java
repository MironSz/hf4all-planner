package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.bot.goals.leaf.EtProduceLeaf;
import com.hf4all.game.model.GameState;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 245 (economy-02, ECO-02): seed 80012 g71 P0 Y60 - the Crew's Rocket on our Factory at Dione (644) gets home whole; with the
 * factory kit's CF069 made into it only the Crew would ({@code CrewHomeGoal.onlyCrewGetsHome}), so the change-167 guard refused the kit's
 * production every Turn to Y69 ("make the kit at our Factory Dione (1 ET productions), then fly the kit to Iapetus (out 1 Turns)").
 * The kit stays at its Site: its card is no cargo for the way home.
 */
class KitCardStrandsNothingTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    @Test
    void theKitsCardIsMadeIntoTheCrewsRocket() {
        GameState g = Sim.asCurrent(Json.read(TestSupport.fixture("g71-s80012-y60.json").toString(), GameState.class), 0); // loop-games/g71-s80012/state-y60.json
        int me = 0;
        assertEquals("644", g.players.get(me).stacks.rocket.node);
        BotParams params = BotParams.defaults();
        FactoryNetworkGoal network = new FactoryNetworkGoal(params);
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        planner.begin(List.of(new HomeBernalGoal(params), network, new GoodRocketGoal(params), new CrewHomeGoal(params)));
        GoalContext ctx = planner.context();
        assertTrue(network.assess(g, me).detail().startsWith("make the kit at our Factory Dione"), network.assess(g, me).detail());
        assertFalse(CrewHomeGoal.onlyCrewGetsHome(g, me, ctx, params), "the whole ship gets home before the production");
        FactoryKitGoal.Kit kit = FactoryKitGoal.kit(g, me, ctx);
        assertTrue(!kit.cards().isEmpty() && FactoryKitGoal.countsOn(kit, g, me, "CF069"), "CF069 is the kit's");

        EtProduceLeaf kitCard = new EtProduceLeaf(Map.of("site", "644", "card", "CF069", "into", "rocket"), params);
        kitCard.begin(ctx);
        List<MacroAction> made = kitCard.propose(g, me, ctx);
        assertEquals(1, made.size(), "the kit's production is proposed: " + made);
        assertTrue(made.get(0).label().contains("ET-produce"), made.get(0).label());
    }
}
