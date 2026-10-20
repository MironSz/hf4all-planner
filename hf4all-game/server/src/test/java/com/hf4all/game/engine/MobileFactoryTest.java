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

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Mobile Factories (Module 1, 1B6): a promoted Freighter turns the player's cubes into Spacecraft that move like it;
 * establishing / abandoning a Factory, landing and liftoff with themselves as the Factory, belts and flares, cargo;
 * the promoted Freighter's decommission (1B7a), the big cube swap (1B8) and the scoring (1E2).
 */
class MobileFactoryTest {

    private static final String LEO = "90";
    private static final String LEO_BURN = "91";
    private static final String VAN_ALLEN = "92";
    private static final String OPEN_SPACE = "18";     // an Earth-zone Hohmann, unshielded against flares
    private static final String CERES_L = "354";       // Lagrange Space next to Ceres, Minerva, Aegis, Miahelena and Gefion
    private static final String AEGIS = "350";         // size 1
    private static final String GEFION = "352";        // size 2
    private static final String MINERVA = "349";       // size 3
    private static final String CERES = "353";         // size 6 (half lander burn above)

    private static final String ZPINCH = "M1F167";     // Purple: Mass 2, rad 6, Load-limit 6, 2 Bonus Pivots
    private static final String FRAGMENT = "M1F168";   // Purple: rad 9
    private static final String WEAK = "CF068";        // a core card (side w)

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState m1() {
        GameState g = StateOps.newGame(11, 4, List.of(
                new StateOps.PlayerConfig("A", "CW", 0),
                new StateOps.PlayerConfig("B", "CY", 0),
                new StateOps.PlayerConfig("C", "CP", 0)), List.of("m1"));
        season(g, false);
        return g;
    }

    /** The calendar in a red season (its Belt Roll penalty) or in a season that is not red. */
    private static void season(GameState g, boolean red) {
        for (int i = 0; i < GameData.get().rules.cycle.size(); i++) {
            if (GameData.get().rules.seasonAt(i).equals("red") == red) { g.cyclePos = i; return; }
        }
        throw new IllegalStateException("no such season");
    }

    private static Player cur(GameState g) { return g.players.get(g.current); }

    private static Player other(GameState g) { return g.players.get((g.current + 1) % g.players.size()); }

    private static CardInst inst(GameState g, String id, String side) { return CardInst.patent(id, side, Operations.newUid(g)); }

    /** The current player's Freighter Stack at {@code node}: the ZPINCH card (Purple-Side when {@code promoted}). */
    private static Stack freighter(GameState g, String node, boolean promoted, CardInst... cargo) {
        Stack s = Stack.at(node);
        s.cards.add(inst(g, ZPINCH, promoted ? "p" : "b"));
        s.cards.addAll(List.of(cargo));
        cur(g).stacks.freighter = s;
        return s;
    }

    private static Site claim(GameState g, String node, Player owner, boolean factory) {
        Site s = StateOps.site(g, node);
        s.claim = owner.idx;
        s.factory = factory;
        return s;
    }

    /** A Mobile Factory off a Claim at {@code node}: its key. */
    private static String entry(GameState g, Player p, String node) {
        Mobile e = Mobile.at(MobileFactory.ENTRY + Operations.newUid(g), node);
        p.stacks.set(e.id, e);
        return e.id;
    }

    private static Movement.StepChoices finao() {
        Movement.StepChoices c = new Movement.StepChoices();
        c.finao = true;
        return c;
    }

    private static Movement.MoveOption option(GameState g, String to) {
        return Movement.options(g).stream().filter(o -> o.to.equals(to)).findFirst().orElseThrow(() -> new AssertionError("no option to " + to));
    }

    private static boolean logged(GameState g, String text) { return g.log.stream().anyMatch(l -> l.text.contains(text)); }

    private static String spec(String node) { return GameData.get().map.node(node).spec; }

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

    /* ------------------------------------------------------------------ promotion makes the cubes mobile */

    @Test
    void promotionMakesTheCubesMobileAndNotBefore() {
        GameState g = m1();
        Player p = cur(g);
        claim(g, MINERVA, p, true);
        Stack fs = freighter(g, LEO, false);
        assertTrue(MobileFactory.cubes(g, p).isEmpty(), "an unpromoted Freighter changes nothing");
        Movement.Plan before = Movement.freighterPlan(g, null, "mfc:" + MINERVA);
        assertFalse(before.ok);
        assertThrows(RuleError.class, () -> Movement.startMobile(g, "mfc:" + MINERVA, null));
        fs.cards.get(0).side = "p";
        List<MobileFactory.Cube> cubes = MobileFactory.cubes(g, p);
        assertEquals(1, cubes.size());
        assertEquals("mfc:" + MINERVA, cubes.get(0).key);
        assertTrue(cubes.get(0).onClaim && cubes.get(0).ok);
        Movement.Plan pl = Movement.freighterPlan(g, null, "mfc:" + MINERVA);
        assertTrue(pl.ok, pl.reason);
        assertEquals(1, pl.net, "net thrust 1 like the Freighter");
        assertEquals(2, pl.pivots, "the promoted card's Bonus Pivots");
        assertEquals("mfc:" + MINERVA, pl.craft);
        assertEquals(1, Movement.freighterPlan(g, null, "mfc:" + MINERVA).burnLimit);
        Movement.PlanOpts push = new Movement.PlanOpts();
        push.push = true;
        assertEquals(2, Movement.freighterPlan(g, push, "mfc:" + MINERVA).net, "a Powersat push");
    }

