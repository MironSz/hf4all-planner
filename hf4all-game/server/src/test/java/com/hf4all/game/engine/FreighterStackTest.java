package com.hf4all.game.engine;

import com.hf4all.game.TestSupport;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The Freighter Stack of Module 1 (1B, 1B1-1B3, 1B5, 1B7b): creation, dissolution, Load-limit, loading only at a Factory. */
class FreighterStackTest {

    private static final String NEREUS = "333";   // a V Site
    private static final String LEO = "90";

    private static final String INFLATABLE = "M1F163"; // ANY, Load 2 (Purple 5), Factory loading only, mass 0
    private static final String ROTARY = "M1F164";     // ANY, mass 5, provides an electric generator + stationary reactor, Load 2 (Purple 15)
    private static final String ZPINCH = "M1F167";     // spectral type V, Load 3, not Factory loading only, mass 5
    private static final String SPHEROMAK = "M1W161";  // GW thruster needing an electric generator (and 4 Therms)

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState game(List<String> modules) {
        return StateOps.newGame(11, 4, List.of(
                new StateOps.PlayerConfig("A", "CW", 0),
                new StateOps.PlayerConfig("B", "CY", 0),
                new StateOps.PlayerConfig("C", "CP", 0)), modules);
    }

    private static GameState m1() { return game(List.of("m1")); }

    private static Player cur(GameState g) { return g.players.get(g.current); }

    private static CardInst inst(GameState g, String id, String side) { return CardInst.patent(id, side, Operations.newUid(g)); }

    private static Stack stack(Player p, String key, String node, CardInst... cards) {
        Stack s = Stack.at(node);
        s.cards.addAll(List.of(cards));
        p.stacks.set(key, s);
        if (key.equals("rocket")) StateOps.syncRocketDry(p);
        return s;
    }

    private static void factory(GameState g, String node, int owner) {
        Site s = StateOps.site(g, node);
        s.claim = owner;
        s.factory = true;
    }

    private static boolean logged(GameState g, String text) { return g.log.stream().anyMatch(l -> l.text.contains(text)); }

    private static RuleError refused(Runnable r) { return assertThrows(RuleError.class, r::run); }

    /* ------------------------------------------------------------------ creation */

    @Test
    void createdByCargoTransferWithoutFuelAndWithMinimumMassOne() {
        GameState g = m1();
        Player p = cur(g);
        // The Freighter card travels as Cargo of a Rocket away from any Factory; the Freighter Stack can be made anywhere.
        Stack rocket = stack(p, "rocket", NEREUS, inst(g, "CT052", "w"), inst(g, INFLATABLE, "b"));
        assertNull(p.stacks.freighter);
        Actions.transfer(g, "rocket", "freighter", List.of(1), 0);
        Stack f = p.stacks.freighter;
        assertNotNull(f);
        assertEquals(NEREUS, f.node);
        assertEquals(INFLATABLE, f.cards.get(0).id);
        assertEquals(1, rocket.cards.size());
        assertNull(f.fuel, "a Freighter Stack tracks no Fuel (1B3)");
        assertEquals(0, FreighterStack.load(f));
        assertEquals(1, FreighterStack.mass(f), "minimum Mass 1 (1Bb, F2a), though the card weighs 0");
        assertTrue(logged(g, "creates a new Freighter Stack"));
        assertEquals(List.of(NEREUS), StateOps.stacksAt(g, NEREUS).stream().filter(s -> s.key().equals("freighter")).map(StateOps.StackAt::stack).map(s -> s.node).toList());
    }

    @Test
    void aFreighterStackNeedsTheFreighterCard() {
        GameState g = m1();
        Player p = cur(g);
        stack(p, "rocket", NEREUS, inst(g, "CT052", "w"), inst(g, INFLATABLE, "b"));
        RuleError e = refused(() -> Actions.transfer(g, "rocket", "freighter", List.of(0), 0));
        assertTrue(e.getMessage().contains("Freighter card (1B2)"), e.getMessage());
        // A core game has no Freighter card at all.
        GameState core = game(null);
        Player c = cur(core);
        stack(c, "rocket", NEREUS, inst(core, "CT052", "w"));
        refused(() -> Actions.transfer(core, "rocket", "freighter", List.of(0), 0));
        assertNull(c.stacks.freighter);
        assertTrue(Json.write(core).contains("\"freighter\":null"), "the slot exists in the state and is null");
    }

