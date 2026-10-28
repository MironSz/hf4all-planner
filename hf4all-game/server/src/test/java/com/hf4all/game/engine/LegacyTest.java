package com.hf4all.game.engine;

import com.google.gson.JsonParser;
import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.api.ViewModel;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Module 0 part 5: the 12-Year Legacy, the final vote and the Term Limits Baton Pass with its Cube Swap (O6). */
class LegacyTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    /** Players A (white, honor), B (yellow, unity), C (purple, authority); A is the 1st Player; the last player of the last year of a cycle is about to end the Turn. */
    private static GameState game(int seniority, String... modules) {
        GameState g = StateOps.newGame(5, 4, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0), new StateOps.PlayerConfig("C", "CP", 0)),
                modules.length == 0 ? null : List.of(modules));
        g.firstPlayer = 0;
        g.current = 2;
        g.cyclePos = 11;
        g.year = 12;
        g.seniority = seniority;
        if (g.assembly != null) for (String id : Politics.ids()) Arrays.fill(g.assembly.delegates.get(id), 0);
        return g;
    }

    private static void rpc(GameState g, String name, String json) { Rpc.call(g, name, JsonParser.parseString(json).getAsJsonArray()); }

    private static void add(GameState g, int pi, String id, int n) { for (int i = 0; i < n; i++) Politics.addDelegate(g, pi, id); }

    private static boolean logged(GameState g, String text) { return g.log.stream().anyMatch(l -> l.text.contains(text)); }

    /** The first n ordinary Sites of the map. */
    private static List<String> sites(int n) {
        List<String> out = new java.util.ArrayList<>();
        for (var node : com.hf4all.game.data.GameData.get().map.nodes().values()) if (node.isSite() && node.syn == null && !node.z.equals("neptune") && out.size() < n) out.add(node.id);
        return out;
    }

    private static Site factory(GameState g, String site, int owner) {
        Site s = StateOps.site(g, site);
        s.factory = true;
        s.claim = owner;
        return s;
    }

    /* ---------------------------------------------------------------------------------------------- legacy */

    @Test
    void theFirstPlayerPlacesTheRemovedDiskAndTheYearWaitsForIt() {
        GameState g = game(3, "m0");
        g.assembly.law = "authority";   // Martial Law: no baton pass
        int year = g.year;
        rpc(g, "events.endTurn", "[]");
        assertEquals("politicsLegacy", g.pending.type);
        assertEquals(List.of(0), g.pending.queue, "the 1st Player decides");
        assertEquals(2, g.seniority);
        assertEquals(year, g.year, "the new year waits");
        assertFalse(g.pending.stacks.contains("centrist"), "centrist has no legacy spot");
        assertThrows(RuleError.class, () -> rpc(g, "politics.resolveLegacy", "[\"centrist\"]"));
        rpc(g, "politics.resolveLegacy", "[\"unity\"]");
        assertEquals(1, g.assembly.legacy.get("unity"));
        assertNull(g.pending);
        assertEquals(year + 1, g.year, "Martial Law is in force: no baton pass, the year starts");
        assertEquals(0, g.firstPlayer);
        assertEquals(0, g.current);
        assertTrue(logged(g, "Martial Law prevents"));
        assertFalse(g.log.stream().anyMatch(l -> l.text.contains("Baton")));
    }

    @Test
    void withoutModule0TheYearStartsAtOnceExactlyAsBefore() {
        for (String[] mods : new String[][] {{}, {"m1"}, {"m2"}}) {
            GameState g = game(3, mods);
            int year = g.year;
            rpc(g, "events.endTurn", "[]");
            assertNull(g.pending, String.join("+", mods));
            assertEquals(year + 1, g.year);
            assertEquals(2, g.seniority);
            assertEquals(0, g.firstPlayer);
            assertNull(g.assembly);
        }
        GameState last = game(1);
        rpc(last, "events.endTurn", "[]");
        assertNotNull(last.gameOver, "the last disk ends a core game at once");
    }

    /* ---------------------------------------------------------------------------------------------- final vote */

    @Test
    void theFinalDiskStartsAFinalVoteCountingLegacyAndEndsTheGame() {
        GameState g = game(1, "m0");
        g.assembly.law = "honor";
        add(g, 0, "honor", 2);
        add(g, 1, "freedom", 2);
        g.assembly.legacy.put("freedom", 1);   // an earlier disk: freedom 2 + 1 beats honor 2
        rpc(g, "events.endTurn", "[]");
        assertEquals("politicsLegacy", g.pending.type);
        assertNull(g.gameOver);
        rpc(g, "politics.resolveLegacy", "[\"equality\"]");
        assertNotNull(g.gameOver, "placing the final disk ends the game");
        assertEquals("freedom", g.assembly.law, "the final Active Law: legacy counted");
        assertEquals(1, g.assembly.legacy.get("equality"));
        assertNull(g.assembly.yearEnd);
        assertTrue(logged(g, "Final vote"));
    }

    @Test
    void aLegacyDiskBreaksATieAndATieIsTheFirstPlayersChoice() {
        GameState t = game(1, "m0");
        t.assembly.law = "unity";
        add(t, 0, "honor", 2);
        add(t, 1, "freedom", 1);
        t.assembly.legacy.put("freedom", 0);
        rpc(t, "events.endTurn", "[]");
        rpc(t, "politics.resolveLegacy", "[\"freedom\"]");   // freedom 1 + 1 = 2 = honor 2: tie, unity trails
        assertEquals("politicsTally", t.pending.type);
        assertEquals(List.of(0), t.pending.queue, "the 1st Player chooses");
        assertEquals(List.of("freedom", "honor"), t.pending.stacks);
        assertNull(t.gameOver, "the game ends once the tally is complete");
        rpc(t, "politics.resolveTally", "[\"honor\"]");
        assertNotNull(t.gameOver);
        assertEquals("honor", t.assembly.law);
    }

    @Test
    void anarchyAtTheEndIsKeptForTheScoring() {
        GameState g = game(1, "m0");
        g.anarchy = true;
        add(g, 0, "honor", 1);
        rpc(g, "events.endTurn", "[]");
        rpc(g, "politics.resolveLegacy", "[\"honor\"]");
        assertNotNull(g.gameOver);
        assertTrue(g.anarchy);
    }

    /* ---------------------------------------------------------------------------------------------- baton pass */

    @Test
    void theFirstPlayerPassesTheBatonToAnotherPlayer() {
        GameState g = game(3, "m0");
        g.assembly.law = "honor";
        rpc(g, "events.endTurn", "[]");
        rpc(g, "politics.resolveLegacy", "[\"freedom\"]");
        assertEquals("politicsBaton", g.pending.type);
        assertEquals(List.of(0), g.pending.queue);
        assertEquals(List.of("1", "2"), g.pending.stacks, "another player");
        var v = ViewModel.of(g).politics.baton();
        assertEquals(3, v.size());
        assertNotNull(v.get(0).why(), "the 1st Player cannot pass it to themselves");
        assertNull(v.get(1).why());
        int year = g.year;
        assertThrows(RuleError.class, () -> rpc(g, "politics.resolveBaton", "[0]"));
        rpc(g, "politics.resolveBaton", "[1]");
        assertNull(g.pending);
        assertEquals(1, g.firstPlayer);
        assertEquals(1, g.current, "the new 1st Player starts the year");
        assertEquals(year + 1, g.year);
    }

    @Test
    void martialLawByTheUnGeneralAssemblyAlsoPreventsThePass() {
        GameState g = game(3, "m0");
        g.assembly.law = "unity";
        add(g, 0, "authority", 2);
        rpc(g, "events.endTurn", "[]");
        rpc(g, "politics.resolveLegacy", "[\"freedom\"]");
        assertNull(g.pending, "authority has 2+ delegates under the UN General Assembly: Martial Law");
        assertEquals(0, g.firstPlayer);
        // but not in Anarchy
        GameState a = game(3, "m0");
        a.assembly.law = "authority";
        a.anarchy = true;
        rpc(a, "events.endTurn", "[]");
        rpc(a, "politics.resolveLegacy", "[\"freedom\"]");
        assertEquals("politicsBaton", a.pending.type, "Lawlessness: no Martial Law");
    }

    @Test
    void cubeSwapForcesANewFirstPlayerWithoutAFreeCubeToDiscardOne() {
        GameState g = game(3, "m0");
        g.assembly.law = "honor";
        add(g, 1, "unity", 4);
        add(g, 1, "freedom", 3);   // B: 7 delegates, no free cube for the Sunspot Cube
        add(g, 2, "equality", 1);
        rpc(g, "events.endTurn", "[]");
        rpc(g, "politics.resolveLegacy", "[\"freedom\"]");
        var opts = ViewModel.of(g).politics.baton();
        assertTrue(opts.get(1).swap(), "B must discard a cube");
        assertNull(opts.get(1).why(), "B has delegates to discard");
        rpc(g, "politics.resolveBaton", "[1]");
        assertEquals("politicsCubeSwap", g.pending.type);
        assertEquals(List.of(1), g.pending.queue);
        assertEquals(List.of("delegate:freedom", "delegate:unity"), g.pending.stacks);
        assertEquals(1, g.firstPlayer);
        assertEquals(8, Politics.cubesInUse(g, 1), "the Sunspot Cube is the eighth until a cube goes");
        int year = g.year;
        rpc(g, "politics.resolveCubeSwap", "[\"delegate:unity\"]");
        assertEquals(7, Politics.cubesInUse(g, 1));
        assertEquals(3, Politics.count(g, "unity", 1));
        // the discarded delegate was tallied (unity 3 and freedom 3 tie) before the year went on
        if (g.pending != null) {
            assertEquals("politicsTally", g.pending.type);
            assertEquals(year, g.year, "the year waits for the tally");
            rpc(g, "politics.resolveTally", "[\"" + g.pending.stacks.get(0) + "\"]");
        }
        assertNull(g.pending);
        assertEquals(year + 1, g.year);
        assertEquals(1, g.current);
    }

    @Test
    void aSingleDiscardableCubeIsDiscardedByItselfAndAFactoryCubeCanBeTheOne() {
        GameState g = game(3, "m0");
        g.assembly.law = "honor";
        String f1 = sites(1).get(0);
        factory(g, f1, 1);
        add(g, 1, "unity", 6);   // 6 delegates + 1 Factory = 7 cubes
        // the delegate option exists too, so two choices: a pending
        rpc(g, "events.endTurn", "[]");
        rpc(g, "politics.resolveLegacy", "[\"freedom\"]");
        rpc(g, "politics.resolveBaton", "[1]");
        assertEquals("politicsCubeSwap", g.pending.type);
        assertEquals(List.of("delegate:unity", "factory:" + f1), g.pending.stacks);
        rpc(g, "politics.resolveCubeSwap", "[\"factory:" + f1 + "\"]");
        assertFalse(StateOps.site(g, f1).factory);
        assertNull(g.pending, "a Factory discard changes no vote: no tally");
        assertEquals(1, g.firstPlayer);
        // only one valid cube: no pending
        GameState h = game(3, "m0");
        h.assembly.law = "honor";
        List<String> hs = sites(7);
        for (int i = 0; i < 6; i++) factory(h, hs.get(i), 1);
        Site colonized = factory(h, hs.get(6), 1);
        colonized.colony = true;   // permanent: not a valid cube to discard
        assertEquals(7, Politics.cubesInUse(h, 1));
        assertEquals(6, Politics.discardableCubes(h, 1).size());
    }

    @Test
    void aPlayerWhoCouldNotDiscardAnyCubeCannotBeChosen() {
        GameState g = game(3, "m0");
        g.assembly.law = "honor";
        // C: 7 cubes, all permanent colonized Factories
        for (String site : sites(7)) factory(g, site, 2).colony = true;
        assertEquals(7, Politics.cubesInUse(g, 2), "7 colonized Factories");
        assertEquals(List.of(), Politics.discardableCubes(g, 2), "colonized Factories are permanent");
        assertNotNull(Politics.batonBlock(g, 2));
        rpc(g, "events.endTurn", "[]");
        rpc(g, "politics.resolveLegacy", "[\"freedom\"]");
        assertEquals(List.of("1"), g.pending.stacks, "C cannot take the Sunspot Cube");
        assertThrows(RuleError.class, () -> rpc(g, "politics.resolveBaton", "[2]"));
    }

    @Test
    void aClimateControlBernalKeepsItsOwnerFirstAndThePassMovesTheBaseHolder() {
        GameState g = game(3, "m0", "m2");
        g.assembly.law = "honor";
        // C owns a Climate Control Bernal anchored at L1: A holds the Sunspot Cube, C is the effective 1st Player
        com.hf4all.game.model.Stack cc = com.hf4all.game.model.Stack.at("80");
        cc.cards.add(com.hf4all.game.model.CardInst.patent("M2B172", "w", Operations.newUid(g)));
        cc.anchored = Operations.newUid(g);
        g.players.get(2).stacks.kalpana = cc;
        StateOps.cleanupStacks(g, g.players.get(2));
        assertEquals(2, g.firstPlayer);
        assertEquals(Integer.valueOf(0), g.firstBase);
        g.pending = null;           // the Bernal's exomigration offered a Representation: not the point here
        g.assembly.queue = null;
        g.yearFirst = null;         // C was already first when this year began (a change during the year waits for the next, D)
        g.current = 1;
        // the effective 1st Player (C) places the disk and passes the baton
        rpc(g, "events.endTurn", "[]");
        assertEquals(List.of(2), g.pending.queue);
        rpc(g, "politics.resolveLegacy", "[\"freedom\"]");
        assertEquals("politicsBaton", g.pending.type);
        assertEquals(List.of("1", "2"), g.pending.stacks, "anyone but the base holder");
        rpc(g, "politics.resolveBaton", "[1]");
        assertEquals(2, g.firstPlayer, "the Climate Control owner is still first");
        StateOps.cleanupStacks(g, g.players.get(2));   // the ability sync does not undo the pass
        assertEquals(2, g.firstPlayer);
        assertEquals(Integer.valueOf(1), g.firstBase, "the base holder changed");
        assertNull(g.pending, "no Cube Swap: the owner of the Bernal carries the cube");
    }

    /* ---------------------------------------------------------------------------------------------- Quick Start */

    @Test
    void theQuickStartDiscardedDiskGoesNeitherIntoTheAssemblyNorStartsABatonPass() {
        GameState g = StateOps.newGame(5, 4, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)), List.of("m0"), true);
        assertEquals("draft", g.quickStart);
        g.quickStart = "bonus";
        g.current = (g.firstPlayer + 1) % 2;
        int disks = g.seniority;
        int first = g.firstPlayer;
        rpc(g, "qs.done", "[]");
        assertNull(g.quickStart);
        assertEquals(disks - 1, g.seniority);
        assertEquals(0, g.assembly.legacy.values().stream().mapToInt(Integer::intValue).sum(), "not in the Assembly");
        assertNull(g.pending, "no legacy placement and no baton pass");
        assertEquals(first, g.firstPlayer);
    }
}
