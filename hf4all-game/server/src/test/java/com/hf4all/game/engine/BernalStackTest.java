package com.hf4all.game.engine;

import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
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

/** Bernal Stacks (Module 2, 2B, 2B1, 2B2): creation, Fuel, movement once per Turn, Fuel kept by the flying Bernal (house rule), Home Orbits data. */
class BernalStackTest {

    private static final String BERNAL = "M2B170";
    private static final String BERNAL2 = "M2B171";
    private static final String GEN = "CG105";   // Solar Stirling / Thermo-Photovoltaic (b side: electric, no requirement)
    private static final String RAD = "CD092";   // Bubble Membrane (2 therms)

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState game(List<String> modules) {
        return StateOps.newGame(11, 4, List.of(
                new StateOps.PlayerConfig("A", "CW", 0),
                new StateOps.PlayerConfig("B", "CY", 0)), modules);
    }

    private static Player cur(GameState g) { return g.players.get(g.current); }

    private static CardInst card(GameState g, String id, String side) { return CardInst.patent(id, side, Operations.newUid(g)); }

    /** A ready Bernal Stack in LEO under {@code key}: the Bernal, an electric generator and a radiator; no Fuel yet. */
    private static Stack bernal(GameState g, String key, String bernalId) {
        Player p = cur(g);
        Stack s = Stack.at(GameData.get().map.leo);
        s.cards.add(card(g, bernalId, "w"));
        s.cards.add(card(g, GEN, "b"));
        s.cards.add(card(g, RAD, "w"));
        p.stacks.set(key, s);
        StateOps.syncFuelDry(p, key);
        return s;
    }

