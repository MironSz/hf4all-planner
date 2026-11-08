package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Flight;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.Routes;
import com.hf4all.game.bot.Simulator;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

/** Fragment 13, part 1: a flight continues on the route it was chosen on; a refuel is worth the fuel's difference. */
class RouteMemoryTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();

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
    void aTwoLegFlightHomeContinuesOnItsStoredRoute() {
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        CrewHomeGoal goal = new CrewHomeGoal(PARAMS);
        planner.begin(List.of(goal));
        // A Space whose way home takes two Turns of flight.
        GameState g = null;
        RoutePlan two = null;
        int me = -1;
        for (String node : List.of("482", "523", "398", "116", "152", "257")) {
            GameState t = HomeBernalGoalTest.game();
            int m = t.current;
            crewRocket(t, m, node, 12);
            RocketKit.Ship ship = RocketKit.shipOf(t, m, "rocket", planner.context());
            if (ship == null) continue;
            Routes rt = RocketKit.routes(planner.context(), ship, node, ship.fuelSteps(), t.cyclePos);
            if (rt == null) continue;
            for (String bank : List.of(StateOps.bankNode(t.players.get(m)), com.hf4all.game.data.GameData.get().map.leo))
                for (RoutePlan r : rt.all(bank)) if (r.movingLegs().size() >= 2 && (two == null || Routes.SAFEST_FASTEST.compare(r, two) < 0)) two = r;
            if (two != null) { g = t; me = m; break; }
        }
        assertNotNull(two, "a two-leg way home");
        Simulator sim = new Simulator(g, me, PARAMS);
        Flight.Outcome o = FlightLeaf.leg(sim, planner.context(), "rocket", FlightLeaf.Plan.of(two));
        assertEquals(Flight.Outcome.FLOWN, o, sim.lastRefusal());
        Stack r = sim.state().players.get(me).stacks.rocket;
        assertEquals(two.movingLegs().get(0).to(), r.node, "the first leg ends where the stored route continues");
        sim.endTurn();
        // The next Turn: the way home is the stored rest of the route, not a new search from the intermediate Space.
        RocketKit.Ship at = RocketKit.shipOf(sim.state(), me, "rocket", planner.context());
        RoutePlan stored = planner.context().remembered("rocket", r.node, FuelTrack.fuelSteps(r.fuel), sim.state().cyclePos, two.end);
        assertNotNull(stored, "remembered");
        assertSame(stored, RocketKit.returnHome(sim.state(), me, planner.context(), at), "returnHome continues on the stored route");
        assertEquals(two.end, stored.end);
        o = FlightLeaf.leg(sim, planner.context(), "rocket", FlightLeaf.Plan.of(stored));
        assertEquals(Flight.Outcome.FLOWN, o, sim.lastRefusal());
    }

    /** A route searched with more fuel than was loaded (the tanks the Bank could sell): the rest remembered after a leg reads the fuel aboard. */
    @Test
    void theRememberedRestReadsTheFuelAboardNotTheFuelSearched() {
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(new CrewHomeGoal(PARAMS)));
        GameState g = null;
        RoutePlan two = null;
        int me = -1;
        for (String node : List.of("482", "523", "398", "116", "152", "257")) {
            GameState t = HomeBernalGoalTest.game();
            int m = t.current;
            crewRocket(t, m, node, 12);
            RocketKit.Ship ship = RocketKit.shipOf(t, m, "rocket", planner.context());
            if (ship == null) continue;
            Routes rt = RocketKit.routes(planner.context(), ship, node, ship.fuelSteps() + 5, t.cyclePos);
            if (rt == null) continue;
            for (String bank : List.of(StateOps.bankNode(t.players.get(m)), com.hf4all.game.data.GameData.get().map.leo))
                for (RoutePlan r : rt.all(bank)) if (r.movingLegs().size() >= 2 && r.fuelSpent <= ship.fuelSteps() && r.legs.stream().noneMatch(l -> l.jettison() > 0) && (two == null || Routes.SAFEST_FASTEST.compare(r, two) < 0)) two = r;
            if (two != null) { g = t; me = m; break; }
        }
        assertNotNull(two, "a two-leg way home on the fuel aboard");
        Simulator sim = new Simulator(g, me, PARAMS);
        assertEquals(Flight.Outcome.FLOWN, FlightLeaf.leg(sim, planner.context(), "rocket", FlightLeaf.Plan.of(two)), sim.lastRefusal());
        Stack r = sim.state().players.get(me).stacks.rocket;
        int aboard = FuelTrack.fuelSteps(r.fuel);
        RoutePlan stored = planner.context().remembered("rocket", r.node, aboard, sim.state().cyclePos, two.end);
        assertNotNull(stored, "remembered");
        assertEquals(aboard - stored.fuelSpent, stored.fuelLeft, stored.toString());
        assertEquals(stored.fuelLeft, stored.legs.get(stored.legs.size() - 1).fuelAfter(), stored.toString());
        assertEquals(two.movingLegs().size() - 1, stored.movingLegs().size(), "the same route on");
        assertEquals(two.rest().fuelSpent, stored.fuelSpent, "the same burn");
    }

    /** A Crew Rocket one leg along a two-leg way home, its rest remembered: the game, the seat, the stored route, the planner. */
    private record Underway(GameState g, int me, RoutePlan two, GoalPlanner planner, Simulator sim) {}

    private static Underway underway() {
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        CrewHomeGoal goal = new CrewHomeGoal(PARAMS);
        planner.begin(List.of(goal));
        GameState g = null;
        RoutePlan two = null;
        int me = -1;
        for (String node : List.of("482", "523", "398", "116", "152", "257")) {
            GameState t = HomeBernalGoalTest.game();
            int m = t.current;
            crewRocket(t, m, node, 12);
            RocketKit.Ship ship = RocketKit.shipOf(t, m, "rocket", planner.context());
            if (ship == null) continue;
            Routes rt = RocketKit.routes(planner.context(), ship, node, ship.fuelSteps(), t.cyclePos);
            if (rt == null) continue;
            for (String bank : List.of(StateOps.bankNode(t.players.get(m)), com.hf4all.game.data.GameData.get().map.leo))
                for (RoutePlan r : rt.all(bank)) if (r.movingLegs().size() >= 2 && (two == null || Routes.SAFEST_FASTEST.compare(r, two) < 0)) two = r;
            if (two != null) { g = t; me = m; break; }
        }
        assertNotNull(two, "a two-leg way home");
        Simulator sim = new Simulator(g, me, PARAMS);
        assertEquals(Flight.Outcome.FLOWN, FlightLeaf.leg(sim, planner.context(), "rocket", FlightLeaf.Plan.of(two)), sim.lastRefusal());
        sim.endTurn();
        return new Underway(g, me, two, planner, sim);
    }

    private static FlightLeaf leafTo(GoalPlanner planner, String to) {
        FlightLeaf f = new FlightLeaf(FlightLeaf.args("rocket", to, null), PARAMS);
        f.begin(planner.context());
        return f;
    }

    /** Fix of 2026-11-04: a flight under way is priced on its remembered route alone - no fresh search from the Space it stands on. */
    @Test
    void aFlightUnderwayIsPricedOnItsRememberedRouteWithoutASearch() {
        Underway u = underway();
        GameState s = u.sim().state();
        Stack r = s.players.get(u.me()).stacks.rocket;
        FlightLeaf f = leafTo(u.planner(), u.two().end);
        RoutePlan stored = u.planner().context().remembered("rocket", r.node, FuelTrack.fuelSteps(r.fuel), com.hf4all.game.bot.GoalContext.cardsOf(r), s.cyclePos, u.two().end, true);
        assertNotNull(stored, "remembered in this season with these cards");
        assertSame(stored, f.underway(s, u.me()));
        com.hf4all.game.bot.Profile.reset();
        double best = f.bestDistance(s, u.me());
        assertEquals(0, com.hf4all.game.bot.Profile.get(com.hf4all.game.bot.Profile.ROUTE_MISSES), "no fresh search for a flight under way");
        assertEquals(f.priced(s, u.me(), FlightLeaf.Plan.of(stored)), best, 1e-9, "the remembered rest's price");
    }

    @Test
    void aChangedStackDoesNotContinueOnTheRememberedRoute() {
        Underway u = underway();
        GameState s = u.sim().state();
        Stack r = s.players.get(u.me()).stacks.rocket;
        r.cards.add(CardInst.patent(s.decks.get("radiator").get(0), "w", 909001)); // a card picked up on the way
        FlightLeaf f = leafTo(u.planner(), u.two().end);
        assertNull(u.planner().context().remembered("rocket", r.node, FuelTrack.fuelSteps(r.fuel), com.hf4all.game.bot.GoalContext.cardsOf(r), s.cyclePos, u.two().end, true), "other cards: no memory of this stack");
        assertNull(f.underway(s, u.me()));
        com.hf4all.game.bot.Profile.reset();
        f.bestDistance(s, u.me());
        assertTrue(com.hf4all.game.bot.Profile.get(com.hf4all.game.bot.Profile.ROUTE_MISSES) >= 1, "a fresh search for the changed stack");
    }

    /** A remembered rest stays valid for as many season positions as it takes to fly (at least one), not just the next position. */
    @Test
    void theMemoryLastsAsLongAsTheRestOfTheRouteTakes() {
        Underway u = underway();
        GameState s = u.sim().state();
        Stack r = s.players.get(u.me()).stacks.rocket;
        int fuel = FuelTrack.fuelSteps(r.fuel);
        RoutePlan rest = u.planner().context().remembered("rocket", r.node, fuel, s.cyclePos, u.two().end);
        assertNotNull(rest);
        // The position the memory was stored in: the Turn of the first leg, a year or so before the simulation's position now.
        int stored = s.cyclePos;
        while (u.planner().context().remembered("rocket", r.node, fuel, stored - 1, u.two().end) != null) stored--;
        int span = Math.max(1, rest.turns);
        for (int k = 0; k <= span; k++) assertNotNull(u.planner().context().remembered("rocket", r.node, fuel, stored + k, u.two().end), "position +" + k + " of a rest of " + rest.turns + " Turns");
        assertNull(u.planner().context().remembered("rocket", r.node, fuel, stored + span + 1, u.two().end), "beyond the rest's Turns");
        assertNull(u.planner().context().remembered("rocket", r.node, fuel, stored - 1, u.two().end), "never backwards");
    }

    @Test
    void anotherSeasonMeansAFreshSearch() {
        Underway u = underway();
        GameState s = u.sim().state();
        Stack r = s.players.get(u.me()).stacks.rocket;
        var rules = com.hf4all.game.data.GameData.get().rules;
        int other = s.cyclePos;
        while (rules.seasonAt(other % 12).equals(rules.seasonAt(s.cyclePos % 12))) other++;
        List<String> cards = com.hf4all.game.bot.GoalContext.cardsOf(r);
        assertNotNull(u.planner().context().remembered("rocket", r.node, FuelTrack.fuelSteps(r.fuel), cards, s.cyclePos, u.two().end, true));
        assertNull(u.planner().context().remembered("rocket", r.node, FuelTrack.fuelSteps(r.fuel), cards, other, u.two().end, true), "another season: the flight under way does not continue blindly");
        s.cyclePos = other;
        FlightLeaf f = leafTo(u.planner(), u.two().end);
        assertNull(f.underway(s, u.me()));
    }

    @Test
    void aRefuelAtOurFactoryIsWorthTheWayHomeItOpens() {
        // On our Factory's Site with an empty tank (no way home): the refuel that opens a way home scores its difference.
        StringBuilder seen = new StringBuilder();
        for (String site : List.of("115", "114", "261", "260", "13", "4", "241", "353", "342")) {
            GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
            Goals.registerFactories(planner, PARAMS);
            CrewHomeGoal goal = new CrewHomeGoal(PARAMS);
            planner.begin(List.of(goal));
            GameState g = HomeBernalGoalTest.game();
            int me = g.current;
            Site s = StateOps.site(g, site);
            s.claim = me;
            s.factory = true;
            crewRocket(g, me, site, 0);
            double stranded = goal.distance(g, me);
            GoalPlanner.Plan plan = planner.plan(g, me, List.of(goal), null);
            GoalPlanner.Scored refuel = plan.turns().get(0).decisions().get(0).candidates().stream()
                    .filter(c -> c.action().label().startsWith("refuel")).max(java.util.Comparator.comparingDouble(GoalPlanner.Scored::score)).orElse(null);
            seen.append(site).append(": ").append(stranded).append(" ").append(refuel).append("; ");
            if (refuel == null) continue;
            double after = stranded - refuel.score() / goal.importance(g, me);
            if (refuel.score() > 0) {
                assertTrue(after < stranded, "the way home after the refuel is nearer: " + after + " < " + stranded);
                return;
            }
        }
        throw new AssertionError("no refuel scored its difference: " + seen);
    }
}