    @Test
    void anotherPlayersCubesStayPut() {
        GameState g = m1();
        Player p = cur(g);
        claim(g, MINERVA, other(g), true);
        freighter(g, LEO, true);
        assertTrue(MobileFactory.cubes(g, p).isEmpty());
        assertFalse(Movement.freighterPlan(g, null, "mfc:" + MINERVA).ok);
    }

    /* ------------------------------------------------------------------ lifting off abandons, landing establishes */

    @Test
    void liftingOffAbandonsTheFactoryAndTheLastOneOfATypeSetsThePriceTo10() {
        GameState g = m1();
        Player p = cur(g);
        claim(g, MINERVA, p, true);
        freighter(g, LEO, true);
        String spec = spec(MINERVA);
        assertEquals(8, StateOps.stockPrice(g, spec), "one Factory of the type");
        Movement.startMobile(g, "mfc:" + MINERVA, null);
        assertTrue(g.move.craft.startsWith("mf:"), "the cube is an entry while it moves");
        assertTrue(g.sites.get(MINERVA).factory, "the Factory is abandoned by the first step, not by the start");
        Movement.MoveOption o = option(g, CERES_L);
        assertTrue(o.legal, o.reason);
        assertTrue(o.flags.stream().anyMatch(f -> f.contains("Factory-assisted liftoff")), o.flags.toString());
        Movement.step(g, CERES_L, finao());
        assertFalse(g.sites.get(MINERVA).factory, "moving off its Claim abandons the Factory");
        assertEquals(10, StateOps.stockPrice(g, spec), "the last Factory of the type is gone: price 10");
        assertEquals(1, p.stacks.mobile.size());
        assertEquals(CERES_L, p.stacks.mobile.get(0).node);
        assertTrue(logged(g, "abandons the Factory"));
        Movement.end(g);
        assertNull(g.move);
        assertTrue(StateOps.hasMoved(g, p.stacks.mobile.get(0).id));
        assertEquals(1, g.sites.get(MINERVA).claim == null ? 0 : 1, "the Claim stays");
    }

    @Test
    void landingOnYourOwnUnindustrializedClaimEstablishesAFactory() {
        GameState g = m1();
        Player p = cur(g);
        Site s = claim(g, GEFION, p, false);
        freighter(g, LEO, true);
        String key = entry(g, p, CERES_L);
        String spec = spec(GEFION);
        assertEquals(10, StateOps.stockPrice(g, spec));
        Movement.startMobile(g, key, null);
        Movement.MoveOption o = option(g, GEFION);
        assertTrue(o.legal, o.reason);
        assertTrue(o.flags.stream().anyMatch(f -> f.contains("Self-assisted landing")), o.flags.toString());
        Movement.step(g, GEFION, finao());
        assertNull(g.move, "a landing ends the move");
        assertTrue(s.factory, "the cube on top of its own Claim is a Factory");
        assertNull(s.big);
        assertNull(p.stacks.mobile, "no longer an entry");
        assertEquals(8, StateOps.stockPrice(g, spec), "the Exploitation Track went up");
        assertTrue(StateOps.hasMoved(g, "mfc:" + GEFION), "and it cannot move again this Turn (H1b)");
        assertThrows(RuleError.class, () -> Movement.startMobile(g, "mfc:" + GEFION, null));
    }

    @Test
    void landingOnAnOpponentsClaimOrAnIndustrializedOneCreatesNoFactory() {
        GameState g = m1();
        Player p = cur(g);
        Site foreign = claim(g, GEFION, other(g), false);
        Site mine = claim(g, AEGIS, p, true);
        freighter(g, LEO, true);
        String a = entry(g, p, CERES_L);
        // An opponent's Claim with no Factory: the cube is its own Factory, no permission needed (1B6b).
        Movement.startMobile(g, a, null);
        Movement.MoveOption o = option(g, GEFION);
        assertTrue(o.legal, o.reason);
        assertNull(o.factoryOwner, "no permission: it uses itself");
        Movement.step(g, GEFION, finao());
        assertFalse(foreign.factory, "not the owner's Claim: no Factory");
        assertEquals(1, p.stacks.mobile.size(), "the cube sits next to the disk");
        assertEquals(GEFION, p.stacks.mobile.get(0).node);
        // Your own industrialized Claim: the cube lands next to the disk (the Site's Factory assists).
        String b = entry(g, p, CERES_L);
        Movement.startMobile(g, b, null);
        assertTrue(option(g, AEGIS).legal);
        Movement.step(g, AEGIS, finao());
        assertTrue(mine.factory);
        assertEquals(2, p.stacks.mobile.size(), "it is not part of the Claim");
        assertEquals(1, StateOps.counts(g, p.idx).factories());
    }

