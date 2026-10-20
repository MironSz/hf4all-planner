package com.hf4all.game.engine;

import com.google.gson.JsonParser;
import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.api.ViewModel;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.MoveState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import com.hf4all.planner.rules.MoveRules;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Freighter Stack movement (Module 1, 1B4, 1B6e): net thrust 1 (2 pushed), Burns and Pivots, landing and liftoff,
 * the solar-heated zone limit, Hazards, and the radiation rules (a failed Cargo card glitches the stack).
 */
class FreighterMovementTest {

    private static final String LEO = "90";
    private static final String LEO_BURN = "91";       // one burn out of LEO
    private static final String VAN_ALLEN = "92";      // radiation belt
    private static final String FLYBY_AERO = "44";     // the Earth-zone flyby (Bonus Burns 2) ...
    private static final String AEROBRAKE = "98";      // ... and the aerobrake Hazard entered from it
    private static final String BURN_A = "10";         // three burns in a row: 10, 11, 12
    private static final String BURN_B = "11";
    private static final String BURN_C = "12";
    private static final String OPEN_SPACE = "18";     // an Earth-zone Hohmann, unshielded against flares
    private static final String CERES_L = "354";       // Lagrange Space next to Ceres, Minerva, Aegis, Miahelena and Gefion
    private static final String AEGIS = "350";         // size 1
    private static final String GEFION = "352";        // size 2
    private static final String MINERVA = "349";       // size 3
    private static final String CERES = "353";         // size 6 (half lander burn above)
    private static final String MERCURY_POLE = "345";  // size 10, a lander burn above (not atmospheric)
    private static final String MERCURY_LANDER = "344";
    private static final String VENUS_AEROSTAT = "35"; // Atmospheric, size 11, a Push Site
    private static final String VENUS_LANDER = "1484";
    private static final String LVO = "1481";          // Low Venus Orbit, above the three lander burns
    private static final String FLYBY_FEED = "37";     // a burn next to the size-1 flyby below
    private static final String FLYBY = "445";         // Bonus Burn 1, no Hazards around
    private static final String FLYBY_EXIT = "45";     // a burn after the flyby

    private static final String INFLATABLE = "M1F163"; // rad 5, solar-heated to Ceres (Purple: Jupiter), mass 0
    private static final String FISSION = "M1F165";    // Purple: landBelow 6, rad 6
    private static final String POODLE = "M1F166";     // +2 thrust when the move starts on a Factory, rad 7
    private static final String ZPINCH = "M1F167";     // 1 Bonus Pivot, rad 3
    private static final String FRAGMENT = "M1F168";   // 1 Bonus Pivot, belt and flare immune, rad 1; Purple: beltStartThrust 1
    private static final String HIIPER = "M1F169";     // 1 Bonus Pivot, rad 4; Purple: landBelow 6
    private static final String WEAK = "CF068";        // a core card (side w) with rad 2

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState m1() {
        GameState g = StateOps.newGame(11, 4, List.of(
                new StateOps.PlayerConfig("A", "CW", 0),
                new StateOps.PlayerConfig("B", "CY", 0),
                new StateOps.PlayerConfig("C", "CP", 0)), List.of("m1"));
        // Not season red: its +2 would make the Belt Roll arithmetic of these tests depend on the calendar.
        for (int i = 0; i < GameData.get().rules.cycle.size(); i++) {
            if (!GameData.get().rules.seasonAt(i).equals("red")) { g.cyclePos = i; break; }
        }
        return g;
    }

    private static Player cur(GameState g) { return g.players.get(g.current); }

    private static CardInst inst(GameState g, String id, String side) { return CardInst.patent(id, side, Operations.newUid(g)); }

    /** The current player's Freighter Stack at {@code node}: the Freighter card (side b unless "p") and cargo cards. */
    private static Stack freighter(GameState g, String node, String card, String side, CardInst... cargo) {
        Stack s = Stack.at(node);
        s.cards.add(inst(g, card, side));
        s.cards.addAll(List.of(cargo));
        cur(g).stacks.freighter = s;
        return s;
    }

    private static void factory(GameState g, String node) {
        Site s = StateOps.site(g, node);
        s.claim = g.current;
        s.factory = true;
    }

    private static Movement.MoveOption option(GameState g, String to) {
        return Movement.options(g).stream().filter(o -> o.to.equals(to)).findFirst().orElseThrow(() -> new AssertionError("no option to " + to));
    }

    private static boolean logged(GameState g, String text) { return g.log.stream().anyMatch(l -> l.text.contains(text)); }

    /** Set the RNG so the next d6 rolls come up as given. */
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

    private static Movement.StepChoices finao() {
        Movement.StepChoices c = new Movement.StepChoices();
        c.finao = true;
        return c;
    }

    private static Movement.PlanOpts push() {
        Movement.PlanOpts o = new Movement.PlanOpts();
        o.push = true;
        return o;
    }

    /* ------------------------------------------------------------------ net thrust, burns, coasting */

