package com.hf4all.game.engine;

import com.hf4all.game.TestSupport;
import com.hf4all.game.api.ViewModel;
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

/** The rules shared by Module 1 and Module 2 (active only when both are in play): the GEO Space Elevator, Nanofacture, isotope refuel at a Dirtside, Freighter loading at an Anchored Bernal, Luna and the iso-standard, the Lab. */
class SharedRulesTest {

    private static final String BERNAL = "M2B170", GEOELEV = "M2B178", GEN = "CG105", RAD = "CD092", MALCOLM = "M2C183";
    private static final String CYCLER = "91", GEO = "96", LEO = "90", NEAR_PHOBOS = "152", PHOBOS = "260", LUNA_L1 = "116", LUNA_ARISTARCHUS = "114";

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState game(List<String> modules) {
        return StateOps.newGame(11, 4, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)), modules);
    }

    private static Player cur(GameState g) { return g.players.get(g.current); }

    private static CardInst card(GameState g, String id, String side) { return CardInst.patent(id, side, Operations.newUid(g)); }

    private static Stack anch(GameState g, Player p, String key, String id, String side, String node) {
        Stack s = Stack.at(node);
        s.cards.add(card(g, id, side));
        s.anchored = Operations.newUid(g);
        p.stacks.set(key, s);
        return s;
    }

    private static Stack supports(GameState g, Player p, String key, String id, String node) {
        Stack s = Stack.at(node);
        s.cards.add(card(g, id, "w"));
        s.cards.add(card(g, GEN, "b"));
        s.cards.add(card(g, RAD, "w"));
        p.stacks.set(key, s);
        StateOps.syncFuelDry(p, key);
        return s;
    }

    private static Site factory(GameState g, String site, int owner) {
        Site s = StateOps.site(g, site);
        s.factory = true;
        s.claim = owner;
        return s;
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

    /* ------------------------------------------------------------------ 1B9e, 2B4i: the GEO Space Elevator */

    @Test
    void anchoringTheGeoElevatorBernalInGeoBuildsTheEarthGeoSpaceElevator() {
        GameState g = game(List.of("m1", "m2"));
        Player p = cur(g);
        supports(g, p, "kalpana", GEOELEV, GEO);
        rig(g, 4);
        BernalStack.anchor(g, "kalpana", false);
        assertTrue(BernalStack.isAnchored(p.stacks.kalpana));
        assertTrue(Elevators.built(g, "geo"), "built after its Epic Hazard, no other requirement");
        var e = Elevators.get("geo");
        assertEquals(List.of(LEO, GEO), List.of(e.a(), e.b()), "Earth (LEO stands for it) and GEO");
        assertTrue(Elevators.built(g, p).stream().anyMatch(i -> i.id.equals("geo")));
        // The Epic Hazard still risks the Bernal: a 1 fails the anchoring and builds nothing.
        GameState f = game(List.of("m1", "m2"));
        supports(f, cur(f), "kalpana", GEOELEV, GEO);
        rig(f, 1);
        BernalStack.anchor(f, "kalpana", false);
        assertFalse(Elevators.built(f, "geo"));
        // It is not built by the Epic Hazard Operation, nor listed as one that could be.
        assertTrue(Elevators.options(g).stream().noneMatch(o -> o.elevator.equals("geo")));
    }

    @Test
    void theGeoElevatorNeedsBothModulesAndSurvivesTheUnanchoringOfItsBernal() {
        GameState only2 = game(List.of("m2"));
        supports(only2, cur(only2), "kalpana", GEOELEV, GEO);
        rig(only2, 4);
        BernalStack.anchor(only2, "kalpana", false);
        assertTrue(BernalStack.isAnchored(cur(only2).stacks.kalpana));
        assertNull(only2.elevators, "without Module 1 there is no Space Elevator");
        GameState g = game(List.of("m1", "m2"));
        Player p = cur(g);
        supports(g, p, "kalpana", GEOELEV, GEO);
        rig(g, 4);
        BernalStack.anchor(g, "kalpana", false);
        g.turn = com.hf4all.game.model.Turn.fresh();
        BernalStack.unanchor(g, "kalpana", 0);
        assertFalse(BernalStack.isAnchored(p.stacks.kalpana));
        Elevators.destroyUnsupported(g);
        assertTrue(Elevators.built(g, "geo"), "1B9f: not removed when its Bernal is voluntarily unanchored (it has no Factory ends)");
    }

    @Test
    void anotherHomeBernalAtGeoBoostsWithoutDoublingWithTheOwnersPermission() {
        GameState g = game(List.of("m1", "m2"));
        Player a = cur(g), b = g.players.get(1 - g.current);
        g.elevators = new java.util.ArrayList<>(List.of("geo"));
        a.hand.add(GEOELEV); // the owner of the GEO Elevator Bernal card (unanchored: another player now has the Home Orbit)
        anch(g, b, "kalpana", BERNAL, "w", GEO);
        g.current = b.idx;
        b.hand.add(GEN);
        b.aquas = 40;
        int mass = Operations.boostCost(g, List.of(new Operations.BoostItem(0, null)));
        Operations.boost(g, List.of(new Operations.BoostItem(0, null)), null, true);
        assertEquals(40 - 2 * mass + 1, b.aquas, "without permission: doubled (+1 Aqua of Launch Fees, the unlocked privilege of this Crew)");
        g.turn = com.hf4all.game.model.Turn.fresh();
        b.hand.add(GEN);
        b.aquas = 40;
        Operations.boost(g, List.of(new Operations.BoostItem(0, null)), null, true, "permission");
        assertEquals(40 - mass + 1, b.aquas, "2B4i: with the owner's permission no doubling");
        // Not without the elevator, nor away from GEO, nor when nobody holds the GEO Elevator Bernal.
        assertFalse(Elevators.geoBoostPermitted(g, a, true), "a has no Home Bernal at GEO");
        g.elevators = null;
        assertFalse(Elevators.geoBoostPermitted(g, b, true));
    }

    /* ------------------------------------------------------------------ 1A7 Nanofacture */

    private GameState nanoGame(List<String> modules) {
        GameState g = game(modules);
        Player p = cur(g);
        factory(g, PHOBOS, 1 - g.current);
        Stack s = anch(g, p, "kalpana", BERNAL, "w", NEAR_PHOBOS);
        s.cards.add(card(g, "CB059", "w")); // robonaut: needs an electric generator
        s.cards.add(card(g, "CF068", "w")); // refinery: needs an electric generator
        s.cards.add(card(g, GEN, "b"));
        s.cards.add(card(g, RAD, "w"));
        return g;
    }

    private static void promotedFreighter(GameState g, Player p) {
        Stack f = Stack.at("18");
        f.cards.add(card(g, "M1F167", "p"));
        p.stacks.out1 = f;
    }

    @Test
    void nanofactureDecommissionsARobonautRefineryAndSupportsToMakeAMobileFactoryAtTheBernal() {
        GameState g = nanoGame(List.of("m1", "m2"));
        Player p = cur(g);
        assertNotNull(Nanofacture.problem(g, p), "needs a promoted Freighter");
        assertTrue(Nanofacture.options(g).isEmpty());
        promotedFreighter(g, p);
        assertNull(Nanofacture.problem(g, p));
        var opts = Nanofacture.options(g);
        assertEquals(1, opts.size());
        var o = opts.get(0);
        assertEquals("kalpana", o.bernal);
        ViewModel v = ViewModel.of(g);
        assertTrue(v.ops.get("nanofacture").ok());
        int hand = p.hand.size();
        Nanofacture.nanofacture(g, o.bernal, o.key, o.robos.get(0), o.refs.get(0), false);
        assertEquals("nanofacture", g.turn.op);
        assertEquals(1, p.stacks.mobile.size(), "a Mobile Factory cube");
        assertEquals(NEAR_PHOBOS, p.stacks.mobile.get(0).node);
        assertEquals(1, p.stacks.kalpana.cards.stream().filter(c -> !Colonists.isColonist(c) && c.crew == null).count(), "only the Bernal card is left");
        assertEquals(hand + 4, p.hand.size(), "robonaut, refinery, generator and radiator went to the Hand");
    }

    @Test
    void nanofactureIsNotForAHomeBernalNorWithoutBothModulesAndAnIndustrialistDoesItForFree() {
        GameState g = nanoGame(List.of("m1", "m2"));
        Player p = cur(g);
        promotedFreighter(g, p);
        p.stacks.kalpana.node = CYCLER; // a Home Orbit: no Dirtsides, no nanofacture
        assertTrue(Nanofacture.options(g).isEmpty());
        assertThrows(RuleError.class, () -> Nanofacture.nanofacture(g, "kalpana", "kalpana", 1, 2, false));
        p.stacks.kalpana.node = NEAR_PHOBOS;
        // The Module 2 only game refuses it with the reason.
        GameState m2 = nanoGame(List.of("m2"));
        promotedFreighter(m2, cur(m2));
        assertEquals("Nanofacture needs both Module 1 and Module 2 (1A7).", Nanofacture.problem(m2, cur(m2)));
        assertNull(ViewModel.of(m2).ops.get("nanofacture"));
        // An Industrialist Colonist at the Bernal: the free action.
        p.stacks.kalpana.cards.add(card(g, MALCOLM, "w"));
        var o = Nanofacture.options(g).get(0);
        assertTrue(o.free);
        Nanofacture.nanofacture(g, o.bernal, o.key, o.robos.get(0), o.refs.get(0), true);
        assertNull(g.turn.op, "the Operation stays unused");
        assertEquals(1, p.stacks.mobile.size());
        assertEquals(1, g.turn.colonistFree.size());
    }

    /* ------------------------------------------------------------------ 1C1: isotope refuel at a Dirtside */

    @Test
    void anIsotopeFactoryRefuelCanBeDoneAtTheBernalWithAnIsoStandardDirtsideAndMinersAddRefuels() {
        GameState g = game(List.of("m1", "m2"));
        Player p = cur(g);
        GameMap m = GameData.get().map;
        String site = null, space = null;
        for (var n : m.nodes().values()) {
            if (n.isSite() || n.land > 0 || n.haz != null || "radhaz".equals(n.t) || "decorative".equals(n.t) || BernalStack.isHomeOrbit(n.id)) continue;
            for (String s : m.adjacentSites(n.id)) if ("S".equals(m.node(s).spec) && !Operations.isLuna(s)) { site = s; space = n.id; break; }
            if (site != null) break;
        }
        assertNotNull(site);
        factory(g, site, p.idx);
        p.isoStd = "S";
        Stack b = anch(g, p, "kalpana", BERNAL, "w", space);
        var opts = Operations.refuelOptions(g);
        int idx = -1;
        for (int i = 0; i < opts.size(); i++) if ("isotope".equals(opts.get(i).grade) && "kalpana".equals(opts.get(i).key)) idx = i;
        assertTrue(idx >= 0, "an isotope refuel at the Bernal: " + opts.stream().map(o -> o.label).toList());
        assertEquals(1, opts.get(idx).fts);
        // A miner in the Bernal Stack adds a refuel (additive).
        b.cards.add(card(g, "M2C185", "w"));
        opts = Operations.refuelOptions(g);
        for (int i = 0; i < opts.size(); i++) if ("isotope".equals(opts.get(i).grade) && "kalpana".equals(opts.get(i).key)) idx = i;
        assertEquals(2, opts.get(idx).fts);
        Operations.refuel(g, idx, null, false, null);
        assertEquals(2, b.isoFtsOr0(), "the isotope FTs went into the Bernal Stack");
        // Not for a Dirtside of another type, nor in a game without both modules.
        GameState only2 = game(List.of("m2"));
        factory(only2, site, cur(only2).idx);
        cur(only2).isoStd = "S";
        anch(only2, cur(only2), "kalpana", BERNAL, "w", space);
        assertTrue(Operations.refuelOptions(only2).stream().noneMatch(o -> "kalpana".equals(o.key)), "no refuel at the Bernal without both modules");
    }

    /* ------------------------------------------------------------------ 1B3b: Freighter loading at an Anchored Bernal */

    @Test
    void aFactoryLoadingOnlyFreighterMayAddCardsAtAnAnchoredBernalOutsideAHomeOrbit() {
        GameState g = game(List.of("m1", "m2"));
        Player p = cur(g);
        factory(g, PHOBOS, 1);
        anch(g, p, "kalpana", BERNAL, "w", NEAR_PHOBOS);
        anch(g, p, "stanford", BERNAL, "w", CYCLER);
        assertTrue(FreighterStack.loadingPlace(g, NEAR_PHOBOS), "an Anchored Bernal that is not in a Home Orbit");
        assertFalse(FreighterStack.loadingPlace(g, CYCLER), "a Home Orbit: due to the scarcity of water around Earth");
        assertFalse(FreighterStack.loadingPlace(g, "18"));
        assertTrue(FreighterStack.loadingPlace(g, PHOBOS), "a Factory as before");
        List<CardInst> fr = List.of(card(g, "M1F163", "b")); // Inflatable Solar-heated: Factory loading only
        FreighterStack.checkFactoryLoading(g, fr, List.of(card(g, GEN, "b")), NEAR_PHOBOS);
        assertThrows(RuleError.class, () -> FreighterStack.checkFactoryLoading(g, fr, List.of(card(g, GEN, "b")), "18"));
        assertThrows(RuleError.class, () -> FreighterStack.checkFactoryLoading(g, fr, List.of(card(g, GEN, "b")), CYCLER));
        GameState m1 = game(List.of("m1"));
        assertFalse(FreighterStack.loadingPlace(m1, NEAR_PHOBOS));
    }

    /* ------------------------------------------------------------------ 2A5a: anchoring at Luna with the iso-standard */

    @Test
    void aBernalMayAnchorAtLunaOnlyWithBothModulesAndALunaSiteOfItsIsoStandard() {
        GameState g = game(List.of("m1", "m2"));
        Player p = cur(g);
        factory(g, LUNA_ARISTARCHUS, 1);
        String spec = GameData.get().map.node(LUNA_ARISTARCHUS).spec;
        supports(g, p, "kalpana", BERNAL, LUNA_L1);
        assertFalse(BernalStack.anchorOpt(g, p, "kalpana", false).ok, "the Moon Treaty: no iso-standard, no Luna");
        p.isoStd = "XX".equals(spec) ? "H" : (spec.equals("H") ? "S" : "H");
        assertFalse(BernalStack.anchorOpt(g, p, "kalpana", false).ok, "an iso-standard of another type");
        p.isoStd = spec;
        var o = BernalStack.anchorOpt(g, p, "kalpana", false);
        assertTrue(o.ok, o.reason);
        assertEquals(List.of(LUNA_ARISTARCHUS), o.dirtsides.stream().map(BernalStack.DirtsideInfo::site).toList());
        // Only the Luna Sites of the iso-standard's type: the other Luna Site stays out.
        factory(g, "115", 1);
        var both = BernalStack.anchorOpt(g, p, "kalpana", false);
        assertTrue(both.dirtsides.stream().allMatch(d -> spec.equals(GameData.get().map.node(d.site()).spec)));
        // Module 2 alone has no iso-standard.
        GameState only2 = game(List.of("m2"));
        factory(only2, LUNA_ARISTARCHUS, 1);
        supports(only2, cur(only2), "kalpana", BERNAL, LUNA_L1);
        cur(only2).isoStd = spec;
        assertFalse(BernalStack.anchorOpt(only2, cur(only2), "kalpana", false).ok);
    }

    /* ------------------------------------------------------------------ 1B6c: a Dirtside Factory cannot be abandoned */

    private GameState abandonGame(List<String> modules) {
        GameState g = game(modules);
        Player p = cur(g);
        factory(g, PHOBOS, p.idx); // a Factory of the player: the cube standing on its own Claim is a Mobile Factory once the Freighter is promoted
        Stack f = Stack.at("18");
        f.cards.add(card(g, "M1F167", "p"));
        p.stacks.out1 = f;
        if (modules.contains("m2")) anch(g, p, "kalpana", BERNAL, "w", NEAR_PHOBOS); // Phobos is its only Dirtside
        return g;
    }

    @Test
    void aMobileFactoryCannotLiftOffASoleDirtsideFactoryButMayWhenAnotherDirtsideRemains() {
        GameState g = abandonGame(List.of("m1", "m2"));
        Player p = cur(g);
        assertEquals(List.of(PHOBOS), BernalStack.dirtsidesOf(g, p.idx, "kalpana").stream().map(BernalStack.Dirtside::site).toList());
        String why = MobileFactory.abandonBlock(g, p, PHOBOS);
        assertNotNull(why);
        assertTrue(why.contains("only Dirtside"), why);
        Movement.startMobile(g, "mfc:" + PHOBOS, null);
        var opts = Movement.options(g);
        assertTrue(opts.stream().noneMatch(o -> o.legal), "no move off the Claim is offered: " + opts.stream().map(o -> o.to + ":" + o.reason).toList());
        assertTrue(opts.stream().anyMatch(o -> o.reason != null && o.reason.contains("Dirtside")), "the reason is stated");
        Movement.cancel(g);
        // Another Dirtside of the same Bernal: this one may be abandoned.
        String other = null;
        for (String s : GameData.get().map.adjacentSites(NEAR_PHOBOS)) if (!s.equals(PHOBOS)) other = s;
        if (other != null) {
            factory(g, other, 1 - g.current);
            assertEquals(2, BernalStack.dirtsidesOf(g, p.idx, "kalpana").size());
            assertNull(MobileFactory.abandonBlock(g, p, PHOBOS));
        } else {
            p.stacks.kalpana.anchored = null; // a Bernal that is not anchored has no Dirtsides
            assertNull(MobileFactory.abandonBlock(g, p, PHOBOS));
        }
    }

    @Test
    void theLiftoffRestrictionDoesNotExistWithoutBothModules() {
        GameState g = abandonGame(List.of("m1"));
        Player p = cur(g);
        assertNull(MobileFactory.abandonBlock(g, p, PHOBOS));
        Movement.startMobile(g, "mfc:" + PHOBOS, null);
        assertTrue(Movement.options(g).stream().anyMatch(o -> o.legal), "m1 only: the cube can lift off");
    }

    /* ------------------------------------------------------------------ the Lab for Freighters and GW thrusters, the elevator units */

    @Test
    void aLabPromotesFreightersAndGwThrustersInAModule1And2Game() {
        GameState g = game(List.of("m1", "m2"));
        Player p = cur(g);
        Stack s = anch(g, p, "kalpana", BERNAL, "p", CYCLER);
        s.cards.add(card(g, "M1F163", "b"));
        s.cards.add(card(g, "M1W158", "b"));
        var opts = Promotion.options(g);
        assertEquals(2, opts.size());
        assertTrue(opts.stream().allMatch(o -> o.why.equals("Lab")));
        for (int i = opts.size() - 1; i >= 0; i--) {
            g.turn = com.hf4all.game.model.Turn.fresh();
            Promotion.promote(g, 0, null);
        }
        assertEquals("p", s.cards.get(1).side);
        assertEquals("p", s.cards.get(2).side);
        // The Colonists' elevator units exist in a Module 1+2 game only.
        GameState e = game(List.of("m1", "m2"));
        factory(e, PHOBOS, 1 - e.current);
        Stack out = Stack.at("341");
        CardInst ice = card(e, "M2C191", "p"), mars = card(e, "M2C192", "p");
        out.cards.add(ice);
        out.cards.add(mars);
        cur(e).stacks.out1 = out;
        var opt = Elevators.options(e).stream().filter(x -> x.elevator.equals("mars")).findFirst().orElseThrow();
        assertTrue(opt.units.stream().anyMatch(u -> u.key.equals("iceworms:" + ice.uid)));
        assertTrue(opt.units.stream().anyMatch(u -> u.key.equals("colonist:" + mars.uid)));
    }
}
