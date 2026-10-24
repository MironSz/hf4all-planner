package com.hf4all.game.engine;

import com.google.gson.JsonElement;
import com.hf4all.game.TestSupport;
import com.hf4all.game.api.ViewModel;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.GameState;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Module selection in the game config (1A2b game length, 1A8 no Delivery Operation). */
class ModulesTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static GameState game(int cycles, List<String> modules) {
        List<CardDb.Crew> crews = GameData.get().cards.crews();
        return StateOps.newGame(11, cycles, List.of(
                new StateOps.PlayerConfig("A", crews.get(0).id, 0),
                new StateOps.PlayerConfig("B", crews.get(1).id, 0)), modules);
    }

    /** The demo scenario "op-delivery": an affordable Delivery at Amelia's Factory. */
    private static GameState deliveryGame(List<String> modules) {
        GameState g = Scenarios.build("op-delivery");
        g.config.modules = modules;
        return g;
    }

    @Test
    void coreGameHasNoModules() {
        GameState g = game(4, null);
        assertNull(g.config.modules);
        assertFalse(StateOps.hasModule(g, "m1"));
        JsonElement modules = Json.GSON.toJsonTree(g).getAsJsonObject().getAsJsonObject("config").get("modules");
        assertTrue(modules == null || modules.isJsonNull(), "no non-null modules in the state JSON: " + modules);
        // An empty list is the same as none.
        assertNull(game(4, List.of()).config.modules);
    }

    @Test
    void module1GameStoresItsModule() {
        GameState g = game(4, List.of("m1"));
        assertEquals(List.of("m1"), g.config.modules);
        assertTrue(StateOps.hasModule(g, "m1"));
        assertFalse(StateOps.hasModule(g, "m2"));
        GameState back = Json.read(Json.write(g), GameState.class);
        assertEquals(List.of("m1"), back.config.modules);
        assertEquals("Unknown module m9.", assertThrows(RuleError.class, () -> game(4, List.of("m9"))).getMessage());
    }

    @Test
    void anyCombinationOfModules() {
        assertEquals(List.of("m2"), game(4, List.of("m2")).config.modules);
        GameState both = game(5, List.of("m2", "m1", "m2"));
        assertEquals(List.of("m1", "m2"), both.config.modules, "fixed order, no duplicates");
        assertTrue(StateOps.hasModule(both, "m1") && StateOps.hasModule(both, "m2"));
        assertEquals(5, both.seniority);
    }

    @Test
    void module1AllowsTheSixtyYearGame() {
        GameState g = game(5, List.of("m1"));
        assertEquals(5, g.config.cycles);
        assertEquals(5, g.seniority);
    }

    @Test
    void deliveryIsRefusedWithModule1() {
        GameState g = deliveryGame(List.of("m1"));
        assertTrue(Operations.deliveryOptions(g).isEmpty());
        RuleError e = assertThrows(RuleError.class, () -> Operations.deliver(g, 0));
        assertEquals("The delivery operation is not used with Module 1 (1A8).", e.getMessage());
        assertNull(g.turn.op, "nothing was spent");
        ViewModel.Avail avail = ViewModel.of(g).ops.get("delivery");
        assertFalse(avail.ok());
        assertEquals(e.getMessage(), avail.why());
    }

    @Test
    void deliveryStillWorksInTheCoreGame() {
        GameState g = deliveryGame(null);
        assertTrue(Operations.deliveryOptions(g).stream().anyMatch(o -> o.affordable));
        assertTrue(ViewModel.of(g).ops.get("delivery").ok());
        Operations.deliver(g, 0);
        assertEquals("delivery", g.turn.op);
    }
}