    @Test
    void oneBurnUnpushedThenItCoasts() {
        GameState g = m1();
        freighter(g, LEO, INFLATABLE, "b");
        Movement.Plan pl = Movement.freighterPlan(g, null);
        assertTrue(pl.ok);
        assertEquals(1, pl.net);
        assertEquals(1, pl.burnLimit);
        assertEquals(0, pl.pivots);
        assertEquals(0, pl.fuelCons);
        assertFalse(pl.pushed);
        Movement.startFreighter(g, null);
        MoveState m = g.move;
        assertEquals("freighter", m.craft);
        assertEquals(1, m.net);
        assertEquals(1, m.base, "the Solar Oberth uses base thrust 1 (1B4c)");
        assertEquals(1, m.burnLimit);
        assertEquals(0, m.fuelAvail);
        assertNull(m.pushed);
        assertTrue(Movement.thrusterAlive(g));
        assertNull(cur(g).stacks.freighter.fuel, "no Fuel Strip (1B4)");

        assertTrue(option(g, LEO_BURN).legal);
        Movement.step(g, LEO_BURN, null);
        assertEquals(LEO_BURN, cur(g).stacks.freighter.node);
        assertEquals(1, g.move.burnsUsed);
        // The one Burn is spent: free Spaces are still reachable (coasting).
        assertTrue(Movement.options(g).stream().anyMatch(o -> o.to.equals(VAN_ALLEN) && o.legal && o.burns == 0), "coasting into the belt is free");
        Movement.end(g);
        assertTrue(StateOps.hasMoved(g, "freighter"));
        assertFalse(StateOps.hasMoved(g, "rocket"));
        assertTrue(logged(g, "ends the Freighter Stack's movement"));
        assertNull(cur(g).stacks.freighter.fuel);
    }

    @Test
    void aSecondBurnNeedsAPush() {
        GameState g = m1();
        freighter(g, BURN_A, INFLATABLE, "b");
        Movement.startFreighter(g, null);
        Movement.MoveOption first = option(g, BURN_B);
        assertTrue(first.legal, first.reason);
        assertEquals(1, first.burns);
        Movement.step(g, BURN_B, null);
        Movement.MoveOption second = option(g, BURN_C);
        assertFalse(second.legal, "net 1: one Burn Space, then it coasts (1B4)");
        assertTrue(second.reason.contains("burn limit 1"), second.reason);

        GameState p = m1();
        freighter(p, BURN_A, INFLATABLE, "b");
        cur(p).powersat = true;
        Movement.Plan pl = Movement.freighterPlan(p, null);
        assertEquals(2, pl.net);
        assertTrue(pl.pushed);
        assertTrue(pl.parts.stream().anyMatch(x -> x.label.contains("push")));
        Movement.startFreighter(p, null);
        assertEquals(Boolean.TRUE, p.move.pushed);
        Movement.step(p, BURN_B, null);
        assertTrue(option(p, BURN_C).legal, "pushed: a second Burn Space");
        Movement.step(p, BURN_C, null);
        assertEquals(2, p.move.burnsUsed);
    }

    @Test
    void aNegotiatedPushIsRememberedAndWorksWithoutAPowersatOfYourOwn() {
        GameState g = m1();
        freighter(g, LEO, INFLATABLE, "b");
        assertFalse(StateOps.hasPowersat(g, cur(g)));
        assertEquals(1, Movement.freighterPlan(g, null).net);
        Movement.Plan pl = Movement.freighterPlan(g, push());
        assertEquals(2, pl.net);
        assertEquals(2, pl.burnLimit);
        Movement.startFreighter(g, push());
        assertEquals(Boolean.TRUE, g.move.pushed);
        assertEquals(2, g.move.net);
    }

    @Test
    void aPivotNeedsAPushOrABonusPivotAndABonusPivotCostsNothing() {
        // A Hohmann Space with lane labels: arrive on one lane and leave on another.
        GameMap map = GameData.get().map;
        String hohmann = null;
        GameMap.Route route = null;
        for (String id : map.nodes().keySet()) {
            if (!map.node(id).t.equals("hohmann") || !map.hasLabels(id)) continue;
            for (GameMap.Route r : map.routes(id)) if (r.dep != null && !r.oneWay && !r.viaDeco) { hohmann = id; route = r; break; }
            if (route != null) break;
        }
        assertNotNull(route, "a Hohmann Space with a labelled lane");
        String dest = route.to;

        // Unpushed, no Bonus Pivot: a Pivot is 2 burns, the limit is 1.
        GameState g = m1();
        freighter(g, hohmann, INFLATABLE, "b");
        Movement.startFreighter(g, null);
        g.move.inLab = route.dep + "x";
        Movement.MoveOption o = Movement.evaluate(g, g.move, route, 0);
        assertTrue(o.pivot);
        assertFalse(o.legal);
        assertTrue(o.reason.contains("burn limit 1"), o.reason);

        // Pushed (net 2): one Pivot = 2 burns.
        GameState p = m1();
        freighter(p, hohmann, INFLATABLE, "b");
        cur(p).powersat = true;
        Movement.startFreighter(p, null);
        p.move.inLab = route.dep + "x";
        o = Movement.evaluate(p, p.move, route, 0);
        assertTrue(o.pivot && o.legal, o.reason);
        assertEquals(2, o.burns);
        assertFalse(o.pivotUsed);

        // A Bonus Pivot (Z-Pinch: 1) pays it for free, once.
        GameState z = m1();
        freighter(z, hohmann, ZPINCH, "b");
        Movement.startFreighter(z, null);
        assertEquals(1, z.move.bonusPivots);
        z.move.inLab = route.dep + "x";
        o = Movement.evaluate(z, z.move, route, 0);
        assertTrue(o.pivot && o.legal && o.pivotUsed, o.reason);
        assertEquals(0, o.burns);
        assertEquals(0, o.next.bonusPivots);
        // "Bonus Pivots cannot be converted into Burns or Fuel": with the Bonus Pivot gone, the next Pivot is not affordable.
        MoveState used = o.next;
        used.inLab = route.dep + "y";
        used.node = hohmann;
        used.path = new java.util.ArrayList<>(List.of(hohmann));
        used.prevFirst = null;
        assertFalse(Movement.evaluate(z, used, route, 0).legal);
    }

