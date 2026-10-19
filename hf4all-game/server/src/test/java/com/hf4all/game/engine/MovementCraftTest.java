package com.hf4all.game.engine;

import com.google.gson.JsonParser;
import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.MoveState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The moving Spacecraft is a stack key (1A3, H1b): the Rocket by default, one move per Spacecraft per Turn. */
class MovementCraftTest {

    private static final String RE_SOLAR_MOTH = "CT048"; // no supports: always available

    @BeforeAll
    static void data() { TestSupport.data(); }

    private GameState gameWithRocket() {
        List<CardDb.Crew> crews = GameData.get().cards.crews();
        GameState g = StateOps.newGame(5, 4, List.of(new StateOps.PlayerConfig("A", crews.get(0).id, 0), new StateOps.PlayerConfig("B", crews.get(1).id, 0)));
        Player p = g.players.get(g.current);
        Stack s = Stack.at(GameData.get().map.leo);
        s.cards.add(CardInst.patent(RE_SOLAR_MOTH, "w", 8000));
        p.stacks.rocket = s;
        StateOps.syncRocketDry(p);
        FuelTrack.addFuel(s.fuel, 6, "water");
        return g;
    }

    @Test
    void aRocketMoveLeavesTheCraftKeyNullAndUsesTheTurnFlag() {
        GameState g = gameWithRocket();
        assertFalse(StateOps.hasMoved(g, "rocket"));
        Movement.start(g, 0, false, null);
        assertNull(g.move.craft, "a Rocket move keeps the wire format");
        assertEquals("rocket", Movement.craftKey(g.move));
        assertEquals(g.players.get(g.current).stacks.rocket, Movement.craftStack(g.players.get(g.current), g.move));
        Movement.end(g);
        assertTrue(g.turn.moved);
        assertNull(g.turn.movedCraft, "only a non-Rocket craft is listed there");
        assertTrue(StateOps.hasMoved(g, null));
        assertTrue(StateOps.hasMoved(g, "rocket"));
        Movement.Plan again = Movement.plan(g, 0, false, null);
        assertFalse(again.ok);
        assertEquals("your Rocket already moved this turn (H1b)", again.reason);
    }

    @Test
    void otherCraftAreCountedPerCraft() {
        GameState g = gameWithRocket();
        StateOps.markMoved(g, "freighter");
        assertTrue(StateOps.hasMoved(g, "freighter"));
        assertFalse(StateOps.hasMoved(g, "rocket"), "the Rocket's flag is its own");
        assertFalse(g.turn.moved);
        assertFalse(StateOps.hasMoved(g, "mobile1"));
        StateOps.markMoved(g, "freighter");
        assertEquals(List.of("freighter"), g.turn.movedCraft, "no duplicates");
        StateOps.markMoved(g, "rocket");
        assertTrue(g.turn.moved);
        assertEquals(List.of("freighter"), g.turn.movedCraft);
    }

    @Test
    void theCraftKeySurvivesACopyAndDefaultsToTheRocket() {
        MoveState m = new MoveState();
        assertEquals("rocket", Movement.craftKey(m));
        assertEquals("rocket", Movement.craftKey(null));
        m.craft = "freighter";
        assertEquals("freighter", Movement.craftKey(m));
        assertEquals("freighter", m.copy().craft);
    }

    @Test
    void anArgumentNamingNoSpacecraftThatCanMoveIsARuleError() {
        GameState g = gameWithRocket();
        assertEquals("rocket", Movement.resolveCraft(null));
        assertEquals("rocket", Movement.resolveCraft("rocket"));
        assertThrows(RuleError.class, () -> Movement.resolveCraft("out1"));
        assertThrows(RuleError.class, () -> Movement.plan(g, 0, false, null, "bogus"));
    }

    @Test
    void theRpcTakesAnOptionalTrailingCraftKey() {
        GameState g = gameWithRocket();
        Movement.Plan plain = (Movement.Plan) Rpc.call(g, "movement.plan", JsonParser.parseString("[0, false, null]").getAsJsonArray());
        Movement.Plan named = (Movement.Plan) Rpc.call(g, "movement.plan", JsonParser.parseString("[0, false, null, \"rocket\"]").getAsJsonArray());
        assertEquals(plain.net, named.net);
        assertEquals(plain.ok, named.ok);
        assertThrows(RuleError.class, () -> Rpc.call(g, "movement.plan", JsonParser.parseString("[0, false, null, \"bogus\"]").getAsJsonArray()));
        Rpc.call(g, "movement.start", JsonParser.parseString("[0, false, null, \"rocket\"]").getAsJsonArray());
        assertNull(g.move.craft);
    }
}
