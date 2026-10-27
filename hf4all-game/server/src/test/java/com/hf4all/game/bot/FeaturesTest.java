package com.hf4all.game.bot;

import com.hf4all.game.TestSupport;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.StateOps;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Layer 1: the normalized position. */
class FeaturesTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    static GameState game() {
        return StateOps.newGame(11, 7, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0), new StateOps.PlayerConfig("C", "CP", 0)),
                List.of("m0", "m1", "m2", "m4"), false, true);
    }

    @Test
    void theOpeningPosition() {
        GameState g = game();
        Features f = Features.of(g, 0);
        assertEquals(1, f.year);
        assertEquals(83, f.yearsLeft);
        assertEquals("blue", f.season);
        assertEquals(9, f.aquas, "one Aqua per patent deck: 6 core + gw + freighter + bernal");
        assertEquals(9, f.cash, "no cards to sell, no isotopes");
        assertEquals(0, f.patentHand);
        assertTrue(f.timepieceFree);
        assertFalse(f.hasHome);
        assertEquals("90", f.bankNode);
        assertNull(f.contract);
        assertEquals(1, f.cubesInUse + (g.firstPlayer == 0 ? -1 : 0), "the faction delegate (plus the Sunspot Cube for the 1st Player)");
        assertTrue(f.ships.isEmpty(), "the Crew in LEO is no spacecraft yet");
        assertFalse(f.budgetCutsNextYear, "year 2 is a blue Event Roll");
        assertEquals(2, f.rivalVp.size());
        assertNotNull(f.summary());
    }

    @Test
    void budgetCutsAreSeenAYearAhead() {
        GameState g = game();
        g.cyclePos = 2; // yellow, the next space (3) rolls an event in yellow
        assertTrue(Features.of(g, 0).budgetCutsNextYear);
        g.cyclePos = 3;
        assertFalse(Features.of(g, 0).budgetCutsNextYear);
    }

    @Test
    void aRocketWithTheCrewIsAShipWithAnEngineAndFuel() {
        GameState g = game();
        Player p = g.players.get(0);
        Stack r = Stack.at("90");
        r.cards.add(p.stacks.leo.cards.remove(0)); // the Crew
        r.cards.add(CardInst.patent("CT048", "w", 500)); // Re Solar Moth, no supports needed
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        FuelTrack.addFuel(r.fuel, 4, "water");
        Features f = Features.of(g, 0);
        Features.Ship s = f.ship("rocket");
        assertNotNull(s);
        assertTrue(s.hasCrew());
        assertEquals("90", s.node());
        assertTrue(s.atBank());
        assertEquals(1, s.dryMass(), "Crew 1 + Moth 0");
        assertTrue(s.fuelSteps() > 0);
        assertEquals(2, s.engines().size(), "the Crew's thrust triangle and the Moth's");
        assertTrue(s.bestNet() >= 10, "the Crew engine: 14 base, weight class applied: " + s.bestNet());
        assertEquals(s, f.crewShip());
        // The same features for a player who is not current come from a copy.
        Features other = Features.of(g, 0);
        g.current = 1;
        assertEquals(other.ship("rocket").bestNet(), Features.of(g, 0).ship("rocket").bestNet());
    }

    @Test
    void stockProjectionCountsFactoriesOfTheType() {
        GameState g = game();
        StateOps.site(g, "365").claim = 1; // Vesta, type V... whatever the board says
        StateOps.site(g, "365").factory = true;
        Features f = Features.of(g, 0);
        Features.Target t = f.targets.stream().filter(x -> x.node().equals("365")).findFirst().orElseThrow();
        assertEquals(1, t.claim());
        assertTrue(t.factory());
        assertEquals(8, t.stockNow(), "one Factory of the type: price 8 now");
        assertEquals(5, t.stockAfterOwnBuild(), "a second Factory of the type would make both 5");
    }
}
