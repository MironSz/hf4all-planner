package com.hf4all.game.engine;

import com.google.gson.JsonObject;
import com.hf4all.game.TestSupport;
import com.hf4all.game.api.GameService;
import com.hf4all.game.api.ViewModel;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import com.hf4all.game.store.GameStore;
import com.hf4all.game.store.GameTrace;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The variant "Module 4 without the isobank" ({@code config.noIsobank}): monetization happens, the isobank never exists, FINAO is never paid from an isovault.
 * Each test runs the same situation in an ordinary Module 4 game as well, which must keep the isobank rules.
 */
class NoIsobankVariantTest {

    private static final String GEN = "CG105", RAD = "CD092", LOFSTROM = "M2B175", CYCLER = "91";

    @TempDir Path dir;

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState game(boolean noIsobank) {
        List<StateOps.PlayerConfig> ps = new ArrayList<>();
        for (String c : new String[] {"CW", "CY", "CP"}) ps.add(new StateOps.PlayerConfig(null, c, 0));
        GameState g = StateOps.newGame(11, 4, ps, List.of("m0", "m1", "m2", "m4"), false, true, null, false, noIsobank);
        for (String id : Politics.ids()) Arrays.fill(g.assembly.delegates.get(id), 0);
        g.firstPlayer = 0;
        g.current = 0;
        return g;
    }

    private static CardInst card(GameState g, String id, String side) { return CardInst.patent(id, side, Operations.newUid(g)); }

    private static String site(String spec) {
        for (var n : GameData.get().map.nodes().values()) if (n.isSite() && spec.equals(n.spec) && n.syn == null && n.water == 0 && n.size >= 3 && !Operations.isLuna(n.id)) return n.id;
        throw new IllegalStateException(spec);
    }

    /** Player 0 with an isostandard M, a Factory on an M Site and a stack of theirs there. */
    private static GameState factoryWorld(boolean noIsobank) {
        GameState g = game(noIsobank);
        Player p = g.players.get(0);
        p.isoStd = "M";
        String site = site("M");
        Site st = StateOps.site(g, site);
        st.claim = 0;
        st.factory = true;
        Stack out = Stack.at(site);
        out.cards.add(card(g, "CF070", "w"));
        p.stacks.out1 = out;
        return g;
    }