    @Test
    void aMobileFactoryLiftsOffAnAtmosphericClaimWithTheAcetyleneRocketplane() {
        // Mars: Arsia Mons caves, Atmospheric, Size 10, behind lander burns. Its Claim has no Factory: the cube is its own (1B6b),
        // and pays water FTs stored at the Site - 2 x the promoted card's Mass (2) = 4 (H6c).
        String arsia = "341", lander = "339";
        GameState g = m1();
        Player p = cur(g);
        claim(g, arsia, p, false);
        freighter(g, LEO, true);
        Stack out = Stack.at(arsia);
        out.fts = 9;
        p.stacks.out1 = out;
        String key = entry(g, p, arsia);
        Movement.PlanOpts push = new Movement.PlanOpts();
        push.push = true;
        Movement.startMobile(g, key, push);
        assertEquals(2, g.move.net, "net thrust 1, pushed 2");
        assertEquals(4, Movement.rocketplaneCost(p, g.move));
        Movement.MoveOption o = option(g, lander);
        assertTrue(o.legal, o.reason);
        assertEquals(Integer.valueOf(4), o.rocketplane);
        assertTrue(o.flags.stream().anyMatch(f -> f.contains("Acetylene rocketplane liftoff")), o.flags.toString());
        assertNull(o.factoryOwner, "its own Factory: no permission");
        rig(g, 4);
        Movement.step(g, lander, null);
        assertEquals(5, p.stacks.out1.ftsOr0(), "the Outpost paid 4 of its 9 FTs");
        assertEquals(lander, p.stacks.get(key).node);
        assertTrue(logged(g, "acetylene rocketplane"));

        // Too few FTs at the Site: refused, with the price in the reason.
        GameState h = m1();
        Player q = cur(h);
        claim(h, arsia, q, false);
        freighter(h, LEO, true);
        Stack poor = Stack.at(arsia);
        poor.fts = 3;
        q.stacks.out1 = poor;
        String k2 = entry(h, q, arsia);
        Movement.startMobile(h, k2, push);
        Movement.MoveOption no = option(h, lander);
        assertFalse(no.legal);
        assertTrue(no.reason.contains("needs 4 FTs"), no.reason);

        // And with no Claim at all the cube has nothing to assist it.
        GameState i = m1();
        Player r = cur(i);
        freighter(i, LEO, true);
        Stack out3 = Stack.at(arsia);
        out3.fts = 9;
        r.stacks.out1 = out3;
        String k3 = entry(i, r, arsia);
        Movement.startMobile(i, k3, push);
        assertFalse(option(i, lander).legal);
    }

    @Test
    void aMobileFactoryCannotLandOnASizeSixPlusClaimByItself() {
        // Every route into a Size 6+ Site from a Space that is no lander burn: the self-assist stops at Size 5 (1B6b),
        // so the cube lands there only with an aerobrake (H6b), never by factory-assist.
        var map = GameData.get().map;
        int tried = 0;
        for (var x : map.nodes().values()) {
            if (x.isSite() || x.land != 0 || x.t.equals("burn")) continue;
            for (var r : map.routes(x.id)) {
                var b = map.node(r.to);
                if (b == null || !b.isSite() || b.size < 6 || tried >= 20) continue;
                GameState g = m1();
                Player p = cur(g);
                claim(g, b.id, p, false);
                freighter(g, LEO, true);
                String key = entry(g, p, x.id);
                Movement.startMobile(g, key, null);
                Movement.MoveOption o = Movement.options(g).stream().filter(y -> y.to.equals(b.id)).findFirst().orElse(null);
                if (o == null) continue;
                tried++;
                assertTrue(!o.legal || Boolean.TRUE.equals(o.aerobrake), x.id + " -> " + b.id + " " + o.flags);
                if (!o.legal) assertNotEquals(Boolean.TRUE, o.factoryLanding, x.id + " -> " + b.id);
            }
        }
        assertTrue(tried >= 5, "tried " + tried + " routes");
    }

    @Test
    void aSiteBiggerThanFiveNeedsMoreThanItself() {
        GameState g = m1();
        Player p = cur(g);
        claim(g, CERES, p, false);
        freighter(g, LEO, true);
        String key = entry(g, p, CERES);
        Movement.startMobile(g, key, null);
        // Size 6 is behind a lander burn: no self-assisted liftoff (1B6b).
        assertTrue(Movement.options(g).stream().noneMatch(x -> x.legal), "no self-assisted liftoff");
        Movement.cancel(g);
    }

    @Test
    void aColonyMakesTheCubePermanent() {
        GameState g = m1();
        Player p = cur(g);
        Site s = claim(g, MINERVA, p, true);
        s.colony = true;
        freighter(g, LEO, true);
        MobileFactory.Cube c = MobileFactory.find(g, p, "mfc:" + MINERVA);
        assertNotNull(c);
        assertFalse(c.ok);
        assertTrue(c.colony);
        assertFalse(Movement.freighterPlan(g, null, "mfc:" + MINERVA).ok);
        assertThrows(RuleError.class, () -> Movement.startMobile(g, "mfc:" + MINERVA, null));
        assertThrows(RuleError.class, () -> Actions.discardFactory(g, MINERVA));
        // A cube next to the Colony (not under the dome) moves freely.
        String free = entry(g, p, MINERVA);
        assertTrue(Movement.freighterPlan(g, null, free).ok);
        Movement.startMobile(g, free, null);
        assertTrue(option(g, CERES_L).legal);
    }

