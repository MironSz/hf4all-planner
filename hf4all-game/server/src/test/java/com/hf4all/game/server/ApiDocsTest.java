package com.hf4all.game.server;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.hf4all.game.Main;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.api.ViewModel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** API.md and GET /api/rpc stay honest (every registered command and query, every view field is documented) and the error / option semantics it promises hold. */
class ApiDocsTest {

    @TempDir Path saves;
    GameServer server;
    final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach void start() { server = new GameServer(0, Main.gameRoot(), saves); server.start(); }

    @AfterEach void stop() { server.stop(); }

    record Res(int status, JsonElement body) { JsonObject obj() { return body.getAsJsonObject(); } }

    Res call(String method, String path, String body) throws IOException, InterruptedException {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path));
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        JsonElement e = r.body().isEmpty() || !r.headers().firstValue("Content-Type").orElse("").contains("json") ? null : JsonParser.parseString(r.body());
        return new Res(r.statusCode(), e);
    }

    private static String apiMd() throws IOException { return Files.readString(Main.gameRoot().resolve("API.md")); }

    @Test
    void everyCommandAndQueryIsDocumentedInTheRpcListingAndInApiMd() throws Exception {
        String md = apiMd();
        JsonArray listing = call("GET", "/api/rpc", null).body().getAsJsonArray();
        Set<String> listed = new HashSet<>();
        for (JsonElement e : listing) {
            JsonObject o = e.getAsJsonObject();
            listed.add(o.get("name").getAsString());
            assertFalse(o.get("description").getAsString().isBlank(), o.get("name").getAsString() + " has no description in rpc-docs.tsv");
            assertFalse(o.get("args").getAsString().isBlank(), o.get("name").getAsString() + " has no argument list in rpc-docs.tsv");
        }
        List<String> missing = new ArrayList<>(), missingMd = new ArrayList<>();
        for (Rpc.Entry e : Rpc.all().values()) {
            if (e.kind() == Rpc.Kind.INTERNAL) { assertFalse(listed.contains(e.name()), "internal primitives are not part of the API"); continue; }
            if (!listed.contains(e.name())) missing.add(e.name());
            if (!md.contains("`" + e.name() + "`")) missingMd.add(e.name());
        }
        assertTrue(missing.isEmpty(), "registered in Rpc but not in GET /api/rpc (add a line to server/src/main/resources/rpc-docs.tsv): " + missing);
        assertTrue(missingMd.isEmpty(), "missing from API.md (run python tools/gen_api_md.py): " + missingMd);
        for (String name : listed) assertTrue(Rpc.get(name) != null, "documented but not registered: " + name);
    }

    @Test
    void everyViewFieldIsDocumentedInApiMd() throws Exception {
        String md = apiMd();
        List<String> missing = new ArrayList<>();
        for (Field f : ViewModel.class.getFields()) {
            if (Modifier.isStatic(f.getModifiers())) continue;
            if (!md.contains("`" + f.getName() + "`")) missing.add(f.getName());
        }
        assertTrue(missing.isEmpty(), "ViewModel fields missing from the View section of API.md: " + missing);
    }

    @Test
    void everyPendingTypeIsDocumentedInApiMd() throws Exception {
        String md = apiMd();
        for (String t : new String[] {"auction", "contractAuction", "budgetCuts", "glitchEvent", "padExplosion", "freighterDecom", "politicsTally", "politicsRepresent", "politicsMartial", "politicsInsure",
                "politicsLegacy", "politicsBaton", "politicsCubeSwap", "contractLate", "contractInsure", "contractDelegates", "contractColonyTax", "contractChipjack", "contractSwap", "contractDiscard",
                "contractWarden", "colonistQueue", "colonistRobots", "colonistFreeze", "colonistAge", "futureGrant", "starshipPassenger", "regimeChange"})
            assertTrue(md.contains("`" + t + "`"), "pending type " + t + " is not in API.md");
    }

    @Test
    void staticDataSetsAreServedAsJson() throws Exception {
        for (String n : new String[] {"cards", "map", "rules", "fuelrules"}) {
            Res r = call("GET", "/api/data/" + n, null);
            assertEquals(200, r.status(), n);
            assertTrue(r.body().isJsonObject(), n);
        }
        assertEquals(404, call("GET", "/api/data/secrets", null).status());
    }

    private static final String THREE = "[{\"crew\":\"CW\"},{\"crew\":\"CY\"},{\"crew\":\"CP\"}]";

    @Test
    void heroismCanBeSwitchedOffAndIsOnByDefaultWithThreePlayers() throws Exception {
        JsonObject on = call("POST", "/api/games", "{\"seed\":1,\"players\":" + THREE + "}").obj();
        assertTrue(on.getAsJsonObject("state").getAsJsonObject("config").get("heroism").getAsBoolean());
        assertFalse(on.getAsJsonObject("state").getAsJsonObject("heroism").entrySet().isEmpty(), "chits are set up");
        JsonObject off = call("POST", "/api/games", "{\"seed\":1,\"heroism\":false,\"players\":" + THREE + "}").obj();
        assertFalse(off.getAsJsonObject("state").getAsJsonObject("config").get("heroism").getAsBoolean());
        assertTrue(off.getAsJsonObject("state").getAsJsonObject("heroism").entrySet().isEmpty(), "no chits without heroism");
        Res award = call("POST", "/api/games/" + off.get("id").getAsString() + "/commands", "{\"cmd\":\"events.awardHeroism\",\"args\":[\"x\",0]}");
        assertEquals(422, award.status(), "nothing to award");
        // heroism: true cannot create chits for fewer than 3 players
        JsonObject two = call("POST", "/api/games", "{\"seed\":1,\"heroism\":true,\"players\":[{\"crew\":\"CW\"},{\"crew\":\"CY\"}]}").obj();
        assertFalse(two.getAsJsonObject("state").getAsJsonObject("config").get("heroism").getAsBoolean());
    }

    @Test
    void errorsAreReportedWithTheDocumentedStatuses() throws Exception {
        JsonObject g = call("POST", "/api/games", "{\"seed\":3,\"cycles\":1,\"players\":" + THREE + "}").obj();
        String id = g.get("id").getAsString();
        int cur = g.getAsJsonObject("state").get("current").getAsInt();
        String base = "/api/games/" + id + "/commands";
        assertEquals(404, call("GET", "/api/games/nosuchgame", null).status());
        assertEquals(400, call("POST", base, "{\"cmd\":\"ops.nonsense\",\"args\":[]}").status());
        assertEquals(400, call("POST", base, "{\"args\":[]}").status());
        assertEquals(400, call("POST", base, "not json").status());
        assertEquals(403, call("POST", base, "{\"cmd\":\"ops.income\",\"args\":[],\"seat\":" + ((cur + 1) % 3) + "}").status(), "wrong seat");
        assertEquals(409, call("POST", base, "{\"cmd\":\"ops.income\",\"args\":[],\"version\":99}").status(), "stale version");
        assertEquals(422, call("POST", base, "{\"cmd\":\"events.resolveBudgetCut\",\"args\":[0]}").status(), "no such decision");
        assertEquals(1, call("GET", "/api/games/" + id, null).obj().get("version").getAsInt(), "refused commands change nothing");
        assertEquals(200, call("POST", base, "{\"cmd\":\"ops.income\",\"args\":[],\"seat\":" + cur + ",\"version\":1}").status());
        // a batch is atomic: the second command is refused (one Operation a Turn), so the first is not applied either
        Res batch = call("POST", base, "{\"batch\":[{\"cmd\":\"events.endTurn\",\"args\":[]},{\"cmd\":\"ops.resolveAuction\",\"args\":[{},null]}]}");
        assertEquals(422, batch.status());
        assertEquals(2, call("GET", "/api/games/" + id, null).obj().get("version").getAsInt(), "the batch was not applied");
    }
}
