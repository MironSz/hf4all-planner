package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 90: a stored plan's flight checks the real fuel aboard against the fuel its route spends (seed 85 P1 Y61, 2026-11-08: the plan's
 * ISRU refuels gave more than the real ones, the kit left the Bank with 1 fuel step and stood at Hohmann #72 for years).
 */
class StoredFlightFuelTest {

    private static final BotParams PARAMS = BotParams.defaults();

    @BeforeAll
    static void data() { TestSupport.data(); }

    @Test
    void aFlightPlannedOnMoreFuelThanAboardIsNoLongerValid() {
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(new CrewHomeGoal(PARAMS)));
        MacroAction fly = null;
        GameState g = null;
        int me = -1;
        for (String node : List.of("482", "523", "398", "116", "152", "257")) {
            GameState t = HomeBernalGoalTest.game();
            int m = t.current;
            Player p = t.players.get(m);
            StateOps.CrewLoc loc = StateOps.crewLocation(t, p);
            CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
            Stack r = Stack.at(node);
            r.cards.add(crew);
            p.stacks.rocket = r;
            StateOps.syncRocketDry(p);
            FuelTrack.addFuel(r.fuel, 12, "water");
            FlightLeaf f = new FlightLeaf(FlightLeaf.args("rocket", StateOps.bankNode(p), null), PARAMS);
            f.begin(planner.context());
            for (MacroAction a : f.propose(t, m, planner.context())) if (a.label().startsWith("fly the rocket")) fly = a;
            if (fly != null) { g = t; me = m; break; }
            planner.begin(List.of(new CrewHomeGoal(PARAMS)));
        }
        assertNotNull(fly, "a flight home that spends fuel");
        assertNull(fly.invalid(g, me), "valid on the fuel it was planned with");
        GameState less = Sim.copy(g);
        Stack r = less.players.get(me).stacks.rocket;
        r.fuel = FuelTrack.preview(Math.max(1, StateOps.cargoMass(less.players.get(me), "rocket")));
        StateOps.syncRocketDry(less.players.get(me));
        String why = fly.invalid(less, me);
        assertNotNull(why, "an empty tank flies no route that spends fuel");
        assertTrue(why.contains("fuel steps"), why);
        assertFalse(StateOps.atBank(less.players.get(me), r.node));
    }
}
