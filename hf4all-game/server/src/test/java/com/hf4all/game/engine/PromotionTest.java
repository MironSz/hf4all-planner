package com.hf4all.game.engine;

import com.google.gson.JsonArray;
import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.api.ViewModel;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.Engine;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The Promotion Operation (Module 1, 1A5) and the rules for promoted cards (1A5d). */
class PromotionTest {

    private static final String ARISTARCHUS = "114";  // Luna: Aristarchus plateau, an H Site
    private static final String SHACKLETON = "115";   // Luna: Shackleton polar rim, an S Site
    private static final String MERCURY_NORTH = "345"; // Mercury: North pole, a Push Site (V)
    private static final String IO_GISH_BAR = "615";  // Io: Gish Bar Mons, a Push Site (M)
    private static final String NEREUS = "333";       // a V Site

    private static final String SPHEROMAK = "M1W161"; // GW thruster, dome H, mass 4; Purple-Side mass 3
    private static final String VISTA = "M1W159";     // GW thruster, dome H
    private static final String POODLE = "M1F166";    // Freighter, dome S
    private static final String HIIPER = "M1F169";    // Freighter, dome push
    private static final String ZPINCH = "M1F167";    // Freighter, dome H, spectral type V

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameMap map() { return GameData.get().map; }

    private static GameState game(List<String> modules) {
        return StateOps.newGame(11, 4, List.of(
                new StateOps.PlayerConfig("A", "CW", 0),
                new StateOps.PlayerConfig("B", "CY", 0),
                new StateOps.PlayerConfig("C", "CP", 0)), modules);
    }

    private static GameState m1() { return game(List.of("m1")); }

    private static Player cur(GameState g) { return g.players.get(g.current); }

    private static Player other(GameState g) { return g.players.get((g.current + 1) % g.players.size()); }

    private static CardInst inst(GameState g, String id, String side) { return CardInst.patent(id, side, Operations.newUid(g)); }

    /** A Colony (a Colony dome on a Factory on a Claim) of player {@code owner} on a Site. */
    private static void colony(GameState g, String node, int owner) {
        Site s = StateOps.site(g, node);
        s.claim = owner;
        s.factory = true;
        s.colony = true;
    }

    /** A stack of player p at a node holding the cards. */
    private static Stack stack(Player p, String key, String node, CardInst... cards) {
        Stack s = Stack.at(node);
        s.cards.addAll(List.of(cards));
        p.stacks.set(key, s);
        if (key.equals("rocket")) StateOps.syncRocketDry(p);
        return s;
    }

    @Test
    void promotesAtAMatchingSpectralColonyAndSpendsTheOperation() {
        GameState g = m1();
        Player p = cur(g);
        colony(g, ARISTARCHUS, p.idx);
        CardInst gw = inst(g, SPHEROMAK, "b");
        Stack rocket = stack(p, "rocket", ARISTARCHUS, gw);
        assertEquals(4, p.stacks.rocket.fuel.dry);
        // An engine built with the card is dropped: the Purple-Side has other requirements (J1c).
        Engine e = new Engine();
        e.thruster = gw.uid;
        rocket.engines = new ArrayList<>(List.of(e));

        List<Promotion.Opt> opts = Promotion.options(g);
        assertEquals(1, opts.size());
        assertEquals("rocket", opts.get(0).key);
        assertEquals(0, opts.get(0).idx);
        assertEquals(ARISTARCHUS, opts.get(0).node);
        assertEquals(SPHEROMAK, opts.get(0).card);
        assertEquals("H Spectral Colony", opts.get(0).why);
        assertNull(opts.get(0).owner, "the player's own Colony");

        Promotion.promote(g, 0, null);
        assertEquals("p", gw.side);
        assertEquals("promote", g.turn.op, "Promotion is the Operation of the Turn");
        assertEquals("Colliding FRC 3He-D Fusion", Cards.stats(gw).name);
        assertEquals(3, p.stacks.rocket.fuel.dry, "the Dry Mass follows the Purple-Side's Mass");
        assertNull(rocket.engines);
        String log = g.log.get(g.log.size() - 1).text;
        assertTrue(log.contains("promotes Spheromak 3He-D Magnetic Fusion to its Purple-Side Colliding FRC 3He-D Fusion"), log);
        assertTrue(log.contains("H Spectral Colony") && log.contains("(1A5)"), log);
        // Permanent, and only one Operation per Turn.
        assertTrue(Promotion.options(g).isEmpty());
        RuleError again = assertThrows(RuleError.class, () -> Promotion.promote(g, 0, null));
        assertTrue(again.getMessage().contains("(D1b)"), again.getMessage());
        // The state survives the JSON round trip with the Purple-Side card.
        GameState back = Json.read(Json.write(g), GameState.class);
        assertEquals("p", back.players.get(g.current).stacks.rocket.cards.get(0).side);
    }

