package com.hf4all.game.engine;

import com.google.gson.JsonParser;
import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.api.ViewModel;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.MoveState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Module 2 Colonists: limit, exomigration, emancipation, losses, Homesteading, professions and promoted abilities (2A4, 2A6, 2A7b, 2B6b, 2C). */
class ColonistsTest {

    private static final String BERNAL = "M2B170", BERNAL2 = "M2B171", GEN = "CG105", RAD = "CD092", RAD2 = "CD094";
    private static final String CYCLER = "91", PHOBOS = "260", NEAR_PHOBOS = "152", ARSIA = "341";
    // Colonists
    private static final String CALYPSO = "M2C180", SIREN = "M2C181", NEWATTICA = "M2C182", MALCOLM = "M2C183", BLUEGOO = "M2C184", SOLDIER = "M2C185",
            EUGENIC = "M2C186", RENTAL = "M2C187", ALCHEMIST = "M2C188", GROUPMIND = "M2C189", SVALBARD = "M2C190", ICEWORMS = "M2C191",
            MARTIAN = "M2C192", KALUGA = "M2C193", HALBONAUT = "M2C194", SECURITY = "M2C195", PETS = "M2C196", MATTER = "M2C197";

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState game(List<String> modules) {
        return StateOps.newGame(11, 4, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)), modules);
    }

    private static Player cur(GameState g) { return g.players.get(g.current); }

    private static CardInst card(GameState g, String id, String side) { return CardInst.patent(id, side, Operations.newUid(g)); }

    /** An Anchored Home Bernal at the Cycler, set up directly (no supports, no exomigration). */
    private static Stack home(GameState g, Player p) {
        Stack s = Stack.at(CYCLER);
        s.cards.add(card(g, BERNAL, "w"));
        s.anchored = Operations.newUid(g);
        p.stacks.kalpana = s;
        return s;
    }

    private static CardInst put(GameState g, Stack s, String id, String side) {
        CardInst c = card(g, id, side);
        s.cards.add(c);
        return c;
    }

    private static void queue(GameState g, String... ids) { g.colonists = new ArrayList<>(List.of(ids)); }

    private static String siteWithSpec(String spec) {
        for (var n : GameData.get().map.nodes().values()) if (n.isSite() && spec.equals(n.spec) && n.syn == null) return n.id;
        throw new IllegalStateException(spec);
    }

    private static String synodicSite() {
        for (var n : GameData.get().map.nodes().values()) if (n.isSite() && n.syn != null) return n.id;
        throw new IllegalStateException("synodic");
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

    /* ------------------------------------------------------------------ limit and exomigration (2Ca, 2A6) */

    @Test
    void theLimitIsOnePerAnchoredBernalAndTwoWhenPromoted() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        assertEquals(0, Colonists.limit(g, p));
        Stack s = home(g, p);
        assertEquals(1, Colonists.limit(g, p));
        s.cards.get(0).side = "p";
        assertEquals(2, Colonists.limit(g, p), "a Promoted Anchored Bernal supports 2");
        assertEquals(0, Colonists.limit(game(null), cur(game(null))), "no Colonists in a core game");
    }

    @Test
    void anchoringBringsAHumanAndRobotsDrawnOnTheWayGoToTheHand() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        Stack s = Stack.at(CYCLER);
        s.cards.add(card(g, BERNAL, "w"));
        s.cards.add(card(g, GEN, "b"));
        s.cards.add(card(g, RAD, "w"));
        p.stacks.kalpana = s;
        StateOps.syncFuelDry(p, "kalpana");
        queue(g, HALBONAUT, PETS, MALCOLM, SIREN);
        BernalStack.anchor(g, "kalpana", false);
        assertEquals(1, Colonists.count(p));
        assertTrue(p.stacks.kalpana.cards.stream().anyMatch(c -> MALCOLM.equals(c.id) && "w".equals(c.side)), "the Human enters the Home Bernal Stack");
        assertTrue(p.hand.containsAll(List.of(HALBONAUT, PETS)), "Robots go to the Hand and another exomigration follows");
        assertEquals(List.of(SIREN), g.colonists);
    }

    @Test
    void robotsInTheHandDoNotCountButRobotsOnTheMapDo() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        p.hand.add(HALBONAUT);
        assertEquals(0, Colonists.count(p));
        put(g, p.stacks.leo, HALBONAUT, "b");
        assertEquals(1, Colonists.count(p));
        assertFalse(Colonists.isHuman(g, p.stacks.leo.cards.get(p.stacks.leo.cards.size() - 1)), "a Robot is no Human until emancipated");
    }

    @Test
    void anEmptyQueueEmancipatesTheRobotsOnce() {
        GameState g = game(List.of("m2"));
        Player p = cur(g), q = g.players.get(1 - g.current);
        home(g, p);
        queue(g);
        p.hand.add(HALBONAUT);
        q.hand.add(PETS);
        q.hand.add(MATTER);
        Colonists.refill(g, p);
        assertTrue(Colonists.isEmancipated(g));
        assertEquals(1, Colonists.count(p), "one of the discarded Robots is this exomigration's Colonist");
        assertTrue(p.hand.stream().noneMatch(id -> Cards.sideStats(id, "b").robot != null), "no Robots remain in any Hand");
        assertTrue(q.hand.stream().noneMatch(id -> id.startsWith("M2C")));
        assertEquals(2, g.colonists.size(), "the rest are shuffled back into the queue");
        CardInst robot = Colonists.inPlay(p).get(0).card();
        assertTrue(Colonists.isHuman(g, robot), "from now on Robots are Humans for all purposes");
        // Humans protect: a Robot Colonist now guards its stack against glitches like a Human.
        assertTrue(StateOps.humansAt(g, CYCLER).contains(p.idx));
        // Once per game: with the queue empty again nothing more happens.
        g.colonists.clear();
        p.stacks.kalpana.cards.removeIf(Colonists::isColonist);
        Colonists.refill(g, p);
        assertEquals(0, Colonists.count(p));
    }

    @Test
    void unanchoringDiscardsColonistsOverTheNewLimit() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        home(g, p);
        factory(g, PHOBOS, 1);
        Stack s2 = Stack.at(NEAR_PHOBOS);
        s2.cards.add(card(g, BERNAL2, "w"));
        s2.anchored = Operations.newUid(g);
        p.stacks.stanford = s2;
        CardInst human = put(g, p.stacks.kalpana, MALCOLM, "w");
        CardInst robot = put(g, p.stacks.kalpana, HALBONAUT, "b");
        queue(g, SIREN);
        assertEquals(2, Colonists.limit(g, p));
        g.turn = com.hf4all.game.model.Turn.fresh();
        BernalStack.unanchor(g, "stanford", 0, List.of(human.uid));
        assertEquals(1, Colonists.count(p), "down to the new limit");
        assertEquals(List.of(SIREN, MALCOLM), g.colonists, "the chosen Human goes to the bottom of the queue, no exomigration");
        assertTrue(Colonists.inPlay(p).get(0).card() == robot);
        // Unanchoring the last Bernal discards the Robot to the Hand.
        BernalStack.unanchor(g, "kalpana", 0, null);
        assertEquals(0, Colonists.count(p));
        assertTrue(p.hand.contains(HALBONAUT));
    }

    /* ------------------------------------------------------------------ 2C2 Humans, Robots, losses */

    @Test
    void humanColonistsProtectAgainstGlitchesAndGuardAgainstFeloniesRobotsDoNot() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        Stack r = Stack.at("18");
        r.cards.add(card(g, "CT048", "w"));
        r.cards.add(card(g, MALCOLM, "w"));
        p.stacks.rocket = r;
        assertTrue(StateOps.humansAt(g, "18").contains(p.idx));
        assertFalse(Events.glitchCandidates(g, p.idx).contains("rocket"), "a Human protects the stack against Glitch events");
        r.cards.remove(1);
        r.cards.add(card(g, HALBONAUT, "b"));
        assertFalse(StateOps.humansAt(g, "18").contains(p.idx));
        assertTrue(Events.glitchCandidates(g, p.idx).contains("rocket"), "a Robot does not");
        // A Human Colonist defends against a Claim Jump / Hijack like the Crew.
        r.cards.remove(1);
        r.cards.add(card(g, MALCOLM, "w"));
        GameState h = game(List.of("m2"));
        Player q = h.players.get(1 - h.current);
        Stack os = Stack.at("18");
        os.cards.add(card(h, MALCOLM, "w"));
        q.stacks.out1 = os;
        h.anarchy = true;
        assertFalse(StateOps.felonyAt(h, cur(h), "18", true).ok, "the defending Human blocks the Felony");
    }

    @Test
    void murderingAHumanColonistIsAFelonyAndItReturnsWithoutExomigration() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        home(g, p);
        Stack out = Stack.at("18");
        CardInst human = put(g, out, MALCOLM, "p");
        p.stacks.out1 = out;
        queue(g, SIREN, PETS);
        assertThrows(RuleError.class, () -> Actions.voluntaryDecommission(g, "out1", 0), "voluntary decommission of a Human is a Felony (Murder/Suicide)");
        assertThrows(RuleError.class, () -> Actions.murder(g, p.idx, "out1", 0), "Felonies need the privilege or Anarchy");
        g.anarchy = true;
        assertTrue(Actions.murderOptions(g).stream().anyMatch(o -> o.key.equals("out1") && o.idx == 0 && o.ok), "the Human Colonist is a Murder/Suicide option");
        Actions.murder(g, p.idx, "out1", 0);
        assertNull(p.stacks.out1, "the emptied Outpost left the map");
        CardInst back = p.stacks.kalpana.cards.stream().filter(c -> MALCOLM.equals(c.id)).findFirst().orElseThrow();
        assertEquals("w", back.side, "back on its unpromoted side");
        assertEquals(List.of(SIREN, PETS), g.colonists, "no exomigration, the queue is untouched");
        assertEquals(1, Colonists.count(p));
    }

    @Test
    void anyOtherLossOfAHumanSendsItToTheQueueAndExomigrationRefills() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        Stack k = home(g, p);
        put(g, k, MALCOLM, "w");
        queue(g, SIREN);
        Actions.decommission(g, p.idx, "kalpana", 1, Actions.Decom.of(true, false, "flare"));
        assertEquals(List.of(SIREN, MALCOLM), g.colonists, "the Human goes to the bottom of the queue");
        StateOps.cleanupStacks(g, p);
        assertEquals(1, Colonists.count(p));
        assertTrue(k.cards.stream().anyMatch(c -> SIREN.equals(c.id)), "exomigration brought the next Human");
        // A Robot is decommissioned to the Hand.
        Stack r = Stack.at("18");
        put(g, r, PETS, "b");
        p.stacks.rocket = r;
        Actions.decommission(g, p.idx, "rocket", 0, Actions.Decom.of(true, false, "flare"));
        assertTrue(p.hand.contains(PETS));
    }

    @Test
    void aRobotProducedByETLivesAgainstTheLimitAndDownsizes() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        Stack k = home(g, p);
        CardInst old = put(g, k, MALCOLM, "w");
        String site = siteWithSpec("H");
        factory(g, site, p.idx);
        Stack out = Stack.at(site);
        p.stacks.out1 = out;
        p.hand.clear();
        p.hand.add(HALBONAUT);
        queue(g, SIREN);
        Operations.etProduce(g, site, 0, "out1", null, null);
        assertEquals(1, Colonists.count(p), "another Colonist was discarded");
        assertTrue(out.cards.stream().anyMatch(c -> HALBONAUT.equals(c.id) && "b".equals(c.side)), "the Robot is in play, Black-Side up");
        assertTrue(k.cards.stream().noneMatch(c -> c == old), "the Human went");
        // Without an Anchored Bernal a Robot cannot enter play.
        GameState n = game(List.of("m2"));
        String s2 = siteWithSpec("H");
        factory(n, s2, cur(n).idx);
        cur(n).stacks.out1 = Stack.at(s2);
        cur(n).hand.clear();
        cur(n).hand.add(HALBONAUT);
        assertThrows(RuleError.class, () -> Operations.etProduce(n, s2, 0, "out1", null, null));
    }

    /* ------------------------------------------------------------------ 2A7b, 2A4 */

    @Test
    void aHumanColonistOnAFactoryBuildsAColony() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        home(g, p);
        String site = siteWithSpec("S");
        factory(g, site, p.idx);
        Stack out = Stack.at(site);
        CardInst h = put(g, out, MALCOLM, "w");
        p.stacks.out1 = out;
        queue(g, SIREN);
        // G3a: the Colonist alone makes the free action available, wherever the Crew is.
        assertFalse(StateOps.crewLocation(g, p) != null && site.equals(StateOps.crewLocation(g, p).node()), "the Crew is elsewhere");
        assertTrue(ViewModel.of(g).free.get("buildColony").ok(), "a Human Colonist on the Factory can found the Colony");
        Actions.buildColony(g, h.uid);
        assertTrue(StateOps.site(g, site).colony);
        assertFalse(ViewModel.of(g).free.get("buildColony").ok(), "the Factory has its Colony now");
        assertEquals(1, Colonists.count(p), "exomigration refilled");
        assertTrue(g.colonists.contains(MALCOLM));
        assertThrows(RuleError.class, () -> Actions.buildColony(g, 12345), "not a Colonist of yours");
    }

    @Test
    void homesteadingReturnsABlackSideCardPlacesADomeAndReplacesAColonist() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        Stack k = home(g, p);
        CardInst human = put(g, k, MALCOLM, "w");
        String site = siteWithSpec("M");
        factory(g, site, p.idx);
        p.stacks.leo.cards.add(card(g, GEN, "b"));
        queue(g, SIREN);
        int deck = g.decks.get("generator").size();
        Colonists.homestead(g, "leo", p.stacks.leo.cards.size() - 1, site, human.uid);
        assertEquals("homestead", g.turn.op);
        assertTrue(StateOps.site(g, site).colony);
        assertEquals(deck + 1, g.decks.get("generator").size(), "to the bottom of its deck");
        assertEquals(GEN, g.decks.get("generator").get(g.decks.get("generator").size() - 1));
        assertEquals(1, Colonists.count(p));
        assertTrue(k.cards.stream().anyMatch(c -> SIREN.equals(c.id)), "then exomigration");
        assertEquals(List.of(MALCOLM), g.colonists);
        // A non-emancipated Robot cannot be given up; a White-Side card cannot be returned.
        GameState g2 = game(List.of("m2"));
        Stack k2 = home(g2, cur(g2));
        CardInst robot = put(g2, k2, HALBONAUT, "b");
        factory(g2, site, cur(g2).idx);
        cur(g2).stacks.leo.cards.add(card(g2, GEN, "b"));
        assertThrows(RuleError.class, () -> Colonists.homestead(g2, "leo", cur(g2).stacks.leo.cards.size() - 1, site, robot.uid));
        GameState g3 = game(List.of("m2"));
        CardInst h3 = put(g3, home(g3, cur(g3)), MALCOLM, "w");
        factory(g3, site, cur(g3).idx);
        cur(g3).stacks.leo.cards.add(card(g3, GEN, "w"));
        assertThrows(RuleError.class, () -> Colonists.homestead(g3, "leo", cur(g3).stacks.leo.cards.size() - 1, site, h3.uid));
    }

    /* ------------------------------------------------------------------ 2C1 professions */

    @Test
    void aMinerAddsOneRefuelPerColocatedMinerAndAnEngineerOneExtraETCard() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        String site = siteWithSpec("C");
        factory(g, site, p.idx);
        Stack out = Stack.at(site);
        put(g, out, SOLDIER, "w"); // a miner
        put(g, out, ALCHEMIST, "w"); // another miner
        p.stacks.out1 = out;
        var opt = Operations.refuelOptions(g).stream().filter(o -> "factory".equals(o.kind) && site.equals(o.node)).findFirst().orElseThrow();
        assertEquals(3 * Operations.FACTORY_REFUEL_FTS, opt.fts, "1 refuel + 2 miners");
        // Engineers: one extra card of the same spectral type each.
        put(g, out, SIREN, "w");
        p.hand.clear();
        p.hand.addAll(List.of(RAD, RAD2, "CD095"));
        Operations.etProduce(g, site, 0, "out1", "heavy", null, List.of(1));
        assertEquals(2, out.cards.stream().filter(c -> "b".equals(c.side)).count(), "the card and one extra for the one engineer");
        GameState n = game(List.of("m2"));
        factory(n, site, cur(n).idx);
        cur(n).stacks.out1 = Stack.at(site);
        cur(n).hand.addAll(List.of(RAD, RAD2));
        assertThrows(RuleError.class, () -> Operations.etProduce(n, site, 0, "out1", "heavy", null, List.of(1)), "no engineer present");
    }

    @Test
    void prospectorsAndIndustrialistsHaveOneFreeActionPerTurn() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        Stack out = Stack.at("18");
        put(g, out, CALYPSO, "w");      // prospector
        put(g, out, MALCOLM, "w");      // industrialist
        p.stacks.out1 = out;
        assertNotNull(Colonists.freeUnused(g, p, "18", "prospector"));
        Colonists.useFree(g, p, "18", "prospector", "a prospect");
        assertNull(Colonists.freeUnused(g, p, "18", "prospector"), "once per Turn per prospector");
        assertThrows(RuleError.class, () -> Colonists.useFree(g, p, "18", "prospector", "a prospect"));
        assertNotNull(Colonists.freeUnused(g, p, "18", "industrialist"), "the industrialist has its own free action");
        assertNull(Colonists.freeUnused(g, p, "55", "industrialist"), "only where it is Colocated");
        ViewModel v = ViewModel.of(g);
        assertEquals(1, v.colonistFreeUnused.size());
    }

    @Test
    void anIndustrialistAnchorsAsAFreeAction() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        Stack s = Stack.at(CYCLER);
        s.cards.add(card(g, BERNAL, "w"));
        s.cards.add(card(g, GEN, "b"));
        s.cards.add(card(g, RAD, "w"));
        s.cards.add(card(g, MALCOLM, "w"));
        p.stacks.kalpana = s;
        StateOps.syncFuelDry(p, "kalpana");
        BernalStack.anchor(g, "kalpana", false, true);
        assertNull(g.turn.op, "the Operation stays unused");
        assertTrue(BernalStack.isAnchored(p.stacks.kalpana));
        assertEquals(1, g.turn.colonistFree.size());
    }

    /* ------------------------------------------------------------------ 2C4 promoted abilities */

    @Test
    void finaoIsHalvedGlitchFreeStacksAndMarketDoubling() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        assertEquals(4, Actions.finaoCost(g, p));
        Stack out = Stack.at("18");
        put(g, out, SIREN, "p");
        put(g, out, KALUGA, "p");
        put(g, out, PETS, "p");
        p.stacks.out1 = out;
        assertEquals(2, Actions.finaoCost(g, p), "FINAO halved");
        assertTrue(Events.glitchCandidates(g, p.idx).isEmpty(), "all your stacks are Glitch-free");
        p.hand.clear();
        p.hand.add(RAD);
        int a = p.aquas;
        Operations.sellHand(g, 0);
        assertEquals(a + 6, p.aquas, "the Aquas from a Free Market are doubled");
        // An unpromoted Colonist has no ability.
        GameState n = game(List.of("m2"));
        Stack o2 = Stack.at("18");
        put(n, o2, SIREN, "w");
        cur(n).stacks.out1 = o2;
        assertEquals(4, Actions.finaoCost(n, cur(n)));
    }

    @Test
    void boostCostsAreDoubledForTheOpponentsOfNewAttica() {
        GameState g = game(List.of("m2"));
        Player p = cur(g), q = g.players.get(1 - g.current);
        Stack out = Stack.at("18");
        put(g, out, NEWATTICA, "p");
        q.stacks.out1 = out;
        assertEquals(2, Operations.boostFactor(g, p));
        assertEquals(1, Operations.boostFactor(g, q), "not for its owner");
        p.hand.clear();
        p.hand.add(GEN);
        p.aquas = 30;
        int mass = Operations.boostCost(g, List.of(new Operations.BoostItem(0, null)));
        Operations.boost(g, List.of(new Operations.BoostItem(0, null)));
        assertEquals(30 - 2 * mass, p.aquas);
    }

    @Test
    void sizeRollModifiersOfPromotedProspectors() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        String plain = siteWithSpec("C"), syn = synodicSite();
        Stack out = Stack.at("18");
        put(g, out, RENTAL, "p");
        p.stacks.out1 = out;
        assertEquals(-1, Operations.sizeRollMod(g, p, "18", plain, false), "-1 to Colocated size rolls");
        assertEquals(0, Operations.sizeRollMod(g, p, "55", plain, false), "only Colocated");
        out.cards.add(card(g, CALYPSO, "p"));
        out.cards.add(card(g, EUGENIC, "p"));
        out.cards.add(card(g, SVALBARD, "p"));
        assertEquals(-1 - 2 - 1 - 1, Operations.sizeRollMod(g, p, "18", syn, false), "Synodic Comets: -2 (Calypso), -1 (Eugenic), -1 (Svalbard) besides the Colocated -1");
    }

    @Test
    void blueGooSoldierCasteEugenicGroupMindAndAlchemist() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        String site = siteWithSpec("M");
        factory(g, site, p.idx);
        p.hand.clear();
        p.hand.add(RAD);
        assertTrue(Operations.etOptions(g).stream().noneMatch(o -> o.node.equals(site) && !o.cards.isEmpty()), "a C card cannot be produced at an M Factory");
        Stack out = Stack.at("18");
        put(g, out, BLUEGOO, "p");
        put(g, out, SOLDIER, "p");
        p.stacks.out1 = out;
        assertTrue(Operations.etOptions(g).stream().anyMatch(o -> o.node.equals(site) && !o.cards.isEmpty()), "Blue Goo: C-type ET products at any Factory");
        assertTrue(StateOps.canFelony(g, p), "Soldier Caste: Felonies always allowed");
        assertFalse(StateOps.canFelony(game(List.of("m2")), cur(game(List.of("m2")))));
        // Eugenic Pilgrims / Group Mind need the Home Bernal to unlock privileges at all.
        GameState h = game(List.of("m2"));
        Player hp = cur(h);
        home(h, hp);
        Stack o2 = Stack.at("18");
        put(h, o2, EUGENIC, "p");
        hp.stacks.out1 = o2;
        h.anarchy = true;
        assertTrue(StateOps.privilegeActive(h, hp, hp.privilege), "Eugenic Pilgrims: the privilege is not lost in Anarchy");
        h.anarchy = false;
        o2.cards.clear();
        put(h, o2, GROUPMIND, "p");
        String other = GameData.get().cards.crew(hp.crew).sides.get(1 - hp.face).privilege;
        assertTrue(StateOps.privilegeActive(h, hp, other), "Group Mind: the other side of the Crew card too");
        // Alchemist Aviatrices: an isotope factory refuel counts one more refuel.
        GameState a = game(List.of("m2"));
        Player ap = cur(a);
        factory(a, site, ap.idx);
        ap.isoStd = "M";
        Stack o3 = Stack.at(site);
        put(a, o3, ALCHEMIST, "p");
        ap.stacks.out1 = o3;
        var iso = Operations.refuelOptions(a).stream().filter(o -> "isotope".equals(o.grade) && site.equals(o.node)).findFirst().orElseThrow();
        assertEquals(2 * Operations.ISOTOPE_REFUEL_FTS + Operations.ISOTOPE_REFUEL_FTS, iso.fts, "1 refuel + the Alchemist's + the Miner itself (it is a miner)");
    }

    @Test
    void renaissanceManSearchesADeckForTheCardToAuction() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        Stack out = Stack.at("18");
        put(g, out, MALCOLM, "p");
        p.stacks.out1 = out;
        String deck = StateOps.patentDecks(g).get(0);
        String pick = g.decks.get(deck).get(3);
        Operations.startAuction(g, deck, pick);
        assertEquals(pick, g.pending.card);
        GameState n = game(List.of("m2"));
        String d2 = StateOps.patentDecks(n).get(0);
        assertThrows(RuleError.class, () -> Operations.startAuction(n, d2, n.decks.get(d2).get(3)), "without Renaissance Man");
    }

    @Test
    void icewormsAndTheMartianAssemblyBuildSpaceElevators() {
        GameState g = game(List.of("m1", "m2"));
        Player p = cur(g);
        factory(g, PHOBOS, 1 - g.current);   // the Mars elevator's industrialized end
        Stack out = Stack.at(ARSIA);
        CardInst ice = put(g, out, ICEWORMS, "p");
        CardInst mars = put(g, out, MARTIAN, "p");
        p.stacks.out1 = out;
        var opt = Elevators.options(g).stream().filter(o -> o.elevator.equals("mars")).findFirst().orElseThrow();
        assertTrue(opt.units.stream().anyMatch(u -> u.key.equals("colonist:" + mars.uid)), "the Martian Assembly acts as a Freighter");
        assertTrue(opt.units.stream().anyMatch(u -> u.key.equals("iceworms:" + ice.uid)));
        // Iceworms: a free action, and not decommissioned when the Epic Hazard fails.
        rig(g, 1);
        Elevators.epicHazard(g, "mars", "iceworms:" + ice.uid, false);
        assertNull(g.turn.op, "a free action");
        assertFalse(Elevators.built(g, "mars"), "rolled a 1");
        assertTrue(out.cards.contains(ice), "Iceworms survive the failure");
        // The Martian Assembly is lost when it fails.
        rig(g, 1);
        Elevators.epicHazard(g, "mars", "colonist:" + mars.uid, false);
        assertEquals("epicHazard", g.turn.op);
        assertTrue(p.stacks.out1 == null || !p.stacks.out1.cards.contains(mars));
    }

    @Test
    void calypsoCannotEnterAerobrakes() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        Stack r = Stack.at("18");
        put(g, r, CALYPSO, "w");
        p.stacks.rocket = r;
        assertTrue(Movement.noAerobrake(g, new MoveState()));
        r.cards.clear();
        put(g, r, MALCOLM, "w");
        assertFalse(Movement.noAerobrake(g, new MoveState()));
        assertTrue(Cards.stats(card(g, RENTAL, "p")).ab("airEater"), "the air-eater icon is an ability of the card");
    }

    @Test
    void coloniststPromoteAtAColonyOfTheirDome() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        String site = siteWithSpec("H");
        Site s = factory(g, site, p.idx);
        s.colony = true;
        Stack out = Stack.at(site);
        CardInst c = put(g, out, MALCOLM, "w"); // dome: spectral H
        p.stacks.out1 = out;
        var opts = Promotion.options(g);
        assertEquals(1, opts.size());
        Promotion.promote(g, 0, null);
        assertEquals("p", c.side);
        assertEquals("promote", g.turn.op);
        assertEquals("Renaissance Man", Cards.stats(c).name);
        assertTrue(Colonists.isPromoted(c));
    }

    /* ------------------------------------------------------------------ 2B3a: Aquas are not available in LEO with a Home Bernal */

    @Test
    void withAHomeBernalTheAquasAreAtItsSpaceNotInLEO() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        home(g, p);
        p.aquas = 10;
        Stack r = Stack.at(GameData.get().map.leo);
        r.cards.add(card(g, "CT048", "w"));
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        assertThrows(RuleError.class, () -> Actions.loadFuel(g, "leo", 2, "water"), "refused in LEO");
        assertThrows(RuleError.class, () -> Actions.transfer(g, "leo", "rocket", List.of(), 2), "Aquas cannot be taken in LEO");
        r.node = CYCLER;
        Actions.loadFuel(g, "leo", 2, "water");
        assertEquals(8, p.aquas);
        Actions.transfer(g, "leo", "rocket", List.of(), 3);
        assertEquals(5, p.aquas);
        assertEquals(3, r.ftsOr0());
        assertThrows(RuleError.class, () -> Actions.transfer(g, "leo", "rocket", List.of(0), 1), "Aquas move on their own");
        // Without a Home Bernal it is LEO as before.
        GameState n = game(List.of("m2"));
        Stack r2 = Stack.at(GameData.get().map.leo);
        r2.cards.add(card(n, "CT048", "w"));
        cur(n).stacks.rocket = r2;
        StateOps.syncRocketDry(cur(n));
        Actions.loadFuel(n, "leo", 2, "water");
    }

    @Test
    void aRobotColonistCannotBeBoosted() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        p.hand.clear();
        p.hand.add(HALBONAUT);
        p.aquas = 20;
        assertTrue(Operations.entersViaEt(HALBONAUT));
        assertThrows(RuleError.class, () -> Operations.boost(g, List.of(new Operations.BoostItem(0, null))));
    }

    @Test
    void theViewShowsTheLimitAndHomesteadingInfo() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        home(g, p);
        ViewModel v = ViewModel.of(g);
        assertEquals(0, v.colonistCount[0]);
        assertEquals(1, v.colonistCount[1]);
        assertFalse(v.ops.get("homestead").ok());
        assertNull(ViewModel.of(game(null)).colonistCount);
    }

    @Test
    void rpcHomesteadsAndUnanchorsWithDiscards() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        Stack k = home(g, p);
        CardInst h = put(g, k, MALCOLM, "w");
        String site = siteWithSpec("M");
        factory(g, site, p.idx);
        p.stacks.leo.cards.add(card(g, GEN, "b"));
        queue(g, SIREN);
        Rpc.call(g, "ops.homestead", JsonParser.parseString("[\"leo\"," + (p.stacks.leo.cards.size() - 1) + ",\"" + site + "\"," + h.uid + "]").getAsJsonArray());
        assertTrue(StateOps.site(g, site).colony);
        g.turn = com.hf4all.game.model.Turn.fresh();
        Rpc.call(g, "actions.unanchor", JsonParser.parseString("[\"kalpana\",0,[]]").getAsJsonArray());
        assertEquals(0, Colonists.count(p));
    }
}
