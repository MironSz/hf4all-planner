package com.hf4all.game.engine;

import com.hf4all.game.TestSupport;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Dry and Wet Mass of a Rocket when water comes aboard: Aquas carried as Cargo (G1a: both chits move along the red
 * line), loaded as Fuel (G1b: only the Wet chit), Cargo FTs turned into Fuel and back (G2a/b: only the Dry chit), and
 * Fuel jettisoned (G1f: only the Wet chit, along the black line).
 */
class WaterMassTest {

    private static final String HALL_EFFECT = "CT045"; // mass 2

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState game() {
        List<CardDb.Crew> crews = GameData.get().cards.crews();
        return StateOps.newGame(11, 4, List.of(
                new StateOps.PlayerConfig("A", crews.get(0).id, 0),
                new StateOps.PlayerConfig("B", crews.get(1).id, 0)));
    }

    private static Stack rocketInLeo(GameState g) {
        Player p = g.players.get(g.current);
        Stack r = Stack.at(GameData.get().map.leo);
        r.cards.add(CardInst.patent(HALL_EFFECT, "w", 7000));
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        p.aquas = 20;
        return r;
    }

    private static int wetMass(Stack r) { return FuelTrack.stepToPos(r.fuel.wet).mass(); }

    @Test
    void aquasAsCargoMoveBothChits() {
        GameState g = game();
        Stack r = rocketInLeo(g);
        Actions.loadFuel(g, "leo", 4, "water");
        assertEquals(2, r.fuel.dry);
        assertEquals(6, wetMass(r));

        Actions.transfer(g, "leo", "rocket", List.of(), 3);
        assertEquals(3, r.ftsOr0());
        assertEquals(5, r.fuel.dry, "3 FTs of Cargo weigh 3 (G1a)");
        assertEquals(9, wetMass(r), "the Wet chit moves with the Dry chit (F2b)");
        assertEquals(5, StateOps.cargoMass(g.players.get(g.current), "rocket"));

        Actions.transfer(g, "rocket", "leo", List.of(), 2);
        assertEquals(3, r.fuel.dry);
        assertEquals(7, wetMass(r));
        assertEquals(20 - 4 - 3 + 2, g.players.get(g.current).aquas, "the 2 FTs become Aquas again");
    }

    @Test
    void aquasAsFuelMoveOnlyTheWetChit() {
        GameState g = game();
        Stack r = rocketInLeo(g);
        Actions.loadFuel(g, "leo", 3, "water");
        assertEquals(2, r.fuel.dry, "Fuel is not Cargo (G1b)");
        assertEquals(5, wetMass(r));
        assertEquals("water", r.fuel.grade);
        assertEquals(17, g.players.get(g.current).aquas);
    }

    @Test
    void cargoFtsTurnedIntoFuelMoveOnlyTheDryChit() {
        GameState g = game();
        Stack r = rocketInLeo(g);
        Actions.transfer(g, "leo", "rocket", List.of(), 4);
        assertEquals(6, r.fuel.dry);
        assertEquals(6, wetMass(r), "no Fuel yet: the Wet chit sits on the Dry chit");

        Actions.ftToFuel(g, 3);
        assertEquals(1, r.ftsOr0());
        assertEquals(3, r.fuel.dry, "the FTs leave the Cargo (G2a)");
        assertEquals(6, wetMass(r), "and their Mass stays as Fuel");

        Actions.fuelToFt(g, 2);
        assertEquals(3, r.ftsOr0());
        assertEquals(5, r.fuel.dry, "Fuel back into Cargo (G2b)");
        assertEquals(6, wetMass(r));
    }

    @Test
    void jettisonMovesOnlyTheWetChitAlongTheBlackLine() {
        GameState g = game();
        Stack r = rocketInLeo(g);
        Actions.loadFuel(g, "leo", 4, "water");
        int wet = r.fuel.wet;
        Actions.jettisonFuel(g, 1);
        assertEquals(wet - 1, r.fuel.wet, "one black-line step, also part of a Mass interval");
        assertEquals(2, r.fuel.dry);
    }
}
