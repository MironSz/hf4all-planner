package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.TestRoutes;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 120: a route that lands on a Site on the way keeps the liftoff reserve there (the invariant fuel-for-return, WNIOSKI 5). Seed 109
 * fix116 P1 Y67-Y72: the kit's route to Titan: Kraken Mare landed on Titan Aerostat with 5 fuel steps of the 9 the reserve asked; the invariant
 * refused every flight and the kit stood 2 Turns from its Site.
 */
class StopsSafelyTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();

    @Test
    void aLandingOnTheWayKeepsTheLiftoffReserve() {
        GameState g = StateOps.newGame(7, 2, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)), List.of("m0", "m1", "m2"), false, true);
        g.current = 0;
        Player p = g.players.get(0);
        GameMap map = GameData.get().map;
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        StateOps.syncFuelDry(p, loc.key());
        p.stacks.rocket = Stack.at("33");
        p.stacks.rocket.cards.add(crew);
        StateOps.syncRocketDry(p);
        RocketKit.Ship ship = RocketKit.shipOf(g, 0, "rocket", null);
        int net = ship.engines().get(0).net();
        GameMap.Node stop = map.sites().stream().filter(n -> n.size > 0 && n.size < net && !n.atmo && n.syn == null).findFirst().orElseThrow();
        GameMap.Node end = map.sites().stream().filter(n -> n.size > 0 && n.size < net && !n.id.equals(stop.id)).findFirst().orElseThrow();
        RoutePlan dry = TestRoutes.twoLegs("33", stop.id, 0, end.id, 0);
        assertFalse(RocketKit.stopsSafely(g, 0, ship, dry, PARAMS), "no fuel left on " + stop.name + " for the liftoff");
        RoutePlan wet = TestRoutes.twoLegs("33", stop.id, 20, end.id, 0);
        assertTrue(RocketKit.stopsSafely(g, 0, ship, wet, PARAMS), "the reserve kept on " + stop.name);
        assertTrue(RocketKit.stopsSafely(g, 0, ship, TestRoutes.oneLeg("33", List.of(end.id), 0), PARAMS), "the end is landsSafely's");
        com.hf4all.game.model.Site s = StateOps.site(g, stop.id);
        s.factory = true;
        s.claim = 0;
        assertTrue(RocketKit.stopsSafely(g, 0, ship, dry, PARAMS), "our Factory refuels");
    }

    @Test
    void theTanksLoadedKeepTheReserveOfALandingOnTheWay() {
        // Change 135 (seed 131 fix129 P0 Y51-Y60): the kit loaded the tanks of its final landing only; from the first Space on its route to Titan:
        // Kraken Mare failed stopsSafely on the Size-9 stop before it, the remembered Site was dropped and the target hopped for 8 years.
        GameState g = StateOps.newGame(7, 2, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)), List.of("m0", "m1", "m2"), false, true);
        g.current = 0;
        Player p = g.players.get(0);
        GameMap map = GameData.get().map;
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        StateOps.syncFuelDry(p, loc.key());
        p.stacks.rocket = Stack.at("33");
        p.stacks.rocket.cards.add(crew);
        StateOps.syncRocketDry(p);
        RocketKit.Ship ship = RocketKit.shipOf(g, 0, "rocket", null);
        int net = ship.engines().get(0).net();
        GameMap.Node stop = map.sites().stream().filter(n -> n.size > 0 && n.size < net && !n.atmo && n.syn == null).findFirst().orElseThrow();
        GameMap.Node end = map.sites().stream().filter(n -> n.size > 0 && n.size < net && !n.id.equals(stop.id)).findFirst().orElseThrow();
        // 10 steps spent, 6 of them before the stop: 4 left there.
        RoutePlan r = TestRoutes.twoLegs("33", stop.id, 4, end.id, 0, 10);
        int reserve = RocketKit.liftoffReserve(ship, r, stop, PARAMS);
        assertTrue(reserve > 4, "the fixture's stop is below the reserve");
        assertEquals(6 + reserve, RocketKit.stopsFuel(g, 0, ship, r, PARAMS), "the steps to the stop and its reserve");
        assertFalse(RocketKit.stopsSafely(g, 0, ship, r, PARAMS));
        int extra = 6 + reserve - 10; // the same route with the tanks of stopsFuel aboard keeps the reserve
        RoutePlan loaded = TestRoutes.twoLegs("33", stop.id, 4 + extra, end.id, extra, 10);
        assertEquals(6 + reserve, RocketKit.stopsFuel(g, 0, ship, loaded, PARAMS), "the need does not depend on the fuel assumed");
        assertTrue(RocketKit.stopsSafely(g, 0, ship, loaded, PARAMS));
        assertEquals(0, RocketKit.stopsFuel(g, 0, ship, TestRoutes.oneLeg("33", List.of(end.id), 0), PARAMS), "no landing on the way");
    }
}
