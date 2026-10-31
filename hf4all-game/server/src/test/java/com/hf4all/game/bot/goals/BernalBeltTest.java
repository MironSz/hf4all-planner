package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.Engines;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.SimHooks;
import com.hf4all.game.model.Stack;
import com.hf4all.game.model.Turn;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

/** Fragment 12b: a Home Bernal never gambles itself in a belt (11 P2 / seed 7 P0, P2 at 93). */
class BernalBeltTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    /** Only the Cycler (taken by a rival) and L1 80 are Home Orbits: 80 is the only free one, behind the 93 belt. */
    private static BotParams params() {
        BotParams p = BotParams.defaults();
        p.homeBernal.homeOrbits = List.of("91", "80");
        return p;
    }

    /** L2 Collimator + Photon Tether Rectenna (net 1) boosted with 3 tanks, the Crew aboard, standing at 91 in a red year. */
    private static GameState at91(boolean crewAboard) {
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        p.hand.clear();
        for (String id : List.of("M2B173", "CG109")) { for (List<String> d : g.decks.values()) d.remove(id); p.hand.add(id); }
        p.aquas = 40;
        String fig = BernalStack.freeFigures(p).get(0);
        Rpc.call(g, "ops.boost", Cmd.of("ops.boost", List.of(Map.of("handIdx", 0), Map.of("handIdx", 1)), fig).args());
        if (crewAboard) {
            StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
            Rpc.call(g, "actions.transfer", Cmd.of("actions.transfer", "leo", fig, List.of(loc.idx()), 0, 0).args());
        }
        Rpc.call(g, "actions.loadFuel", Cmd.of("actions.loadFuel", "leo", 3, "water", fig).args());
        p.stacks.get(fig).node = "91";
        // A rival's Bernal holds the Cycler.
        Player rival = g.players.get((me + 1) % g.players.size());
        Stack s = Stack.at("91");
        s.cards.add(CardInst.patent(g.decks.get("bernal").remove(0), "w", 990300));
        s.anchored = 990301;
        rival.stacks.stanford = s;
        var rules = GameData.get().rules;
        for (int c = 0; c < 12; c++) if ("red".equals(rules.seasonAt(c))) { g.cyclePos = c; break; }
        g.turn = Turn.fresh();
        return g;
    }

    @Test
    void theHomeFlightCoastsTheBeltOnTheCrewsTriangleOrWaits() {
        BotParams params = params();
        HomeBernalGoal goal = new HomeBernalGoal(params);
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        planner.begin(List.of(goal));
        GameState g = at91(true);
        int me = g.current;
        String fig = BernalKit.keyOf(g.players.get(me), BernalKit.bernalStack(g.players.get(me)));
        Engines.Handle eng = goal.routes().bestEngine(g, me, fig);
        assertNotNull(eng);
        assertEquals(1, eng.net(), "net 1");
        HomeRoutes.HomeRoute r = goal.routes().homeRoute(g, me, fig, eng);
        HomeBernalGoal.Assessment a = goal.assess(g, me);
        if (r != null) {
            assertTrue(r.pLoss() < params.homeBernal.maxBeltLossP, "the belt crossing is safe: p=" + r.pLoss() + " " + r.plan());
            for (RoutePlan.Leg leg : r.plan().movingLegs())
                if (leg.steps().contains("93")) assertEquals(1, leg.engine(), "93 is crossed on the Crew's triangle: " + r.plan());
        } else {
            assertTrue(a.detail().startsWith("waiting"), a.detail());
        }
        GoalPlanner.Plan plan = planner.plan(g, me, List.of(goal), null);
        for (SimHooks.RiskEntry e : plan.risks()) assertFalse(e.label().equals("Belt Roll") && e.pFail() >= params.homeBernal.maxBeltLossP, "no risky Belt Roll in the plan: " + plan.risks());
    }

    @Test
    void withoutTheCrewTheBeltRiskIsPriced() {
        BotParams params = params();
        HomeBernalGoal goal = new HomeBernalGoal(params);
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        planner.begin(List.of(goal));
        GameState g = at91(false);
        int me = g.current;
        HomeBernalGoal.Assessment a = goal.assess(g, me);
        assertEquals(4, a.stage(), a.detail());
        assertTrue(a.detail().contains("belt loss p="), "the belt crossing is priced: " + a.detail());
    }
}
