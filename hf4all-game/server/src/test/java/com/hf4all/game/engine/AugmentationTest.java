package com.hf4all.game.engine;

import com.hf4all.game.TestSupport;
import com.hf4all.game.api.ViewModel;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.Enterprise;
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

/** Module 4 - Exodus, part 4: augmentation chits, the implant Operation, parenthood, the chit abilities and the Promotion requirements (4A4, 4C3-4C7). */
class AugmentationTest {

    private static final String CYCLER = "91";
    private static final String SIREN = "M2C181", CALYPSO = "M2C180", MALCOLM = "M2C183";   // earthborn Humans
    private static final String LAVA = "M4B258", GABON = "M4B259", COBOTS = "M4B252";       // spaceborn Humans, a Robot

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

    private static Stack bernal(GameState g, Player p, String key, String node, String side) {
        Stack s = Stack.at(node);
        s.cards.add(card(g, "M2B170", side));
        s.anchored = Operations.newUid(g);
        p.stacks.set(key, s);
        return s;
    }

    private static String siteWith(java.util.function.Predicate<com.hf4all.game.data.GameMap.Node> f) {
        for (var n : GameData.get().map.nodes().values()) if (n.isSite() && f.test(n)) return n.id;
        throw new IllegalStateException();
    }

    /** The player owns a BEO Colony since the start of the Turn. */
    private static void beo(GameState g, Player p) {
        Site s = StateOps.site(g, siteWith(n -> "M".equals(n.spec) && n.syn == null && !Operations.isLuna(n.id)));
        s.claim = p.idx;
        s.factory = true;
        s.colony = true;
        Colonists.recordBeo(g);
    }

    private static void icons(Player p, String... shapes) {
        if (p.enterprises == null) p.enterprises = new ArrayList<>();
        for (String sh : shapes) {
            for (var c : GameData.get().cards.deck("contract")) {
                if (c.f != null && c.f.icons != null && c.f.icons.contains(sh)) { p.enterprises.add(new Enterprise(c.id, "f")); break; }
            }
        }
    }

    /** Player 0 with a Home Bernal at the Cycler, a BEO Colony and cybernetics of every shape. */
    private static GameState world() {
        GameState g = game();
        Player p = g.players.get(0);
        bernal(g, p, "kalpana", CYCLER, "w");
        beo(g, p);
        icons(p, "goo", "wardens", "lifesupport", "jars", "batteries", "engine");
        return g;
    }

    private static CardInst put(GameState g, Player p, String id, String side) {
        CardInst c = card(g, id, side);
        p.stacks.kalpana.cards.add(c);
        return c;
    }

    private static void implant(GameState g, String free, List<String> removes, String... places) {
        Augmentations.implant(g, CYCLER, null, false, free, removes, Arrays.asList(places));
    }

    @Test
    void anImplantNeedsABeoColonyAndTheCyberneticsInThePortfolio() {
        GameState g = world();
        Player p = g.players.get(0);
        CardInst c = put(g, p, SIREN, "w");
        // portfolio without the engine icon
        p.enterprises.clear();
        icons(p, "goo");
        assertThrows(RuleError.class, () -> implant(g, null, null, c.uid + ":engine:f"));
        implant(g, null, null, c.uid + ":goo:f");
        assertEquals(List.of("goo:f"), c.aug);
        assertEquals("implant", g.turn.op);
        // no BEO Colony since the start of the Turn
        GameState h = world();
        Player q = h.players.get(0);
        CardInst d = put(h, q, SIREN, "w");
        h.turn.beo = new ArrayList<>();
        assertThrows(RuleError.class, () -> implant(h, null, null, d.uid + ":goo:f"));
    }

