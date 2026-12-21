package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Futures;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.Promotion;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Synthetic scenarios for the Futures planning of Q3 (docs/BOT-FUTURES-PLAN.md), through {@link FuturesGoal} and
 * {@link DirtsideBernalGoal#anchorages}: a Protium Fusion TW (10 VP, needs a Lab with an H Dirtside) in the world of FutureRecipesTest.
 */
class FuturesScenarioTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameMap map() { return GameData.get().map; }

    private static final List<String[]> SUPPORTS = List.of(new String[] {"CG111", "b"}, new String[] {"CD093", "w"}, new String[] {"CD092", "w"});

    /** Player 0: the Protium Fusion TW with its supports in out1 at {@code node}, the Crew with it in out2. */
    private static GameState world(int year) {
        GameState g = StateOps.newGame(7, 2, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)), List.of("m0", "m1", "m2"), false, true);
        g.current = 0;
        g.year = year;
        Player p = g.players.get(0);
        Stack s = Stack.at("217");
        s.cards.add(CardInst.patent("M1W160", "p", Operations.newUid(g)));
        for (String[] sup : SUPPORTS) s.cards.add(CardInst.patent(sup[0], sup[1], Operations.newUid(g)));
        p.stacks.set("out1", s);
        Stack c = Stack.at("217");
        c.cards.add(p.stacks.leo.cards.remove(0));
        p.stacks.out2 = c;
        return g;
    }

    private static BotParams params() {
        BotParams p = BotParams.defaults();
        p.futures.needsGw = false; // the GW gate has its own test (FutureRecipesTest); here the Lab logic
        p.dirtside.pathEnabled = true; // as HybridBot: anchorages are the Spaces a Bernal can stop at next to the Site (anchorSpaces)
        return p;
    }

    private static boolean isH(String site) { return "H".equals(map().node(site).spec); }

    private static String nodeNextTo(String site) {
        for (GameMap.Node n : map().nodes().values()) if (!n.isSite() && !BernalStack.isHomeOrbit(n.id) && map().adjacentSites(n.id).contains(site)) return n.id;
        return null;
    }

    private static String hSite() {
        for (GameMap.Node n : map().nodes().values())
            if (n.isSite() && n.syn == null && !Operations.isLuna(n.id) && "H".equals(n.spec) && nodeNextTo(n.id) != null) return n.id;
        throw new IllegalStateException("no H Site");
    }

    /** Player 0's Bernal anchored next to an H Site with a Factory (player 1's), promoted ({@code side} "p") or not. */
    private static void lab(GameState g, String side) {
        String site = hSite();
        Site s = StateOps.site(g, site);
        s.factory = true;
        s.claim = 1;
        Stack b = Stack.at(nodeNextTo(site));
        b.cards.add(CardInst.patent("M2B170", side, Operations.newUid(g)));
        b.anchored = Operations.newUid(g);
        g.players.get(0).stacks.set("kalpana", b);
    }

    @Test
    void aReadyLabMeansOneTurnAndAnAttempt() {
        BotParams params = params();
        GameState g = world(60);
        lab(g, "p");
        FuturesGoal goal = new FuturesGoal(params);
        assertTrue(Futures.evaluate(g, g.players.get(0), "out1", 0, false).ok);
        assertEquals(new Currency(params).turns(1), goal.distance(g, 0), 1e-9);
        assertTrue(goal.boosts(g, 0, null).stream().anyMatch(b -> String.valueOf(b).contains("future-attempt")), "the attempt is proposed");
    }

    @Test
    void anAnchoredUnpromotedBernalLeavesHalfTheLab() {
        BotParams params = params();
        GameState g = world(60);
        lab(g, "w");
        FuturesGoal goal = new FuturesGoal(params);
        FuturesGoal.Target t = goal.target(g, 0);
        assertNotNull(t);
        assertEquals(params.futures.anchoredShare, t.labLeft(), 1e-9);
        Currency cur = new Currency(params);
        assertEquals(cur.vp(10 * params.futures.anchoredShare) + cur.turns(1), goal.distance(g, 0), 1e-9);
        assertEquals(params.futures.priority * 10, goal.importance(g, 0), 1e-9);
    }

    @Test
    void noWayToALabIsUnreachable() {
        GameState g = world(60);
        FuturesGoal goal = new FuturesGoal(params());
        assertNull(goal.target(g, 0), "no Factory of ours: no anchorage offers an H Dirtside");
        assertEquals(Currency.UNREACHABLE, goal.distance(g, 0), 1e-9);
    }

    @Test
    void beforeYear50NothingChanges() {
        BotParams params = params();
        GameState g = world(49);
        lab(g, "w");
        FuturesGoal goal = new FuturesGoal(params);
        assertNull(goal.target(g, 0));
        assertEquals(Currency.UNREACHABLE, goal.distance(g, 0), 1e-9);
    }

    /**
     * Two Factories of ours with promoting anchorages: one on a wetter non-H Site, one on an H Site. Before year 50 the wetter one comes
     * first; from year 50 the Protium Fusion target pulls the H anchorage to the front, and the goal targets the Lab through it.
     */
    @Test
    void theTargetPullsTheHAnchorageFirst() {
        BotParams params = params();
        GameState probe = world(60);
        List<com.hf4all.game.data.CardDb.Dome> domes = new DirtsideBernalGoal(params).secondDomes(probe, 0);
        assertTrue(!domes.isEmpty(), "the bernal deck offers a second Bernal");
        String h = null, w = null;
        double pull = params.futures.anchorageBonus; // 10 VP => bonus x 10/10
        java.util.function.Predicate<GameMap.Node> ok = n -> n.isSite() && n.syn == null && !Operations.isLuna(n.id)
                && !DirtsideBernalGoal.anchorSpaces(n.id).isEmpty() && domes.stream().anyMatch(d -> Promotion.colonyKind(d, n) != null);
        search:
        for (GameMap.Node hn : map().nodes().values()) {
            if (!ok.test(hn) || !isH(hn.id)) continue;
            for (GameMap.Node wn : map().nodes().values()) {
                if (!ok.test(wn) || isH(wn.id) || wn.water <= hn.water || wn.water >= hn.water + pull) continue;
                if (!java.util.Collections.disjoint(DirtsideBernalGoal.anchorSpaces(wn.id), DirtsideBernalGoal.anchorSpaces(hn.id))) continue;
                if (map().adjacentSites(DirtsideBernalGoal.anchorSpaces(wn.id).get(0)).stream().anyMatch(FuturesScenarioTest::isH)) continue;
                h = hn.id; w = wn.id; break search;
            }
        }
        assertNotNull(h, "an H Site a second Bernal promotes at");
        int hw = map().node(h).water;
        assertNotNull(w, "a wetter non-H Site (water " + hw + " .. " + (hw + pull) + ")");

        for (int year : new int[] {40, 60}) {
            GameState g = world(year);
            for (String site : List.of(h, w)) { Site s = StateOps.site(g, site); s.factory = true; s.claim = 0; }
            List<DirtsideBernalGoal.Anchorage> as = new DirtsideBernalGoal(params).anchorages(g, 0);
            assertTrue(!as.isEmpty(), "anchorages at year " + year);
            boolean firstH = as.get(0).dirtsides().stream().anyMatch(FuturesScenarioTest::isH);
            System.out.printf("year %d: h=%s(water %d) w=%s(water %d) first=%s%n", year, h, hw, w, map().node(w).water, as.get(0));
            if (year == 40) {
                assertTrue(!firstH, "before the gates the wetter Site's anchorage first: " + as.get(0));
            } else {
                assertTrue(firstH, "the target pulls the H anchorage first: " + as.get(0));
                FuturesGoal goal = new FuturesGoal(params);
                FuturesGoal.Target t = goal.target(g, 0);
                assertNotNull(t);
                assertEquals(1.0, t.labLeft(), 1e-9);
                Currency cur = new Currency(params);
                assertEquals(cur.vp(10) + cur.turns(1), goal.distance(g, 0), 1e-9);
            }
        }
    }

    /** The Lab is there but the Crew left the TW: the engine says not ready, so no target (Q4 brings a Human) - not "one Turn away". */
    @Test
    void aLabWithoutAHumanAtTheCardIsNoTarget() {
        BotParams params = params();
        GameState g = world(60);
        lab(g, "p");
        g.players.get(0).stacks.out2 = null;
        FuturesGoal goal = new FuturesGoal(params);
        assertTrue(!Futures.evaluate(g, g.players.get(0), "out1", 0, false).ok);
        assertNull(goal.target(g, 0));
        assertEquals(Currency.UNREACHABLE, goal.distance(g, 0), 1e-9);
        assertTrue(goal.boosts(g, 0, null).isEmpty());
    }
}
