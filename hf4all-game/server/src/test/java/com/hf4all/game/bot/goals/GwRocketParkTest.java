package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.bot.goals.leaf.RescueLeaf;
import com.hf4all.game.engine.Actions;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 238 (B027): the GW Rocket without the Crew and with no engine left on our Factory is parked there as an Outpost. Seed 1451 g69 P1 Y60
 * (loop-games/g69-s1451/state-y60.json): the Crossfire H-B Focus Fusion (non-Operational), a robonaut and a Colonist in the Rocket on our Factory at
 * Titan: Ontario Lacus (#1149), the Crew at the Home Bernal, the kit there "waiting for a ship"; change 136 kept the Rocket from being stuck,
 * so it held the Rocket slot Y58-Y76.
 */
class GwRocketParkTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final int ME = 1;

    private record Seat(FactoryNetworkGoal network, StuckShipGoal stuck) {}

    private static Seat seat(BotParams params) {
        FactoryNetworkGoal network = new FactoryNetworkGoal(params);
        StuckShipGoal stuck = new StuckShipGoal("rocket", params);
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        planner.begin(List.of(new HomeBernalGoal(params), network, new GoodRocketGoal(params), stuck, new GwRocketGoal(params)));
        return new Seat(network, stuck);
    }

    private static GameState g69() {
        return Sim.asCurrent(Json.read(TestSupport.fixture("g69-s1451-y60.json").toString(), GameState.class), ME);
    }

    @Test
    void theDeadGwRocketIsParkedOnItsFactory() {
        BotParams params = BotParams.defaults();
        Seat s = seat(params);
        GameState g = g69();
        StuckShipGoal.Variant first = s.stuck().variants(g, ME).get(0);
        assertEquals("outpost", first.kind(), "the park, not the write-off (a Colonist aboard, the GW made again): " + s.stuck().variants(g, ME));
        assertEquals("out1", first.out());
        assertTrue(s.stuck().boosts(g, ME, null).stream().anyMatch(b -> RescueLeaf.NAME.equals(b.to()) && "park".equals(b.params().get("step"))));

        GameState view = s.network().deadView(g, ME);
        assertNotNull(view, "the dead GW Rocket holds the Rocket slot");
        Player vp = view.players.get(ME);
        assertNull(vp.stacks.rocket, "the slot is free in the view");
        assertTrue(vp.stacks.out1.cards.stream().anyMatch(com.hf4all.game.engine.Isotope::isGw), "the GW stays on its Factory as out1");
        assertTrue(vp.stacks.out1.cards.stream().noneMatch(StuckShipGoal::gwParkDrop), "the kit's robonaut goes to the Hand");
        assertTrue(s.stuck().boosts(g, ME, null).stream().anyMatch(b -> "gw".equals(b.params().get("drop"))), "stuck-ship asks the same park");
        List<Boost> asks = s.network().boosts(g, ME, null);
        assertTrue(asks.stream().anyMatch(b -> RescueLeaf.NAME.equals(b.to()) && "out1".equals(b.params().get("out"))), asks.toString());

        // The planner reads the distances after the Turn, the rival current: the park is a gain of the network.
        GameState parked = Sim.copy(g); // the park with drop=gw: the kit's robonaut to the Hand, then the swap
        com.hf4all.game.model.Stack r = parked.players.get(ME).stacks.rocket;
        for (int i = r.cards.size() - 1; i >= 0; i--) if (StuckShipGoal.gwParkDrop(r.cards.get(i))) Actions.voluntaryDecommission(parked, "rocket", i);
        Actions.swapRocket(parked, "out1");
        GameState rivalNow = Sim.copy(g), rivalAfter = Sim.copy(parked);
        rivalNow.current = 1 - ME;
        rivalAfter.current = 1 - ME;
        double gain = s.network().distance(rivalNow, ME) - s.network().distance(rivalAfter, ME);
        assertTrue(gain > 1.0, "the park's gain with the rival current: " + gain);
    }

    @Test
    void theGwRocketWithTheCrewAboardKeepsItsExemption() {
        BotParams params = BotParams.defaults();
        Seat s = seat(params);
        GameState g = g69();
        Player p = g.players.get(ME);
        CardInst crew = p.stacks.kalpana.cards.stream().filter(c -> c.crew != null).findFirst().orElseThrow();
        p.stacks.kalpana.cards.remove(crew);
        p.stacks.rocket.cards.add(crew);
        assertNull(StuckShipGoal.gwParkSlot(g, ME, null), "the Crew aboard: change 136 still holds (or change 199 for the marooned Crew)");
    }
}