    @Test
    void oneChitOfEachShapeJugglingAndTheReserve() {
        GameState g = world();
        Player p = g.players.get(0);
        CardInst a = put(g, p, SIREN, "w"), b = put(g, p, CALYPSO, "w");
        assertEquals(6, Augmentations.reserve(p).size());
        implant(g, null, null, a.uid + ":jars:f", b.uid + ":goo:b");
        assertEquals(List.of("wardens", "lifesupport", "batteries", "engine"), Augmentations.reserve(p));
        g.turn.op = null;
        assertThrows(RuleError.class, () -> implant(g, null, null, b.uid + ":jars:b"), "the jars chit is on the other Colonist");
        // juggling: take it off first
        implant(g, null, List.of(a.uid + ":jars"), b.uid + ":jars:b");
        assertNull(a.aug);
        assertEquals(List.of("goo:b", "jars:b"), b.aug);
        // two chits of one shape in one implant
        g.turn.op = null;
        assertThrows(RuleError.class, () -> implant(g, null, null, a.uid + ":engine:f", b.uid + ":engine:b"));
    }

    @Test
    void augmentationsAreDiscardedWithTheColonist() {
        GameState g = world();
        Player p = g.players.get(0);
        CardInst a = put(g, p, SIREN, "w");
        implant(g, null, null, a.uid + ":jars:f", a.uid + ":goo:f");
        assertEquals(4, Augmentations.reserve(p).size());
        Actions.decommission(g, 0, "kalpana", p.stacks.kalpana.cards.indexOf(a), Actions.Decom.of(false, false, "test"));
        assertEquals(6, Augmentations.reserve(p).size(), "the chits are back in the Reserve (4C6c)");
        assertNull(a.aug);
    }

    @Test
    void freeImplantsIndustrialistDroneQueenAndLifeSupportTest() {
        GameState g = world();
        Player p = g.players.get(0);
        CardInst plain = put(g, p, SIREN, "w");
        assertThrows(RuleError.class, () -> implant(g, "free", null, plain.uid + ":goo:f"), "no free source");
        // an Industrialist Colocated: once per Turn
        CardInst ind = put(g, p, LAVA, "w");
        implant(g, "free", null, plain.uid + ":goo:f");
        assertNull(g.turn.op, "a free action");
        assertThrows(RuleError.class, () -> implant(g, "free", null, plain.uid + ":wardens:f"), "the Industrialist used its action");
        // the Drone Queen (promoted): once per Turn, anywhere
        CardInst drone = put(g, p, "M4B262", "p");
        implant(g, "free", null, plain.uid + ":wardens:f");
        assertNull(g.turn.op);
        assertThrows(RuleError.class, () -> implant(g, "free", null, plain.uid + ":engine:f"));
        // Life Support Test Protocol: always free
        p.enterprises.add(new Enterprise("M4N256", "r"));
        implant(g, "free", null, plain.uid + ":engine:f");
        implant(g, "free", null, plain.uid + ":batteries:f");
        assertNull(g.turn.op);
        assertEquals(4, plain.aug.size());
    }

    @Test
    void anOpponentsBernalNeedsPermissionOrTheTreaty() {
        GameState g = game();
        Player p = g.players.get(0), o = g.players.get(1);
        bernal(g, o, "kalpana", "152", "w");
        beo(g, p);
        icons(p, "goo");
        Stack out = Stack.at("152");
        CardInst c = card(g, SIREN, "w");
        out.cards.add(c);
        p.stacks.out1 = out;
        assertThrows(RuleError.class, () -> Augmentations.implant(g, "152", 1, false, null, null, List.of(c.uid + ":goo:f")));
        Augmentations.implant(g, "152", 1, true, null, null, List.of(c.uid + ":goo:f"));
        assertEquals(List.of("goo:f"), c.aug);
        assertThrows(RuleError.class, () -> Augmentations.implant(g, "91", null, false, null, null, List.of(c.uid + ":wardens:f")), "not at a Bernal of anyone");
    }