    @Test
    void createdByEtProductionAtTheFactory() {
        GameState g = m1();
        Player p = cur(g);
        factory(g, NEREUS, p.idx);
        p.hand.add(INFLATABLE);
        assertTrue(Operations.etOptions(g).stream().anyMatch(o -> o.node.equals(NEREUS) && o.cards.stream().anyMatch(c -> c.cid.equals(INFLATABLE))), "spectral type ANY = any Factory (1B1a)");
        Operations.etProduce(g, NEREUS, 0, "freighter", null, null);
        assertEquals(INFLATABLE, p.stacks.freighter.cards.get(0).id);
        assertEquals("b", p.stacks.freighter.cards.get(0).side);
        assertNull(p.stacks.freighter.fuel);
        assertNull(p.stacks.out1, "no Outpost was made");
        assertTrue(p.hand.isEmpty());
        // A Freighter of a spectral type needs a Factory of that type.
        GameState g2 = m1();
        Player q = cur(g2);
        factory(g2, NEREUS, q.idx);
        q.hand.add(ZPINCH); // type V: Nereus is a V Site
        assertTrue(Operations.etOptions(g2).stream().anyMatch(o -> o.cards.stream().anyMatch(c -> c.cid.equals(ZPINCH))));
        factory(g2, "115", q.idx); // Luna: an S Site
        assertFalse(Operations.etOptions(g2).stream().filter(o -> o.node.equals("115")).anyMatch(o -> o.cards.stream().anyMatch(c -> c.cid.equals(ZPINCH))));
    }

    @Test
    void onlyAFreighterCardStartsAFreighterStackAndAFreighterMayStillGoElsewhere() {
        GameState g = m1();
        Player p = cur(g);
        factory(g, NEREUS, p.idx);
        p.hand.add("CT052");
        p.hand.add(INFLATABLE);
        RuleError e = refused(() -> Operations.etProduce(g, NEREUS, 0, "freighter", null, null));
        assertTrue(e.getMessage().contains("(1B2)"), e.getMessage());
        // "any stack as usual": a new Outpost.
        Operations.etProduce(g, NEREUS, 1, "new", null, null);
        assertEquals(INFLATABLE, p.stacks.out1.cards.get(0).id);
        assertNull(p.stacks.freighter);
    }

    @Test
    void etProductionIntoTheFreighterStackIsLoadLimited() {
        GameState g = m1();
        Player p = cur(g);
        factory(g, NEREUS, p.idx);
        stack(p, "freighter", NEREUS, inst(g, INFLATABLE, "b"), inst(g, "CF070", "b")); // CF070 Black-Side has mass 2: the Load is full
        p.hand.add("CT052"); // V thruster, Black-Side mass 0: fits
        Operations.etProduce(g, NEREUS, 0, "freighter", null, null);
        assertEquals(3, p.stacks.freighter.cards.size());
        assertEquals(2, FreighterStack.load(p.stacks.freighter));
        GameState h = m1();
        Player q = cur(h);
        factory(h, NEREUS, q.idx);
        stack(q, "freighter", NEREUS, inst(h, INFLATABLE, "b"), inst(h, "CF070", "b"));
        q.hand.add("CG115"); // V generator, Black-Side mass 1: one too many
        RuleError e = refused(() -> Operations.etProduce(h, NEREUS, 0, "freighter", null, null));
        assertTrue(e.getMessage().contains("Load limit exceeded"), e.getMessage());
    }

