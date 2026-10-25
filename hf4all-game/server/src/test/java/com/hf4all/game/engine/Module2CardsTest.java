package com.hf4all.game.engine;

import com.hf4all.game.TestSupport;
import com.hf4all.game.api.ViewModel;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Module 2 cards in the game (2A2): the Bernal patent deck, the Colonist queue (not a patent deck), the sides and fronts of
 * Bernals and of Human and Robot Colonists, the two-Bernal research limit (2A7c), Inspiration and the Robot Colonist sale (2C2b).
 */
class Module2CardsTest {

    private static final String BERNAL = "M2B170";    // L4 Antimatter Factory (w) / Antimatter Lab (p)
    private static final String BERNAL2 = "M2B171";
    private static final String BERNAL3 = "M2B172";
    private static final String HUMAN = "M2C183";     // Malcolm / Renaissance Man (w, p)
    private static final String ROBOT = "M2C194";     // Babbage Halbonauts / Utility Fog Halbonaut (b, p)

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState game(List<String> modules) {
        return StateOps.newGame(11, 4, List.of(
                new StateOps.PlayerConfig("A", "CW", 0),
                new StateOps.PlayerConfig("B", "CY", 0),
                new StateOps.PlayerConfig("C", "CP", 0)), modules);
    }

    private static Player cur(GameState g) { return g.players.get(g.current); }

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

    /* ------------------------------------------------------------------ decks and the queue */

    @Test
    void theDeckAndTheQueueExistOnlyWithModule2() {
        assertEquals(10, GameData.get().cards.deck("bernal").size());
        assertEquals(18, GameData.get().cards.deck(CardDb.COLONIST_DECK).size());
        for (List<String> modules : java.util.Arrays.asList((List<String>) null, List.of("m1"))) {
            GameState g = game(modules);
            assertNull(g.colonists, "no Colonist queue: " + modules);
            assertFalse(g.decks.containsKey("bernal"));
            assertFalse(g.decks.containsKey(CardDb.COLONIST_DECK));
            assertNull(Json.read(Json.write(g), GameState.class).colonists);
        }
        GameState m1 = game(List.of("m1"));
        assertEquals(List.of("thruster", "robonaut", "refinery", "generator", "reactor", "radiator", "gw", "freighter"), new ArrayList<>(m1.decks.keySet()));

        GameState m2 = game(List.of("m2"));
        assertEquals(List.of("thruster", "robonaut", "refinery", "generator", "reactor", "radiator", "bernal"), new ArrayList<>(m2.decks.keySet()));
        assertEquals(10, m2.decks.get("bernal").size());
        assertEquals(18, m2.colonists.size());
        assertEquals(18, new HashSet<>(m2.colonists).size());
        assertTrue(m2.colonists.stream().allMatch(id -> CardDb.COLONIST_DECK.equals(GameData.get().cards.deckOf(id))));
        assertFalse(StateOps.patentDecks(m2).contains(CardDb.COLONIST_DECK), "the Colonists are not a patent deck (2A2b)");
        assertEquals(m2.colonists, Json.read(Json.write(m2), GameState.class).colonists);

        GameState both = game(List.of("m2", "m1"));
        assertEquals(List.of("thruster", "robonaut", "refinery", "generator", "reactor", "radiator", "gw", "freighter", "bernal"), new ArrayList<>(both.decks.keySet()));
        assertEquals(18, both.colonists.size());
        // The core decks fall as in a core game: the module decks and the queue are made after them.
        assertEquals(game(null).decks.get("thruster"), m2.decks.get("thruster"));
        assertEquals(game(null).decks.get("radiator"), both.decks.get("radiator"));
    }

    /* ------------------------------------------------------------------ sides and fronts */

