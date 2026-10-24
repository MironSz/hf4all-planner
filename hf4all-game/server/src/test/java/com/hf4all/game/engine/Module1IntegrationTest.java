package com.hf4all.game.engine;

import com.google.gson.JsonParser;
import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A scripted Module 1 game through the real commands ({@code Rpc.call}, as the traces and the browser do): research a GW thruster and
 * a Freighter in auctions, ET produce both, refuel isotope, move the GW thruster with its afterburn, promote the Freighter at a
 * matching Colony, move the Freighter and a Mobile Factory, and build the Mars Space Elevator with FINAO. One Turn (= one year, a
 * single player) per Operation. The Factories, the Colony and the thruster's radiator are set up directly in the state.
 */
class Module1IntegrationTest {

    private static final String DIPOLE = "M1W158";     // GW thruster, V, 1 Therm, 2 - 0, +4 afterburn
    private static final String FREIGHTER = "M1F163";  // ANY; dome: a C Colony
    private static final String BUBBLE = "CD092";      // radiator, 2 Therms
    private static final String NEREUS = "333";        // V, size 1
    private static final String PHOBOS = "260";        // C, size 1: the Colony
    private static final String ARSIA = "341";         // C, the other end of the Mars elevator
    private static final String AEGIS = "350";         // size 1, next to the Lagrange Space by Ceres
    private static final String CERES_L = "354";

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static Object rpc(GameState g, String name, String json) { return Rpc.call(g, name, JsonParser.parseString(json).getAsJsonArray()); }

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

    /** End the Turn (a one-player game: the next year begins); the Sunspot event, if any, is a harmless Inspiration. */
    private static void nextYear(GameState g) {
        int year = g.year;
        while (g.year == year) {
            rig(g, 1);
            rpc(g, "events.endTurn", "[]");
        }
        assertEquals(year + 1, g.year);
        assertEquals(0, g.current);
        assertNull(g.pending);
        assertNull(g.turn.op, "a fresh Turn");
        assertFalse(g.turn.moved);
    }

    private static void onTop(GameState g, String deck, String id) {
        g.decks.get(deck).remove(id);
        g.decks.get(deck).add(0, id);
    }

    private static Site factory(GameState g, String node) {
        Site s = StateOps.site(g, node);
        s.claim = 0;
        s.factory = true;
        return s;
    }

    private static int handIdx(Player p, String id) {
        int i = p.hand.indexOf(id);
        assertTrue(i >= 0, id + " in the Hand");
        return i;
    }

