package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.bot.goals.leaf.WriteOffLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Fragment 9 (BOT-KONCEPCJA-3, section 9), the stuck-ship goal: a stack with no way to a Bank or a Factory of ours is stuck; the
 * goal acts once it was stuck for more than {@code stuckShip.confirmTurns} real Turns, prices its variants (the flight to a water
 * Site where its robonaut refuels, the write-off) and boosts the cheapest HIGH; no other goal asks a write-off with the Crew.
 */
class Fragment9Test {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();

    /** The outer Spaces tried for a stuck Rocket with an empty tank (dry, far from every Bank). */
    static final List<String> FAR_SPACES = List.of("523", "1076", "1058", "937", "626", "641", "591");

    /** Move our Rocket to the first of {@link #FAR_SPACES} where it is stuck with its fuel aboard; the node, or null. */
    static String strandFar(GameState g, int me, GoalContext ctx) {
        Stack r = g.players.get(me).stacks.rocket;
        for (String node : FAR_SPACES) {
            if (GameData.get().map.node(node) == null) continue;
            r.node = node;
            if (StuckShipGoal.stuck(g, me, ctx, "rocket", PARAMS)) return node;
        }
        return null;
    }

    /** The kit's Rocket with the Crew moved to {@code node} with {@code fuel} steps. */
    private static GameState at(Fragment7Test.Setup s, String node, int fuel) {
        GameState g = Fragment7Test.kitRocketAtHome(s, 0);
        Stack r = g.players.get(g.current).stacks.rocket;
        r.node = node;
        if (fuel > 0) FuelTrack.addFuel(r.fuel, fuel, "water");
        return g;
    }

    /** The goal for the Rocket, bound to the context, after {@code turns} real Turns. */
    private static StuckShipGoal goal(GoalContext ctx, GameState g, int turns) {
        StuckShipGoal goal = new StuckShipGoal("rocket", PARAMS);
        goal.begin(ctx);
        for (int i = 0; i < turns; i++) goal.realTurn(g, g.current);
        return goal;
    }

    @Test
    void aRocketWithNoWayAnywhereIsWrittenOffAsPriced() {
        Fragment7Test.Setup s = Fragment7Test.setup();
        GameMap map = GameData.get().map;
        GameState found = null;
        StuckShipGoal goal = null;
        for (String node : List.of("523", "1076", "1058", "937", "626", "641", "591")) { // the outer system, an empty tank
            if (map.node(node) == null) continue;
            GameState g = at(s, node, 0);
            StuckShipGoal sg = goal(s.ctx(), g, 2);
            if (StuckShipGoal.stuck(g, g.current, s.ctx(), "rocket", PARAMS) && sg.water(g, g.current) == null) { found = g; goal = sg; break; }
        }
        assertNotNull(found, "an outer node where the empty Rocket is stuck");
        int me = found.current;
        assertTrue(goal.active(found, me), "stuck for more than confirmTurns real Turns: " + goal.status(found, me));
        assertTrue(goal.importance(found, me) > 0);
        assertTrue(goal.distance(found, me) > 0);
        List<StuckShipGoal.Variant> vs = goal.variants(found, me);
        assertEquals("write-off", vs.get(0).kind(), "no water in reach: the write-off is the plan " + vs);
        List<Boost> asks = goal.boosts(found, me, s.ctx());
        Boost w = asks.stream().filter(b -> WriteOffLeaf.NAME.equals(b.to())).findFirst().orElseThrow(() -> new AssertionError("the write-off: " + asks));
        assertEquals(Boost.Strength.HIGH, w.strength());
        assertTrue(goal.stake(found, me) > vs.get(0).price(), "the stake nets a positive gain against the write-off's price");
        StuckShipGoal fresh = goal(s.ctx(), found, 1);
        assertFalse(fresh.active(found, me), "stuck for one real Turn only: not yet (confirmTurns)");
    }

