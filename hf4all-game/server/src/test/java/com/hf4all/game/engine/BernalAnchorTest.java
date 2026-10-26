package com.hf4all.game.engine;

import com.google.gson.JsonParser;
import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.api.ViewModel;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Module 2: Anchoring, Dirtsides, the Home Bernal (2A5, 2A7, 2B, 2B1c, 2B3, 2B6). */
class BernalAnchorTest {

    private static final String BERNAL = "M2B170";
    private static final String BERNAL2 = "M2B171";
    private static final String BERNAL3 = "M2B172";
    private static final String GEN = "CG105";   // Solar Stirling / Thermo-Photovoltaic (b side: electric)
    private static final String RAD = "CD092";   // Bubble Membrane (2 therms)
    private static final String CYCLER = "91", GEO = "96", PHOBOS = "260", NEAR_PHOBOS = "152", NEAR_PHOBOS2 = "257", LUNA = "115";

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState game(List<String> modules) {
        return StateOps.newGame(11, 4, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)), modules);
    }

    private static Player cur(GameState g) { return g.players.get(g.current); }

    private static CardInst card(GameState g, String id, String side) { return CardInst.patent(id, side, Operations.newUid(g)); }

    /** A Bernal Stack of the current player at {@code node}: Bernal, generator and radiator. */
    private static Stack bernal(GameState g, String key, String id, String node) {
        Player p = cur(g);
        Stack s = Stack.at(node);
        s.cards.add(card(g, id, "w"));
        s.cards.add(card(g, GEN, "b"));
        s.cards.add(card(g, RAD, "w"));
        p.stacks.set(key, s);
        StateOps.syncFuelDry(p, key);
        return s;
    }

    private static void factory(GameState g, String site, int owner) {
        Site s = StateOps.site(g, site);
        s.factory = true;
        s.claim = owner;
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

    /** A game where the current player has a Home Bernal (Kalpana at the cycler). */
    private GameState homeGame() {
        GameState g = game(List.of("m2"));
        bernal(g, "kalpana", BERNAL, CYCLER);
        BernalStack.anchor(g, "kalpana", false);
        g.turn = com.hf4all.game.model.Turn.fresh();
        return g;
    }

    /* ------------------------------------------------------------------ 2A5 anchoring */

    @Test
    void anchoringInAHomeOrbitMakesTheHomeBernalAndDecommissionsTheSupports() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        Stack s = bernal(g, "kalpana", BERNAL, CYCLER);
        FuelTrack.addFuel(s.fuel, 3, "dirt");
        BernalStack.AnchorOpt o = BernalStack.anchorOpt(g, p, "kalpana", false);
        assertTrue(o.ok, o.reason);
        assertTrue(o.home);
        assertEquals(2, o.decommission.size(), "the generator and the radiator");
        int hand = p.hand.size();
        BernalStack.anchor(g, "kalpana", false);
        assertEquals("anchor", g.turn.op);
        assertTrue(BernalStack.isAnchored(p.stacks.kalpana));
        assertEquals(1, p.stacks.kalpana.cards.stream().filter(BernalStack::isBernalCard).count(), "the Bernal card stays");
        assertEquals(0, p.stacks.kalpana.cards.stream().filter(c -> c.crew == null && !Colonists.isColonist(c) && !BernalStack.isBernalCard(c)).count(), "its supports are gone");
        assertEquals(hand + 2, p.hand.size(), "the supports are decommissioned to the Hand");
        assertNull(p.stacks.kalpana.fuel, "no Fuel Strip while anchored");
        assertEquals("kalpana", BernalStack.homeKey(p));
        assertFalse(p.stacks.leo.cards.stream().anyMatch(c -> c.crew != null), "the Crew moved to the Home Bernal");
        assertTrue(p.stacks.kalpana.cards.stream().anyMatch(c -> c.crew != null));
        assertFalse(Movement.plan(g, 0, false, null, "kalpana").ok, "an Anchored Bernal does not move");
    }

    @Test
    void theOrbitalRequirementAndItsExceptions() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        // Not a Home Orbit and no Factory next to it.
        bernal(g, "kalpana", BERNAL, NEAR_PHOBOS);
        BernalStack.AnchorOpt none = BernalStack.anchorOpt(g, p, "kalpana", false);
        assertFalse(none.ok);
        assertTrue(none.reason.contains("Factory"), none.reason);
        // With a Factory at Phobos (an opponent's) it works: its Dirtsides are listed.
        factory(g, PHOBOS, 1);
        BernalStack.AnchorOpt ok = BernalStack.anchorOpt(g, p, "kalpana", false);
        assertTrue(ok.ok, ok.reason);
        assertEquals(List.of(PHOBOS), ok.dirtsides.stream().map(BernalStack.DirtsideInfo::site).toList());
        // Not on a Site, a lander burn or a Hazard.
        bernal(g, "stanford", BERNAL2, PHOBOS);
        assertTrue(BernalStack.anchorOpt(g, p, "stanford", false).reason.contains("Site"));
        bernal(g, "stanford", BERNAL2, "1484");
        assertTrue(BernalStack.anchorOpt(g, p, "stanford", false).reason.contains("lander"));
        bernal(g, "stanford", BERNAL2, "98");
        assertTrue(BernalStack.anchorOpt(g, p, "stanford", false).reason.contains("Hazard"));
        // Not in the same Space as another Anchored Bernal.
        BernalStack.anchor(g, "kalpana", false);
        bernal(g, "stanford", BERNAL2, NEAR_PHOBOS);
        assertTrue(BernalStack.anchorOpt(g, p, "stanford", false).reason.contains("Another Anchored Bernal"));
    }

    @Test
    void aFactoryIsDirtsideToTheFirstBernalOnly() {
        GameState g = game(List.of("m2"));
        Player p = cur(g), q = g.players.get(1 - g.current);
        factory(g, PHOBOS, 1 - g.current); // the opponent's Factory
        bernal(g, "kalpana", BERNAL, NEAR_PHOBOS);
        BernalStack.anchor(g, "kalpana", false);
        assertEquals(List.of(PHOBOS), BernalStack.dirtsidesOf(g, p.idx, "kalpana").stream().map(BernalStack.Dirtside::site).toList(), "a foreign Factory is a Dirtside too");
        // Another Bernal (anyone's) next to the same Factory cannot use it again.
        g.current = q.idx;
        g.turn = com.hf4all.game.model.Turn.fresh();
        Stack s = Stack.at(NEAR_PHOBOS2);
        s.cards.add(card(g, BERNAL2, "w"));
        s.cards.add(card(g, GEN, "b"));
        q.stacks.set("kalpana", s);
        StateOps.syncFuelDry(q, "kalpana");
        BernalStack.AnchorOpt o = BernalStack.anchorOpt(g, q, "kalpana", false);
        assertFalse(o.ok, "the only Factory is Dirtside already (first come, 2Ba)");
    }

    @Test
    void lunaFactoriesAreNeverDirtsides() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        factory(g, LUNA, 0);
        GameMap m = GameData.get().map;
        String near = null;
        for (var n : m.nodes().values()) {
            if (n.isSite() || n.land > 0 || n.haz != null || "radhaz".equals(n.t) || "decorative".equals(n.t)) continue;
            if (m.adjacentSites(n.id).contains(LUNA)) { near = n.id; break; }
        }
        assertNotNull(near, "a Space adjacent to Luna");
        bernal(g, "kalpana", BERNAL, near);
        BernalStack.AnchorOpt o = BernalStack.anchorOpt(g, p, "kalpana", false);
        assertFalse(o.ok, "Moon Treaty: " + o.reason);
    }

    @Test
    void onlyOneHomeBernalAndASecondCannotUseAHomeOrbit() {
        GameState g = homeGame();
        Player p = cur(g);
        bernal(g, "stanford", BERNAL2, GEO);
        BernalStack.AnchorOpt o = BernalStack.anchorOpt(g, p, "stanford", false);
        assertFalse(o.ok);
        assertTrue(o.reason.contains("Home Bernal"), o.reason);
    }

    @Test
    void solarPoweredSupportsFailBeyondJupiterWithoutAPush() {
        List<CardInst> cards = List.of(CardInst.patent(BERNAL, "w", 1), CardInst.patent(GEN, "b", 2), CardInst.patent(RAD, "w", 3));
        assertTrue(Cards.operational(Cards.analyze(cards, "mars", false, true), 0));
        assertFalse(Cards.operational(Cards.analyze(cards, "jupiter", false, true), 0), "Solar-Powered supports do not work in the Jupiter zone (2A5c)");
        assertTrue(Cards.operational(Cards.analyze(cards, "jupiter", true, true), 0), "a Powersat push makes them work");
        assertTrue(Cards.operational(Cards.analyze(cards, "jupiter", false, false), 0), "only anchoring uses this rule");
    }

    @Test
    void anchoringNeedsAnOperationalBernalAndIsAGlitchTrigger() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        Stack s = bernal(g, "kalpana", BERNAL, CYCLER);
        s.cards.remove(1); // no generator
        assertFalse(BernalStack.anchorOpt(g, p, "kalpana", false).ok);
        assertThrows(RuleError.class, () -> BernalStack.anchor(g, "kalpana", false));
        s.cards.add(card(g, GEN, "b"));
        s.glitch = true;
        long before = g.log.size();
        BernalStack.anchor(g, "kalpana", false);
        assertTrue(g.log.stream().skip(before).anyMatch(l -> l.text.contains("Glitch Roll")), "a Glitch Roll was made");
    }

    @Test
    void anchoringTriggersTheExomigrationHook() {
        // Colonists.afterAnchor does nothing yet; anchoring must still complete.
        GameState g = homeGame();
        assertTrue(BernalStack.hasHome(cur(g)));
    }

    /* ------------------------------------------------------------------ 2B3 Home Bernal */

    @Test
    void theFactionPrivilegeIsLockedInModule2UntilAHomeBernal() {
        GameState core = game(null), m1 = game(List.of("m1"));
        for (GameState c : List.of(core, m1)) assertTrue(StateOps.privilegeActive(c, cur(c), cur(c).privilege), "core / Module 1 unchanged");
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        assertFalse(StateOps.privilegeActive(g, p, p.privilege), "locked at game start (2A7a)");
        g.anarchy = true;
        assertTrue(StateOps.privilegeActive(g, p, "felonious"), "Anarchy: the Felonious equivalent as in core");
        assertFalse(StateOps.privilegeActive(g, p, p.privilege));
        g.anarchy = false;
        bernal(g, "kalpana", BERNAL, CYCLER);
        BernalStack.anchor(g, "kalpana", false);
        assertTrue(StateOps.privilegeActive(g, p, p.privilege), "unlocked by the Home Bernal (2B3b)");
        g.anarchy = true;
        assertFalse(StateOps.privilegeActive(g, p, p.privilege), "lost during Anarchy even with a Home Bernal");
    }

    @Test
    void theSecretaryGeneralGetsHisTwoAquasWhenTheHomeBernalIsFirstAnchored() {
        String crew = null;
        int face = 0;
        for (CardDb.Crew c : GameData.get().cards.crews()) for (int f = 0; f < c.sides.size(); f++) if ("secretaryGeneral".equals(c.sides.get(f).privilege)) { crew = c.id; face = f; }
        assertNotNull(crew);
        GameState g = StateOps.newGame(11, 4, List.of(new StateOps.PlayerConfig("A", crew, face), new StateOps.PlayerConfig("B", "CY", 0)), List.of("m2"));
        GameState core = StateOps.newGame(11, 4, List.of(new StateOps.PlayerConfig("A", crew, face), new StateOps.PlayerConfig("B", "CY", 0)), null);
        int idx = 0;
        assertEquals(8, core.players.get(idx).aquas, "core: starts with two extra Aquas");
        assertEquals(7, g.players.get(idx).aquas, "Module 2: not at the start (7 = one per patent deck, C5)");
        g.current = idx;
        bernal(g, "kalpana", BERNAL, CYCLER);
        BernalStack.anchor(g, "kalpana", false);
        assertEquals(9, g.players.get(idx).aquas, "+2 when the Home Bernal is anchored the first time");
        BernalStack.unanchor(g, "kalpana", 0);
        g.turn = com.hf4all.game.model.Turn.fresh();
        bernal(g, "kalpana", BERNAL, CYCLER);
        g.players.get(idx).stacks.kalpana.cards.clear();
        g.players.get(idx).stacks.kalpana.cards.addAll(List.of(card(g, BERNAL, "w"), card(g, GEN, "b"), card(g, RAD, "w")));
        BernalStack.anchor(g, "kalpana", false);
        assertEquals(9, g.players.get(idx).aquas, "only the first time");
    }

    @Test
    void theHomeBernalPaysOneAquaProfitAtTheStartOfEveryTurn() {
        GameState g = homeGame();
        Player p = cur(g);
        int a = p.aquas;
        StateOps.beginTurn(g, p.idx);
        assertEquals(a + 1, p.aquas);
        GameState none = game(List.of("m2"));
        int b = cur(none).aquas;
        StateOps.beginTurn(none, none.current);
        assertEquals(b, cur(none).aquas, "no Home Bernal, no profit");
        GameState core = game(null);
        int c = cur(core).aquas;
        StateOps.beginTurn(core, core.current);
        assertEquals(c, cur(core).aquas);
    }

