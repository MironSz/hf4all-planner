package com.hf4all.game.engine;

import com.hf4all.game.TestSupport;
import com.hf4all.game.api.ViewModel;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The Module 1 (Terawatt) decks: GW/TW thrusters and Freighters (1A2a, 1A4) and their two-sided card data. */
class Module1CardsTest {

    private static final String GW = "M1W161";
    private static final String FREIGHTER = "M1F169";

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState game(List<String> modules, int players) {
        List<CardDb.Crew> crews = GameData.get().cards.crews();
        List<StateOps.PlayerConfig> cfg = new java.util.ArrayList<>();
        for (int i = 0; i < players; i++) cfg.add(new StateOps.PlayerConfig("P" + i, crews.get(i).id, 0));
        return StateOps.newGame(11, 4, cfg, modules);
    }

    private static GameState m1() { return game(List.of("m1"), 3); }

    /** An rng state whose next d6 is {@code value}. */
    private static long seedFor(int value) {
        GameState probe = game(null, 2);
        for (long s = 1; s < 100_000; s++) {
            probe.rng = s;
            if (Dice.d6(probe, "probe", null) == value) return s;
        }
        throw new AssertionError("no seed for " + value);
    }

    private static CardInst inst(GameState g, String id, String side) { return CardInst.patent(id, side, Operations.newUid(g)); }

    /** Put {@code id} on top of its deck (the lot of the next auction). */
    private static void top(GameState g, String id) {
        List<String> deck = g.decks.get(GameData.get().cards.deckOf(id));
        deck.remove(id);
        deck.add(0, id);
    }

    @Test
    void module1GameHasTheModuleDecks() {
        GameState g = m1();
        assertEquals(List.of("thruster", "robonaut", "refinery", "generator", "reactor", "radiator", "gw", "freighter"), List.copyOf(g.decks.keySet()));
        assertEquals(7, g.decks.get("gw").size());
        assertEquals(7, g.decks.get("freighter").size());
        assertEquals(Set.of("M1W156", "M1W157", "M1W158", "M1W159", "M1W160", "M1W161", "M1W162"), Set.copyOf(g.decks.get("gw")));
        assertEquals(Set.of("M1F163", "M1F164", "M1F165", "M1F166", "M1F167", "M1F168", "M1F169"), Set.copyOf(g.decks.get("freighter")));
        assertEquals(g.decks.get("gw").stream().map(id -> GameData.get().cards.deckOf(id)).collect(Collectors.toSet()), Set.of("gw"));
        assertEquals(StateOps.patentDecks(g), List.copyOf(g.decks.keySet()));
    }

    @Test
    void coreGameHasNoModuleDecksAndTheSameCoreDecks() {
        GameState core = game(null, 3);
        assertEquals(CardDb.DECKS, List.copyOf(core.decks.keySet()));
        assertEquals(CardDb.DECKS, StateOps.patentDecks(core));
        assertFalse(Json.write(core).contains("\"gw\""));
        assertNull(core.decks.get("freighter"));
        for (var pl : core.players) assertNull(pl.stacks.freighter); // the Freighter slot (1B) is null in a core game
        // The module decks are shuffled after the core ones: a module never changes how the core decks fall.
        GameState m1 = m1();
        for (String d : CardDb.DECKS) assertEquals(core.decks.get(d), m1.decks.get(d), d);
        assertEquals(core.players.get(0).hand, m1.players.get(0).hand);
    }

    @Test
    void cardDefsResolveTheirSides() {
        CardDb db = GameData.get().cards;
        CardDb.CardDef core = db.def("CT044");
        assertNull(core.module);
        assertSame(core.w, core.front());
        assertEquals("w", core.frontKey());
        assertSame(core.w, core.side("w"));
        assertSame(core.b, core.side("b"));
        assertNull(core.side("p"));
        CardDb.CardDef gw = db.def(GW);
        assertEquals("m1", gw.module);
        assertNull(gw.w);
        assertSame(gw.b, gw.front());
        assertEquals("b", gw.frontKey());
        assertSame(gw.b, gw.side("w"));
        assertSame(gw.b, gw.side("b"));
        assertSame(gw.p, gw.side("p"));
        assertEquals("Card-321.jpg", gw.images.get("b"));
        assertEquals("Card-322.jpg", gw.images.get("p"));
        assertEquals("gw", db.deckOf(GW));
        assertEquals("freighter", db.deckOf(FREIGHTER));
        assertThrows(IllegalArgumentException.class, () -> Cards.sideStats("CT044", "p"));
    }

