package com.hf4all.game.bot;

import com.hf4all.game.TestSupport;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Movement;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.LogEntry;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.SimHooks;
import com.hf4all.game.model.Stack;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The dry simulation: the real engine on a copy with no Event Rolls, best-outcome dice and frozen rivals. */
class SimulatorTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    @Test
    void tenFundraisingTurnsRunTenYearsWithoutEvents() {
        GameState g = FeaturesTest.game();
        int me = g.current;
        String before = Json.write(g);
        Simulator sim = new Simulator(g, me, BotParams.defaults());
        List<String> tallies = new ArrayList<>();
        sim.setDecider(pv -> {
            if ("politicsTally".equals(pv.type())) tallies.add(pv.type());
            return new Cmd(pv.cmd(), Json.GSON.toJsonTree(pv.options().get(0)).getAsJsonArray(), null, null);
        });
        for (int t = 0; t < 10; t++) {
            assertTrue(sim.exec(Cmd.of("ops.fundraise", (Object) null)), "fundraise in year " + sim.state().year + ": " + sim.lastRefusal());
            sim.endTurn();
            assertEquals(me, sim.state().current);
            assertNull(sim.state().pending, "every decision, our tallies too, is resolved");
        }
        assertFalse(tallies.isEmpty(), "our Fundraise opens tallies, answered by the decider");
        assertEquals(10, sim.turnsElapsed());
        assertEquals(10, sim.yearsElapsed());
        assertEquals(before, Json.write(g), "the real game is untouched");
        for (LogEntry e : sim.state().log) assertFalse(e.text.startsWith("Event:"), "no event in the simulation: " + e.text);
        assertTrue(sim.state().log.stream().anyMatch(e -> e.text.equals("Event Roll skipped (simulation).")));
    }

    @Test
    void aHazardIsPassedWithItsRiskRecordedAndTheRngUntouched() {
        // The Crew's Rocket with fuel on a Space next to 98 (an aerobrake Hazard), stepping into the hazard without FINAO.
        GameState g = null;
        Simulator sim = null;
        Movement.MoveOption hazard = null;
        int me = 0;
        BotParams gambler = BotParams.defaults();
        gambler.hazard.maxPWithoutFinao = 1.0; // the Simulator checks the invariants: allow the roll without FINAO
        for (String start : GameData.get().map.adj("98")) {
            g = FeaturesTest.game();
            me = g.current;
            Player p = g.players.get(me);
            Stack r = Stack.at(start);
            r.cards.add(p.stacks.leo.cards.remove(0));
            p.stacks.rocket = r;
            StateOps.syncRocketDry(p);
            FuelTrack.addFuel(r.fuel, 10, "water");
            sim = new Simulator(g, me, gambler);
            if (!sim.exec(Cmd.of("movement.start", 0, false))) continue;
            for (Movement.MoveOption o : Movement.options(sim.state())) if (o.legal && o.hazard != null) { hazard = o; break; }
            if (hazard != null) break;
        }
        assertNotNull(hazard, "a legal hazard step from a Space next to 98");
        GameState c = sim.state();
        long rng = c.rng;
        int cards = c.players.get(me).stacks.rocket.cards.size();
        assertTrue(sim.exec(Cmd.of("movement.step", hazard.to, Map.of())), sim.lastRefusal());
        c = sim.state();
        assertEquals(rng, c.rng, "the simulated die does not advance the RNG");
        assertNotNull(c.players.get(me).stacks.rocket, "the stack survives the Hazard Roll");
        assertEquals(cards, c.players.get(me).stacks.rocket.cards.size());
        assertEquals(1, sim.risks().size(), "one roll recorded: " + sim.risks());
        SimHooks.RiskEntry risk = sim.risks().get(0);
        assertTrue(risk.label().startsWith("Hazard Roll"), risk.label());
        assertEquals(1.0 / 6, risk.pFail(), 1e-9);
        assertEquals(5.0 / 6, sim.pSuccess(), 1e-9);
        assertTrue(c.log.stream().anyMatch(e -> e.text.contains("rolled 6 (simulated)")));
    }

    @Test
    void aWonTopCardIsKnownTheNextOneIsGeneric() {
        GameState g = FeaturesTest.game();
        int me = g.current;
        Simulator sim = new Simulator(g, me, BotParams.defaults());
        String top = g.decks.get("thruster").get(0);
        String second = g.decks.get("thruster").get(1);
        assertTrue(sim.exec(Cmd.of("ops.startAuction", "thruster")), sim.lastRefusal());
        sim.resolvePending();
        assertTrue(sim.state().players.get(me).hand.contains(top), "won at 0: " + sim.state().players.get(me).hand);
        assertFalse(sim.isGeneric(top), "the visible top card");
        sim.endTurn();
        assertTrue(sim.exec(Cmd.of("ops.startAuction", "thruster")), sim.lastRefusal());
        sim.resolvePending();
        assertTrue(sim.state().players.get(me).hand.contains(second), "the second card: " + sim.state().players.get(me).hand);
        assertTrue(sim.isGeneric(second), "a card under the visible top is generic");
        assertFalse(g.players.get(me).hand.contains(top), "the real game is untouched");
    }

    @Test
    void theRealStateHasNoSimField() {
        GameState g = FeaturesTest.game();
        assertFalse(Json.write(g).contains("\"sim\""));
        GameState c = Simulator.copyFor(g, 0);
        assertNotNull(c.sim);
        assertFalse(Json.write(c).contains("\"sim\""), "transient: a copy does not serialize its hooks either");
    }
}
