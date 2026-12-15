package com.hf4all.game.bot;

import com.hf4all.game.TestSupport;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The engine's typed events reach an observer of the in-process channel, one batch per accepted command; copies never carry the buffer. */
@Isolated("a bot game with its route caches: run alone, the parallel suite is near its 2g heap")
class GameEventsTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    static GameState newGame() {
        List<StateOps.PlayerConfig> ps = new ArrayList<>();
        for (String c : List.of("CW", "CY")) ps.add(new StateOps.PlayerConfig(null, c, 0));
        return StateOps.newGame(7, 7, ps, List.of("m0", "m1", "m2", "m4"), false, true, null, true, true, true);
    }

    @Test
    void anObserverSeesTheEventsOfEveryAcceptedCommand() {
        List<Map<String, Object>> all = new ArrayList<>();
        int[] cmds = {0};
        GameObserver obs = (g, seat, c, evs) -> {
            cmds[0]++;
            assertNull(g.events, "the buffer is taken before the observer is told");
            all.addAll(evs);
        };
        BotParams p = BotParams.defaults();
        BotGame.Result r = BotGame.resume(newGame(), List.of(p), new DecisionLog(false), 400_000, Long.MAX_VALUE, 3, GoalBot::new, obs);
        assertEquals(r.commands() - r.log().refusals(), cmds[0], "every accepted command, no refused one");
        Set<String> types = new HashSet<>();
        int turns = 0, years = 0;
        for (Map<String, Object> e : all) {
            for (String k : List.of("turnNo", "year", "seat", "type")) assertTrue(e.containsKey(k), k + " in " + e);
            types.add((String) e.get("type"));
            if ("TurnStart".equals(e.get("type"))) turns++;
            if ("YearStart".equals(e.get("type"))) years++;
        }
        assertEquals(r.state().turnNo, turns, "a TurnStart for every Turn after the first");
        assertEquals(r.state().year - 1, years, "a YearStart for every year after the first");
        assertTrue(types.contains("Op"), "types " + types);
    }

    @Test
    void copiesAndUnobservedGamesEmitNothing() {
        GameState g = newGame();
        g.events = new ArrayList<>();
        GameState c = Json.copy(g, GameState.class);
        assertNull(c.events, "a copy has no buffer");
        assertFalse(Json.write(g).contains("\"events\""), "the buffer is not part of the state JSON");
        com.hf4all.game.api.Rpc.call(g, "events.endTurn", new com.google.gson.JsonArray());
        assertEquals("TurnStart", g.events.get(g.events.size() - 1).get("type"));
        com.hf4all.game.api.Rpc.call(c, "events.endTurn", new com.google.gson.JsonArray());
        assertNull(c.events);
    }
}