    @Test
    void anOutpostPromotesToo() {
        GameState g = m1();
        Player p = cur(g);
        colony(g, SHACKLETON, p.idx);
        stack(p, "out1", SHACKLETON, inst(g, POODLE, "b"));
        assertEquals("S Spectral Colony", Promotion.options(g).get(0).why);
        Promotion.promote(g, 0, null);
        assertEquals("p", p.stacks.out1.cards.get(0).side);
        assertEquals("D-nanotube Dirt Launcher", Cards.stats(p.stacks.out1.cards.get(0)).name);
    }

    @Test
    void refusedWhereTheColonyIsNotOfTheDomesType() {
        GameState g = m1();
        Player p = cur(g);
        // Dome H (Spheromak) at an S Colony; dome S (Poodle Steam) at an H Colony.
        colony(g, SHACKLETON, p.idx);
        colony(g, ARISTARCHUS, p.idx);
        stack(p, "rocket", SHACKLETON, inst(g, SPHEROMAK, "b"));
        stack(p, "out1", ARISTARCHUS, inst(g, POODLE, "b"));
        assertTrue(Promotion.options(g).isEmpty());
        RuleError e = assertThrows(RuleError.class, () -> Promotion.promote(g, 0, null));
        assertTrue(e.getMessage().contains("1A5a"), e.getMessage());
        assertEquals("b", p.stacks.rocket.cards.get(0).side);
        assertEquals("b", p.stacks.out1.cards.get(0).side);
        assertNull(g.turn.op, "nothing was spent");
        // A push-dome card needs a Push Site: Luna has none.
        stack(p, "out2", ARISTARCHUS, inst(g, HIIPER, "b"));
        assertTrue(Promotion.options(g).isEmpty());
    }

    @Test
    void refusedOnASiteWithoutAColony() {
        GameState g = m1();
        Player p = cur(g);
        stack(p, "rocket", ARISTARCHUS, inst(g, SPHEROMAK, "b"));
        assertTrue(Promotion.options(g).isEmpty(), "no Claim at all");
        Site s = StateOps.site(g, ARISTARCHUS);
        s.claim = p.idx;
        assertTrue(Promotion.options(g).isEmpty(), "a Claim is not a Colony");
        s.factory = true;
        assertTrue(Promotion.options(g).isEmpty(), "nor is a Factory");
        assertThrows(RuleError.class, () -> Promotion.promote(g, 0, null));
        s.colony = true;
        assertEquals(1, Promotion.options(g).size(), "the Colony dome makes it a promotion Colony");
        // A stack in LEO or on a Space that is not a Site never qualifies.
        GameState g2 = m1();
        stack(cur(g2), "rocket", map().leo, inst(g2, SPHEROMAK, "b"));
        cur(g2).stacks.leo.cards.add(inst(g2, SPHEROMAK, "b"));
        assertTrue(Promotion.options(g2).isEmpty());
    }

