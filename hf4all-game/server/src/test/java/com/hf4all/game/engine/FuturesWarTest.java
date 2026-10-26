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

/** Futures part 3: the Ad Astra exits, the sunlens points, the War of Independence and Manifest Destiny. */
class FuturesWarTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameMap map() { return GameData.get().map; }

    private static GameState game() {
        GameState g = StateOps.newGame(7, 2, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)), List.of("m0", "m1", "m2"), false, true);
        g.current = 0;
        g.firstPlayer = 0;
        for (Player p : g.players) p.privilege = "none";
        return g;
    }

    private static Player cur(GameState g) { return g.players.get(g.current); }

    private static CardInst card(GameState g, String id, String side) { return CardInst.patent(id, side, Operations.newUid(g)); }

    private static void rpc(GameState g, String name, String json) { Rpc.call(g, name, JsonParser.parseString(json).getAsJsonArray()); }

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

    private static final List<String[]> SUPPORTS = List.of(new String[] {"CG111", "b"}, new String[] {"CD093", "w"}, new String[] {"CD092", "w"});

    /** A TW thruster of player 0 (Purple-Side, Operational) in {@code key}, with the Crew in the same Space. */
    private static GameState twWorld(String cardId, String node) {
        GameState g = game();
        Player p = cur(g);
        Stack s = Stack.at(node);
        s.cards.add(card(g, cardId, "p"));
        for (String[] sup : SUPPORTS) s.cards.add(card(g, sup[0], sup[1]));
        p.stacks.out1 = s;
        Stack c = Stack.at(node);
        c.cards.add(p.stacks.leo.cards.remove(0));
        p.stacks.out2 = c;
        return g;
    }

    /* ---------------------------------------------------------------------------------------------- the overlay */

    @Test
    void theExitsAndSunlensPointsAreSpacesOfTheSharedMap() {
        var rules = GameData.get().rules;
        assertEquals(3, rules.exits.size());
        assertEquals(2, rules.sunlens.size());
        for (var e : rules.exits) {
            assertNotNull(map().node(e.node()), e.name());
            assertEquals("decorative", map().node(e.node()).t, e.name() + ": the dead-end icon of the exit path");
            assertNotNull(map().node(e.anchor()));
            assertFalse(map().node(e.anchor()).t.equals("decorative"), e.name() + ": the anchor is a real Space");
            assertTrue(map().adj(e.anchor()).size() >= 1);
        }
        assertEquals(List.of("1068", "1307", "1355"), rules.exits.stream().map(x -> x.node()).toList());
        for (var l : rules.sunlens) assertFalse(map().node(l.node()).t.equals("decorative"), l.name());
        assertEquals(List.of(6, 11), rules.sunlens.stream().map(x -> x.vp()).toList());
    }

    /* ---------------------------------------------------------------------------------------------- Ad Astra */

    @Test
    void anEnzmannStarshipLeavesTheMapWithItsWholeStack() {
        String exit = GameData.get().rules.exits.get(2).anchor();
        GameState g = twWorld("M1W161", exit);
        Player p = cur(g);
        Futures.Check c = Futures.evaluate(g, p, "out1", 0, false);
        assertFalse(c.ok);
        assertTrue(c.items.stream().anyMatch(i -> !i.ok() && i.text().contains("2 promoted Colonists")));
        assertTrue(c.items.stream().anyMatch(i -> !i.ok() && i.text().contains("Mobile Factory")));
        Stack s = p.stacks.out1;
        s.cards.add(card(g, "CX082", "b"));   // the Colliding FRC needs two reactors
        s.cards.add(card(g, "CX082", "b"));
        s.cards.add(card(g, "M2C183", "p"));
        s.cards.add(card(g, "M2C184", "p"));
        s.setCubes(1);
        assertTrue(Futures.evaluate(g, p, "out1", 0, false).ok, String.join("; ", Futures.evaluate(g, p, "out1", 0, false).items.stream().filter(i -> !i.ok()).map(Futures.Item::text).toList()));
        g.colonists = new ArrayList<>();
        int queue = g.colonists.size();
        rpc(g, "ops.epicFuture", "[\"out1\", 0, \"out2\", 0, true]");
        assertEquals("enzmann starship", p.stars.get(0).future);
        assertNull(p.stacks.out1, "the entire stack was decommissioned: it left the map");
        assertTrue(g.colonists.size() >= queue + 2, "the two exported Colonists went back to the queue (exomigration follows)");
        assertTrue(g.log.stream().anyMatch(l -> l.text.contains("interstellar mission")));
        assertFalse(g.log.stream().anyMatch(l -> l.text.toLowerCase().contains("murder")), "not Murder");
        assertEquals(12, Futures.starVp(g, p, p.stars.get(0)));
        // not at an exit
        GameState h = twWorld("M1W161", "217");
        h.players.get(0).stacks.out1.cards.add(card(h, "M2C183", "p"));
        h.players.get(0).stacks.out1.cards.add(card(h, "M2C184", "p"));
        h.players.get(0).stacks.out1.setCubes(1);
        assertTrue(Futures.evaluate(h, h.players.get(0), "out1", 0, false).items.stream().anyMatch(i -> !i.ok() && i.text().contains("Ad Astra exit")));
    }

    @Test
    void everyExitAnchorWorksAndLithiatedAmmoniaNeedsTenIsotopeFuel() {
        for (var e : GameData.get().rules.exits) {
            GameState g = twWorld("M1W162", e.anchor());
            Player p = cur(g);
            assertFalse(Futures.evaluate(g, p, "out1", 0, false).ok, e.name() + " without fuel");
            p.stacks.out1.setIsoFts(10);
            assertTrue(Futures.evaluate(g, p, "out1", 0, false).ok, e.name() + ": " + Futures.evaluate(g, p, "out1", 0, false).items);
            p.stacks.out1.setIsoFts(9);
            assertFalse(Futures.evaluate(g, p, "out1", 0, false).ok);
            p.stacks.out1.setIsoFts(10);
            rpc(g, "ops.epicFuture", "[\"out1\", 0, \"out2\", 0, true]");
            assertNull(p.stacks.out1);
            assertEquals(14, Futures.starVp(g, p, p.stars.get(0)));
            assertNotNull(p.stacks.out2, "the Crew's own stack is another stack: it stays");
        }
    }

    @Test
    void aFailedAdAstraRollKillsTheHumanAndTheShipStays() {
        String exit = GameData.get().rules.exits.get(0).anchor();
        GameState g = twWorld("M1W162", exit);
        Player p = cur(g);
        p.stacks.out1.setIsoFts(10);
        GameState t = new GameState();
        for (long r = 1; r < 5_000_000L; r++) { t.rng = r; if (1 + Dice.nextInt(t, 6) == 1) { g.rng = r; break; } }
        rpc(g, "ops.epicFuture", "[\"out1\", 0, \"out2\", 0, false]");
        assertNull(p.stars);
        assertNotNull(p.stacks.out1, "the Spacecraft did not leave");
    }

    /* ---------------------------------------------------------------------------------------------- Star Wisp */

    @Test
    void starWispNeedsThePromotedFreighterAtASunlensAndScoresBySunlens() {
        GameState g = game();
        Player p = cur(g);
        Stack f = Stack.at("217");
        f.cards.add(card(g, "M1F169", "p"));
        p.stacks.freighter = f;
        Stack c = Stack.at("217");
        c.cards.add(p.stacks.leo.cards.remove(0));
        p.stacks.out2 = c;
        assertFalse(Futures.evaluate(g, p, "freighter", 0, false).ok);
        f.node = "1305";
        c.node = "1305";   // the neutrino sunlens
        assertTrue(Futures.evaluate(g, p, "freighter", 0, false).ok, String.valueOf(Futures.evaluate(g, p, "freighter", 0, false).items));
        rpc(g, "ops.epicFuture", "[\"freighter\", 0, \"out2\", 0, true]");
        Player.Star st = p.stars.get(0);
        assertEquals("star wisp", st.future);
        assertEquals(6, Futures.starVp(g, p, st));
        // moved to the EM sunlens it is worth 11, anywhere else the Endgame star is returned
        f.node = "1352";
        c.node = "1352";
        assertEquals(11, Futures.starVp(g, p, st));
        f.node = "217";
        assertEquals(0, Futures.starVp(g, p, st));
        assertFalse(Futures.starActive(g, p, st));
        f.node = "1352";
        c.node = "217";
        assertEquals(0, Futures.starVp(g, p, st), "the Human must be with it");
    }

    /* ---------------------------------------------------------------------------------------------- the War */

    @Test
    void aCasusBelliStartsTheWarOnceAndOthersJoinTheIndependents() {
        GameState g = game();
        War.casusBelli(g, g.players.get(0));
        assertTrue(War.independent(g, 0));
        assertTrue(War.loyalist(g, 1));
        assertEquals(List.of(0), g.war.independents);
        War.casusBelli(g, g.players.get(1));
        assertEquals(List.of(0, 1), g.war.independents, "a second Casus Belli joins the Independents");
        War.casusBelli(g, g.players.get(1));
        assertEquals(2, g.war.independents.size());
        // the War ends when the cube leaves the season
        g.cyclePos = 5;   // the last space of yellow? find a season border
        int pos = 0;
        for (int i = 0; i < 12; i++) if (!GameData.get().rules.seasonAt(i).equals(GameData.get().rules.seasonAt((i + 1) % 12))) { pos = i; break; }
        g.cyclePos = pos;
        for (Player p : g.players) p.stacks.leo.cards.clear();
        GameState keep = g;
        Events.endYear(keep);
        assertNull(keep.war, "the War is over");
        assertEquals(Boolean.TRUE, keep.warOver);
        War.casusBelli(keep, keep.players.get(0));
        assertNull(keep.war, "War can only happen once");
    }

    @Test
    void aCasusBelliFutureStartsAWarThroughTheEpicHazard() {
        GameState g = game();
        Player p = cur(g);
        String site = null;
        for (GameMap.Node n : map().nodes().values()) if (n.isSite() && "S".equals(n.spec) && n.syn == null && !Operations.isLuna(n.id)) { site = n.id; break; }
        String bn = null;
        for (GameMap.Node n : map().nodes().values()) if (!n.isSite() && !BernalStack.isHomeOrbit(n.id) && map().adjacentSites(n.id).contains(site)) { bn = n.id; break; }
        Stack b = Stack.at(bn);
        b.cards.add(card(g, "M2B170", "p"));
        b.anchored = Operations.newUid(g);
        p.stacks.kalpana = b;
        Stack out = Stack.at(bn);
        out.cards.add(card(g, "M2C182", "p"));
        out.cards.add(card(g, "M2C183", "p"));
        p.stacks.out1 = out;
        Stack crew = Stack.at(bn);
        crew.cards.add(p.stacks.leo.cards.remove(0));
        p.stacks.out2 = crew;
        rpc(g, "ops.epicFuture", "[\"out1\", 0, \"out2\", 0, true]");
        assertEquals("secession", p.stars.get(0).future);
        assertNotNull(g.war);
        assertEquals(List.of(0), g.war.independents);
    }

    @Test
    void duringWarThereAreNoEarthOperationsAndHomesteadingIsForIndependents() {
        GameState g = game();
        g.players.get(1).hand.add("CT044");
        War.casusBelli(g, g.players.get(0));
        // A (Independent) cannot do the Earth Operations either
        assertThrows(RuleError.class, () -> rpc(g, "ops.fundraise", "[null, null, null]"));
        assertThrows(RuleError.class, () -> rpc(g, "ops.sellHand", "[0]"));
        var v = ViewModel.of(g);
        for (String id : List.of("fundraise", "freeMarket", "boost", "delivery")) assertFalse(v.ops.get(id).ok(), id);
        assertTrue(v.ops.get("fundraise").why().contains("War"));
        // the Loyalist cannot homestead, nor use Earth Operations
        g.current = 1;
        g.turn = com.hf4all.game.model.Turn.fresh();
        assertThrows(RuleError.class, () -> Colonists.homestead(g, "leo", 0, "333", 1));
        assertThrows(RuleError.class, () -> rpc(g, "ops.sellHand", "[0]"));
        assertFalse(ViewModel.of(g).ops.get("fundraise").ok());
        assertThrows(RuleError.class, () -> rpc(g, "ops.sellMany", "[[0]]"));
    }

    @Test
    void warGrantsReplaceTheResearchAuction() {
        GameState g = game();
        War.casusBelli(g, g.players.get(1));
        Player p = cur(g);
        String top = g.decks.get("thruster").get(0);
        int aquas = p.aquas, hand = p.hand.size(), deck = g.decks.get("thruster").size();
        rpc(g, "ops.startAuction", "[\"thruster\"]");
        assertNull(g.pending, "no auction");
        assertEquals(aquas, p.aquas, "a war grant is free");
        assertEquals(hand + 1, p.hand.size());
        assertEquals(top, p.hand.get(hand));
        assertEquals(deck - 1, g.decks.get("thruster").size(), "no bonus supports");
        assertEquals("auction", g.turn.op);
    }

    @Test
    void duringWarLobbyingIsForLoyalistsAndFreeAndLawsAreNotInForce() {
        GameState g = game();
        for (String id : Politics.ids()) Arrays.fill(g.assembly.delegates.get(id), 0);
        g.assembly.law = "honor";
        Politics.addDelegate(g, 0, "freedom");
        Politics.addDelegate(g, 1, "freedom");
        assertTrue(Politics.lawInForce(g, 0, "honor"));
        War.casusBelli(g, g.players.get(1));   // B is the Independent, A a Loyalist
        assertFalse(Politics.lawInForce(g, 0, "honor"), "Laws are not in force during War");
        int aquas = cur(g).aquas;
        rpc(g, "politics.lobby", "[\"freedom\"]");
        assertEquals(aquas, cur(g).aquas, "the payment is waived during War");
        assertTrue(Politics.lawInForce(g, 0, "freedom"), "a lobbied Law works in War");
        g.current = 1;
        g.turn = com.hf4all.game.model.Turn.fresh();
        assertNotNull(Politics.lobbyBlockAny(g, 1));
        assertThrows(RuleError.class, () -> rpc(g, "politics.lobby", "[\"freedom\"]"), "Independents may not lobby");
        // the Independent's Mishap Insurance lobby is refused as well, the Loyalist's is free
        assertEquals(0, Politics.politicsVp(g, 0, 3, 3, 3), "the politics VP do not score in a War");
    }

    @Test
    void duringWarEveryoneIsFeloniousFinaoIsRefusedAndStockPricesAreTwo() {
        GameState g = game();
        assertFalse(StateOps.canFelony(g, cur(g)));
        Site s = StateOps.site(g, "865");
        s.claim = 0;
        s.factory = true;
        int normal = Events.score(g, 0).stock;
        War.casusBelli(g, g.players.get(0));
        assertTrue(StateOps.canFelony(g, g.players.get(0)));
        assertTrue(StateOps.canFelony(g, g.players.get(1)), "a Loyalist too");
        assertEquals(2, Events.score(g, 0).stock, "a Factory is 2 VP when the game ends in War");
        assertTrue(normal > 2);
        assertThrows(RuleError.class, () -> Actions.hazardRoll(g, 0, "leo", true, "test"));
        assertThrows(RuleError.class, () -> War.requireNoFinao(g));
        // solitaire keeps its prices
        GameState solo = StateOps.newGame(1, 4, List.of(new StateOps.PlayerConfig("A", "CW", 0)), List.of("m0", "m1", "m2"), false, true);
        StateOps.site(solo, "865").claim = 0;
        StateOps.site(solo, "865").factory = true;
        int before = Events.score(solo, 0).stock;
        War.casusBelli(solo, solo.players.get(0));
        assertEquals(before, Events.score(solo, 0).stock);
    }

    @Test
    void anIndependentsHomeBernalUnanchorsAndALoyalistGetsNoProfits() {
        GameState g = game();
        Player a = cur(g), b = g.players.get(1);
        for (Player p : g.players) {
            Stack home = Stack.at("91");
            home.cards.add(card(g, "M2B170", "w"));
            home.anchored = Operations.newUid(g);
            p.stacks.kalpana = home;
        }
        g.colonists = new ArrayList<>();
        War.casusBelli(g, a);
        assertFalse(BernalStack.isAnchored(a.stacks.kalpana), "the Independent's Home Bernal unanchored at once");
        assertTrue(BernalStack.isAnchored(b.stacks.kalpana));
        assertThrows(RuleError.class, () -> BernalStack.anchor(g, "kalpana", false, false, false), "an Independent cannot anchor a Home Bernal");
        int aquas = b.aquas;
        StateOps.beginTurn(g, 1);
        assertEquals(aquas, b.aquas, "the Loyalist's Bernal profits are canceled");
        // after the War the profits return
        War.end(g);
        int after = b.aquas;
        StateOps.beginTurn(g, 1);
        assertEquals(after + 1, b.aquas);
    }

    @Test
    void noTickerTapeParadeDuringWar() {
        GameState g = game();
        Player p = cur(g);
        p.stacks.leo.cards.get(0).glory = "mars";
        War.casusBelli(g, g.players.get(1));
        Actions.checkParade(g, p);
        assertTrue(p.glories.isEmpty());
        assertEquals("mars", p.stacks.leo.cards.get(0).glory, "the chit stays on the Crew");
        War.end(g);
        Actions.checkParade(g, p);
        assertEquals(1, p.glories.size());
    }

    /* ---------------------------------------------------------------------------------------------- Manifest Destiny */

    private static GameState jumpWorld(String site, boolean future) {
        GameState g = game();
        Player p = cur(g);
        Site s = StateOps.site(g, site);
        s.claim = 1;
        Stack out = Stack.at(site);
        out.cards.add(p.stacks.leo.cards.remove(0));
        p.stacks.out1 = out;
        if (future) {
            Stack fr = Stack.at("90");
            fr.cards.add(card(g, "M1F165", "p"));   // Exoplanet Hunt names Sedna
            p.stacks.freighter = fr;
        }
        return g;
    }

    @Test
    void aFutureThatNamesASiteLetsYouClaimJumpThereWithoutFelonious() {
        GameState g = jumpWorld("865", true);
        assertTrue(Futures.manifestDestiny(g, cur(g), "865"));
        assertFalse(StateOps.canFelony(g, cur(g)));
        assertTrue(ViewModel.of(g).free.get("claimJump").ok());
        rpc(g, "actions.claimJump", "[]");
        assertEquals(0, StateOps.site(g, "865").claim);
        // without the Future, or on a Site it does not name, the Felony rule stands
        GameState n = jumpWorld("865", false);
        assertThrows(RuleError.class, () -> rpc(n, "actions.claimJump", "[]"));
        assertFalse(ViewModel.of(n).free.containsKey("claimJump"));
        GameState o = jumpWorld("333", true);
        assertThrows(RuleError.class, () -> rpc(o, "actions.claimJump", "[]"));
        // the other limits remain: an industrialized Claim cannot be jumped
        GameState f = jumpWorld("865", true);
        StateOps.site(f, "865").factory = true;
        assertThrows(RuleError.class, () -> rpc(f, "actions.claimJump", "[]"));
        // Triton, Mercury, a centaur and a trojan Site are named by their Futures
        GameState t = game();
        Stack fr = Stack.at("90");
        fr.cards.add(card(t, "M2C190", "p"));   // Dyson Bubble: Mercury
        cur(t).stacks.out1 = fr;
        assertTrue(Futures.manifestDestiny(t, cur(t), "345"));
        assertFalse(Futures.manifestDestiny(t, cur(t), "865"));
    }

    @Test
    void thePoliticsAndStockRulesOfAWarAreNotInAGameWithoutFutures() {
        GameState g = StateOps.newGame(1, 4, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)), List.of("m0", "m1", "m2"));
        assertNull(g.war);
        assertNull(g.warOver);
        assertNull(ViewModel.of(g).futures);
        Score s = Events.score(g, 0);
        assertEquals(0, s.stock);
    }
}
