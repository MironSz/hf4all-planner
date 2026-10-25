package com.hf4all.game.engine;

import com.google.gson.JsonParser;
import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.api.ViewModel;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Pending;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Score;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Module 0 scripted games through {@code Rpc.call}: Fundraise (elect, move, a tied tally), Lobby, Representation on a Colony, Martial Law, the Anarchy
 * Purge, years with the legacy disks and the baton pass, the final vote and the final scores with the politics VP - alone and with Modules 1 and 2.
 */
class Module0IntegrationTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState game(int cycles, String... modules) {
        return StateOps.newGame(5, cycles, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0), new StateOps.PlayerConfig("C", "CP", 0)), List.of(modules));
    }

    private static Object rpc(GameState g, String name, String json) { return Rpc.call(g, name, JsonParser.parseString(json).getAsJsonArray()); }

    private static String q(String s) { return "[\"" + s + "\"]"; }

    private static Player cur(GameState g) { return g.players.get(g.current); }

    /** Answers the open decision the simplest way (first option, decline). */
    private static void answer(GameState g) {
        Pending pd = g.pending;
        switch (pd.type) {
            case "politicsTally" -> rpc(g, "politics.resolveTally", q(pd.stacks.get(0)));
            case "politicsRepresent" -> rpc(g, "politics.resolveRepresentation", "[false, null]");
            case "politicsMartial" -> rpc(g, "politics.resolveMartial", "[null]");
            case "politicsInsure" -> rpc(g, "politics.resolveInsurance", "[false]");
            case "politicsLegacy" -> rpc(g, "politics.resolveLegacy", q(pd.stacks.get(0)));
            case "politicsBaton" -> rpc(g, "politics.resolveBaton", "[" + pd.stacks.get(0) + "]");
            case "politicsCubeSwap" -> rpc(g, "politics.resolveCubeSwap", q(pd.stacks.get(0)));
            case "budgetCuts" -> rpc(g, "events.resolveBudgetCut", "[0]");
            case "glitchEvent" -> rpc(g, "events.resolveGlitch", q(pd.stacks.get(0)));
            case "padExplosion" -> rpc(g, "events.resolvePadExplosion", q(pd.cards.get(0)));
            default -> throw new AssertionError("unexpected pending " + pd.type);
        }
    }

    private static void settle(GameState g) {
        for (int guard = 0; g.pending != null && guard < 60; guard++) answer(g);
        assertNull(g.pending);
    }

    private static void endTurn(GameState g) {
        rpc(g, "events.endTurn", "[]");
        settle(g);
    }

    private static void rig(GameState g, int... d6) {
        GameState t = new GameState();
        for (long r = 1; r < 50_000_000L; r++) {
            t.rng = r;
            boolean ok = true;
            for (int v : d6) if (1 + Dice.nextInt(t, 6) != v) { ok = false; break; }
            if (ok) { g.rng = r; return; }
        }
        throw new IllegalStateException("No RNG state rolls that.");
    }

    private static String site(String spec) {
        for (var n : GameData.get().map.nodes().values()) if (n.isSite() && spec.equals(n.spec) && n.syn == null && !n.z.equals("neptune")) return n.id;
        throw new IllegalStateException(spec);
    }

    /** The politics VP of the final Active Law, recomputed from the state for the laws that need no map lookup (null = skip). */
    private static Integer expectedPolitics(GameState g, int pi, Score s) {
        if (g.anarchy) return 0;
        return switch (g.assembly.law) {
            case "honor" -> Politics.gloryChits(g, pi);
            case "unity" -> Politics.withDelegate(g, pi).size();
            case "authority" -> s.claims;
            case "freedom" -> s.factories + (s.mobile == null ? 0 : s.mobile);
            case "centrist" -> 0;
            default -> null;
        };
    }

    private static void checkFinalScores(GameState g) {
        assertNotNull(g.gameOver);
        for (int i = 0; i < g.players.size(); i++) {
            Score s = g.gameOver.scores.get(i);
            assertEquals(Politics.delegates(g, i), s.delegates, "delegates are token VP");
            assertTrue(s.tokens >= s.delegates);
            Integer exp = expectedPolitics(g, i, s);
            if (exp != null) assertEquals(exp, s.politics, "politics VP of " + g.assembly.law + (g.anarchy ? " (Anarchy)" : ""));
            assertEquals(g.anarchy ? null : g.assembly.law, s.politicsLaw);
            int sum = s.tokens + s.stock + s.colonyBonus + s.glory + s.heroism + (s.bernal == null ? 0 : s.bernal) + (s.hydration == null ? 0 : s.hydration) + s.politics;
            assertEquals(sum, s.total, "the total adds the politics VP");
        }
    }

    @Test
    void aScriptedGameFromFundraiseToTheFinalVote() {
        GameState g = game(2, "m0");   // 2 cycles = 24 years, two Seniority Disks
        assertEquals("centrist", g.assembly.law);
        assertTrue(ViewModel.of(g).ops.containsKey("fundraise"));
        // Turn 1: a Fundraise electing into the faction Ideology; the first tally ties two Ideologies and the player chooses
        int first = g.current;
        String own = Politics.factionIdeology(cur(g));
        int aquas = cur(g).aquas;
        rpc(g, "ops.fundraise", "[\"" + own + "\", null, null]");
        assertEquals(aquas + 1, cur(g).aquas);
        assertEquals(2, Politics.count(g, own, first));
        assertEquals(own, g.assembly.law, "2 delegates against 1: the star moves at once");
        endTurn(g);
        // Turn 2: elect and move; then the Lobby of a Law that is not in force
        Player b = cur(g);
        String ownB = Politics.factionIdeology(b);
        String adj = GameData.get().rules.ideology(ownB).adj().get(0);
        rpc(g, "ops.fundraise", "[\"" + ownB + "\", \"" + ownB + "\", \"" + adj + "\"]");
        settle(g);
        assertEquals(1, Politics.count(g, adj, b.idx), "the elected delegate moved on");
        var pol = ViewModel.of(g).politics;
        if (pol.lobbyBlock() == null) {
            String target = pol.lobbyable().get(0);
            int before = b.aquas;
            rpc(g, "politics.lobby", q(target));
            assertEquals(before - 1, b.aquas);
            assertTrue(Politics.lawInForce(g, b.idx, target));
            settle(g);
        }
        endTurn(g);
        // Turn 3: Representation on a Colony built by the Crew
        Player c = cur(g);
        String site = site("S");
        Site s = StateOps.site(g, site);
        s.claim = c.idx;
        s.factory = true;
        Stack out = Stack.at(site);
        out.cards.add(c.stacks.leo.cards.remove(0));
        c.stacks.out1 = out;
        int delegates = Politics.delegates(g, c.idx);
        rpc(g, "actions.buildColony", "[]");
        assertEquals("politicsRepresent", g.pending.type);
        rpc(g, "politics.resolveRepresentation", "[true, null]");
        assertEquals(delegates + 1, Politics.delegates(g, c.idx));
        settle(g);
        // Martial Law: in force, the Fundraiser may discard an opponent's delegate
        g.assembly.law = "authority";
        g.turn.op = null;
        int opp = (c.idx + 1) % 3;
        if (Politics.delegates(g, opp) > 0) {
            int oppBefore = Politics.delegates(g, opp);
            rpc(g, "ops.fundraise", "[null, null, null]");
            if (g.pending != null && g.pending.type.equals("politicsTally")) rpc(g, "politics.resolveTally", q(g.pending.stacks.contains("authority") ? "authority" : g.pending.stacks.get(0)));
            if (g.pending != null && g.pending.type.equals("politicsMartial")) {
                String ref = g.pending.stacks.get(0);
                rpc(g, "politics.resolveMartial", q(ref));
                assertTrue(g.log.stream().anyMatch(l -> l.text.contains("(Martial Law)")));
            }
            settle(g);
            assertTrue(Politics.delegates(g, opp) <= oppBefore);
        }
        // an Anarchy event with its Purge Roll (rigged dice: Event Roll 6 in season blue, Purge 2)
        g.cyclePos = 0;
        rig(g, 6, 2);
        int rolls = g.rolls.size();
        Events.eventRoll(g);
        settle(g);
        assertTrue(g.anarchy);
        assertEquals(rolls + 2, g.rolls.size());
        // years: every threshold places a legacy disk, the first passes the Baton, the second is the final vote
        int guard = 0;
        while (g.gameOver == null && guard++ < 400) {
            rpc(g, "events.endTurn", "[]");
            while (g.pending != null) {
                answer(g);
            }
        }
        assertNotNull(g.gameOver, "the final vote ended the game");
        assertEquals(2, g.assembly.legacy.values().stream().mapToInt(Integer::intValue).sum(), "both disks are legacy");
        assertEquals(0, g.seniority);
        checkFinalScores(g);
    }

    @Test
    void theFinalVoteScoresPoliticsVpByTheFinalLawAndNotInAnarchy() {
        for (String law : List.of("freedom", "honor", "unity", "authority", "equality", "individuality", "centrist")) {
            for (boolean anarchy : new boolean[] {false, true}) {
                GameState g = game(1, "m0");
                for (String id : Politics.ids()) Arrays.fill(g.assembly.delegates.get(id), 0);
                g.assembly.law = law;
                Politics.addDelegate(g, 0, "honor");
                Politics.addDelegate(g, 0, "unity");
                Politics.addDelegate(g, 1, "unity");
                g.assembly.legacy.put(law, 5);   // keeps the Active Law where it is in the final vote
                g.anarchy = anarchy;
                String s1 = site("S"), s2 = site("M");
                for (String id : new String[] {s1, s2}) { Site st = StateOps.site(g, id); st.claim = 0; st.factory = true; }
                StateOps.site(g, s1).colony = true;
                g.cyclePos = 11;
                g.current = (g.firstPlayer + 2) % 3;
                if (law.equals("centrist")) g.assembly.legacy.put("centrist", 0);
                rpc(g, "events.endTurn", "[]");
                if (g.pending != null && g.pending.type.equals("politicsLegacy")) rpc(g, "politics.resolveLegacy", q(law.equals("centrist") ? "freedom" : law));
                settle(g);
                assertNotNull(g.gameOver, law + " " + anarchy);
                Score s = g.gameOver.scores.get(0);
                assertEquals(2, s.delegates);
                int expected = anarchy ? 0 : switch (g.assembly.law) {
                    case "freedom" -> 2;
                    case "unity" -> 2;
                    case "authority" -> 2;
                    case "equality" -> 1;
                    default -> 0;
                };
                if (!law.equals("centrist") && !law.equals("honor") && !law.equals("individuality")) assertEquals(expected, s.politics, law + " " + anarchy);
                assertEquals(anarchy, s.politicsLaw == null);
            }
        }
    }

    @Test
    void theDiplomaticBernalAddsAVpPerDelegateWithModule0Only() {
        GameState g = game(4, "m0", "m2");
        Player p = g.players.get(0);
        Stack s = Stack.at("91");   // the cycler: a Home Orbit
        CardInst bernal = CardInst.patent("M2B174", "w", Operations.newUid(g));
        s.cards.add(bernal);
        s.anchored = Operations.newUid(g);
        p.stacks.kalpana = s;
        Politics.addDelegate(g, 0, Politics.factionIdeology(p));
        Politics.addDelegate(g, 0, "centrist");
        int base = Events.score(g, 0).total;
        assertEquals(2, BernalAbilities.bonusVp(g, p), "HOME: the delegates in the faction Ideology (2 of 3)");
        bernal.side = "p";
        assertEquals(3, BernalAbilities.bonusVp(g, p), "Purple-Side: every delegate in the Assembly");
        assertEquals(3, Events.score(g, 0).bernal);
        assertTrue(Events.score(g, 0).total > base);
        GameState n = game(4, "m2");
        n.players.get(0).stacks.kalpana = s;
        assertEquals(0, BernalAbilities.bonusVp(n, n.players.get(0)), "without Module 0 it does nothing");
    }

    @Test
    void aGameWithAllThreeModulesRunsToTheFinalVote() {
        GameState g = game(1, "m0", "m1", "m2");
        int first = g.current;
        rpc(g, "ops.fundraise", "[null, null, null]");
        settle(g);
        endTurn(g);
        assertNotEquals(first, g.current);
        int guard = 0;
        while (g.gameOver == null && guard++ < 300) endTurn(g);
        assertNotNull(g.gameOver);
        checkFinalScores(g);
        assertFalse(g.log.isEmpty());
    }

    private static void assertNotEquals(int a, int b) { assertFalse(a == b); }
}
