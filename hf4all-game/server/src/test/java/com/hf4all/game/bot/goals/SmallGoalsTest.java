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