    @Test
    void boostingABernalCreatesABernalStackInLeo() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        p.hand.clear();
        p.hand.addAll(List.of(BERNAL, GEN, RAD));
        p.aquas = 100;
        Operations.boost(g, List.of(new Operations.BoostItem(0, null), new Operations.BoostItem(1, null), new Operations.BoostItem(2, null)));
        Stack s = p.stacks.kalpana;
        assertNotNull(s, "the first free figure");
        assertNull(p.stacks.stanford);
        assertEquals(3, s.cards.size(), "the Bernal and its supports");
        assertEquals(GameData.get().map.leo, s.node);
        assertTrue(BernalStack.holdsCard(s));
        assertNotNull(s.fuel, "a Bernal has a Fuel Strip");
        assertEquals(0, p.stacks.leo.cards.stream().filter(BernalStack::isBernalCard).count());
    }

    @Test
    void theFigureCanBeChosenAndASecondBernalTakesTheOther() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        p.aquas = 100;
        p.hand.clear();
        p.hand.add(BERNAL);
        Operations.boost(g, List.of(new Operations.BoostItem(0, null)), "stanford");
        assertNotNull(p.stacks.stanford);
        assertNull(p.stacks.kalpana);
        assertThrows(RuleError.class, () -> {
            p.hand.add(BERNAL2);
            Operations.boost(g, List.of(new Operations.BoostItem(0, null)), "stanford");
        }, "the Stanford figure is already on the map");
    }

    @Test
    void aThirdBernalTravelsAsCargo() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        bernal(g, "kalpana", BERNAL);
        bernal(g, "stanford", BERNAL2);
        p.aquas = 100;
        p.hand.clear();
        p.hand.add("M2B172");
        Operations.boost(g, List.of(new Operations.BoostItem(0, null)));
        assertEquals(1, p.stacks.leo.cards.stream().filter(BernalStack::isBernalCard).count(), "no free figure: the Bernal is Cargo (2B1b)");
    }

    @Test
    void ftsLoadedIntoABernalBecomeDirtFuel() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        bernal(g, "kalpana", BERNAL);
        Stack tank = Stack.at(GameData.get().map.leo);
        tank.fts = 5;
        p.stacks.out1 = tank;
        Actions.loadFuel(g, "out1", 3, "water", "kalpana");
        assertEquals("dirt", p.stacks.kalpana.fuel.grade);
        assertEquals(3, FuelTrack.fuelSteps(p.stacks.kalpana.fuel));
        assertEquals(2, p.stacks.out1.ftsOr0());
    }

    @Test
    void aBernalMovesLikeARocketAndOnlyOneBernalMovesPerTurn() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        bernal(g, "kalpana", BERNAL);
        bernal(g, "stanford", BERNAL2);
        for (String k : BernalStack.KEYS) {
            p.stacks.get(k).fts = 0;
            FuelTrack.addFuel(p.stacks.get(k).fuel, 12, "dirt");
            p.stacks.get(k).fuel.grade = "dirt";
        }
        Movement.Plan plan = Movement.plan(g, 0, false, null, "kalpana");
        assertTrue(plan.ok, plan.reason);
        Movement.start(g, 0, false, null, "kalpana");
        assertEquals("kalpana", g.move.craft);
        assertEquals("kalpana", g.turn.bernal);
        Movement.end(g);
        assertTrue(StateOps.hasMoved(g, "kalpana"));
        assertFalse(StateOps.hasMoved(g, "stanford"));
        Movement.Plan other = Movement.plan(g, 0, false, null, "stanford");
        assertFalse(other.ok);
        assertTrue(other.reason.contains("only one Bernal"), other.reason);
        assertThrows(RuleError.class, () -> Movement.start(g, 0, false, null, "stanford"));
    }

    @Test
    void aBernalBuildsAndFiresAnEngineLikeARocket() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        bernal(g, "stanford", BERNAL);
        FuelTrack.addFuel(p.stacks.stanford.fuel, 6, "dirt");
        assertTrue(Movement.engines(g, "stanford").isEmpty(), "needs its generator: nothing built yet");
        Movement.saveEngine(g, 0, java.util.Map.of("0:gen", 1), "stanford");
        var engines = Movement.engines(g, "stanford");
        assertEquals(1, engines.size());
        assertTrue(engines.get(0).plan.ok, engines.get(0).plan.reason);
        assertTrue(Movement.engines(g, null).isEmpty() || p.stacks.rocket != null, "the Rocket's engines are separate");
        Movement.startEngine(g, engines.get(0).id, false, null, "stanford");
        assertEquals("stanford", g.move.craft);
        assertEquals("stanford", g.turn.bernal);
    }

    @Test
    void theRocketIsUnaffectedByBernalStacks() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        bernal(g, "kalpana", BERNAL);
        Stack r = Stack.at(GameData.get().map.leo);
        r.cards.add(card(g, "CT048", "w"));
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        FuelTrack.addFuel(r.fuel, 6, "water");
        Movement.start(g, 0, false, null);
        assertNull(g.move.craft);
        assertNull(g.turn.bernal);
        Movement.end(g);
        assertNull(g.turn.bernal, "a Rocket move does not use up the Bernal of the Turn");
    }

    @Test
    void theFlyingBernalKeepsItsFuelAndTheOtherForfeitsIt() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        bernal(g, "kalpana", BERNAL);
        bernal(g, "stanford", BERNAL2);
        FuelTrack.addFuel(p.stacks.kalpana.fuel, 4, "dirt");
        FuelTrack.addFuel(p.stacks.stanford.fuel, 4, "dirt");
        int me = g.current;
        Events.endTurn(g);
        Player q = g.players.get(me);
        assertNotNull(q.stacks.kalpana.fuel, "no forfeit at the end of the Turn (house rule)");
        assertNotNull(q.stacks.stanford.fuel);
        g.current = me;
        g.turn = com.hf4all.game.model.Turn.fresh();
        Movement.start(g, 0, false, null, "kalpana");
        assertNull(q.stacks.stanford.fuel, "the Bernal that is no longer the flying one loses its Fuel (house rule, 2B2d)");
        Movement.end(g);
        Events.endTurn(g);
        assertNotNull(q.stacks.kalpana.fuel, "the flying Bernal keeps what it has left");
    }

    @Test
    void aBernalCardCarriedAsCargoDissolvesItsStackAndLosesItsFuel() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        Stack s = bernal(g, "kalpana", BERNAL);
        FuelTrack.addFuel(s.fuel, 3, "dirt");
        // The Bernal card moves into the Rocket's stack as Cargo: the Kalpana stack has no Bernal card and dissolves.
        int bi = BernalStack.indexOfCard(s.cards);
        Actions.transfer(g, "kalpana", "rocket", List.of(bi), 0, 0);
        assertNull(p.stacks.kalpana == null ? null : p.stacks.kalpana.fuel);
        assertEquals(1, p.stacks.rocket.cards.stream().filter(BernalStack::isBernalCard).count());
        // Its supports became an Outpost (E6) rather than staying on the Figure.
        assertTrue(p.stacks.kalpana == null);
    }

    @Test
    void aBernalStackIsCreatedByMovingTheBernalCardIntoIt() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        Stack leo = p.stacks.leo;
        leo.cards.add(card(g, BERNAL, "w"));
        int bi = BernalStack.indexOfCard(leo.cards);
        Actions.transfer(g, "leo", "stanford", List.of(bi), 0, 0);
        assertNotNull(p.stacks.stanford);
        assertTrue(BernalStack.holdsCard(p.stacks.stanford));
        // Without a Bernal card a Bernal Stack cannot be created.
        leo.cards.add(card(g, RAD, "w"));
        int ri = leo.cards.size() - 1;
        assertThrows(RuleError.class, () -> Actions.transfer(g, "leo", "kalpana", List.of(ri), 0, 0));
    }

    @Test
    void aGameWithBothModulesMovesFreighterAndBernalInOneTurn() {
        GameState g = game(List.of("m1", "m2"));
        Player p = cur(g);
        Stack fs = Stack.at("355");
        fs.cards.add(card(g, "M1F167", "b"));
        p.stacks.freighter = fs;
        bernal(g, "kalpana", BERNAL);
        FuelTrack.addFuel(p.stacks.kalpana.fuel, 6, "dirt");
        Movement.start(g, 0, false, null, "kalpana");
        Movement.end(g);
        assertTrue(StateOps.hasMoved(g, "kalpana"));
        assertFalse(StateOps.hasMoved(g, "freighter"));
        Movement.startFreighter(g, null);
        assertEquals("freighter", g.move.craft);
    }

    @Test
    void bernalCardsAreImmuneToPadExplosions() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        bernal(g, "kalpana", BERNAL);
        for (String ref : Events.padCandidates(g, g.current)) {
            Stack s = p.stacks.get(ref.substring(0, ref.indexOf(':')));
            assertFalse(BernalStack.isBernalCard(s.cards.get(Integer.parseInt(ref.substring(ref.indexOf(':') + 1)))), ref);
        }
    }

    @Test
    void homeOrbitsAreLoadedFromTheRules() {
        var h = GameData.get().rules.homeOrbits;
        assertEquals(8, h.size());
        assertEquals("96", h.get(0).node());
        for (var o : h) assertNotNull(GameData.get().map.name(o.node()), o.id());
    }

    @Test
    void rpcPassesTheFigureAndTargetStack() {
        GameState g = game(List.of("m2"));
        Player p = cur(g);
        p.aquas = 100;
        p.hand.clear();
        p.hand.add(BERNAL);
        Rpc.call(g, "ops.boost", com.google.gson.JsonParser.parseString("[[{\"handIdx\":0}],\"stanford\"]").getAsJsonArray());
        assertNotNull(p.stacks.stanford);
    }
}
