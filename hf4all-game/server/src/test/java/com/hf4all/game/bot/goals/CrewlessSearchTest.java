package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.Simulator;
import com.hf4all.game.model.GameState;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 226 (expansion-05): in the planner's search the crewless kit ships are not priced once a crewed one priced a Site. Seed 3327 g37
 * Y24 P1 (loop-games/g37-s3327/state-y24.json): the kit at the Bank flies on three ships - with the Crew and the Colonist, without the Crew,
 * and without both; the crewed one was the cheapest for the top Site at every real position of the replay Y24-Y36.
 */
class CrewlessSearchTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private record Run(List<FactoryNetworkGoal.SiteChoice> sites, long searches, int ships) {}

    /** The Sites priced on {@code g} (copied first into a search position when {@code search}) with a fresh planner, and its route searches. */
    private static Run run(GameState g0, int me, boolean search, boolean crewlessInSearch) {
        BotParams params = BotParams.defaults();
        params.factoryNetwork.crewlessInSearch = crewlessInSearch;
        FactoryNetworkGoal goal = new FactoryNetworkGoal(params);
        InProcessRoutePlanner routes = new InProcessRoutePlanner(params);
        GoalPlanner planner = new GoalPlanner(params, routes, null, null);
        Goals.registerFactories(planner, params);
        planner.begin(List.of(new HomeBernalGoal(params), goal, new GoodRocketGoal(params)));
        GameState g = search ? new Simulator(g0, me, params).state() : g0;
        FactoryKitGoal.Kit kit = goal.kit(g, me);
        int ships = FactoryNetworkGoal.kitShips(g, me, kit, planner.context()).size();
        long before = routes.searches();
        List<FactoryNetworkGoal.SiteChoice> sites = goal.sites(g, me, kit, null);
        return new Run(sites, routes.searches() - before, ships);
    }

    @Test
    void theSearchSkipsTheCrewlessShipsOnceACrewedOnePricedASite() {
        GameState g = Json.read(TestSupport.fixture("g37-s3327-y24.json").toString(), GameState.class);
        int me = 1;
        Run real = run(g, me, false, false);
        assertEquals(3, real.ships(), "with the Crew and the Colonist, without the Crew, without both");
        assertFalse(real.sites().isEmpty());
        assertTrue(real.sites().get(0).crewAboard(), "the real position's top Site: the crewed ship");
        Run search = run(g, me, true, false);
        assertTrue(search.sites().stream().allMatch(FactoryNetworkGoal.SiteChoice::crewAboard), "no crewless ship priced in the search");
        assertEquals(real.sites().get(0).node(), search.sites().get(0).node(), "the same top Site");
        assertTrue(search.searches() < real.searches(), "fewer route searches: " + search.searches() + " vs " + real.searches());
        Run all = run(g, me, true, true);
        assertEquals(real.searches(), all.searches(), "crewlessInSearch: every ship in the search too");
        assertEquals(real.sites().get(0).node(), all.sites().get(0).node());
    }
}
