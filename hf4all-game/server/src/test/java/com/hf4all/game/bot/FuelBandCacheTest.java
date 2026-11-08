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

    @Test
    void aRouteOfALargerSearchReadsTheFuelOfTheCraftAsked() {
        RoutePlan searched = new RoutePlan("A", "C", 2, 0, 0, 4, 16, List.of(
                new RoutePlan.Leg(1, "A", 0, false, 0, List.of("B"), "B", 18, 0),
                new RoutePlan.Leg(2, "B", 0, false, 0, List.of("C"), "C", 16, 0)));
        RoutePlan asked = searched.withLessFuel(14); // searched with 20 steps, asked 6
        assertEquals(2, asked.fuelLeft);
        assertEquals(4, asked.fuelSpent, "the burn is the route's");
        assertEquals(List.of(4, 2), asked.legs.stream().map(RoutePlan.Leg::fuelAfter).toList());
        assertEquals(2, asked.rest().fuelLeft);
        assertEquals(2, asked.rest().fuelSpent);
        assertEquals(2, asked.rest().legs.get(0).fuelAfter());
        assertEquals(16, searched.fuelLeft, "the plan searched is not touched");
        assertEquals(2, searched.withFuelAboard(6).fuelLeft);
        assertEquals(-1, searched.withFuelAboard(3).fuelLeft, "the fuel aboard does not do for the burn");
        assertEquals(18, searched.withFuelAboard(22).fuelLeft);
        assertEquals(List.of(20, 18), searched.withFuelAboard(22).legs.stream().map(RoutePlan.Leg::fuelAfter).toList());
        org.junit.jupiter.api.Assertions.assertSame(searched, searched.withFuelAboard(20));
    }

    private record Crew(GoalContext ctx, RocketKit.Ship ship) {
        static Crew at(String node, int tanks) {
            BotParams params = BotParams.defaults();
            GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
            Goals.registerFactories(planner, params);
            GameState g = FeaturesTest.game();
            int me = g.current;
            Player p = g.players.get(me);
            StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
            CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
            Stack r = Stack.at(node);
            r.cards.add(crew);
            p.stacks.rocket = r;
            StateOps.syncRocketDry(p);
            for (int i = 0; i < tanks; i++) FuelTrack.addFuel(r.fuel, 1, "water");
            return new Crew(planner.context(), RocketKit.shipOf(g, me, "rocket", planner.context()));
        }

        RoutePlanner.Query query(int fuel) { return new RoutePlanner.Query("482", ship.engines().stream().map(Engines.Handle::spec).toList(), ship.dry(), fuel, 0); }

        /** A fuel with one less in the same band, or -1. */
        int fuelInsideABand() {
            for (int f = 8; f < 40; f++) if (GoalContext.fuelBand(ship.dry(), f - 1) == GoalContext.fuelBand(ship.dry(), f)) return f;
            return -1;
        }
    }

    /** Every route of the cut answer reads the fuel of the lower load: its fuel left, its legs, the rest after each leg, the memory of that rest. */
    private static int assertReadsTheFuelAsked(GoalContext ctx, Routes cut, int fuel, String end) {
        int routes = 0;
        for (RoutePlan r : cut.all(end)) {
            routes++;
            assertEquals(fuel - r.fuelSpent, r.fuelLeft, r.toString());
            assertTrue(r.fuelLeft >= 0, r.toString());
            int before = fuel;
            for (RoutePlan.Leg l : r.legs) {
                assertTrue(l.fuelAfter() <= before && l.fuelAfter() >= r.fuelLeft, l + " of " + r + " on " + fuel);
                before = l.fuelAfter();
            }
            assertEquals(r.fuelLeft, r.legs.get(r.legs.size() - 1).fuelAfter(), r.toString());
            RoutePlan rest = r.rest();
            if (rest == null) continue;
            int at = r.movingLegs().get(0).fuelAfter();
            assertEquals(r.fuelLeft, rest.fuelLeft, rest.toString());
            assertEquals(at - rest.fuelLeft, rest.fuelSpent, rest.toString());
            ctx.remember("rocket", rest.start, at, 0, rest);
            RoutePlan kept = ctx.remembered("rocket", rest.start, at, 0, rest.end);
            assertEquals(r.fuelLeft, kept.fuelLeft, "the memory is found on the craft's fuel and reads it");
        }
        return routes;
    }

    @Test
    void aPlainEntryAnswersALowerFuelWithThatFuelsLeftovers() {
        Crew c = Crew.at("482", 2);
        int fuel = c.fuelInsideABand();
        assertTrue(fuel > 0, "two fuels in one band");
        Routes entry = c.ctx().routes(c.query(fuel));
        Routes cut = c.ctx().routes(c.query(fuel - 1));
        int routes = 0;
        for (String end : cut.reachable()) routes += assertReadsTheFuelAsked(c.ctx(), cut, fuel - 1, end);
        assertTrue(routes > 0);
        for (String end : cut.reachable()) for (RoutePlan r : entry.all(end)) assertEquals(fuel - r.fuelSpent, r.fuelLeft, "the entry keeps its own fuel: " + r);
    }

    @Test
    void aTargetEntryAnswersALowerFuelWithThatFuelsLeftovers() {
        Crew c = Crew.at("482", 2);
        int fuel = c.fuelInsideABand();
        assertTrue(fuel > 0, "two fuels in one band");
        int routes = 0;
        for (String end : new InProcessRoutePlanner(BotParams.defaults()).routes(c.query(fuel - 1)).reachable()) {
            if (end.equals("482") || routes > 0) continue;
            c.ctx().routesTo(c.query(fuel), end);
            routes += assertReadsTheFuelAsked(c.ctx(), c.ctx().routesTo(c.query(fuel - 1), end), fuel - 1, end);
        }
        assertTrue(routes > 0);
    }

    @Test
    void theCutAnswerIsNoBetterThanTheExactSearchForThatFuel() {
        Crew c = Crew.at("482", 2);
        int fuel = c.fuelInsideABand();
        assertTrue(fuel > 0, "two fuels in one band");
        Routes cut = new InProcessRoutePlanner(BotParams.defaults()).routes(c.query(fuel)).withFuel(fuel - 1);
        Routes exact = new InProcessRoutePlanner(BotParams.defaults()).routes(c.query(fuel - 1));
        int routes = 0;
        for (String end : cut.reachable()) for (RoutePlan r : cut.all(end)) {
            routes++;
            assertTrue(exact.all(end).stream().anyMatch(o -> o.turns <= r.turns && o.hazards <= r.hazards && o.fuelLeft >= r.fuelLeft), r + " beats the exact " + exact.all(end));
        }
        assertTrue(routes > 0);
    }
}
