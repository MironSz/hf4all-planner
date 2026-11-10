package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.goals.leaf.WriteOffLeaf;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 167: the Crew's Rocket on our Factory far from home, whose whole ship has no way home even after the refuels there, while the Crew
 * alone has one (seed 23 g09 P1 Y60-Y84: on Dione with a dry mass of 15, a 17-step Strip, the Crew's 9 fuel per Burn and a solar Hall
 * Effect dead at Saturn; the next kit waited in the Hand for 24 years). The crew-home goal prices the drop, the refuels and the way home,
 * and asks the cards-only write-off; the factory network prices that way instead of the stranded view.
 */
class CrewDropsCargoTest {

    private static final BotParams PARAMS = BotParams.defaults();

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState dione() {
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        Stack r = Stack.at("644"); // Dione
        r.cards.add(crew);
        int uid = 991200;
        for (String id : List.of("CT045", "CD101", "CT047", "CG113", "CX090", "CT055", "CG105")) r.cards.add(CardInst.patent(id, "w", uid++)); // the g09 P1 Rocket
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        Site s = new Site();
        s.claim = me;
        s.factory = true;
        g.sites.put("644", s);
        return g;
    }

    @Test
    void theCrewAloneFliesHomeWhenTheWholeShipCannot() {
        GameState g = dione();
        int me = g.current;
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        CrewHomeGoal home = new CrewHomeGoal(PARAMS);
        planner.begin(List.of(home, new StuckShipGoal("rocket", PARAMS)));
        var ctx = planner.context();
        RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
        assertNotNull(ship, "the Crew is an engine");
        assertEquals(0, FuelTrack.fuelSteps(g.players.get(me).stacks.rocket.fuel), "no fuel aboard");
        assertNull(RocketKit.returnHome(g, me, ctx, ship), "no way home on the fuel aboard");
        assertNull(RocketKit.afterRefuels(g, me, ctx, ship, List.of(StateOps.bankNode(g.players.get(me)))), "nor after the refuels: the Strip is short");
        CrewHomeGoal.Dropped d = home.dropped(g, me);
        assertNotNull(d, "the Crew alone, the cargo in the Hand, gets home");
        assertTrue(d.refuels() > 0, "after refuels on our Factory: " + d);
        assertEquals(7, d.cards(), "the seven cards to the Hand");
        Currency cur = new Currency(PARAMS);
        assertEquals(cur.turns(d.steps()), home.raw(g, me), 1e-9, "priced as the drop, the refuels and the way home, not as the write-off");
        List<Boost> asks = home.boosts(g, me, ctx);
        assertTrue(asks.stream().anyMatch(b -> b.to().equals(WriteOffLeaf.NAME) && "only".equals(b.params().get("cards"))),
                "the cards-only write-off is asked: " + asks);
        assertFalse(StuckShipGoal.stuck(g, me, ctx, "rocket", PARAMS), "on our Factory, with a way home: not stuck");
    }
}
