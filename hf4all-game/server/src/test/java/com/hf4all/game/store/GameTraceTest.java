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
        JsonObject bot = GameTrace.commandRecord(1, true, "events.endTurn", new JsonArray(), 7, new GameTrace.Where(3, 2, null), "nothing better", null);
        assertEquals(3, bot.get("year").getAsInt());
        assertEquals(2, bot.get("turnNo").getAsInt());
        assertTrue(bot.get("pending").isJsonNull());
        assertEquals("bot", bot.get("who").getAsString());
        assertEquals("nothing better", bot.get("label").getAsString());
        assertFalse(bot.has("suggested"));
        JsonObject human = GameTrace.commandRecord(0, false, "ops.fundraise", new JsonArray(), 8, new GameTrace.Where(3, 3, "auction"), null, List.of(s));
        assertEquals("auction", human.get("pending").getAsString());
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

    /** Undo to an earlier record: the state is replayed from the trace, the abandoned branch stays in the file, the live line skips it. */
    @Test void undoToAnEarlierRecordReplaysTheTraceAndKeepsBothBranches() {
        GameStore store = new GameStore(dir);
        GameService svc = new GameService(store);
        JsonObject res = svc.create(cfg());
        String id = res.get("id").getAsString();
        JsonObject afterFirst = svc.command(id, null, null, "ops.income", new JsonArray());   // #1, version 2
        svc.command(id, null, null, "events.endTurn", new JsonArray());                     // #2, version 3
        svc.command(id, null, null, "ops.income", new JsonArray());                         // #3, version 4
        svc.command(id, null, null, "events.endTurn", new JsonArray());                     // #4, version 5
        JsonObject back = svc.undoTo(id, 5, 2);                                             // before #2: the first Turn after its income
        assertEquals(6, back.get("version").getAsInt());
        assertFalse(back.get("canUndo").getAsBoolean(), "the one-step history is cleared");
        List<String> same = TestSupport.diff(afterFirst.get("state"), back.get("state"), 10);
        assertTrue(same.isEmpty(), "the position before #2 is the one after #1: " + same);
        // Plays on differently: ends the Turn without the second income.
        svc.command(id, null, null, "events.endTurn", new JsonArray());                     // #6, version 7
        List<JsonObject> recs = GameTrace.read(store.traceFile(id));
        assertEquals(7, recs.size(), "nothing was deleted: origin, 4 commands, the undo, the new command");
        JsonObject undo = recs.get(5);
        assertEquals(GameTrace.UNDO, undo.get("fn").getAsString());
        assertEquals(2, undo.get("to").getAsInt());
        assertEquals(6, undo.get("version").getAsInt());
        assertEquals(List.of(1, 6), GameTrace.liveLine(recs));
        assertEquals("events.endTurn", recs.get(6).get("fn").getAsString());
        List<String> diff = TestSupport.diff(svc.export(id), Json.GSON.toJsonTree(GameTrace.replay(recs)), 10);
        assertTrue(diff.isEmpty(), "replay differs: " + diff);
        // The points: the live commands with where they were sent; #1 opens its Turn.
        List<GameTrace.Point> pts = GameTrace.points(recs);
        assertEquals(2, pts.size());
        assertEquals(1, pts.get(0).to());
        assertTrue(pts.get(0).turnStart());
        assertEquals(1, pts.get(0).year());
        assertFalse(pts.get(1).turnStart(), "the same Turn goes on");
        // An undone record cannot be undone to again; an undo record is no command.
        try { svc.undoTo(id, null, 3); throw new AssertionError("undo to an abandoned record"); } catch (RuntimeException expected) { assertTrue(expected.getMessage().contains("already undone"), expected.getMessage()); }
        try { svc.undoTo(id, null, 5); throw new AssertionError("undo to an undo"); } catch (RuntimeException expected) { assertTrue(expected.getMessage().contains("No command"), expected.getMessage()); }
        // Back to the very start (before #1) and the one-step undo afterwards interplay: the live line is empty, replay = the origin.
        svc.undoTo(id, null, 1);
        recs = GameTrace.read(store.traceFile(id));
        assertTrue(GameTrace.liveLine(recs).isEmpty());
        List<String> d0 = TestSupport.diff(svc.export(id), Json.GSON.toJsonTree(GameTrace.replay(recs)), 10);
        assertTrue(d0.isEmpty(), d0.toString());
    }

    @Test void deletingAGameRemovesItsTrace() {
        GameStore store = new GameStore(dir);
        GameService svc = new GameService(store);
        String id = svc.create(cfg()).get("id").getAsString();
        assertTrue(svc.delete(id));
        assertFalse(Files.exists(store.traceFile(id)));
    }
}
