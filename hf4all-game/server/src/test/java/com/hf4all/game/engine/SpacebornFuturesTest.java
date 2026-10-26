package com.hf4all.game.engine;

import com.hf4all.game.TestSupport;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.ContractRec;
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
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Module 4 - Exodus, part 3: the sixteen Futures printed on the promoted spaceborn and Robot Colonists. */
class SpacebornFuturesTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameMap map() { return GameData.get().map; }

    private static GameState game() {
        GameState g = StateOps.newGame(7, 2, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)), List.of("m0", "m1", "m2", "m4"), false, true);
        for (String id : Politics.ids()) Arrays.fill(g.assembly.delegates.get(id), 0);
        g.current = 0;
        g.firstPlayer = 0;
        return g;
    }

    private static CardInst card(GameState g, String id, String side) { return CardInst.patent(id, side, Operations.newUid(g)); }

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

    /** The Future card (Purple-Side) in a stack of player 0 at {@code node}, with the Crew next to it. */
    private static Fx world(String cardId, String node) {
        Fx w = new Fx();
        w.g = game();
        w.p = w.g.players.get(0);
        Stack s = Stack.at(node);
        w.card = card(w.g, cardId, "p");
        s.cards.add(w.card);
        w.p.stacks.out1 = s;
        Stack c = Stack.at(node);
        c.cards.add(w.p.stacks.leo.cards.remove(0));
        w.p.stacks.out2 = c;
        return w;
    }

    private static final class Fx {
        GameState g;
        Player p;
        CardInst card;

        Futures.Check check() { return Futures.evaluate(g, p, "out1", 0, false); }

        List<String> missing() { return check().items.stream().filter(i -> !i.ok()).map(Futures.Item::text).toList(); }

        boolean ok() { return check().ok; }
    }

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

    private static void star(Player p, String cardId, String name) {
        Player.Star s = new Player.Star();
        s.future = name;
        s.card = cardId;
        s.uid = 1;
        s.vp = Futures.def(cardId).vp();
        if (p.stars == null) p.stars = new ArrayList<>();
        p.stars.add(s);
    }

    @Test
    void sixteenDescriptorsWithTheirPrintedVpAndFlags() {
        Map<String, Object[]> want = Map.ofEntries(
                Map.entry("M4B258", new Object[] {"nanite goo", 11, false, false}), Map.entry("M4B259", new Object[] {"quantum entanglement", 10, false, false}),
                Map.entry("M4B260", new Object[] {"interstellar exploration", 14, false, false}), Map.entry("M4B261", new Object[] {"isotope cartel", 9, true, false}),
                Map.entry("M4B262", new Object[] {"lic scan", 9, false, false}), Map.entry("M4B263", new Object[] {"avatar", 9, false, false}),
                Map.entry("M4B264", new Object[] {"warden starshot", 7, false, true}), Map.entry("M4B265", new Object[] {"tw commander", 9, false, false}),
                Map.entry("M4B266", new Object[] {"exodus", 12, false, true}), Map.entry("M4B267", new Object[] {"vats", 9, false, false}),
                Map.entry("M4B252", new Object[] {"vinge", 10, false, false}), Map.entry("M4B253", new Object[] {"exonet", 11, true, false}),
                Map.entry("M4B254", new Object[] {"space surveillance", 9, false, false}), Map.entry("M4B255", new Object[] {"union war", 9, false, false}),
                Map.entry("M4B256", new Object[] {"tno lab", 0, true, false}), Map.entry("M4B257", new Object[] {"von neumann", 9, false, false}));
        for (var e : want.entrySet()) {
            Futures.Def d = Futures.def(e.getKey());
            assertNotNull(d, e.getKey());
            assertEquals(e.getValue()[0], d.name(), e.getKey());
            assertEquals(e.getValue()[1], d.vp(), e.getKey());
            assertEquals(e.getValue()[2], d.endgame(), e.getKey() + " endgame");
            assertEquals(e.getValue()[3], d.adAstra(), e.getKey() + " ad astra");
        }
        assertTrue(Futures.def("M4B266").casus() && Futures.def("M4B255").casus(), "Exodus and Union War are Casus Belli");
    }

    @Test
    void spaceSurveillanceNeedsTheActiveLawInFreedom() {
        Fx w = world("M4B254", "91");
        w.g.assembly.law = "honor";
        assertTrue(w.missing().stream().anyMatch(t -> t.contains("Freedom")));
        w.g.assembly.law = "freedom";
        assertTrue(w.ok(), String.join("; ", w.missing()));
    }

    @Test
    void vingeNeedsAPromotedBernalAndAnExodusContractAndEmancipatesTheRobots() {
        Fx w = world("M4B252", "91");
        bernal(w.g, w.p, "kalpana", "91", "p");
        assertTrue(w.missing().stream().anyMatch(t -> t.contains("Exodus contract")));
        w.p.enterprises = new ArrayList<>(List.of(new Enterprise("M4N258", "f")));
        assertTrue(w.ok(), String.join("; ", w.missing()));
        rig(w.g, 6);
        Futures.attempt(w.g, "out1", 0, "out2", 0, false);
        assertTrue(Colonists.isEmancipated(w.g), "the Robots are emancipated");
        assertTrue(Futures.has(w.g, w.p, "spaceEmpire"));
        assertEquals(10, Futures.totalVp(w.g, w.p));
    }

    @Test
    void isotopeCartelNeeds15IsotopesAtAPromotedBernalAndIsAnEndgameStar() {
        Fx w = world("M4B261", "91");
        Stack b = bernal(w.g, w.p, "kalpana", "91", "p");
        assertTrue(w.missing().stream().anyMatch(t -> t.contains("15 isotope")));
        b.isoFts = 15;
        assertTrue(w.ok(), String.join("; ", w.missing()));
        star(w.p, "M4B261", "isotope cartel");
        w.p.stars.get(0).uid = w.card.uid;
        assertEquals(9, Futures.totalVp(w.g, w.p), "an Endgame star holds while its requirements hold");
        b.isoFts = 14;
        assertEquals(0, Futures.totalVp(w.g, w.p), "returned to the supply when they no longer hold");
    }

    @Test
    void tnoLabScoresFourVpPerFactoryInTheNeptuneZone() {
        String site = siteWhere(n -> "neptune".equals(n.z) && n.syn == null && n.size >= 2);
        Fx w = world("M4B256", site);
        assertTrue(w.missing().stream().anyMatch(t -> t.contains("Colony")));
        w.p.powersat = true; // solar cards are not Operational in the Neptune zone without a push
        Site s = StateOps.site(w.g, site);
        s.factory = true;
        s.colony = true;
        s.claim = 0;
        // two more promoted Colonists there
        w.p.stacks.out1.cards.add(card(w.g, "M4B258", "p"));
        w.p.stacks.out1.cards.add(card(w.g, "M4B259", "p"));
        assertTrue(w.ok(), String.join("; ", w.missing()));
        star(w.p, "M4B256", "tno lab");
        w.p.stars.get(0).uid = w.card.uid;
        assertEquals(4, Futures.starVp(w.g, w.p, w.p.stars.get(0)), "one Factory of yours in the Neptune zone");
        String second = siteWhere(n -> "neptune".equals(n.z) && n.syn == null && !n.id.equals(site));
        StateOps.site(w.g, second).factory = true;
        StateOps.site(w.g, second).claim = 0;
        assertEquals(8, Futures.starVp(w.g, w.p, w.p.stars.get(0)));
    }

    @Test
    void vonNeumannDecommissionsTheColonistAndKeepsTheRobotsPromoted() {
        String site = siteWhere(n -> n.syn != null);
        Fx w = world("M4B257", site);
        Site s = StateOps.site(w.g, site);
        s.factory = true;
        s.claim = 0;
        assertTrue(w.missing().stream().anyMatch(t -> t.contains("refinery")), "no refinery yet");
        w.p.stacks.out1.cards.add(card(w.g, "CF070", "w")); // CVD Molding: a refinery with no requirement
        // a Robot Colonist in play will be flipped to the Purple-Side
        Stack leo = w.p.stacks.leo;
        CardInst robot = card(w.g, "M4B253", "b");
        leo.cards.add(robot);
        assertTrue(w.ok(), String.join("; ", w.missing()));
        rig(w.g, 6);
        Futures.attempt(w.g, "out1", 0, "out2", 0, false);
        assertEquals("p", robot.side, "Robots are always Promoted");
        assertTrue(Futures.has(w.g, w.p, "robotsPromoted"));
    }

    @Test
    void theAugmentationFuturesNeedAnAugmentedColonistAndTheCommanderTheIsototal() {
        for (String id : List.of("M4B260", "M4B253", "M4B255", "M4B267", "M4B265")) {
            Fx w = world(id, "91");
            assertFalse(w.ok(), id);
            assertFalse(w.missing().isEmpty(), id);
        }
        Fx t = world("M4B265", "91");
        assertTrue(t.missing().stream().anyMatch(x -> x.contains("isototal")), "TW Commander needs 8+ Isotopes in the isototal, more than any opponent");
        // Interstellar Exploration: an augmented Colonist at the EM Sunlens, then an immediate research grant
        String em = GameData.get().rules.sunlens.stream().filter(l -> l.id().equals("em")).findFirst().orElseThrow().node();
        Fx w = world("M4B260", em);
        assertFalse(w.ok());
        CardInst col = card(w.g, "M2C180", "w");
        col.aug = new ArrayList<>(List.of("goo:f"));
        w.p.stacks.out1.cards.add(col);
        assertTrue(w.ok(), String.join("; ", w.missing()));
        rig(w.g, 6);
        Futures.attempt(w.g, "out1", 0, "out2", 0, false);
        assertEquals(14, Futures.totalVp(w.g, w.p));
        assertEquals("futureGrant", w.g.pending.type);
        String deck = StateOps.patentDecks(w.g).get(0);
        String top = w.g.decks.get(deck).get(0);
        int hand = w.p.hand.size();
        Futures.resolveGrant(w.g, deck);
        assertEquals(hand + 1, w.p.hand.size());
        assertEquals(top, w.p.hand.get(w.p.hand.size() - 1));
        assertNull(w.g.pending);
    }

    @Test
    void vatsNeedsAColonistWithTheHeartThatCameOfAgeAWunderkind() {
        Fx w = world("M4B267", "91");
        assertFalse(w.ok());
        CardInst child = card(w.g, "M2C183", "p");
        child.aug = new ArrayList<>(List.of("lifesupport:f"));
        child.wunder = true;
        w.p.stacks.out1.cards.add(child);
        assertTrue(w.ok(), String.join("; ", w.missing()));
    }

    @Test
    void unionWarNeedsTwoPromotedAugmentedRobotsAtYourSizeSevenColony() {
        String site = siteWhere(n -> n.size >= 7 && n.syn == null);
        Fx w = world("M4B255", site);
        Site s = StateOps.site(w.g, site);
        s.factory = true;
        s.colony = true;
        s.claim = 0;
        for (String id : List.of("M4B253", "M4B254")) {
            CardInst r = card(w.g, id, "p");
            r.aug = new ArrayList<>(List.of("goo:f"));
            w.p.stacks.out1.cards.add(r);
        }
        assertTrue(w.ok(), String.join("; ", w.missing()));
        w.p.stacks.out1.cards.get(2).aug = null;
        assertFalse(w.ok());
    }

    @Test
    void chipjackMakesTheTargetsOwnerPayEightAquasOrLoseTheColonistToLeo() {
        GameState g = game();
        Player o = g.players.get(1);
        Stack st = Stack.at("91");
        CardInst target = card(g, "M2C183", "w");
        target.aug = new ArrayList<>(List.of("jars:f"));
        st.cards.add(target);
        o.stacks.out1 = st;
        g.pending = com.hf4all.game.model.Pending.contractChipjack(1, target.uid, 8);
        o.aquas = 3;
        assertThrows(RuleError.class, () -> Contracts.resolveChipjack(g, true), "only 3 Aquas");
        Contracts.resolveChipjack(g, false);
        assertNull(g.pending);
        assertTrue(o.stacks.leo.cards.contains(target), "the Colonist moved to LEO");
        assertTrue(o.stacks.out1 == null || !o.stacks.out1.cards.contains(target));
        // paying keeps it
        GameState h = game();
        Stack st2 = Stack.at("91");
        CardInst t2 = card(h, "M2C183", "w");
        st2.cards.add(t2);
        h.players.get(1).stacks.out1 = st2;
        h.players.get(1).aquas = 10;
        h.pending = com.hf4all.game.model.Pending.contractChipjack(1, t2.uid, 8);
        Contracts.resolveChipjack(h, true);
        assertEquals(2, h.players.get(1).aquas);
        assertTrue(h.players.get(1).stacks.out1.cards.contains(t2));
    }

    @Test
    void quantumEntanglementRerollsACrashHazardRoll() {
        GameState g = game();
        Player p = g.players.get(0);
        Stack r = Stack.at("91");
        r.cards.add(card(g, "CD092", "w"));
        p.stacks.rocket = r;
        star(p, "M4B259", "quantum entanglement");
        rig(g, 1, 6);
        var h = Actions.hazardRoll(g, 0, "rocket", false, "crash hazard");
        assertFalse(h.lost(), "the 1 was rerolled to a 6");
        assertEquals(6, h.roll());
        // another kind of hazard is not rerolled
        GameState g2 = game();
        Stack r2 = Stack.at("91");
        r2.cards.add(card(g2, "CD092", "w"));
        g2.players.get(0).stacks.rocket = r2;
        star(g2.players.get(0), "M4B259", "quantum entanglement");
        rig(g2, 1, 6);
        assertTrue(Actions.hazardRoll(g2, 0, "rocket", false, "aerobrake").lost());
    }

    @Test
    void avatarMakesYouImmuneToFeloniesAndTheCommanderDoublesYourVotes() {
        GameState g = game();
        Player p = g.players.get(0);
        assertFalse(Contracts.felonyImmune(g, 0));
        star(p, "M4B263", "avatar");
        assertTrue(Contracts.felonyImmune(g, 0));
        assertFalse(Contracts.felonyImmune(g, 1));
        Politics.addDelegate(g, 0, "freedom");
        Politics.addDelegate(g, 1, "honor");
        Politics.addDelegate(g, 1, "honor");
        assertEquals(1, Politics.votes(g, "freedom", false));
        star(p, "M4B265", "tw commander");
        assertEquals(2, Politics.votes(g, "freedom", false), "your delegates count as 2 votes");
        assertEquals(2, Politics.votes(g, "honor", false), "an opponent's do not");
    }

    @Test
    void exonetLetsYouChooseAnyContractDeckWhenFundraising() {
        GameState g = game();
        Player p = g.players.get(0);
        g.assembly.law = "freedom";
        String blocked = null;
        for (String d : Contracts.PAIRS) if (Contracts.deckBlock(g, p, d) != null) blocked = d;
        assertNotNull(blocked, "some deck is closed by the Active Law");
        star(p, "M4B253", "exonet");
        assertEquals(null, Contracts.deckBlock(g, p, blocked));
    }
}
