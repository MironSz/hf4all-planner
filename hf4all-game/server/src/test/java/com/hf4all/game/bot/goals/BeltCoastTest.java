package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.Engines;
import com.hf4all.game.bot.Flight;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.RoutePlanner;
import com.hf4all.game.bot.Routes;
import com.hf4all.game.bot.Simulator;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.SimHooks;
import com.hf4all.game.model.Stack;
import com.hf4all.game.model.Turn;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** A Bernal Stack with the Crew aboard coasts through the 93 belt on the Crew's triangle: no Belt Roll risk. */
class BeltCoastTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();

    @Test
    void theCrewsTriangleCoastsTheBernalThroughTheBelt() {
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        BernalKit.Bundle b = ClaimsGloryGoalTest.bundleInHand(g, me);
        String fig = BernalStack.freeFigures(p).get(0);
        List<Map<String, Integer>> items = new ArrayList<>();
        for (int i : b.handIdxs()) items.add(Map.of("handIdx", i));
        Rpc.call(g, "ops.boost", Cmd.of("ops.boost", items, fig).args());
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        Rpc.call(g, "actions.transfer", Cmd.of("actions.transfer", "leo", fig, List.of(loc.idx()), 0, 0).args());
        p.aquas = 40;
        Rpc.call(g, "actions.loadFuel", Cmd.of("actions.loadFuel", "leo", 12, "water", fig).args());
        Stack s = p.stacks.get(fig);
        assertTrue(s.cards.stream().anyMatch(c -> c.crew != null), "the Crew rides in the Bernal Stack");
        g.turn = Turn.fresh();
        for (Player q : g.players) for (String k : BernalStack.KEYS) if (q.idx != me && q.stacks.get(k) != null) q.stacks.set(k, null);

        HomeBernalGoal goal = new HomeBernalGoal(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(goal));
        Engines.Handle bernal = goal.routes().bestEngine(g, me, fig);
        Engines.Handle crew = goal.routes().crewEngine(g, me, fig);
        assertNotNull(bernal);
        assertNotNull(crew, "the Crew's triangle is listed in the Bernal Stack");
        Routes rt = planner.context().routes(new RoutePlanner.Query(s.node, List.of(bernal.spec(), Engines.coastOnly(crew.spec())), s.fuel.dry,
                FuelTrack.fuelSteps(s.fuel), g.cyclePos));
        RoutePlan coast = null;
        for (RoutePlan r : rt.all("80")) {
            boolean crewLeg = r.movingLegs().stream().anyMatch(l -> l.engine() == 1 && l.steps().contains("93"));
            if (crewLeg && r.worstBelt == 0) { coast = r; break; }
        }
        assertNotNull(coast, "a route to 80 crossing 93 on the Crew's triangle with no Belt Roll risk: " + rt.all("80"));

        // Fly it on the simulator, leg by leg, each leg on its own triangle.
        Simulator sim = new Simulator(g, me, PARAMS);
        List<Integer> uids = java.util.Arrays.asList(bernal.uid(), crew.uid());
        for (RoutePlan.Leg leg : coast.movingLegs()) {
            Flight.Outcome o = Flight.fly(sim, null, fig, leg, uids.get(leg.engine()));
            assertTrue(o == Flight.Outcome.FLOWN, "leg " + leg + ": " + o + " " + sim.lastRefusal());
            if (sim.state().players.get(me).stacks.get(fig).node.equals("80")) break;
            sim.endTurn();
        }
        assertTrue(sim.state().players.get(me).stacks.get(fig).node.equals("80"));
        for (SimHooks.RiskEntry r : sim.risks()) assertTrue(!r.label().equals("Belt Roll") || r.pFail() == 0, "no Belt Roll risk: " + sim.risks());
    }
}