    @Test
    void gwSideStatsMatchTheCards() {
        CardStats b = Cards.sideStats(GW, "b");
        assertEquals("Spheromak 3He-D Magnetic Fusion", b.name);
        assertEquals("GW Thruster", b.kind);
        assertEquals("m1", b.module);
        assertEquals("gw", b.deck);
        assertEquals("b", b.sideKey);
        assertEquals(4, b.massOr0());
        assertEquals(8, b.radOr0());
        assertEquals("H", b.spec);
        assertEquals("spectral", b.dome.k);
        assertEquals("H", b.dome.spec);
        assertEquals(List.of("electric"), b.reqList("gen"));
        assertTrue(b.reqList("reactor").isEmpty());
        assertEquals(1, b.reqReactors());
        assertEquals(4, b.reqTherms());
        assertEquals(6, b.thrust.t);
        assertEquals(0.1, b.thrust.f, 1e-9);
        assertEquals("isotope", b.thrust.g);
        assertEquals(1, b.thrust.ab);
        assertEquals(6, b.abGain());
        assertNull(b.future);
        assertFalse(b.isFreighter());
        // The Hand shows the front side: "w" is the Black-Side of a card without a White-Side.
        CardStats hand = Cards.sideStats(GW, "w");
        assertEquals("b", hand.sideKey);
        assertEquals(b.name, hand.name);

        CardStats p = Cards.sideStats(GW, "p");
        assertEquals("Colliding FRC 3He-D Fusion", p.name);
        assertEquals("TW Thruster", p.kind);
        assertEquals("p", p.sideKey);
        assertEquals(3, p.massOr0());
        assertEquals(9, p.radOr0());
        assertNull(p.spec);
        assertNull(p.dome);
        assertEquals(List.of("pulsed"), p.reqList("gen"));
        assertEquals(List.of("stationary", "burst", "exotic"), p.reqList("reactor"));
        assertEquals(2, p.reqReactors(), "two reactor supports of any subtype (1C3a)");
        assertEquals(2, p.reqTherms());
        assertEquals(4, p.thrust.t);
        assertEquals(0, p.thrust.f, 1e-9);
        assertEquals(10, p.abGain());
        assertTrue(p.future.startsWith("ENZMANN STARSHIP FUTURE"));
        // The stack view of a Purple-Side card instance.
        assertEquals("Colliding FRC 3He-D Fusion", Cards.stats(inst(m1(), GW, "p")).name);
    }

    @Test
    void freighterSideStatsMatchTheCards() {
        CardStats b = Cards.sideStats(FREIGHTER, "b");
        assertEquals("HIIPER Beam Rider", b.name);
        assertEquals("Freighter", b.kind);
        assertEquals("freighter", b.deck);
        assertTrue(b.isFreighter());
        assertEquals(4, b.freighterLoad());
        assertEquals(1, b.freighterPivots());
        assertFalse(b.factoryOnly());
        assertEquals(4, b.massOr0());
        assertEquals(4, b.radOr0());
        assertEquals("V", b.spec);
        assertEquals("push", b.dome.k);
        assertEquals(List.of("electric"), b.prov.gen);
        assertNull(b.prov.reactor);
        assertNull(b.thrust);

        CardStats p = Cards.sideStats(FREIGHTER, "p");
        assertEquals("Magnetic Mirror Beam Rider", p.name);
        assertEquals("Freighter Fleet", p.kind);
        assertEquals(5, p.freighterLoad());
        assertEquals(3, p.freighterPivots());
        assertEquals(List.of("electric"), p.prov.gen);
        assertEquals(3, p.massOr0());
        assertEquals(6, p.radOr0());
        assertNull(p.dome);
        assertEquals("Can liftoff/land on Sites that are less than size 6 without factory-assist.", p.text);
        assertTrue(p.future.startsWith("STAR WISP FUTURE"));

        // "Factory loading only" is printed on both sides of M1F163, on the Black-Side only of M1F165.
        assertTrue(Cards.sideStats("M1F163", "b").factoryOnly());
        assertTrue(Cards.sideStats("M1F163", "p").factoryOnly());
        assertTrue(Cards.sideStats("M1F165", "b").factoryOnly());
        assertFalse(Cards.sideStats("M1F165", "p").factoryOnly());
        assertEquals(15, Cards.sideStats("M1F164", "p").freighterLoad());
    }