    @Test
    void refusedForAPromotedCardACoreCardAndInACoreGame() {
        GameState g = m1();
        Player p = cur(g);
        colony(g, ARISTARCHUS, p.idx);
        // A card already on its Purple-Side, and a core Black-Side card (it has no dome), cannot promote.
        stack(p, "rocket", ARISTARCHUS, inst(g, SPHEROMAK, "p"), inst(g, "CF076", "b"), inst(g, "CT044", "w"));
        assertTrue(Promotion.options(g).isEmpty());
        assertThrows(RuleError.class, () -> Promotion.promote(g, 0, null));
        assertEquals("p", p.stacks.rocket.cards.get(0).side);
        assertEquals("b", p.stacks.rocket.cards.get(1).side);
        // In a core game even a Module 1 card on its Black-Side offers no Promotion.
        GameState core = game(null);
        Player c = cur(core);
        colony(core, ARISTARCHUS, c.idx);
        stack(c, "rocket", ARISTARCHUS, inst(core, SPHEROMAK, "b"));
        assertTrue(Promotion.options(core).isEmpty());
        RuleError e = assertThrows(RuleError.class, () -> Promotion.promote(core, 0, null));
        assertTrue(e.getMessage().contains("Module 1"), e.getMessage());
        assertEquals("b", c.stacks.rocket.cards.get(0).side);
        assertNull(core.turn.op);
        assertNull(core.config.modules);
        assertFalse(ViewModel.of(core).ops.containsKey("promote"), "no Promotion button in a core game");
        assertTrue(ViewModel.of(core).promoteOptions.isEmpty());
    }

    @Test
    void anOpponentsColonyNeedsTheOwnersPermission() {
        GameState g = m1();
        Player p = cur(g), o = other(g);
        colony(g, ARISTARCHUS, o.idx);
        CardInst gw = inst(g, VISTA, "b");
        stack(p, "out1", ARISTARCHUS, gw);
        List<Promotion.Opt> opts = Promotion.options(g);
        assertEquals(1, opts.size());
        assertEquals(o.idx, opts.get(0).owner);
        assertEquals("H Spectral Colony", opts.get(0).why);

        RuleError none = assertThrows(RuleError.class, () -> Promotion.promote(g, 0, null));
        assertTrue(none.getMessage().contains("permission (N6)") && none.getMessage().contains(o.name), none.getMessage());
        // A Factory Hijack is not an alternative for Promotion here.
        assertThrows(RuleError.class, () -> Promotion.promote(g, 0, "hijack"));
        assertEquals("b", gw.side);
        assertNull(g.turn.op, "nothing was spent");

        Promotion.promote(g, 0, "permission");
        assertEquals("p", gw.side);
        assertEquals("promote", g.turn.op);
        assertTrue(g.log.stream().anyMatch(l -> l.text.contains(o.name + " permits " + p.name) && l.text.contains("(N6)")));
        assertEquals("Daedalus 3He-D Inertial Fusion", Cards.stats(gw).name);
    }

    @Test
    void aPushDomeCardPromotesAtAPushColony() {
        GameState g = m1();
        Player p = cur(g);
        colony(g, MERCURY_NORTH, p.idx);
        CardInst fr = inst(g, HIIPER, "b");
        stack(p, "rocket", MERCURY_NORTH, fr);
        List<Promotion.Opt> opts = Promotion.options(g);
        assertEquals(1, opts.size());
        assertEquals("Push Colony", opts.get(0).why);
        Promotion.promote(g, 0, null);
        assertEquals("p", fr.side);
        assertEquals("Magnetic Mirror Beam Rider", Cards.stats(fr).name);
        assertEquals(3, p.stacks.rocket.fuel.dry, "Purple-Side Mass 3 (was 4)");
        // Io is a Push Site too.
        GameState g2 = m1();
        colony(g2, IO_GISH_BAR, cur(g2).idx);
        stack(cur(g2), "out2", IO_GISH_BAR, inst(g2, HIIPER, "b"));
        assertEquals("Push Colony", Promotion.options(g2).get(0).why);
    }