    @Test
    void flybysGiveBonusBurnsThatPayForBurns() {
        GameState g = m1();
        freighter(g, FLYBY_FEED, INFLATABLE, "b");
        Movement.startFreighter(g, null);
        assertTrue(option(g, FLYBY).legal);
        Movement.step(g, FLYBY, null);
        assertEquals(1, g.move.bonus, "a flyby is worth Bonus Burns (H8)");
        Movement.MoveOption exit = option(g, FLYBY_EXIT);
        assertTrue(exit.legal);
        assertEquals(1, exit.bonusUsed);
        assertEquals(0, exit.burns);
        Movement.step(g, FLYBY_EXIT, null);
        assertEquals(0, g.move.burnsUsed, "the burn was paid by the Bonus Burn, not the Freighter's own");
        assertEquals(0, g.move.bonus);
    }

    @Test
    void factoryAndBeltAbilitiesAddNetThrust() {
        GameState g = m1();
        freighter(g, MINERVA, POODLE, "b");
        assertEquals(1, Movement.freighterPlan(g, null).net, "off a Factory: net 1");
        factory(g, MINERVA);
        Movement.Plan pl = Movement.freighterPlan(g, null);
        assertEquals(3, pl.net, "RADIOISOTOPE: +2 thrust if its move starts on a Factory");
        assertEquals(3, pl.burnLimit);
        assertTrue(pl.parts.stream().anyMatch(x -> x.value == 2));
        assertEquals(1, MoveRules.oberthBonus(Movement.FREIGHTER_BASE_THRUST, 0), "the Oberth bonus still uses base 1");
        Movement.startFreighter(g, null);
        assertEquals(1, g.move.base);

        GameState b = m1();
        freighter(b, VAN_ALLEN, FRAGMENT, "p");
        Movement.Plan bp = Movement.freighterPlan(b, null);
        assertEquals(2, bp.net, "+1 net thrust when starting on a radiation belt");
        assertEquals(4, bp.pivots);
        GameState b2 = m1();
        freighter(b2, LEO, FRAGMENT, "p");
        assertEquals(1, Movement.freighterPlan(b2, null).net);
    }

    @Test
    void aFreighterCardMovesNothingButItsOwnStack() {
        GameState g = m1();
        freighter(g, LEO, INFLATABLE, "b");
        assertThrows(RuleError.class, () -> Movement.plan(g, 0, false, null, "freighter"));
        assertThrows(RuleError.class, () -> Movement.start(g, 0, false, null, "freighter"));
        assertTrue(Movement.thrustOptions(g, null, "freighter").isEmpty());
        assertTrue(Movement.engines(g, "freighter").isEmpty());
        assertThrows(RuleError.class, () -> Movement.startEngine(g, "E1", false, null, "freighter"));
        // And with no Freighter Stack there is nothing to move.
        GameState none = m1();
        assertFalse(Movement.freighterPlan(none, null).ok);
        assertThrows(RuleError.class, () -> Movement.startFreighter(none, null));
        assertEquals("freighter", Movement.resolveCraft("freighter"));
    }

    /* ------------------------------------------------------------------ landing and liftoff */

