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
import com.hf4all.game.model.Score;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Futures, part 1 (1D): setup, the 32 Future descriptors, the requirement checkers, the Epic Hazard, stars and scoring. */
class FuturesTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameMap map() { return GameData.get().map; }

    private static GameState game() {
        return StateOps.newGame(7, 2, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)), List.of("m0", "m1", "m2"), false, true);
    }

    private static Player cur(GameState g) { return g.players.get(g.current); }

    private static CardInst card(GameState g, String id, String side) { return CardInst.patent(id, side, Operations.newUid(g)); }

    private static void rpc(GameState g, String name, String json) { Rpc.call(g, name, JsonParser.parseString(json).getAsJsonArray()); }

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

    /** The supports a TW thruster of a Future needs to be Operational: a pulsed generator and radiators. */
    private static final List<String[]> SUPPORTS = List.of(new String[] {"CG111", "b"}, new String[] {"CD093", "w"}, new String[] {"CD092", "w"});

    /** A Future card (Purple-Side) of player 0 in a stack of its own at {@code node}, with a Human (the Crew) there too. */
    private static Fx world(String cardId, String key, String node) {
        Fx w = new Fx();
        w.g = game();
        w.g.current = 0;
        w.p = cur(w.g);
        Stack s = Stack.at(node);
        w.card = card(w.g, cardId, "p");
        s.cards.add(w.card);
        if (cardId.startsWith("M1W")) for (String[] sup : SUPPORTS) s.cards.add(card(w.g, sup[0], sup[1]));
        w.p.stacks.set(key, s);
        w.key = key;
        if (!key.equals("out2")) {   // the Crew stands next to it
            Stack c = Stack.at(node);
            c.cards.add(w.p.stacks.leo.cards.remove(0));
            w.p.stacks.out2 = c;
        }
        return w;
    }

    private static final class Fx {
        GameState g;
        Player p;
        String key;
        CardInst card;

        Futures.Check check() { return Futures.evaluate(g, p, key, 0, false); }

        /** Texts of the lines that do not hold. */
        List<String> missing() { return check().items.stream().filter(i -> !i.ok()).map(Futures.Item::text).toList(); }

        boolean ok() { return check().ok; }
    }

    private static Site factory(GameState g, String site, int owner) {
        Site s = StateOps.site(g, site);
        s.factory = true;
        s.claim = owner;
        return s;
    }

    /** A node (not a Site) with the Site adjacent, for an Anchored Bernal whose Dirtside the Site is. */
    private static String nodeNextTo(String site) {
        for (GameMap.Node n : map().nodes().values()) if (!n.isSite() && !BernalStack.isHomeOrbit(n.id) && map().adjacentSites(n.id).contains(site)) return n.id;
        throw new IllegalStateException(site);
    }

    /** An Anchored Bernal of {@code p} at {@code node} on the given side. */
    private static Stack bernal(GameState g, Player p, String key, String node, String side) {
        Stack s = Stack.at(node);
        s.cards.add(card(g, "M2B170", side));
        s.anchored = Operations.newUid(g);
        p.stacks.set(key, s);
        return s;
    }

    private static String siteWhere(java.util.function.Predicate<GameMap.Node> f) {
        for (GameMap.Node n : map().nodes().values()) if (n.isSite() && f.test(n)) return n.id;
        throw new IllegalStateException();
    }

    /** A Bernal at {@code node} with Dirtsides on all given Sites (anyone's Factories). */
    private static void dirtsides(GameState g, int owner, String... sites) { for (String s : sites) factory(g, s, owner); }

    /* ---------------------------------------------------------------------------------------------- setup */

    @Test
    void futuresNeedAllThreeModulesAndMakeTheGame84Years() {
        var ps = List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0));
        assertThrows(RuleError.class, () -> StateOps.newGame(1, 4, ps, List.of("m1", "m2"), false, true));
        assertThrows(RuleError.class, () -> StateOps.newGame(1, 4, ps, null, false, true));
        GameState g = StateOps.newGame(1, 4, ps, List.of("m0", "m1", "m2"), false, true);
        assertEquals(Boolean.TRUE, g.config.futures);
        assertEquals(7, g.config.cycles);
        assertEquals(7, g.seniority);
        assertNotNull(ViewModel.of(g).futures);
        // without the option nothing of it exists
        GameState n = StateOps.newGame(1, 4, ps, List.of("m0", "m1", "m2"));
        assertNull(n.config.futures);
        assertNull(ViewModel.of(n).futures);
        assertNull(n.players.get(0).stars);
        assertFalse(Futures.enabled(n));
        assertNull(Events.score(n, 0).futures);
    }

    @Test
    void everyPurpleFutureCardHasADescriptorWithItsPrintedVp() {
        CardDb db = GameData.get().cards;
        Pattern vp = Pattern.compile("(\\d+) ?VP");
        int seen = 0;
        for (String deck : List.of("gw", "freighter", "colonist", "spaceborn", "m4robot")) {
            for (CardDb.CardDef c : db.deck(deck)) {
                CardDb.CardSide p = c.b != null && c.w == null ? c.p : c.p;
                if (p == null || p.future == null) continue;
                seen++;
                Futures.Def d = Futures.def(c.id);
                assertNotNull(d, c.id + " " + p.name);
                assertTrue(p.future.toUpperCase().startsWith(d.name().toUpperCase().replace('-', ' ').replace("MINI BLACK", "MINI-BLACK")) || p.future.toLowerCase().contains(d.name().split(" ")[0].toLowerCase()), p.future);
                Matcher m = vp.matcher(p.future);
                if (d.vpKind().equals("fixed") && d.vp() > 0) {
                    boolean found = false;
                    while (m.find()) if (Integer.parseInt(m.group(1)) == d.vp()) found = true;
                    assertTrue(found, c.id + " prints " + d.vp() + " VP: " + p.future);
                }
                boolean printedEndgame = Pattern.compile("(?i)end ?game").matcher(p.future).find();
                assertEquals(printedEndgame && !d.name().equals("new venus") && !d.name().equals("footfall"), d.endgame(), c.id + " endgame flag: " + p.future);
                assertEquals(p.future.contains("Casus belli"), d.casus(), c.id + " casus belli: " + p.future);
            }
        }
        assertEquals(48, seen, "32 Future texts on the Module 1 / 2 cards and 16 on the Module 4 Colonists");
        assertEquals(48, Futures.BY_CARD.size());
    }

    /* ---------------------------------------------------------------------------------------------- general conditions */

    @Test
    void theCardMustBeOperationalAndAHumanAtItsSpace() {
        Fx w = world("M1W160", "out1", "217");
        String site = siteWhere(n -> "H".equals(n.spec) && n.syn == null && !Operations.isLuna(n.id));
        dirtsides(w.g, 0, site);
        bernal(w.g, w.p, "kalpana", nodeNextTo(site), "p");
        w.p.stacks.kalpana.node = nodeNextTo(site);
        assertTrue(w.ok(), String.join("; ", w.missing()));
        // no Human at its Space
        w.p.stacks.out2.node = "90";
        assertTrue(w.missing().stream().anyMatch(t -> t.contains("A Human of yours")), "the Crew left");
        w.p.stacks.out2.node = "217";
        // not Operational without its generator
        w.p.stacks.out1.cards.removeIf(c -> c.id.equals("CG111"));
        assertTrue(w.missing().stream().anyMatch(t -> t.contains("Operational")));
    }

    /* ---------------------------------------------------------------------------------------------- TW thruster Futures */

    @Test
    void spacefaringNeedsABernalWith8DirtsideHydration() {
        Fx w = world("M1W156", "out1", "217");
        String x = null;
        for (GameMap.Node n : map().nodes().values()) {
            if (n.isSite()) continue;
            int sum = 0;
            for (String s : map().adjacentSites(n.id)) sum += map().node(s).water;
            if (sum >= 8 && map().adjacentSites(n.id).size() <= 3 && !BernalStack.isHomeOrbit(n.id)) { x = n.id; break; }
        }
        assertNotNull(x);
        assertTrue(w.missing().stream().anyMatch(t -> t.contains("8+ dirtside hydration")));
        Stack b = bernal(w.g, w.p, "kalpana", x, "w");
        for (String s : map().adjacentSites(x)) factory(w.g, s, 1);
        assertTrue(w.ok(), String.join("; ", w.missing()));
        // 7 hydration is not enough
        Site one = StateOps.site(w.g, map().adjacentSites(x).get(0));
        int hyd = map().adjacentSites(x).stream().mapToInt(s -> map().node(s).water).sum();
        assertTrue(hyd >= 8);
        one.factory = false;
        if (map().adjacentSites(x).stream().filter(s -> StateOps.site(w.g, s).factory).mapToInt(s -> map().node(s).water).sum() >= 8) return;
        assertFalse(w.ok());
        assertTrue(b.anchored != null);
    }

    @Test
    void miniBlackHoleAtACentaurSpendsTenIsotopeFts() {
        String centaur = siteWhere(n -> n.centaur);
        Fx w = world("M1W157", "out1", centaur);
        assertTrue(w.missing().stream().anyMatch(t -> t.contains("Industrialized centaur")));
        factory(w.g, centaur, 1);   // anyone's Factory industrializes it
        assertTrue(w.missing().stream().anyMatch(t -> t.contains("10 isotope FTs")));
        w.p.stacks.out1.setIsoFts(10);
        assertTrue(w.ok(), String.join("; ", w.missing()));
        w.p.stacks.out1.setIsoFts(9);
        assertFalse(w.ok());
        w.p.stacks.out1.setIsoFts(12);
        rpc(w.g, "ops.epicFuture", "[\"out1\", 0, \"out2\", 0, true]");
        assertEquals(2, w.p.stacks.out1.isoFtsOr0(), "10 isotope FTs spent");
        assertEquals(1, w.p.stars.size());
        // a plain Site is no centaur
        Fx v = world("M1W157", "out1", "217");
        factory(v.g, "217", 0);
        assertTrue(v.missing().stream().anyMatch(t -> t.contains("Industrialized centaur")));
    }

    @Test
    void massBeamFusionCandleAndProtiumNeedPromotedBernalsWithTheirDirtsides() {
        // Mass Beam: an Io or Triton Dirtside
        String io = "615";
        Fx w = world("M1W158", "out1", "217");
        assertFalse(w.ok());
        factory(w.g, io, 1);
        bernal(w.g, w.p, "kalpana", nodeNextTo(io), "w");
        assertFalse(w.ok(), "the Bernal is not promoted");
        w.p.stacks.kalpana.cards.get(0).side = "p";
        assertTrue(w.ok(), String.join("; ", w.missing()));
        // Fusion Candle: a Colony on Triton and a Neptune Aerostat Dirtside
        Fx f = world("M1W159", "out1", "217");
        factory(f.g, "770", 1);
        bernal(f.g, f.p, "kalpana", nodeNextTo("770"), "p");
        assertTrue(f.missing().stream().anyMatch(t -> t.contains("Colony on Triton")));
        Site t = factory(f.g, "752", 0);
        t.colony = true;
        assertTrue(f.ok(), String.join("; ", f.missing()));
        f.g.sites.get("752").claim = 1;
        assertFalse(f.ok(), "the Colony must be yours");
        // Protium: an H Dirtside
        String h = siteWhere(n -> "H".equals(n.spec) && n.syn == null && !Operations.isLuna(n.id));
        Fx pr = world("M1W160", "out1", "217");
        factory(pr.g, h, 1);
        bernal(pr.g, pr.p, "stanford", nodeNextTo(h), "p");
        assertTrue(pr.ok(), String.join("; ", pr.missing()));
        pr.p.stacks.stanford.cards.get(0).side = "w";
        assertFalse(pr.ok());
    }

    /* ---------------------------------------------------------------------------------------------- Freighter Futures */

    @Test
    void terraformBeehiveAndAntimatterNeedTheFreighterAtAPromotedBernal() {
        String atmo = siteWhere(n -> n.atmo && !"mars".equals(n.z) && n.syn == null);
        Fx w = world("M1F163", "freighter", nodeNextTo(atmo));
        factory(w.g, atmo, 1);
        bernal(w.g, w.p, "kalpana", nodeNextTo(atmo), "p");
        assertTrue(w.ok(), String.join("; ", w.missing()));
        // a martian Atmospheric Dirtside does not count
        Fx m = world("M1F163", "freighter", nodeNextTo("340"));
        factory(m.g, "340", 1);
        bernal(m.g, m.p, "kalpana", nodeNextTo("340"), "p");
        assertFalse(m.ok());
        // the Freighter elsewhere
        w.p.stacks.freighter.node = "90";
        w.p.stacks.out2.node = "90";
        assertFalse(w.ok());
        // Beehive Ark: the Bernal anchored at a Synodic Comet
        String comet = siteWhere(n -> n.syn != null);
        Fx b = world("M1F164", "freighter", comet);
        bernal(b.g, b.p, "kalpana", comet, "p");
        assertTrue(b.ok(), String.join("; ", b.missing()));
        Fx nb = world("M1F164", "freighter", "217".equals(comet) ? "132" : "217");
        bernal(nb.g, nb.p, "kalpana", nb.p.stacks.freighter.node, "p");
        assertFalse(nb.ok() && map().node(nb.p.stacks.freighter.node).syn == null);
        // Antimatter: an S Dirtside
        String s = siteWhere(n -> "S".equals(n.spec) && n.syn == null);
        Fx a = world("M1F168", "freighter", nodeNextTo(s));
        factory(a.g, s, 1);
        bernal(a.g, a.p, "kalpana", nodeNextTo(s), "p");
        assertTrue(a.ok(), String.join("; ", a.missing()));
    }

    @Test
    void exoplanetHuntAndGoldenApplesNeedTheirClaimAndFactory() {
        Fx w = world("M1F165", "freighter", "217");
        assertFalse(w.ok());
        Site sedna = StateOps.site(w.g, "865");
        sedna.claim = 0;
        assertTrue(w.ok(), String.join("; ", w.missing()));
        sedna.claim = 1;
        assertFalse(w.ok(), "an opponent's Claim does not do");
        Fx k = world("M1F167", "freighter", "619");
        assertFalse(k.ok());
        factory(k.g, "619", 0);
        assertTrue(k.ok(), String.join("; ", k.missing()));
        k.p.stacks.freighter.node = "217";
        k.p.stacks.out2.node = "217";
        assertFalse(k.ok(), "the Freighter and the Human must be on Kreutz");
    }

    @Test
    void theBeanstalkNeedsThreeElevatorsAnEndAndNoOtherOwner() {
        Fx w = world("M1F166", "freighter", "114");   // Aristarchus: an end of the Luna elevator
        w.g.elevators = new ArrayList<>(List.of("luna", "mars"));
        assertTrue(w.missing().stream().anyMatch(t -> t.contains("3 or more Space Elevators")));
        w.g.elevators.add("saturn");
        assertTrue(w.ok(), String.join("; ", w.missing()));
        w.p.stacks.freighter.node = "217";
        w.p.stacks.out2.node = "217";
        assertTrue(w.missing().stream().anyMatch(t -> t.contains("end of a built Space Elevator")));
        w.p.stacks.freighter.node = "114";
        w.p.stacks.out2.node = "114";
        // player 1 has the star: only one player may complete the Beanstalk
        Player.Star star = new Player.Star();
        star.future = "beanstalk";
        star.card = "M1F166";
        w.g.players.get(1).stars = new ArrayList<>(List.of(star));
        assertTrue(w.missing().stream().anyMatch(t -> t.contains("Beanstalk star")));
        // the Colonist Beanstalk has no place to be
        Fx c = world("M2C192", "out1", "217");
        c.g.elevators = new ArrayList<>(List.of("luna", "mars", "saturn"));
        assertTrue(c.ok(), String.join("; ", c.missing()));
    }

    /* ---------------------------------------------------------------------------------------------- Colonist Futures */

    @Test
    void supremeCultAndEtLifeAndAerostatAndSubmarinerAndTno() {
        Fx s = world("M2C181", "out1", "217");
        s.g.assembly.law = "honor";
        assertFalse(s.ok());
        s.g.assembly.law = "authority";
        assertTrue(s.ok(), String.join("; ", s.missing()));
        // ET Life: 2 Astrobiological Colonies
        Fx e = world("M2C187", "out1", "217");
        List<String> astro = new ArrayList<>();
        for (GameMap.Node n : map().nodes().values()) if (n.isSite() && n.astro && astro.size() < 3) astro.add(n.id);
        factory(e.g, astro.get(0), 0).colony = true;
        assertFalse(e.ok());
        factory(e.g, astro.get(1), 0).colony = true;
        assertTrue(e.ok(), String.join("; ", e.missing()));
        // Aerostat: a promoted Bernal with an Aerostat Dirtside
        Fx a = world("M2C188", "out1", "217");
        assertFalse(a.ok());
        factory(a.g, "770", 1);
        bernal(a.g, a.p, "kalpana", nodeNextTo("770"), "p");
        assertTrue(a.ok(), String.join("; ", a.missing()));
        // Submariner: 3 Submarine Factories or Colonies
        Fx m = world("M2C191", "out1", "217");
        List<String> subs = new ArrayList<>();
        for (GameMap.Node n : map().nodes().values()) if (n.isSite() && n.sub && subs.size() < 3) subs.add(n.id);
        factory(m.g, subs.get(0), 0);
        factory(m.g, subs.get(1), 0);
        assertFalse(m.ok());
        StateOps.site(m.g, subs.get(2)).claim = 0;
        StateOps.site(m.g, subs.get(2)).colony = true;
        assertTrue(m.ok(), String.join("; ", m.missing()));
        // TNO: 2 industrialized Sites in the Neptune zone
        Fx t = world("M2C193", "out1", "217");
        List<String> nep = new ArrayList<>();
        for (GameMap.Node n : map().nodes().values()) if (n.isSite() && "neptune".equals(n.z) && nep.size() < 2) nep.add(n.id);
        factory(t.g, nep.get(0), 0);
        assertFalse(t.ok());
        factory(t.g, nep.get(1), 0);
        assertTrue(t.ok(), String.join("; ", t.missing()));
    }

    @Test
    void setiNeedsAFactoryInEachTrojanCamp() {
        Fx w = world("M2C184", "out1", "217");
        factory(w.g, "595", 0);
        assertFalse(w.ok());
        factory(w.g, "494", 0);
        assertTrue(w.ok(), String.join("; ", w.missing()));
        w.g.sites.get("595").claim = 1;
        assertFalse(w.ok());
    }

    @Test
    void secessionDysonPanSapiensAndArtificialConsciousness() {
        // Secession: 2 promoted Human Colonists at a promoted Anchored Bernal
        String site = siteWhere(n -> "S".equals(n.spec) && n.syn == null);
        String bn = nodeNextTo(site);
        Fx w = world("M2C182", "out1", bn);
        bernal(w.g, w.p, "kalpana", bn, "p");
        assertFalse(w.ok());
        w.p.stacks.out1.cards.add(card(w.g, "M2C183", "p"));
        assertTrue(w.ok(), String.join("; ", w.missing()));
        // the Soldier Caste variant needs a Dirtside of Size 5+
        Fx sc = world("M2C185", "out1", bn);
        bernal(sc.g, sc.p, "kalpana", bn, "w");
        sc.p.stacks.out1.cards.add(card(sc.g, "M2C183", "p"));
        String big = siteWhere(n -> n.size >= 5 && n.syn == null && !map().adjacentSites(nodeNextTo(n.id)).isEmpty());
        factory(sc.g, big, 1);
        sc.p.stacks.kalpana.node = nodeNextTo(big);
        sc.p.stacks.out1.node = nodeNextTo(big);
        sc.p.stacks.out2.node = nodeNextTo(big);
        assertTrue(sc.ok(), String.join("; ", sc.missing()));
        // Dyson Bubble: both Sites of Mercury industrialized by anyone
        Fx d = world("M2C190", "out1", "217");
        factory(d.g, "345", 1);
        assertFalse(d.ok());
        factory(d.g, "346", 0);
        assertTrue(d.ok(), String.join("; ", d.missing()));
        // Pan Sapiens: 3 of your Factories connected to elevators
        Fx ps = world("M2C189", "out1", "217");
        ps.g.elevators = new ArrayList<>(List.of("luna", "mars", "saturn"));
        factory(ps.g, "114", 0);
        factory(ps.g, "341", 0);
        assertFalse(ps.ok());
        factory(ps.g, "1188", 0);
        assertTrue(ps.ok(), String.join("; ", ps.missing()));
        // Artificial Consciousness: 2 promoted Colonists at an Astrobiology Dirtside
        String astro = siteWhere(n -> n.astro && n.syn == null && !n.id.equals("114"));
        Fx ac = world("M2C183", "out1", astro);
        bernal(ac.g, ac.p, "kalpana", nodeNextTo(astro), "w");
        factory(ac.g, astro, 1);
        assertFalse(ac.ok());
        ac.p.stacks.out1.cards.add(card(ac.g, "M2C184", "p"));
        assertTrue(ac.ok(), String.join("; ", ac.missing()));
    }

    @Test
    void upliftNeeds20AquasAndAHumanAtAPromotedBernalAndSpendsThem() {
        String site = siteWhere(n -> "S".equals(n.spec) && n.syn == null);
        String bn = nodeNextTo(site);
        Fx w = world("M2C194", "out1", bn);
        bernal(w.g, w.p, "kalpana", bn, "p");
        w.p.aquas = 19;
        assertTrue(w.missing().stream().anyMatch(t -> t.contains("20 Aquas")));
        w.p.aquas = 25;
        assertTrue(w.ok(), String.join("; ", w.missing()));
        w.g.emancipated = true;
        assertTrue(w.missing().stream().anyMatch(t -> t.contains("not Emancipated")));
        w.g.emancipated = null;
        rpc(w.g, "ops.epicFuture", "[\"out1\", 0, \"out2\", 0, true]");
        assertEquals(1, w.p.stars.size());
        assertEquals("uplift", w.p.stars.get(0).future);
        assertEquals(25 - 20 - Actions.finaoCost(w.g, w.p), w.p.aquas, "20 Aquas and the FINAO cost");
    }

    @Test
    void cometStrikeNeedsAnIndustrializedSyntheticCometAndAStrongThruster() {
        String comet = siteWhere(n -> n.syn != null);
        Fx w = world("M2C180", "out1", comet);
        assertTrue(w.missing().stream().anyMatch(t -> t.contains("Industrialized Synodic Comets")));
        factory(w.g, comet, 0);
        assertTrue(w.missing().stream().anyMatch(t -> t.contains("net thrust 7+")), "no Rocket there");
        // a Rocket with a strong thruster there: decommissioned by the attempt, the Site is busted
        Stack r = Stack.at(comet);
        r.cards.add(card(w.g, "M1W159", "p"));
        r.cards.add(card(w.g, "CG111", "b"));
        r.cards.add(card(w.g, "CD093", "w"));
        w.p.stacks.rocket = r;
        StateOps.syncRocketDry(w.p);
        var plans = Movement.thrustOptions(w.g, null);
        assertTrue(plans.stream().anyMatch(p -> p.net >= 7), "the Daedalus thruster has net thrust " + plans.stream().map(p -> p.net).toList());
        assertTrue(w.ok(), String.join("; ", w.missing()));
        rpc(w.g, "ops.epicFuture", "[\"out1\", 0, \"out2\", 0, true]");
        assertEquals(List.of("CD093"), w.p.stacks.rocket.cards.stream().map(c -> c.id).toList(), "the thruster and its generator were decommissioned; the radiator is no support and stays");
        Site s = w.g.sites.get(comet);
        assertTrue(s.busted && !s.factory && s.claim == null, "the Site is busted, its Claim and Factory removed");
        assertEquals("new venus", w.p.stars.get(0).future);
    }

    @Test
    void theAdAstraAndStarWispFuturesNeedTheirSpaces() {
        for (String id : List.of("M1W161", "M1W162", "M1F169")) {
            Fx w = world(id, id.startsWith("M1W") ? "out1" : "freighter", "217");
            Futures.Check c = w.check();
            assertFalse(c.ok, id);
            assertTrue(c.items.stream().noneMatch(Futures.Item::notYet), id + " is no stub any more");
            assertThrows(RuleError.class, () -> rpc(w.g, "ops.epicFuture", "[\"" + w.key + "\", 0, \"out2\", 0, true]"));
        }
    }

    /* ---------------------------------------------------------------------------------------------- the Epic Hazard */

    private static Fx supremeCult() {
        Fx w = world("M2C181", "out1", "217");
        w.g.assembly.law = "authority";
        return w;
    }

    @Test
    void aSuccessfulEpicHazardGivesAStarAndSpendsTheOperation() {
        Fx w = supremeCult();
        rig(w.g, 2);
        int aquas = w.p.aquas;
        rpc(w.g, "ops.epicFuture", "[\"out1\", 0, \"out2\", 0, false]");
        assertEquals(1, w.p.stars.size());
        Player.Star star = w.p.stars.get(0);
        assertEquals("supreme cult", star.future);
        assertEquals(10, star.vp);
        assertEquals(Boolean.TRUE, star.endgame);
        assertEquals("epicHazard", w.g.turn.op);
        assertEquals(aquas, w.p.aquas, "the roll costs nothing");
        assertEquals(1, w.p.stacks.out2.cards.size(), "the Crew survived");
        // one Operation per Turn, and once per player
        assertThrows(RuleError.class, () -> rpc(w.g, "ops.epicFuture", "[\"out1\", 0, \"out2\", 0, false]"));
        w.g.turn.op = null;
        assertTrue(w.missing().stream().anyMatch(t -> t.contains("once per player")));
        assertThrows(RuleError.class, () -> rpc(w.g, "ops.epicFuture", "[\"out1\", 0, \"out2\", 0, false]"));
    }

    @Test
    void aFailedRollKillsTheHumanButNotTheFutureCard() {
        Fx w = supremeCult();
        // the Crew takes the risk: a 1 decommissions the Crew, the Purple-Side card stays
        rig(w.g, 1);
        rpc(w.g, "ops.epicFuture", "[\"out1\", 0, \"out2\", 0, false]");
        assertNull(w.p.stars, "no star");
        assertEquals("epicHazard", w.g.turn.op, "the Operation is spent");
        assertTrue(w.p.stacks.out1 != null && w.p.stacks.out1.cards.stream().anyMatch(c -> c.id.equals("M2C181")), "the Future card is still in play");
        assertTrue(w.p.stacks.out2 == null || w.p.stacks.out2.cards.stream().noneMatch(c -> c.crew != null), "the Crew died");
        // when the Colonist itself is the unit it is lost (it goes back to the queue)
        Fx c = supremeCult();
        rig(c.g, 1);
        rpc(c.g, "ops.epicFuture", "[\"out1\", 0, \"out1\", 0, false]");
        assertNull(c.p.stars);
        assertTrue(c.p.stacks.out1 == null || c.p.stacks.out1.cards.stream().noneMatch(x -> x.id.equals("M2C181")));
    }

    @Test
    void finaoAvoidsTheRollAndNeedsAnHumanAtTheSpace() {
        Fx w = supremeCult();
        int cost = Actions.finaoCost(w.g, w.p);
        int aquas = w.p.aquas;
        long rng = w.g.rng;
        rpc(w.g, "ops.epicFuture", "[\"out1\", 0, \"out2\", 0, true]");
        assertEquals(aquas - cost, w.p.aquas);
        assertEquals(rng, w.g.rng, "no die was rolled");
        assertEquals(1, w.p.stars.size());
        // the unit must be a Human of the player at the Space
        Fx v = supremeCult();
        v.p.stacks.out2.node = "90";
        assertThrows(RuleError.class, () -> rpc(v.g, "ops.epicFuture", "[\"out1\", 0, \"out2\", 0, true]"));
        assertThrows(RuleError.class, () -> rpc(world("M2C181", "out1", "217").g, "ops.epicFuture", "[\"out1\", 0, \"out2\", 0, true]"), "requirements not met");
    }

    @Test
    void onlyOnePlayerMayCompleteTheBeanstalk() {
        Fx w = world("M2C192", "out1", "217");
        w.g.elevators = new ArrayList<>(List.of("luna", "mars", "saturn"));
        rpc(w.g, "ops.epicFuture", "[\"out1\", 0, \"out2\", 0, true]");
        assertEquals("beanstalk", w.p.stars.get(0).future);
        // the other player holds a Beanstalk card too, but may not complete it
        Player q = w.g.players.get(1);
        w.g.current = 1;
        w.g.turn = com.hf4all.game.model.Turn.fresh();
        Stack s = Stack.at("217");
        s.cards.add(card(w.g, "M1F166", "p"));
        q.stacks.freighter = s;
        Stack crew = Stack.at("217");
        crew.cards.add(q.stacks.leo.cards.remove(0));
        q.stacks.out2 = crew;
        Futures.Check c = Futures.evaluate(w.g, q, "freighter", 0, false);
        assertTrue(c.items.stream().anyMatch(i -> !i.ok() && i.text().contains("Beanstalk star")));
    }

    /* ---------------------------------------------------------------------------------------------- scoring */

    private static Player.Star star(Player p, String cardId, String name, int vp, boolean endgame) {
        Player.Star st = new Player.Star();
        st.future = name;
        st.card = cardId;
        st.vp = vp;
        st.endgame = endgame ? Boolean.TRUE : null;
        if (p.stars == null) p.stars = new ArrayList<>();
        p.stars.add(st);
        return st;
    }

    @Test
    void starsScoreTheirVpAndFormulaFutures() {
        Fx w = world("M2C190", "out1", "217");   // Dyson Bubble: 5 VP per Factory on Mercury
        Player.Star dyson = star(w.p, "M2C190", "dyson bubble", 0, false);
        dyson.uid = w.card.uid;
        factory(w.g, "345", 1);
        factory(w.g, "346", 0);
        assertEquals(10, Futures.starVp(w.g, w.p, dyson), "any player's Factories on Mercury");
        Score s = Events.score(w.g, 0);
        assertEquals(10, s.futures);
        assertEquals(1, s.stars.size());
        assertEquals(s.tokens + s.stock + s.colonyBonus + s.glory + s.heroism + 10 + s.politics + (s.bernal == null ? 0 : s.bernal), s.total);
        // fixed VP of a plain Future, kept when its card is gone
        Player.Star terraform = star(w.p, "M1F163", "terraform", 8, false);
        assertEquals(8, Futures.starVp(w.g, w.p, terraform), "permanent, the card need not be in play");
        // ET Life: +2 per Astrobiological Colony (Endgame); Pan Sapiens: +2 per glory chit (Endgame)
        Fx e = world("M2C187", "out1", "217");
        Player.Star et = star(e.p, "M2C187", "et life", 0, true);
        et.uid = e.card.uid;
        List<String> astro = new ArrayList<>();
        for (GameMap.Node n : map().nodes().values()) if (n.isSite() && n.astro && astro.size() < 3) astro.add(n.id);
        for (String a : astro) factory(e.g, a, 0).colony = true;
        assertEquals(6, Futures.starVp(e.g, e.p, et));
        Fx pan = world("M2C189", "out1", "217");
        Player.Star ps = star(pan.p, "M2C189", "pan sapiens", 0, true);
        ps.uid = pan.card.uid;
        pan.g.elevators = new ArrayList<>(List.of("luna", "mars", "saturn"));
        for (String id : List.of("114", "341", "1188")) factory(pan.g, id, 0);
        pan.p.glories.add(new Player.Glory("mars", 2));
        pan.p.glories.add(new Player.Glory("venus", 2));
        assertEquals(4, Futures.starVp(pan.g, pan.p, ps), "2 VP per glory chit");
        // Beanstalk: +3 per connected Factory of any player
        Fx bs = world("M2C192", "out1", "217");
        Player.Star b = star(bs.p, "M2C192", "beanstalk", 0, true);
        b.uid = bs.card.uid;
        bs.g.elevators = new ArrayList<>(List.of("luna", "mars", "saturn"));
        factory(bs.g, "114", 1);
        factory(bs.g, "341", 0);
        assertEquals(6, Futures.starVp(bs.g, bs.p, b));
    }

    @Test
    void anEndgameStarIsReturnedWhenItsRequirementsNoLongerHold() {
        Fx w = world("M1F165", "freighter", "217");   // Exoplanet Hunt: Claim Sedna (Endgame) 12 VP
        StateOps.site(w.g, "865").claim = 0;
        Player.Star st = star(w.p, "M1F165", "exoplanet hunt", 12, true);
        st.uid = w.card.uid;
        assertEquals(12, Futures.starVp(w.g, w.p, st));
        assertTrue(Futures.starActive(w.g, w.p, st));
        w.g.sites.get("865").claim = 1;   // a Claim Jump
        assertEquals(0, Futures.starVp(w.g, w.p, st), "the Claim is gone: the star is returned to the supply");
        assertFalse(Futures.starActive(w.g, w.p, st));
        assertEquals(0, Events.score(w.g, 0).futures);
        assertFalse(Events.score(w.g, 0).stars.get(0).active);
        w.g.sites.get("865").claim = 0;
        assertEquals(12, Futures.starVp(w.g, w.p, st));
        // the card (or its Human) gone cancels it as well
        w.p.stacks.out2.node = "90";
        assertEquals(0, Futures.starVp(w.g, w.p, st), "no Human with the Freighter");
        w.p.stacks.out2.node = "217";
        w.p.stacks.freighter = null;
        assertEquals(0, Futures.starVp(w.g, w.p, st), "the Freighter card is lost");
        // a non-Endgame star survives the loss of its card
        Player.Star plain = star(w.p, "M1F163", "terraform", 8, false);
        assertEquals(8, Futures.starVp(w.g, w.p, plain));
    }

    @Test
    void theClientViewListsTheRequirementLines() {
        Fx w = supremeCult();
        var v = ViewModel.of(w.g);
        assertEquals(1, v.futures.size());
        var f = v.futures.get(0);
        assertEquals("supreme cult", f.name);
        assertTrue(f.ok);
        assertTrue(f.endgame);
        assertFalse(f.units.isEmpty());
        assertTrue(v.ops.get("epicHazard").ok(), "the Epic Hazard Operation is offered for a Future");
        w.g.assembly.law = "honor";
        assertFalse(ViewModel.of(w.g).futures.get(0).ok);
    }
}