    @Test
    void everyDomeKindIsMatchedByItsMapFlag() {
        CardDb.Dome spectralH = dome("spectral", "H"), push = dome("push", null), sub = dome("submarine", null),
                astro = dome("astrobiology", null), atmo = dome("atmospheric", null);
        String h = ARISTARCHUS, s = SHACKLETON, pushSite = MERCURY_NORTH, sedna = "865", beeZed = "1095", saturnAerostat = "1188";
        assertEquals("H Spectral Colony", Promotion.colonyKind(spectralH, map().node(h)));
        assertNull(Promotion.colonyKind(spectralH, map().node(s)));
        assertEquals("Push Colony", Promotion.colonyKind(push, map().node(pushSite)));
        assertNull(Promotion.colonyKind(push, map().node(h)));
        assertEquals("Submarine Colony", Promotion.colonyKind(sub, map().node(sedna)));
        assertNull(Promotion.colonyKind(sub, map().node(h)));
        assertEquals("Astrobiology Colony", Promotion.colonyKind(astro, map().node(beeZed)));
        assertNull(Promotion.colonyKind(astro, map().node(s)));
        assertEquals("Atmospheric Colony", Promotion.colonyKind(atmo, map().node(saturnAerostat)));
        assertNull(Promotion.colonyKind(atmo, map().node(h)));
        // Only Sites are colonies; an unknown icon matches nothing.
        assertNull(Promotion.colonyKind(spectralH, map().node(map().leo)));
        assertNull(Promotion.colonyKind(dome("lab", null), map().node(h)));
        assertNull(Promotion.colonyKind(null, map().node(h)));
        // The flags themselves are the planner map's.
        assertTrue(map().node(sedna).sub && map().node(beeZed).astro && map().node(saturnAerostat).atmo && map().node(pushSite).push);
    }

    private static CardDb.Dome dome(String k, String spec) {
        CardDb.Dome d = new CardDb.Dome();
        d.k = k;
        d.spec = spec;
        return d;
    }

    @Test
    void aPromotedCardCannotBeSoldOnTheFreeMarket() {
        GameState g = m1();
        Player p = cur(g);
        p.stacks.leo.cards.add(inst(g, ZPINCH, "p"));
        int idx = p.stacks.leo.cards.size() - 1;
        RuleError e = assertThrows(RuleError.class, () -> Operations.sellBlack(g, "leo", idx));
        assertTrue(e.getMessage().contains("(1A5d)"), e.getMessage());
        assertEquals(idx + 1, p.stacks.leo.cards.size());
        assertNull(g.turn.op);
        assertTrue(ViewModel.of(g).blackSalePrices.isEmpty());
        // The same card on its Black-Side (spectral type V) is sold at the stock price.
        GameState g2 = m1();
        Player p2 = cur(g2);
        p2.stacks.leo.cards.add(inst(g2, ZPINCH, "b"));
        int idx2 = p2.stacks.leo.cards.size() - 1;
        assertFalse(ViewModel.of(g2).blackSalePrices.isEmpty());
        Operations.sellBlack(g2, "leo", idx2);
        assertTrue(p2.hand.contains(ZPINCH));
    }

    @Test
    void aPromotedCardCannotBeGivenInAStackTransfer() {
        GameState g = m1();
        Player p = cur(g), o = other(g);
        CardInst purple = inst(g, SPHEROMAK, "p"), black = inst(g, POODLE, "b");
        stack(p, "out1", ARISTARCHUS, black, purple);
        stack(o, "out1", ARISTARCHUS);
        RuleError e = assertThrows(RuleError.class, () -> Negotiation.giveStackItems(g, p.idx, "out1", List.of(1), 0, o.idx, "out1"));
        assertTrue(e.getMessage().contains("1A5d") && e.getMessage().contains("N3b"), e.getMessage());
        assertThrows(RuleError.class, () -> Negotiation.giveStackItems(g, p.idx, "out1", List.of(0, 1), 0, o.idx, "out1"));
        assertEquals(2, p.stacks.out1.cards.size());
        assertTrue(o.stacks.out1.cards.isEmpty());
        // The whole stack cannot be handed over with it either.
        assertThrows(RuleError.class, () -> Negotiation.giveStack(g, p.idx, "out1", o.idx, "out2"));
        assertNull(o.stacks.out2);
        assertEquals(2, p.stacks.out1.cards.size());
        // The Black-Side card alone is a normal transfer.
        Negotiation.giveStackItems(g, p.idx, "out1", List.of(0), 0, o.idx, "out1");
        assertEquals(List.of(POODLE), o.stacks.out1.cards.stream().map(c -> c.id).toList());
        // And a stack with no promoted card is handed over whole.
        stack(p, "out2", NEREUS, inst(g, VISTA, "b"));
        Negotiation.giveStack(g, p.idx, "out2", o.idx, "out2");
        assertNull(p.stacks.out2);
        assertEquals(VISTA, o.stacks.out2.cards.get(0).id);
    }