    @Test
    void aScriptedModule1GameThroughTheRealCommands() {
        GameState g = StateOps.newGame(11, 4, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)), List.of("m1"));
        g.firstPlayer = 0;  // a solitaire game has no research auctions (V4c): two players, the second only passes
        g.current = 0;
        Player p = g.players.get(0);
        assertEquals(List.of("m1"), g.config.modules);
        assertTrue(g.decks.containsKey("gw") && g.decks.containsKey("freighter"));
        factory(g, NEREUS);
        factory(g, PHOBOS).colony = true;
        factory(g, ARSIA);
        factory(g, AEGIS);

        /* ---- year 1: the research auction for a GW thruster (I2) */
        onTop(g, "gw", DIPOLE);
        rpc(g, "ops.startAuction", "[\"gw\"]");
        assertEquals("auction", g.pending.type);
        rpc(g, "ops.resolveAuction", "[{\"0\": 0}, null]");
        assertNull(g.pending);
        assertTrue(p.hand.contains(DIPOLE));
        assertEquals("auction", g.turn.op);
        nextYear(g);

        /* ---- year 2: ... and for a Freighter */
        onTop(g, "freighter", FREIGHTER);
        rpc(g, "ops.startAuction", "[\"freighter\"]");
        rpc(g, "ops.resolveAuction", "[{\"0\": 0}, null]");
        assertTrue(p.hand.contains(FREIGHTER));
        nextYear(g);

        /* ---- year 3: ET produce the GW thruster at a V Factory (I8); it sets the iso-standard (1C-b) */
        rpc(g, "ops.etProduce", "[\"" + NEREUS + "\", " + handIdx(p, DIPOLE) + ", \"new\", null, null]");
        assertEquals(DIPOLE, p.stacks.out1.cards.get(0).id);
        assertEquals("b", p.stacks.out1.cards.get(0).side);
        assertEquals("V", p.isoStd);
        nextYear(g);

        /* ---- year 4: ET produce the Freighter (spectral type ANY) at the C Factory, into a new Freighter Stack (1Ba) */
        rpc(g, "ops.etProduce", "[\"" + PHOBOS + "\", " + handIdx(p, FREIGHTER) + ", \"freighter\", null, null]");
        assertNotNull(p.stacks.freighter);
        assertEquals(PHOBOS, p.stacks.freighter.node);
        assertEquals(FREIGHTER, p.stacks.freighter.cards.get(0).id);
        assertFalse(p.hand.contains(FREIGHTER));
        assertEquals(0, MobileFactory.cubes(g, p).size(), "an unpromoted Freighter makes no Mobile Factories");
        nextYear(g);

        /* ---- year 5: isotope refuel (I5, 1C1a), then the GW thruster moves with its afterburn (H3a, 1C2) */
        rpc(g, "actions.transfer", "[\"out1\", \"rocket\", [0], 0, 0]");
        assertEquals(DIPOLE, p.stacks.rocket.cards.get(0).id);
        assertNull(p.stacks.out1, "the emptied Outpost left the map");
        CardInst radiator = CardInst.patent(BUBBLE, "w", Operations.newUid(g));
        radiator.orient = "heavy";
        p.stacks.rocket.cards.add(radiator); // the thruster's 1 Therm (set up directly)
        StateOps.syncRocketDry(p);
        @SuppressWarnings("unchecked")
        List<Operations.RefuelOpt> refuels = (List<Operations.RefuelOpt>) rpc(g, "ops.refuelOptions", "[]");
        int iso = -1;
        for (int i = 0; i < refuels.size(); i++) if ("factory".equals(refuels.get(i).kind) && "isotope".equals(refuels.get(i).grade) && NEREUS.equals(refuels.get(i).node)) iso = i;
        assertTrue(iso >= 0, "an isotope refuel at the V Factory");
        rpc(g, "ops.refuel", "[" + iso + ", \"new\", false, null]");
        assertEquals(1, p.stacks.out1.isoFtsOr0());
        rpc(g, "actions.loadFuel", "[\"out1\", 1, \"isotope\"]");
        assertEquals("isotope", p.stacks.rocket.fuel.grade);
        assertTrue(FuelTrack.fuelSteps(p.stacks.rocket.fuel) >= 1);
        int steps = FuelTrack.fuelSteps(p.stacks.rocket.fuel);
        rpc(g, "movement.start", "[0, true, {}]");
        assertNotNull(g.move);
        assertEquals(Integer.valueOf(4), g.move.afterburnGain, "a GW afterburn gives its +X (1C2a)");
        assertTrue(FuelTrack.fuelSteps(p.stacks.rocket.fuel) < steps, "the afterburn burnt a fuel step");
        @SuppressWarnings("unchecked")
        List<Movement.MoveOption> opts = (List<Movement.MoveOption>) rpc(g, "movement.options", "[]");
        Movement.MoveOption first = opts.stream().filter(o -> o.legal && !Boolean.TRUE.equals(o.cantStop) && o.hazard == null && !GameDataNode.isSite(o.to)).findFirst().orElseThrow();
        rpc(g, "movement.step", "[\"" + first.to + "\", {}]");
        rpc(g, "movement.end", "[]");
        assertNull(g.move);
        assertEquals(first.to, p.stacks.rocket.node);
        assertTrue(g.turn.moved);
        nextYear(g);

        /* ---- year 6: promote the Freighter at the C Colony (1A5), then the Freighter and a Mobile Factory move (1B4, 1B6) */
        @SuppressWarnings("unchecked")
        List<Promotion.Opt> promos = (List<Promotion.Opt>) rpc(g, "ops.promoteOptions", "[]");
        assertEquals(1, promos.size());
        assertEquals(FREIGHTER, promos.get(0).card);
        assertEquals(PHOBOS, promos.get(0).node);
        rpc(g, "ops.promote", "[0, null]");
        assertEquals("p", p.stacks.freighter.cards.get(0).side);
        assertEquals(List.of("mfc:" + NEREUS, "mfc:" + ARSIA, "mfc:" + AEGIS), MobileFactory.cubes(g, p).stream().filter(c -> c.ok).map(c -> c.key).sorted().toList(),
                "the Factory cubes not under a Colony are Mobile Factories now");

        Movement.Plan fp = (Movement.Plan) rpc(g, "movement.freighterPlan", "[{}]");
        assertTrue(fp.ok, fp.reason);
        rpc(g, "movement.startFreighter", "[{}]");
        @SuppressWarnings("unchecked")
        List<Movement.MoveOption> fopts = (List<Movement.MoveOption>) rpc(g, "movement.options", "[]");
        Movement.MoveOption fo = fopts.stream().filter(o -> o.legal && !Boolean.TRUE.equals(o.cantStop) && o.hazard == null && !GameDataNode.isSite(o.to)).findFirst().orElseThrow();
        rpc(g, "movement.step", "[\"" + fo.to + "\", {}]");
        rpc(g, "movement.end", "[]");
        assertEquals(fo.to, p.stacks.freighter.node);
        assertTrue(StateOps.hasMoved(g, "freighter"));

        Movement.Plan mp = (Movement.Plan) rpc(g, "movement.mobilePlan", "[\"mfc:" + AEGIS + "\", {}]");
        assertTrue(mp.ok, mp.reason);
        rpc(g, "movement.startMobile", "[\"mfc:" + AEGIS + "\", {}]");
        rpc(g, "movement.step", "[\"" + CERES_L + "\", {}]");
        rpc(g, "movement.end", "[]");
        assertFalse(g.sites.get(AEGIS).factory, "lifting off its Claim abandoned the Factory (1B6c)");
        assertEquals(1, p.stacks.mobile.size());
        assertEquals(CERES_L, p.stacks.mobile.get(0).node);
        assertTrue(StateOps.hasMoved(g, p.stacks.mobile.get(0).id));
        nextYear(g);

        /* ---- year 7: the Epic Hazard builds the Mars Space Elevator with FINAO (1A6, 1B9) */
        int aquas = p.aquas;
        @SuppressWarnings("unchecked")
        List<Elevators.Opt> epics = (List<Elevators.Opt>) rpc(g, "ops.epicOptions", "[]");
        assertEquals(List.of("mars"), epics.stream().map(o -> o.elevator).toList());
        assertTrue(epics.get(0).units.stream().anyMatch(u -> u.key.equals("factory:" + ARSIA)));
        rpc(g, "ops.epicHazard", "[\"mars\", \"factory:" + ARSIA + "\", true]");
        assertEquals(List.of("mars"), g.elevators);
        assertEquals(aquas - Actions.finaoCost(g, p), p.aquas);
        assertEquals("epicHazard", g.turn.op);
        com.hf4all.game.model.Score s = (com.hf4all.game.model.Score) rpc(g, "events.score", "[0]");
        assertEquals(Integer.valueOf(10), s.elevator, "both Mars Factories (C, price 5 each with two of them) count double");
        assertEquals(Integer.valueOf(2), s.mobile, "the cube in space and the Freighter's big cube are Mobile Factories (1E2)");
    }

    /** Is the Space a Site (the first free Space of a route is not a landing)? */
    private static final class GameDataNode {
        static boolean isSite(String id) { return com.hf4all.game.data.GameData.get().map.isSite(id); }
    }
}