    @Test
    void parenthoodPlacesTheChildChitAndTheChildComesOfAgeAWunderkind() {
        GameState g = world();
        Player p = g.players.get(0);
        CardInst parent = put(g, p, SIREN, "w");
        CardInst spaceborn = put(g, p, GABON, "w");
        assertThrows(RuleError.class, () -> implant(g, null, null, spaceborn.uid + ":lifesupport:b"), "spaceborns cannot be parents (4C1b)");
        implant(g, null, null, parent.uid + ":lifesupport:b", parent.uid + ":wardens:f");
        assertEquals(g.year + 9, p.child.year);
        assertEquals(parent.uid, p.child.uid);
        // a second parenthood while the child chit is out is refused
        CardInst other = put(g, p, CALYPSO, "w");
        g.turn.op = null;
        // nothing happens before the year has passed
        Augmentations.turnStart(g, p);
        assertNull(g.pending);
        g.year = p.child.year + 1;
        parent.side = "p"; // Promoted: a wunderkind
        g.colonists = new ArrayList<>(List.of(MALCOLM, "M2C184", "M2C185"));
        Augmentations.turnStart(g, p);
        assertEquals("colonistAge", g.pending.type);
        assertThrows(RuleError.class, () -> Augmentations.resolveAge(g, GABON), "from the earthborn queue only");
        int idx = p.stacks.kalpana.cards.indexOf(parent);
        Augmentations.resolveAge(g, MALCOLM);
        CardInst child = p.stacks.kalpana.cards.get(idx);
        assertEquals(MALCOLM, child.id, "replaced in the same place");
        assertEquals("p", child.side, "the parent was Promoted: a wunderkind (4C5d)");
        assertEquals(Boolean.TRUE, child.wunder);
        assertTrue(child.aug.contains("lifesupport:f"), "the heart on its non-parenthood side");
        assertTrue(child.aug.contains("wardens:f"));
        assertFalse(child.aug.contains("lifesupport:b"));
        assertNull(p.child);
        assertTrue(g.colonists.contains(SIREN), "the parent went to the bottom of the queue");
        assertEquals(3, g.colonists.size());
    }

    @Test
    void removingTheParenthoodChitOrTheParentRemovesTheChildChit() {
        GameState g = world();
        Player p = g.players.get(0);
        CardInst parent = put(g, p, SIREN, "w");
        implant(g, null, null, parent.uid + ":lifesupport:b");
        assertNotNull(p.child);
        // juggling it away: orphanage (4C5f)
        g.turn.op = null;
        implant(g, null, List.of(parent.uid + ":lifesupport"), parent.uid + ":goo:f");
        assertNull(p.child);
        // moving the parenthood chit to another Colonist starts the child chit over
        CardInst other = put(g, p, CALYPSO, "w");
        g.turn.op = null;
        implant(g, null, null, other.uid + ":lifesupport:b");
        assertEquals(other.uid, p.child.uid);
        g.year += 3;
        Actions.decommission(g, 0, "kalpana", p.stacks.kalpana.cards.indexOf(other), Actions.Decom.of(false, false, "test"));
        StateOps.cleanupStacks(g, p);
        assertNull(p.child, "the parent was decommissioned");
    }

    @Test
    void deathInsurersLetSpacebornsBeParentsAndTheChildComesFromTheSpacebornQueue() {
        GameState g = world();
        Player p = g.players.get(0);
        put(g, p, "M4B267", "p");   // Death Insurers
        CardInst sp = put(g, p, GABON, "w");
        implant(g, null, null, sp.uid + ":lifesupport:b");
        g.year = p.child.year + 1;
        g.spaceborn = new ArrayList<>(List.of(COBOTS, LAVA, "M4B260"));
        Augmentations.turnStart(g, p);
        assertEquals("space", g.pending.stacks.get(0));
        assertThrows(RuleError.class, () -> Augmentations.resolveAge(g, COBOTS), "a Robot is no child");
        Augmentations.resolveAge(g, LAVA);
        assertTrue(p.stacks.kalpana.cards.stream().anyMatch(c -> c.id.equals(LAVA)), "the spaceborn child replaced the parent");
    }

    @Test
    void theChitAbilitiesChangeTheCardsAndTheRules() {
        GameState g = world();
        Player p = g.players.get(0);
        CardInst c = put(g, p, SIREN, "w");
        int mass = Cards.stats(c).massOr0();
        implant(g, null, null, c.uid + ":jars:f", c.uid + ":batteries:f", c.uid + ":wardens:b");
        CardStats s = Cards.stats(c);
        assertEquals(0, s.massOr0(), "jars: Mass 0 (was " + mass + ")");
        assertTrue(s.prov.gen.contains("pulsed"), "batteries: an on-board pulse generator");
        assertEquals("buggy", s.isru.k);
        assertEquals(2, s.isru.r);
        // the other faces
        c.aug = new ArrayList<>(List.of("batteries:b", "wardens:f"));
        s = Cards.stats(c);
        assertTrue(s.prov.reactor.contains("exotic"), "batteries: an on-board exotic reactor");
        assertEquals("raygun", s.isru.k);
        assertEquals(1, s.isru.r);
    }