    @Test
    void sizeOneSitesAlwaysSizeThreeNeedsHelp() {
        GameState g = m1();
        freighter(g, CERES_L, INFLATABLE, "b");
        Movement.startFreighter(g, null);
        Movement.MoveOption aegis = option(g, AEGIS);
        assertTrue(aegis.legal, aegis.reason);
        assertTrue(aegis.flags.stream().anyMatch(f -> f.contains("Freighter landing")), aegis.flags.toString());
        assertTrue(aegis.endsMove);
        Movement.MoveOption gefion = option(g, GEFION);
        assertFalse(gefion.legal, "size 2, net 1");
        assertTrue(gefion.reason.contains("1B4b"), gefion.reason);
        Movement.MoveOption minerva = option(g, MINERVA);
        assertFalse(minerva.legal);
        assertTrue(minerva.reason.contains("1B4b"), minerva.reason);

        // Landing at Size 1 ends the move and is recorded.
        Movement.step(g, AEGIS, null);
        assertNull(g.move);
        assertEquals(AEGIS, cur(g).stacks.freighter.node);
        assertTrue(StateOps.hasMoved(g, "freighter"));

        // Lifting off a Size 1 Site is always allowed too; Minerva's Size 3 is not (an unpushed Inflatable).
        GameState l = m1();
        freighter(l, AEGIS, INFLATABLE, "b");
        Movement.startFreighter(l, null);
        Movement.MoveOption up = option(l, CERES_L);
        assertTrue(up.legal, up.reason);
        assertTrue(up.flags.stream().anyMatch(f -> f.contains("Freighter liftoff")), up.flags.toString());
        GameState l3 = m1();
        freighter(l3, MINERVA, INFLATABLE, "b");
        Movement.startFreighter(l3, null);
        assertFalse(option(l3, CERES_L).legal);
        assertTrue(option(l3, CERES_L).reason.contains("1B4b"));
    }

    @Test
    void netThrustAboveTheSizeLandsToo() {
        // Poodle Steam on a Factory has net 3: Gefion (2) is a powered landing; a pushed Inflatable (net 2) is not.
        GameState g = m1();
        freighter(g, MINERVA, POODLE, "b");
        factory(g, MINERVA);
        Movement.startFreighter(g, null);
        assertEquals(3, g.move.net);
        // Lift off Minerva (size 3): net 3 is not above 3 - factory-assist (own Factory, Hazard Roll).
        Movement.MoveOption up = option(g, CERES_L);
        assertTrue(up.legal, up.reason);
        assertEquals(Boolean.TRUE, up.factoryLiftoff);
        assertEquals(Boolean.TRUE, up.hazardRoll);
        // From the Lagrange Space next door, net 3 > 2 lands on Gefion without help.
        GameState h = m1();
        freighter(h, CERES_L, POODLE, "b");
        factory(h, CERES_L); // no effect: the Lagrange Space is no Site
        cur(h).powersat = true; // pushed: net 2
        Movement.startFreighter(h, null);
        assertEquals(2, h.move.net);
        Movement.MoveOption gefion = option(h, GEFION);
        assertFalse(gefion.legal, "net 2 is not above Size 2");
        Movement.MoveOption aegis = option(h, AEGIS);
        assertTrue(aegis.legal);
        // Thrust above the Size: Poodle Steam starting on a Factory AND pushed has net 4 > 3.
        GameState k = m1();
        freighter(k, AEGIS, POODLE, "b");
        factory(k, AEGIS);
        cur(k).powersat = true;
        Movement.startFreighter(k, null);
        assertEquals(4, k.move.net);
        Movement.step(k, CERES_L, null);
        // (it lifted off: Size 1, no help needed - the Hazard of a factory-assist never applied)
        assertFalse(logged(k, "factory-assist"));
        assertTrue(Movement.options(k).stream().anyMatch(o -> o.to.equals(MINERVA) && o.legal && o.flags.stream().anyMatch(f -> f.contains("thrust 4 > size 3"))));
    }

    @Test
    void factoryAssistedLandingAndLiftoffWorkExceptThroughLanderBurns() {
        // Landing on Minerva (size 3) with a Factory there: factory-assist, a Hazard Roll for a Factory without a Colony.
        GameState g = m1();
        freighter(g, CERES_L, INFLATABLE, "b");
        factory(g, MINERVA);
        Movement.startFreighter(g, null);
        Movement.MoveOption minerva = option(g, MINERVA);
        assertTrue(minerva.legal, minerva.reason);
        assertEquals(Boolean.TRUE, minerva.factoryLanding);
        assertEquals(Boolean.TRUE, minerva.hazardRoll);

        // Not through a lander burn: Mercury's pole (size 10, no atmosphere) has a Factory but its only way up is a lander burn.
        GameState m = m1();
        freighter(m, MERCURY_POLE, INFLATABLE, "b");
        factory(m, MERCURY_POLE);
        Movement.startFreighter(m, null);
        Movement.MoveOption o = option(m, MERCURY_LANDER);
        assertFalse(o.legal);
        assertTrue(o.reason.contains("factory-assist cannot enter a lander burn"), o.reason);
    }

