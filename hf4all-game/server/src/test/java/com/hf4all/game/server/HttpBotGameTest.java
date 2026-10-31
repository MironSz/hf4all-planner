package com.hf4all.game.server;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.hf4all.game.Main;
import com.hf4all.game.TestSupport;
import com.hf4all.game.model.GameState;
import com.hf4all.game.store.GameTrace;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A human against the server's bot, through HTTP only: seat 1 is {@code bot:goal}, the human seat sends its commands and ends its Turns, the bot plays
 * its own Turns and decisions on the server's thread. The trace holds both seats' records and replays to the game's state.
 */
class HttpBotGameTest {

    @TempDir Path saves;
    GameServer server;
    final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void start() {
        server = new GameServer(0, Main.gameRoot(), saves);
        server.start();
    }

    @AfterEach
    void stop() { server.stop(); }

    record Res(int status, JsonElement body) {
        JsonObject obj() { return body.getAsJsonObject(); }
    }

    Res call(String method, String path, String body) throws IOException, InterruptedException {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path));
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        JsonElement e = r.body().isEmpty() || !r.headers().firstValue("Content-Type").orElse("").contains("json") ? null : JsonParser.parseString(r.body());
        return new Res(r.statusCode(), e);
    }

    Res cmd(String id, JsonObject game, int seat, String cmd, String argsJson) throws IOException, InterruptedException {
        return call("POST", "/api/games/" + id + "/commands", "{\"cmd\":\"" + cmd + "\",\"args\":" + argsJson + ",\"version\":" + game.get("version").getAsInt() + ",\"seat\":" + seat + "}");
    }

    static boolean has(JsonObject o, String k) { return o.has(k) && !o.get(k).isJsonNull(); }

    /** The seat that must act now (the open decision's seat, else the current player). */
    static int actor(JsonObject game) {
        JsonObject v = game.getAsJsonObject("view");
        if (has(v, "pending")) return v.getAsJsonObject("pending").get("seat").getAsInt();
        return game.getAsJsonObject("state").get("current").getAsInt();
    }

    /** Wait until the bot is done: the human's seat is up (or the game is over) and no bot thread runs. */
    JsonObject waitForHuman(String id, int human, long millis) throws IOException, InterruptedException {
        long end = System.currentTimeMillis() + millis;
        while (true) {
            JsonObject g = call("GET", "/api/games/" + id, null).obj();
            if (has(g, "botError")) throw new AssertionError("the bot stopped: " + g.get("botError").getAsString());
            boolean over = has(g.getAsJsonObject("state"), "gameOver");
            if ((over || actor(g) == human) && !g.get("botBusy").getAsBoolean()) return g;
            if (System.currentTimeMillis() > end) throw new AssertionError("the bot did not finish within " + millis + " ms: actor " + actor(g) + " version " + g.get("version"));
            Thread.sleep(150);
        }
    }

    @Test void humanAgainstTheGoalBot() throws Exception {
        String config = "{\"seed\":31,\"cycles\":7,\"modules\":[\"m0\",\"m1\",\"m2\"],\"futures\":true,\"players\":[{\"crew\":\"CW\",\"name\":\"Human\"},{\"crew\":\"CY\",\"bot\":\"goal\"}]}";
        Res created = call("POST", "/api/games", config);
        assertEquals(201, created.status(), String.valueOf(created.body()));
        JsonObject game = created.obj();
        String id = game.get("id").getAsString();
        assertEquals("goal", game.getAsJsonObject("bots").get("1").getAsString());
        assertTrue(game.get("botError").isJsonNull());

        // The human plays its Turns (income, end) and answers whatever decision waits for it, for a few years; the bot plays in between.
        int human = 0, humanTurns = 0, decisions = 0;
        List<String> refused = new ArrayList<>();
        while (humanTurns < 3) {
            game = waitForHuman(id, human, 120_000);
            JsonObject st = game.getAsJsonObject("state"), v = game.getAsJsonObject("view");
            if (has(st, "gameOver")) break;
            // A command for the bot's seat is refused.
            Res wrong = cmd(id, game, 1, "events.endTurn", "[]");
            assertEquals(403, wrong.status(), String.valueOf(wrong.body()));
            if (has(v, "pending")) {
                JsonObject pd = v.getAsJsonObject("pending");
                JsonArray choices = pd.getAsJsonArray("choices");
                JsonObject pick = choices.get(0).getAsJsonObject();
                for (JsonElement c : choices) if (c.getAsJsonObject().get("cmd").getAsString().endsWith(".pass")) pick = c.getAsJsonObject();
                Res r = cmd(id, game, human, pick.get("cmd").getAsString(), pick.get("args").toString());
                if (r.status() != 200) refused.add(pd.get("type").getAsString() + " " + pick + " -> " + r.body());
                decisions++;
                continue;
            }
            JsonObject t = st.getAsJsonObject("turn");
            if (!has(t, "op")) {
                String op = has(v, "politics") ? "ops.fundraise" : "ops.income"; // Module 0 replaces Income with the Fundraise
                Res r = cmd(id, game, human, op, "[]");
                if (r.status() != 200) refused.add(op + " -> " + r.body());
                else game = r.obj();
                if (has(game.getAsJsonObject("view"), "pending")) continue; // the Operation opened a decision (a tally of ours, a bid of the bot)
            }
            Res r = cmd(id, game, human, "events.endTurn", "[]");
            if (r.status() != 200) { refused.add("events.endTurn -> " + r.body() + " problems " + v.get("endTurnProblems")); break; }
            humanTurns++;
        }
        assertTrue(refused.isEmpty(), "the human's commands were refused: " + refused);
        game = waitForHuman(id, human, 120_000);
        assertTrue(game.getAsJsonObject("state").get("year").getAsInt() >= 2 || has(game.getAsJsonObject("state"), "gameOver"), "years passed: " + game.getAsJsonObject("state").get("year"));

        // The trace: the origin with both seats' roles, then the records of both seats.
        HttpResponse<String> tr = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + "/api/games/" + id + "/trace")).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, tr.statusCode());
        assertTrue(tr.headers().firstValue("Content-Disposition").orElse("").contains(".trace.jsonl"));
        List<JsonObject> recs = GameTrace.parse(tr.body());
        JsonObject head = recs.get(0);
        assertEquals(GameTrace.NEW_GAME, head.get("fn").getAsString());
        assertEquals("human", head.getAsJsonObject("seats").get("0").getAsString());
        assertEquals("bot:goal", head.getAsJsonObject("seats").get("1").getAsString());
        JsonObject cfg = head.getAsJsonArray("args").get(0).getAsJsonObject();
        assertEquals(31, cfg.get("seed").getAsLong());
        assertEquals(7, cfg.get("cycles").getAsInt());
        assertEquals(3, cfg.getAsJsonArray("modules").size());
        assertTrue(cfg.get("futures").getAsBoolean());
        long botRecs = recs.stream().skip(1).filter(r -> "bot".equals(r.get("who").getAsString())).count();
        long humanRecs = recs.stream().skip(1).filter(r -> "human".equals(r.get("who").getAsString())).count();
        assertTrue(botRecs > 0, "the bot's commands are in the trace");
        assertTrue(humanRecs >= 2L * humanTurns, "the human's commands are in the trace: " + humanRecs);
        for (JsonObject r : recs.subList(1, recs.size())) {
            assertEquals("bot".equals(r.get("who").getAsString()) ? 1 : 0, r.get("seat").getAsInt(), r.toString());
            assertTrue(r.has("version") && r.has("t") && r.has("args"), r.toString());
        }
        assertTrue(recs.stream().anyMatch(r -> "events.endTurn".equals(r.get("fn").getAsString()) && "bot".equals(r.get("who").getAsString())), "the bot ended a Turn");
        // The versions grow with the steps, both seats' alike.
        int last = 1;
        for (JsonObject r : recs.subList(1, recs.size())) { assertTrue(r.get("version").getAsInt() >= last, r.toString()); last = r.get("version").getAsInt(); }
        assertEquals(game.get("version").getAsInt(), last, "the last record carries the game's version");

        // Replaying the trace from its config reproduces the game.
        JsonObject exported = call("GET", "/api/games/" + id + "/export", null).obj();
        GameState replayed = GameTrace.replay(recs);
        List<String> diff = TestSupport.diff(exported, Json.GSON.toJsonTree(replayed), 10);
        assertTrue(diff.isEmpty(), "replay differs from the game: " + diff);

        // The saved-games list and the bot log know the bot.
        JsonArray list = call("GET", "/api/games", null).body().getAsJsonArray();
        assertEquals("goal", list.get(0).getAsJsonObject().getAsJsonObject("bots").get("1").getAsString());
        assertTrue(java.nio.file.Files.isRegularFile(saves.resolve(id + ".bot.log")), "the bot's decision log is written beside the game");
        assertFalse(decisions < 0);
        assertNotNull(game.getAsJsonObject("view"));
    }

    @Test void anUnknownBotKindIsRefused() throws Exception {
        Res r = call("POST", "/api/games", "{\"seed\":1,\"players\":[{\"crew\":\"CW\"},{\"crew\":\"CY\",\"bot\":\"nope\"}]}");
        assertEquals(422, r.status());
        assertTrue(r.obj().get("error").getAsString().contains("Unknown bot"));
    }
}