    @Test
    void createdByStackSwappingAndSwappedBack() {
        GameState g = m1();
        Player p = cur(g);
        Stack out = stack(p, "out1", NEREUS, inst(g, "CG104", "b"), inst(g, ZPINCH, "b"));
        Actions.swapStacks(g, "out1", "freighter");
        assertSame(out, p.stacks.freighter);
        assertNull(p.stacks.out1);
        Actions.swapStacks(g, "freighter", "out2");
        assertSame(out, p.stacks.out2);
        assertNull(p.stacks.freighter);
        // The Rocket's Fuel is flushed when its stack becomes the Freighter Stack.
        Stack rocket = stack(p, "rocket", NEREUS, inst(g, "CT052", "w"), inst(g, INFLATABLE, "b"));
        FuelTrack.addFuel(rocket.fuel, 2, "water");
        Actions.swapStacks(g, "rocket", "freighter");
        assertSame(rocket, p.stacks.freighter);
        assertNull(p.stacks.rocket);
        assertNull(rocket.fuel);
        // And a stack holding the Freighter card may become the Rocket.
        Actions.swapStacks(g, "freighter", "rocket");
        assertSame(rocket, p.stacks.rocket);
        assertNotNull(rocket.fuel, "a Rocket again has a Fuel Strip");
        assertNull(p.stacks.freighter);
    }

    @Test
    void swappingNeedsTheFreighterCardAndTheLoadToFit() {
        GameState g = m1();
        Player p = cur(g);
        stack(p, "out1", NEREUS, inst(g, "CG104", "b"));
        RuleError e = refused(() -> Actions.swapStacks(g, "out1", "freighter"));
        assertTrue(e.getMessage().contains("Freighter card"), e.getMessage());
        // The Freighter card carries too much: 3 Mass against Load 2.
        stack(p, "out2", NEREUS, inst(g, INFLATABLE, "b"), inst(g, "CF070", "b"), inst(g, "CG104", "b"));
        RuleError e2 = refused(() -> Actions.swapStacks(g, "out2", "freighter"));
        assertTrue(e2.getMessage().contains("Load limit"), e2.getMessage());
        refused(() -> Actions.swapStacks(g, "freighter", "freighter"));
        refused(() -> Actions.swapStacks(g, "freighter", "leo"));
    }

    /* ------------------------------------------------------------------ dissolution */

    @Test
    void dissolvedWhenTheFreighterCardLeaves() {
        GameState g = m1();
        Player p = cur(g);
        stack(p, "rocket", NEREUS, inst(g, "CT052", "w"));
        Stack f = stack(p, "freighter", NEREUS, inst(g, ZPINCH, "b"), inst(g, "CG104", "b"));
        f.fts = 1;
        // The remaining Cargo (a generator and an FT) becomes an Outpost (E6); the card goes to the Rocket as Cargo.
        Actions.transfer(g, "freighter", "rocket", List.of(0), 0);
        assertNull(p.stacks.freighter);
        assertSame(f, p.stacks.out1);
        assertEquals(List.of("CG104"), f.cards.stream().map(c -> c.id).toList());
        assertEquals(1, f.fts);
        assertEquals(ZPINCH, p.stacks.rocket.cards.get(1).id);
        assertTrue(logged(g, "big cube returns to the Reserves"));
    }

    @Test
    void takingTheFreighterCardOutIsRefusedWhenItsCargoWouldBeLost() {
        GameState g = m1();
        Player p = cur(g);
        stack(p, "rocket", NEREUS, inst(g, "CT052", "w"));
        stack(p, "out1", NEREUS, inst(g, "CG104", "b"));
        stack(p, "out2", NEREUS, inst(g, "CB062", "b"));
        stack(p, "freighter", NEREUS, inst(g, ZPINCH, "b"), inst(g, "CG115", "b"));
        RuleError e = refused(() -> Actions.transfer(g, "freighter", "rocket", List.of(0), 0));
        assertTrue(e.getMessage().contains("free Outpost slot"), e.getMessage());
        assertNotNull(p.stacks.freighter, "nothing happened");
        // With only the Freighter card in the stack there is no Cargo to lose.
        p.stacks.freighter.cards.remove(1);
        Actions.transfer(g, "freighter", "rocket", List.of(0), 0);
        assertNull(p.stacks.freighter);
    }

