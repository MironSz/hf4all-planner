package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.model.GameState;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 296 (PRG-03): seed 47937 g82 P1 Y25 - the factory network's wanted type is a vote of the cards the rocket goal values, here
 * M, S and C at 2 each. The tie went by the HashMap's order, which follows the cards' order: the Hand's order chose C or S, the kit's price
 * moved 3.93 <-> 5.15-5.39, and the sale of the spare Salt-cooled Reflux Tube read as factory-network -0.142 - the seat with 2 Aquas and a
 * full Hand chose "nothing" in Y25 and Y26. Fixture: g82 replayed from Y24 on bot-loop c5bc8fe, at Y25 (P1 to move).
 */
class WantedTypeTieTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static FactoryNetworkGoal network(BotParams params) {
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        List<Goal> goals = new ArrayList<>(Goals.standard(params));
        planner.begin(goals);
        for (Goal x : goals) if (x instanceof FactoryNetworkGoal f) return f;
        throw new AssertionError("no factory network");
    }

    @Test
    void theWantedTypeAndTheSpareSaleDoNotHangOnTheHandsOrder() {
        BotParams params = BotParams.defaults();
        int me = 1;
        GameState g = Sim.asCurrent(Json.read(TestSupport.fixture("g82-s47937-y25.json").toString(), GameState.class), me);
        g.turn = com.hf4all.game.model.Turn.fresh();
        assertEquals(List.of("CD093", "CX081", "CD096", "CX085", "CD094"), g.players.get(me).hand);

        FactoryNetworkGoal fn = network(params);
        String type = fn.wantedType(g, me);
        double before = fn.distance(g, me);
        GameState swapped = Sim.copy(g);
        Collections.swap(swapped.players.get(me).hand, 0, 4);
        FactoryNetworkGoal fs = network(params);
        assertEquals(type, fs.wantedType(swapped, me), "the same cards in another order");
        assertEquals(before, fs.distance(swapped, me), 1e-9, fs.status(swapped, me));

        GameState sold = Sim.copy(g);
        sold.players.get(me).hand.remove("CD096"); // the spare Salt-cooled Reflux Tube, sold for 3
        sold.players.get(me).aquas += 3;
        FactoryNetworkGoal fsold = network(params);
        assertEquals(type, fsold.wantedType(sold, me));
        assertTrue(fsold.distance(sold, me) <= before, "the spare's sale costs the network nothing: " + before + " -> " + fsold.distance(sold, me) + " " + fsold.status(sold, me));
    }
}