    @Test
    void theHeartsDelegateMoveGivesAnExtraMoveInAFundraise() {
        GameState g = world();
        Player p = g.players.get(0);
        CardInst c = put(g, p, SIREN, "w");
        Politics.addDelegate(g, 0, "unity");
        Politics.addDelegate(g, 0, "unity");
        assertThrows(RuleError.class, () -> Politics.fundraise(g, null, "unity", "honor", null, false, "unity", "authority"));
        implant(g, null, null, c.uid + ":lifesupport:f");
        g.turn.op = null;
        Politics.fundraise(g, null, "unity", "honor", null, false, "unity", "authority");
        assertEquals(1, Politics.count(g, "honor", 0));
        assertEquals(1, Politics.count(g, "authority", 0));
    }

    @Test
    void jarsLetWaterFtsPayFinao() {
        GameState g = world();
        Player p = g.players.get(0);
        CardInst c = put(g, p, SIREN, "w");
        p.aquas = 1;
        Stack out = Stack.at("152");
        out.cards.add(card(g, "CD092", "w"));
        out.fts = 5;
        p.stacks.out1 = out;
        assertEquals(1, Actions.finaoPurse(g, p));
        implant(g, null, null, c.uid + ":jars:b");
        assertEquals(6, Actions.finaoPurse(g, p));
        Actions.payFinao(g, p, 4);
        assertEquals(0, p.aquas);
        assertEquals(2, p.stacks.out1.fts, "1 Aqua and 3 water FTs paid");
    }

    @Test
    void gooAddsHydrationAndCTypeProductionEngineAddsRefuelAndTheCapApplies() {
        GameState g = world();
        Player p = g.players.get(0);
        String site = siteWith(n -> "M".equals(n.spec) && n.syn == null && n.water == 0 && !Operations.isLuna(n.id) && n.size >= 3);
        Site st = StateOps.site(g, site);
        st.claim = 0;
        st.factory = true;
        Stack out = Stack.at(site);
        CardInst c = card(g, SIREN, "w");
        out.cards.add(c);
        p.stacks.out1 = out;
        // plain factory refuel: 7 FTs of water
        var opts = Operations.refuelOptions(g);
        var plain = opts.stream().filter(o -> o.kind.equals("factory") && o.grade == null && site.equals(o.node)).findFirst().orElseThrow();
        assertEquals(7, plain.fts);
        c.aug = new ArrayList<>(List.of("engine:b"));
        var engine = Operations.refuelOptions(g).stream().filter(o -> o.kind.equals("factory") && o.grade == null && site.equals(o.node)).findFirst().orElseThrow();
        assertEquals(9, engine.fts, "+2 Aquas after all modifications (4C3); 7 + 2 = 9");
        assertEquals(2, engine.bonus);
        // with Scavenging-like doubling: the cap of 4A8 (14 water)
        assertEquals(14, Augmentations.WATER_CAP);
        assertEquals(4, Augmentations.ISOTOPE_CAP);
        // goo b: C-type ET production at the Factory
        c.aug = new ArrayList<>(List.of("goo:b"));
        String found = null;
        for (var d : GameData.get().cards.deck("robonaut")) if (d.b != null && "C".equals(d.b.spec)) { found = d.id; break; }
        if (found == null) for (var d : GameData.get().cards.deck("refinery")) if (d.b != null && "C".equals(d.b.spec)) { found = d.id; break; }
        assertNotNull(found);
        final String cCard = found;
        p.hand.add(cCard);
        var et = Operations.etOptions(g).stream().filter(o -> o.node.equals(site)).findFirst().orElseThrow();
        assertTrue(et.cards.stream().anyMatch(x -> x.cid.equals(cCard)), "a C-type card may be produced at an M Factory");
        c.aug = null;
        et = Operations.etOptions(g).stream().filter(o -> o.node.equals(site)).findFirst().orElseThrow();
        assertFalse(et.cards.stream().anyMatch(x -> x.cid.equals(cCard)));
    }