    @Test
    void landBelowSixLandsAtSizeThreeButNotAtSizeSix() {
        for (String card : List.of(FISSION, HIIPER)) {
            GameState g = m1();
            freighter(g, CERES_L, card, "p");
            Movement.startFreighter(g, null);
            assertEquals(Integer.valueOf(6), Movement.freighterPlan(g, null).landBelow);
            Movement.MoveOption minerva = option(g, MINERVA);
            assertTrue(minerva.legal, minerva.reason);
            assertTrue(minerva.flags.stream().anyMatch(f -> f.contains("lands below Size 6")), minerva.flags.toString());
            assertNull(minerva.factoryLanding, "no factory-assist needed");
            assertNull(minerva.hazardRoll);
            assertTrue(option(g, GEFION).legal);
        }
        // Ceres is Size 6: not below 6, and its way up is a half lander burn.
        GameState g = m1();
        freighter(g, CERES, FISSION, "p");
        Movement.startFreighter(g, null);
        Movement.MoveOption up = option(g, "356");
        assertFalse(up.legal);
        assertTrue(up.reason.contains("1B4b") || up.reason.contains("lander burn"), up.reason);
        // The Black-Side Fission-heated Steam has no such ability.
        GameState b = m1();
        freighter(b, CERES_L, FISSION, "b");
        Movement.startFreighter(b, null);
        assertFalse(option(b, MINERVA).legal);
    }

    @Test
    void aerobrakeLandingsAreAllowed() {
        GameMap map = GameData.get().map;
        String from = null;
        GameMap.Route found = null;
        for (String id : map.nodes().keySet()) {
            for (GameMap.Route r : map.routes(id)) {
                GameMap.Node t = map.node(r.to);
                if (r.oneWay && t.isSite() && t.size >= 2 && !map.node(id).isSite()) { from = id; found = r; break; }
            }
            if (found != null) break;
        }
        assertNotNull(found, "a one-way (aerobrake) route into a Site");
        GameState g = m1();
        freighter(g, from, INFLATABLE, "b");
        Movement.startFreighter(g, null);
        Movement.MoveOption o = Movement.evaluate(g, g.move, found, 0);
        // The route may need more burns than the Freighter has, but never the landing method.
        assertFalse(!o.legal && o.reason != null && o.reason.contains("1B4b"), o.reason);
        if (o.legal) assertEquals(Boolean.TRUE, o.aerobrake);
    }

    @Test
    void theRocketplaneChargesTwiceTheFreightersMassAndTheLookAheadUsesItsThrust() {
        // Venus Aerostat-Xity: Atmospheric, size 11, a Push Site (a Factory there is a Powersat: net 1 + 1 push).
        GameState g = m1();
        Player p = cur(g);
        factory(g, VENUS_AEROSTAT);
        freighter(g, VENUS_AEROSTAT, INFLATABLE, "b");
        assertEquals(1, FreighterStack.mass(p.stacks.freighter), "minimum Mass 1");
        Stack own = Stack.at(VENUS_AEROSTAT);
        own.fts = 5;
        p.stacks.out1 = own;
        Movement.Plan pl = Movement.freighterPlan(g, null);
        assertEquals(2, pl.net, "pushed by the Factory's Powersat");
        Movement.startFreighter(g, null);
        // Net 2 cannot cross three lander burns: the look-ahead (H5e) refuses the liftoff.
        Movement.MoveOption o = option(g, VENUS_LANDER);
        assertFalse(o.legal);
        assertTrue(o.reason.contains("cannot complete the movement through this lander burn"), o.reason);

        // Poodle Steam on that Factory: net 1 + 1 + 2 = 4: three lander burns and out. Price: 2 x Mass 1 = 2 FTs.
        GameState h = m1();
        Player q = cur(h);
        factory(h, VENUS_AEROSTAT);
        freighter(h, VENUS_AEROSTAT, POODLE, "b");
        Stack out = Stack.at(VENUS_AEROSTAT);
        out.fts = 5;
        q.stacks.out1 = out;
        Movement.startFreighter(h, null);
        assertEquals(4, h.move.net);
        assertEquals(2, Movement.rocketplaneCost(q, h.move));
        Movement.MoveOption up = option(h, VENUS_LANDER);
        assertTrue(up.legal, up.reason);
        assertEquals(Integer.valueOf(2), up.rocketplane);
        assertNotEquals(Boolean.TRUE, up.hazardRoll, "a Push Site Factory is a Powersat: no Hazard Roll for the assist");
        rig(h, 4, 4, 4, 4);
        Movement.step(h, VENUS_LANDER, null);
        assertEquals(3, q.stacks.out1.ftsOr0(), "the Outpost paid 2 of its 5 FTs");
        assertNull(q.stacks.freighter.fuel);
        for (String n : List.of("1483", "1482", LVO)) Movement.step(h, n, null);
        assertEquals(LVO, q.stacks.freighter.node);
        assertEquals(3, h.move.burnsUsed - 0, "three lander burns, three burns");

        // Cargo makes it dearer: 3 Mass of Cargo = Mass 3, price 6.
        GameState c = m1();
        factory(c, VENUS_AEROSTAT);
        freighter(c, VENUS_AEROSTAT, POODLE, "b", inst(c, WEAK, "w"));
        cur(c).stacks.freighter.fts = 2;
        Movement.startFreighter(c, null);
        assertEquals(2 * FreighterStack.mass(cur(c).stacks.freighter), Movement.rocketplaneCost(cur(c), c.move));
        assertTrue(Movement.rocketplaneCost(cur(c), c.move) >= 4);
    }