    @Test
    void sidesAndFrontsOfABernalAndOfHumanAndRobotColonists() {
        CardDb db = GameData.get().cards;
        CardDb.CardDef bernal = db.def(BERNAL);
        assertEquals("w", bernal.frontKey());
        assertEquals("L4 Antimatter Factory", bernal.front().name);
        assertEquals("Antimatter Lab", bernal.side("p").name);
        assertNull(bernal.b);
        assertNull(bernal.side("b"));
        assertEquals("bernal", db.deckOf(BERNAL));
        assertEquals("m2", bernal.module);
        assertEquals(Integer.valueOf(10), bernal.front().mass);
        assertTrue(bernal.front().text.startsWith("HOME:"));
        assertEquals("Bernal", bernal.front().kind);
        assertEquals(3, bernal.front().thrust.t);

        CardDb.CardDef human = db.def(HUMAN);
        assertEquals("w", human.frontKey());
        assertEquals("Malcolm", human.front().name);
        assertEquals("Renaissance Man", human.side("p").name);
        assertNull(human.b);
        assertEquals(Boolean.TRUE, human.front().human);
        assertEquals("industrialist", human.front().profession);
        assertEquals("colonist", db.deckOf(HUMAN));

        CardDb.CardDef robot = db.def(ROBOT);
        assertNull(robot.w);
        assertEquals("b", robot.frontKey());
        assertEquals("Babbage Halbonauts", robot.front().name);
        assertEquals("Babbage Halbonauts", robot.side("w").name, "the Hand's 'w' is the front side");
        assertEquals("Utility Fog Halbonaut", robot.side("p").name);
        assertEquals(Boolean.TRUE, robot.front().robot);

        CardStats stats = Cards.stats(CardInst.patent(ROBOT, "b", 1));
        assertEquals("engineer", stats.profession);
        assertEquals(Boolean.TRUE, stats.robot);
        assertEquals("D", stats.dome.spec);
        assertEquals(Boolean.TRUE, Cards.stats(CardInst.patent(HUMAN, "p", 2)).human);
        assertTrue(Cards.stats(CardInst.patent(HUMAN, "p", 2)).future.startsWith("ARTIFICIAL CONSCIOUSNESS FUTURE"));
        assertEquals(Boolean.TRUE, Cards.stats(CardInst.patent("M2C180", "w", 3)).ab.get("noAerobrake").getAsBoolean());
    }

    /* ------------------------------------------------------------------ the two-Bernal limit */