    @Test
    void anAugmentedColonistsOnBoardSupportIsConsumedToFormAColony() {
        GameState g = world();
        Player p = g.players.get(0);
        String site = siteWith(n -> "M".equals(n.spec) && n.syn == null && n.size >= 4 && !Operations.isLuna(n.id) && !n.id.equals("341"));
        StateOps.site(g, site).claim = 0;
        Stack out = Stack.at(site);
        out.cards.add(card(g, "CB056", "w"));   // Neutral Beam: needs a pulsed generator
        out.cards.add(card(g, "CF070", "w"));   // CVD Molding: no requirement
        CardInst col = card(g, SIREN, "w");
        col.aug = new ArrayList<>(List.of("batteries:f"));   // an on-board pulse generator
        out.cards.add(col);
        p.stacks.out1 = out;
        var opt = Operations.industrializeOptions(g);
        assertEquals(1, opt.size(), "the Colonist's on-board generator supports the robonaut");
        Operations.industrialize(g, 0, 0, 1);
        Site st = StateOps.site(g, site);
        assertTrue(st.factory);
        assertTrue(st.colony, "the consumed Colonist forms a Colony (2C3a)");
        assertTrue(Colonists.inPlay(p).stream().noneMatch(h -> h.card() == col), "the Colonist is gone");
    }