    @Test
    void movingEverythingOutRemovesTheStack() {
        GameState g = m1();
        Player p = cur(g);
        stack(p, "rocket", NEREUS, inst(g, "CT052", "w"));
        stack(p, "freighter", NEREUS, inst(g, ZPINCH, "b"), inst(g, "CG115", "b"));
        Actions.transfer(g, "freighter", "rocket", List.of(0, 1), 0);
        assertNull(p.stacks.freighter);
        assertNull(p.stacks.out1);
        assertEquals(3, p.stacks.rocket.cards.size());
    }

    @Test
    void anEventThatDestroysTheFreighterCardDissolvesTheStackToo() {
        GameState g = m1();
        Player p = cur(g);
        Stack f = stack(p, "freighter", NEREUS, inst(g, INFLATABLE, "b"), inst(g, "CG104", "b"));
        // A hazard-style involuntary decommission of the Freighter card; the cleanup that every event runs dissolves the stack.
        Actions.decommission(g, p.idx, "freighter", 0, Actions.Decom.of(true, false, "test"));
        StateOps.cleanupStacks(g, p);
        assertNull(p.stacks.freighter);
        assertSame(f, p.stacks.out1);
        assertTrue(p.hand.contains(INFLATABLE));
    }

    @Test
    void unpromotedDecommissionReturnsTheCardToTheHandAndTurnsTheCargoIntoAnOutpost() {
        GameState g = m1();
        Player p = cur(g);
        Stack f = stack(p, "freighter", NEREUS, inst(g, INFLATABLE, "b"), inst(g, "CG104", "b"));
        f.fts = 1;
        Actions.voluntaryDecommission(g, "freighter", 0);
        assertNull(p.stacks.freighter, "the cube returns to the Reserves (1B7b)");
        assertEquals(List.of(INFLATABLE), p.hand);
        assertSame(f, p.stacks.out1);
        assertEquals(List.of("CG104"), p.stacks.out1.cards.stream().map(c -> c.id).toList());
        assertEquals(1, p.stacks.out1.fts);
    }

    @Test
    void unpromotedDecommissionDecommissionsTheCargoWhenNoOutpostIsFree() {
        GameState g = m1();
        Player p = cur(g);
        stack(p, "out1", NEREUS, inst(g, "CG115", "b"));
        stack(p, "out2", NEREUS, inst(g, "CB062", "b"));
        Stack f = stack(p, "freighter", NEREUS, inst(g, INFLATABLE, "b"), inst(g, "CG104", "b"));
        f.fts = 1;
        Actions.voluntaryDecommission(g, "freighter", 0);
        assertNull(p.stacks.freighter);
        assertEquals(List.of(INFLATABLE, "CG104"), p.hand);
        assertTrue(logged(g, "Cargo is decommissioned"));
    }

    /* ------------------------------------------------------------------ Load limit and loading at a Factory */

    @Test
    void theLoadLimitCountsCardsAndBothColoursOfFtsButNotTheFreighterCard() {
        GameState g = m1();
        Player p = cur(g);
        Stack out = stack(p, "out1", NEREUS, inst(g, "CF070", "b")); // mass 2
        out.fts = 2;
        out.setIsoFts(2);
        // ZPINCH weighs 5 itself, Load 3: the card is not counted.
        Stack f = stack(p, "freighter", NEREUS, inst(g, ZPINCH, "b"));
        assertEquals(0, FreighterStack.load(f));
        assertEquals(3, FreighterStack.loadLimit(f.cards));
        Actions.transfer(g, "out1", "freighter", List.of(), 1, 0);                 // a blue FT: 1
        Actions.transfer(g, "out1", "freighter", List.of(), 0, 1);                 // a gold FT: 2
        assertEquals(2, FreighterStack.load(f));
        RuleError e = refused(() -> Actions.transfer(g, "out1", "freighter", List.of(0), 0)); // the mass-2 card: 4 > 3
        assertTrue(e.getMessage().contains("Load limit exceeded") && e.getMessage().contains("1B3a"), e.getMessage());
        Actions.transfer(g, "out1", "freighter", List.of(), 1, 0);                 // a second blue FT: 3 = the limit
        assertEquals(3, FreighterStack.load(f));
        refused(() -> Actions.transfer(g, "out1", "freighter", List.of(), 0, 1));  // one gold FT too many
        assertEquals(3, FreighterStack.load(f));
        // Removing is always possible.
        Actions.transfer(g, "freighter", "out1", List.of(), 0, 1);
        assertEquals(2, FreighterStack.load(f));
    }

