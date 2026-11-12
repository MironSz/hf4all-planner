package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Features;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalId;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.Routes;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 223 (sim-vs-real-07, EXP-05): "nothing" ends the Turn and the Simulator skips the Event Roll, so a stack standing in open space
 * before a red Event Roll paid nothing for the Solar Flare while a leg ending exposed paid it ({@code RoutePrice.flareNow}). Seed 98113 g30
 * replay (22a430e) P0 Y31: the crewless kit Rocket at Hohmann #229, "nothing" 0 vs the leg to the shelter Didymos -0.021; the flare took
 * Bubble Membrane and Metallic Hydrogen. An action that moves such a stack is credited with the flare where it stands.
 */
class FlareStandingTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState beforeRed() {
        GameState g = HomeBernalGoalTest.game();
        for (int c = 0; c < 12; c++) {
            g.cyclePos = c;
            if (Features.flareNextYear(g)) return g;
        }
        throw new IllegalStateException("no red Event Roll in the cycle");
    }

    /** The Crew moved from the Bank stack into a Rocket at {@code node} with fuel, and a generator card a flare can take. */
    private static Stack rocketAt(GameState g, int me, String node) {
        Player p = g.players.get(me);
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        Stack r = Stack.at(node);
        r.cards.add(crew);
        r.cards.add(CardInst.patent(g.decks.get("generator").get(0), "w", 9001));
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        FuelTrack.addFuel(r.fuel, 10, "water");
        return r;
    }

    /** A goal of importance 1 that wants the flight: a lone leaf has none of its own, and the flare it avoids is priced at its importance. */
    private record WantsFlight(Goal leaf) implements Goal {
        @Override public String id() { return "wants-flight"; }
        @Override public int layer() { return STRATEGIC; }
        @Override public boolean active(GameState g, int me) { return true; }
        @Override public double importance(GameState g, int me) { return 1; }
        @Override public double distance(GameState g, int me) { return 0; }
        @Override public java.util.Set<String> boostsTo() { return java.util.Set.of(FlightLeaf.NAME); }
        @Override public List<Boost> boosts(GameState g, int me, GoalContext ctx) { return List.of(Boost.of(GoalId.of(this), FlightLeaf.NAME, leaf.params(), Boost.Strength.HIGH, null)); }
    }

    private static GoalPlanner planner(BotParams params, Goal... goals) {
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        planner.begin(List.of(goals));
        return planner;
    }

    @Test
    void aStackLeftWhereItStandsPaysWhatAFlownOneThereWould() {
        GameState g = beforeRed();
        int me = g.current;
        rocketAt(g, me, "116");
        BotParams params = BotParams.defaults();
        GoalPlanner planner = planner(params);
        RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", planner.context());
        RoutePrice standing = RoutePrice.of(g, me, null, ship, params);
        assertTrue(standing.standing("116") > 0, "open space before a red Event Roll");
        g.turn.moved = true;
        assertEquals(RoutePrice.of(g, me, null, ship, params).turns(), standing.standing("116"), 1e-9, "the price of a stack flown there this Turn");
        g.turn.moved = false;
        assertEquals(0, standing.standing(com.hf4all.game.data.GameData.get().map.leo), 1e-9, "LEO shelters");
        for (int c = 0; c < 12; c++) { g.cyclePos = c; if (!Features.flareNextYear(g)) break; }
        assertEquals(0, RoutePrice.of(g, me, null, ship, params).standing("116"), 1e-9, "no red Event Roll after this Turn");
    }

    @Test
    void aLegOutOfOpenSpaceBeforeARedEventRollIsCreditedWithTheFlareItAvoids() {
        for (boolean on : new boolean[] {true, false}) {
            GameState g = beforeRed();
            int me = g.current;
            rocketAt(g, me, "116");
            BotParams params = BotParams.defaults();
            params.planner.flareStanding = on;
            params.planner.horizon = 1;
            Player p = g.players.get(me);
            GoalPlanner probe = planner(params);
            RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", probe.context());
            Routes routes = RocketKit.routes(probe.context(), ship, ship.node(), ship.fuelSteps(), g.cyclePos);
            boolean found = false;
            for (String to : routes.reachable()) {
                RoutePlan best = routes.best(to);
                if (best == null || best.turns < 2 || FlareShelter.sheltered(p, to)) continue;
                FlightLeaf leaf = new FlightLeaf(FlightLeaf.args("rocket", to, null), params);
                Goal wants = new WantsFlight(leaf);
                GoalPlanner planner = planner(params, wants, leaf);
                GoalPlanner.Decision d = planner.plan(g, me, List.of(wants, leaf), null).turns().get(0).decisions().get(0);
                GoalPlanner.Scored shelter = d.candidates().stream().filter(s -> s.action().label().contains("flare shelter")).findFirst().orElse(null);
                if (shelter == null) continue;
                double credit = shelter.contributions().getOrDefault(GoalPlanner.FLARE_STANDING, 0.0);
                GoalPlanner.Scored nothing = d.candidates().stream().filter(s -> s.action().isNothing()).findFirst().orElseThrow();
                assertTrue(!nothing.contributions().containsKey(GoalPlanner.FLARE_STANDING), "\"nothing\" leaves the stack where it stands");
                if (on) {
                    assertTrue(credit > 0, "the shelter leg takes the stack out of the flare: " + shelter.contributions());
                    for (GoalPlanner.Scored s : d.candidates()) {
                        if (s.action().isNothing() || s.score() == Double.NEGATIVE_INFINITY) continue;
                        if (s.action().evidence() != null && s.action().evidence().containsKey(GoalPlanner.EV_FLIGHT_TO))
                            assertEquals(credit, s.contributions().getOrDefault(GoalPlanner.FLARE_STANDING, 0.0), 1e-9, "every leg of the stack: " + s);
                    }
                } else {
                    assertEquals(0, credit, 1e-12, "flareStanding off");
                }
                found = true;
                break;
            }
            assertTrue(found, "a destination whose leg ends in open space, with a shelter leg");
        }
    }
}
