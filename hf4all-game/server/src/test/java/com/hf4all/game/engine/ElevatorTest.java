package com.hf4all.game.engine;

import com.google.gson.JsonParser;
import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.api.ViewModel;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Mobile;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Score;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Epic Hazard (Module 1, 1A6) and the Space Elevators (1B9): building, the requirements, Claims, crossing, destruction, scoring. */
class ElevatorTest {

    private static final String ARSIA = "341";     // Mars: Arsia Mons caves (Site)
    private static final String PHOBOS = "260";    // the other end of the Mars elevator (Site)
    private static final String ARISTARCHUS = "114"; // Luna (Site)
    private static final String L1 = "116";        // Earth-Luna L1 (a Lagrange Space)
    private static final String LEO = "90";
    private static final String ANY_FREIGHTER = "M1F163";
    private static final String WEAK = "CF068";

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState m1() {
        return StateOps.newGame(11, 4, List.of(
                new StateOps.PlayerConfig("A", "CW", 0),
                new StateOps.PlayerConfig("B", "CY", 0),
                new StateOps.PlayerConfig("C", "CP", 0)), List.of("m1"));
    }

    private static Player cur(GameState g) { return g.players.get(g.current); }

    private static Player other(GameState g, int k) { return g.players.get((g.current + k) % g.players.size()); }

    private static CardInst inst(GameState g, String id, String side) { return CardInst.patent(id, side, Operations.newUid(g)); }

    private static Site factory(GameState g, String node, Player owner) {
        Site s = StateOps.site(g, node);
        s.claim = owner.idx;
        s.factory = true;
        return s;
    }

    private static Stack freighter(GameState g, Player p, String node, String side) {
        Stack s = Stack.at(node);
        s.cards.add(inst(g, ANY_FREIGHTER, side));
        p.stacks.freighter = s;
        return s;
    }

