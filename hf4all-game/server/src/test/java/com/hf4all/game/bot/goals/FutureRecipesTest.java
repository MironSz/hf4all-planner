package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Futures;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Q1 / Q3 (docs/BOT-FUTURES-PLAN.md): the bot's Future recipes against the engine's verdict ({@link Futures#evaluate}), the user's gates
 * (year 50, an Operational GW) and the anchorage pull's want.
 */
class FutureRecipesTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameMap map() { return GameData.get().map; }

    /** The supports that make a TW thruster Operational (as in the engine's FuturesTest). */
    private static final List<String[]> SUPPORTS = List.of(new String[] {"CG111", "b"}, new String[] {"CD093", "w"}, new String[] {"CD092", "w"});

    /** Player 0 with the Future card (Purple-Side) in stack out1 at {@code node}, a TW's supports with it, and the Crew there. */
    private static GameState world(String cardId, String node, int year) {
        GameState g = StateOps.newGame(7, 2, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)), List.of("m0", "m1", "m2"), false, true);
        g.current = 0;
        g.year = year;
        Player p = g.players.get(0);
        Stack s = Stack.at(node);
        s.cards.add(CardInst.patent(cardId, "p", Operations.newUid(g)));
        if (cardId.startsWith("M1W")) for (String[] sup : SUPPORTS) s.cards.add(CardInst.patent(sup[0], sup[1], Operations.newUid(g)));
        p.stacks.set("out1", s);
        Stack c = Stack.at(node);
        c.cards.add(p.stacks.leo.cards.remove(0));
        p.stacks.out2 = c;
        return g;
    }

    private static boolean engineOk(GameState g) { return Futures.evaluate(g, g.players.get(0), "out1", 0, false).ok; }

    private static String siteWhere(Predicate<GameMap.Node> f) {
        for (GameMap.Node n : map().nodes().values())
            if (n.isSite() && n.syn == null && !Operations.isLuna(n.id) && f.test(n) && nodeNextTo(n.id) != null) return n.id;
        throw new IllegalStateException("no such Site");
    }

    private static String nodeNextTo(String site) {
        for (GameMap.Node n : map().nodes().values()) if (!n.isSite() && !BernalStack.isHomeOrbit(n.id) && map().adjacentSites(n.id).contains(site)) return n.id;
        return null;
    }

    /** Player 0's Bernal anchored next to a Factory (player 1's) on {@code site}, on {@code side}. */
    private static void lab(GameState g, String site, String side) {
        Site s = StateOps.site(g, site);
        s.factory = true;
        s.claim = 1;
        Stack b = Stack.at(nodeNextTo(site));
        b.cards.add(CardInst.patent("M2B170", side, Operations.newUid(g)));
        b.anchored = Operations.newUid(g);
        g.players.get(0).stacks.set("kalpana", b);
    }

    /** For each Lab Future: the recipe's Lab stage agrees with the engine (Lab = ready, unpromoted Bernal or a wrong Dirtside = not). */
    @Test
    void theLabRecipesAgreeWithTheEngine() {
        record Case(String card, String future) {}
        for (Case c : List.of(new Case("M1W160", "protium fusion"), new Case("M1W158", "mass beam"))) {
            FutureRecipes.Recipe r = FutureRecipes.of(c.future());
            assertNotNull(r, c.future());
            Predicate<GameMap.Node> f = r.lab().dirtside();
            String good = siteWhere(f);
            String bad = siteWhere(f.negate());

            GameState g = world(c.card(), "217", 60);
            assertEquals(2, FutureRecipes.labStage(g, 0, f));
            assertFalse(engineOk(g), c.future() + ": no Lab");

            lab(g, good, "w");
            assertEquals(1, FutureRecipes.labStage(g, 0, f), c.future() + ": anchored, not promoted");
            assertFalse(engineOk(g), c.future() + ": the Bernal is not promoted");

            g.players.get(0).stacks.kalpana.cards.get(0).side = "p";
            assertEquals(0, FutureRecipes.labStage(g, 0, f), c.future() + ": the Lab");
            assertTrue(engineOk(g), c.future() + ": " + Futures.evaluate(g, g.players.get(0), "out1", 0, false).items);

            GameState w = world(c.card(), "217", 60);
            lab(w, bad, "p");
            assertEquals(2, FutureRecipes.labStage(w, 0, f), c.future() + ": a Lab with another Dirtside");
            assertFalse(engineOk(w), c.future() + ": a Lab with another Dirtside");
        }
    }

    /** The user's gates: no planning before year 50, none without an Operational GW (with {@code futures.needsGw}). */
    @Test
    void futuresArePlannedOnlyFromYear50WithAnOperationalGw() {
        BotParams params = BotParams.defaults();
        GameState early = world("M1W160", "217", 49);
        assertFalse(FuturesGoal.planning(early, 0, params), "year 49");
        assertTrue(FuturesGoal.candidates(early, 0, params).isEmpty());

        GameState late = world("M1W160", "217", 50);
        boolean gw = GwRocketGoal.operational(late, 0);
        assertEquals(gw, FuturesGoal.planning(late, 0, params), "year 50: planned exactly with an Operational GW");
        late.players.get(0).stacks.out1.cards.removeIf(c -> "CG111".equals(c.id)); // no generator: not Operational
        assertFalse(GwRocketGoal.operational(late, 0));
        assertFalse(FuturesGoal.planning(late, 0, params), "no Operational GW");

        BotParams noGw = BotParams.defaults();
        noGw.futures.needsGw = false;
        assertTrue(FuturesGoal.planning(late, 0, noGw));
        assertEquals(1, FuturesGoal.candidates(late, 0, noGw).size(), "Protium Fusion is a candidate");
    }

    /** The anchorage pull wants an anchorage whose Dirtside gives the target its Lab, and nothing once the Lab is there. */
    @Test
    void theAnchoragePullWantsTheRightDirtside() {
        BotParams params = BotParams.defaults();
        params.futures.needsGw = false;
        GameState g = world("M1W160", "217", 60);
        String h = siteWhere(n -> "H".equals(n.spec));
        String other = siteWhere(n -> !"H".equals(n.spec));
        List<FuturesGoal.Target> cs = FuturesGoal.candidates(g, 0, params);
        assertEquals(10.0, FuturesGoal.anchorageWant(cs, List.of(other, h)));
        assertEquals(0.0, FuturesGoal.anchorageWant(cs, List.of(other)));
        lab(g, h, "p");
        assertEquals(0.0, FuturesGoal.anchorageWant(FuturesGoal.candidates(g, 0, params), List.of(h)), "the Lab is there");
        assertEquals(0.0, FuturesGoal.anchorageWant(FuturesGoal.candidates(world("M1W160", "217", 40), 0, params), List.of(h)), "before year 50");
    }

    /** Casus Belli recipes (Uplift) are no candidates unless {@code futures.casusBelli}; recipes beyond the Lab wait for Q4. */
    @Test
    void casusBelliAndNonLabRecipesAreNoTargetsYet() {
        assertTrue(FutureRecipes.of("uplift").casus());
        assertFalse(FuturesGoal.labOnly(FutureRecipes.of("antimatter")));
        assertTrue(FuturesGoal.labOnly(FutureRecipes.of("protium fusion")));
        java.util.Set<String> names = new java.util.HashSet<>();
        for (String pre : List.of("M1W", "M1F", "M2C")) for (int i = 150; i < 200; i++) {
            Futures.Def d = Futures.def(pre + i);
            if (d != null) names.add(d.name());
        }
        for (FutureRecipes.Recipe r : FutureRecipes.all()) assertTrue(names.contains(r.future()), "the engine has a Future named " + r.future());
    }
}