    @Test
    void aPlayerMayOwnAtMostTwoBernals() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        g.decks.get("bernal").remove(BERNAL3);
        g.decks.get("bernal").add(0, BERNAL3);
        assertNull(Operations.bidBlock(g, p.idx, "bernal"));
        p.hand.add(BERNAL);
        assertNull(Operations.bidBlock(g, p.idx, "bernal"), "one is fine");
        Stack out = Stack.at("90");
        out.cards.add(CardInst.patent(BERNAL2, "w", Operations.newUid(g)));
        p.stacks.out1 = out;
        assertEquals(2, Operations.ownedCount(p, "bernal"));
        assertEquals("Already owns 2 Bernal cards (2A7c)", Operations.bidBlock(g, p.idx, "bernal"));
        RuleError e = assertThrows(RuleError.class, () -> Operations.startAuction(g, "bernal"));
        assertTrue(e.getMessage().contains("2 Bernal cards"), e.getMessage());
        assertNull(g.pending);
        // The other decks are not affected.
        assertNull(Operations.bidBlock(g, p.idx, "thruster"));
        // The view says it too.
        assertTrue(ViewModel.of(g).bidBlocks.get(p.idx).containsKey("bernal"));
    }

    @Test
    void aBernalAuctionExcludesAPlayerWithTwo() {
        GameState g = game(List.of("m2"));
        Player a = cur(g), b = g.players.get((g.current + 1) % 3);
        g.decks.get("bernal").remove(BERNAL3);
        g.decks.get("bernal").add(0, BERNAL3);
        b.hand.addAll(List.of(BERNAL, BERNAL2));
        Operations.startAuction(g, "bernal");
        RuleError e = assertThrows(RuleError.class, () -> Operations.resolveAuction(g, java.util.Map.of(a.idx, 0.0, b.idx, 1.0), null));
        assertTrue(e.getMessage().contains("2 Bernal cards"), e.getMessage());
        Operations.resolveAuction(g, java.util.Map.of(a.idx, 0.0), null);
        assertTrue(a.hand.contains(BERNAL3));
    }

    @Test
    void dealsThatBreakTheBernalLimitAreRefused() {
        GameState g = game(List.of("m2"));
        Player a = cur(g), b = g.players.get((g.current + 1) % 3);
        a.hand.addAll(List.of(BERNAL, BERNAL2));
        // Two at once to a player with none: allowed (they would own two).
        Negotiation.giveHandCards(g, a.idx, b.idx, List.of(0, 1));
        assertEquals(2, Operations.ownedCount(b, "bernal"));
        // A third is refused.
        a.hand.add(BERNAL3);
        RuleError e = assertThrows(RuleError.class, () -> Negotiation.giveHandCards(g, a.idx, b.idx, List.of(0)));
        assertTrue(e.getMessage().contains("only 2 Bernal cards"), e.getMessage());
        // And one to a player who owns one already, with a second given in the same deal.
        Player c = g.players.get((g.current + 2) % 3);
        c.hand.add("M2B173");
        a.hand.add("M2B174");
        RuleError e2 = assertThrows(RuleError.class, () -> Negotiation.giveHandCards(g, a.idx, c.idx, List.of(0, 1)));
        assertTrue(e2.getMessage().contains("Bernal"), e2.getMessage());
        Negotiation.giveHandCards(g, a.idx, c.idx, List.of(1));
        assertEquals(2, Operations.ownedCount(c, "bernal"));
    }

    @Test
    void aBernalIsBoostedLikeAnyCardAndNeedsNoEtProduction() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        p.hand.add(BERNAL);
        p.aquas = 12;
        assertFalse(Operations.entersViaEt(BERNAL));
        assertEquals(10, Operations.boostCost(g, List.of(new Operations.BoostItem(0, null))));
        ViewModel v = ViewModel.of(g);
        assertTrue(v.ops.get("boost").ok());
        assertTrue(v.etOptions.stream().allMatch(o -> o.cards.isEmpty()), "a Bernal has no Black-Side to ET produce");
        Operations.boost(g, List.of(new Operations.BoostItem(0, null)));
        assertTrue(p.hand.isEmpty());
        assertEquals(BERNAL, p.stacks.kalpana.cards.get(0).id, "a boosted Bernal forms a Bernal Stack in LEO (2B1)");
        assertEquals(2, p.aquas);
    }

    /* ------------------------------------------------------------------ Inspiration and Robot Colonists in the Hand */

    @Test
    void inspirationMovesTheColonistQueuesTopCardToTheBottom() {
        GameState g = game(List.of("m2"));
        List<String> before = new ArrayList<>(g.colonists);
        List<String> bernals = new ArrayList<>(g.decks.get("bernal"));
        rig(g, 1);
        Events.eventRoll(g); // Event Roll 1: Inspiration (K2a)
        List<String> expected = new ArrayList<>(before.subList(1, before.size()));
        expected.add(before.get(0));
        assertEquals(expected, g.colonists);
        List<String> rotated = new ArrayList<>(bernals.subList(1, bernals.size()));
        rotated.add(bernals.get(0));
        assertEquals(rotated, g.decks.get("bernal"));
        // A game without the module has no queue to move.
        GameState core = game(null);
        rig(core, 1);
        Events.eventRoll(core);
        assertNull(core.colonists);
    }

    @Test
    void aRobotColonistInTheHandCountsForTheAcademiaLimitAndSellsForThreeAquas() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        String robot2 = "M2C195", robot3 = "M2C196", robot4 = "M2C197";
        List<String> queue = new ArrayList<>(g.colonists);
        queue.removeAll(List.of(ROBOT, robot2, robot3, robot4));
        g.colonists.removeAll(List.of(ROBOT, robot2, robot3, robot4));
        p.hand.addAll(List.of(ROBOT, robot2, robot3));
        assertNull(Operations.bidBlock(g, p.idx, "thruster"));
        p.hand.add(robot4);
        assertEquals("Academia hand limit (I2a): 4+ Hand cards", Operations.bidBlock(g, p.idx, "thruster"), "Robots in the Hand count (2C2b)");
        ViewModel v = ViewModel.of(g);
        assertTrue(v.ops.get("freeMarket").ok());
        int aquas = p.aquas;
        Operations.sellHand(g, 0);
        assertEquals(aquas + 3, p.aquas);
        assertEquals(ROBOT, g.colonists.get(g.colonists.size() - 1), "back to the bottom of the Colonist queue");
        assertEquals(queue.size() + 1, g.colonists.size());
        assertFalse(p.hand.contains(ROBOT));
        assertEquals("freeMarket", g.turn.op);
    }

    @Test
    void aHumanColonistCannotBeSoldAndBudgetCutsSendARobotToTheQueue() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        g.colonists.remove(HUMAN);
        p.hand.add(HUMAN);
        assertThrows(RuleError.class, () -> Operations.sellHand(g, 0));
        assertNull(g.turn.op);
        p.hand.clear();
        g.colonists.remove(ROBOT);
        p.hand.add(ROBOT);
        g.pending = com.hf4all.game.model.Pending.budgetCuts(new ArrayList<>(List.of(p.idx)));
        Events.resolveBudgetCut(g, 0);
        assertEquals(ROBOT, g.colonists.get(g.colonists.size() - 1));
        assertNotNull(g.colonists);
    }
}
