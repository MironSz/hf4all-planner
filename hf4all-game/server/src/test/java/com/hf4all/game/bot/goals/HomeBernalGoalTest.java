package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import com.hf4all.game.model.Turn;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The Home Bernal goal: a distance that falls stage by stage, the research first, the repair of a stack that lost its generator. */
class HomeBernalGoalTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    static GameState game() {
        return StateOps.newGame(11, 7, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0), new StateOps.PlayerConfig("C", "CP", 0)),
                List.of("m0", "m1", "m2", "m4"), false, true);
    }

    private static final BotParams PARAMS = BotParams.defaults();

    private static HomeBernalGoal goal() {
        HomeBernalGoal goal = new HomeBernalGoal(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(goal, new HandHygieneGoal(PARAMS)));
        return goal;
    }

    /** Move the top card of {@code deck} (or the first one matching) into the player's Hand. */
    private static String take(GameState g, Player p, String deck, java.util.function.Predicate<String> ok) {
        for (String id : g.decks.get(deck)) {
            if (!ok.test(id)) continue;
            g.decks.get(deck).remove(id);
            p.hand.add(id);
            return id;
        }
        return null;
    }

    private static void run(GameState g, Cmd c) { Rpc.call(g, c.cmd(), c.args()); }

    @Test
    void theCoarseDistanceMovesOnlyWithAStage() {
        HomeBernalGoal goal = goal();
        GameState g = game();
        int me = g.current;
        Player p = g.players.get(me);
        double none = goal.distance(g, me);

        take(g, p, "bernal", id -> true);
        assertNotNull(take(g, p, "generator", id -> !BernalKit.goodGenerator(g, p, id)), "a generator that does not make a Bernal fly");
        double badGen = goal.distance(g, me);
        assertEquals(2, goal.assess(g, me).stage(), goal.assess(g, me).detail());

        // A good generator: the bundle flies (try the generators until one does, with radiators when needed).
        p.aquas = 40;
        for (String id : new ArrayList<>(g.decks.get("generator"))) {
            if (!BernalKit.goodGenerator(g, p, id)) continue;
            g.decks.get("generator").remove(id);
            p.hand.add(id);
            if (BernalKit.bestBundle(g, me) != null) break;
            p.hand.remove(id);
        }
        if (BernalKit.bestBundle(g, me) == null) take(g, p, "radiator", id -> true);
        BernalKit.Bundle b = BernalKit.bestBundle(g, me);
        assertNotNull(b, "a flyable bundle");
        goal.begin(goalContextOf(goal));
        double flyable = goal.distance(g, me);
        assertEquals(3, goal.assess(g, me).stage(), goal.assess(g, me).detail());

        String fig = BernalStack.freeFigures(p).get(0);
        List<Map<String, Integer>> items = new ArrayList<>();
        for (int i : b.handIdxs()) items.add(Map.of("handIdx", i));
        run(g, Cmd.of("ops.boost", items, fig));
        run(g, Cmd.of("actions.loadFuel", "leo", 4, "water", fig));
        double inLeo = goal.distance(g, me);
        assertEquals(4, goal.assess(g, me).stage(), goal.assess(g, me).detail());

        Stack s = p.stacks.get(fig);
        s.node = "91";
        g.turn = Turn.fresh();
        double atOrbit = goal.distance(g, me);
        assertEquals(5, goal.assess(g, me).stage(), goal.assess(g, me).detail());

        run(g, Cmd.of("ops.anchor", fig, Map.of(), false, false));
        assertTrue(BernalStack.hasHome(p), "anchored");
        double anchored = goal.distance(g, me);

        // The coarse distance moves only when a stage is delivered (BOT-KONCEPCJA-3, section 2).
        BotParams.HomeBernal v = PARAMS.homeBernal;
        assertEquals(v.stage("kit") + v.stage("money") + v.stage("atOrbit") + v.stage("anchored"), none, 1e-9);
        assertEquals(none, badGen, 1e-9, "a useless generator delivers no stage");
        assertEquals(v.stage("atOrbit") + v.stage("anchored"), flyable, 1e-9, "the kit and its money (40 Aquas) are in hand");
        assertEquals(flyable, inLeo, 1e-9, "the boost delivers no stage: the transport prices it");
        assertEquals(v.stage("anchored"), atOrbit, 1e-9);
        assertEquals(0, anchored, 1e-9);
        assertEquals(0, anchored);
    }

    private static com.hf4all.game.bot.GoalContext goalContextOf(HomeBernalGoal goal) {
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(goal, new HandHygieneGoal(PARAMS)));
        return planner.context();
    }

    @Test
    void theFirstTurnResearchesABernal() {
        HomeBernalGoal goal = goal();
        GameState g = game();
        int me = g.current;
        List<MacroAction> ps = Proposals.of(goal, g, me, goalContextOf(goal));
        assertTrue(ps.stream().anyMatch(a -> a.label().equals("research a Bernal")), "proposals: " + ps);
    }

    @Test
    void aStackThatLostItsGeneratorInLeoGetsOneFromTheHand() {
        HomeBernalGoal goal = goal();
        var ctx = goalContextOf(goal);
        GameState g = game();
        int me = g.current;
        Player p = g.players.get(me);
        p.aquas = 40;
        take(g, p, "bernal", id -> true);
        List<String> goods = new ArrayList<>();
        for (String id : g.decks.get("generator")) if (BernalKit.goodGenerator(g, p, id)) goods.add(id);
        String used = null;
        for (String id : goods) {
            p.hand.add(id);
            if (BernalKit.bestBundle(g, me) != null) { used = id; break; }
            p.hand.remove(id);
        }
        assertNotNull(used, "a generator that makes the Bernal fly");
        g.decks.get("generator").remove(used);
        BernalKit.Bundle b = BernalKit.bestBundle(g, me);
        String fig = BernalStack.freeFigures(p).get(0);
        List<Map<String, Integer>> items = new ArrayList<>();
        for (int i : b.handIdxs()) items.add(Map.of("handIdx", i));
        run(g, Cmd.of("ops.boost", items, fig));
        // An event takes the generator from the stack; the same kind of generator waits in the Hand.
        Stack s = p.stacks.get(fig);
        s.cards.removeIf(c -> c.crew == null && "generator".equals(GameData.get().cards.deckOf(c.id)));
        g.decks.get("generator").remove(used);
        p.hand.add(used);
        g.turn = Turn.fresh();
        assertEquals(-1, goal.assess(g, me).stage(), goal.assess(g, me).detail());
        List<MacroAction> ps = Proposals.of(goal, g, me, ctx);
        assertTrue(ps.stream().anyMatch(a -> a.label().equals("boost a generator and transfer it into the Bernal")), "proposals: " + ps);
    }

    @Test
    void aBernalWithAnEmptyTankAwayFromTheBankGetsFuelByFerry() {
        HomeBernalGoal goal = goal();
        var ctx = goalContextOf(goal);
        GameState g = game();
        int me = g.current;
        Player p = g.players.get(me);
        BernalKit.Bundle b = ClaimsGloryGoalTest.bundleInHand(g, me);
        String fig = BernalStack.freeFigures(p).get(0);
        List<Map<String, Integer>> items = new ArrayList<>();
        for (int i : b.handIdxs()) items.add(Map.of("handIdx", i));
        run(g, Cmd.of("ops.boost", items, fig));
        // Stranded in the 93 belt Space with an empty tank (957 itself would be a Home Orbit to anchor in at once).
        Stack s = p.stacks.get(fig);
        s.node = "93";
        s.fuel = com.hf4all.game.engine.FuelTrack.create(Math.max(1, StateOps.cargoMass(p, fig)));
        p.aquas = 20;
        g.turn = Turn.fresh();
        HomeBernalGoal.Assessment a = goal.assess(g, me);
        assertEquals(4, a.stage(), a.detail());
        assertEquals(HomeBernalGoal.FUEL, a.missingDeck(), a.detail());
        assertTrue(a.price() < com.hf4all.game.bot.Currency.UNREACHABLE, a.detail());
        List<MacroAction> ps = Proposals.of(goal, g, me, ctx);
        assertTrue(ps.stream().anyMatch(x -> x.label().equals("ferry fuel to the Bernal")), "proposals: " + ps);
    }
}