    @Test
    void theNewLoadLimitAfterPromotionIsTheLargerPurpleOne() {
        GameState g = m1();
        Player p = cur(g);
        factory(g, NEREUS, p.idx); // both sides are "Factory loading only"
        stack(p, "out1", NEREUS, inst(g, "CF070", "b"), inst(g, "CF075", "b")); // 2 + 3
        Stack f = stack(p, "freighter", NEREUS, inst(g, INFLATABLE, "b"));
        RuleError e = refused(() -> Actions.transfer(g, "out1", "freighter", List.of(0, 1), 0)); // Load 2
        assertTrue(e.getMessage().contains("Load limit exceeded"), e.getMessage());
        f.cards.get(0).side = "p";                                                         // Archimedes Palmer Lens: Load 5
        assertEquals(5, FreighterStack.loadLimit(f.cards));
        Actions.transfer(g, "out1", "freighter", List.of(0, 1), 0);
        assertEquals(5, FreighterStack.load(f));
        assertNull(p.stacks.out1);
    }

    @Test
    void factoryLoadingOnlyRefusesAddingCardsAwayFromAFactoryButNotFtsOrRemoving() {
        GameState g = m1();
        Player p = cur(g);
        Stack out = stack(p, "out1", NEREUS, inst(g, "CG115", "b"), inst(g, "CB062", "b"));
        out.fts = 1;
        Stack f = stack(p, "freighter", NEREUS, inst(g, INFLATABLE, "b"));
        RuleError e = refused(() -> Actions.transfer(g, "out1", "freighter", List.of(0), 0));
        assertTrue(e.getMessage().contains("Factory loading only (1B3b)"), e.getMessage());
        Actions.transfer(g, "out1", "freighter", List.of(), 1, 0); // FTs are not restricted
        assertEquals(1, f.fts);
        // At a Factory (anyone's) cards may be added ...
        factory(g, NEREUS, (p.idx + 1) % 3);
        Actions.transfer(g, "out1", "freighter", List.of(0), 0);
        assertEquals(2, f.cards.size());
        // ... and removing is allowed anywhere.
        StateOps.site(g, NEREUS).factory = false;
        Actions.transfer(g, "freighter", "out1", List.of(1), 0);
        assertEquals(1, f.cards.size());
        // A Freighter without the text (Z-pinch) loads anywhere.
        GameState h = m1();
        Player q = cur(h);
        stack(q, "out1", NEREUS, inst(h, "CG115", "b"));
        stack(q, "freighter", NEREUS, inst(h, ZPINCH, "b"));
        Actions.transfer(h, "out1", "freighter", List.of(0), 0);
        assertEquals(2, q.stacks.freighter.cards.size());
    }

    @Test
    void dealsIntoTheFreighterStackRespectTheLoadLimitAndLoadingRule() {
        GameState g = m1();
        Player a = cur(g), b = g.players.get((g.current + 1) % 3);
        int third = (g.current + 2) % 3;
        stack(a, "out1", NEREUS, inst(g, "CG115", "b"), inst(g, "CB062", "b"));
        a.stacks.out1.fts = 3;
        Stack f = stack(b, "freighter", NEREUS, inst(g, ZPINCH, "b")); // Load 3, loads anywhere
        Negotiation.giveStackItems(g, a.idx, "out1", List.of(0), 2, b.idx, "freighter");
        assertEquals(3, FreighterStack.load(f));
        RuleError e = refused(() -> Negotiation.giveStackItems(g, a.idx, "out1", List.of(), 1, b.idx, "freighter"));
        assertTrue(e.getMessage().contains("Load limit exceeded"), e.getMessage());
        // A Freighter Stack cannot be created by a deal, nor handed over whole.
        RuleError e2 = refused(() -> Negotiation.giveStackItems(g, b.idx, "freighter", List.of(), 1, third, "freighter"));
        assertTrue(e2.getMessage().contains("no Freighter Stack"), e2.getMessage());
        refused(() -> Negotiation.giveStack(g, b.idx, "freighter", third, "out1"));
        assertFalse(Negotiation.stackTargets(g, a.idx, "out1", third).stream().anyMatch(t -> t.key.equals("freighter")));
        // The one that has a Freighter Stack is offered it.
        assertTrue(Negotiation.stackTargets(g, a.idx, "out1", b.idx).stream().anyMatch(t -> t.key.equals("freighter") && t.exists));
        // Loading only at a Factory binds deals too.
        GameState h = m1();
        Player c = cur(h), d = h.players.get((h.current + 1) % 3);
        stack(c, "out1", NEREUS, inst(h, "CG115", "b"));
        stack(d, "freighter", NEREUS, inst(h, INFLATABLE, "b"));
        refused(() -> Negotiation.giveStackItems(h, c.idx, "out1", List.of(0), 0, d.idx, "freighter"));
    }