    @Test
    void moduleCardsCannotBeBoosted() {
        GameState g = m1();
        Player p = g.players.get(g.current);
        p.hand.clear();
        p.hand.add(FREIGHTER);
        RuleError e = assertThrows(RuleError.class, () -> Operations.boost(g, List.of(new Operations.BoostItem(0, null))));
        assertTrue(e.getMessage().contains("(1A2a)"), e.getMessage());
        assertTrue(e.getMessage().contains("HIIPER Beam Rider"), e.getMessage());
        assertEquals(List.of(FREIGHTER), p.hand);
        assertNull(g.turn.op, "nothing was spent");
        // The same for a GW/TW card, also in a boost together with a core card, and in the cost query.
        p.hand.add("CT044");
        p.hand.add(GW);
        RuleError e2 = assertThrows(RuleError.class, () -> Operations.boost(g, List.of(new Operations.BoostItem(1, null), new Operations.BoostItem(2, null))));
        assertTrue(e2.getMessage().contains("(1A2a)"), e2.getMessage());
        assertThrows(RuleError.class, () -> Operations.boostCost(g, List.of(new Operations.BoostItem(2, null))));
        assertTrue(p.stacks.leo.cards.stream().noneMatch(c -> GW.equals(c.id)));
        // A Hand of only module cards offers no Boost; a core card keeps it open.
        p.hand.remove("CT044");
        ViewModel.Avail avail = ViewModel.of(g).ops.get("boost");
        assertFalse(avail.ok());
        assertTrue(avail.why().contains("(1A2a)"), avail.why());
        p.hand.add("CT044");
        assertTrue(ViewModel.of(g).ops.get("boost").ok());
        // A core card is still boosted normally.
        Operations.boost(g, List.of(new Operations.BoostItem(2, null)));
        assertEquals("boost", g.turn.op);
        assertEquals("CT044", p.stacks.leo.cards.get(p.stacks.leo.cards.size() - 1).id);
        assertEquals("w", p.stacks.leo.cards.get(p.stacks.leo.cards.size() - 1).side);
    }

    @Test
    void anAuctionForAModuleCardNamesTheFrontSideAndTakesTheBonusSupports() {
        GameState g = m1();
        int init = g.current;
        Player p = g.players.get(init);
        top(g, "M1W156");
        String radiator = g.decks.get("radiator").get(0);
        int aquas = p.aquas;
        Operations.startAuction(g, "gw");
        assertEquals("M1W156", g.pending.card);
        assertTrue(g.log.get(g.log.size() - 1).text.contains("Salt-water Zubrin"), g.log.get(g.log.size() - 1).text);
        Operations.resolveAuction(g, Map.of(init, 1.0), null);
        assertNull(g.pending);
        // Black-Side Salt-water Zubrin needs 5 therms: the winner also gets the top radiator (I2g).
        assertEquals(List.of("M1W156", radiator), p.hand);
        assertEquals(6, g.decks.get("gw").size());
        assertEquals(aquas - 1, p.aquas);
        assertTrue(g.log.stream().anyMatch(l -> l.text.contains("wins Salt-water Zubrin")));
    }

    @Test
    void oneFreighterAndOneGwCardAreAllowedPerPlayer() {
        GameState g = m1();
        Player p = g.players.get(g.current);
        // Card in the Hand: no research auction for another Freighter (1A4), but one for a GW/TW card.
        p.hand.add(FREIGHTER);
        top(g, "M1F163");
        RuleError e = assertThrows(RuleError.class, () -> Operations.startAuction(g, "freighter"));
        assertTrue(e.getMessage().contains("(1A4)"), e.getMessage());
        assertTrue(e.getMessage().contains("Freighter"), e.getMessage());
        assertNull(g.pending);
        assertNull(g.turn.op, "nothing was spent");
        assertFalse(Operations.canBid(g, p.idx, "freighter"));
        assertTrue(Operations.canBid(g, p.idx, "gw"));
        assertTrue(Operations.canBid(g, p.idx, "thruster"));
        assertTrue(Operations.canBid(g, p.idx));
        ViewModel v = ViewModel.of(g);
        assertEquals(Map.of("freighter", "Already owns a Freighter card (1A4)"), v.bidBlocks.get(p.idx));
        assertTrue(v.bidBlocks.get((p.idx + 1) % 3).isEmpty());
        assertTrue(v.ops.get("auction").ok(), "the auction Operation stays open: other decks are fine");

        // Card in a stack (LEO, the Rocket...): the same.
        p.hand.clear();
        p.stacks.leo.cards.add(inst(g, FREIGHTER, "p"));
        assertThrows(RuleError.class, () -> Operations.startAuction(g, "freighter"));
        Operations.startAuction(g, "gw");
        assertEquals("gw", g.pending.deck);
    }