    private static String entry(GameState g, Player p, String node) {
        Mobile e = Mobile.at(MobileFactory.ENTRY + Operations.newUid(g), node);
        p.stacks.set(e.id, e);
        return e.id;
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

    private static boolean logged(GameState g, String text) { return g.log.stream().anyMatch(l -> l.text.contains(text)); }

    /** The current player's Factory on Arsia Mons and their Freighter Stack on Phobos. */
    private static GameState mars() {
        GameState g = m1();
        factory(g, ARSIA, cur(g));
        freighter(g, cur(g), PHOBOS, "b");
        return g;
    }

    /* ------------------------------------------------------------------ data */

    @Test
    void theBoardsEightElevatorsAreInTheRulesData() {
        var all = Elevators.all().stream().filter(e -> e.module() == null).toList(); // the GEO elevator (Modules 1+2) is built by a Bernal, not by an Epic Hazard
        assertEquals(List.of("luna", "mars", "saturn", "uranus", "neptune", "pluto", "charon", "haumea"), all.stream().map(e -> e.id()).toList());
        assertEquals("m1+m2", Elevators.get("geo").module());
        assertEquals("114", Elevators.get("luna").a());
        assertEquals("116", Elevators.get("luna").b());
        assertEquals(List.of("341", "260"), List.of(Elevators.get("mars").a(), Elevators.get("mars").b()));
        assertEquals(List.of("1188", "1187"), List.of(Elevators.get("saturn").a(), Elevators.get("saturn").b()));
        assertEquals(List.of("685", "715"), List.of(Elevators.get("uranus").a(), Elevators.get("uranus").b()));
        assertEquals(List.of("770", "765"), List.of(Elevators.get("neptune").a(), Elevators.get("neptune").b()));
        assertEquals(List.of("801", "793"), List.of(Elevators.get("pluto").a(), Elevators.get("pluto").b()));
        assertEquals(List.of("798", "793"), List.of(Elevators.get("charon").a(), Elevators.get("charon").b()));
        assertEquals(List.of("880", "876"), List.of(Elevators.get("haumea").a(), Elevators.get("haumea").b()));
        assertEquals(List.of("90", "96"), List.of(Elevators.get("geo").a(), Elevators.get("geo").b()), "the GEO elevator (Modules 1+2): Earth (LEO) and GEO");
        for (var e : all) {
            assertNotNull(GameData.get().map.node(e.a()), e.id());
            assertNotNull(GameData.get().map.node(e.b()), e.id());
        }
    }

    /* ------------------------------------------------------------------ building */

    @Test
    void buildWithFinaoNeedsNoRoll() {
        GameState g = mars();
        Player p = cur(g);
        int aquas = p.aquas;
        int rolls = g.rollSeq == null ? 0 : g.rollSeq;
        ViewModel v = ViewModel.of(g);
        assertTrue(v.ops.get("epicHazard").ok(), String.valueOf(v.ops.get("epicHazard").why()));
        assertEquals(List.of("mars"), v.epicOptions.stream().map(o -> o.elevator).toList());
        Elevators.epicHazard(g, "mars", "freighter", true);
        assertTrue(Elevators.built(g, "mars"));
        assertEquals(aquas - Actions.finaoCost(g, p), p.aquas);
        assertEquals(rolls, g.rollSeq == null ? 0 : g.rollSeq, "FINAO: no die");
        assertEquals("epicHazard", g.turn.op, "it is the Turn's Operation");
        assertNotNull(p.stacks.freighter, "the unit is fine");
        assertThrows(RuleError.class, () -> Elevators.epicHazard(g, "mars", "freighter", true), "one Operation per Turn");
    }

    @Test
    void buildWithARolledSuccess() {
        GameState g = mars();
        Player p = cur(g);
        int aquas = p.aquas;
        rig(g, 2);
        Elevators.epicHazard(g, "mars", "freighter", false);
        assertTrue(Elevators.built(g, "mars"));
        assertEquals(aquas, p.aquas);
        assertEquals(1, g.rolls.size());
        assertEquals(2, g.rolls.get(0).value);
        assertEquals(List.of("mars"), g.elevators);
    }

    @Test
    void aOnFailsTheElevatorAndDecommissionsAFreighter() {
        GameState g = mars();
        Player p = cur(g);
        rig(g, 1);
        Elevators.epicHazard(g, "mars", "freighter", false);
        assertFalse(Elevators.built(g, "mars"));
        assertNull(g.elevators);
        assertNull(p.stacks.freighter, "the unpromoted Freighter is decommissioned (1B7b): the big cube returns to the Reserves");
        assertTrue(p.hand.contains(ANY_FREIGHTER));
        assertEquals("epicHazard", g.turn.op, "the Operation is spent");
        assertTrue(logged(g, "Epic Hazard failed"));
    }

    @Test
    void aOnFailsAFactoryCubeAndAMobileFactory() {
        GameState g = m1();
        Player p = cur(g);
        factory(g, PHOBOS, other(g, 1));   // someone's Factory at the industrialized end
        factory(g, ARSIA, p);
        String spec = GameData.get().map.node(ARSIA).spec;
        int count = StateOps.factoryCount(g, spec);
        rig(g, 1);
        Elevators.epicHazard(g, "mars", "factory:" + ARSIA, false);
        assertFalse(g.sites.get(ARSIA).factory, "the Factory cube is discarded like a failed rad check");
        assertEquals(count - 1, StateOps.factoryCount(g, spec));
        assertNotNull(g.sites.get(ARSIA).claim, "the Claim stays");
        assertNull(g.elevators);

        GameState h = m1();
        Player q = cur(h);
        factory(h, ARSIA, other(h, 1));
        String key = entry(h, q, PHOBOS);
        rig(h, 1);
        Elevators.epicHazard(h, "mars", key, false);
        assertNull(q.stacks.mobile, "the Mobile Factory is discarded");
        assertNull(h.elevators);
    }

    @Test
    void aPromotedFreighterThatFailsAsksForTheDecision() {
        GameState g = mars();
        Player p = cur(g);
        p.stacks.freighter.cards.get(0).side = "p";
        entry(g, p, LEO);
        rig(g, 1);
        Elevators.epicHazard(g, "mars", "freighter", false);
        assertNull(p.stacks.freighter);
        assertEquals("freighterDecom", g.pending.type, "1B7a as for any decommission of the promoted Freighter");
    }

    @Test
    void luckySixFiveFourThreeTwoAllBuild() {
        for (int d = 2; d <= 6; d++) {
            GameState g = mars();
            rig(g, d);
            Elevators.epicHazard(g, "mars", "freighter", false);
            assertTrue(Elevators.built(g, "mars"), "roll " + d);
        }
    }

    /* ------------------------------------------------------------------ requirements */

    @Test
    void anElevatorNeedsAFactoryAtOneEndAndYourCubeAtTheOther() {
        // No Factory at either end.
        GameState g = m1();
        freighter(g, cur(g), PHOBOS, "b");
        assertTrue(Elevators.options(g).isEmpty());
        RuleError e = assertThrows(RuleError.class, () -> Elevators.epicHazard(g, "mars", "freighter", true));
        assertTrue(e.getMessage().contains("industrialized"), e.getMessage());
        // A Factory at one end but no cube of yours at the other.
        GameState h = m1();
        factory(h, ARSIA, cur(h));
        assertTrue(Elevators.options(h).isEmpty(), "your own Factory alone is not enough: the other end is not industrialized");
        assertThrows(RuleError.class, () -> Elevators.epicHazard(h, "mars", "factory:" + ARSIA, true));
        GameState i = m1();
        factory(i, ARSIA, other(i, 1));
        RuleError e2 = assertThrows(RuleError.class, () -> Elevators.epicHazard(i, "mars", "freighter", true));
        assertTrue(e2.getMessage().contains("no cube"), e2.getMessage());
        // The cube is at the industrialized end itself: not the other end.
        GameState j = m1();
        factory(j, ARSIA, other(j, 1));
        freighter(j, cur(j), ARSIA, "b");
        assertTrue(Elevators.options(j).isEmpty());
        // A cube of another player does not count.
        GameState k = m1();
        factory(k, ARSIA, cur(k));
        freighter(k, other(k, 1), PHOBOS, "b");
        assertTrue(Elevators.options(k).isEmpty());
    }

    @Test
    void notAnElevatorPairAndAlreadyBuiltAreRefused() {
        GameState g = mars();
        assertThrows(RuleError.class, () -> Elevators.epicHazard(g, "geo", "freighter", true));
        assertThrows(RuleError.class, () -> Elevators.epicHazard(g, "moon", "freighter", true));
        assertThrows(RuleError.class, () -> Elevators.epicHazard(g, "luna", "freighter", true), "the Freighter is not at either end of the Luna elevator");
        assertThrows(RuleError.class, () -> Elevators.epicHazard(g, "mars", "factory:nowhere", true));
        assertEquals("epicHazard".equals(g.turn.op) ? 1 : 0, 0, "nothing was spent");
        Elevators.epicHazard(g, "mars", "freighter", true);
        g.turn.op = null;
        RuleError e = assertThrows(RuleError.class, () -> Elevators.epicHazard(g, "mars", "freighter", true));
        assertTrue(e.getMessage().contains("already built"), e.getMessage());
    }

    @Test
    void finaoNeedsTheAquas() {
        GameState g = mars();
        cur(g).aquas = 3;
        assertThrows(RuleError.class, () -> Elevators.epicHazard(g, "mars", "freighter", true));
        assertNull(g.turn.op);
    }

    @Test
    void aLagrangeEndWorksAndNeedsNoClaim() {
        GameState g = m1();
        Player p = cur(g);
        factory(g, ARISTARCHUS, p);
        String key = entry(g, p, L1);
        Elevators.epicHazard(g, "luna", key, true);
        assertTrue(Elevators.built(g, "luna"));
        assertNull(g.sites.get(L1), "a Lagrange Space has no Claim");
        // A colonized Factory cube cannot be the unit (it could not be discarded).
        GameState h = m1();
        factory(h, ARSIA, cur(h)).colony = true;
        factory(h, PHOBOS, other(h, 1));
        assertTrue(Elevators.options(h).isEmpty());
    }

    /* ------------------------------------------------------------------ Claims */

    @Test
    void buildingClaimsAnUnclaimedEndAlsoABustedOne() {
        GameState g = mars();
        Player p = cur(g);
        assertNull(StateOps.site(g, PHOBOS).claim);
        Elevators.epicHazard(g, "mars", "freighter", true);
        assertEquals(p.idx, g.sites.get(PHOBOS).claim.intValue());
        assertFalse(g.sites.get(PHOBOS).factory);
        assertTrue(logged(g, "claims"));

        GameState h = mars();
        Site ph = StateOps.site(h, PHOBOS);
        ph.busted = true;
        Elevators.epicHazard(h, "mars", "freighter", true);
        assertEquals(cur(h).idx, ph.claim.intValue());
        assertFalse(ph.busted, "the red disk is replaced by the builder's Claim");

        GameState i = mars();
        Site foreign = StateOps.site(i, PHOBOS);
        foreign.claim = other(i, 1).idx;
        Elevators.epicHazard(i, "mars", "freighter", true);
        assertEquals(other(i, 1).idx, foreign.claim.intValue(), "a foreign Claim stays");
    }

    /* ------------------------------------------------------------------ benefits */

    private static GameState built() {
        GameState g = m1();
        factory(g, ARSIA, cur(g));
        g.elevators = new java.util.ArrayList<>(List.of("mars"));
        return g;
    }

    @Test
    void aFactoryOwnerCrossesTheElevatorWithCardsAndFts() {
        GameState g = built();
        Player p = cur(g);
        Stack out = Stack.at(ARSIA);
        out.cards.add(inst(g, WEAK, "w"));
        out.fts = 3;
        p.stacks.out1 = out;
        // Into a new stack at the far end.
        Actions.transfer(g, "out1", "out2", List.of(0), 2, 0, "mars", null);
        assertEquals(PHOBOS, p.stacks.out2.node);
        assertEquals(1, p.stacks.out2.cards.size());
        assertEquals(2, p.stacks.out2.fts.intValue());
        assertEquals(ARSIA, p.stacks.out1.node);
        assertEquals(1, p.stacks.out1.fts.intValue());
        // And back, in the other direction, without any move being used.
        Actions.transfer(g, "out2", "out1", List.of(), 1, 0, "mars", null);
        assertEquals(2, p.stacks.out1.fts.intValue());
        assertFalse(g.turn.moved);
        // Not over a Space that is not an end, nor without an elevator.
        assertThrows(RuleError.class, () -> Actions.transfer(g, "out1", "out2", List.of(), 1, 0, "luna", null));
    }

    @Test
    void anotherPlayerNeedsAFactoryOwnersPermission() {
        GameState g = built();
        Player owner = cur(g);
        Player c = other(g, 1);
        g.current = c.idx;
        Stack out = Stack.at(PHOBOS);
        out.cards.add(inst(g, WEAK, "w"));
        c.stacks.out1 = out;
        RuleError e = assertThrows(RuleError.class, () -> Actions.transfer(g, "out1", "out2", List.of(0), 0, 0, "mars", null));
        assertTrue(e.getMessage().contains("permission"), e.getMessage());
        // A player with no Factory there cannot give it either.
        Player d = other(g, 1) == c ? other(g, 2) : other(g, 1);
        assertThrows(RuleError.class, () -> Actions.transfer(g, "out1", "out2", List.of(0), 0, 0, "mars", d.idx));
        assertThrows(RuleError.class, () -> Actions.transfer(g, "out1", "out2", List.of(0), 0, 0, "mars", c.idx));
        Actions.transfer(g, "out1", "out2", List.of(0), 0, 0, "mars", owner.idx);
        assertEquals(ARSIA, c.stacks.out2.node);
        assertTrue(logged(g, "permits"));
    }

    @Test
    void aMobileFactoryCrossesToo() {
        GameState g = built();
        Player p = cur(g);
        String key = entry(g, p, PHOBOS);
        Elevators.moveCube(g, "mars", key, null);
        assertEquals(ARSIA, p.stacks.get(key).node, "on an industrialized Space it just stands next to the Factory");
        Player c = other(g, 1);
        g.current = c.idx;
        String ck = entry(g, c, ARSIA);
        assertThrows(RuleError.class, () -> Elevators.moveCube(g, "mars", ck, null));
        Elevators.moveCube(g, "mars", ck, p.idx);
        assertEquals(PHOBOS, c.stacks.get(ck).node);
        // Set down on a free own Claim at the far end, it is a Factory (1B6c).
        GameState h = built();
        Player q = cur(h);
        Site free = StateOps.site(h, PHOBOS);
        free.claim = q.idx;
        String k2 = entry(h, q, ARSIA);
        Elevators.moveCube(h, "mars", k2, null);
        assertTrue(free.factory);
        assertNull(q.stacks.mobile);
    }

    @Test
    void aViewShowsTheElevatorsAndWhoMayUseThem() {
        GameState g = built();
        ViewModel v = ViewModel.of(g);
        assertEquals(1, v.elevators.size());
        assertEquals("mars", v.elevators.get(0).id);
        assertTrue(v.elevators.get(0).mine);
        assertEquals(List.of(cur(g).idx), v.elevators.get(0).holders);
        assertTrue(v.free.get("elevatorTransfer").ok());
        g.current = other(g, 1).idx;
        assertFalse(ViewModel.of(g).elevators.get(0).mine);
    }

    /* ------------------------------------------------------------------ destruction and scoring */

    @Test
    void anElevatorWithNoIndustrializedEndIsDestroyedAtTheEndOfTheTurn() {
        GameState g = built();
        Player p = cur(g);
        Events.endTurn(g);
        assertEquals(List.of("mars"), g.elevators, "an end is industrialized");
        g.current = p.idx;
        g.sites.get(ARSIA).factory = false;
        Events.endTurn(g);
        assertNull(g.elevators);
        assertTrue(logged(g, "destroyed"));
        // Either end is enough: a Factory at the other one keeps it.
        GameState h = built();
        h.sites.get(ARSIA).factory = false;
        factory(h, PHOBOS, other(h, 1));
        Events.endTurn(h);
        assertEquals(List.of("mars"), h.elevators);
    }

    @Test
    void aConnectedFactorysStockPriceCountsDoubleWhoeverBuiltIt() {
        GameState g = m1();
        Player a = cur(g), b = other(g, 1);
        factory(g, ARSIA, a);
        factory(g, "333", a); // an unconnected V Factory of a's own
        factory(g, PHOBOS, b);
        Score plain = Events.score(g, a.idx);
        Score plainB = Events.score(g, b.idx);
        assertNull(plain.elevator);
        g.elevators = new java.util.ArrayList<>(List.of("mars"));
        Score s = Events.score(g, a.idx);
        int price = StateOps.stockPrice(g, GameData.get().map.node(ARSIA).spec);
        assertEquals(plain.stock + price, s.stock, "Arsia counts double");
        assertEquals(price, s.elevator.intValue());
        assertEquals(plain.total + price, s.total);
        Score sb = Events.score(g, b.idx);
        assertEquals(plainB.stock + StateOps.stockPrice(g, GameData.get().map.node(PHOBOS).spec), sb.stock, "Bo's Factory too: whoever built it");
        assertEquals(s.total, Events.score(g, a.idx).total);
    }

    /* ------------------------------------------------------------------ core game, API */

    @Test
    void aCoreGameIsUntouched() {
        GameState g = StateOps.newGame(5, 4, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)));
        factory(g, ARSIA, cur(g));
        factory(g, PHOBOS, cur(g));
        assertTrue(Elevators.options(g).isEmpty());
        assertThrows(RuleError.class, () -> Elevators.epicHazard(g, "mars", "factory:" + ARSIA, true));
        assertNull(g.elevators);
        assertNull(Events.score(g, 0).elevator);
        ViewModel v = ViewModel.of(g);
        assertNull(v.epicOptions);
        assertNull(v.elevators);
        assertFalse(v.ops.containsKey("epicHazard"));
        assertFalse(v.free.containsKey("elevatorTransfer"));
        assertNull(Json.read(Json.write(g), GameState.class).elevators);
    }

    @Test
    void theRpcBuildsAndCrosses() {
        GameState g = mars();
        List<?> opts = (List<?>) Rpc.call(g, "ops.epicOptions", JsonParser.parseString("[]").getAsJsonArray());
        assertEquals(1, opts.size());
        Rpc.call(g, "ops.epicHazard", JsonParser.parseString("[\"mars\", \"freighter\", true]").getAsJsonArray());
        assertEquals(List.of("mars"), g.elevators);
        GameState back = Json.read(Json.write(g), GameState.class);
        assertEquals(List.of("mars"), back.elevators);
        Player p = cur(g);
        Stack out = Stack.at(PHOBOS);
        out.fts = 2;
        p.stacks.out1 = out;
        Rpc.call(g, "actions.elevatorTransfer", JsonParser.parseString("[\"out1\", \"out2\", [], 1, 0, \"mars\", null]").getAsJsonArray());
        assertEquals(ARSIA, p.stacks.out2.node);
        String key = entry(g, p, ARSIA);
        Rpc.call(g, "actions.elevatorCube", JsonParser.parseString("[\"mars\", \"" + key + "\", null]").getAsJsonArray());
        // Phobos was claimed by the builder and is free: the Mobile Factory sent there is its Factory (1B6c).
        assertNull(p.stacks.get(key));
        assertTrue(g.sites.get(PHOBOS).factory);
    }
}
