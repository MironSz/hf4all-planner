package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.bot.Simulator;
import com.hf4all.game.bot.goals.leaf.RescueLeaf;
import com.hf4all.game.engine.Actions;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 299 (HUB-12): the Crew's Outpost on our Factory (change 199) leaves the Rocket's cards in the Hand (the Crew and Colonists stay). Seed 60211 g88 P1
 * (loop-games/g88-s60211/state-y30.json, out1 swapped back into the Rocket = the Y29 position): the factory kit made its robonaut (Nanobot,
 * the MET Steamer's Black-Side) into the Crew's Rocket on our Factory at Mars: Arsia Mons caves, the Rocket became out1 with it, and the kit
 * at the Home Bernal read "missing [robonaut]" Y29-Y78 with no Rocket built.
 */
class CrewOutpostKitTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final int ME = 1;

    @Test
    void theCrewsOutpostLeavesTheKitsRobonautInTheHand() {
        BotParams params = BotParams.defaults();
        StuckShipGoal stuck = new StuckShipGoal("rocket", params);
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        planner.begin(List.of(new HomeBernalGoal(params), new FactoryNetworkGoal(params), stuck));
        GameState g = Sim.asCurrent(Json.read(TestSupport.fixture("g88-s60211-y30.json").toString(), GameState.class), ME);
        Actions.swapRocket(g, "out1"); // the Y29 position: the Crew's Rocket with the made robonaut on our Factory
        Player p = g.players.get(ME);
        assertNotNull(p.stacks.rocket);
        assertTrue(p.stacks.rocket.cards.stream().anyMatch(StuckShipGoal::gwParkDrop), "the made robonaut is aboard");
        // The outpost ask stuck-ship sends for the Crew marooned on our Factory (change 199) carries drop=crew since change 299.
        Boost park = Boost.of(com.hf4all.game.bot.GoalId.of(stuck), RescueLeaf.NAME, StuckShipGoal.crewParkArgs("out1"), Boost.Strength.HIGH, "the Crew's Outpost");
        assertEquals("crew", park.params().get("drop"), "the Rocket's cards go to the Hand first");
        RescueLeaf leaf = new RescueLeaf(park.params(), params);
        leaf.begin(planner.context());
        leaf.receive(g, ME, List.of(park));
        List<MacroAction> ps = leaf.propose(g, ME, planner.context());
        assertEquals(1, ps.size(), "the park: " + ps);
        Simulator sim = new Simulator(g, ME, params);
        assertTrue(ps.get(0).run(sim), ps.get(0).label());
        Player after = sim.state().players.get(ME);
        assertTrue(after.stacks.rocket == null, "the Rocket slot is free");
        assertTrue(after.stacks.out1.cards.stream().anyMatch(c -> c.crew != null), "the Crew stays in the Outpost");
        assertTrue(after.stacks.out1.cards.stream().noneMatch(StuckShipGoal::crewParkDrop), "only the Crew (and Colonists) in the Outpost: " + after.stacks.out1.cards.size());
        assertTrue(after.hand.size() > p.hand.size(), "the robonaut is a Hand card for the next kit");
    }
}
