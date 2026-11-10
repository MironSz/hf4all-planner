package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.data.GameData;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Features;
import com.hf4all.game.bot.FreeActions;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.Simulator;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

/** The small goals of fragment 6: Glitch repair, the Solar Flare, the endgame. */
class SmallGoalsTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();

    private static GoalPlanner planner(com.hf4all.game.bot.Goal... goals) {
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(goals));
        return planner;
    }

    /** The Crew moved from the Bank stack into a Rocket at {@code node} with fuel. */
    private static Stack crewRocketAt(GameState g, int me, String node) {
        Player p = g.players.get(me);
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        Stack r = Stack.at(node);
        r.cards.add(crew);
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        FuelTrack.addFuel(r.fuel, 10, "water");
        return r;
    }

    @Test
    void aGlitchWithTheCrewAboardIsRepairedForFree() {
        GlitchRepairGoal goal = new GlitchRepairGoal(PARAMS);
        planner(goal);
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        crewRocketAt(g, me, "116").glitch = true;
        assertTrue(goal.active(g, me));
        assertEquals(0, goal.distance(g, me), 1e-9, "a Human is there: the repair is immediate");
        Simulator sim = new Simulator(g, me, PARAMS);
        assertEquals(1, FreeActions.glitchRepairs(sim));
        assertFalse(sim.state().players.get(me).stacks.rocket.glitch);
    }

    @Test
    void aGlitchedOutpostAwayFromTheCrewPricesTheFlight() {
        GlitchRepairGoal goal = new GlitchRepairGoal(PARAMS);
        GoalPlanner planner = planner(goal);
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        p.aquas = 30;
        Stack out = Stack.at("116");
        out.cards.add(CardInst.patent(g.decks.get("radiator").remove(0), "w", 990001));
        out.glitch = true;
        p.stacks.out1 = out;
        double d = goal.distance(g, me);
        assertTrue(d > 0 && d < Currency.UNREACHABLE, "the Crew's flight is priced: " + d);
        List<MacroAction> ps = Proposals.of(goal, g, me, planner.context());
        assertTrue(ps.stream().anyMatch(a -> a.label().startsWith("fly the Crew to the glitched out1")), "proposals: " + ps);
    }

    /** The Sunspot Cube one space before a red-season Event Roll. */
    private static GameState beforeRed() {
        GameState g = HomeBernalGoalTest.game();
        for (int c = 0; c < 12; c++) {
            g.cyclePos = c;
            if (Features.flareNextYear(g)) return g;
        }
        throw new IllegalStateException("no red Event Roll in the cycle");
    }

    @Test
    void aRocketInOpenSpaceBeforeARedEventRollIsExposed() {
        GameState g = beforeRed();
        int me = g.current;
        Stack r = crewRocketAt(g, me, "116");
        assertTrue(FlareShelter.flareComing(g, me));
        assertEquals(0, FlareShelter.exposed(g.players.get(me), r.cards, "116", PARAMS.flare.safeRad), "the Crew alone goes back to the Bank (B6a)");
        r.cards.get(0).glory = "earth";
        assertTrue(FlareShelter.exposed(g.players.get(me), r.cards, "116", PARAMS.flare.safeRad) > 0, "open space: a chit would lose its VP");
        assertEquals(0, FlareShelter.exposed(g.players.get(me), r.cards, "91", PARAMS.flare.safeRad), "the cycler Space is a shelter");
        assertTrue(FlareShelter.sheltered(g.players.get(me), GameData.get().map.leo));
    }

    /**
     * sim-vs-real 04: before a red Event Roll a flight whose leg ends in open space is offered with a leg to a shelter a Turn away (seed 92919
     * g16 P0 Y33: the leg ended at Hohmann #441, the Solar Flare took the radiator and the robonaut; Elst-Pizarro was three free Spaces back).
     */
    @Test
    void aLegEndingInOpenSpaceBeforeARedEventRollHasAShelterLeg() {
        GameState g = beforeRed();
        int me = g.current;
        GoalPlanner planner = planner(new GlitchRepairGoal(PARAMS));
        var ctx = planner.context();
        Stack r = crewRocketAt(g, me, "116");
        r.cards.get(0).glory = "earth"; // a chit the flare would take
        Player p = g.players.get(me);
        RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
        com.hf4all.game.bot.Routes routes = RocketKit.routes(ctx, ship, ship.node(), ship.fuelSteps(), g.cyclePos);
        boolean found = false;
        for (String to : routes.reachable()) {
            com.hf4all.game.bot.RoutePlan best = routes.best(to);
            if (best == null || best.turns < 2 || FlareShelter.sheltered(p, to)) continue;
            com.hf4all.game.bot.goals.leaf.FlightLeaf leaf = new com.hf4all.game.bot.goals.leaf.FlightLeaf(com.hf4all.game.bot.goals.leaf.FlightLeaf.args("rocket", to, null), PARAMS);
            leaf.begin(ctx);
            List<MacroAction> legs = leaf.propose(g, me, ctx);
            if (legs.isEmpty()) continue;
            String end = (String) legs.get(0).evidence().get(GoalPlanner.EV_FLIGHT_TO);
            if (FlareShelter.sheltered(p, end)) continue;
            assertEquals(2, legs.size(), "the leg to " + to + " ends exposed at " + end + ": " + legs);
            MacroAction shelter = legs.get(1);
            assertTrue(shelter.label().contains("flare shelter"), shelter.label());
            assertTrue(FlareShelter.sheltered(p, (String) shelter.evidence().get(GoalPlanner.EV_FLIGHT_TO)), "it ends sheltered: " + shelter.evidence());
            Simulator sim = new Simulator(g, me, PARAMS);
            assertTrue(shelter.run(sim), "the shelter leg flies");
            assertTrue(FlareShelter.sheltered(p, sim.state().players.get(me).stacks.rocket.node), "sheltered at " + sim.state().players.get(me).stacks.rocket.node);
            // No flare coming: only the leg.
            int pos = g.cyclePos;
            for (int c = 0; c < 12; c++) { g.cyclePos = c; if (!Features.flareNextYear(g)) break; }
            com.hf4all.game.bot.goals.leaf.FlightLeaf calm = new com.hf4all.game.bot.goals.leaf.FlightLeaf(com.hf4all.game.bot.goals.leaf.FlightLeaf.args("rocket", to, null), PARAMS);
            calm.begin(ctx);
            assertTrue(calm.propose(g, me, ctx).stream().noneMatch(a -> a.label().contains("flare shelter")), "no flare: no shelter leg");
            g.cyclePos = pos;
            found = true;
            break;
        }
        assertTrue(found, "a destination whose leg ends in open space");
    }

    @Test
    void theColoniesGoalBuildsAColonyButNotWithAGloryChit() {
        ColoniesGoal goal = new ColoniesGoal(PARAMS);
        GoalPlanner planner = planner(goal);
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        g.year = g.config.cycles * 12 - 2;
        String site = "115"; // Luna (a Site)
        Site s = StateOps.site(g, site);
        s.claim = me;
        s.factory = true;
        Stack r = crewRocketAt(g, me, site);
        assertTrue(goal.active(g, me));
        assertEquals(new Currency(PARAMS).vp(ColoniesGoal.colonyVp(site) * PARAMS.colonies.stage("founded")), goal.distance(g, me), 1e-9, "the Crew stands there: only the founding is left");
        List<MacroAction> ps = Proposals.of(goal, g, me, planner.context());
        assertTrue(ps.stream().anyMatch(a -> a.label().startsWith("build a Colony")), "proposals: " + ps);

        r.cards.stream().filter(c -> c.crew != null).findFirst().orElseThrow().glory = "earth";
        List<MacroAction> withChit = Proposals.of(goal, g, me, planner.context());
        assertTrue(withChit.stream().noneMatch(a -> a.label().startsWith("build a Colony")), "the parade first: " + withChit);
    }
}