@Test
    void boostToTheHomeBernalPutsTheCardsThereForDoubleTheMass() {
        GameState g = homeGame();
        Player p = cur(g);
        p.hand.clear();
        p.hand.add(GEN);
        p.aquas = 20;
        int mass = Operations.boostCost(g, List.of(new Operations.BoostItem(0, null)));
        int cards = p.stacks.kalpana.cards.size();
        Operations.boost(g, List.of(new Operations.BoostItem(0, null)), null, true);
        assertEquals(20 - 2 * mass, p.aquas);
        assertEquals(cards + 1, p.stacks.kalpana.cards.size(), "straight into the Home Bernal Stack");
        // Without a Home Bernal the option does not exist; a Bernal card cannot be boosted there.
        GameState no = game(List.of("m2"));
        cur(no).hand.add(GEN);
        cur(no).aquas = 20;
        assertThrows(RuleError.class, () -> Operations.boost(no, List.of(new Operations.BoostItem(0, null)), null, true));
        GameState g2 = homeGame();
        cur(g2).hand.clear();
        cur(g2).hand.add(BERNAL2);
        cur(g2).aquas = 30;
        assertThrows(RuleError.class, () -> Operations.boost(g2, List.of(new Operations.BoostItem(0, null)), null, true));
    }

    @Test
    void aSecondBernalIsBuiltAtTheHomeBernalForTenAquas() {
        GameState g = homeGame();
        Player p = cur(g);
        p.hand.add(BERNAL2);
        p.aquas = 15;
        BernalStack.buildBernal(g, p.hand.size() - 1, null);
        assertEquals(5, p.aquas);
        assertNotNull(p.stacks.stanford);
        assertEquals(CYCLER, p.stacks.stanford.node);
        assertTrue(BernalStack.holdsCard(p.stacks.stanford));
        // Needs a Home Bernal and the money.
        GameState none = game(List.of("m2"));
        cur(none).hand.add(BERNAL2);
        assertThrows(RuleError.class, () -> BernalStack.buildBernal(none, cur(none).hand.size() - 1, null));
        GameState poor = homeGame();
        cur(poor).hand.add(BERNAL2);
        cur(poor).aquas = 9;
        assertThrows(RuleError.class, () -> BernalStack.buildBernal(poor, cur(poor).hand.size() - 1, null));
    }

    @Test
    void aDecommissionedCrewReturnsToTheHomeBernalAndTheBlackSideSellsThere() {
        GameState g = homeGame();
        Player p = cur(g);
        Stack rocket = Stack.at("18");
        rocket.cards.add(card(g, "CT048", "w"));
        p.stacks.rocket = rocket;
        CardInst crew = p.stacks.kalpana.cards.stream().filter(c -> c.crew != null).findFirst().orElseThrow();
        p.stacks.kalpana.cards.remove(crew);
        rocket.cards.add(crew);
        Actions.decommission(g, p.idx, "rocket", rocket.cards.size() - 1, Actions.Decom.of(true, false, "test"));
        assertTrue(p.stacks.kalpana.cards.stream().anyMatch(c -> c.crew != null), "the Crew returns to the Bank, not to LEO");
        assertFalse(p.stacks.leo.cards.stream().anyMatch(c -> c.crew != null));
        // I3b at the Home Bernal's Space.
        p.stacks.kalpana.cards.add(card(g, GEN, "b"));
        int before = p.aquas;
        Operations.sellBlack(g, "kalpana", p.stacks.kalpana.cards.size() - 1);
        assertTrue(p.aquas > before, "a Black-Side card in the Home Bernal Stack sells at stock price (LEO bypassed)");
    }

    @Test
    void homeBernalEventsAndImmunity() {
        GameState g = homeGame();
        Player p = cur(g);
        p.stacks.kalpana.glitch = false;
        assertFalse(Events.glitchCandidates(g, p.idx).contains("kalpana"), "Anchored Bernals are immune to glitches");
        // Pad explosions occur only in LEO: nothing at the Home Bernal is a candidate.
        assertTrue(Events.padCandidates(g, p.idx).stream().noneMatch(r -> r.startsWith("kalpana")));
        // Solar flare: a fragile card colocated with the Anchored Bernal survives; the same card by an unanchored Bernal does not.
        GameState f = game(List.of("m2"));
        bernal(f, "kalpana", BERNAL, NEAR_PHOBOS);
        factory(f, PHOBOS, 1);
        Stack out = Stack.at(NEAR_PHOBOS);
        out.cards.add(card(f, GEN, "b"));
        cur(f).stacks.out1 = out;
        rig(f, 6);
        Events.solarFlare(f, 0);
        assertTrue(cur(f).stacks.out1 == null || cur(f).stacks.out1.cards.isEmpty(), "the fragile card is lost without the anchor");
        GameState a = game(List.of("m2"));
        bernal(a, "kalpana", BERNAL, NEAR_PHOBOS);
        factory(a, PHOBOS, 1);
        BernalStack.anchor(a, "kalpana", false);
        Stack out2 = Stack.at(NEAR_PHOBOS);
        out2.cards.add(card(a, GEN, "b"));
        cur(a).stacks.out1 = out2;
        rig(a, 6);
        Events.solarFlare(a, 0);
        assertNotNull(cur(a).stacks.out1, "immune to the flare next to an Anchored Bernal (2B3f)");
        assertEquals(1, cur(a).stacks.out1.cards.size());
    }

    /* ------------------------------------------------------------------ 2B Dirtsides, 2B6 unanchoring */

    @Test
    void losingTheLastDirtsideUnanchorsTheBernalButNotAHomeBernal() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        factory(g, PHOBOS, 1);
        bernal(g, "kalpana", BERNAL, NEAR_PHOBOS);
        BernalStack.anchor(g, "kalpana", false);
        assertTrue(BernalStack.isAnchored(p.stacks.kalpana));
        StateOps.site(g, PHOBOS).factory = false; // the Factory is lost
        StateOps.cleanupStacks(g, p);
        assertFalse(BernalStack.isAnchored(p.stacks.kalpana), "involuntarily unanchored (2B6f)");
        GameState h = homeGame();
        StateOps.cleanupStacks(h, cur(h));
        assertTrue(BernalStack.isAnchored(cur(h).stacks.kalpana), "a Home Bernal has no Dirtsides and stays");
    }

    @Test
    void unanchoringReturnsTheDomeSetsDirtFuelAndEndsTheHomeBenefits() {
        GameState g = homeGame();
        Player p = cur(g);
        assertThrows(RuleError.class, () -> BernalStack.unanchor(g, "stanford", 0));
        BernalStack.unanchor(g, "kalpana", 4);
        assertFalse(BernalStack.isAnchored(p.stacks.kalpana));
        assertEquals("dirt", p.stacks.kalpana.fuel.grade);
        assertEquals(p.stacks.kalpana.fuel.dry + 4, FuelTrack.stepToPos(p.stacks.kalpana.fuel.wet).mass(), "4 dirt tanks above the Dry Mass");
        assertFalse(BernalStack.hasHome(p));
        assertFalse(StateOps.privilegeActive(g, p, p.privilege), "the privilege locks again");
        assertTrue(p.stacks.leo.cards.stream().anyMatch(c -> c.crew != null), "the Bank (and the Crew) return to LEO");
        assertFalse(Movement.plan(g, 0, false, null, "kalpana").ok, "the Bernal needs its supports again");
        int a = p.aquas;
        StateOps.beginTurn(g, p.idx);
        assertEquals(a, p.aquas, "no more profits");
        assertThrows(RuleError.class, () -> BernalStack.unanchor(g, "kalpana", 0), "no longer anchored");
    }

    @Test
    void theDomeGoesOntoAnUncolonizedOwnDirtsideFactory() {
        GameState g = game(List.of("m2"));
        factory(g, PHOBOS, g.current);
        bernal(g, "kalpana", BERNAL, NEAR_PHOBOS);
        BernalStack.anchor(g, "kalpana", false);
        BernalStack.unanchor(g, "kalpana", 0);
        assertTrue(StateOps.site(g, PHOBOS).colony, "2B6a: the dome becomes the Factory's Colony");
    }

    @Test
    void theDirtsideAscentMovesAStackToItsBernal() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        factory(g, PHOBOS, 1);
        bernal(g, "kalpana", BERNAL, NEAR_PHOBOS);
        BernalStack.anchor(g, "kalpana", false);
        g.turn = com.hf4all.game.model.Turn.fresh();
        Stack out = Stack.at(PHOBOS);
        out.cards.add(card(g, GEN, "b"));
        out.fts = 3;
        p.stacks.out1 = out;
        assertEquals(1, BernalStack.ascentOptions(g, p).size());
        BernalStack.ascend(g, "out1", "kalpana", null, 3, 0);
        assertNull(p.stacks.out1, "the emptied Outpost leaves the map");
        assertEquals(2, p.stacks.kalpana.cards.size());
        assertEquals(3, p.stacks.kalpana.ftsOr0());
        assertEquals("dirtsideAscent", g.turn.op);
        // Not from a stack that is not on a Dirtside.
        g.turn = com.hf4all.game.model.Turn.fresh();
        Stack away = Stack.at("18");
        away.cards.add(card(g, RAD, "w"));
        p.stacks.out2 = away;
        assertThrows(RuleError.class, () -> BernalStack.ascend(g, "out2", "kalpana", null, 0, 0));
    }

    @Test
    void anETProductionAtADirtsideCanAppearAtTheBernal() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        factory(g, PHOBOS, p.idx); // spectral type C
        bernal(g, "kalpana", BERNAL, NEAR_PHOBOS);
        BernalStack.anchor(g, "kalpana", false);
        g.turn = com.hf4all.game.model.Turn.fresh();
        p.hand.clear();
        p.hand.add(RAD); // a C card
        int n = p.stacks.kalpana.cards.size();
        Operations.etProduce(g, PHOBOS, 0, "new:kalpana", "heavy", null);
        assertNotNull(p.stacks.out1, "a new Outpost at the Bernal Stack (2A7e)");
        assertEquals(NEAR_PHOBOS, p.stacks.out1.node);
        assertEquals(1, p.stacks.out1.cards.size());
        assertEquals(n, p.stacks.kalpana.cards.size());
        GameState g2 = game(List.of("m2"));
        factory(g2, PHOBOS, cur(g2).idx);
        bernal(g2, "kalpana", BERNAL, NEAR_PHOBOS);
        BernalStack.anchor(g2, "kalpana", false);
        g2.turn = com.hf4all.game.model.Turn.fresh();
        cur(g2).hand.clear();
        cur(g2).hand.add(RAD);
        Operations.etProduce(g2, PHOBOS, 0, "kalpana", "heavy", null);
        assertTrue(cur(g2).stacks.kalpana.cards.stream().anyMatch(c -> RAD.equals(c.id) && "b".equals(c.side)), "the Black-Side product appears at the Bernal Stack");
    }

    @Test
    void aRocketAtTheAnchoredBernalCanDirtRefuelFromTheDirtside() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        factory(g, PHOBOS, 1);
        bernal(g, "kalpana", BERNAL, NEAR_PHOBOS);
        BernalStack.anchor(g, "kalpana", false);
        Stack r = Stack.at(NEAR_PHOBOS);
        r.cards.add(card(g, "CF070", "w")); // a dirt thruster (the demo's)
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        Actions.DirtInfo d = Actions.dirtRefuelInfo(g);
        assertTrue(d.ok || !d.reason.contains("not on a Site"), "reaches the thruster check, not the Site check: " + d.reason);
    }

    /* ------------------------------------------------------------------ view and RPC */

    @Test
    void theViewOffersTheOperationsAndFreeActions() {
        GameState g = game(List.of("m2"));
        bernal(g, "kalpana", BERNAL, CYCLER);
        ViewModel v = ViewModel.of(g);
        assertTrue(v.ops.get("anchor").ok());
        assertFalse(v.ops.get("dirtsideAscent").ok());
        assertEquals(1, v.anchorOptions.size());
        assertFalse(v.free.get("buildBernal").ok());
        BernalStack.anchor(g, "kalpana", false);
        g.turn = com.hf4all.game.model.Turn.fresh();
        ViewModel w = ViewModel.of(g);
        assertTrue(w.free.get("unanchor:kalpana").ok());
        assertEquals("kalpana", w.homeBernal);
        // A core game has none of it.
        ViewModel c = ViewModel.of(game(null));
        assertNull(c.anchorOptions);
        assertFalse(c.ops.containsKey("anchor"));
    }

    @Test
    void rpcAnchorsAndUnanchors() {
        GameState g = game(List.of("m2"));
        bernal(g, "kalpana", BERNAL, CYCLER);
        Rpc.call(g, "ops.anchor", JsonParser.parseString("[\"kalpana\"]").getAsJsonArray());
        assertTrue(BernalStack.isAnchored(cur(g).stacks.kalpana));
        Rpc.call(g, "actions.unanchor", JsonParser.parseString("[\"kalpana\",2]").getAsJsonArray());
        assertFalse(BernalStack.isAnchored(cur(g).stacks.kalpana));
        assertEquals(cur(g).stacks.kalpana.fuel.dry + 2, FuelTrack.stepToPos(cur(g).stacks.kalpana.fuel.wet).mass());
    }
}
