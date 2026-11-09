package com.hf4all.game.bot.goals.leaf;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.Routes;
import com.hf4all.game.bot.goals.Goals;
import com.hf4all.game.bot.goals.RocketKit;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/** A flight off its remembered route carries the route-switch evidence: the Turns of the trip it throws away, at least {@code planner.routeSwitchTurns}. */
class RouteSwitchTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();

    /** The three-seat standard game of the goal tests (seed 11, Modules 0-2 and 4, Futures). */
    private static GameState game() {
        return StateOps.newGame(11, 7, java.util.List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0), new StateOps.PlayerConfig("C", "CP", 0)),
                java.util.List.of("m0", "m1", "m2", "m4"), false, true);
    }

    /** The Crew alone in a Rocket at {@code node} with {@code fuel} steps of water. */
    private static Stack crewRocket(GameState g, int me, String node, int fuel) {
        Player p = g.players.get(me);
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        Stack r = Stack.at(node);
        r.cards.add(crew);
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        if (fuel > 0) FuelTrack.addFuel(r.fuel, fuel, "water");
        return r;
    }

    @Test
    void aLegOffTheRememberedRoutePaysTheTripItAbandons() {
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        // A Rocket away from the Bank with two Sites in reach: the remembered route goes to one, the plan to the other.
        GameState g = null;
        int me = -1;
        RoutePlan toA = null, toB = null;
        for (String node : java.util.List.of("482", "523", "398", "116", "152", "257")) {
            GameState t = game();
            int m = t.current;
            Stack r = crewRocket(t, m, node, 12);
            RocketKit.Ship ship = RocketKit.shipOf(t, m, "rocket", planner.context());
            if (ship == null) continue;
            Routes rt = RocketKit.routes(planner.context(), ship, node, FuelTrack.fuelSteps(r.fuel), t.cyclePos);
            if (rt == null) continue;
            Player p = t.players.get(m);
            for (String end : rt.reachable()) {
                if (end.equals(node) || StateOps.atBank(p, end) || !GameData.get().map.node(end).isSite()) continue;
                RoutePlan best = rt.best(end);
                if (best == null || best.movingLegs().isEmpty()) continue;
                if (toA == null) toA = best;
                else if (toB == null && !best.end.equals(toA.end)) toB = best;
            }
            if (toA != null && toB != null) { g = t; me = m; break; }
            toA = toB = null;
        }
        assertNotNull(toB, "two Sites in reach from one Space");
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        int fuel = FuelTrack.fuelSteps(r.fuel);
        planner.context().remember("rocket", r.node, fuel, g.cyclePos, toA);
        planner.context().legFlown("rocket", false);
        planner.context().legFlown("rocket", false);
        assertEquals(2, planner.context().legsFlown("rocket"));
        FlightLeaf toBLeaf = new FlightLeaf(FlightLeaf.args("rocket", toB.end, null), PARAMS);
        toBLeaf.begin(planner.context());
        Map<String, Object> ev = toBLeaf.routeSwitch(g, me, FlightLeaf.Plan.of(toB));
        assertNotNull(ev, "a flight to another Site than the remembered route's is a route change");
        assertEquals(Math.max(PARAMS.planner.routeSwitchTurns, 2 + toA.turns), ev.get(GoalPlanner.EV_ROUTE_SWITCH));
        // On the remembered route: no change.
        FlightLeaf toALeaf = new FlightLeaf(FlightLeaf.args("rocket", toA.end, null), PARAMS);
        toALeaf.begin(planner.context());
        assertNull(toALeaf.routeSwitch(g, me, FlightLeaf.Plan.of(toA)));
        // The remembered Site claimed by a rival: nothing is thrown away.
        Site site = g.sites.computeIfAbsent(toA.end, k -> new Site());
        site.claim = (me + 1) % g.players.size();
        assertNull(toBLeaf.routeSwitch(g, me, FlightLeaf.Plan.of(toB)), "the remembered destination is gone");
        site.claim = null;
        // Fresh from the Bank: a trip of no legs is at least routeSwitchTurns.
        planner.context().legFlown("rocket", true);
        assertEquals(0, planner.context().legsFlown("rocket"));
        assertEquals(Math.max(PARAMS.planner.routeSwitchTurns, toA.turns), toBLeaf.routeSwitch(g, me, FlightLeaf.Plan.of(toB)).get(GoalPlanner.EV_ROUTE_SWITCH));
        // Change 157: the legs of a trip to another destination are not this route's; a route not flown for 2 years is abandoned.
        planner.context().legFlown("rocket", false, toB.end, g.year - 1);
        planner.context().legFlown("rocket", false, toB.end, g.year - 1);
        planner.context().legFlown("rocket", false, toA.end, g.year - 1);
        assertEquals(1, planner.context().legsFlown("rocket"), "a leg toward a new destination starts a new trip");
        assertEquals(Math.max(PARAMS.planner.routeSwitchTurns, 1 + toA.turns), toBLeaf.routeSwitch(g, me, FlightLeaf.Plan.of(toB)).get(GoalPlanner.EV_ROUTE_SWITCH));
        planner.context().legFlown("rocket", false, toA.end, g.year - FlightLeaf.ROUTE_ABANDONED_YEARS);
        assertNull(toBLeaf.routeSwitch(g, me, FlightLeaf.Plan.of(toB)), "not flown for 2 years: the route is abandoned");
    }
}
