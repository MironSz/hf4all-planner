package com.hf4all.game.engine;

import com.google.gson.JsonParser;
import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.api.ViewModel;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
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

/** Module 0 part 2: Fundraise, Martial Law, the 7-cube limit, discarding delegates and Representation. */
class FundraiseTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    /** CW = white (honor), CY = yellow (unity); the current player is player g.current. */
    private static GameState game(String... modules) {
        return StateOps.newGame(5, 4, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)), List.of(modules));
    }

    private static Object rpc(GameState g, String name, String json) { return Rpc.call(g, name, JsonParser.parseString(json).getAsJsonArray()); }

    private static void clear(GameState g) { for (String id : Politics.ids()) Arrays.fill(g.assembly.delegates.get(id), 0); }

    private static void add(GameState g, int pi, String id, int n) { for (int i = 0; i < n; i++) Politics.addDelegate(g, pi, id); }

    private static Player cur(GameState g) { return g.players.get(g.current); }

    private static String siteWithSpec(String spec) {
        for (var n : GameData.get().map.nodes().values()) if (n.isSite() && spec.equals(n.spec) && n.syn == null) return n.id;
        throw new IllegalStateException(spec);
    }

    private static Site factory(GameState g, String site, int owner) {
        Site s = StateOps.site(g, site);
        s.factory = true;
        s.claim = owner;
        return s;
    }

    /** A game where the current player is player 0 with a delegate in honor only and the star in honor. */
    private static GameState quiet() {
        GameState g = game("m0");
        g.current = 0;
        clear(g);
        add(g, 0, "honor", 1);
        g.assembly.law = "honor";
        return g;
    }

    @Test
    void fundraiseGivesAnAquaElectsMovesAndTalliesOnce() {
        GameState g = quiet();
        g.assembly.law = "freedom";
        int aquas = cur(g).aquas;
        rpc(g, "ops.fundraise", "[\"honor\", \"honor\", \"unity\"]");
        assertEquals(aquas + 1, cur(g).aquas);
        assertEquals("fundraise", g.turn.op);
        assertEquals(1, Politics.count(g, "honor", 0));
        assertEquals(1, Politics.count(g, "unity", 0));
        assertEquals(List.of("honor", "unity"), g.pending.stacks, "one tally: honor and unity tie (the star is in freedom)");
    }

    @Test
    void theDirectivePaysPerGloryChitAnywhere() {
        GameState g = quiet();
        cur(g).glories.add(new Player.Glory("mars", 2));
        cur(g).glories.add(new Player.Glory("venus", 2));
        int aquas = cur(g).aquas;
        assertEquals(2, ViewModel.of(g).politics.fundraiseIncome());
        rpc(g, "ops.fundraise", "[null, null, null]");
        assertEquals(aquas + 2, cur(g).aquas);
        // elsewhere than in honor the income is always 1
        GameState h = quiet();
        h.assembly.law = "freedom";
        cur(h).glories.add(new Player.Glory("mars", 2));
        int a = cur(h).aquas;
        rpc(h, "ops.fundraise", "[null, null, null]");
        assertEquals(a + 1, cur(h).aquas);
        // and with no glory at all the Directive pays nothing
        GameState k = quiet();
        int b = cur(k).aquas;
        rpc(k, "ops.fundraise", "[null, null, null]");
        assertEquals(b, cur(k).aquas);
    }

    @Test
    void electingNeedsTheFactionIdeologyOrAPresentDelegateAndAFreeCube() {
        GameState g = quiet();
        // CW is white = honor; freedom is neither the faction Ideology nor holds a delegate of theirs
        assertThrows(RuleError.class, () -> rpc(g, "ops.fundraise", "[\"freedom\", null, null]"));
        assertNull(g.turn.op, "a refused Fundraise changes nothing");
        assertEquals(List.of("honor"), ViewModel.of(g).politics.electable());
        rpc(g, "politics.addDelegate", "[0, \"centrist\"]");
        assertEquals(List.of("honor", "centrist"), Politics.electable(g, 0));
        rpc(g, "ops.fundraise", "[\"centrist\", null, null]");
        assertEquals(2, Politics.count(g, "centrist", 0));
        // no cube left
        GameState h = quiet();
        h.firstPlayer = 1;
        add(h, 0, "honor", 6);
        assertEquals(7, Politics.cubesInUse(h, 0));
        assertThrows(RuleError.class, () -> rpc(h, "ops.fundraise", "[\"honor\", null, null]"));
        rpc(h, "ops.fundraise", "[null, null, null]");
    }

    @Test
    void theSunspotCubeCountsAsOneOfTheFirstPlayersSeven() {
        GameState g = quiet();
        g.firstPlayer = 0;
        add(g, 0, "honor", 5);
        assertEquals(7, Politics.cubesInUse(g, 0), "6 delegates + the Sunspot Cube");
        assertThrows(RuleError.class, () -> rpc(g, "ops.fundraise", "[\"honor\", null, null]"));
    }

    @Test
    void aDelegateMovesToAnAdjacentIdeologyIncludingTheOneJustElected() {
        GameState g = quiet();
        assertThrows(RuleError.class, () -> rpc(g, "ops.fundraise", "[null, \"honor\", \"authority\"]"), "honor and authority are not neighbours");
        assertThrows(RuleError.class, () -> rpc(g, "ops.fundraise", "[null, \"freedom\", \"honor\"]"), "no delegate in freedom");
        rpc(g, "ops.fundraise", "[\"honor\", \"honor\", \"unity\"]");
        assertEquals(1, Politics.count(g, "honor", 0));
        assertEquals(1, Politics.count(g, "unity", 0));
        // the elected delegate itself may move on
        GameState h = quiet();
        clear(h);
        h.assembly.law = "centrist";
        add(h, 0, "centrist", 1);
        rpc(h, "ops.fundraise", "[\"centrist\", \"centrist\", \"freedom\"]");
        assertEquals(1, Politics.count(h, "centrist", 0));
        assertEquals(1, Politics.count(h, "freedom", 0));
    }

    @Test
    void oneTallyFollowsTheWholeFundraise() {
        GameState g = game("m0");
        g.current = 0;
        clear(g);
        g.assembly.law = "centrist";
        add(g, 0, "honor", 1);
        add(g, 1, "unity", 1);
        rpc(g, "ops.fundraise", "[\"honor\", null, null]");   // honor 2 against unity 1: the star moves at once
        assertNull(g.pending);
        assertEquals("honor", g.assembly.law);
        // a tie asks the player (and no Income exists)
        GameState h = game("m0");
        h.current = 0;
        clear(h);
        h.assembly.law = "centrist";
        add(h, 0, "honor", 1);
        add(h, 1, "unity", 2);
        rpc(h, "ops.fundraise", "[\"honor\", null, null]");
        assertEquals("politicsTally", h.pending.type);
        assertEquals(List.of("honor", "unity"), h.pending.stacks);
        assertThrows(RuleError.class, () -> rpc(h, "ops.fundraise", "[null, null, null]"));
    }

    @Test
    void martialLawLetsTheFundraiserDiscardAnOpponentsDelegate() {
        GameState g = game("m0");
        g.current = 0;
        clear(g);
        g.assembly.law = "authority";
        add(g, 0, "authority", 2);
        add(g, 1, "authority", 1);
        add(g, 1, "honor", 1);
        rpc(g, "ops.fundraise", "[null, null, null]");
        assertEquals("politicsMartial", g.pending.type);
        assertEquals(List.of(0), g.pending.queue);
        assertEquals(List.of("honor:1", "authority:1"), g.pending.stacks);
        assertThrows(RuleError.class, () -> rpc(g, "politics.resolveMartial", "[\"authority:0\"]"), "only opponent delegates");
        rpc(g, "politics.resolveMartial", "[\"honor:1\"]");
        assertNull(g.pending);
        assertEquals(0, Politics.count(g, "honor", 1));
        assertEquals("authority", g.assembly.law);
        assertNull(g.assembly.martial, "once per Turn");
        // declining
        GameState h = game("m0");
        h.current = 0;
        clear(h);
        h.assembly.law = "authority";
        add(h, 0, "authority", 2);
        add(h, 1, "honor", 1);
        rpc(h, "ops.fundraise", "[null, null, null]");
        rpc(h, "politics.resolveMartial", "[null]");
        assertNull(h.pending);
        assertEquals(1, Politics.count(h, "honor", 1));
        // no opponent delegates: nothing is offered
        GameState k = game("m0");
        k.current = 0;
        clear(k);
        k.assembly.law = "authority";
        add(k, 0, "authority", 2);
        rpc(k, "ops.fundraise", "[null, null, null]");
        assertNull(k.pending);
    }

    @Test
    void martialLawAfterAFundraiseThatMovesTheStarThereAndAfterATieResolved() {
        GameState g = game("m0");
        g.current = 0;
        clear(g);
        g.assembly.law = "centrist";
        add(g, 0, "unity", 1);   // CW's own is honor: elect there; a unity delegate sits beside it
        add(g, 1, "authority", 1);
        // moving unity -> authority makes authority lead 2:0 and the star moves; Martial Law follows at once
        rpc(g, "ops.fundraise", "[null, \"unity\", \"authority\"]");
        assertEquals("authority", g.assembly.law);
        assertEquals("politicsMartial", g.pending.type);
        rpc(g, "politics.resolveMartial", "[\"authority:1\"]");
        assertEquals(0, Politics.count(g, "authority", 1));
        // a tie first: the choice, then Martial Law
        GameState t = game("m0");
        t.current = 0;
        clear(t);
        t.assembly.law = "centrist";
        add(t, 0, "unity", 1);
        add(t, 1, "authority", 2);
        rpc(t, "ops.fundraise", "[null, \"unity\", \"authority\"]");   // authority 3 alone
        assertEquals("politicsMartial", t.pending.type);
        GameState u = game("m0");
        u.current = 0;
        clear(u);
        u.assembly.law = "centrist";
        add(u, 0, "honor", 1);
        add(u, 1, "authority", 2);
        rpc(u, "ops.fundraise", "[\"honor\", null, null]");   // honor 2 ties authority 2: the player chooses
        assertEquals("politicsTally", u.pending.type);
        rpc(u, "politics.resolveTally", "[\"authority\"]");
        assertEquals("politicsMartial", u.pending.type, "Martial Law is offered once the tie is resolved");
        rpc(u, "politics.resolveMartial", "[\"authority:1\"]");
        assertEquals(1, Politics.count(u, "authority", 1));
        // choosing honor instead: Law of honor, no Martial Law
        GameState w = game("m0");
        w.current = 0;
        clear(w);
        w.assembly.law = "centrist";
        add(w, 0, "honor", 1);
        add(w, 1, "authority", 2);
        rpc(w, "ops.fundraise", "[\"honor\", null, null]");
        rpc(w, "politics.resolveTally", "[\"honor\"]");
        assertNull(w.pending);
    }

    @Test
    void aFactoryCannotBePlacedWithoutAFreeCube() {
        GameState g = game("m0");
        g.current = 0;
        g.firstPlayer = 1;
        Player p = cur(g), q = g.players.get(1);
        add(g, 0, "honor", 5);    // 6 delegates
        String site = siteWithSpec("S");
        Site s = factory(g, site, 1);
        assertEquals(6, Politics.cubesInUse(g, 0));
        // the 7th cube is free: the deal goes through
        Negotiation.giveSite(g, 1, site, 0);
        assertEquals(0, s.claim);
        assertEquals(7, Politics.cubesInUse(g, 0));
        // a second Factory would be the 8th cube
        String site2 = siteWithSpec("M");
        factory(g, site2, 1);
        assertThrows(RuleError.class, () -> Negotiation.giveSite(g, 1, site2, 0));
        // in a core game the same player could hold 7 Factories regardless of delegates
        assertEquals(7, Politics.CUBES);
        assertTrue(q.idx == 1);
    }

    @Test
    void discardingADelegateIsAFreeActionThatTalliesAndDiscardFactoryStillWorks() {
        GameState g = game("m0");
        g.current = 0;
        clear(g);
        g.assembly.law = "honor";
        add(g, 0, "honor", 1);
        add(g, 1, "unity", 1);
        add(g, 0, "unity", 1);   // unity 2 > honor 1, but nobody tallied yet
        rpc(g, "politics.discardDelegate", "[\"unity\"]");   // unity 1 ties honor 1: the star may stay or move
        assertEquals("politicsTally", g.pending.type);
        assertEquals(0, Politics.count(g, "unity", 0));
        rpc(g, "politics.resolveTally", "[\"honor\"]");
        assertThrows(RuleError.class, () -> rpc(g, "politics.discardDelegate", "[\"freedom\"]"), "none there");
        // a Factory cube is discarded by the existing free action and frees a cube
        String site = siteWithSpec("S");
        factory(g, site, 0);
        int used = Politics.cubesInUse(g, 0);
        rpc(g, "actions.discardFactory", "[\"" + site + "\"]");
        assertEquals(used - 1, Politics.cubesInUse(g, 0));
    }

    @Test
    void buildingAColonyWithTheCrewOffersARepresentationInTheFactionIdeology() {
        GameState g = game("m0");
        g.current = 0;
        clear(g);
        g.assembly.law = "honor";
        add(g, 0, "honor", 1);
        Player p = cur(g);
        String site = siteWithSpec("S");
        factory(g, site, 0);
        Stack out = Stack.at(site);
        out.cards.add(p.stacks.leo.cards.remove(0));
        p.stacks.out1 = out;
        rpc(g, "actions.buildColony", "[]");
        assertEquals("politicsRepresent", g.pending.type);
        assertEquals(List.of("honor"), g.pending.stacks);
        assertEquals(List.of(0), g.pending.queue);
        rpc(g, "politics.resolveRepresentation", "[true, null]");
        assertNull(g.pending);
        assertEquals(2, Politics.count(g, "honor", 0));
        // declining places nothing
        GameState h = game("m0");
        h.current = 0;
        Player hp = cur(h);
        String hs = siteWithSpec("S");
        factory(h, hs, 0);
        Stack ho = Stack.at(hs);
        ho.cards.add(hp.stacks.leo.cards.remove(0));
        hp.stacks.out1 = ho;
        rpc(h, "actions.buildColony", "[]");
        rpc(h, "politics.resolveRepresentation", "[false, null]");
        assertEquals(1, Politics.count(h, "honor", 0));
        assertNull(h.pending);
    }

    @Test
    void withoutAFreeCubeRepresentationNeedsADiscardFirst() {
        GameState g = game("m0");
        g.current = 0;
        g.firstPlayer = 1;
        Player p = cur(g);
        add(g, 0, "honor", 1);
        add(g, 0, "freedom", 4);   // 6 delegates
        String site = siteWithSpec("S");
        factory(g, site, 0);        // the 7th cube
        Stack out = Stack.at(site);
        out.cards.add(p.stacks.leo.cards.remove(0));
        p.stacks.out1 = out;
        assertEquals(7, Politics.cubesInUse(g, 0));
        rpc(g, "actions.buildColony", "[]");
        assertThrows(RuleError.class, () -> rpc(g, "politics.resolveRepresentation", "[true, null]"));
        assertNotNull(g.pending);
        assertThrows(RuleError.class, () -> rpc(g, "politics.resolveRepresentation", "[true, \"delegate:unity\"]"), "no delegate there");
        assertThrows(RuleError.class, () -> rpc(g, "politics.resolveRepresentation", "[true, \"factory:" + site + "\"]"), "a colonized Factory is permanent");
        rpc(g, "politics.resolveRepresentation", "[true, \"delegate:freedom\"]");
        assertEquals("politicsTally", g.pending.type, "the Representation is followed by a vote tally");
        rpc(g, "politics.resolveTally", "[\"freedom\"]");
        assertNull(g.pending);
        assertEquals(3, Politics.count(g, "freedom", 0));
        assertEquals(3, Politics.count(g, "honor", 0));
        assertEquals(7, Politics.cubesInUse(g, 0));
    }

    @Test
    void aColonistColonyAndExomigrationEachOfferARepresentationInTheColonistIdeology() {
        GameState g = game("m0", "m2");
        g.current = 0;
        Player p = cur(g);
        Stack home = Stack.at("91");
        home.cards.add(CardInst.patent("M2B170", "w", Operations.newUid(g)));
        home.anchored = Operations.newUid(g);
        p.stacks.kalpana = home;
        String site = siteWithSpec("S");
        factory(g, site, 0);
        Stack out = Stack.at(site);
        CardInst malcolm = CardInst.patent("M2C183", "w", Operations.newUid(g));
        out.cards.add(malcolm);
        p.stacks.out1 = out;
        g.colonists = new ArrayList<>(List.of("M2C181"));   // Siren Cybernautics: pale-green = equality
        String malcolmIdeology = Politics.colonistIdeology(Cards.stats(malcolm).ideology);
        assertNotNull(malcolmIdeology);
        rpc(g, "actions.buildColony", "[" + malcolm.uid + "]");
        // exomigration (the refill) came first, the Colony's decision waits behind it
        assertEquals("politicsRepresent", g.pending.type);
        assertEquals(List.of("equality"), g.pending.stacks);
        assertEquals(1, g.assembly.queue.size());
        rpc(g, "politics.resolveRepresentation", "[true, null]");   // equality +1, tally ... then the queue is promoted
        assertEquals(1, Politics.count(g, "equality", 0));
        assertEquals("politicsTally", g.pending.type, "the placed delegate is tallied first (ties here)");
        assertEquals(1, g.assembly.queue.size(), "the Colony's decision still waits");
        rpc(g, "politics.resolveTally", "[\"" + g.pending.stacks.get(0) + "\"]");
        assertEquals("politicsRepresent", g.pending.type, "the queued decision is promoted after the command");
        assertEquals(List.of(malcolmIdeology), g.pending.stacks);
        assertNull(g.assembly.queue);
        rpc(g, "politics.resolveRepresentation", "[false, null]");
        assertNull(g.pending);
    }

    @Test
    void aQueuedRepresentationWaitsBehindAnotherPending() {
        GameState g = game("m0", "m2");
        g.current = 0;
        Player p = cur(g);
        Stack home = Stack.at("91");
        home.cards.add(CardInst.patent("M2B170", "w", Operations.newUid(g)));
        home.anchored = Operations.newUid(g);
        p.stacks.kalpana = home;
        g.colonists = new ArrayList<>(List.of("M2C181"));
        g.pending = com.hf4all.game.model.Pending.budgetCuts(new ArrayList<>(List.of(1)));
        Colonists.refill(g, p);   // e.g. exomigration at a turn start while an event decision is open
        assertEquals("budgetCuts", g.pending.type, "nothing is overwritten");
        assertEquals(1, g.assembly.queue.size());
        g.pending = null;
        Politics.promote(g);
        assertEquals("politicsRepresent", g.pending.type);
    }

    @Test
    void fundraiseAndTheCubeCounterExistOnlyWithModule0() {
        GameState core = game();
        assertThrows(RuleError.class, () -> rpc(core, "ops.fundraise", "[null, null, null]"));
        assertThrows(RuleError.class, () -> rpc(core, "politics.discardDelegate", "[\"honor\"]"));
        assertFalse(ViewModel.of(core).ops.containsKey("fundraise"));
        GameState g = game("m0");
        assertThrows(RuleError.class, () -> rpc(g, "ops.income", "[]"));
        assertTrue(ViewModel.of(g).ops.get("fundraise").ok());
    }
}