    @Test
    void theBigCubeLiftingOffItsClaimAbandonsAndLandingEstablishesToo() {
        GameState g = m1();
        Player p = cur(g);
        Site s = claim(g, AEGIS, p, true);
        s.big = Boolean.TRUE;
        freighter(g, AEGIS, true);
        assertTrue(MobileFactory.bigIsFactory(g, p));
        Movement.startFreighter(g, null);
        Movement.step(g, CERES_L, finao());
        assertFalse(s.factory, "the big cube leaving its Claim abandons the Factory");
        assertNull(s.big);
        Movement.end(g);
        assertFalse(MobileFactory.bigIsFactory(g, p));
        // Back on the next Turn: landing on the free own Claim makes the big cube the Factory.
        g.turn = com.hf4all.game.model.Turn.fresh();
        Movement.startFreighter(g, null);
        Movement.step(g, AEGIS, null);
        assertTrue(s.factory);
        assertEquals(Boolean.TRUE, s.big);
        assertTrue(MobileFactory.bigIsFactory(g, p));
    }

    /* ------------------------------------------------------------------ H1b */

    @Test
    void eachCubeMovesOncePerTurnInAnyOrder() {
        GameState g = m1();
        Player p = cur(g);
        claim(g, MINERVA, p, true);
        freighter(g, LEO, true);
        String a = entry(g, p, CERES_L);
        String b = entry(g, p, OPEN_SPACE);
        Movement.startMobile(g, "mfc:" + MINERVA, null);
        Movement.step(g, CERES_L, finao());
        Movement.end(g);
        // The cube that just moved has moved; the others have not.
        String moved = p.stacks.mobile.stream().filter(e -> StateOps.hasMoved(g, e.id)).findFirst().orElseThrow().id;
        assertFalse(Movement.freighterPlan(g, null, moved).ok);
        assertThrows(RuleError.class, () -> Movement.startMobile(g, moved, null));
        assertTrue(Movement.freighterPlan(g, null, a).ok);
        assertTrue(Movement.freighterPlan(g, null, b).ok);
        Movement.startMobile(g, b, null);
        Movement.cancel(g);
        Movement.startMobile(g, a, null);
        Movement.end(g);
        assertFalse(Movement.freighterPlan(g, null, a).ok);
        assertTrue(Movement.freighterPlan(g, null, b).ok, "the order does not matter");
        // Cubes also move independently of the Freighter Stack and the Rocket.
        assertTrue(Movement.freighterPlan(g, null).ok);
    }

    @Test
    void cancellingOrEndingWithoutAStepKeepsTheFactoryOnItsClaim() {
        GameState g = m1();
        Player p = cur(g);
        claim(g, MINERVA, p, true);
        freighter(g, LEO, true);
        Movement.startMobile(g, "mfc:" + MINERVA, null);
        assertEquals(1, p.stacks.mobile.size());
        Movement.cancel(g);
        assertNull(p.stacks.mobile);
        assertTrue(g.sites.get(MINERVA).factory);
        assertFalse(StateOps.hasMoved(g, "mfc:" + MINERVA));
        Movement.startMobile(g, "mfc:" + MINERVA, null);
        Movement.end(g);
        assertNull(p.stacks.mobile);
        assertTrue(g.sites.get(MINERVA).factory);
        assertTrue(StateOps.hasMoved(g, "mfc:" + MINERVA));
    }

    /* ------------------------------------------------------------------ belts, flares, pad explosions */

    @Test
    void aSmallCubeThatFailsABeltRollIsDiscarded() {
        GameState g = m1();
        season(g, true); // red: +2 on the Belt Roll
        Player p = cur(g);
        freighter(g, LEO, true);
        String key = entry(g, p, LEO_BURN);
        Movement.startMobile(g, key, null);
        rig(g, 6);
        Movement.step(g, VAN_ALLEN, null);
        assertNull(p.stacks.mobile, "severity 7 against rad-hardness 6: the cube is discarded");
        assertNull(g.move);
        assertTrue(logged(g, "radiation belt"));
        assertTrue(StateOps.hasMoved(g, key));
        assertNotNull(p.stacks.freighter, "the Freighter itself is fine");
    }

    @Test
    void aSmallCubeThatPassesABeltRollSurvives() {
        GameState g = m1();
        Player p = cur(g);
        freighter(g, LEO, true);
        String key = entry(g, p, LEO_BURN);
        Movement.startMobile(g, key, null);
        rig(g, 6);
        Movement.step(g, VAN_ALLEN, null);
        assertEquals(1, p.stacks.mobile.size(), "severity 5 against rad-hardness 6");
    }

