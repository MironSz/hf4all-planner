package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The GW thruster asks (2026-11-04, from GwScenarioChecks): the research only of a GW the Factories can make, the flight to the Colony that promotes. */
class GwGoalsTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();

    private static GoalPlanner planner(List<com.hf4all.game.bot.Goal> goals) {
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(goals);
        return planner;
    }

    private static boolean asks(List<Boost> boosts, String to, String key, String value) {
        return boosts.stream().anyMatch(b -> to.equals(b.to()) && (key == null || value.equals(b.params().get(key))));
    }

    /** With an H Factory the VISTA (H) on top of the GW deck is researched; a Levitated Dipole (V) on top is not. */
    @Test
    void theGwResearchWaitsForAFactoryOfTheTopCardsType() {
        GameState g = GwScenarioChecks.base();
        int me = g.current;
        GoodRocketGoal gw = new GoodRocketGoal(Map.of("gw", "yes"), PARAMS);
        GoalPlanner planner = planner(List.of(new GwRocketGoal(PARAMS), gw));
        GwScenarioChecks.onTop(g, "gw", GwScenarioChecks.VISTA);
        assertTrue(GoodRocketGoal.gwUsable(g, me), "an H Factory makes the VISTA");
        assertTrue(asks(gw.boosts(g, me, planner.context()), "acquire-card", "deck", "gw"), "the research of the VISTA");
        GwScenarioChecks.onTop(g, "gw", "M1W158"); // Levitated Dipole 6Li-H Fusion: V
        assertFalse(GoodRocketGoal.gwUsable(g, me), "no V Factory: the card could never be made");
        assertFalse(asks(gw.boosts(g, me, planner.context()), "acquire-card", "deck", "gw"), "no research of a GW the Factories cannot make");
    }

    /** The VISTA in the Rocket at the Bank and an H Colony on Luna: the goal asks the Rocket's flight there. */
    @Test
    void thePromotionAsksTheRocketsFlightToTheColony() {
        GameState g = GwScenarioChecks.base();
        int me = g.current;
        StateOps.site(g, GwScenarioChecks.LUNA_H).colony = true;
        GwScenarioChecks.rocket(g, me, 12, GwScenarioChecks.VISTA, GwScenarioChecks.FLYWHEEL);
        PromotionsGoal goal = new PromotionsGoal(PARAMS);
        GoalPlanner planner = planner(List.of(goal));
        assertTrue(goal.active(g, me), "a card with a dome to promote");
        List<Boost> boosts = goal.boosts(g, me, planner.context());
        assertTrue(asks(boosts, TransportGoal.NAME, "to", GwScenarioChecks.LUNA_H), "the flight to the Luna Colony: " + boosts);
        assertTrue(asks(boosts, TransportGoal.NAME, "cargo", "promote"), boosts.toString());
        StateOps.site(g, GwScenarioChecks.LUNA_H).colony = false;
        boosts = goal.boosts(g, me, planner.context());
        // Change 112: without a Colony, our H Factory on Luna gets one - the Colony there and the Crew's flight (with the GW), not the GW's own flight.
        assertFalse(asks(boosts, TransportGoal.NAME, "cargo", "promote"), "without a Colony: no flight to promote: " + boosts);
        assertTrue(asks(boosts, com.hf4all.game.bot.goals.leaf.ColonyLeaf.NAME, "site", GwScenarioChecks.LUNA_H), "the Colony on our H Factory: " + boosts);
    }
}