    @Test
    void aGwCardAndAFreighterAreSeparateLimits() {
        GameState g = m1();
        Player p = g.players.get(g.current);
        p.hand.add(GW);
        RuleError e = assertThrows(RuleError.class, () -> Operations.startAuction(g, "gw"));
        assertTrue(e.getMessage().contains("(1A4)") && e.getMessage().contains("GW/TW"), e.getMessage());
        assertEquals(Map.of("gw", "Already owns a GW/TW card (1A4)"), ViewModel.of(g).bidBlocks.get(p.idx));
        Operations.startAuction(g, "freighter");
        assertEquals("freighter", g.pending.deck);
    }

    @Test
    void aBidderWithTheCardCannotTakePartInTheAuction() {
        GameState g = m1();
        int init = g.current;
        int other = (init + 1) % 3, third = (init + 2) % 3;
        g.players.get(other).hand.add(FREIGHTER);
        top(g, "M1F163");
        int initAquas = g.players.get(init).aquas, thirdAquas = g.players.get(third).aquas;
        Operations.startAuction(g, "freighter");
        assertFalse(Operations.canBid(g, other, "freighter"));
        RuleError e = assertThrows(RuleError.class, () -> Operations.resolveAuction(g, Map.of(init, 0.0, other, 2.0), null));
        assertTrue(e.getMessage().contains("(1A4)"), e.getMessage());
        assertTrue(e.getMessage().contains(g.players.get(other).name), e.getMessage());
        assertAuctionOpen(g);
        // Without them the others decide the auction.
        Operations.resolveAuction(g, Map.of(init, 0.0, third, 3.0), null);
        assertNull(g.pending);
        assertTrue(g.players.get(third).hand.contains("M1F163"));
        assertEquals(thirdAquas - 3, g.players.get(third).aquas, "the winner pays the initiator");
        assertEquals(initAquas + 3, g.players.get(init).aquas);
        // The winner now owns a Freighter: a second auction for one is refused.
        g.turn.op = null;
        assertThrows(RuleError.class, () -> {
            g.current = third;
            Operations.startAuction(g, "freighter");
        });
    }

    private static void assertAuctionOpen(GameState g) {
        assertEquals("auction", g.pending == null ? null : g.pending.type, "the auction is still open");
    }

    @Test
    void theOtherDecksAreNotLimited() {
        GameState g = m1();
        Player p = g.players.get(g.current);
        p.hand.add(FREIGHTER);
        p.hand.add(GW);
        for (String d : CardDb.DECKS) assertTrue(Operations.canBid(g, p.idx, d), d);
        Operations.startAuction(g, "thruster");
        assertEquals("thruster", g.pending.deck);
    }

    @Test
    void handCardsCannotBeTradedPastTheLimit() {
        GameState g = m1();
        Player a = g.players.get(0), b = g.players.get(1);
        a.hand.add(FREIGHTER);
        b.hand.add("M1F163");
        RuleError e = assertThrows(RuleError.class, () -> Negotiation.giveHandCards(g, 0, 1, List.of(0)));
        assertTrue(e.getMessage().contains("(1A4)"), e.getMessage());
        assertEquals(List.of(FREIGHTER), a.hand);
        // A GW/TW card is a separate limit.
        a.hand.add(GW);
        Negotiation.giveHandCards(g, 0, 1, List.of(1));
        assertTrue(b.hand.contains(GW));
    }

    @Test
    void inspirationMovesTheModuleDecksToo() {
        GameState g = m1();
        String gwTop = g.decks.get("gw").get(0);
        String frTop = g.decks.get("freighter").get(0);
        // The Inspiration event (an Event Roll of 1-2): the top card of every patent deck goes to the bottom.
        g.rng = seedFor(1);
        Events.eventRoll(g);
        assertEquals("Inspiration", g.lastEvent.name);
        assertEquals(gwTop, g.decks.get("gw").get(6));
        assertEquals(frTop, g.decks.get("freighter").get(6));
        GameState core = game(null, 3);
        String top = core.decks.get("thruster").get(0);
        core.rng = seedFor(1);
        Events.eventRoll(core);
        assertEquals(top, core.decks.get("thruster").get(11));
        assertFalse(core.decks.containsKey("gw"));
    }

    @Test
    void aModule1GameSurvivesTheJsonRoundTrip() {
        GameState g = m1();
        g.players.get(0).stacks.leo.cards.add(inst(g, GW, "p"));
        GameState back = Json.read(Json.write(g), GameState.class);
        assertEquals(Json.write(g), Json.write(back));
        assertEquals("p", back.players.get(0).stacks.leo.cards.get(1).side);
        assertEquals("Colliding FRC 3He-D Fusion", Cards.stats(back.players.get(0).stacks.leo.cards.get(1)).name);
        assertEquals(3, ViewModel.of(back).bidBlocks.size());
    }
}