    /* ------------------------------------------------------------------ the solar-heated zone limit */

    @Test
    void anUnpushedSolarHeatedFreighterStopsAtItsZone() {
        GameMap map = GameData.get().map;
        String from = null;
        GameMap.Route out = null;
        for (String id : map.nodes().keySet()) {
            if (!map.node(id).z.equals("ceres")) continue;
            for (GameMap.Route r : map.routes(id)) {
                if (map.node(r.to).z.equals("jupiter")) { from = id; out = r; break; }
            }
            if (out != null) break;
        }
        assertNotNull(out, "a route from the Ceres zone to the Jupiter zone");
        // Inflatable: Ceres. Unpushed it may not enter the Jupiter zone ...
        GameState g = m1();
        freighter(g, from, INFLATABLE, "b");
        Movement.startFreighter(g, null);
        Movement.MoveOption o = Movement.evaluate(g, g.move, out, 0);
        assertFalse(o.legal);
        assertTrue(o.reason.contains("Ceres zone"), o.reason);
        // ... but a route that stays in the zone (or comes back in) is not restricted by it.
        int ceresIdx = GameData.get().rules.zoneIndex("ceres");
        GameMap.Route inward = map.routes(from).stream().filter(r -> GameData.get().rules.zoneIndex(map.node(r.to).z) <= ceresIdx).findFirst().orElse(null);
        if (inward != null) assertFalse(Movement.evaluate(g, g.move, inward, 0).reason != null && Movement.evaluate(g, g.move, inward, 0).reason.contains("Ceres zone"));
        // Pushed by a Powersat, there is no limit.
        GameState p = m1();
        freighter(p, from, INFLATABLE, "b");
        cur(p).powersat = true;
        Movement.startFreighter(p, null);
        o = Movement.evaluate(p, p.move, out, 0);
        assertFalse(o.reason != null && o.reason.contains("Ceres zone"), o.reason);
        // The Purple-Side Palmer Lens reaches the Jupiter zone unpushed - and no farther.
        GameState j = m1();
        freighter(j, from, INFLATABLE, "p");
        Movement.startFreighter(j, null);
        o = Movement.evaluate(j, j.move, out, 0);
        assertFalse(o.reason != null && o.reason.contains("zone (1B4)"), o.reason);
        assertEquals("jupiter", Movement.freighterPlan(j, null).zoneLimit);
        assertEquals("ceres", Movement.freighterPlan(g, null).zoneLimit);
        assertNull(Movement.freighterPlan(p, null).zoneLimit, "pushed: no limit");
        // Another Freighter has no such limit.
        GameState z = m1();
        freighter(z, from, ZPINCH, "b");
        Movement.startFreighter(z, null);
        o = Movement.evaluate(z, z.move, out, 0);
        assertFalse(o.reason != null && o.reason.contains("zone (1B4)"), o.reason);
    }

    /* ------------------------------------------------------------------ Hazards */

    @Test
    void hazardsApplyWithFinaoAndAOneDestroysTheStack() {
        GameState g = m1();
        freighter(g, FLYBY_AERO, INFLATABLE, "b", inst(g, WEAK, "w"));
        cur(g).aquas = 10;
        Movement.startFreighter(g, null);
        Movement.step(g, AEROBRAKE, finao());
        assertEquals(10 - Actions.finaoCost(g, cur(g)), cur(g).aquas, "FINAO as for Rockets (H7)");
        assertNotNull(cur(g).stacks.freighter);

        GameState d = m1();
        freighter(d, FLYBY_AERO, INFLATABLE, "b", inst(d, WEAK, "w"));
        Movement.startFreighter(d, null);
        rig(d, 1);
        Movement.step(d, AEROBRAKE, null);
        assertNull(d.move);
        assertNull(cur(d).stacks.freighter, "the Freighter Stack is lost");
        assertTrue(cur(d).hand.contains(INFLATABLE), "the Freighter card goes to the Hand (1B7b)");
        assertTrue(StateOps.hasMoved(d, "freighter"));
        assertFalse(d.booms == null || d.booms.isEmpty());
    }

    /* ------------------------------------------------------------------ radiation belts and flares (1B6e) */

    @Test
    void theBeltRollUsesTheFreightersNetThrustOne() {
        GameState g = m1();
        freighter(g, LEO_BURN, FRAGMENT, "b");
        Movement.startFreighter(g, null);
        rig(g, 6);
        Movement.step(g, VAN_ALLEN, null);
        assertTrue(logged(g, "Belt Roll severity 5"), "6 - net thrust 1");
        GameState p = m1();
        freighter(p, LEO_BURN, FRAGMENT, "b");
        cur(p).powersat = true;
        Movement.startFreighter(p, null);
        rig(p, 6);
        Movement.step(p, VAN_ALLEN, null);
        assertTrue(logged(p, "Belt Roll severity 4"), "6 - net thrust 2 when pushed");
    }

