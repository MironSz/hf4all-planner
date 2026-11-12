package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.bot.Simulator;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Stack;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 290 (expansion-13, ECO-05): seed 83235 g78 P1 Y60 - the Crew's Rocket at the Bank (80) with the kit for Vesta and the 6 water FTs the
 * FuelPump left aboard as cargo (Y51), Dry Mass 28 over the limit 23 (F2a). The network read the kit ship on its cards alone and asked the
 * flight every Turn to Y84; every trial was refused. Before the flight the FTs go back to the purse, and the Rocket flies.
 */
class FtCargoToPurseTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    @Test
    void theFtCargoThatGroundsTheRocketGoesBackToThePurseAtTheBank() {
        int me = 1;
        GameState g = Sim.asCurrent(Json.read(TestSupport.fixture("g78-s83235-y60-fts.json").toString(), GameState.class), me); // loop-games ECO-05: r-g78y48-288b/state-y60.json
        Stack r = g.players.get(me).stacks.rocket;
        assertEquals("80", r.node);
        assertEquals(6, r.ftsOr0());
        assertTrue(r.fuel.dry > FuelTrack.MAX_DRY_TO_MOVE, "grounded with the FTs: Dry Mass " + r.fuel.dry);
        assertNull(RocketKit.shipOf(g, me, "rocket", null), "no engine lifts the Rocket with its FTs");
        int aquas = g.players.get(me).aquas;
        Simulator sim = new Simulator(g, me, BotParams.defaults());
        assertTrue(FlightLeaf.ftsToPurse(sim, "rocket", 0), "the FTs unloaded: " + sim.lastRefusal());
        Stack after = sim.state().players.get(me).stacks.rocket;
        assertEquals(0, after.ftsOr0());
        assertEquals(aquas + 6, sim.state().players.get(me).aquas, "the FTs are Aquas in the Bank");
        assertTrue(after.fuel.dry <= FuelTrack.MAX_DRY_TO_MOVE, "Dry Mass " + after.fuel.dry);
        assertNotNull(RocketKit.shipOf(sim.state(), me, "rocket", null), "the Rocket flies");
        assertFalse(FlightLeaf.ftsToPurse(sim, "rocket", 0), "nothing more to unload");
    }
}
