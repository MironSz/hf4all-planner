package com.hf4all.game.server;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.hf4all.game.Main;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The prepared positions of the demo scenarios, played through HTTP only: every Operation / free action that the view offers is sent with the arguments the API
 * reference documents (the option index from the view's list), and the generic bot plays on from every scenario without a single refused command.
 */
class HttpOnlyScenarioTest {

    @TempDir Path saves;
    GameServer server;

    @BeforeEach void start() { server = new GameServer(0, Main.gameRoot(), saves); server.start(); }

    @AfterEach void stop() { server.stop(); }

    private ApiBot demo(String sc) {
        ApiBot b = new ApiBot(server.port(), 5);
        b.createDemo(sc);
        return b;
    }

    private static JsonArray arr(ApiBot b, String key) { return b.view().has(key) && !b.view().get(key).isJsonNull() ? b.view().getAsJsonArray(key) : new JsonArray(); }

    private void accepted(ApiBot b, String cmd, String args) {
        int before = b.version();
        assertTrue(b.send(b.state().get("current").getAsInt(), cmd, args), b.errors.toString());
        assertTrue(b.version() > before, cmd + " changed nothing");
    }

    @Test
    void everyDemoScenarioPlaysOnWithoutRefusals() {
        ApiBot lister = new ApiBot(server.port(), 1);
        JsonArray list = lister.call("GET", "/api/scenarios", null).body().getAsJsonArray();
        assertTrue(list.size() > 30);
        List<String> failures = new ArrayList<>();
        for (JsonElement e : list) {
            String id = e.getAsJsonObject().get("id").getAsString();
            ApiBot b = demo(id);
            b.play(100);
            if (!b.errors.isEmpty()) failures.add(id + ": " + b.errors.get(0));
        }
        assertTrue(failures.isEmpty(), "refused commands: " + failures);
    }

    @Test
    void operationsAreSentWithTheViewsOptionIndexes() {
        // Site refuel from the ISRU option of the Rocket
        ApiBot b = demo("op-refuel");
        JsonArray opts = arr(b, "refuelOptions");
        int i = -1;
        for (int k = 0; k < opts.size(); k++) { JsonObject o = opts.get(k).getAsJsonObject(); if ("isru".equals(o.get("kind").getAsString()) && o.get("key").isJsonPrimitive()) { i = k; break; } }
        assertTrue(i >= 0);
        accepted(b, "ops.refuel", "[" + i + ",\"" + opts.get(i).getAsJsonObject().get("key").getAsString() + "\",false,null]");
        assertEquals("refuel", b.state().getAsJsonObject("turn").get("op").getAsString());

        // prospect: option 0, its first target
        b = demo("op-prospect");
        JsonObject po = arr(b, "prospectOptions").get(0).getAsJsonObject();
        accepted(b, "ops.prospect", "[0,[\"" + po.getAsJsonArray("targets").get(0).getAsString() + "\"],false,[],[],false]");

        // industrialize
        b = demo("op-industrialize");
        JsonObject io = arr(b, "industrializeOptions").get(0).getAsJsonObject();
        accepted(b, "ops.industrialize", "[0," + io.getAsJsonArray("robos").get(0).getAsInt() + "," + io.getAsJsonArray("refs").get(0).getAsInt() + "]");

        // delivery
        b = demo("op-delivery");
        assertTrue(arr(b, "deliveryOptions").get(0).getAsJsonObject().get("affordable").getAsBoolean());
        accepted(b, "ops.deliver", "[0]");

        // promotion of a card that needs no owner's permission
        b = demo("m1-promote");
        JsonArray pro = arr(b, "promoteOptions");
        int pi = -1;
        for (int k = 0; k < pro.size(); k++) if (pro.get(k).getAsJsonObject().get("owner").isJsonNull()) { pi = k; break; }
        assertTrue(pi >= 0);
        accepted(b, "ops.promote", "[" + pi + ",null]");

        // anchoring the Home Bernal
        b = demo("m2-anchor");
        accepted(b, "ops.anchor", "[\"kalpana\",false,false,false]");

        // homesteading with the view's own choices
        b = demo("m2-colonists");
        JsonObject hs = b.view().getAsJsonObject("homestead");
        JsonObject card = hs.getAsJsonArray("cards").get(0).getAsJsonObject();
        accepted(b, "ops.homestead", "[\"" + card.get("key").getAsString() + "\"," + card.get("idx").getAsInt() + ",\"" + hs.getAsJsonArray("sites").get(0).getAsJsonObject().get("site").getAsString() + "\","
                + hs.getAsJsonArray("colonists").get(0).getAsJsonObject().get("uid").getAsInt() + "]");

        // mine revival
        b = demo("op-mine-revival");
        accepted(b, "ops.mineRevival", "[0,[]]");

        // a deal: Aquas to another player
        b = demo("deal");
        assertTrue(b.view().getAsJsonObject("canTrade").get("ok").getAsBoolean());
        int cur = b.state().get("current").getAsInt();
        int to = (cur + 1) % b.state().getAsJsonArray("players").size();
        accepted(b, "negotiation.giveAquas", "[" + cur + "," + to + ",1]");

        // the boost cost comes from the server's query
        b = demo("op-boost");
        JsonObject h0 = b.view().getAsJsonArray("hand").get(0).getAsJsonObject();
        assertNotNull(b.call("POST", "/api/games/" + b.id + "/query", "{\"cmd\":\"ops.boostCost\",\"args\":[[{\"handIdx\":" + h0.get("idx").getAsInt() + "}],false,null]}").obj().get("result"));
    }

    @Test
    void aHazardIsPaidWithFinaoThroughTheMoveOptions() {
        ApiBot b = demo("mv-hazard");
        int cur = b.state().get("current").getAsInt();
        JsonObject th = null;
        for (JsonElement e : arr(b, "thrustOptions")) if (e.getAsJsonObject().get("ok").getAsBoolean()) { th = e.getAsJsonObject(); break; }
        assertNotNull(th);
        accepted(b, "movement.start", "[" + th.get("idx").getAsInt() + ",false,null,null]");
        for (int step = 0; step < 12; step++) {
            JsonArray opts = arr(b, "moveOptions");
            String hazard = null, plain = null;
            for (JsonElement e : opts) {
                JsonObject o = e.getAsJsonObject();
                if (!o.get("legal").getAsBoolean() || (ApiBot.bool(o, "cantStop") && !ApiBot.bool(o, "canContinue"))) continue;
                if (ApiBot.has(o, "hazard") && !ApiBot.has(o, "factoryOwner")) hazard = o.get("to").getAsString();
                else if (!ApiBot.has(o, "hazard") && !ApiBot.has(o, "factoryOwner") && !ApiBot.has(o, "rocketplane")) plain = o.get("to").getAsString();
            }
            if (hazard != null) {
                int purse = b.view().getAsJsonObject("finao").get("purse").getAsInt(), cost = b.view().getAsJsonObject("finao").get("cost").getAsInt();
                assertTrue(purse >= cost, "FINAO is affordable in this scenario");
                assertTrue(b.send(cur, "movement.step", "[\"" + hazard + "\",{\"finao\":true}]"), b.errors.toString());
                assertTrue(b.view().getAsJsonObject("finao").get("purse").getAsInt() < purse, "FINAO was paid");
                assertFalse(b.state().getAsJsonArray("players").get(cur).getAsJsonObject().get("stacks").getAsJsonObject().get("rocket").isJsonNull(), "the Rocket survived");
                return;
            }
            if (plain == null) break;
            assertTrue(b.send(cur, "movement.step", "[\"" + plain + "\",{}]"), b.errors.toString());
        }
        throw new AssertionError("no hazard Space was offered within the move");
    }
}