    private static void refuelIsotope(GameState g) {
        var opts = Operations.refuelOptions(g);
        int idx = -1;
        for (int i = 0; i < opts.size(); i++) if ("isotope".equals(opts.get(i).grade) && g.players.get(0).stacks.out1.node.equals(opts.get(i).node)) idx = i;
        assertTrue(idx >= 0, "an isotope factory refuel at the isostandard Factory");
        Operations.refuel(g, idx, "out1", false, null);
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

    /** Anchor a Lofstrom Loop (a Monetization Home Bernal) for player 0 at the Cycler. */
    private static void anchorLofstrom(GameState g) {
        Player p = g.players.get(0);
        Stack s = Stack.at(CYCLER);
        s.cards.add(card(g, LOFSTROM, "w"));
        s.cards.add(card(g, GEN, "b"));
        s.cards.add(card(g, RAD, "w"));
        p.stacks.set("kalpana", s);
        StateOps.syncFuelDry(p, "kalpana");
        rig(g, 4);
        BernalStack.anchor(g, "kalpana", false);
    }

    @Test
    void theVariantIsAnOptionOfModule4Only() {
        List<StateOps.PlayerConfig> ps = List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0));
        assertThrows(RuleError.class, () -> StateOps.newGame(1, 4, ps, List.of("m0", "m1", "m2"), false, false, null, false, true));
        assertThrows(RuleError.class, () -> StateOps.newGame(1, 4, ps, null, false, false, null, false, true));
        assertEquals(Boolean.TRUE, game(true).config.noIsobank);
        assertNull(game(false).config.noIsobank, "an ordinary Module 4 game carries no flag");
        assertNull(StateOps.newGame(1, 4, ps, List.of("m0", "m4")).config.noIsobank);
        assertFalse(Isobank.noIsobank(game(false)));
        assertTrue(Isobank.noIsobank(game(true)));
    }

    @Test
    void theFirstIsotopeMonetizesButFoundsNoIsobank() {
        GameState g = factoryWorld(true);
        Player p = g.players.get(0);
        refuelIsotope(g);
        assertTrue(Isobank.on(g), "isotope monetization still happens (4D1a)");
        assertNotNull(g.isobank);
        assertNull(g.isobank.kind, "no isobank: no starship chit");
        assertNull(g.isobank.node);
        assertNull(g.isobank.banker);
        assertEquals(0, Isobank.vault(g, 0), "no isovault receives the founding bead");
        assertEquals(1, p.stacks.out1.isoFtsOr0(), "the Isotope produced stays in the stack");
        assertEquals(Boolean.TRUE, g.contracts.exodusOpen, "the Exodus deck unlocks as in full Module 4");
        assertNull(ViewModel.of(g).starship);
        assertFalse(Starship.enabled(g));

        // the ordinary Module 4 game: the same refuel founds the isobank
        GameState h = factoryWorld(false);
        refuelIsotope(h);
        assertEquals("factory", h.isobank.kind);
        assertEquals(1, h.isobank.vaults[0]);
        assertEquals(Boolean.TRUE, h.contracts.exodusOpen);
        assertTrue(Starship.enabled(h));
        assertNotNull(ViewModel.of(h).starship);
    }

    @Test
    void anchoringAMonetizationBernalMakesNoIsobankNorIsobanker() {
        GameState g = game(true);
        anchorLofstrom(g);
        assertTrue(Isobank.on(g));
        assertNull(g.isobank.kind);
        assertNull(g.isobank.banker);
        assertFalse(Isobank.isobanker(g, g.players.get(0)));
        assertFalse(Isobank.isIsobankBernal(g, g.players.get(0), "kalpana"));
        assertEquals(0, Isobank.vault(g, 0), "no Isotope from the Pool");
        assertEquals(0, Isobank.medallionVp(g, 0), "no isobanker medallion");
        assertEquals(Events.score(g, 1).contracts, Events.score(g, 0).contracts);
        assertNull(Starship.score(g, 0));

        GameState h = game(false);
        anchorLofstrom(h);
        assertEquals("bernal", h.isobank.kind);
        assertTrue(Isobank.isobanker(h, h.players.get(0)));
        assertEquals(1, Isobank.vault(h, 0));
        assertEquals(4, Isobank.medallionVp(h, 0));
        assertEquals(4, Events.score(h, 0).contracts - Events.score(h, 1).contracts);
    }

    @Test
    void finaoStaysInAquasAndIsNeverPaidWithIsotopes() {
        GameState g = game(true);
        Player p = g.players.get(0);
        int before = Actions.finaoCost(g, p), epicBefore = Actions.epicFinaoCost(g, p);
        anchorLofstrom(g);
        g.pending = null;
        assertTrue(Isobank.on(g), "monetized");
        p.aquas = 50;
        g.isobank.vaults[0] = 3; // even beads put there by hand do not pay FINAO
        Isobank.addBank(p, 2);
        assertEquals(before, Actions.finaoCost(g, p), "the cost in Aquas does not change");
        assertEquals(epicBefore, Actions.epicFinaoCost(g, p));
        assertEquals("Aqua", Actions.finaoUnit(g));
        assertEquals(50, Actions.finaoPurse(g, p), "only Aquas: no isovault, no Bank Isotopes");
        assertEquals(50, Actions.finaoPurse(g, p, true));
        assertEquals("Aquas", ViewModel.of(g).finao.unit());
        Actions.payFinao(g, p, before);
        assertEquals(50 - before, p.aquas);
        assertEquals(3, g.isobank.vaults[0], "the isovault is untouched");
        assertEquals(2, Isobank.bank(p), "the Bank's Isotopes are untouched");
        assertEquals(0, g.isobank.speculator);
        // a Hazard Roll paid with FINAO takes Aquas
        Stack r = Stack.at("152");
        r.cards.add(card(g, RAD, "w"));
        p.stacks.rocket = r;
        assertTrue(Actions.hazardRoll(g, 0, "rocket", true, "test").finao());
        assertEquals(50 - 2 * before, p.aquas);
        assertEquals(3, g.isobank.vaults[0]);
        assertEquals(2, Isobank.bank(p));
        p.aquas = before - 1;
        assertThrows(RuleError.class, () -> Actions.hazardRoll(g, 0, "rocket", true, "test"), "Isotopes do not make up for missing Aquas");

        // the ordinary Module 4 game: FINAO costs 1 Isotope from the isovault
        GameState h = game(false);
        anchorLofstrom(h);
        Player q = h.players.get(0);
        q.aquas = 50;
        h.isobank.vaults[0] = 3;
        assertEquals(1, Actions.finaoCost(h, q));
        assertEquals("Isotope", Actions.finaoUnit(h));
        assertEquals(3, Actions.finaoPurse(h, q));
        Actions.payFinao(h, q, 1);
        assertEquals(2, h.isobank.vaults[0]);
        assertEquals(1, h.isobank.speculator);
        assertEquals(50, q.aquas);
    }

    @Test
    void thereAreNoIsovaultsToDepositToWithdrawFromOrTrade() {
        GameState g = factoryWorld(true);
        refuelIsotope(g);
        Player p = g.players.get(0);
        p.stacks.out1.isoFts = 3;
        assertTrue(assertThrows(RuleError.class, () -> Isobank.deposit(g, "out1", 1)).getMessage().contains("without the isobank"));
        assertTrue(assertThrows(RuleError.class, () -> Isobank.withdraw(g, "out1", 1)).getMessage().contains("without the isobank"));
        assertEquals(3, p.stacks.out1.isoFtsOr0());
        g.isobank.vaults[0] = 1;
        assertTrue(assertThrows(RuleError.class, () -> Negotiation.giveVault(g, 0, 1, 1)).getMessage().contains("without the isobank"));

        GameState h = factoryWorld(false);
        refuelIsotope(h);
        h.players.get(0).stacks.out1.isoFts = 3;
        Isobank.deposit(h, "out1", 2);
        assertEquals(3, h.isobank.vaults[0], "the founding bead and the two deposited");
    }

    @Test
    void theBlueGoldExchangeStillWorksAndABoughtIsotopeGoesToTheBank() {
        GameState g = game(true);
        Player p = g.players.get(0);
        Stack b = Stack.at(CYCLER);
        b.cards.add(card(g, "M2B170", "w"));
        b.anchored = Operations.newUid(g);
        p.stacks.kalpana = b;
        Isobank.monetizeBernal(g, p, "kalpana");
        assertTrue(Isobank.on(g));
        assertNull(g.isobank.banker);
        Isobank.addBank(p, 1);
        p.aquas = 0;
        Isobank.exchange(g, "sell");
        assertEquals(10, p.aquas);
        assertEquals(0, Isobank.bank(p));
        g.turn.exchanged = null;
        g.isobank.speculator = 1;
        Isobank.exchange(g, "buy");
        assertEquals(0, p.aquas);
        assertEquals(1, Isobank.bank(p));
        assertEquals(0, Isobank.vault(g, 0));
        assertEquals(10, Isobank.funds(g, p), "Isotopes at the Bank are currency (4D1)");
    }

    @Test
    void theContractDecksChangeAsInFullModule4() {
        for (boolean noIsobank : new boolean[] {true, false}) {
            GameState g = game(noIsobank);
            List<String> before = new ArrayList<>(g.contracts.decks.get(Contracts.PAIRS.get(0)));
            assertFalse(Boolean.TRUE.equals(g.contracts.exodusOpen));
            Contracts.isostandardEstablished(g);
            assertEquals(Boolean.TRUE, g.contracts.gold, "the gold flip (4B1b)");
            java.util.Collections.reverse(before);
            assertEquals(before, g.contracts.decks.get(Contracts.PAIRS.get(0)));
        }
    }

    @Test
    void theContractsThatHaveToDoWithTheIsobankLeaveTheGame() {
        GameState g = game(true), h = game(false);
        List<String> inG = new ArrayList<>(), inH = new ArrayList<>();
        for (List<String> d : g.contracts.decks.values()) inG.addAll(d);
        for (List<String> d : h.contracts.decks.values()) inH.addAll(d);
        for (String id : Contracts.NO_ISOBANK_OUT) {
            assertFalse(inG.contains(id), id + " is out of the variant");
            assertTrue(inH.contains(id), id + " stays in full Module 4");
        }
        assertEquals(inH.size() - Contracts.NO_ISOBANK_OUT.size(), inG.size(), "nothing else is taken out");
        assertFalse(g.contracts.exodusSides.containsKey("M4N254"));
        assertTrue(g.contracts.decks.get(Contracts.EXODUS).size() > 0, "the rest of the Exodus deck stays");
    }

    @Test
    void theApiCreatesTheVariantAndTheTraceReplaysIt() {
        GameService svc = new GameService(new GameStore(dir));
        JsonObject cfg = Json.parse("{\"seed\":5,\"cycles\":4,\"modules\":[\"m0\",\"m4\"],\"noIsobank\":true,\"players\":[{\"crew\":\"CW\"},{\"crew\":\"CY\"}]}").getAsJsonObject();
        JsonObject res = svc.create(cfg);
        assertTrue(res.getAsJsonObject("state").getAsJsonObject("config").get("noIsobank").getAsBoolean());
        JsonObject bad = Json.parse("{\"seed\":5,\"cycles\":4,\"modules\":[\"m0\"],\"noIsobank\":true,\"players\":[{\"crew\":\"CW\"},{\"crew\":\"CY\"}]}").getAsJsonObject();
        assertThrows(RuleError.class, () -> svc.create(bad));
        GameState replay = GameTrace.newGame(cfg);
        assertEquals(Boolean.TRUE, replay.config.noIsobank);
    }
}