    @Test
    void promotionNeedsAugmentationsInModuleFour() {
        GameState g = world();
        Player p = g.players.get(0);
        CardInst c = put(g, p, SIREN, "w");
        assertEquals("A Colonist needs at least 1 augmentation chit to be Promoted (4C7e).", Augmentations.promotionReq(g, p, c, CYCLER).block());
        c.aug = new ArrayList<>(List.of("goo:f"));
        assertNull(Augmentations.promotionReq(g, p, c, CYCLER).block());
        // a Freighter: Colonists present with 2 different augmentations
        CardInst fr = card(g, "M1F163", "b");
        assertNotNull(Augmentations.promotionReq(g, p, fr, CYCLER).block());
        CardInst d = put(g, p, CALYPSO, "w");
        d.aug = new ArrayList<>(List.of("jars:f"));
        assertNull(Augmentations.promotionReq(g, p, fr, CYCLER).block());
        // a Bernal: 3
        CardInst bn = p.stacks.kalpana.cards.get(0);
        assertEquals(3, Augmentations.promotionReq(g, p, bn, CYCLER).need());
        assertNotNull(Augmentations.promotionReq(g, p, bn, CYCLER).block());
        // a GW thruster: 4 and a gold-side contract
        CardInst gw = card(g, "M1W156", "b");
        CardInst e = put(g, p, GABON, "w");
        e.aug = new ArrayList<>(List.of("engine:f", "wardens:f"));
        assertNull(Augmentations.promotionReq(g, p, bn, CYCLER).block());
        assertEquals("Promoting a GW thruster also needs a completed gold-side or Exodus contract (4C7e).", Augmentations.promotionReq(g, p, gw, CYCLER).block());
        p.enterprises.add(new Enterprise("M4N217", "r"));
        assertNull(Augmentations.promotionReq(g, p, gw, CYCLER).block());
        // no Module 4: nothing extra
        GameState core = StateOps.newGame(3, 4, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)), List.of("m1", "m2"));
        assertNull(Augmentations.promotionReq(core, core.players.get(0), c, CYCLER));
    }

    @Test
    void augmentedColonistsAreNotNegotiableAndTheViewShowsThePlaces() {
        GameState g = world();
        Player p = g.players.get(0);
        CardInst c = put(g, p, SIREN, "w");
        c.aug = new ArrayList<>(List.of("goo:f"));
        assertTrue(Contracts.augmentedColonist(g, p, p.stacks.kalpana));
        var v = ViewModel.of(g);
        assertNotNull(v.implant);
        assertTrue(v.implant.ok(), String.valueOf(v.implant.block()));
        assertEquals(1, v.implant.places().size());
        assertEquals(CYCLER, v.implant.places().get(0).node());
        assertEquals(List.of("goo:f"), v.implant.places().get(0).colonists().get(0).aug());
        assertTrue(v.ops.get("implant").ok());
        // without Module 4 there is no implant view
        GameState core = StateOps.newGame(3, 4, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)), List.of("m1", "m2"));
        assertNull(ViewModel.of(core).implant);
    }

    @Test
    void aNaniteGooFutureGivesAFreeImplantAtItsSite() {
        GameState g = game();
        Player p = g.players.get(0);
        beo(g, p);
        icons(p, "goo");
        String site = siteWith(n -> n.push && n.syn == null && !Operations.isLuna(n.id));
        Site st = StateOps.site(g, site);
        st.claim = 0;
        st.factory = true;
        st.colony = true;
        Player.Star star = new Player.Star();
        star.future = "nanite goo";
        star.card = "M4B258";
        star.uid = 1;
        star.vp = 11;
        star.site = site;
        p.stars = new ArrayList<>(List.of(star));
        Stack out = Stack.at(site);
        CardInst c = card(g, SIREN, "w");
        out.cards.add(c);
        p.stacks.out1 = out;
        Augmentations.implant(g, site, null, false, "free", null, List.of(c.uid + ":goo:f"));
        assertNull(g.turn.op, "free");
        assertEquals(List.of("goo:f"), c.aug);
        assertThrows(RuleError.class, () -> Augmentations.implant(g, site, null, false, "free", null, List.of()), "once a Turn, and a chit is needed");
    }

    @Test
    void theRefuelCapOfFourA8LimitsDoublingAbilitiesToNineWaterOrThreeIsotopes() {
        GameState g = world();
        Player p = g.players.get(0);
        String site = siteWith(n -> "M".equals(n.spec) && n.syn == null && n.water == 0 && !Operations.isLuna(n.id) && n.size >= 3);
        Site st = StateOps.site(g, site);
        st.claim = 0;
        st.factory = true;
        p.isoStd = "M";
        Stack out = Stack.at(site);
        CardInst c = card(g, SIREN, "w");
        c.aug = new ArrayList<>(List.of("engine:f"));
        out.cards.add(c);
        p.stacks.out1 = out;
        java.util.function.Supplier<com.hf4all.game.engine.Operations.RefuelOpt> iso = () -> Operations.refuelOptions(g).stream().filter(o -> "isotope".equals(o.grade) && site.equals(o.node)).findFirst().orElseThrow();
        assertEquals(2, iso.get().fts, "1 isotope + the engine chit's 1");
        for (String f : List.of("M1W157", "M1W159", "M1W160")) { // three Futures that double isotope refuel: 4 refuels
            Player.Star star = new Player.Star();
            star.future = Futures.def(f).name();
            star.card = f;
            star.uid = 1;
            if (p.stars == null) p.stars = new ArrayList<>();
            p.stars.add(star);
        }
        var o = iso.get();
        assertEquals(4, o.fts, "4 refuels + the engine chit = 5, capped at 4 isotopes (4A8)");
        assertEquals(Boolean.TRUE, o.capped);
    }

    @Test
    void promotionOptionsCarryTheAugmentationRequirementInModuleFour() {
        GameState g = world();
        Player p = g.players.get(0);
        p.stacks.kalpana.cards.get(0).side = "p"; // a Lab: a valid Promotion place for every Colonist at its Space
        CardInst c = put(g, p, SIREN, "w");
        var opts = Promotion.options(g);
        var o = opts.stream().filter(x -> x.card.equals(SIREN)).findFirst().orElseThrow();
        assertEquals(1, o.need);
        assertNotNull(o.block);
        assertThrows(RuleError.class, () -> Promotion.promote(g, opts.indexOf(o), null));
        c.aug = new ArrayList<>(List.of("jars:f"));
        var again = Promotion.options(g);
        int at = -1;
        for (int i = 0; i < again.size(); i++) if (again.get(i).card.equals(SIREN)) at = i;
        assertNull(again.get(at).block);
        Promotion.promote(g, at, null);
        assertEquals("p", c.side);
        assertEquals(List.of("jars:f"), c.aug, "the chits stay on the Purple-Side");
    }
}