    @Test
    void aFailedCargoCardGlitchesTheStackInsteadOfBeingDecommissioned() {
        GameState g = m1();
        Stack s = freighter(g, LEO_BURN, INFLATABLE, "b", inst(g, WEAK, "w"));
        Movement.startFreighter(g, null);
        rig(g, 5); // severity 5 - 1 = 4: the Cargo card (rad 2) fails, the Freighter card (rad 5) does not
        Movement.step(g, VAN_ALLEN, null);
        assertNotNull(cur(g).stacks.freighter);
        assertEquals(2, s.cards.size(), "nothing was decommissioned");
        assertTrue(s.glitch, "the entire stack is Glitched");
        assertTrue(logged(g, "suffers a Glitch instead of decommissioning"));
        assertTrue(cur(g).hand.isEmpty());

        // Already glitched: nothing happens.
        GameState h = m1();
        Stack t = freighter(h, LEO_BURN, INFLATABLE, "b", inst(h, WEAK, "w"));
        t.glitch = true;
        Movement.startFreighter(h, null);
        rig(h, 5);
        Movement.step(h, VAN_ALLEN, null);
        assertEquals(2, t.cards.size());
        assertTrue(t.glitch);
        assertTrue(logged(h, "already glitched"));
        assertFalse(logged(h, "suffers a Glitch instead"));
    }

    @Test
    void theFreightersOwnFailureDecommissionsItAndDissolvesTheStack() {
        GameState g = m1();
        CardInst cargo = inst(g, WEAK, "w");
        Stack s = freighter(g, LEO_BURN, ZPINCH, "b", cargo);
        Movement.startFreighter(g, null);
        rig(g, 5); // severity 4: Z-Pinch (rad 3) fails, so does the Cargo card
        Movement.step(g, VAN_ALLEN, null);
        assertNull(cur(g).stacks.freighter, "unpromoted: the cube returns to the Reserves (1B7b)");
        assertTrue(cur(g).hand.contains(ZPINCH), "the card goes to the Hand");
        assertNotNull(cur(g).stacks.out1, "the Cargo becomes an Outpost");
        assertEquals(List.of(WEAK), cur(g).stacks.out1.cards.stream().map(c -> c.id).toList());
        assertFalse(cur(g).stacks.out1.glitch, "the stack is gone: no Glitch to carry over");
        assertNull(g.move);
        assertTrue(StateOps.hasMoved(g, "freighter"));
        assertTrue(s.cards.size() <= 2);
    }

    @Test
    void beltAndFlareImmunityProtectOnlyTheFreighterCard() {
        GameState g = m1();
        Stack s = freighter(g, LEO_BURN, FRAGMENT, "b", inst(g, WEAK, "w"));
        Movement.startFreighter(g, null);
        rig(g, 6); // severity 5: the Sail (rad 1, but immune) stays; the Cargo card (rad 2) glitches the stack
        Movement.step(g, VAN_ALLEN, null);
        assertNotNull(cur(g).stacks.freighter);
        assertEquals(2, s.cards.size());
        assertTrue(s.glitch);
    }

    @Test
    void solarFlaresGlitchAFreighterStackForCargoAndDecommissionTheFreighterCard() {
        // K2d + 1B6e. The Earth zone's Hohmann Space 18 is not shielded; the flare there is severity + 0.
        GameState g = m1();
        Stack s = freighter(g, OPEN_SPACE, INFLATABLE, "b", inst(g, WEAK, "w"));
        rig(g, 4);
        Events.solarFlare(g, 3);
        assertEquals(2, s.cards.size());
        assertTrue(s.glitch, "the Cargo card (rad 2) failed: Glitch");
        assertNotNull(cur(g).stacks.freighter);
        // Already glitched: nothing.
        rig(g, 4);
        Events.solarFlare(g, 3);
        assertEquals(2, s.cards.size());
        assertTrue(logged(g, "already glitched"));

        // The Freighter card itself fails: decommissioned, the stack dissolves.
        GameState h = m1();
        freighter(h, OPEN_SPACE, ZPINCH, "b", inst(h, WEAK, "w"));
        rig(h, 4);
        Events.solarFlare(h, 3);
        assertNull(cur(h).stacks.freighter);
        assertTrue(cur(h).hand.contains(ZPINCH));
        assertNotNull(cur(h).stacks.out1);

        // flareImmune protects the Freighter card.
        GameState i = m1();
        freighter(i, OPEN_SPACE, FRAGMENT, "b");
        rig(i, 6);
        Events.solarFlare(i, 3);
        assertNotNull(cur(i).stacks.freighter);
        assertFalse(cur(i).stacks.freighter.glitch);
    }

    /* ------------------------------------------------------------------ H1b, the Rocket and the wire */

