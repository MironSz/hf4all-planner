package com.hf4all.game.history;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotGame;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.DecisionLog;
import com.hf4all.game.bot.GoalBot;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The game history of a headless bot game (the loop's setup: m0+m1+m2+m4, Futures, noIsobank, noPromotionImplants) to year 6: the recorder
 * changes nothing in the game, its Turn snapshots plus the trace replay the game exactly, the ids step, the events carry their keys.
 */
@Isolated("a bot game with its route caches: run alone, the parallel suite is near its 2g heap")
class HistoryTest {

    static final long SEED = 4242;
    static final int UNTIL = 6;

    @TempDir static Path tmp;
    static Path dir;
    static BotGame.Result recorded, plain;
    static HistoryStore store;

    static GameState newGame() {
        List<StateOps.PlayerConfig> ps = new ArrayList<>();
        for (String c : List.of("CW", "CY")) ps.add(new StateOps.PlayerConfig(null, c, 0));
        return StateOps.newGame(SEED, 7, ps, List.of("m0", "m1", "m2", "m4"), false, true, null, true, true, true);
    }

    @BeforeAll
    static void play() {
        TestSupport.data();
        BotParams params = BotParams.defaults();
        dir = tmp.resolve("hist-s" + SEED);
        GameRecorder rec = GameRecorder.of(dir, "hist-s" + SEED, SEED, "goal", params, null, null);
        recorded = BotGame.resume(newGame(), List.of(params), new DecisionLog(false), 400_000, Long.MAX_VALUE, UNTIL, GoalBot::new, rec);
        plain = BotGame.resume(newGame(), List.of(params), new DecisionLog(false), 400_000, Long.MAX_VALUE, UNTIL, GoalBot::new, null);
        store = new HistoryStore(tmp);
    }

    @Test
    void recordingChangesNothing() {
        // the plan lines carry wall-clock timings ("plan: 10 Turns in 4264 ms [...]"), different in every run
        assertEquals(plain.log().text().replaceAll("\\d+ ms", "N ms"), recorded.log().text().replaceAll("\\d+ ms", "N ms"), "the decision log with and without the recorder");
        assertEquals(Json.write(plain.state()), Json.write(recorded.state()), "the end state with and without the recorder");
    }

    @Test
    void turnSnapshotsPlusTheTraceReplayTheGame() {
        List<Integer> turns = store.turns("hist-s" + SEED);
        assertTrue(turns.size() >= 10, "a snapshot per Turn: " + turns);
        for (int i = 0; i + 1 < turns.size(); i++) {
            int t = turns.get(i);
            int n = store.commandsOf("hist-s" + SEED, t).size();
            String id = "hist-s" + SEED + ":" + t + (n == 0 ? "" : "." + n);
            assertEquals(store.stateJson("hist-s" + SEED + ":" + turns.get(i + 1)), Json.write(store.state(id)), "Turn " + t + " + its " + n + " commands = the next Turn's start");
        }
        int last = turns.get(turns.size() - 1);
        int n = store.commandsOf("hist-s" + SEED, last).size();
        assertEquals(Json.write(recorded.state()), Json.write(store.state("hist-s" + SEED + ":" + last + (n == 0 ? "" : "." + n))), "the last Turn + its commands = the end");
        assertEquals(Json.write(recorded.state()), store.stateJson("hist-s" + SEED + ":final"));
    }

    @Test
    void idsStepByTurnAndByCommand() {
        String g = "hist-s" + SEED;
        List<Integer> turns = store.turns(g);
        assertEquals(g + ":" + turns.get(1), store.next(g + ":" + turns.get(0), false));
        int n0 = store.commandsOf(g, turns.get(0)).size();
        assertTrue(n0 > 1, "the first Turn has commands");
        assertEquals(g + ":" + turns.get(0) + ".1", store.next(g + ":" + turns.get(0), true));
        assertEquals(g + ":" + turns.get(0) + "." + n0, store.prev(g + ":" + turns.get(1), true));
        assertEquals(g + ":" + turns.get(0), store.prev(g + ":" + turns.get(1), false));
        assertEquals(g + ":" + turns.get(1), store.next(g + ":" + turns.get(0) + "." + n0, true));
        assertNull(store.prev(g + ":" + turns.get(0), false));
        assertEquals(g + ":final", store.next(g + ":" + turns.get(turns.size() - 1), false));
        assertNull(store.next(g + ":final", false));
    }

    @Test
    void eventsCarryTheirKeys() throws Exception {
        List<JsonObject> evs = store.events("hist-s" + SEED, HistoryStore.Filter.all());
        Set<String> types = new java.util.HashSet<>();
        long seq = 0;
        for (JsonObject e : evs) {
            for (String k : List.of("gameId", "seq", "cmd", "turnNo", "year", "seat", "type")) assertTrue(e.has(k), k + " in " + e);
            assertEquals(++seq, e.get("seq").getAsLong());
            types.add(e.get("type").getAsString());
        }
        assertTrue(types.containsAll(Set.of("TurnStart", "YearStart", "Op", "Gw", "Ship")), "types " + types);
        List<JsonObject> y3 = store.events("hist-s" + SEED, new HistoryStore.Filter(Set.of("YearStart"), null, 3, 5));
        assertEquals(3, y3.size());
        JsonObject meta = store.meta("hist-s" + SEED);
        assertEquals(SEED, meta.get("seed").getAsLong());
        assertEquals(2, meta.getAsJsonArray("seats").size());
        assertNotNull(meta.getAsJsonArray("seats").get(0).getAsJsonObject().get("paramsHash").getAsString());
        assertEquals("hist-s" + SEED + ":0", meta.getAsJsonObject("start").get("stateId").getAsString());
        assertEquals(UNTIL, meta.getAsJsonObject("end").get("year").getAsInt());
        JsonObject stats = JsonParser.parseString(Files.readString(dir.resolve(HistoryStore.STATS))).getAsJsonObject();
        assertEquals(2, stats.getAsJsonArray("seats").size());
        for (String k : List.of("factories", "gw", "dirtside", "flights", "ship", "blackSides", "crewBurns", "colonistFree", "fundraise", "contracts", "ops"))
            assertTrue(stats.getAsJsonArray("seats").get(0).getAsJsonObject().has(k), k);
        assertEquals(2, HistoryCli.table(stats).size());
        assertFalse(Files.exists(dir.resolve(HistoryStore.TRACE_PLAIN)), "the trace is gzipped at the end");
    }
}
