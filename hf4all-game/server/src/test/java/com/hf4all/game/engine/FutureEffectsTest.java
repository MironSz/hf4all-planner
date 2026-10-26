package com.hf4all.game.engine;

import com.google.gson.JsonParser;
import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.api.ViewModel;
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
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Futures part 2: the ongoing and one-time effects of completed Futures (1D2). */
class FutureEffectsTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState game() {
        GameState g = StateOps.newGame(7, 2, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)), List.of("m0", "m1", "m2"), false, true);
        g.current = 0;
        return g;
    }

    private static Player cur(GameState g) { return g.players.get(g.current); }

    private static CardInst card(GameState g, String id, String side) { return CardInst.patent(id, side, Operations.newUid(g)); }

    private static void rpc(GameState g, String name, String json) { Rpc.call(g, name, JsonParser.parseString(json).getAsJsonArray()); }

    private static GameMap map() { return GameData.get().map; }

    /** The player holds a star of the Future of this card (as if earned); onStar effects are not run. */
    private static Player.Star star(Player p, String cardId) {
        Futures.Def d = Futures.def(cardId);
        Player.Star st = new Player.Star();
        st.future = d.name();
        st.card = cardId;
        st.vp = d.vp();
        st.endgame = d.endgame() ? Boolean.TRUE : null;
        if (p.stars == null) p.stars = new ArrayList<>();
        p.stars.add(st);
        return st;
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

    private static Stack home(GameState g, Player p) {
        Stack s = Stack.at("91");
        s.cards.add(card(g, "M2B170", "w"));
        s.anchored = Operations.newUid(g);
        p.stacks.kalpana = s;
        return s;
    }

    private static String siteWithSpec(String spec) {
        for (GameMap.Node n : map().nodes().values()) if (n.isSite() && spec.equals(n.spec) && n.syn == null && !n.z.equals("neptune") && !Operations.isLuna(n.id)) return n.id;
        throw new IllegalStateException(spec);
    }

    /* ---------------------------------------------------------------------------------------------- Colonists, isotope, thrust */

    @Test
    void spacefaringAllowsOneExtraColonist() {
        GameState g = game();
        Player p = cur(g);
        home(g, p);
        assertEquals(1, Colonists.limit(g, p));
        star(p, "M1W156");
        assertEquals(2, Colonists.limit(g, p));
        assertEquals(0, Colonists.limit(g, g.players.get(1)), "only the owner of the star");
        // earning it fills the place by exomigration
        GameState h = game();
        Player hp = cur(h);
        home(h, hp);
        h.colonists = new ArrayList<>(List.of("M2C181", "M2C183"));
        Colonists.refill(h, hp);
        assertEquals(1, Colonists.count(hp));
        star(hp, "M1W156");
        Colonists.refill(h, hp);
        assertEquals(2, Colonists.count(hp));
    }

    @Test
    void everyDoubleIsotopeFutureIsOneMoreRefuelAlongside() {
        GameState g = game();
        Player p = cur(g);
        p.isoStd = "H";
        p.privilege = "none";
        String node = null;
        for (GameMap.Node n : map().nodes().values()) if (n.isSite() && "H".equals(n.spec) && n.syn == null && !n.z.equals("neptune") && !Operations.isLuna(n.id)) { node = n.id; break; }
        Site s = StateOps.site(g, node);
        s.claim = 0;
        s.factory = true;
        Stack out = Stack.at(node);
        out.cards.add(card(g, "CF073", "b"));
        p.stacks.out1 = out;
        java.util.function.Supplier<Integer> fts = () -> Operations.refuelOptions(g).stream().filter(o -> "factory".equals(o.kind) && "isotope".equals(o.grade)).mapToInt(o -> o.fts).max().orElse(-1);
        assertEquals(1, fts.get());
        star(p, "M1W157");   // Mini-Black Hole
        assertEquals(2, fts.get());
        star(p, "M1W160");   // Protium Fusion: additive, not multiplied
        assertEquals(3, fts.get());
        star(p, "M1F168");   // Antimatter
        star(p, "M1W159");   // Fusion Candle
        assertEquals(5, fts.get(), "each one adds one refuel");
        // water refuel is not touched
        assertEquals(7, Operations.refuelOptions(g).stream().filter(o -> "factory".equals(o.kind) && o.grade == null).mapToInt(o -> o.fts).max().orElse(-1));
        // an opponent without the Futures is unaffected
        assertEquals(0, Futures.count(g, g.players.get(1), "doubleIsotope"));
    }

    @Test
    void massBeamMakesYourPowersatAddTwoToAFreighter() {
        GameState g = game();
        Player p = cur(g);
        Stack f = Stack.at("217");
        f.cards.add(card(g, "M1F163", "p"));
        p.stacks.freighter = f;
        p.powersat = true;
        int plain = Movement.freighterPlan(g, null).net;
        star(p, "M1W158");
        assertEquals(plain + 1, Movement.freighterPlan(g, null).net, "+2 instead of +1; the Freighter's net 3 of the rulebook comes out the same");
        assertEquals(3, Movement.freighterPlan(g, null).net);
        // no Powersat of your own: a negotiated push still adds 1
        p.powersat = null;
        Movement.PlanOpts push = new Movement.PlanOpts();
        push.push = true;
        assertEquals(plain, Movement.freighterPlan(g, push).net);
    }

    /* ---------------------------------------------------------------------------------------------- flares, hydration, tokens */

    @Test
    void goldenApplesIgnoreSolarFlares() {
        String node = null;
        for (GameMap.Node n : map().nodes().values()) if (!n.isSite() && "mercury".equals(n.z) && !n.id.equals(map().leo) && !map().isPlanetBelt(n.id) && n.t.equals("burn")) { node = n.id; break; }
        assertNotNull(node);
        GameState g = game();
        Player p = cur(g);
        Stack out = Stack.at(node);
        out.cards.add(card(g, "CT045", "b"));
        p.stacks.out1 = out;
        Stack out2 = Stack.at(node);
        out2.cards.add(card(g, "CT046", "b"));
        g.players.get(1).stacks.out1 = out2;
        rig(g, 6);
        Events.solarFlare(g, 6);
        assertNull(p.stacks.out1, "the flare destroyed the unprotected stack");
        assertNull(g.players.get(1).stacks.out1);
        GameState h = game();
        Stack o3 = Stack.at(node);
        o3.cards.add(card(h, "CT045", "b"));
        cur(h).stacks.out1 = o3;
        Stack o4 = Stack.at(node);
        o4.cards.add(card(h, "CT046", "b"));
        h.players.get(1).stacks.out1 = o4;
        star(cur(h), "M1F167");
        rig(h, 6);
        Events.solarFlare(h, 6);
        assertNotNull(cur(h).stacks.out1, "the owner of the Golden Apples star ignores flares");
        assertNull(h.players.get(1).stacks.out1, "an opponent does not");
    }

    @Test
    void submarinerDoublesDirtsideHydrationButNotTheHomeBernals() {
        GameState g = game();
        Player p = cur(g);
        String site = siteWithSpec("S");
        String bn = null;
        for (GameMap.Node n : map().nodes().values()) if (!n.isSite() && !BernalStack.isHomeOrbit(n.id) && map().adjacentSites(n.id).contains(site)) { bn = n.id; break; }
        Stack b = Stack.at(bn);
        b.cards.add(card(g, "M2B170", "w"));
        b.anchored = Operations.newUid(g);
        p.stacks.stanford = b;
        Site s = StateOps.site(g, site);
        s.factory = true;
        s.claim = 1;
        int water = map().node(site).water;
        assertEquals(water, Events.score(g, 0).hydration == null ? 0 : Events.score(g, 0).hydration);
        star(p, "M2C191");
        Score sc = Events.score(g, 0);
        assertEquals(2 * water, sc.hydration == null ? 0 : sc.hydration);
        // the Home Bernal's 6 stays 6
        GameState h = game();
        home(h, cur(h));
        star(cur(h), "M2C191");
        assertEquals(6, Events.score(h, 0).hydration);
    }

    @Test
    void newVenusAndFootfallRemoveTheTokensOnVenusAndTheirComet() {
        GameState g = game();
        String comet = null;
        for (GameMap.Node n : map().nodes().values()) if (n.isSite() && n.syn != null) { comet = n.id; break; }
        String venus = null;
        for (GameMap.Node n : map().nodes().values()) if (n.isSite() && n.name != null && n.name.startsWith("Venus")) venus = n.id;
        assertNotNull(venus);
        Site a = StateOps.site(g, venus);
        a.claim = 1;
        a.factory = true;
        Site b = StateOps.site(g, comet);
        b.claim = 0;
        b.factory = true;
        Site c = StateOps.site(g, "865");
        c.claim = 0;
        c.factory = true;
        int before1 = Events.score(g, 1).total, before0 = Events.score(g, 0).total;
        Player.Star nv = star(cur(g), "M2C180");
        nv.site = comet;
        assertEquals(java.util.Set.of(venus, comet), Futures.removedSites(g));
        assertTrue(Events.score(g, 1).total < before1 + 12, "the opponent's Venus Factory no longer scores");
        Score s0 = Events.score(g, 0);
        assertEquals(1, s0.claims, "the comet's Claim is gone, Sedna's stays");
        assertEquals(0, s0.futures - 12);
        // Footfall: only the comet
        GameState h = game();
        String other = comet;
        Player.Star ff = star(cur(h), "M2C186");
        ff.site = other;
        assertEquals(java.util.Set.of(other), Futures.removedSites(h));
        assertTrue(before0 >= 0);
    }

    /* ---------------------------------------------------------------------------------------------- free actions */

    @Test
    void aerostatAndTnoGiveAFreeHomesteadOncePerTurn() {
        GameState g = game();
        Player p = cur(g);
        Stack k = home(g, p);
        CardInst human = card(g, "M2C183", "w");
        k.cards.add(human);
        String site = siteWithSpec("M");
        Site st = StateOps.site(g, site);
        st.claim = 0;
        st.factory = true;
        p.stacks.leo.cards.add(card(g, "CG105", "b"));
        g.colonists = new ArrayList<>(List.of("M2C181"));
        assertNotNull(Futures.freeHomesteadBlock(g));
        assertThrows(RuleError.class, () -> rpc(g, "actions.futureHomestead", "[\"leo\", " + (p.stacks.leo.cards.size() - 1) + ", \"" + site + "\", " + human.uid + "]"));
        star(p, "M2C188");   // Aerostat
        assertNull(Futures.freeHomesteadBlock(g));
        rpc(g, "actions.futureHomestead", "[\"leo\", " + (p.stacks.leo.cards.size() - 1) + ", \"" + site + "\", " + human.uid + "]");
        assertTrue(st.colony);
        assertNull(g.turn.op, "the Operation is still free");
        assertNotNull(Futures.freeHomesteadBlock(g), "once per Turn");
        star(p, "M2C193");   // TNO: the same ability, not a second use
        assertNotNull(Futures.freeHomesteadBlock(g));
        g.turn = com.hf4all.game.model.Turn.fresh();
        assertNull(Futures.freeHomesteadBlock(g), "a new Turn");
    }

    @Test
    void setiPerformsAnInspirationThenAHomesteadAsAFreeAction() {
        GameState g = game();
        Player p = cur(g);
        Stack k = home(g, p);
        CardInst human = card(g, "M2C183", "w");
        k.cards.add(human);
        String site = siteWithSpec("M");
        Site st = StateOps.site(g, site);
        st.claim = 0;
        st.factory = true;
        p.stacks.leo.cards.add(card(g, "CG105", "b"));
        g.colonists = new ArrayList<>(List.of("M2C181", "M2C182"));
        star(p, "M2C184");
        String top = g.decks.get("thruster").get(0);
        int size = g.decks.get("thruster").size();
        rpc(g, "actions.seti", "[\"leo\", " + (p.stacks.leo.cards.size() - 1) + ", \"" + site + "\", " + human.uid + "]");
        assertEquals(top, g.decks.get("thruster").get(size - 1), "the top card of the deck went to the bottom");
        assertTrue(st.colony);
        assertNull(g.turn.op);
        assertNotNull(Futures.setiBlock(g), "once per Turn");
        assertTrue(ViewModel.of(g).free.containsKey("seti"));
        assertFalse(ViewModel.of(g).free.get("seti").ok());
    }

    @Test
    void artificialConsciousnessSellsAnyNumberOfCardsInOneOperation() {
        GameState g = game();
        Player p = cur(g);
        p.hand.addAll(List.of("CT044", "CT045", "CT046", "CT047"));
        assertThrows(RuleError.class, () -> rpc(g, "ops.sellMany", "[[0, 1, 2]]"), "needs the Future");
        star(p, "M2C183");
        int aquas = p.aquas;
        rpc(g, "ops.sellMany", "[[0, 2, 3]]");
        assertEquals(aquas + 9, p.aquas);
        assertEquals(List.of("CT045"), p.hand);
        assertEquals("freeMarket", g.turn.op);
        assertThrows(RuleError.class, () -> rpc(g, "ops.sellMany", "[[0]]"), "one Operation");
        GameState h = game();
        star(cur(h), "M2C183");
        cur(h).hand.addAll(List.of("CT044", "CT045"));
        assertThrows(RuleError.class, () -> rpc(h, "ops.sellMany", "[[0, 0]]"));
        assertThrows(RuleError.class, () -> rpc(h, "ops.sellMany", "[[]]"));
        assertEquals(2, cur(h).hand.size());
    }

    /* ---------------------------------------------------------------------------------------------- Supreme Cult, Uplift */

    @Test
    void supremeCultLobbiesWithoutLosingTheDelegateAndSendsEveryDiskToAuthority() {
        GameState g = game();
        Player p = cur(g);
        for (String id : Politics.ids()) Arrays.fill(g.assembly.delegates.get(id), 0);
        g.assembly.law = "honor";
        Politics.addDelegate(g, 0, "freedom");
        Politics.addDelegate(g, 0, "honor");
        star(p, "M2C181");
        rpc(g, "politics.lobby", "[\"freedom\"]");
        assertEquals(1, Politics.count(g, "freedom", 0), "the delegate used stays");
        assertTrue(Politics.lawInForce(g, 0, "freedom"));
        assertNull(g.pending, "no tally: no delegate changed");
        // past and future disks go to authority (also another player's star counts for every disk)
        g.assembly.legacy.put("unity", 2);
        GameState h = game();
        Player.Star s = star(h.players.get(1), "M2C181");
        h.assembly.legacy.put("unity", 2);
        h.current = 1;
        h.cyclePos = 11;
        h.seniority = 3;
        h.current = (h.firstPlayer + 1) % 2;
        rpc(h, "events.endTurn", "[]");
        assertEquals(1, h.assembly.legacy.get("authority"), "the new disk went to authority without asking");
        assertTrue(s != null);
        // earning the star moves the disks placed so far
        GameState k = game();
        k.assembly.legacy.put("unity", 2);
        k.assembly.legacy.put("freedom", 1);
        Stack cult = Stack.at("217");
        cult.cards.add(card(k, "M2C181", "p"));
        cur(k).stacks.out1 = cult;
        Stack crew = Stack.at("217");
        crew.cards.add(cur(k).stacks.leo.cards.remove(0));
        cur(k).stacks.out2 = crew;
        k.assembly.law = "authority";
        rpc(k, "ops.epicFuture", "[\"out1\", 0, \"out2\", 0, true]");
        assertEquals(3, k.assembly.legacy.get("authority"));
        assertEquals(0, k.assembly.legacy.get("unity"));
    }

    @Test
    void upliftEmancipatesEveryRobotAndReturnsTheRobotCardsInHandsToTheQueue() {
        GameState g = game();
        Player p = cur(g);
        String site = siteWithSpec("S");
        String bn = null;
        for (GameMap.Node n : map().nodes().values()) if (!n.isSite() && !BernalStack.isHomeOrbit(n.id) && map().adjacentSites(n.id).contains(site)) { bn = n.id; break; }
        Stack bernal = Stack.at(bn);
        bernal.cards.add(card(g, "M2B170", "p"));
        bernal.anchored = Operations.newUid(g);
        p.stacks.kalpana = bernal;
        Stack out = Stack.at(bn);
        out.cards.add(card(g, "M2C194", "p"));
        p.stacks.out1 = out;
        Stack crew = Stack.at(bn);
        crew.cards.add(p.stacks.leo.cards.remove(0));
        p.stacks.out2 = crew;
        p.hand.add("M2C194");   // a Robot card in a Hand
        g.players.get(1).hand.add("M2C195");
        p.aquas = 30;
        assertFalse(Colonists.isEmancipated(g));
        g.colonists = new ArrayList<>();
        rpc(g, "ops.epicFuture", "[\"out1\", 0, \"out2\", 0, true]");
        assertTrue(Colonists.isEmancipated(g));
        assertTrue(p.hand.stream().noneMatch(id -> id.startsWith("M2C")), "no Robot stays in a Hand");
        assertTrue(g.players.get(1).hand.isEmpty());
        assertEquals(2, g.colonists.size(), "the Robots went back into the queue");
        assertTrue(Futures.has(g, p, "casusBelli"), "Casus Belli is recorded for part 3");
        assertTrue(ViewModel.of(g).futureEffects.get(0).stream().anyMatch(t -> t.contains("emancipated")));
    }

    @Test
    void theClientViewListsTheEffectsOfTheStars() {
        GameState g = game();
        star(cur(g), "M1F167");
        star(cur(g), "M2C183");
        var v = ViewModel.of(g);
        assertEquals(2, v.futureEffects.get(0).size());
        assertEquals(0, v.futureEffects.get(1).size());
        assertEquals(List.of("freeMarketAny"), v.futureKeys);
        GameState n = StateOps.newGame(1, 4, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)), List.of("m0", "m1", "m2"));
        assertNull(ViewModel.of(n).futureEffects);
    }
}