    @Test
    void theFreighterAndTheRocketEachMoveOncePerTurn() {
        GameState g = m1();
        Player p = cur(g);
        Stack rocket = Stack.at(LEO);
        rocket.cards.add(inst(g, "CT048", "w"));
        p.stacks.rocket = rocket;
        StateOps.syncRocketDry(p);
        FuelTrack.addFuel(rocket.fuel, 6, "water");
        freighter(g, LEO, INFLATABLE, "b");

        Movement.startFreighter(g, null);
        Movement.step(g, LEO_BURN, null);
        Movement.end(g);
        assertTrue(StateOps.hasMoved(g, "freighter"));
        assertFalse(g.turn.moved, "the Rocket has not moved");
        assertFalse(Movement.freighterPlan(g, null).ok);
        assertTrue(Movement.freighterPlan(g, null).reason.contains("already moved this turn (H1b)"));
        assertThrows(RuleError.class, () -> Movement.startFreighter(g, null));
        // The Rocket moves independently of it.
        assertTrue(Movement.plan(g, 0, false, null).ok);
        Movement.start(g, 0, false, null);
        assertNull(g.move.craft);
        Movement.step(g, LEO_BURN, null);
        Movement.end(g);
        assertTrue(g.turn.moved);
        assertFalse(Movement.plan(g, 0, false, null).ok);
        assertEquals(List.of("freighter"), g.turn.movedCraft);
    }

    @Test
    void aCardThatMovedInAnotherCraftCannotMoveAgain() {
        // The Freighter card rides in the Rocket as Cargo, the Rocket moves; the card then goes into the Freighter slot (G1): it moved.
        GameState g = m1();
        Player p = cur(g);
        Stack rocket = Stack.at(LEO);
        rocket.cards.add(inst(g, "CT048", "w"));
        CardInst fc = inst(g, INFLATABLE, "b");
        rocket.cards.add(fc);
        p.stacks.rocket = rocket;
        StateOps.syncRocketDry(p);
        FuelTrack.addFuel(rocket.fuel, 6, "water");
        Movement.start(g, 0, false, null);
        Movement.step(g, LEO_BURN, null);
        Movement.end(g);
        assertTrue(g.turn.movedCards.contains(fc.uid));
        Actions.transfer(g, "rocket", "freighter", List.of(1), 0);
        Movement.Plan pl = Movement.freighterPlan(g, null);
        assertFalse(pl.ok);
        assertTrue(pl.reason.contains("already moved this turn in another Spacecraft (H1b)"), pl.reason);
        // A core game keeps no such record.
        GameState core = StateOps.newGame(11, 4, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)));
        Player cp = cur(core);
        Stack cr = Stack.at(LEO);
        cr.cards.add(inst(core, "CT048", "w"));
        cp.stacks.rocket = cr;
        StateOps.syncRocketDry(cp);
        FuelTrack.addFuel(cr.fuel, 6, "water");
        Movement.start(core, 0, false, null);
        Movement.step(core, LEO_BURN, null);
        Movement.end(core);
        assertNull(core.turn.movedCards);
        assertNull(core.turn.movedCraft);
    }

    @Test
    void theRpcStartsAndPlansTheFreighterAndTheViewCarriesThePlan() {
        GameState g = m1();
        freighter(g, LEO, INFLATABLE, "b");
        ViewModel v = ViewModel.of(g);
        assertNotNull(v.freighterPlan);
        assertTrue(v.freighterPlan.ok);
        assertEquals(1, v.freighterPlan.net);
        assertNull(v.thrustOptions, "no Rocket");
        Movement.Plan pushed = (Movement.Plan) Rpc.call(g, "movement.freighterPlan", JsonParser.parseString("[{\"push\": true}]").getAsJsonArray());
        assertEquals(2, pushed.net);
        Rpc.call(g, "movement.startFreighter", JsonParser.parseString("[{\"push\": true}]").getAsJsonArray());
        assertEquals("freighter", g.move.craft);
        assertEquals(2, g.move.net);
        ViewModel mv = ViewModel.of(g);
        assertNull(mv.freighterPlan);
        assertFalse(mv.moveOptions.isEmpty());
        // Through JSON and back (the server stores the game as JSON).
        GameState back = com.hf4all.game.util.Json.read(com.hf4all.game.util.Json.write(g), GameState.class);
        assertEquals("freighter", back.move.craft);
        assertEquals(Boolean.TRUE, back.move.pushed);
        Movement.step(back, LEO_BURN, null);
        Movement.end(back);
        assertTrue(StateOps.hasMoved(back, "freighter"));
        // Rocket moves leave the new fields null.
    }

    @Test
    void theStackIsBuiltOfTheFreighterCardEvenWithCargoAtAnyPosition() {
        // The Freighter card need not be first in the stack.
        GameState g = m1();
        Stack s = Stack.at(LEO);
        s.cards.add(inst(g, WEAK, "w"));
        s.cards.add(inst(g, ZPINCH, "b"));
        cur(g).stacks.freighter = s;
        Movement.Plan pl = Movement.freighterPlan(g, null);
        assertTrue(pl.ok);
        assertEquals(1, pl.pivots);
        assertEquals(Movement.freighterPlan(g, null).name, "Z-Pinch D-T / 6Li Fusion");
        Movement.startFreighter(g, null);
        assertTrue(Movement.thrusterAlive(g));
        assertEquals(1, g.move.bonusPivots);
    }
}