    @Test
    void flaresHitCubesInTheOpenButNotOnSitesOrInLeo() {
        GameState g = m1();
        Player p = cur(g);
        freighter(g, LEO, true);
        entry(g, p, OPEN_SPACE);
        entry(g, p, GEFION);
        entry(g, p, LEO);
        List<String> hits = new ArrayList<>();
        MobileFactory.flare(g, p, 9, hits);
        assertEquals(2, p.stacks.mobile.size());
        assertEquals(List.of(p.name + ": Mobile Factory"), hits);
        assertTrue(p.stacks.mobile.stream().noneMatch(e -> e.node.equals(OPEN_SPACE)));
        // The Freighter card's own immunity is theirs too.
        GameState h = m1();
        Player q = cur(h);
        Stack f = freighter(h, LEO, true);
        f.cards.set(0, inst(h, FRAGMENT, "p")); // rad 9: survives severity 9
        entry(h, q, OPEN_SPACE);
        MobileFactory.flare(h, q, 9, new ArrayList<>());
        assertEquals(1, q.stacks.mobile.size());
    }

    @Test
    void mobileFactoriesAreImmuneToPadExplosions() {
        GameState g = m1();
        Player p = cur(g);
        freighter(g, LEO, true);
        entry(g, p, LEO);
        p.stacks.leo.cards.add(inst(g, WEAK, "w"));
        assertEquals(List.of("leo:" + (p.stacks.leo.cards.size() - 1)), Events.padCandidates(g, p.idx), "only the card is a target");
        assertEquals(1, p.stacks.mobile.size());
    }

    /* ------------------------------------------------------------------ cargo */

    @Test
    void aMobileFactoryAsCargoCountsWithTheFreighterCardsMassInTheLoadLimit() {
        GameState g = m1();
        Player p = cur(g);
        Stack fs = freighter(g, CERES_L, true);
        assertEquals(2, MobileFactory.cubeMass(p));
        assertEquals(6, FreighterStack.loadLimit(fs.cards));
        List<String> keys = new ArrayList<>();
        for (int i = 0; i < 4; i++) keys.add(entry(g, p, CERES_L));
        MobileFactory.load(g, keys.get(0), "freighter");
        MobileFactory.load(g, keys.get(1), "freighter");
        MobileFactory.load(g, keys.get(2), "freighter");
        assertEquals(3, fs.cubesOr0());
        assertEquals(6, FreighterStack.load(fs));
        RuleError e = assertThrows(RuleError.class, () -> MobileFactory.load(g, keys.get(3), "freighter"));
        assertTrue(e.getMessage().contains("Load limit"), e.getMessage());
        assertEquals(1, p.stacks.mobile.size());
        assertEquals(2 + 6, FreighterStack.mass(fs), "the stack's Mass: the Freighter card and its cubes");
        // Not Colocated: refused. Unloading sets one down again.
        String far = entry(g, p, OPEN_SPACE);
        assertThrows(RuleError.class, () -> MobileFactory.load(g, far, "freighter"));
        MobileFactory.unload(g, "freighter");
        assertEquals(2, fs.cubesOr0());
        assertEquals(3, p.stacks.mobile.size());
        // A cube that is a Claim's Factory can be loaded too (the Factory is abandoned).
        Player q = p;
        claim(g, MINERVA, q, true);
        Stack out = Stack.at(MINERVA);
        out.cards.add(inst(g, WEAK, "w"));
        q.stacks.out1 = out;
        MobileFactory.load(g, "mfc:" + MINERVA, "out1");
        assertFalse(g.sites.get(MINERVA).factory);
        assertEquals(1, out.cubesOr0());
        assertEquals(Cards.massOf(out.cards.get(0)) + 2, StateOps.cargoMass(q, "out1"), "a cube weighs 2 in any stack");
        // A stack of cubes only is still a stack.
        out.cards.clear();
        StateOps.cleanupStacks(g, q);
        assertNotNull(q.stacks.out1);
    }

    @Test
    void aCubeUnloadedOntoAFreeOwnClaimEstablishesAFactory() {
        GameState g = m1();
        Player p = cur(g);
        Site s = claim(g, GEFION, p, false);
        Stack fs = freighter(g, GEFION, true);
        String k = entry(g, p, GEFION); // cannot really exist (it would be a Factory): set up as a carried cube instead
        p.stacks.set(k, null);
        fs.setCubes(1);
        MobileFactory.unload(g, "freighter");
        assertTrue(s.factory);
        assertNull(p.stacks.mobile);
        assertNull(fs.cubes);
    }

    @Test
    void cubesCarriedByASpacecraftThatMovedAreNotFreshWhenSetDown() {
        GameState g = m1();
        Player p = cur(g);
        Stack fs = freighter(g, CERES_L, true);
        fs.setCubes(1);
        StateOps.markMoved(g, "freighter");
        MobileFactory.unload(g, "freighter");
        assertTrue(StateOps.hasMoved(g, p.stacks.mobile.get(0).id), "it moved aboard (H1b)");
        // And a cube that moved cannot hop aboard another Spacecraft.
        g.turn = com.hf4all.game.model.Turn.fresh();
        String k = entry(g, p, CERES_L);
        StateOps.markMoved(g, k);
        assertThrows(RuleError.class, () -> MobileFactory.load(g, k, "freighter"));
    }

    /* ------------------------------------------------------------------ 1B7a */

