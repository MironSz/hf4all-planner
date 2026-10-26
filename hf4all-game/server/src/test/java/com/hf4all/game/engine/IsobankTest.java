package com.hf4all.game.engine;

import com.hf4all.game.TestSupport;
import com.hf4all.game.api.ViewModel;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.ContractRec;
import com.hf4all.game.model.Enterprise;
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

/** Module 4 - Exodus, part 5: isotope monetization, the isobank, FINAO in Isotopes, the Blue/Gold exchange and the Exodus contracts (4A6f, 4A7j-k, 4B1, 4D1, 4D2). */
class IsobankTest {

    private static final String GEN = "CG105", RAD = "CD092", LOFSTROM = "M2B175", CYCLER = "91";

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState game() {
        List<StateOps.PlayerConfig> ps = new ArrayList<>();
        for (String c : new String[] {"CW", "CY", "CP"}) ps.add(new StateOps.PlayerConfig(null, c, 0));
        GameState g = StateOps.newGame(11, 4, ps, List.of("m0", "m1", "m2", "m4"), false, true);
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
    private static GameState factoryWorld() {
        GameState g = game();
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

    private static String factorySite(GameState g) { return g.players.get(0).stacks.out1.node; }

    /** An Anchored Home Bernal of the player at the Cycler with the Bank there. */
    private static Stack bernal(GameState g, Player p, String key, String id, String node) {
        Stack s = Stack.at(node);
        s.cards.add(card(g, id, "w"));
        s.cards.add(card(g, GEN, "b"));
        s.cards.add(card(g, RAD, "w"));
        p.stacks.set(key, s);
        StateOps.syncFuelDry(p, key);
        return s;
    }

    private static void monetize(GameState g) {
        Player p = g.players.get(0);
        Stack b = Stack.at(CYCLER);
        b.cards.add(card(g, "M2B170", "w"));
        b.anchored = Operations.newUid(g);
        p.stacks.kalpana = b;
        Isobank.monetizeBernal(g, p, "kalpana");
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

    @Test
    void theFirstIsotopeOfAFactoryRefuelFoundsTheIsobankAtTheFactory() {
        GameState g = factoryWorld();
        Player p = g.players.get(0);
        assertNull(g.isobank);
        assertNotEquals(Boolean.TRUE, g.contracts.exodusOpen);
        var opts = Operations.refuelOptions(g);
        int idx = -1;
        for (int i = 0; i < opts.size(); i++) if ("isotope".equals(opts.get(i).grade) && factorySite(g).equals(opts.get(i).node)) idx = i;
        assertTrue(idx >= 0, "an isotope factory refuel at the isostandard Factory");
        Operations.refuel(g, idx, "out1", false, null);
        assertNotNull(g.isobank);
        assertEquals("factory", g.isobank.kind);
        assertEquals(factorySite(g), g.isobank.node);
        assertEquals(0, g.isobank.cube);
        assertEquals(1, g.isobank.vaults[0], "the bead that creates the isobank is in the isovault of their colour (4D2b)");
        assertEquals(0, p.stacks.out1.isoFtsOr0(), "the one Isotope produced became the isovault's");
        assertEquals(Boolean.TRUE, g.contracts.exodusOpen, "the Exodus deck is unlocked (4D2c)");
        assertTrue(ViewModel.of(g).isobank != null);
    }

    @Test
    void anchoringAMonetizationHomeBernalMakesItTheIsobankAndItsOwnerTheIsobanker() {
        GameState g = game();
        Player p = g.players.get(0);
        bernal(g, p, "kalpana", LOFSTROM, CYCLER);
        rig(g, 4);
        BernalStack.anchor(g, "kalpana", false);
        assertNotNull(g.isobank);
        assertEquals("bernal", g.isobank.kind);
        assertEquals(0, g.isobank.banker);
        assertEquals("kalpana", g.isobank.key);
        assertEquals(1, g.isobank.vaults[0], "from the Pool");
        assertTrue(Isobank.isobanker(g, p));
        assertEquals(4, Isobank.medallionVp(g, 0));
        assertEquals(0, Isobank.medallionVp(g, 1));
        // the isobank Bernal is never voluntarily decommissioned or unanchored
        assertThrows(RuleError.class, () -> BernalStack.unanchor(g, "kalpana", 0));
        assertThrows(RuleError.class, () -> Actions.voluntaryDecommission(g, "kalpana", 0));
        // a second Monetization Bernal changes nothing
        Isobank.monetizeBernal(g, g.players.get(1), "kalpana");
        assertEquals(0, g.isobank.banker);
    }

    @Test
    void finaoCostsOneIsotopeFromTheIsovaultToTheSpeculatorsAfterMonetization() {
        GameState g = game();
        monetize(g);
        Player p = g.players.get(0);
        g.isobank.vaults[0] = 3;
        p.aquas = 50;
        assertEquals(1, Actions.finaoCost(g, p));
        assertEquals(1, Actions.epicFinaoCost(g, p));
        assertEquals(3, Actions.finaoPurse(g, p), "Aquas are not accepted: only the isovault");
        Actions.payFinao(g, p, 1);
        assertEquals(2, g.isobank.vaults[0]);
        assertEquals(1, g.isobank.speculator);
        assertEquals(50, p.aquas);
        // Isotopes at the Bank pay only with an Ability that halves the FINAO cost (Siren)
        g.isobank.vaults[0] = 0;
        Isobank.addBank(p, 2);
        assertEquals(0, Actions.finaoPurse(g, p));
        assertThrows(RuleError.class, () -> Actions.payFinao(g, p, 1));
        p.stacks.leo.cards.add(card(g, "M2C181", "p")); // Siren Cybernautics / Josephson Implants
        assertEquals(2, Actions.finaoPurse(g, p));
        Actions.payFinao(g, p, 1);
        assertEquals(1, Isobank.bank(p));
        assertEquals(2, g.isobank.speculator);
        // the jars augmentation: an Isotope anywhere
        GameState h = game();
        monetize(h);
        Player q = h.players.get(0);
        Stack out = Stack.at("152");
        out.cards.add(card(h, "CD092", "w"));
        out.isoFts = 2;
        q.stacks.out1 = out;
        CardInst c = card(h, "M2C181", "w");
        c.aug = new ArrayList<>(List.of("jars:b"));
        q.stacks.leo.cards.add(c);
        h.isobank.vaults[0] = 0;
        assertEquals(2, Actions.finaoPurse(h, q));
        Actions.payFinao(h, q, 1);
        assertEquals(1, out.isoFtsOr0());
        assertEquals(1, h.isobank.speculator);
    }

    @Test
    void aHazardRollPaidWithFinaoUsesTheIsotope() {
        GameState g = game();
        monetize(g);
        Player p = g.players.get(0);
        Stack r = Stack.at("152");
        r.cards.add(card(g, RAD, "w"));
        p.stacks.rocket = r;
        g.isobank.vaults[0] = 1;
        var h = Actions.hazardRoll(g, 0, "rocket", true, "test");
        assertTrue(h.finao());
        assertEquals(0, g.isobank.vaults[0]);
        assertEquals(1, g.isobank.speculator);
        assertThrows(RuleError.class, () -> Actions.hazardRoll(g, 0, "rocket", true, "test"));
    }

    @Test
    void theBlueGoldExchangeIsOnceATurnAndTheCartelRaisesTheRate() {
        GameState g = game();
        monetize(g);
        Player p = g.players.get(0);
        Isobank.addBank(p, 2);
        p.aquas = 5;
        Isobank.exchange(g, "sell");
        assertEquals(15, p.aquas);
        assertEquals(1, Isobank.bank(p));
        assertThrows(RuleError.class, () -> Isobank.exchange(g, "sell"), "once a Turn");
        g.turn.exchanged = null;
        g.isobank.speculator = 1;
        Isobank.exchange(g, "buy");
        assertEquals(5, p.aquas);
        assertEquals(2, g.isobank.vaults[0]);
        assertEquals(0, g.isobank.speculator);
        // Isotope Cartel: 12 Aquas for every player
        GameState h = game();
        monetize(h);
        Player q = h.players.get(0);
        Player.Star star = new Player.Star();
        star.future = "isotope cartel";
        star.card = "M4B261";
        star.uid = 1;
        q.stars = new ArrayList<>(List.of(star));
        Isobank.addBank(q, 1);
        q.aquas = 0;
        assertEquals(12, Isobank.rate(h));
        Isobank.exchange(h, "sell");
        assertEquals(12, q.aquas);
    }

    @Test
    void isotopesAtTheBankPayAuctionsAndNegotiations() {
        GameState g = game();
        monetize(g);
        Player p = g.players.get(0), o = g.players.get(1);
        Isobank.addBank(p, 3);
        p.aquas = 4;
        int oa = o.aquas;
        assertEquals(34, Isobank.funds(g, p));
        Isobank.pay(g, p, o, 13);
        assertEquals(1, p.aquas, "the 4 Aquas first, then 1 Isotope (10) covers the rest 9, giving 1 Aqua change");
        assertEquals(2, Isobank.bank(p));
        assertEquals(oa + 4, o.aquas, "the payee got the Aquas");
        assertEquals(1, Isobank.bank(o), "and the Isotope");
        assertThrows(RuleError.class, () -> Isobank.pay(g, p, null, 100));
        // Negotiations: Bank Isotopes and isovault Isotopes between players
        Negotiation.giveIsotopes(g, 0, 1, 1);
        assertEquals(1, Isobank.bank(p));
        assertEquals(2, Isobank.bank(o));
        g.isobank.vaults[0] = 2;
        Negotiation.giveVault(g, 0, 2, 2);
        assertEquals(0, g.isobank.vaults[0]);
        assertEquals(2, g.isobank.vaults[2]);
        assertThrows(RuleError.class, () -> Negotiation.giveVault(g, 0, 2, 1));
    }

    @Test
    void depositsGoToTheIsovaultAndWithdrawalsOnlyFuelAGwThrusterOfTheIsostandard() {
        GameState g = factoryWorld();
        Player p = g.players.get(0);
        g.isobank = new com.hf4all.game.model.IsobankState(3);
        g.isobank.kind = "factory";
        g.isobank.node = factorySite(g);
        g.isobank.cube = 0;
        Stack out = p.stacks.out1;
        out.isoFts = 3;
        Isobank.deposit(g, "out1", 2);
        assertEquals(2, g.isobank.vaults[0]);
        assertEquals(1, out.isoFtsOr0());
        assertThrows(RuleError.class, () -> Isobank.deposit(g, "out1", 5), "not that many");
        // a stack elsewhere cannot deposit
        Stack away = Stack.at("152");
        away.cards.add(card(g, RAD, "w"));
        away.isoFts = 1;
        p.stacks.out2 = away;
        assertThrows(RuleError.class, () -> Isobank.deposit(g, "out2", 1));
        // withdrawal: only to fuel a GW/TW thruster of the isostandard in a stack at the isobank
        assertThrows(RuleError.class, () -> Isobank.withdraw(g, "out1", 1));
        String gw = null;
        for (var d : GameData.get().cards.deck("gw")) if (d.b != null && "M".equals(d.b.spec)) { gw = d.id; break; }
        assertNotNull(gw);
        out.cards.add(card(g, gw, "b"));
        Isobank.withdraw(g, "out1", 2);
        assertEquals(0, g.isobank.vaults[0]);
        assertEquals(3, out.isoFtsOr0());
    }

    @Test
    void aBernalAnchoredWithTheIsobankFactoryAsADirtsideBecomesTheIsobankAndInvoluntaryUnanchoringMovesItBack() {
        GameState g = game();
        Player p = g.players.get(0);
        String site = null, near = null;
        for (var n : GameData.get().map.nodes().values()) {
            if (!n.isSite() && !BernalStack.isHomeOrbit(n.id) && n.t.equals("lagrange") && n.haz == null && n.land == 0) {
                for (String s : GameData.get().map.adjacentSites(n.id)) if (!Operations.isLuna(s)) { near = n.id; site = s; break; }
            }
            if (near != null) break;
        }
        assertNotNull(near);
        Site st = StateOps.site(g, site);
        st.claim = 1;
        st.factory = true;
        g.isobank = new com.hf4all.game.model.IsobankState(3);
        g.isobank.kind = "factory";
        g.isobank.node = site;
        g.isobank.cube = 1;
        Stack s = bernal(g, p, "stanford", "M2B170", near);
        BernalStack.anchor(g, "stanford", false);
        assertTrue(BernalStack.isAnchored(s), "anchored next to the isobank Factory");
        assertEquals("bernal", g.isobank.kind);
        assertEquals(0, g.isobank.banker);
        assertEquals(near, g.isobank.node);
        // the Bernal loses its Dirtsides and is unanchored involuntarily (2B6f): the isobank has no Dirtside to go to
        st.factory = false;
        BernalStack.checkDirtsides(g);
        assertFalse(BernalStack.isAnchored(s));
        assertNull(g.isobank.kind, "no isobank until a new one is founded (4D2h)");
        assertTrue(p.hand.contains("M2B170"), "the isobank Bernal card was Decommissioned (4D2h)");
        assertEquals(0, g.isobank.banker, "the isobanker keeps the role");
    }

    @Test
    void theIsobankerKeepsThePrivilegeAndProfitsWithoutAHomeBernal() {
        GameState g = game();
        Player p = g.players.get(0);
        assertFalse(StateOps.privilegeActive(g, p, p.privilege), "locked without a Home Bernal");
        g.isobank = new com.hf4all.game.model.IsobankState(3);
        g.isobank.kind = "bernal";
        g.isobank.banker = 0;
        g.isobank.key = "kalpana";
        assertTrue(StateOps.privilegeActive(g, p, p.privilege), "4D2g");
        int a = p.aquas;
        StateOps.beginTurn(g, 0);
        assertEquals(a + 1, p.aquas, "the Bernal profits");
    }

    @Test
    void scoringGivesTheIsobankerMedallion() {
        GameState g = game();
        monetize(g);
        Score s0 = Events.score(g, 0), s1 = Events.score(g, 1);
        assertEquals(4, s0.contracts - s1.contracts);
    }

    private static void when(GameState g, Player p, String id, String side, String key, String node) {
        ContractRec r = new ContractRec();
        r.id = id;
        r.side = side;
        Contracts.whenFulfilling(g, p, r, Contracts.side(id, side), key, node);
    }

    @Test
    void exodusContractsGiveThreeIsotopesAtTheBankOrTheSite() {
        GameState g = game();
        monetize(g);
        Player p = g.players.get(0);
        Stack out = Stack.at("152");
        out.cards.add(card(g, RAD, "w"));
        p.stacks.out1 = out;
        when(g, p, "M4N253", "f", "out1", "152");   // Atmospheric Iso-Refinery: at your Bank
        assertEquals(3, Isobank.bank(p));
        when(g, p, "M4N253", "r", "out1", "152");   // Isotope Fueling Station: at this Site
        assertEquals(3, out.isoFtsOr0());
        assertEquals(3, Isobank.bank(p));
        when(g, p, "M4N255", "r", "out1", "152");   // TW Evaluation Committee: and 2 delegates
        assertEquals("contractDelegates", g.pending.type);
        g.pending = null;
        when(g, p, "M4N256", "r", "out1", "152");   // Life Support Test Protocol: may discard a Colonist
        assertEquals(9, out.isoFtsOr0(), "3 + 3 + 3 at this Site");
        p.stacks.leo.cards.add(card(g, "M2C181", "w"));
        when(g, p, "M4N256", "r", "out1", "152");
        assertEquals("contractDiscard", g.pending.type);
        Contracts.resolveDiscard(g, null);
        assertNull(g.pending);
        // Life Support Reconfig Team: swap the Bernal cards
        Player q = g.players.get(1);
        bernal(g, q, "kalpana", "M2B170", "152");
        bernal(g, q, "stanford", "M2B171", "257");
        when(g, q, "M4N256", "f", null, "152");
        assertEquals("contractSwap", g.pending.type);
        Contracts.resolveSwap(g, true);
        assertEquals("M2B171", q.stacks.kalpana.cards.get(0).id);
        assertEquals("M2B170", q.stacks.stanford.cards.get(0).id);
        assertEquals(3, Isobank.bank(q));
    }

    @Test
    void wardenProvingGroundPromotesTheFreighterOrGivesAMobileFactory() {
        GameState g = game();
        monetize(g);
        Player p = g.players.get(0);
        Stack f = Stack.at("152");
        f.cards.add(card(g, "M1F163", "b"));
        p.stacks.freighter = f;
        when(g, p, "M4N257", "r", "freighter", "152");
        assertEquals("contractWarden", g.pending.type);
        assertEquals(List.of("promote"), g.pending.stacks);
        assertThrows(RuleError.class, () -> Contracts.resolveWarden(g, "mobile"));
        Contracts.resolveWarden(g, "promote");
        assertEquals("p", f.cards.get(0).side);
        assertEquals(3, Isobank.bank(p));
    }

    @Test
    void theIsobankDestinationsAndTheirWhenFulfilling() {
        GameState g = game();
        monetize(g);
        Player p = g.players.get(0), o = g.players.get(1);
        // Refugees: the isobanker suffers budget cuts
        o.hand.add(g.decks.get("thruster").remove(0));
        when(g, p, "M4N250", "r", null, CYCLER);
        assertNull(g.pending, "the isobanker is player 0 with no patent card");
        g.isobank.banker = 1;
        when(g, p, "M4N250", "r", null, CYCLER);
        assertEquals("budgetCuts", g.pending.type);
        g.pending = null;
        // Cyborg Transhumans: decommission a Colocated augmented Colonist
        CardInst c = card(g, "M2C181", "w");
        c.aug = new ArrayList<>(List.of("goo:f"));
        p.stacks.kalpana.cards.add(c);
        when(g, p, "M4N247", "r", "kalpana", CYCLER);
        assertEquals("contractDiscard", g.pending.type);
        assertThrows(RuleError.class, () -> Contracts.resolveDiscard(g, null), "required");
        Contracts.resolveDiscard(g, String.valueOf(c.uid));
        assertTrue(p.stacks.kalpana.cards.stream().noneMatch(x -> x == c));
        // the destination "the isobank" is the Space of the isobank
        g.isobank.node = CYCLER;
        Stack s = Stack.at(CYCLER);
        p.stacks.out1 = s;
        ContractRec r = new ContractRec();
        r.id = "M4N250";
        r.side = "r";
        r.deadline = 20;
        r.boosted = true;
        p.contract = r;
        s.cards.add(card(g, "M4N250", "r"));
        assertTrue(Contracts.destinationMet(g, p, r, "out1", 0).met());
        s.node = "152";
        assertFalse(Contracts.destinationMet(g, p, r, "out1", 0).met());
    }

    @Test
    void rivalIsobankExchangesAnIsotopeAtYourBernalForSixAquas() {
        GameState g = game();
        monetize(g);
        Player p = g.players.get(0);
        Stack b = bernal(g, p, "stanford", "M2B171", "152");
        b.anchored = Operations.newUid(g);
        Stack out = Stack.at("152");
        out.isoFts = 2;
        out.cards.add(card(g, RAD, "w"));
        p.stacks.out1 = out;
        assertThrows(RuleError.class, () -> Isobank.rival(g, "out1"), "no Rival Isobank contract");
        p.enterprises = new ArrayList<>(List.of(new Enterprise("M4N254", "r")));
        int a = p.aquas;
        Isobank.rival(g, "out1");
        assertEquals(a + 6, p.aquas);
        assertEquals(1, out.isoFtsOr0());
        assertThrows(RuleError.class, () -> Isobank.rival(g, "out1"), "once a Turn");
    }

    @Test
    void claimDisksActAsDelegatesWithTheTwEvaluationCommittee() {
        GameState g = game();
        Player p = g.players.get(0);
        for (int i = 0, need = 7 - Politics.cubesInUse(g, 0); i < need; i++) Politics.addDelegate(g, 0, "freedom");
        assertEquals(0, Politics.cubesFree(g, 0));
        p.enterprises = new ArrayList<>(List.of(new Enterprise("M4N255", "r")));
        assertEquals(16, Politics.cubeLimit(g, 0), "7 cubes and the 9 Claim disks");
        assertEquals(9, Politics.cubesFree(g, 0));
        Politics.addDelegate(g, 0, "freedom");
        assertEquals(1, Politics.diskDelegates(g, 0));
        assertEquals(1, StateOps.claimDisksUsed(g, 0) - StateOps.counts(g, 0).claims());
    }

    @Test
    void twCommanderNeedsEightIsotopesAndMoreThanAnyOpponent() {
        GameState g = game();
        monetize(g);
        Player p = g.players.get(0);
        Stack s = Stack.at("91");
        CardInst cmd = card(g, "M4B265", "p");
        s.cards.add(cmd);
        p.stacks.out1 = s;
        Stack c = Stack.at("91");
        c.cards.add(p.stacks.leo.cards.remove(0));
        p.stacks.out2 = c;
        assertFalse(Futures.evaluate(g, p, "out1", 0, false).ok);
        g.isobank.vaults[0] = 8;
        g.isobank.vaults[1] = 8;
        assertFalse(Futures.evaluate(g, p, "out1", 0, false).ok, "an opponent contributes as much");
        g.isobank.vaults[1] = 7;
        assertTrue(Futures.evaluate(g, p, "out1", 0, false).ok);
        assertEquals(8 + 7 + 0 + g.isobank.speculator, Isobank.isototal(g));
    }

    @Test
    void anOrdinaryGameHasNoIsobank() {
        GameState g = StateOps.newGame(1, 4, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)), List.of("m1", "m2"));
        assertNull(g.isobank);
        assertFalse(Isobank.enabled(g));
        assertNull(ViewModel.of(g).isobank);
        assertEquals(4, Actions.finaoCost(g, g.players.get(0)));
    }

    private static void assertNotEquals(Object a, Object b) { assertTrue(a == null ? b != null : !a.equals(b)); }
}
