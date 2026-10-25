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

/** Module 0 part 3: the Laws in force per player, Lobby, the Law effects and the Dirtside discard ban. */
class LawsTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    /** Players A (white, honor), B (yellow, unity), C (purple, authority); the current player is player 0 with an empty assembly. */
    private static GameState game(String... modules) {
        GameState g = StateOps.newGame(5, 4, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0), new StateOps.PlayerConfig("C", "CP", 0)), List.of(modules));
        g.current = 0;
        g.firstPlayer = 2;
        if (g.assembly != null) for (String id : Politics.ids()) Arrays.fill(g.assembly.delegates.get(id), 0);
        return g;
    }

    private static Player cur(GameState g) { return g.players.get(g.current); }

    private static void add(GameState g, int pi, String id, int n) { for (int i = 0; i < n; i++) Politics.addDelegate(g, pi, id); }

    private static void rpc(GameState g, String name, String json) { Rpc.call(g, name, JsonParser.parseString(json).getAsJsonArray()); }

    private static CardInst inst(GameState g, String id, String side) { return CardInst.patent(id, side, Operations.newUid(g)); }

    /* ---------------------------------------------------------------------------------------------- laws in force */

    @Test
    void theStarsLawIsInForceExceptInAnarchy() {
        GameState g = game("m0");
        g.assembly.law = "honor";
        assertEquals("star", Politics.lawHow(g, 0, "honor"));
        assertEquals(List.of("honor"), Politics.lawsInForce(g, 1));
        assertNull(Politics.lawHow(g, 0, "freedom"));
        g.anarchy = true;
        assertEquals(List.of(), Politics.lawsInForce(g, 0), "Lawlessness: the star stays, its Law is inactive");
        assertEquals("honor", g.assembly.law);
    }

    @Test
    void theUnGeneralAssemblyActivatesEveryOtherIdeologyWithTwoDelegates() {
        GameState g = game("m0");
        g.assembly.law = "unity";
        add(g, 0, "honor", 2);
        add(g, 1, "freedom", 1);
        add(g, 1, "equality", 1);
        add(g, 2, "equality", 1);
        add(g, 0, "unity", 3);
        assertEquals(List.of("honor", "unity", "equality"), List.of("honor", "unity", "equality").stream().filter(id -> Politics.lawInForce(g, 1, id)).toList());
        assertEquals("unity", Politics.lawHow(g, 1, "honor"));
        assertFalse(Politics.lawInForce(g, 1, "freedom"), "one delegate is not enough");
        assertEquals(List.of("honor", "unity", "equality"), Politics.lawsInForce(g, 2), "for every player");
        g.anarchy = true;
        assertEquals(List.of(), Politics.lawsInForce(g, 0));
        // without the UN General Assembly as the Active Law the 2+ rule does nothing
        g.anarchy = false;
        g.assembly.law = "authority";
        assertEquals(List.of("authority"), Politics.lawsInForce(g, 0));
    }

    @Test
    void aLobbiedLawIsInForceOnlyForTheLobbyistOnTheirTurnAndAlsoInAnarchy() {
        GameState g = game("m0");
        g.assembly.law = "honor";
        add(g, 0, "freedom", 1);
        g.anarchy = true;
        rpc(g, "politics.lobby", "[\"freedom\"]");
        assertTrue(Politics.lawInForce(g, 0, "freedom"));
        assertFalse(Politics.lawInForce(g, 1, "freedom"), "nobody else gets it");
        assertEquals("lobbied", Politics.lawHow(g, 0, "freedom"));
        assertEquals(List.of("freedom"), ViewModel.of(g).politics.activeLaws());
        assertEquals("lobbied", ViewModel.of(g).politics.lawHow().get("freedom"));
        g.current = 1;
        g.turn = com.hf4all.game.model.Turn.fresh();
        assertFalse(Politics.lawInForce(g, 0, "freedom"), "a new Turn: the lobbying is over");
        assertFalse(Politics.lawInForce(g, 1, "freedom"));
    }

    /* ---------------------------------------------------------------------------------------------- lobby */

    @Test
    void lobbyCostsAnAquaAndADelegateOnceAndTalliesAfterwards() {
        GameState g = game("m0");
        g.assembly.law = "honor";
        add(g, 0, "freedom", 1);
        add(g, 0, "equality", 1);
        add(g, 1, "honor", 1);
        int aquas = cur(g).aquas;
        rpc(g, "politics.lobby", "[\"freedom\"]");
        assertEquals(aquas - 1, cur(g).aquas);
        assertEquals(0, Politics.count(g, "freedom", 0));
        assertEquals("freedom", g.turn.lobbied);
        assertThrows(RuleError.class, () -> rpc(g, "politics.lobby", "[\"equality\"]"), "once per Turn");
        assertEquals("honor", g.assembly.law, "honor still leads 1:1:0, the star may stay - tally ran");
        assertNotNull(g.pending, "the tally after the discard: honor 1 ties equality 1");
        assertEquals(List.of("honor", "equality"), g.pending.stacks);
    }

    @Test
    void lobbyOnlyForAnInactiveLawOfAnIdeologyWithYourDelegate() {
        GameState g = game("m0");
        g.assembly.law = "honor";
        add(g, 0, "honor", 1);
        add(g, 0, "freedom", 1);
        add(g, 0, "centrist", 1);
        assertThrows(RuleError.class, () -> rpc(g, "politics.lobby", "[\"honor\"]"), "already in force");
        assertThrows(RuleError.class, () -> rpc(g, "politics.lobby", "[\"unity\"]"), "no delegate there");
        assertTrue(Politics.lobbyBlock(g, 0, "centrist").contains("pad explosion"));
        assertThrows(RuleError.class, () -> rpc(g, "politics.lobby", "[\"centrist\"]"), "Mishap Insurance only in a pad explosion");
        assertNull(Politics.lobbyBlock(g, 0, "freedom"));
        assertEquals(List.of("freedom"), ViewModel.of(g).politics.lobbyable());
        cur(g).aquas = 0;
        assertThrows(RuleError.class, () -> rpc(g, "politics.lobby", "[\"freedom\"]"), "costs 1 Aqua");
        assertNotNull(ViewModel.of(g).politics.lobbyBlock());
        assertNull(g.turn.lobbied);
        // a lobbied Law that is also another's UN law is refused as in force
        GameState u = game("m0");
        u.assembly.law = "unity";
        add(u, 0, "freedom", 2);
        assertThrows(RuleError.class, () -> rpc(u, "politics.lobby", "[\"freedom\"]"), "in force by the UN General Assembly");
    }

    @Test
    void noLobbyingUnderTheUnGeneralAssemblyButAnarchyAllowsIt() {
        GameState g = game("m0");
        g.assembly.law = "unity";
        add(g, 0, "freedom", 1);
        add(g, 0, "unity", 1);
        assertTrue(Politics.lobbyBlockAny(g, 0).contains("UN General Assembly"));
        assertThrows(RuleError.class, () -> rpc(g, "politics.lobby", "[\"freedom\"]"));
        g.anarchy = true;
        assertNull(Politics.lobbyBlock(g, 0, "freedom"), "in Anarchy the UN General Assembly is no Law in force");
        rpc(g, "politics.lobby", "[\"freedom\"]");
        assertTrue(Politics.lawInForce(g, 0, "freedom"));
    }

    @Test
    void lobbyBelongsToModule0() {
        GameState g = game();
        assertThrows(RuleError.class, () -> rpc(g, "politics.lobby", "[\"freedom\"]"));
    }

    /* ---------------------------------------------------------------------------------------------- Free Trade Act */

    @Test
    void theFreeTradeActSellsTwoCardsForFiveAquas() {
        GameState g = game("m0");
        g.assembly.law = "freedom";
        Player p = cur(g);
        p.hand.add("CT044");
        p.hand.add("CT045");
        p.hand.add("CT046");
        int aquas = p.aquas;
        assertThrows(RuleError.class, () -> rpc(g, "ops.sellHand", "[0, 0]"), "two different cards");
        rpc(g, "ops.sellHand", "[0, 2]");
        assertEquals(aquas + 5, p.aquas);
        assertEquals(List.of("CT045"), p.hand);
        assertEquals("freeMarket", g.turn.op);
        // a plain sale stays 3 Aquas
        GameState h = game("m0");
        h.assembly.law = "freedom";
        cur(h).hand.add("CT044");
        int a = cur(h).aquas;
        rpc(h, "ops.sellHand", "[0]");
        assertEquals(a + 3, cur(h).aquas);
        // and without the Law two cards are refused
        GameState k = game("m0");
        k.assembly.law = "honor";
        cur(k).hand.addAll(List.of("CT044", "CT045"));
        assertThrows(RuleError.class, () -> rpc(k, "ops.sellHand", "[0, 1]"));
        assertEquals(2, cur(k).hand.size());
    }

    /* ---------------------------------------------------------------------------------------------- Research Grants */

    @Test
    void researchGrantsReplaceTheAuctionWithAOneAquaPurchase() {
        GameState g = game("m0");
        g.assembly.law = "equality";
        Player p = cur(g);
        for (int i = 0; i < 4; i++) p.hand.add("CT04" + (4 + i));   // the academia limit would forbid an auction
        String top = g.decks.get("thruster").get(0);
        int aquas = p.aquas, deck = g.decks.get("thruster").size();
        assertTrue(ViewModel.of(g).politics.grants());
        rpc(g, "ops.startAuction", "[\"thruster\"]");
        assertNull(g.pending, "no auction");
        assertEquals(aquas - 1, p.aquas);
        assertEquals(5, p.hand.size());
        assertEquals(top, p.hand.get(4));
        assertEquals(deck - 1, g.decks.get("thruster").size(), "no bonus supports");
        assertEquals("auction", g.turn.op);
        assertThrows(RuleError.class, () -> rpc(g, "ops.startAuction", "[\"thruster\"]"), "one Operation");
        // without a free Aqua nothing happens
        GameState h = game("m0");
        h.assembly.law = "equality";
        cur(h).aquas = 0;
        assertThrows(RuleError.class, () -> rpc(h, "ops.startAuction", "[\"thruster\"]"));
        assertNull(h.turn.op);
        // a Law that is not in force: the normal auction
        GameState k = game("m0");
        k.assembly.law = "honor";
        rpc(k, "ops.startAuction", "[\"thruster\"]");
        assertEquals("auction", k.pending.type);
    }

    @Test
    void researchGrantsAlsoReplaceSolitaireResearch() {
        GameState g = StateOps.newGame(5, 4, List.of(new StateOps.PlayerConfig("A", "CW", 0)), List.of("m0"));
        g.assembly.law = "equality";
        Player p = cur(g);
        for (int i = 0; i < 4; i++) p.hand.add("CT04" + (4 + i));
        int aquas = p.aquas;
        int handBefore = p.hand.size();
        rpc(g, "ops.research", "[\"thruster\"]");
        assertEquals(aquas - 1, p.aquas, "1 Aqua in total, whatever the bonus supports would have cost");
        assertEquals(handBefore + 1, p.hand.size(), "one card, no academia limit");
    }

    /* ---------------------------------------------------------------------------------------------- Freedom To Roam Treaty */

    @Test
    void theTreatyReplacesTheOwnersPermissionForPromotionAtAnOpponentsColony() {
        GameState g = game("m0", "m1");
        g.assembly.law = "individuality";
        Player p = cur(g);
        Site s = StateOps.site(g, "114");
        s.claim = 1;
        s.factory = true;
        s.colony = true;
        Stack out = Stack.at("114");
        CardInst gw = inst(g, "M1W159", "b");
        out.cards.add(gw);
        p.stacks.out1 = out;
        assertEquals(1, Promotion.options(g).size());
        Promotion.promote(g, 0, null);
        assertEquals("p", gw.side);
        assertTrue(g.log.stream().anyMatch(l -> l.text.contains("Freedom To Roam Treaty")));
        // without the Law the same needs the owner's permission
        GameState h = game("m0", "m1");
        h.assembly.law = "honor";
        Site t = StateOps.site(h, "114");
        t.claim = 1;
        t.factory = true;
        t.colony = true;
        Stack o2 = Stack.at("114");
        o2.cards.add(inst(h, "M1W159", "b"));
        cur(h).stacks.out1 = o2;
        assertThrows(RuleError.class, () -> Promotion.promote(h, 0, null));
        // and a lobbied treaty works as well
        add(h, 0, "individuality", 1);
        rpc(h, "politics.lobby", "[\"individuality\"]");
        Promotion.promote(h, 0, null);
        assertEquals("p", o2.cards.get(0).side);
    }

    @Test
    void theTreatyLetsAFactoryRefuelAtAnOpponentsFactoryWithoutPermission() {
        GameState g = game("m0");
        g.assembly.law = "individuality";
        String node = null;
        for (var n : GameData.get().map.nodes().values()) if (n.isSite() && "H".equals(n.spec) && n.syn == null && !n.z.equals("neptune")) { node = n.id; break; }
        Site s = StateOps.site(g, node);
        s.claim = 1;
        s.factory = true;
        Player p = cur(g);
        p.privilege = "none";
        Stack out = Stack.at(node);
        out.cards.add(inst(g, "CF073", "b"));
        p.stacks.out1 = out;
        List<Operations.RefuelOpt> opts = Operations.refuelOptions(g);
        int idx = -1;
        for (int i = 0; i < opts.size(); i++) if ("factory".equals(opts.get(i).kind) && opts.get(i).grade == null) idx = i;
        assertTrue(idx >= 0);
        assertEquals(Integer.valueOf(1), opts.get(idx).owner);
        int fts = out.ftsOr0();
        Operations.refuel(g, idx, "out1", false, null);
        assertTrue(out.ftsOr0() > fts, "refuelled without the owner's permission");
        g.turn.op = null;
        g.assembly.law = "honor";
        out.fts = 0;
        int j = idx;
        assertThrows(RuleError.class, () -> Operations.refuel(g, j, "out1", false, null), "without the Law the permission is needed again");
    }

    /* ---------------------------------------------------------------------------------------------- Dirtside discard ban */

    @Test
    void aDirtsideFactoryCanNeverBeDiscarded() {
        GameState g = StateOps.newGame(11, 4, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)), List.of("m2"));
        Player p = cur(g);
        Site s = StateOps.site(g, "260");
        s.factory = true;
        s.claim = p.idx;
        Stack b = Stack.at("152");
        b.cards.add(inst(g, "M2B170", "w"));
        b.cards.add(inst(g, "CG105", "b"));
        b.cards.add(inst(g, "CD092", "w"));
        p.stacks.kalpana = b;
        StateOps.syncFuelDry(p, "kalpana");
        BernalStack.anchor(g, "kalpana", false);
        assertEquals(1, BernalStack.dirtsides(g).size());
        RuleError e = assertThrows(RuleError.class, () -> rpc(g, "actions.discardFactory", "[\"260\"]"));
        assertTrue(e.getMessage().contains("Dirtside"), e.getMessage());
        assertTrue(s.factory);
        // an ordinary Factory is still discarded
        Site o = StateOps.site(g, "333");
        o.factory = true;
        o.claim = p.idx;
        rpc(g, "actions.discardFactory", "[\"333\"]");
        assertFalse(o.factory);
    }
}
