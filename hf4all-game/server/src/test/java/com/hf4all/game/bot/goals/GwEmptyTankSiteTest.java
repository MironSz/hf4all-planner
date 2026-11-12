package com.hf4all.game.bot.goals;

import com.google.gson.JsonArray;
import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Engines;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.engine.Isotope;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Stack;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 304 (expansion-16, B056): seed 96391 (g66 replay y66y30-A2, a03e253 + WIP 280 + 302) P1 Y72 - the Crew's Rocket with the Operational
 * Levitated Dipole (0 per Burn) on our Factory at Ceres, its tank empty; Ceres refuels water. Previewed with isotopes the GW kept its afterburn,
 * "2 refuels, then fly to our Factory Vesta" (the made kit) was read on it; after one refuel the GW had no afterburn and no way on, so every
 * refuel scored a loss and the Rocket stood there from Y65 to Y84. On a Site the empty tank is previewed with the refuel the Site gives.
 */
class GwEmptyTankSiteTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    @Test
    void theEmptyTankOnAWaterSiteKeepsNoGwAfterburnAndTheRefuelGains() {
        int me = 1;
        GameState g = Sim.asCurrent(Json.read(TestSupport.fixture("g66-s96391-y72.json").toString(), GameState.class), me); // loop replay y66y30-A2, state-y72
        Stack r = g.players.get(me).stacks.rocket;
        assertEquals("353", r.node, "the Rocket on our Factory at Ceres");
        assertTrue(r.cards.stream().anyMatch(Isotope::isGw), "the Levitated Dipole aboard");
        assertFalse(Operations.isotopeRefuelOn(g, g.players.get(me), "353"), "Ceres refuels water");
        BotParams params = BotParams.defaults();

        GoalPlanner planner = planner(params, new FactoryNetworkGoal(params));
        RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", planner.context());
        assertNotNull(ship);
        assertEquals(0, ship.fuelSteps(), "the tank empty");
        for (Engines.Handle h : ship.engines())
            if (h.idx() < r.cards.size() && Isotope.isGw(r.cards.get(h.idx()))) assertFalse(h.canAfterburn(), "no GW afterburn on the water Ceres gives: " + h);

        double d0 = new FactoryNetworkGoalProbe(params).distance(g, me);
        GameState c = Sim.copy(g);
        List<Operations.RefuelOpt> opts = Operations.refuelOptions(c);
        int idx = -1;
        for (int i = 0; i < opts.size(); i++) if ("rocket".equals(opts.get(i).key) && "factory".equals(opts.get(i).kind) && opts.get(i).grade == null) idx = i;
        assertTrue(idx >= 0, "the Factory refuel at Ceres");
        JsonArray a = new JsonArray();
        a.add(idx); a.add("rocket"); a.add(false); a.add((String) null);
        Rpc.call(c, "ops.refuel", a);
        int fts = c.players.get(me).stacks.rocket.ftsOr0();
        JsonArray b = new JsonArray();
        b.add(fts); b.add("water"); b.add("rocket");
        Rpc.call(c, "actions.ftToFuel", b);
        c = Sim.asCurrent(c, me);
        double d1 = new FactoryNetworkGoalProbe(params).distance(c, me);
        assertTrue(d1 < d0, "the refuel brings the kit nearer: " + d0 + " -> " + d1);
    }

    private static GoalPlanner planner(BotParams params, FactoryNetworkGoal goal) {
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        planner.begin(List.of(new HomeBernalGoal(params), goal, new GoodRocketGoal(params), new GwRocketGoal(params)));
        return planner;
    }

    /** A fresh network goal in its own planner per position (no memo shared between the two). */
    private static final class FactoryNetworkGoalProbe {
        private final FactoryNetworkGoal goal;
        FactoryNetworkGoalProbe(BotParams params) { goal = new FactoryNetworkGoal(params); planner(params, goal); }
        double distance(GameState g, int me) { return goal.distance(g, me); }
    }
}