    private static GameState decomGame(boolean withEntry) {
        GameState g = m1();
        Player p = cur(g);
        claim(g, MINERVA, p, true);
        freighter(g, AEGIS, true, inst(g, WEAK, "w"));
        if (withEntry) entry(g, p, CERES_L);
        return g;
    }

    @Test
    void theBigCubeReplacesAFactoryCubeAndThePromotedCardStays() {
        GameState g = decomGame(true);
        Player p = cur(g);
        String spec = spec(MINERVA);
        int priceBefore = StateOps.stockPrice(g, spec);
        // Decommissioning the promoted card: its Cargo becomes an Outpost, the figure goes, the player decides.
        Actions.voluntaryDecommission(g, "freighter", 0);
        assertEquals("freighterDecom", g.pending.type);
        assertEquals(List.of(p.idx), g.pending.queue);
        assertEquals(List.of("mfc:" + MINERVA, p.stacks.mobile.get(0).id), g.pending.stacks);
        assertNull(p.stacks.freighter, "the big cube is discarded");
        assertNotNull(p.stacks.out1, "its Cargo became an Outpost (E6)");
        assertFalse(p.hand.contains(ZPINCH), "the card is held aside");
        assertTrue(MobileFactory.cubes(g, p).isEmpty(), "the cubes stopped moving");
        assertThrows(RuleError.class, () -> Events.endTurn(g));
        assertThrows(RuleError.class, () -> MobileFactory.resolveFreighterDecom(g, "mfc:999"));
        MobileFactory.resolveFreighterDecom(g, "mfc:" + MINERVA);
        assertNull(g.pending);
        assertEquals(MINERVA, p.stacks.freighter.node, "the new Freighter Stack location");
        assertTrue(p.stacks.freighter.cards.get(0).id.equals(ZPINCH) && "p".equals(p.stacks.freighter.cards.get(0).side), "the promoted card remains in the Freighter slot");
        assertTrue(g.sites.get(MINERVA).factory);
        assertEquals(Boolean.TRUE, g.sites.get(MINERVA).big);
        assertEquals(priceBefore, StateOps.stockPrice(g, spec), "the Exploitation Track is unchanged");
        assertNull(p.stacks.mobile, "the other small cubes off a Claim are discarded");
        assertFalse(p.hand.contains(ZPINCH));
        assertTrue(MobileFactory.cubes(g, p).isEmpty(), "the Factory cube is the big cube now");
    }

    @Test
    void theBigCubeMayReplaceAMobileFactoryInSpace() {
        GameState g = decomGame(true);
        Player p = cur(g);
        String e = p.stacks.mobile.get(0).id;
        Actions.voluntaryDecommission(g, "freighter", 0);
        MobileFactory.resolveFreighterDecom(g, e);
        assertEquals(CERES_L, p.stacks.freighter.node);
        assertEquals("p", p.stacks.freighter.cards.get(0).side);
        assertNull(p.stacks.mobile);
        assertTrue(g.sites.get(MINERVA).factory, "a Factory cube on a Claim is not discarded");
        assertNull(g.sites.get(MINERVA).big);
        // The cube is mobile again: promoted Freighter in play.
        assertEquals(1, MobileFactory.cubes(g, p).size());
    }

    @Test
    void orTheFigureStaysInTheReservesAndTheCardReturnsToTheHand() {
        GameState g = decomGame(true);
        Player p = cur(g);
        Actions.voluntaryDecommission(g, "freighter", 0);
        MobileFactory.resolveFreighterDecom(g, "hand");
        assertNull(g.pending);
        assertNull(p.stacks.freighter);
        assertTrue(p.hand.contains(ZPINCH));
        assertNull(p.heldFreighter);
        assertNull(p.stacks.mobile, "small cubes not on Claims are discarded");
        assertTrue(g.sites.get(MINERVA).factory, "a Factory cube stays");
        assertTrue(MobileFactory.cubes(g, p).isEmpty());
    }

    @Test
    void withNoSmallCubeThereIsNoChoice() {
        GameState g = m1();
        Player p = cur(g);
        freighter(g, AEGIS, true);
        Actions.voluntaryDecommission(g, "freighter", 0);
        assertNull(g.pending);
        assertTrue(p.hand.contains(ZPINCH));
        assertNull(p.stacks.freighter);
    }

    @Test
    void anUnpromotedFreighterIsNotAskedAbout() {
        GameState g = decomGame(true);
        Player p = cur(g);
        p.stacks.freighter.cards.get(0).side = "b";
        Actions.voluntaryDecommission(g, "freighter", 0);
        assertNull(g.pending);
        assertTrue(p.hand.contains(ZPINCH));
        assertEquals(1, p.stacks.mobile.size(), "nothing was discarded");
    }