    @Test
    void refuelFtsIntoTheFreighterStackAreLoadLimited() {
        GameState g = m1();
        Player p = cur(g);
        factory(g, NEREUS, p.idx);
        stack(p, "freighter", NEREUS, inst(g, INFLATABLE, "b")); // Load 2
        // A factory refuel yields 7 FTs: too many for the Freighter (Load 2), fine into a new Outpost.
        int opt = -1;
        List<Operations.RefuelOpt> opts = Operations.refuelOptions(g);
        for (int i = 0; i < opts.size(); i++) if (opts.get(i).kind.equals("factory") && "freighter".equals(opts.get(i).key)) opt = i;
        assertTrue(opt >= 0, "the Freighter Stack stands at the Factory");
        int o = opt;
        RuleError e = refused(() -> Operations.refuel(g, o, "freighter", false, null));
        assertTrue(e.getMessage().contains("Load limit exceeded"), e.getMessage());
        g.turn.op = null; // the refused command is rolled back by the server; here undo it by hand
        Operations.refuel(g, o, "new", false, null);
        assertEquals(7, p.stacks.out1.fts);
    }

    /* ------------------------------------------------------------------ sales */

    @Test
    void anAnyFreighterCannotBeSoldOnTheFreeMarket() {
        GameState g = m1();
        Player p = cur(g);
        p.hand.add(INFLATABLE);
        RuleError e = refused(() -> Operations.sellHand(g, 0));
        assertTrue(e.getMessage().contains("ANY") && e.getMessage().contains("I3b"), e.getMessage());
        assertEquals(List.of(INFLATABLE), p.hand);
        // Black-Side in LEO: ANY has no stock price.
        stack(p, "out1", LEO, inst(g, INFLATABLE, "b"));
        assertNull(Operations.blackSalePrice(g, p.stacks.out1.cards.get(0)));
        refused(() -> Operations.sellBlack(g, "out1", 0));
        // A Freighter of a spectral type is sold like any card: Z-pinch is a V card.
        GameState h = m1();
        Player q = cur(h);
        q.hand.add(ZPINCH);
        int before = q.aquas;
        Operations.sellHand(h, 0);
        assertEquals(before + 3, q.aquas);
        // The Freighter Stack in LEO sells its Cargo, not itself.
        GameState k = m1();
        Player r = cur(k);
        stack(r, "freighter", LEO, inst(k, INFLATABLE, "b"), inst(k, "CG115", "b"));
        assertNotNull(Operations.blackSalePrice(k, r.stacks.freighter.cards.get(1)));
        Operations.sellBlack(k, "freighter", 1);
        assertEquals(1, r.stacks.freighter.cards.size());
        assertTrue(r.hand.contains("CG115"));
    }

    /* ------------------------------------------------------------------ on-board supports (1B5) */

