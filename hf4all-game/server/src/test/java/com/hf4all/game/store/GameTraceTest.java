package com.hf4all.game.store;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.hf4all.game.TestSupport;
import com.hf4all.game.api.GameService;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.Suggestion;
import com.hf4all.game.model.GameState;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The move trace: what the service writes beside a game, and that replaying it from the recorded config reproduces the game. */
class GameTraceTest {

    @TempDir Path dir;

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static JsonObject cfg() {
        return Json.parse("{\"seed\":5,\"cycles\":1,\"players\":[{\"crew\":\"CW\",\"name\":\"Ann\"},{\"crew\":\"CY\",\"face\":1}]}").getAsJsonObject();
    }

    @Test void recordsEveryStepAndReplaysToTheSameState() {
        GameStore store = new GameStore(dir);
        GameService svc = new GameService(store);
        JsonObject res = svc.create(cfg());
        String id = res.get("id").getAsString();
        int cur = res.getAsJsonObject("state").get("current").getAsInt();
        assertTrue(Files.isRegularFile(store.traceFile(id)), "the trace file is created with the game");

        svc.command(id, cur, null, "ops.income", new JsonArray());
        svc.command(id, null, null, "events.endTurn", new JsonArray());
        JsonObject r3 = svc.command(id, null, null, "ops.income", new JsonArray());
        assertTrue(r3.get("canUndo").getAsBoolean());
        JsonObject r4 = svc.undo(id, r3.get("version").getAsInt());
        // A batch of two commands is one step (one version).
        JsonArray batch = Json.parse("[{\"cmd\":\"ops.income\",\"args\":[]},{\"cmd\":\"events.endTurn\",\"args\":[]}]").getAsJsonArray();
        JsonObject r5 = svc.batch(id, null, r4.get("version").getAsInt(), batch);

        List<JsonObject> recs = GameTrace.read(store.traceFile(id));
        assertEquals(1 + 3 + 1 + 2, recs.size(), recs.toString());
        JsonObject head = recs.get(0);
        assertEquals(GameTrace.NEW_GAME, head.get("fn").getAsString());
        JsonObject c = head.getAsJsonArray("args").get(0).getAsJsonObject();
        assertEquals(5, c.get("seed").getAsLong());
        assertEquals(1, c.get("cycles").getAsInt());
        assertEquals("Ann", c.getAsJsonArray("players").get(0).getAsJsonObject().get("name").getAsString());
        assertEquals(1, c.getAsJsonArray("players").get(1).getAsJsonObject().get("face").getAsInt());
        assertTrue(c.get("modules").isJsonNull());
        assertEquals("human", head.getAsJsonObject("seats").get("0").getAsString());
        assertEquals("human", head.getAsJsonObject("seats").get("1").getAsString());

        JsonObject first = recs.get(1);
        assertEquals("ops.income", first.get("fn").getAsString());
        assertEquals(cur, first.get("seat").getAsInt());
        assertEquals("human", first.get("who").getAsString());
        assertEquals(2, first.get("version").getAsInt());
        assertEquals(cur, recs.get(2).get("seat").getAsInt(), "a hot-seat command without a seat records the deciding seat");
        assertEquals(3, recs.get(2).get("version").getAsInt());
        assertEquals(4, recs.get(3).get("version").getAsInt());
        assertEquals(GameTrace.UNDO, recs.get(4).get("fn").getAsString());
        assertEquals(5, recs.get(4).get("version").getAsInt());
        assertEquals(6, recs.get(5).get("version").getAsInt());
        assertEquals(6, recs.get(6).get("version").getAsInt());
        assertEquals("events.endTurn", recs.get(6).get("fn").getAsString());
        assertEquals(6, r5.get("version").getAsInt());

        GameState replayed = GameTrace.replay(recs);
        List<String> diff = TestSupport.diff(svc.export(id), Json.GSON.toJsonTree(replayed), 10);
        assertTrue(diff.isEmpty(), "replay differs: " + diff);
    }

    @Test void aRefusedCommandLeavesNoRecord() {
        GameStore store = new GameStore(dir);
        GameService svc = new GameService(store);
        String id = svc.create(cfg()).get("id").getAsString();
        try {
            svc.command(id, null, null, "ops.boost", Json.parse("[[{\"handIdx\":99}]]").getAsJsonArray());
        } catch (RuntimeException expected) { /* a rule error */ }
        assertEquals(1, GameTrace.read(store.traceFile(id)).size(), "only the origin record");
    }

    @Test void commandRecordCarriesTheBotsLabelAndTheSuggestions() {
        Suggestion s = new Suggestion("income", Cmd.of("ops.income"), 1.5, Map.of("aquas", 1.0, "tempo", 0.5));
        JsonObject bot = GameTrace.commandRecord(1, true, "events.endTurn", new JsonArray(), 7, "nothing better", null);
        assertEquals("bot", bot.get("who").getAsString());
        assertEquals("nothing better", bot.get("label").getAsString());
        assertFalse(bot.has("suggested"));
        JsonObject human = GameTrace.commandRecord(0, false, "ops.fundraise", new JsonArray(), 8, null, List.of(s));
        assertNull(human.get("label"));
        JsonObject sg = human.getAsJsonArray("suggested").get(0).getAsJsonObject();
        assertEquals("ops.income", sg.get("cmd").getAsString());
        assertEquals(1.5, sg.get("score").getAsDouble(), 1e-9);
        assertEquals(0.5, sg.getAsJsonObject("contributions").get("tempo").getAsDouble(), 1e-9);
        // The file round trip keeps every record as written.
        Path f = GameTrace.file(dir, "roundtrip");
        GameTrace.append(f, bot);
        GameTrace.append(f, human);
        List<JsonObject> back = GameTrace.read(f);
        assertEquals(List.of(bot, human), back);
    }

    @Test void deletingAGameRemovesItsTrace() {
        GameStore store = new GameStore(dir);
        GameService svc = new GameService(store);
        String id = svc.create(cfg()).get("id").getAsString();
        assertTrue(svc.delete(id));
        assertFalse(Files.exists(store.traceFile(id)));
    }
}