    @Test
    void theBigCubeThatWasAClaimsFactoryIsAbandonedUnlessColonized() {
        GameState g = m1();
        Player p = cur(g);
        Site s = claim(g, AEGIS, p, true);
        s.big = Boolean.TRUE;
        freighter(g, AEGIS, true);
        String spec = spec(AEGIS);
        assertEquals(8, StateOps.stockPrice(g, spec));
        Actions.voluntaryDecommission(g, "freighter", 0);
        assertFalse(s.factory, "the discarded cube was the Factory");
        assertNull(s.big);
        assertEquals(10, StateOps.stockPrice(g, spec));
        // With a Colony the Factory is permanent: a small cube takes the big cube's place.
        GameState h = m1();
        Player q = cur(h);
        Site t = claim(h, AEGIS, q, true);
        t.big = Boolean.TRUE;
        t.colony = true;
        freighter(h, AEGIS, true);
        Actions.voluntaryDecommission(h, "freighter", 0);
        assertTrue(t.factory && t.colony);
        assertNull(t.big);
        assertEquals("freighterDecom", h.pending.type, "that small cube may now be replaced by the big cube");
        assertEquals(List.of("mfc:" + AEGIS), h.pending.stacks);
    }

    @Test
    void theDecisionBelongsToTheOwnerInTheQueueOfAFlare() {
        GameState g = m1();
        Player p = cur(g), q = other(g);
        claim(g, MINERVA, q, true);
        Stack f = Stack.at(OPEN_SPACE);
        f.cards.add(inst(g, ZPINCH, "p"));
        q.stacks.freighter = f;
        // The card is lost to a flare during the year change: the owner, not the current player, decides.
        Actions.decommission(g, q.idx, "freighter", 0, Actions.Decom.of(true, false, "solar flare"));
        StateOps.cleanupStacks(g, q);
        assertEquals("freighterDecom", g.pending.type);
        assertEquals(q.idx, g.pending.queue.get(0).intValue());
        assertNotEquals(p.idx, q.idx);
        MobileFactory.resolveFreighterDecom(g, "mfc:" + MINERVA);
        assertNull(g.pending);
        assertEquals(MINERVA, q.stacks.freighter.node);
    }

    /* ------------------------------------------------------------------ 1B8 big cube swap */

    @Test
    void theBigCubeSwapsWithASmallCubeWhenTheStackCarriesNothing() {
        GameState g = m1();
        Player p = cur(g);
        claim(g, MINERVA, p, true);
        Stack fs = freighter(g, LEO, true);
        String e = entry(g, p, CERES_L);
        assertEquals(List.of("mfc:" + MINERVA, e), MobileFactory.swapTargets(g, p));
        // With the cube in space: the Freighter Stack goes there, a small cube takes the big cube's place.
        MobileFactory.swapBigCube(g, e);
        assertEquals(CERES_L, fs.node);
        assertEquals(1, p.stacks.mobile.size());
        assertEquals(LEO, p.stacks.mobile.get(0).node);
        assertFalse(StateOps.hasMoved(g, "freighter"), "it does not use the Freighter's movement");
        assertTrue(Movement.freighterPlan(g, null).ok);
        // With the Factory cube: the big cube becomes the Factory (the Track is unchanged), the small cube goes where the big cube was.
        String spec = spec(MINERVA);
        int price = StateOps.stockPrice(g, spec);
        MobileFactory.swapBigCube(g, "mfc:" + MINERVA);
        assertEquals(MINERVA, fs.node);
        assertEquals(Boolean.TRUE, g.sites.get(MINERVA).big);
        assertTrue(g.sites.get(MINERVA).factory);
        assertEquals(price, StateOps.stockPrice(g, spec));
        assertEquals(2, p.stacks.mobile.size());
        assertTrue(p.stacks.mobile.stream().anyMatch(x -> x.node.equals(CERES_L)));
        // And back: the small cube takes the Claim's Factory place, the big cube leaves it.
        String back = p.stacks.mobile.stream().filter(x -> x.node.equals(LEO)).findFirst().orElseThrow().id;
        MobileFactory.swapBigCube(g, back);
        assertEquals(LEO, fs.node);
        assertNull(g.sites.get(MINERVA).big);
        assertTrue(g.sites.get(MINERVA).factory, "a Factory there since the big cube was the Claim's Factory");
        assertEquals(price, StateOps.stockPrice(g, spec));
        assertEquals(1, p.stacks.mobile.size(), "the swapped-out cube is the Claim's Factory, not an entry");
    }

    @Test
    void theSwapNeedsAnEmptyPromotedStack() {
        GameState g = m1();
        Player p = cur(g);
        Stack fs = freighter(g, CERES_L, false);
        String e = entry(g, p, OPEN_SPACE);
        assertThrows(RuleError.class, () -> MobileFactory.swapBigCube(g, e), "not promoted");
        fs.cards.get(0).side = "p";
        fs.cards.add(inst(g, WEAK, "w"));
        assertThrows(RuleError.class, () -> MobileFactory.swapBigCube(g, e), "a card aboard");
        assertNotNull(MobileFactory.swapProblem(g, p));
        fs.cards.remove(1);
        fs.fts = 1;
        assertThrows(RuleError.class, () -> MobileFactory.swapBigCube(g, e), "no mass is transferred");
        fs.fts = 0;
        assertNull(MobileFactory.swapProblem(g, p));
        MobileFactory.swapBigCube(g, e);
        assertEquals(OPEN_SPACE, fs.node);
        assertThrows(RuleError.class, () -> MobileFactory.swapBigCube(g, "mf:nobody"));
        p.stacks.freighter = null;
        assertNotNull(MobileFactory.swapProblem(g, p));
        // The free action is not available during a movement.
        p.stacks.freighter = fs;
        Movement.startFreighter(g, null);
        assertThrows(RuleError.class, () -> MobileFactory.swapBigCube(g, p.stacks.mobile.get(0).id));
    }

