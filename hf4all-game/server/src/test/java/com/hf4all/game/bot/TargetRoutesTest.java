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

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A search for one target answers what a plain search answers for that target, read through the same {@link Routes}. */
class TargetRoutesTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private record Setup(GoalPlanner planner, RocketKit.Ship ship) {}

    private static Setup crewAt(String node, int tanks) {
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
        return new Setup(planner, RocketKit.shipOf(g, me, "rocket", planner.context()));
    }

    private static RoutePlanner.Query query(RocketKit.Ship ship, String node, int fuel) {
        return new RoutePlanner.Query(node, ship.engines().stream().map(Engines.Handle::spec).toList(), ship.dry(), fuel, 0);
    }

    private static List<String> costs(List<RoutePlan> routes) {
        List<String> out = new ArrayList<>();
        for (RoutePlan r : routes) out.add(r.turns + "T " + r.hazards + "H " + r.worstBelt + "B " + r.fuelSpent + "spent " + r.fuelLeft + "left");
        return new ArrayList<>(new TreeSet<>(out));
    }

    @Test
    void theRoutesAreThoseOfAPlainSearch() {
        Setup s = crewAt("482", 2);
        for (int fuel : new int[] {0, 2, 5}) {
            RoutePlanner.Query q = query(s.ship(), "482", fuel);
            InProcessRoutePlanner planner = new InProcessRoutePlanner(BotParams.defaults());
            Routes plain = planner.routes(q);
            int targets = 0;
            for (String end : plain.reachable()) {
                if (end.equals("482")) continue;
                assertEquals(costs(plain.all(end)), costs(planner.routesTo(q, end).all(end)), "482 to " + end + " on " + fuel);
                targets++;
            }
            assertTrue(fuel == 0 || targets > 0, "nothing to compare on " + fuel);
        }
    }

    @Test
    void aRouteIsCutIntoTheSameLegs() {
        Setup s = crewAt("482", 2);
        RoutePlanner.Query q = query(s.ship(), "482", 5);
        InProcessRoutePlanner planner = new InProcessRoutePlanner(BotParams.defaults());
        Routes plain = planner.routes(q);
        int routes = 0;
        for (String end : plain.reachable()) {
            if (end.equals("482")) continue;
            for (RoutePlan r : planner.routesTo(q, end).all(end)) {
                routes++;
                assertEquals("482", r.start);
                assertEquals(end, r.end);
                assertEquals(end, r.movingLegs().get(r.movingLegs().size() - 1).to(), r.toString());
                assertTrue(plain.all(end).stream().anyMatch(o -> o.turns == r.turns && o.movingLegs().size() == r.movingLegs().size()), r + " among " + plain.all(end));
            }
        }
        assertTrue(routes > 0);
    }

    @Test
    void noRouteIsAnEmptyAnswer() {
        Setup s = crewAt("482", 0);
        Routes none = new InProcessRoutePlanner(BotParams.defaults()).routesTo(query(s.ship(), "482", 0), "90");
        assertTrue(none.all("90").isEmpty());
        assertFalse(none.reaches("90"));
    }

    @Test
    void theCacheAnswersFromAPlainSearchAndAcrossAFuelBand() {
        Setup s = crewAt("482", 2);
        GoalContext ctx = s.planner().context();
        int fuel = -1;
        for (int f = 1; f < 20 && fuel < 0; f++) if (GoalContext.fuelBand(s.ship().dry(), f - 1) == GoalContext.fuelBand(s.ship().dry(), f)) fuel = f;
        assertTrue(fuel > 0, "two fuels in one band");
        Profile.reset();
        Routes first = ctx.routesTo(query(s.ship(), "482", fuel), "90");
        assertEquals(1, Profile.get(Profile.ROUTE_MISSES));
        ctx.routesTo(query(s.ship(), "482", fuel - 1), "90");
        assertEquals(1, Profile.get(Profile.ROUTE_MISSES), "less fuel of the band: no new search");
        ctx.routesTo(query(s.ship(), "482", fuel), "other");
        assertEquals(2, Profile.get(Profile.ROUTE_MISSES), "another target: a new search");
        for (RoutePlan r : first.all("90")) assertTrue(r.fuelSpent <= fuel);
        ctx.routes(query(s.ship(), "482", fuel));
        assertEquals(3, Profile.get(Profile.ROUTE_MISSES), "a plain search");
        ctx.routesTo(query(s.ship(), "482", fuel), "yet another");
        assertEquals(3, Profile.get(Profile.ROUTE_MISSES), "the plain search answers every target");
    }
}
