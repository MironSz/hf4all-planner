package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.Simulator;
import com.hf4all.game.bot.goals.leaf.TransferLeaf;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 330 (DB-01): loop g103-s57649, state-y60 resumed on bot-loop 9df65b6 (change 170). P0's second Bernal is aboard the Rocket at the
 * Bank (Lagrange Burn #80) from Y63; "fly the second Bernal toward Lagrange #354" was refused every Turn ("the leg needs 6 tanks, the Bank
 * pays for 4") while the Aquas went into TW boosts and research - and the boosts into the Rocket left it net 0 with the Bernal aboard (Y69).
 */
class DirtsideTankMoneyTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();

    private static GameState load(String name) throws Exception {
        GameState g = Json.read(new String(DirtsideTankMoneyTest.class.getClassLoader().getResourceAsStream("fixtures/" + name).readAllBytes(),
                StandardCharsets.UTF_8), GameState.class);
        g.pending = null;
        g.current = 0;
        return g;
    }

    private static DirtsideBernalGoal goal(GoalPlanner planner) {
        DirtsideBernalGoal goal = new DirtsideBernalGoal(PARAMS);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(goal));
        goal.begin(planner.context());
        return goal;
    }

    @Test
    void theTankMoneyOfTheBernalAboardIsPricedSoSpendingItCostsAndEarningItPays() throws Exception {
        GameState g = load("dirtside-aboard-y64.json");
        int me = 0;
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        DirtsideBernalGoal goal = goal(planner);
        Player p = g.players.get(me);
        assertTrue(DirtsideBernalGoal.aboard(p), "the second Bernal is aboard the Rocket");
        assertEquals("atAnchorage", goal.stagesLeft(g, me).get(0));
        int tanks = goal.flightTanks(g, me);
        int purse = p.aquas - PARAMS.economy.reserveAquas;
        assertTrue(tanks > purse, "the flight needs more tanks (" + tanks + ") than the purse pays (" + purse + ")");
        assertTrue(goal.flightPrice(g, me) > 0, "the money short is priced");
        assertTrue(goal.status(g, me).contains("flight " + tanks + " tanks, purse " + purse), goal.status(g, me));

        GameState poorer = Json.copy(g, GameState.class);
        poorer.players.get(me).aquas -= 1;
        assertTrue(goal.distance(poorer, me) > goal.distance(g, me) + 1e-9, "an Aqua spent delays the flight");
        GameState richer = Json.copy(g, GameState.class);
        richer.players.get(me).aquas += tanks - purse;
        assertEquals(0, goal.flightPrice(richer, me), 1e-9, "the purse pays the tanks");
        assertTrue(goal.distance(richer, me) < goal.distance(g, me) - 1e-9, "the Aquas for the tanks score");
    }

    @Test
    void aRocketTooHeavyForTheBernalAboardParksItsOtherCardsAtTheHomeBernal() throws Exception {
        GameState g = load("dirtside-aboard-y69.json");
        int me = 0;
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        DirtsideBernalGoal goal = goal(planner);
        assertTrue(DirtsideBernalGoal.aboard(g.players.get(me)), "the second Bernal is aboard the Rocket");
        assertTrue(goal.carry(g, me, goal.carrier(g, me, List.of()), g.players.get(me).stacks.rocket.cards) == null, "the Rocket as it stands no longer carries it");
        double before = goal.distance(g, me);
        Boost park = goal.boosts(g, me, planner.context()).stream().filter(b -> TransferLeaf.NAME.equals(b.to()) && "rocket".equals(b.params().get("from"))).findFirst().orElse(null);
        assertNotNull(park, "the parking ask: " + goal.status(g, me));
        List<MacroAction> props = new TransferLeaf(park.params(), PARAMS).propose(g, me, planner.context());
        assertFalse(props.isEmpty(), "a proposal");
        Simulator sim = new Simulator(g, me, PARAMS);
        assertTrue(props.get(0).run(sim), "it runs: " + props.get(0).label());
        GameState parked = sim.state();
        assertTrue(goal.flightTanks(parked, me) >= 0, "the lean Rocket carries the Bernal aboard");
        assertTrue(goal.distance(parked, me) < before - 1e-9, "the parking scores: " + before + " -> " + goal.distance(parked, me));
    }
}
