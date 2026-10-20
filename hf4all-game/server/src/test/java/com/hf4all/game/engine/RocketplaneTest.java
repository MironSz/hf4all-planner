package com.hf4all.game.engine;

import com.hf4all.game.TestSupport;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.LogEntry;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Acetylene Rocketplane Liftoff (H6c): factory-assist into one lander burn from an Atmospheric Site. */
class RocketplaneTest {

    private static final String VENUS_AEROSTAT = "35";  // Atmospheric, size 11, Push Site
    private static final String VENUS_LANDER = "1484";  // the lander burn above it
    private static final String LUNA = "115";           // Luna: Shackleton polar rim, size 9, no atmosphere
    private static final String LUNA_LANDER = "111";    // its lander burn
    private static final String PULSED_PLASMOID = "CT047:b"; // Solar-Powered, thrust 3, fuel 1, no supports
    private static final String RE_SOLAR_MOTH = "CT048";      // Solar-Powered, thrust 3, afterburn 2 steps

    private int uid = 9000;

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState game() {
        List<CardDb.Crew> crews = GameData.get().cards.crews();
        return StateOps.newGame(11, 4, List.of(
                new StateOps.PlayerConfig("A", crews.get(0).id, 0),
                new StateOps.PlayerConfig("B", crews.get(1).id, 0),
                new StateOps.PlayerConfig("C", crews.get(2).id, 0)));
    }

    /** The current player's Rocket (one thruster, `cargo` FTs, `tanks` of water) on their own Factory Site, Outpost 1 there with `fts`. */
    private Stack rocketOn(GameState g, String site, String thruster, int cargo, int tanks, int fts) {
        Player p = g.players.get(g.current);
        Site s = StateOps.site(g, site);
        s.claim = p.idx;
        s.factory = true;
        Stack r = Stack.at(site);
        boolean black = thruster.endsWith(":b");
        r.cards.add(CardInst.patent(thruster.replace(":b", ""), black ? "b" : "w", uid++));
        if (cargo > 0) r.fts = cargo;
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        FuelTrack.addFuel(r.fuel, tanks, "water");
        if (fts > 0) {
            Stack o = Stack.at(site);
            o.fts = fts;
            p.stacks.out1 = o;
        }
        return r;
    }

    private static Movement.MoveOption option(GameState g, String to) {
        for (Movement.MoveOption o : Movement.options(g)) if (o.to.equals(to)) return o;
        throw new AssertionError("no route to " + to);
    }

    private static int wetMass(Stack r) { return FuelTrack.stepToPos(r.fuel.wet).mass(); }

    private static boolean logged(GameState g, String text) {
        for (LogEntry e : g.log) if (e.text.contains(text)) return true;
        return false;
    }

    @Test
    void rocketplaneEntersTheLanderBurnForTwiceTheWetMassInFts() {
        GameState g = game();
        Player p = g.players.get(g.current);
        Stack r = rocketOn(g, VENUS_AEROSTAT, PULSED_PLASMOID, 0, 3, 30);
        int cost = 2 * wetMass(r), dry = r.fuel.dry;
        Movement.start(g, 0, false, null);
        assertTrue(g.move.net <= 11, "a powered liftoff is impossible");

        Movement.MoveOption o = option(g, VENUS_LANDER);
        assertTrue(o.legal, o.reason);
        assertEquals(cost, o.rocketplane);
        assertTrue(Boolean.TRUE.equals(o.factoryLiftoff));
        assertFalse(Boolean.TRUE.equals(o.hazardRoll), "a Push Factory gives the Powersat: no Hazard Roll");
        int wetStep = r.fuel.wet;
        Movement.step(g, VENUS_LANDER, new Movement.StepChoices());
        assertEquals(30 - cost, p.stacks.out1.ftsOr0());
        assertEquals(dry, r.fuel.dry, "the FTs are burnt, not loaded");
        assertEquals(wetStep, r.fuel.wet);
        assertTrue(logged(g, "acetylene rocketplane"));
    }

    @Test
    void theCostIsTheWetMassBeforeTheAfterburn() {
        GameState g = game();
        Stack r = rocketOn(g, VENUS_AEROSTAT, RE_SOLAR_MOTH, 0, 3, 40);
        int cost = 2 * wetMass(r);
        Movement.start(g, 0, true, null);
        assertTrue(2 * wetMass(r) < cost, "the afterburn burnt fuel");
        assertEquals(cost, option(g, VENUS_LANDER).rocketplane);
    }

    @Test
    void withoutEnoughFtsAtTheSiteTheLanderBurnIsClosed() {
        GameState g = game();
        rocketOn(g, VENUS_AEROSTAT, PULSED_PLASMOID, 0, 3, 3);
        Movement.start(g, 0, false, null);
        Movement.MoveOption o = option(g, VENUS_LANDER);
        assertFalse(o.legal);
        assertTrue(o.reason.contains("acetylene rocketplane needs"), o.reason);
    }

    @Test
    void theOutpostsPayFirstThenTheRocketsCargo() {
        GameState g = game();
        Player p = g.players.get(g.current);
        Stack r = rocketOn(g, VENUS_AEROSTAT, PULSED_PLASMOID, 4, 1, 0);
        Movement.start(g, 0, false, null);
        int cost = Movement.rocketplaneCost(p, g.move);
        Stack o = Stack.at(VENUS_AEROSTAT);
        o.fts = cost - 2;
        p.stacks.out1 = o;
        int dry = r.fuel.dry;
        assertTrue(option(g, VENUS_LANDER).legal);
        Movement.step(g, VENUS_LANDER, new Movement.StepChoices());
        assertNull(p.stacks.out1, "the emptied Outpost is removed");
        assertEquals(2, r.ftsOr0(), "2 of the Rocket's 4 cargo FTs paid the rest");
        assertEquals(dry - 2, r.fuel.dry, "and its Dry Mass dropped with them");
    }

    @Test
    void anAirlessSiteKeepsTheHighGravityLimit() {
        GameState g = game();
        rocketOn(g, LUNA, PULSED_PLASMOID, 0, 3, 40);
        Movement.start(g, 0, false, null);
        assertTrue(g.move.net <= 9);
        Movement.MoveOption o = option(g, LUNA_LANDER);
        assertFalse(o.legal);
        assertTrue(o.reason.contains("cannot enter a lander burn"), o.reason);
    }
}
