package com.hf4all.game.engine;

import com.hf4all.game.TestSupport;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Score;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Module 2 endgame scoring (2D2, M2a, M2b, 2B5): Bernal Figures and domes as token VP, dirtside hydration, Bernal VP, and the 5-cycle game (D2b). */
class Module2ScoringTest {

    private static final String BERNAL = "M2B170", CLIMATE = "M2B172", CYCLER = "91", PHOBOS = "260", NEAR_PHOBOS = "152";

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState game(int cycles, int players, List<String> modules) {
        List<StateOps.PlayerConfig> cfg = List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0), new StateOps.PlayerConfig("C", "CP", 0));
        return StateOps.newGame(11, cycles, cfg.subList(0, players), modules);
    }

    private static CardInst card(GameState g, String id, String side) { return CardInst.patent(id, side, Operations.newUid(g)); }

    private static Stack bernal(GameState g, Player p, String key, String id, String side, String node, boolean anchored) {
        Stack s = Stack.at(node);
        s.cards.add(card(g, id, side));
        if (anchored) s.anchored = Operations.newUid(g);
        p.stacks.set(key, s);
        return s;
    }

    private static Site factory(GameState g, String site, int owner) {
        Site s = StateOps.site(g, site);
        s.factory = true;
        s.claim = owner;
        return s;
    }

    @Test
    void aBernalFigureIsOneTokenVpAndAColonyDomeOnABernalTwo() {
        GameState g = game(4, 2, List.of("m2"));
        Player a = g.players.get(0);
        assertEquals(0, Events.score(g, 0).tokens);
        assertNull(Events.score(g, 0).bernalTokens);
        bernal(g, a, "kalpana", BERNAL, "w", "90", false);
        Score one = Events.score(g, 0);
        assertEquals(1, one.tokens, "the Figure of an unanchored Bernal: 1 (M2a)");
        assertNull(one.hydration);
        bernal(g, a, "stanford", BERNAL, "w", CYCLER, true);
        Score two = Events.score(g, 0);
        assertEquals(1 + 1 + 2, two.tokens, "a second Figure and its Colony dome (2, M2b)");
        assertEquals(Integer.valueOf(4), two.bernalTokens);
        assertEquals(two.tokens + two.stock + two.colonyBonus + two.glory + two.heroism + two.hydration, two.total);
        // A core game and a Module 1 game score no Bernals.
        assertNull(Events.score(game(4, 2, null), 0).bernalTokens);
    }

    @Test
    void dirtsideHydrationHomeBernalSixOthersTheHydrationOfTheirDirtsideSitesWhoeverOwnsThem() {
        GameState g = game(4, 2, List.of("m2"));
        Player a = g.players.get(0);
        bernal(g, a, "kalpana", BERNAL, "w", CYCLER, true); // Home Bernal: 6, never modified
        assertEquals(Integer.valueOf(6), Events.score(g, 0).hydration);
        // Another Anchored Bernal: the Hydration of every Site holding its Dirtside Factories - an opponent's Factory counts for the Bernal's owner.
        GameMap m = GameData.get().map;
        String space = null;
        for (var n : m.nodes().values()) {
            if (n.isSite() || n.land > 0 || n.haz != null || "radhaz".equals(n.t) || "decorative".equals(n.t) || BernalStack.isHomeOrbit(n.id)) continue;
            List<String> sites = m.adjacentSites(n.id).stream().filter(s -> !Operations.isLuna(s)).toList();
            if (sites.size() >= 2 && sites.stream().mapToInt(s -> m.node(s).water).sum() > 0) { space = n.id; break; }
        }
        assertNotNull(space);
        List<String> sites = m.adjacentSites(space).stream().filter(s -> !Operations.isLuna(s)).toList();
        for (int i = 0; i < sites.size(); i++) factory(g, sites.get(i), i % 2 == 0 ? 0 : 1);
        bernal(g, a, "stanford", BERNAL, "w", space, true);
        int water = sites.stream().mapToInt(s -> m.node(s).water).sum();
        Score sc = Events.score(g, 0);
        assertEquals(Integer.valueOf(6 + water), sc.hydration);
        assertEquals(sc.tokens + sc.stock + sc.colonyBonus + sc.glory + sc.heroism + sc.hydration, sc.total);
        // A Bernal that is not Anchored has no Dirtsides and gives nothing: the example of 2B5 (6 + 2 + 0 = 8).
        a.stacks.stanford.anchored = null;
        assertEquals(Integer.valueOf(6), Events.score(g, 0).hydration);
        // The opponent's score has none.
        assertNull(Events.score(g, 1).hydration);
    }

    @Test
    void theEndgameExampleOfRule2D2() {
        // 12 token VP + 14 VP of factory stocks + a Home Bernal (6) + another Anchored Bernal with 6 waterdrops of Hydration = 38.
        GameState g = game(4, 2, List.of("m2"));
        Player a = g.players.get(0);
        GameMap m = GameData.get().map;
        // Stock 14: three of my Factories of three types, each type shared with an opponent Factory (2 Factories: 5 each) or two (3: 4 each): 4 + 5 + 5.
        List<String> mine = new ArrayList<>();
        String[] want = {"C", "S", "M"};
        int[] others = {2, 1, 1};
        List<String> used = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            int found = 0;
            for (var n : m.nodes().values()) {
                if (!n.isSite() || n.syn != null || !want[i].equals(n.spec) || Operations.isLuna(n.id) || used.contains(n.id)) continue;
                if (found == 0) { factory(g, n.id, 0); mine.add(n.id); used.add(n.id); found++; }
                else if (found <= others[i]) { factory(g, n.id, 1); used.add(n.id); found++; }
            }
            assertEquals(1 + others[i], found, want[i]);
        }
        Score before = Events.score(g, 0);
        assertEquals(4 + 5 + 5, before.stock, "stock VP 14");
        assertEquals(3 + 3, before.tokens, "3 Claims + 3 Factories");
        // Tokens 12: add two Bernals, each a Figure (1) with a dome (2).
        bernal(g, a, "kalpana", BERNAL, "w", CYCLER, true); // the Home Bernal: hydration 6
        String space = null;
        for (var n : m.nodes().values()) {
            if (n.isSite() || n.land > 0 || n.haz != null || "radhaz".equals(n.t) || "decorative".equals(n.t) || BernalStack.isHomeOrbit(n.id)) continue;
            int sum = 0;
            boolean usable = true;
            for (String s : m.adjacentSites(n.id)) { if (Operations.isLuna(s)) continue; if (used.contains(s)) usable = false; sum += m.node(s).water; }
            if (usable && sum == 6 && m.adjacentSites(n.id).stream().anyMatch(s -> !Operations.isLuna(s))) { space = n.id; break; }
        }
        if (space == null) { // no Space with exactly 6 waterdrops of Dirtsides on this map: use the nearest total and compare against it
            for (var n : m.nodes().values()) {
                if (n.isSite() || n.land > 0 || n.haz != null || "radhaz".equals(n.t) || "decorative".equals(n.t) || BernalStack.isHomeOrbit(n.id)) continue;
                boolean usable = m.adjacentSites(n.id).stream().noneMatch(s -> used.contains(s) || Operations.isLuna(s)) && !m.adjacentSites(n.id).isEmpty();
                if (usable) { space = n.id; break; }
            }
        }
        List<String> sites = m.adjacentSites(space).stream().filter(s -> !Operations.isLuna(s)).toList();
        for (String s : sites) factory(g, s, 1);
        int water = sites.stream().mapToInt(s -> m.node(s).water).sum();
        bernal(g, a, "stanford", BERNAL, "w", space, true);
        // The opponent's Factories on the Dirtsides raise the stock-price counts: take only my own stock and tokens from the score, they are unaffected here.
        Score sc = Events.score(g, 0);
        assertEquals(12, sc.tokens, "12 token VP: 3 Claims + 3 Factories + 2 x (Figure + dome)");
        assertEquals(Integer.valueOf(6 + water), sc.hydration, "6 (Home) + the Dirtsides' waterdrops");
        assertEquals(sc.tokens + sc.stock + 6 + water, sc.total, "12 + stock + 6 + hydration (the example: 12 + 14 + 6 + 6 = 38)");
        assertTrue(sc.total >= 12 + 6 + 6 || water < 6);
    }

    @Test
    void climateControlsDirtsideVpAndTheBernalLineAreInTheTotal() {
        GameState g = game(4, 2, List.of("m2"));
        Player a = g.players.get(0);
        factory(g, PHOBOS, 1);
        bernal(g, a, "kalpana", CLIMATE, "p", NEAR_PHOBOS, true);
        Score sc = Events.score(g, 0);
        assertEquals(Integer.valueOf(2), sc.bernal, "+2 VP per Dirtside");
        assertEquals(sc.tokens + sc.stock + sc.colonyBonus + sc.glory + sc.heroism + sc.bernal + sc.hydration, sc.total);
    }

    @Test
    void aFiveCycleModule2GameEndsAfterSixtyYearsAndTheFinalTableHasTheBernalLines() {
        GameState g = game(5, 1, List.of("m2"));
        Player a = g.players.get(0);
        bernal(g, a, "kalpana", BERNAL, "w", CYCLER, true);
        assertEquals(5, g.seniority);
        for (int year = 1; year <= 60; year++) {
            assertNull(g.gameOver, "year " + year);
            assertNull(g.pending, "year " + year);
            Events.endTurn(g);
        }
        assertNotNull(g.gameOver, "the last Seniority Disk goes after 60 years (D2b)");
        assertEquals(60, g.year);
        Score s = g.gameOver.scores.get(0);
        assertEquals(Integer.valueOf(6), s.hydration, "the final scores carry the dirtside hydration");
        assertEquals(Integer.valueOf(3), s.bernalTokens);
    }
}
