package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.Simulator;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Review p8 (ship-quality): a White-Side card of the Home Bernal on the Rocket's Space is a set card like the Rocket's own - the ship-trip
 * takes it aboard first (a free transfer), and its Black-Side aboard ends the trip.
 */
class ShipTripLoadTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();

    private static GoalContext ctx() {
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(new HomeBernalGoal(PARAMS), new FactoryNetworkGoal(PARAMS)));
        return planner.context();
    }

    @Test
    void aBernalCardOfTheSetGoesAboardFirstAndItsBlackSideEndsTheTrip() {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        Stack bernal = p.stacks.get(BernalStack.KALPANA);
        assertNotNull(bernal, "the Home Bernal is anchored");
        String id = null;
        for (String c : g.decks.get("thruster")) if (GameData.get().cards.def(c).b != null) { id = c; break; }
        assertNotNull(id, "a thruster with a Black-Side");
        g.decks.get("thruster").remove(id);
        CardInst card = CardInst.patent(id, "w", 4242);
        bernal.cards.add(card);
        p.stacks.rocket = Stack.at(bernal.node);
        p.stacks.rocket.cards.add(CardInst.patent(bernal.cards.get(0).id, bernal.cards.get(0).side, 4243));
        StateOps.syncRocketDry(p);

        ShipTripBuilder.Target t = new ShipTripBuilder.Target("340", List.of(), List.of(4242), List.of());
        assertTrue(ShipTripBuilder.holder(g, me, 4242) == bernal, "the card is found in the Bernal");
        GameState start = Json.copy(g, GameState.class);
        MacroAction a = ShipTripBuilder.next(null, t, g, me, ctx(), PARAMS);
        assertNotNull(a, "a step is proposed");
        assertTrue(a.label().contains("transfer"), a.label());
        Simulator sim = new Simulator(g, me, PARAMS);
        assertTrue(a.run(sim), sim.lastRefusal());
        Player sp = sim.state().players.get(me);
        assertTrue(sp.stacks.rocket.cards.stream().anyMatch(c -> Integer.valueOf(4242).equals(c.uid)), "the card is aboard");

        var done = ShipTripBuilder.done(start, me, t);
        assertFalse(done.test(sim.state()), "aboard on its White-Side: not done");
        for (CardInst c : sp.stacks.rocket.cards) if (Integer.valueOf(4242).equals(c.uid)) c.side = "b";
        assertTrue(done.test(sim.state()), "its Black-Side aboard ends the trip");
    }
}