    @Test
    void aDecommissionedPurpleCardReturnsToTheHandAndEntersBlackSide() {
        GameState g = m1();
        Player p = cur(g);
        Site s = StateOps.site(g, NEREUS);
        s.claim = p.idx;
        s.factory = true;
        stack(p, "out1", NEREUS, inst(g, ZPINCH, "p"));
        Actions.voluntaryDecommission(g, "out1", 0);
        // 1B7a: with a Factory cube on the map the player decides first (the big cube may replace it); the Hand is the other choice.
        assertEquals("freighterDecom", g.pending.type);
        MobileFactory.resolveFreighterDecom(g, "hand");
        assertNull(g.pending);
        assertEquals(List.of(ZPINCH), p.hand.subList(p.hand.size() - 1, p.hand.size()), "the card id: a normal patent card again");
        assertNull(p.stacks.out1, "the empty Outpost leaves the map");
        // ET production (a V Factory, spectral type V) brings it into play on its Black-Side.
        int handIdx = p.hand.indexOf(ZPINCH);
        Operations.etProduce(g, NEREUS, handIdx, "new", null, null);
        CardInst back = p.stacks.out1.cards.get(0);
        assertEquals(ZPINCH, back.id);
        assertEquals("b", back.side);
        assertEquals("Z-Pinch D-T / 6Li Fusion", Cards.stats(back).name);
    }

    @Test
    void aPurpleSideCardIsNotAPadExplosionTarget() {
        GameState g = m1();
        Player p = cur(g);
        // M1W159's Purple-Side (Mass 5) is heavier than a White-Side card (Mass 1), but only White-Side cards blow up (K2c).
        p.stacks.leo.cards.add(inst(g, VISTA, "p"));
        p.stacks.leo.cards.add(inst(g, "CT044", "w"));
        List<String> targets = Events.padCandidates(g, p.idx);
        assertEquals(List.of("leo:" + (p.stacks.leo.cards.size() - 1)), targets);
    }

    @Test
    void theViewOffersPromotionOnlyInAModule1GameAndSaysWhyNot() {
        GameState g = m1();
        Player p = cur(g);
        ViewModel.Avail none = ViewModel.of(g).ops.get("promote");
        assertFalse(none.ok());
        assertTrue(none.why().contains("(1A5)"), none.why());
        assertTrue(ViewModel.of(g).promoteOptions.isEmpty());
        colony(g, ARISTARCHUS, p.idx);
        stack(p, "rocket", ARISTARCHUS, inst(g, SPHEROMAK, "b"));
        ViewModel v = ViewModel.of(g);
        assertTrue(v.ops.get("promote").ok());
        assertEquals(1, v.promoteOptions.size());
        assertEquals("H Spectral Colony", v.promoteOptions.get(0).why);
        Promotion.promote(g, 0, null);
        ViewModel after = ViewModel.of(g);
        assertFalse(after.ops.get("promote").ok());
        assertEquals("You already performed an Operation this turn (D1b).", after.ops.get("promote").why());
    }

    @Test
    void theCommandsAreReachableByName() {
        GameState g = m1();
        Player p = cur(g), o = other(g);
        colony(g, ARISTARCHUS, o.idx);
        stack(p, "rocket", ARISTARCHUS, inst(g, SPHEROMAK, "b"));
        JsonArray none = new JsonArray();
        assertEquals(1, ((List<?>) Rpc.call(g, "ops.promoteOptions", none)).size());
        assertThrows(RuleError.class, () -> Rpc.call(g, "ops.promote", Json.parse("[0]").getAsJsonArray()));
        Rpc.call(g, "ops.promote", Json.parse("[0, \"permission\"]").getAsJsonArray());
        assertEquals("p", p.stacks.rocket.cards.get(0).side);
    }
}