    @Test
    void aFreighterCardInTheStackSupportsTheThrusterAsAGenerator() {
        GameState g = m1();
        Player p = cur(g);
        List<CardInst> without = List.of(inst(g, SPHEROMAK, "b"));
        assertFalse(Cards.analyze(without, "earth").supported[0], "the GW thruster needs an electric generator");
        List<CardInst> with = List.of(inst(g, SPHEROMAK, "b"), inst(g, ROTARY, "b"));
        Cards.Analysis an = Cards.analyze(with, "earth");
        assertTrue(an.supported[0], "the Rotary Dirt Launcher provides an electric generator (1B5)");
        assertTrue(an.supported[1]);
        // Inside a Rocket the chain is built with the Freighter card as support.
        Stack rocket = stack(p, "rocket", NEREUS, inst(g, SPHEROMAK, "b"), inst(g, ROTARY, "b"));
        assertEquals(List.of(0, 1), Cards.chain(Cards.analyze(rocket.cards, "mercury"), 0, null).stream().sorted().toList());
    }

    @Test
    void aFreighterCardCanBeDecommissionedToSupportIndustrialization() {
        GameState g = m1();
        Player p = cur(g);
        StateOps.site(g, NEREUS).claim = p.idx;
        // Robonaut CB059 and refinery CF068 both need an electric generator, which only the Freighter card gives.
        stack(p, "out1", NEREUS, inst(g, "CB059", "w"), inst(g, "CF068", "w"), inst(g, ROTARY, "b"));
        List<Operations.IndustrializeOpt> opts = Operations.industrializeOptions(g);
        assertEquals(1, opts.size());
        Operations.industrialize(g, 0, 0, 1);
        assertTrue(StateOps.site(g, NEREUS).factory);
        assertTrue(p.hand.contains(ROTARY), "the Freighter card was decommissioned to the Hand");
        assertNull(p.stacks.out1);
    }

    /* ------------------------------------------------------------------ the rest */

    @Test
    void theFreighterStackIsAStackLikeTheOthersForGlitchesAndFlares() {
        GameState g = m1();
        Player p = cur(g);
        stack(p, "freighter", NEREUS, inst(g, INFLATABLE, "b"), inst(g, "CG115", "b"));
        stack(p, "out1", NEREUS, inst(g, "CB062", "b"));
        assertEquals(List.of("freighter"), Events.glitchCandidates(g, p.idx), "the stack with the most cards gets the Glitch");
        assertEquals(List.of(NEREUS, NEREUS), StateOps.stacksAt(g, NEREUS).stream().filter(s -> s.p() == p.idx).map(s -> s.stack().node).toList());
        // The stack survives the JSON round trip.
        GameState back = Json.read(Json.write(g), GameState.class);
        assertEquals(2, back.players.get(p.idx).stacks.freighter.cards.size());
        assertNull(back.players.get(p.idx).stacks.freighter.fuel);
    }

    @Test
    void theFreighterCardAbilitiesAreInTheCardData() {
        var db = GameData.get().cards;
        assertEquals("ceres", Cards.sideStats("M1F163", "b").abString("solarLimit"));
        assertEquals("jupiter", Cards.sideStats("M1F163", "p").abString("solarLimit"));
        assertEquals(2, Cards.sideStats("M1F166", "b").abInt("factoryThrust"));
        assertTrue(Cards.sideStats("M1F168", "b").ab("flareImmune") && Cards.sideStats("M1F168", "b").ab("beltImmune"));
        assertEquals(1, Cards.sideStats("M1F168", "p").abInt("beltStartThrust"));
        assertEquals(6, Cards.sideStats("M1F165", "p").abInt("landBelow"));
        assertEquals(6, Cards.sideStats("M1F169", "p").abInt("landBelow"));
        assertFalse(Cards.sideStats("M1F164", "b").ab("landBelow"));
        assertNotNull(db.def("M1F163"));
    }

    @Test
    void aFusionFragmentSailIsImmuneToFlaresWhereverItIs() {
        GameState g = m1();
        Player p = cur(g);
        String open = "18"; // an Earth-zone Hohmann, unshielded
        stack(p, "freighter", open, inst(g, "M1F168", "b"), inst(g, "CG115", "b")); // rad 1 sail; rad 3 generator
        g.cyclePos = 6;
        Events.solarFlare(g, 5);
        assertTrue(p.stacks.freighter != null && p.stacks.freighter.cards.stream().anyMatch(c -> c.id.equals("M1F168")), "the sail is immune");
    }
}
