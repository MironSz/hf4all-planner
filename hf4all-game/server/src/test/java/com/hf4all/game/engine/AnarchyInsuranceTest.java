package com.hf4all.game.engine;

import com.google.gson.JsonParser;
import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Pending;
import com.hf4all.game.model.Player;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Module 0 part 4: the Anarchy Purge Roll and Mishap Insurance in the pad explosion (K2c, K2e, O4, O5g). */
class AnarchyInsuranceTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    /** Players A (white, honor), B (yellow, unity), C (purple, authority); A is the 1st Player and current, the assembly is empty, the cube is in season blue. */
    private static GameState game(String... modules) {
        GameState g = StateOps.newGame(5, 4, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0), new StateOps.PlayerConfig("C", "CP", 0)),
                modules.length == 0 ? null : List.of(modules));
        g.current = 0;
        g.firstPlayer = 0;
        g.cyclePos = 0;
        if (g.assembly != null) for (String id : Politics.ids()) Arrays.fill(g.assembly.delegates.get(id), 0);
        return g;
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

    private static void rpc(GameState g, String name, String json) { Rpc.call(g, name, JsonParser.parseString(json).getAsJsonArray()); }

    private static void add(GameState g, int pi, String id, int n) { for (int i = 0; i < n; i++) Politics.addDelegate(g, pi, id); }

    /** A White-Side card in the player's LEO stack; returns its Mass. */
    private static int leoCard(GameState g, int pi, String id) {
        CardInst c = CardInst.patent(id, "w", Operations.newUid(g));
        g.players.get(pi).stacks.leo.cards.add(c);
        return Cards.massOf(c);
    }

    private static boolean logged(GameState g, String text) { return g.log.stream().anyMatch(l -> l.text.contains(text)); }

    /* ---------------------------------------------------------------------------------------------- Purge Roll */

    @Test
    void thePurgeRollDiscardsOneDelegateOfEachPlayerInTheIdeologyOfThatNumber() {
        GameState g = game("m0");
        g.assembly.law = "centrist";
        add(g, 0, "honor", 2);
        add(g, 1, "honor", 1);
        add(g, 2, "unity", 2);
        rig(g, 5, 2);   // Event Roll 5 in season blue: Anarchy; Purge Roll 2 = honor
        Events.eventRoll(g);
        assertTrue(g.anarchy);
        assertEquals(2, g.rolls.size(), "the Event Roll and the Purge Roll");
        assertEquals(1, Politics.count(g, "honor", 0), "one of two");
        assertEquals(0, Politics.count(g, "honor", 1));
        assertEquals(2, Politics.count(g, "unity", 2), "other Ideologies are untouched");
        assertTrue(logged(g, "Purge Roll 2"));
        assertTrue(g.lastEvent.text.contains("Purge Roll 2") && g.lastEvent.text.contains("honor".substring(0, 1).toUpperCase() + "onor"), g.lastEvent.text);
        // the tally after it: unity 2 leads, the star moves although Anarchy keeps its Law inactive
        assertEquals("unity", g.assembly.law);
        assertFalse(Politics.lawInForce(g, 0, "unity"));
    }

    @Test
    void everyPurgeNumberHitsItsIdeologyAndCentristIsNeverHit() {
        List<String> ring = List.of("freedom", "honor", "unity", "authority", "equality", "individuality");
        for (int die = 1; die <= 6; die++) {
            GameState g = game("m0");
            for (String id : Politics.ids()) add(g, 0, id, 1);
            rig(g, 6, die);
            Events.eventRoll(g);
            for (int i = 0; i < 6; i++) assertEquals(i + 1 == die ? 0 : 1, Politics.count(g, ring.get(i), 0), "die " + die + " " + ring.get(i));
            assertEquals(1, Politics.count(g, "centrist", 0));
        }
    }

    @Test
    void thePurgeTiesAreChosenByTheFirstPlayerAndGamesWithoutModule0RollNoExtraDie() {
        GameState g = game("m0");
        g.firstPlayer = 1;
        g.current = 1;
        g.assembly.law = "centrist";
        add(g, 0, "freedom", 1);
        add(g, 1, "equality", 1);
        rig(g, 5, 4);   // Purge 4 = authority: nobody there; freedom and equality tie
        Events.eventRoll(g);
        assertEquals("politicsTally", g.pending.type);
        assertEquals(List.of(1), g.pending.queue, "the 1st Player decides an event's tally");
        // core / Module 1 / Module 2: the Anarchy event rolls only the Event Roll
        for (String[] mods : new String[][] {{}, {"m1"}, {"m2"}, {"m1", "m2"}}) {
            GameState c = game(mods);
            rig(c, 5);
            Events.eventRoll(c);
            assertTrue(c.anarchy);
            assertEquals(1, c.rolls.size(), String.join("+", mods));
            assertNull(c.assembly);
        }
    }

    /* ---------------------------------------------------------------------------------------------- Mishap Insurance */

    @Test
    void anInsuredFactionIsPaidTheMassOfTheLostCard() {
        GameState g = game("m0");
        g.assembly.law = "centrist";
        add(g, 1, "centrist", 1);
        int mass = leoCard(g, 0, "CT044");
        int massB = leoCard(g, 1, "CT045");
        int aquasA = g.players.get(0).aquas, aquasB = g.players.get(1).aquas;
        rig(g, 4);
        Events.eventRoll(g);
        assertNull(g.pending, "nobody to ask: B is insured, A has no delegate in centrist");
        assertEquals(aquasA, g.players.get(0).aquas, "no delegate in centrist: no insurance");
        assertEquals(aquasB + massB, g.players.get(1).aquas);
        assertEquals(1, g.players.get(0).stacks.leo.cards.size(), "only the Crew is left");
        assertTrue(logged(g, "Mishap Insurance for"));
        assertTrue(mass > 0 && massB > 0);
    }

    @Test
    void noInsuranceWhenTheLawIsNotInForceOrInAnarchyButTheUnGeneralAssemblyExtendsIt() {
        // star elsewhere: B is not insured and is asked
        GameState g = game("m0");
        g.assembly.law = "honor";
        add(g, 1, "centrist", 1);
        leoCard(g, 1, "CT045");
        rig(g, 4);
        Events.eventRoll(g);
        assertEquals("politicsInsure", g.pending.type);
        // Anarchy: the star in centrist is no Law in force either
        GameState a = game("m0");
        a.assembly.law = "centrist";
        a.anarchy = true;
        add(a, 1, "centrist", 1);
        leoCard(a, 1, "CT045");
        rig(a, 4);
        Events.eventRoll(a);
        assertEquals("politicsInsure", a.pending.type);
        // UN General Assembly with 2+ delegates in centrist: insured, and lobbying is banned
        GameState u = game("m0");
        u.assembly.law = "unity";
        add(u, 1, "centrist", 2);
        add(u, 2, "centrist", 1);
        int mass = leoCard(u, 1, "CT045");
        leoCard(u, 2, "CT046");
        int aq1 = u.players.get(1).aquas, aq2 = u.players.get(2).aquas;
        rig(u, 4);
        Events.eventRoll(u);
        assertNull(u.pending);
        assertEquals(aq1 + mass, u.players.get(1).aquas);
        assertEquals(aq2, u.players.get(2).aquas, "C has one delegate in centrist: the UN rule needs 2, and no lobbying is allowed");
    }

    @Test
    void lobbyingTheInsuranceOutOfTurnPaysAnAquaAndADelegateAndInsures() {
        GameState g = game("m0");
        g.assembly.law = "honor";
        add(g, 1, "centrist", 1);
        add(g, 2, "centrist", 1);
        add(g, 0, "honor", 1);
        int massB = leoCard(g, 1, "CT045");
        int massC = leoCard(g, 2, "CT046");
        int aqB = g.players.get(1).aquas, aqC = g.players.get(2).aquas;
        rig(g, 4);
        Events.eventRoll(g);
        assertEquals("politicsInsure", g.pending.type);
        assertEquals(List.of(1, 2), g.pending.queue, "player order from the 1st Player");
        assertEquals(2, g.assembly.pad.size(), "the cards are known but not lost yet");
        assertEquals(2, g.players.get(1).stacks.leo.cards.size());
    }

    @Test
    void theInsuranceFlowAcceptDeclineNoDelegateNoAqua() {
        GameState g = game("m0");
        g.assembly.law = "honor";
        add(g, 0, "honor", 1);
        add(g, 1, "centrist", 1);
        add(g, 2, "centrist", 1);
        int massB = leoCard(g, 1, "CT045");
        int massC = leoCard(g, 2, "CT046");
        int aqB = g.players.get(1).aquas, aqC = g.players.get(2).aquas;
        rig(g, 4);
        Events.eventRoll(g);
        assertEquals(List.of(1, 2), g.pending.queue);
        rpc(g, "politics.resolveInsurance", "[true]");   // B lobbies
        assertEquals(List.of(2), g.pending.queue);
        assertEquals(0, Politics.count(g, "centrist", 1), "the delegate is gone");
        assertEquals(aqB - 1, g.players.get(1).aquas);
        rpc(g, "politics.resolveInsurance", "[false]");   // C declines
        assertEquals("politicsTally", g.pending.type, "the event is finished: the cards are lost, and B's discarded delegate is tallied (honor ties centrist)");
        assertEquals(List.of("honor", "centrist"), g.pending.stacks);
        rpc(g, "politics.resolveTally", "[\"honor\"]");
        assertNull(g.pending);
        assertEquals(aqB - 1 + massB, g.players.get(1).aquas, "insured by the lobby although the delegate is gone");
        assertEquals(aqC, g.players.get(2).aquas);
        assertEquals(1, g.players.get(1).stacks.leo.cards.size());
        assertEquals(1, g.players.get(2).stacks.leo.cards.size());
        assertNull(g.assembly.pad);
        assertTrue(logged(g, "lobbies Mishap Insurance"));
        // a tally followed B's discard: honor 1 leads
        assertEquals("honor", g.assembly.law);

        // nobody with a delegate or an Aqua is asked
        GameState h = game("m0");
        h.assembly.law = "honor";
        add(h, 0, "honor", 1);
        add(h, 2, "centrist", 1);
        h.players.get(2).aquas = 0;
        leoCard(h, 1, "CT045");
        leoCard(h, 2, "CT046");
        rig(h, 4);
        Events.eventRoll(h);
        assertNull(h.pending, "B has no delegate in centrist, C cannot pay");
        assertEquals(1, h.players.get(1).stacks.leo.cards.size());
        // only a player who loses a card is asked
        GameState k = game("m0");
        k.assembly.law = "honor";
        add(k, 1, "centrist", 1);
        rig(k, 4);
        Events.eventRoll(k);
        assertNull(k.pending);
    }

    @Test
    void theInsuranceDecisionComesAfterATiedCardChoiceAndBeforeTheLoss() {
        GameState g = game("m0");
        g.assembly.law = "honor";
        add(g, 1, "centrist", 1);
        add(g, 0, "centrist", 1);
        // A: two equally heavy cards = a tie A resolves; B: a single card
        leoCard(g, 0, "CT044");
        leoCard(g, 0, "CT044");
        leoCard(g, 1, "CT045");
        rig(g, 4);
        Events.eventRoll(g);
        assertEquals("padExplosion", g.pending.type);
        assertEquals(List.of(0), g.pending.queue);
        assertEquals(3, g.players.get(0).stacks.leo.cards.size(), "nothing is decommissioned yet");
        String ref = g.pending.cards.get(0);
        rpc(g, "events.resolvePadExplosion", "[\"" + ref + "\"]");
        assertEquals("politicsInsure", g.pending.type);
        assertEquals(List.of(0, 1), g.pending.queue);
        assertEquals(2, g.assembly.pad.size());
        rpc(g, "politics.resolveInsurance", "[false]");
        rpc(g, "politics.resolveInsurance", "[true]");
        assertNull(g.pending);
        assertEquals(2, g.players.get(0).stacks.leo.cards.size());
        assertEquals(1, g.players.get(1).stacks.leo.cards.size());
    }

    @Test
    void aRepresentationPendingFromTheTurnStartDoesNotBlockOrGetLostByTheEvent() {
        GameState g = game("m0");
        g.assembly.law = "honor";
        add(g, 1, "centrist", 1);
        leoCard(g, 1, "CT045");
        g.pending = Pending.politicsRepresent(0, "honor");   // e.g. an exomigration at the start of the 1st Player's Turn
        rig(g, 4);
        Events.eventRoll(g);
        assertEquals("politicsInsure", g.pending.type, "the event's decision comes first");
        assertEquals(1, g.assembly.queue.size());
        assertEquals("politicsRepresent", g.assembly.queue.get(0).type, "the Representation waits, it is not lost");
        rpc(g, "politics.resolveInsurance", "[false]");
        assertEquals("politicsRepresent", g.pending.type, "promoted once the event's decisions are answered");
    }

    @Test
    void aTallyDueWhileAnotherDecisionIsPendingWaitsAndThenRuns() {
        GameState g = game("m0");
        g.assembly.law = "centrist";
        add(g, 0, "freedom", 1);
        add(g, 1, "equality", 1);
        g.pending = Pending.politicsRepresent(0, "honor");
        Politics.tally(g, 0, false);
        assertEquals("politicsRepresent", g.pending.type);
        assertEquals("politicsRetally", g.assembly.queue.get(0).type);
        rpc(g, "politics.resolveRepresentation", "[false, null]");   // the command ends: the queued tally runs on today's delegates
        assertEquals("politicsTally", g.pending.type);
        assertEquals(List.of("freedom", "equality"), g.pending.stacks);
    }
}
