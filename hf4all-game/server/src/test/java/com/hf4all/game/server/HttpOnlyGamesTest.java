package com.hf4all.game.server;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.hf4all.game.Main;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Complete games played through the HTTP JSON API only ({@link ApiBot}: no engine call, no registry call - a real server on a free port). Every game must reach its
 * end with scores, no command may be refused, and every open decision must offer a valid choice in the view.
 */
class HttpOnlyGamesTest {

    @TempDir Path saves;
    GameServer server;

    @BeforeEach
    void start() {
        server = new GameServer(0, Main.gameRoot(), saves);
        server.start();
    }

    @AfterEach
    void stop() { server.stop(); }

    private static final String CREWS = "[{\"crew\":\"CW\"},{\"crew\":\"CY\"},{\"crew\":\"CP\"}]";

    private static String cfg(int seed, int cycles, String crews, String modules, String extra) {
        return "{\"seed\":" + seed + ",\"cycles\":" + cycles + ",\"players\":" + crews + (modules == null ? "" : ",\"modules\":" + modules) + (extra == null ? "" : "," + extra) + "}";
    }

    private ApiBot play(String config, long botSeed, int players) {
        ApiBot bot = new ApiBot(server.port(), botSeed);
        bot.create(config);
        boolean over = bot.play(60_000);
        assertTrue(bot.errors.isEmpty(), "the bot's commands were refused: " + bot.errors.subList(0, Math.min(5, bot.errors.size())) + " ... last trace " + bot.trace.subList(Math.max(0, bot.trace.size() - 6), bot.trace.size()));
        assertTrue(over, "the game did not end within the request budget (" + bot.requests + " requests); sent " + bot.coverage());
        JsonObject go = bot.state().getAsJsonObject("gameOver");
        assertNotNull(go);
        JsonArray scores = go.getAsJsonArray("scores");
        assertEquals(players, scores.size(), "one score per player");
        assertEquals(players, go.getAsJsonArray("ranking").size());
        for (var s : scores) assertTrue(s.getAsJsonObject().has("total"));
        try {
            java.nio.file.Files.writeString(Path.of("target", "bot-coverage.txt"), config.substring(0, Math.min(90, config.length())) + " -> " + bot.requests + " requests " + bot.coverage() + System.lineSeparator(),
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
        } catch (java.io.IOException e) { /* diagnostics only */ }
        return bot;
    }

    @Test void coreGame() {
        ApiBot bot = play(cfg(7, 1, CREWS, null, null), 1, 3);
        assertTrue(bot.sent.containsKey("ops.bid"), "research auctions were bid seat by seat: " + bot.coverage());
        assertTrue(!bot.sent.containsKey("ops.resolveAuction"));
    }

    /** The open research auction over HTTP: only the seat whose turn it is may bid, the one-shot resolution is refused with a seat, the pending view shows the turn. */
    @Test void auctionsAreBidSeatBySeat() {
        ApiBot bot = new ApiBot(server.port(), 99);
        bot.create(cfg(21, 1, CREWS, null, null));
        int cur = bot.state().get("current").getAsInt();
        assertTrue(bot.send(cur, "ops.startAuction", "[\"thruster\"]"));
        JsonObject pd = bot.view().getAsJsonObject("pending");
        assertEquals(cur, pd.get("seat").getAsInt(), "the initiator opens");
        assertEquals("ops.bid", pd.get("cmd").getAsString());
        int other = (cur + 1) % 3;
        assertTrue(!bot.send(other, "ops.bid", "[0]"), "not their turn");
        assertTrue(bot.errors.remove(bot.errors.size() - 1).contains("403"));
        assertTrue(!bot.send(cur, "ops.resolveAuction", "[{\"" + cur + "\":0},null]"), "the one-shot resolution needs hot-seat play");
        assertTrue(bot.errors.remove(bot.errors.size() - 1).contains("403"));
        assertTrue(!bot.send(cur, "ops.pass", "[]"), "the initiator must open");
        assertTrue(bot.errors.remove(bot.errors.size() - 1).contains("422"));
        assertTrue(bot.send(cur, "ops.bid", "[0]"));
        JsonObject a = bot.view().getAsJsonObject("pending").getAsJsonObject("auction");
        int next = bot.view().getAsJsonObject("pending").get("seat").getAsInt();
        assertTrue(next != cur, "the next bidder's turn");
        assertEquals(0, a.get("best").getAsInt());
        // everybody else passes: the initiator wins at 0
        for (int guard = 0; guard < 5 && bot.view().has("pending") && !bot.view().get("pending").isJsonNull(); guard++) {
            int s2 = bot.view().getAsJsonObject("pending").get("seat").getAsInt();
            assertTrue(bot.send(s2, s2 == cur ? "ops.bid" : "ops.pass", s2 == cur ? "[0]" : "[]"));
        }
        assertTrue(!bot.view().has("pending") || bot.view().get("pending").isJsonNull());
        assertEquals(1, bot.state().getAsJsonArray("players").get(cur).getAsJsonObject().getAsJsonArray("hand").size() >= 1 ? 1 : 0);
        assertTrue(bot.errors.isEmpty(), bot.errors.toString());
    }

    @Test void module1() { play(cfg(8, 1, CREWS, "[\"m1\"]", null), 2, 3); }

    @Test void module2() { play(cfg(9, 1, CREWS, "[\"m2\"]", null), 3, 3); }

    @Test void module0() { play(cfg(10, 1, CREWS, "[\"m0\"]", null), 4, 3); }

    @Test void modules1And2() { play(cfg(11, 1, CREWS, "[\"m1\",\"m2\"]", null), 5, 3); }

    @Test void modules0And1And2() { play(cfg(12, 1, CREWS, "[\"m0\",\"m1\",\"m2\"]", null), 6, 3); }

    @Test void modules0And4() { play(cfg(13, 4, CREWS, "[\"m0\",\"m4\"]", null), 7, 3); }

    @Test void modules0And1And2And4() { play(cfg(14, 4, CREWS, "[\"m0\",\"m1\",\"m2\",\"m4\"]", null), 8, 3); }

    @Test void modules0And1And2And4WithFutures() { play(cfg(15, 6, CREWS, "[\"m0\",\"m1\",\"m2\",\"m4\"]", "\"futures\":true"), 9, 3); }

    @Test void futuresWithoutModule4() { play(cfg(16, 7, CREWS, "[\"m0\",\"m1\",\"m2\"]", "\"futures\":true"), 10, 3); }

    @Test void quickStart() { play(cfg(17, 3, CREWS, null, "\"quickStart\":true"), 11, 3); }

    @Test void soloCore() { play(cfg(18, 1, "[{\"crew\":\"CW\"}]", null, null), 12, 1); }

    @Test void soloModules0And4() { play(cfg(19, 4, "[{\"crew\":\"CW\"}]", "[\"m0\",\"m4\"]", null), 13, 1); }

    @Test void soloModules0And1And2And4() { play(cfg(20, 4, "[{\"crew\":\"CW\"}]", "[\"m0\",\"m1\",\"m2\",\"m4\"]", null), 14, 1); }
}
