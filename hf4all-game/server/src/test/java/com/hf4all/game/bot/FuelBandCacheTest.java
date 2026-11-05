package com.hf4all.game.bot;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.goals.Goals;
import com.hf4all.game.bot.goals.RocketKit;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The route cache by fuel bands: one search per band, the answer cut to the fuel asked, never a route the craft cannot fuel. */
class FuelBandCacheTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    @Test
    void aBandIsTheCraftsWeightClass() {
        for (int dry = 1; dry <= 20; dry++) for (int f = 0; f < 50; f++) {
            int band = GoalContext.fuelBand(dry, f);
            assertTrue(band >= f, dry + "/" + f);
            int bottom = FuelTrack.massToStep(dry);
            if (bottom + band <= FuelTrack.MAX_STEP && bottom + f <= FuelTrack.MAX_STEP)
                assertEquals(FuelTrack.weightClass(bottom + f).mod(), FuelTrack.weightClass(bottom + band).mod(), "the same weight class: dry " + dry + " fuel " + f + " -> " + band);
        }
    }

    @Test
    void aSecondFuelInTheSameBandIsACacheHitAndBurnsNoMoreThanAsked() {
        BotParams params = BotParams.defaults();
        params.planner.routeFuelBands = true;
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        GameState g = FeaturesTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        Stack r = Stack.at("482");
        r.cards.add(crew);
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        RocketKit.Ship ship = null;
        int steps = 0;
        for (int tanks = 1; tanks < 12 && ship == null; tanks++) { // a fuel inside its weight class, not at the class's top
            FuelTrack.addFuel(r.fuel, 1, "water");
            steps = FuelTrack.fuelSteps(r.fuel);
            if (GoalContext.fuelBand(r.fuel.dry, steps) > steps) ship = RocketKit.shipOf(g, me, "rocket", planner.context());
        }
        assertNotNull(ship, "a fuel inside a band");
        int band = GoalContext.fuelBand(r.fuel.dry, steps);
        assertTrue(band > steps, "a fuel inside a band, not on its top: " + steps + " in " + band);
        Profile.reset();
        Routes banded = RocketKit.routes(planner.context(), ship, "482", steps, g.cyclePos);
        assertNotNull(banded);
        assertEquals(1, Profile.get(Profile.ROUTE_MISSES));
        // Less fuel of the same class: answered from the entry; more fuel of the same class: a new search that takes the entry's place.
        int other = GoalContext.fuelBand(r.fuel.dry, steps - 1) == band && steps - 1 >= 0 ? steps - 1 : -1;
        org.junit.jupiter.api.Assumptions.assumeTrue(other >= 0, "a lower fuel of the same class");
        Routes less = RocketKit.routes(planner.context(), ship, "482", other, g.cyclePos);
        assertEquals(1, Profile.get(Profile.ROUTE_MISSES), "the same band, less fuel: no new search");
        assertEquals(1, Profile.get(Profile.ROUTE_HITS));
        for (String end : banded.reachable()) for (RoutePlan route : banded.all(end)) assertTrue(route.fuelSpent <= steps, route + " burns more than " + steps);
        for (String end : less.reachable()) for (RoutePlan route : less.all(end)) assertTrue(route.fuelSpent <= other, route + " burns more than " + other);
        assertTrue(banded.reachable().containsAll(less.reachable()), "less fuel reaches no more");
        Routes more = RocketKit.routes(planner.context(), ship, "482", steps + 1, g.cyclePos);
        assertEquals(2, Profile.get(Profile.ROUTE_MISSES), "more fuel: a new search");
        assertNotNull(more);
        RocketKit.routes(planner.context(), ship, "482", steps, g.cyclePos);
        assertEquals(2, Profile.get(Profile.ROUTE_MISSES), "the new entry answers the old fuel");
        assertEquals(2, Profile.get(Profile.ROUTE_HITS));
        // Against the exact search for the lower fuel: nothing the entry answers is out of that craft's reach.
        params.planner.routeFuelBands = false;
        GoalPlanner exactPlanner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Routes exact = RocketKit.routes(exactPlanner.context(), ship, "482", other, g.cyclePos);
        assertNotNull(exact);
        assertTrue(exact.reachable().containsAll(less.reachable()), "from the entry " + less.reachable() + " within exact " + exact.reachable());
        List<String> ends = List.copyOf(banded.reachable());
        assertTrue(!ends.isEmpty());
    }
}
