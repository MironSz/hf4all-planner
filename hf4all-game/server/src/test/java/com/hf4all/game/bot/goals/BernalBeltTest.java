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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

/** Fragment 12b: a Home Bernal never gambles itself in a belt (11 P2 / seed 7 P0, P2 at 93). */
class BernalBeltTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    /** Only the Cycler (taken by a rival) and L1 80 are Home Orbits: 80 is the only free one, behind the 93 belt. */
    static BotParams params() {
        BotParams p = BotParams.defaults();
        p.homeBernal.homeOrbits = List.of("91", "80");
        return p;
    }

    /** L2 Collimator + Photon Tether Rectenna (net 1) boosted with 3 tanks, the Crew aboard, standing at 91 in a red year. */
    static GameState at91(boolean crewAboard) {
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
            assertEquals(0, com.hf4all.game.bot.BeltRisk.pFailOf(g.players.get(me).stacks.get(fig).cards, com.hf4all.game.bot.BeltRisk.ofWorst(r.plan().worstBelt), BernalStack::isBernalCard), 1e-9, "the Bernal card is safe: " + r.plan());
        } else {
            assertTrue(a.detail().startsWith("waiting"), a.detail());
        }
    }

    /** A support at risk: the flight goes on the price of its ferry; the Bernal card at risk: it waits (the Bernal rad 8 at net 1 never fails). */
    @Test
    void aSupportAtRiskIsPricedNotRefused() {
        BotParams params = params();
        HomeBernalGoal goal = new HomeBernalGoal(params);
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        planner.begin(List.of(goal));
        GameState g = at91(false);
        int me = g.current;
        Stack s = BernalKit.bernalStack(g.players.get(me));
        String fig = BernalKit.keyOf(g.players.get(me), s);
        HomeRoutes.HomeRoute r = goal.routes().homeRoute(g, me, fig, goal.routes().bestEngine(g, me, fig));
        assertNotNull(r, "the belt can take the generator, not the Bernal: " + goal.routes().lastRefusal());
        assertTrue(r.pLoss() >= params.homeBernal.maxBeltLossP, "p=" + r.pLoss());
        CardInst generator = s.cards.stream().filter(c -> !BernalStack.isBernalCard(c)).findFirst().orElseThrow();
        assertEquals(params.planner.riskWeight * r.pLoss() * goal.beltLoss(g, me, fig, "93", List.of(generator)), r.risk(), 1e-9, "each failing roll costs the rebuild: no thrust left");
        HomeBernalGoal.Assessment a = goal.assess(g, me);
        assertEquals(4, a.stage(), a.detail());
        assertFalse(a.detail().startsWith("waiting"), a.detail());
        assertTrue(goal.boosts(g, me, planner.context()).stream().anyMatch(b -> b.payload() instanceof TransportGoal.Plan pl && pl.flight() != null), "the flight is asked");
        GoalPlanner.Plan plan = planner.plan(g, me, List.of(goal), null);
        assertTrue(plan.risks().stream().anyMatch(e -> e.label().equals("Belt Roll") && e.pFail() > 0), "and the plan flies it: " + plan.turns().get(0).macroActions() + " " + plan.risks());
    }

    /**
     * Seed 7 P0 Y13-Y17: the route boards the Crew and coasts the belt on its triangle. Its second leg priced on the Bernal's own
     * net 1 made the flight look dearer after its first Turn, and the stack waited in LEO for the Pad Explosions.
     */
    @Test
    void aBeltCoastedOnTheCrewsTriangleIsPricedWithItsThrust() {
        BotParams params = BotParams.defaults();
        HomeBernalGoal goal = new HomeBernalGoal(params);
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        planner.begin(List.of(goal));
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        p.hand.clear();
        for (String name : List.of("L4 Antimatter Factory", "Solar Stirling", "SS / NaK Pumped Loop")) {
            String id = null;
            for (List<String> d : g.decks.values()) for (String c : d) if (name.equals(GameData.get().cards.def(c).front().name)) id = c;
            assertNotNull(id, name);
            for (List<String> d : g.decks.values()) d.remove(id);
            p.hand.add(id);
        }
        p.aquas = 40;
        String fig = BernalStack.freeFigures(p).get(0);
        Rpc.call(g, "ops.boost", Cmd.of("ops.boost", List.of(Map.of("handIdx", 0), Map.of("handIdx", 1), Map.of("handIdx", 2)), fig).args());
        p.aquas = 7;
        Stack rival = Stack.at("91");
        rival.cards.add(CardInst.patent(g.decks.get("bernal").remove(0), "w", 990300));
        rival.anchored = 990301;
        g.players.get((me + 1) % g.players.size()).stacks.stanford = rival;
        var rules = GameData.get().rules;
        for (int c = 0; c < 12; c++) if ("blue".equals(rules.seasonAt(c))) { g.cyclePos = c; break; }
        g.turn = Turn.fresh();
        GoalPlanner.Plan plan = planner.plan(g, me, List.of(goal), null);
        assertTrue(plan.risks().stream().anyMatch(e -> e.label().equals("Belt Roll") && e.pFail() == 0), "the plan flies the belt on the Crew's triangle: " + plan.risks());
    }

    @Test
    void theBernalCardAtRiskWaits() {
        BotParams params = params();
        HomeBernalGoal goal = new HomeBernalGoal(params);
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        planner.begin(List.of(goal));
        GameState g = at91(false);
        int me = g.current;
        Stack s = BernalKit.bernalStack(g.players.get(me));
        String fig = BernalKit.keyOf(g.players.get(me), s);
        int at = BernalStack.indexOfCard(s.cards);
        for (String id : List.copyOf(g.decks.get("bernal"))) {
            s.cards.set(at, CardInst.patent(id, "w", 1002));
            Engines.Handle e = goal.routes().bestEngine(g, me, fig);
            if (e == null || e.net() < params.homeBernal.minNetThrust) continue;
            if (com.hf4all.game.engine.Cards.stats(s.cards.get(at)).radOr0() >= 8 - e.net()) continue; // a red year's roll of 6 does not take it
            assertNull(goal.routes().homeRoute(g, me, fig, e), "no route on which the belt can take " + id);
            assertTrue(goal.routes().lastRefusal().contains("Bernal card"), goal.routes().lastRefusal());
            assertTrue(goal.assess(g, me).detail().startsWith("waiting"), goal.assess(g, me).detail());
            return;
        }
        throw new AssertionError("no Bernal a belt can take");
    }
}