    /* ------------------------------------------------------------------ scoring, limits, core, API */

    @Test
    void mobileFactoriesScoreTokenVpButOffAClaimNoStockVp() {
        GameState g = m1();
        Player p = cur(g);
        claim(g, MINERVA, p, true);
        Score base = Events.score(g, p.idx);
        assertNull(base.mobile);
        assertEquals(1, base.claims);
        // An unpromoted Freighter figure is no Mobile Factory.
        freighter(g, LEO, false);
        assertEquals(base.total, Events.score(g, p.idx).total);
        p.stacks.freighter.cards.get(0).side = "p";
        entry(g, p, CERES_L);
        Score s = Events.score(g, p.idx);
        assertEquals(2, s.mobile.intValue(), "the cube in space and the big cube");
        assertEquals(base.stock, s.stock, "no stock VP for them");
        assertEquals(base.tokens + 2, s.tokens);
        assertEquals(base.total + 2, s.total);
        // The big cube as the Claim's Factory is counted as a Factory (token and stock VP), not twice.
        Site t = claim(g, AEGIS, p, true);
        t.big = Boolean.TRUE;
        p.stacks.freighter.node = AEGIS;
        Score f = Events.score(g, p.idx);
        assertEquals(1, f.mobile.intValue());
        assertEquals(2, f.factories);
        assertTrue(f.stock > s.stock);
    }

    @Test
    void theSevenFactoryCubesCountMobileFactoriesToo() {
        GameState g = m1();
        Player p = cur(g);
        freighter(g, LEO, true);
        for (int i = 0; i < 5; i++) entry(g, p, OPEN_SPACE);
        claim(g, MINERVA, p, true);
        assertEquals(6, StateOps.smallCubesInUse(g, p.idx));
        Stack s = p.stacks.freighter;
        s.setCubes(1);
        assertEquals(7, StateOps.smallCubesInUse(g, p.idx), "a carried cube counts");
        Site big = claim(g, AEGIS, p, true);
        big.big = Boolean.TRUE;
        assertEquals(7, StateOps.smallCubesInUse(g, p.idx), "the big cube is not one of the seven");
    }

    @Test
    void aCoreGameIsUntouched() {
        GameState g = StateOps.newGame(5, 4, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)));
        Player p = cur(g);
        assertNull(p.stacks.mobile);
        assertNull(p.heldFreighter);
        claim(g, MINERVA, p, true);
        assertTrue(MobileFactory.cubes(g, p).isEmpty());
        assertNull(Events.score(g, p.idx).mobile);
        assertNull(g.sites.get(MINERVA).big);
        ViewModel v = ViewModel.of(g);
        assertNull(v.mobileCubes);
        assertNull(v.swapTargets);
        assertFalse(v.free.containsKey("swapBigCube"));
        assertFalse(Json.write(g).contains("\"cubes\":[") );
        GameState back = Json.read(Json.write(g), GameState.class);
        assertNull(back.players.get(0).stacks.mobile);
    }

    @Test
    void theRpcAndTheViewKnowTheCubes() {
        GameState g = m1();
        Player p = cur(g);
        claim(g, MINERVA, p, true);
        freighter(g, LEO, true);
        String e = entry(g, p, CERES_L);
        GameState copy = Json.read(Json.write(g), GameState.class);
        assertEquals(1, copy.players.get(g.current).stacks.mobile.size(), "survives JSON (undo, save)");
        ViewModel v = ViewModel.of(g);
        assertEquals(2, v.mobileCubes.size());
        assertTrue(v.mobileCubes.get(0).ok);
        assertEquals(List.of("mfc:" + MINERVA, e), v.swapTargets);
        assertTrue(v.free.get("swapBigCube").ok());
        Movement.Plan pl = (Movement.Plan) Rpc.call(g, "movement.mobilePlan", JsonParser.parseString("[\"" + e + "\", {\"push\": true}]").getAsJsonArray());
        assertTrue(pl.ok);
        assertEquals(2, pl.net);
        Rpc.call(g, "movement.startMobile", JsonParser.parseString("[\"" + e + "\"]").getAsJsonArray());
        assertNotNull(g.move);
        ViewModel mv = ViewModel.of(g);
        assertNotNull(mv.moveOptions);
        assertTrue(mv.moveOptions.stream().anyMatch(o -> o.to.equals(GEFION)));
        Movement.cancel(g);
        Rpc.call(g, "actions.swapBigCube", JsonParser.parseString("[\"" + e + "\"]").getAsJsonArray());
        assertEquals(CERES_L, p.stacks.freighter.node);
        // A cube cannot be started as a thrust-triangle craft.
        assertThrows(RuleError.class, () -> Movement.plan(g, 0, false, null, "mfc:" + MINERVA));
        assertThrows(RuleError.class, () -> Movement.start(g, 0, false, null, p.stacks.mobile.get(0).id));
    }
}
