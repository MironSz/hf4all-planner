package com.hf4all.game.server;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.hf4all.game.Main;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The bot game of the title screen: POST /api/games/bots and the /bots endpoints of a game, on a real server. */
class BotGameApiTest {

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

    record Res(int status, JsonObject body) {}

    Res call(String method, String path, String body) throws IOException, InterruptedException {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path));
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        JsonElement e = JsonParser.parseString(r.body());
        return new Res(r.statusCode(), e.isJsonObject() ? e.getAsJsonObject() : null);
    }

    /** Poll the bots of game {@code id} until {@code done} holds (or fail after {@code seconds}). */
    JsonObject await(String id, int seconds, Predicate<JsonObject> done) throws Exception {
        long end = System.currentTimeMillis() + seconds * 1000L;
        while (true) {
            JsonObject st = call("GET", "/api/games/" + id + "/bots", null).body();
            if (done.test(st)) return st;
            assertTrue(System.currentTimeMillis() < end, "Timed out; bots: " + st);
            Thread.sleep(200);
        }
    }

    @Test
    void twoBotsPlayAndStop() throws Exception {
        Res created = call("POST", "/api/games/bots", "{\"seed\":7,\"delayMs\":0}");
        assertEquals(201, created.status());
        JsonObject g = created.body();
        String id = g.get("id").getAsString();
        JsonObject state = g.getAsJsonObject("state");
        assertEquals(2, state.getAsJsonArray("players").size());
        JsonObject cfg = state.getAsJsonObject("config");
        assertEquals(7, cfg.get("cycles").getAsInt());
        assertEquals("[\"m0\",\"m1\",\"m2\"]", cfg.getAsJsonArray("modules").toString());
        assertTrue(cfg.get("futures").getAsBoolean());
        assertTrue(cfg.get("noPadExplosion").getAsBoolean());
        assertEquals(7, state.get("seed").getAsLong());
        assertTrue(g.getAsJsonObject("botRun").get("running").getAsBoolean());

        // The bots move on their own: the version climbs with nobody sending commands.
        JsonObject st = await(id, 120, s -> s.get("version").getAsInt() > 1 && s.get("acts").getAsInt() > 0);
        assertFalse(st.has("error"), () -> "bot error: " + st);

        // While they play, nobody else moves in the game.
        assertEquals(409, call("POST", "/api/games/" + id + "/commands", "{\"cmd\":\"events.endTurn\",\"args\":[]}").status());
        assertEquals(409, call("POST", "/api/games/" + id + "/undo", "{}").status());
        assertEquals(409, call("POST", "/api/games/" + id + "/bots/start", "{}").status());

        // Stop: they finish their act, then the game stands still and is saved.
        assertEquals(200, call("POST", "/api/games/" + id + "/bots/stop", "{}").status());
        JsonObject stopped = await(id, 120, s -> !s.get("running").getAsBoolean());
        assertFalse(stopped.has("error"), () -> "bot error: " + stopped);
        int version = stopped.get("version").getAsInt();
        Thread.sleep(500);
        assertEquals(version, call("GET", "/api/games/" + id + "/bots", null).body().get("version").getAsInt());
        assertTrue(JsonParser.parseString(Files.readString(saves.resolve(id + ".json"))).getAsJsonObject().get("botGame").getAsBoolean(), "saved as a bot game");
        assertTrue(Files.isRegularFile(saves.resolve(id + "-bots.log")));
        assertNotEquals(409, call("POST", "/api/games/" + id + "/commands", "{\"cmd\":\"events.endTurn\",\"args\":[]}").status(), "stopped bots let a person move");

        // Play on: new bots take over from where the game stands.
        Res again = call("POST", "/api/games/" + id + "/bots/start", "{\"delayMs\":0}");
        assertEquals(200, again.status());
        assertTrue(again.body().getAsJsonObject("botRun").get("running").getAsBoolean());
        call("POST", "/api/games/" + id + "/bots/stop", "{}");
        JsonObject asked = await(id, 120, s -> !s.get("running").getAsBoolean());
        assertFalse(asked.has("unwatched"), "a Stop asked for is not a closed tab");
    }

    @Test
    void closingTheTabStopsTheBots() throws Exception {
        String id = call("POST", "/api/games/bots", "{\"seed\":11,\"delayMs\":0}").body().get("id").getAsString();
        // The watching tab closes (its sendBeacon): the bots stop after their act, marked unwatched.
        assertEquals(200, call("POST", "/api/games/" + id + "/bots/leave", "").status());
        JsonObject left = await(id, 120, s -> !s.get("running").getAsBoolean());
        assertTrue(left.get("unwatched").getAsBoolean());
        assertFalse(left.has("error"), () -> "bot error: " + left);
        // The next browser that opens the game lets new bots play on; a later Stop wins over a later leave.
        assertEquals(200, call("POST", "/api/games/" + id + "/bots/start", "{\"delayMs\":0}").status());
        call("POST", "/api/games/" + id + "/bots/stop", "{}");
        call("POST", "/api/games/" + id + "/bots/leave", "");
        assertFalse(await(id, 120, s -> !s.get("running").getAsBoolean()).has("unwatched"));
    }

    @Test
    void onlyABotGameTakesBots() throws Exception {
        Res created = call("POST", "/api/games", "{\"seed\":42,\"cycles\":1,\"players\":[{\"crew\":\"CW\",\"face\":0},{\"crew\":\"CP\",\"face\":0}]}");
        String id = created.body().get("id").getAsString();
        assertFalse(created.body().has("botRun"));
        assertEquals(409, call("POST", "/api/games/" + id + "/bots/start", "{}").status());
        assertFalse(call("GET", "/api/games/" + id + "/bots", null).body().get("running").getAsBoolean());
    }
}