    @Test
    void aRocketWithItsRobonautFliesToTheWater() {
        Fragment7Test.Setup s = Fragment7Test.setup();
        GameMap map = GameData.get().map;
        GameState probe = Fragment7Test.kitRocketAtHome(s, 0);
        int me = probe.current;
        int isru = s.goal().kit(probe, me).isru();
        GameState found = null;
        StuckShipGoal goal = null;
        search:
        for (GameMap.Node n : map.sites()) {
            if (FactoryNetworkGoal.FAR.contains(n.z) || Operations.siteWater(probe, probe.players.get(me), n.id) < isru || Operations.isLuna(n.id)) continue;
            for (String near : neighbours(map, n.id)) {
                for (int fuel : new int[] {3, 6, 10, 14}) {
                    GameState g = at(s, near, fuel);
                    StuckShipGoal sg = goal(s.ctx(), g, 2);
                    if (!StuckShipGoal.stuck(g, me, s.ctx(), "rocket", PARAMS)) continue;
                    StuckShipGoal.Variant v = sg.water(g, me);
                    if (v != null) { found = g; goal = sg; break search; }
                }
            }
        }
        assertNotNull(found, "a Space next to a watered Site where the Rocket is stuck but reaches the water");
        List<StuckShipGoal.Variant> vs = goal.variants(found, me);
        assertEquals("water", vs.get(0).kind(), "the flight to the water is the cheapest: " + vs);
        List<Boost> asks = goal.boosts(found, me, s.ctx());
        Boost fly = asks.stream().filter(b -> FlightLeaf.NAME.equals(b.to())).findFirst().orElseThrow(() -> new AssertionError("the flight: " + asks));
        assertEquals(Boost.Strength.HIGH, fly.strength());
        assertEquals(vs.get(0).site(), fly.params().get("to"));
        asks.stream().filter(b -> WriteOffLeaf.NAME.equals(b.to())).forEach(b -> assertEquals(Boost.Strength.LOW, b.strength(), "the write-off stays a LOW alternative"));
        assertFalse(goal.stagesLeft(found, me).contains("plan"), "a plan that keeps the stack is in reach: " + goal.stagesLeft(found, me));

        // On the Site, where its robonaut refuels, the stack is no longer stuck: the whole stake is gained on arrival.
        Stack r = found.players.get(me).stacks.rocket;
        r.node = vs.get(0).site();
        s.ctx().memo().clear();
        assertFalse(StuckShipGoal.stuck(found, me, s.ctx(), "rocket", PARAMS), "it refuels where it stands");
        assertEquals(0, goal.distance(found, me), 1e-12);
    }

    /** The Spaces next to a Site (its neighbours in the map's adjacency). */
    private static List<String> neighbours(GameMap map, String site) {
        List<String> out = new java.util.ArrayList<>();
        for (GameMap.Node n : map.nodes().values()) if (!n.isSite() && map.adjacentSites(n.id).contains(site)) out.add(n.id);
        return out;
    }

    @Test
    void aRocketAtTheBankIsNeverStuck() {
        Fragment7Test.Setup s = Fragment7Test.setup();
        GameState g = Fragment7Test.kitRocketAtHome(s, 0); // at the Home Bernal, the Bank, with an empty tank
        int me = g.current;
        assertEquals(StateOps.bankNode(g.players.get(me)), g.players.get(me).stacks.rocket.node);
        assertFalse(StuckShipGoal.stuck(g, me, s.ctx(), "rocket", PARAMS));
        StuckShipGoal goal = goal(s.ctx(), g, 3);
        assertFalse(goal.active(g, me));
        assertEquals(0, goal.distance(g, me), 1e-12);
    }

    @Test
    void noWriteOffForAStackThatIsNotStuck() {
        Fragment7Test.Setup s = Fragment7Test.setup();
        GameState g = at(s, GameData.get().map.leo, 10); // one hop from the Home Bernal with fuel: a way home
        int me = g.current;
        assertFalse(StuckShipGoal.stuck(g, me, s.ctx(), "rocket", PARAMS), "the way home is open");
        CrewHomeGoal home = new CrewHomeGoal(PARAMS);
        home.begin(s.ctx());
        assertTrue(home.active(g, me));
        assertTrue(home.boosts(g, me, s.ctx()).stream().noneMatch(b -> WriteOffLeaf.NAME.equals(b.to())), "crew-home asks no write-off");
        assertFalse(home.boostsTo().contains(WriteOffLeaf.NAME), "crew-home has no write-off edge any more");
        StuckShipGoal goal = goal(s.ctx(), g, 3);
        assertFalse(goal.active(g, me), "not stuck: no rescue, no write-off");
    }
}
