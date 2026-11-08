package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.Routes;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Site;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A ship without water still flies its free routes. Seed 7 P0 Y46: the kit stood at Lagrange 434 with no water, one free step from
 * the Sites its laser reaches; no routes at 0 fuel steps read as "no Site for the kit", so the prospect scored a loss and the kit was written off.
 */
class ZeroFuelRouteTest {

    private static final BotParams PARAMS = BotParams.defaults();
    private static final String HUB = "434", SITE = "438";

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState atTheHub(Fragment7Test.Setup s) {
        GameState g = Fragment7Test.kitRocketAtHome(s, 0);
        g.players.get(g.current).stacks.rocket.node = HUB;
        return g;
    }

    @Test
    void noWaterStillFliesTheFreeRoutes() {
        Fragment7Test.Setup s = Fragment7Test.setup();
        GameState g = atTheHub(s);
        RocketKit.Ship ship = RocketKit.shipOf(g, g.current, "rocket", s.ctx());
        assertEquals(0, ship.fuelSteps(), "no water aboard");
        Routes rt = RocketKit.routes(s.ctx(), ship, HUB, ship.fuelSteps(), g.cyclePos);
        assertNotNull(rt, "0 fuel steps are a search too");
        List<RoutePlan> free = rt.all(SITE);
        assertFalse(free.isEmpty(), "the hop to the Site is free");
        assertEquals(0, free.get(0).fuelSpent);
    }

    @Test
    void aClaimOneFreeHopAwayIsNoDeadEnd() {
        Fragment7Test.Setup s = Fragment7Test.setup();
        GameState g = atTheHub(s);
        StateOps.site(g, SITE).claim = g.current;
        FactoryNetworkGoal.Assessment a = s.goal().assess(g, g.current);
        assertFalse(a.detail().startsWith("no Site for the kit"), a.detail());
        assertEquals(SITE, a.site().node(), a.detail());
    }

    @Test
    void aKitWithASiteInReachIsNotStuck() {
        Fragment7Test.Setup s = Fragment7Test.setup();
        GameState g = atTheHub(s);
        int me = g.current;
        assertTrue(FactoryNetworkGoal.kitAboard(g, me), "the kit is aboard");
        assertTrue(s.goal().assess(g, me).stage() >= 3, s.goal().assess(g, me).detail());
        assertFalse(StuckShipGoal.stuck(g, me, s.ctx(), "rocket", PARAMS), "the network has a way on: " + s.goal().assess(g, me).detail());
    }

    @Test
    void aFlightForASiteThatWentBustIsOff() {
        Fragment7Test.Setup s = Fragment7Test.setup();
        GameState g = atTheHub(s);
        int me = g.current;
        StateOps.site(g, SITE).claim = me; // as the plan's simulation had it
        FlightLeaf leaf = new FlightLeaf(FlightLeaf.args("rocket", SITE, null), PARAMS);
        leaf.begin(s.ctx());
        leaf.receive(g, me, List.of());
        MacroAction fly = leaf.propose(g, me, s.ctx()).get(0);
        assertNull(fly.invalid(g, me), "the Site is open");
        Site real = StateOps.site(g, SITE);
        real.claim = null;
        real.busted = true;
        assertTrue(fly.invalid(g, me).contains("Bust"), "the real prospect lost: " + fly.invalid(g, me));
    }
}
