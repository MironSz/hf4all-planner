package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 91: a refuel where the Rocket stands keeps it from being stuck only when the refuels lead home (seed 85 P0 Y35-Y63, 2026-11-08:
 * the Crew's Rocket at Unitas with 0 fuel, 1 fuel step an ISRU refuel, 8 a Burn; 28 years there, neither stuck nor on its way home).
 */
class SlowRefuelTest {

    private static final BotParams PARAMS = BotParams.defaults();

    @BeforeAll
    static void data() { TestSupport.data(); }

    @Test
    void aRefuelThatLeadsNowhereLeavesTheRocketStuck() {
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        Stack r = Stack.at("364"); // Unitas
        r.cards.add(crew);
        int uid = 991100;
        for (String id : List.of("CB066", "CG117", "CT048", "CD096", "CG113")) r.cards.add(CardInst.patent(id, "w", uid++)); // the seed 85 Rocket
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        assertTrue(FuelTrack.fuelSteps(r.fuel) == 0, "no fuel aboard");
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(new CrewHomeGoal(PARAMS), new StuckShipGoal("rocket", PARAMS)));
        assertTrue(StuckShipGoal.refuelsHere(g, me, "rocket"), "a refuel is offered at Unitas");
        assertNotNull(RocketKit.shipOf(g, me, "rocket", planner.context()), "the Crew is an engine");
        assertFalse(StuckShipGoal.refuelsLeadHome(g, me, planner.context(), "rocket"), "one fuel step a refuel takes no Burn home");
        assertTrue(StuckShipGoal.stuck(g, me, planner.context(), "rocket", PARAMS), "stuck: the stuck-ship goal decides");
    }
}
