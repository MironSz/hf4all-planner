package com.hf4all.game.server;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

/**
 * A deterministic player that talks to the game server over HTTP and JSON only: it creates a game, then from each response's {@code state} and {@code view}
 * (and the static data sets of {@code GET /api/data/...}) resolves any open decision with {@code view.pending}, sometimes boosts / researches / sells / fundraises /
 * auctions / builds a Rocket and flies it, and ends its Turn, until the game is over. It never calls the engine: everything it knows comes from the API.
 * Every command it sends must be accepted (HTTP 200); {@link #errors} counts the ones that were not.
 */
final class ApiBot {

    final String base;
    final HttpClient http = HttpClient.newHttpClient();
    final Random rnd;
    final Map<String, Integer> sent = new TreeMap<>();
    final List<String> errors = new ArrayList<>();
    final List<String> trace = new ArrayList<>();

    String id;
    JsonObject resp;          // the last {id, version, state, view, events}
    JsonObject cards;         // GET /api/data/cards
    int requests;

    ApiBot(int port, long seed) {
        this.base = "http://127.0.0.1:" + port;
        this.rnd = new Random(seed);
    }

    /* ------------------------------------------------------------------ HTTP */

    record Res(int status, JsonElement body) {
        JsonObject obj() { return body.getAsJsonObject(); }
    }

    Res call(String method, String path, String body) {
        try {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path));
            b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
            HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
            requests++;
            JsonElement e = r.body().isEmpty() || !r.headers().firstValue("Content-Type").orElse("").contains("json") ? null : JsonParser.parseString(r.body());
            return new Res(r.statusCode(), e);
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    JsonObject state() { return resp.getAsJsonObject("state"); }
    JsonObject view() { return resp.getAsJsonObject("view"); }
    int version() { return resp.get("version").getAsInt(); }

    void create(String configJson) {
        Res r = call("POST", "/api/games", configJson);
        if (r.status() != 201) throw new IllegalStateException("create failed: " + r.status() + " " + r.body());
        resp = r.obj();
        id = resp.get("id").getAsString();
        cards = call("GET", "/api/data/cards", null).obj();
    }

    /** Start from a demo scenario (a prepared position, POST /api/games/demo). */
    void createDemo(String scenario) {
        Res r = call("POST", "/api/games/demo", "{\"scenario\":\"" + scenario + "\"}");
        if (r.status() != 201) throw new IllegalStateException("demo failed: " + r.status() + " " + r.body());
        resp = r.obj();
        id = resp.get("id").getAsString();
        if (cards == null) cards = call("GET", "/api/data/cards", null).obj();
    }

    /** Send one command; a refusal is recorded as an error (and the game is left as it was). Returns whether it was accepted. */
    boolean send(Integer seat, String cmd, String argsJson) {
        String body = "{\"cmd\":\"" + cmd + "\",\"args\":" + argsJson + ",\"version\":" + version() + (seat != null ? ",\"seat\":" + seat : "") + "}";
        Res r = call("POST", "/api/games/" + id + "/commands", body);
        sent.merge(cmd, 1, Integer::sum);
        if (trace.size() < 4000) trace.add(cmd + " " + argsJson + " -> " + r.status());
        if (r.status() != 200) {
            errors.add("y" + state().get("year").getAsInt() + " " + cmd + " " + argsJson + " seat=" + seat + " -> " + r.status() + " " + r.body());
            return false;
        }
        resp = r.obj();
        return true;
    }

    /* ------------------------------------------------------------------ data helpers */

    String deckOf(String cardId) {
        JsonObject def = cards.getAsJsonObject("cards") != null ? cards.getAsJsonObject("cards").getAsJsonObject(cardId) : null;
        if (def != null && def.has("deck")) return def.get("deck").getAsString();
        for (var e : cards.getAsJsonObject("decks").entrySet()) for (JsonElement c : e.getValue().getAsJsonArray()) if (c.getAsJsonObject().get("id").getAsString().equals(cardId)) return e.getKey();
        return null;
    }

    static boolean has(JsonObject o, String k) { return o.has(k) && !o.get(k).isJsonNull(); }

    static boolean bool(JsonObject o, String k) { return has(o, k) && o.get(k).getAsBoolean(); }

    /* ------------------------------------------------------------------ the game loop */

    /** Play until the game is over (or {@code maxCalls} requests were made); returns whether it ended. */
    boolean play(int maxCalls) {
        for (int guard = 0; requests < maxCalls; guard++) {
            JsonObject st = state();
            if (has(st, "gameOver")) return true;
            if (!errors.isEmpty()) return false;
            JsonObject v = view();
            if (has(v, "pending")) { resolvePending(v.getAsJsonObject("pending")); continue; }
            if (has(st, "quickStart")) { quickStart(st.get("quickStart").getAsString()); continue; }
            if (has(st, "move")) { move(); continue; }
            turn();
        }
        return false;
    }

    void resolvePending(JsonObject p) {
        JsonArray choices = p.getAsJsonArray("choices");
        if (choices == null || choices.size() == 0) { errors.add("pending " + p.get("type").getAsString() + " offers no valid choice"); return; }
        int seat = p.get("seat").getAsInt();
        sawPending.merge(p.get("type").getAsString(), 1, Integer::sum);
        // an open research auction: sometimes raise by one when the range allows it
        if (has(p, "auction")) {
            JsonObject a = p.getAsJsonObject("auction");
            if (!a.get("lowestWins").getAsBoolean() && has(a, "turn") && a.get("best").getAsInt() >= 0 && a.get("maxBid").getAsInt() > a.get("best").getAsInt() && rnd.nextInt(3) == 0) {
                send(seat, p.get("cmd").getAsString(), "[" + (a.get("best").getAsInt() + 1) + "]");
                return;
            }
        }
        JsonObject pick = choices.get(rnd.nextInt(choices.size())).getAsJsonObject();
        send(seat, pick.get("cmd").getAsString(), pick.get("args").toString());
    }

    final Map<String, Integer> sawPending = new TreeMap<>();

    /* ------------------------------------------------------------------ Quick Start (Appendix V1) */

    void quickStart(String phase) {
        JsonObject st = state(), v = view();
        int cur = st.get("current").getAsInt();
        if (phase.equals("draft")) {
            JsonObject blocks = has(v, "draftBlocks") ? v.getAsJsonObject("draftBlocks") : new JsonObject();
            List<String> decks = new ArrayList<>();
            for (var e : st.getAsJsonObject("decks").entrySet()) if (e.getValue().getAsJsonArray().size() > 0 && !blocks.has(e.getKey())) decks.add(e.getKey());
            if (decks.isEmpty()) send(cur, "qs.pass", "[]");
            else send(cur, "qs.draft", "[\"" + decks.get(rnd.nextInt(decks.size())) + "\"]");
        } else {
            JsonArray blocks = has(v, "sellBlocks") ? v.getAsJsonArray("sellBlocks") : new JsonArray();
            for (int i = 0; i < blocks.size(); i++) if (blocks.get(i).isJsonNull() && rnd.nextInt(3) == 0) { send(cur, "qs.sell", "[" + i + "]"); return; }
            send(cur, "qs.done", "[]");
        }
    }

    /* ------------------------------------------------------------------ a Turn */

    JsonObject me() { return state().getAsJsonArray("players").get(state().get("current").getAsInt()).getAsJsonObject(); }

    boolean politics() { return has(view(), "politics"); }

    void turn() {
        JsonObject st = state(), v = view(), t = st.getAsJsonObject("turn");
        int cur = st.get("current").getAsInt();
        String key = st.get("year").getAsInt() + ":" + cur + ":" + st.get("turnNo").getAsInt();
        if (!key.equals(plan.key)) plan = new Plan(key);
        if (plan.rocketTries < 4 && !bool(t, "moved")) { plan.rocketTries++; if (rocketStuff(cur)) return; }
        if (!plan.op && !has(t, "op")) { plan.op = true; int before = requests; operation(cur, v.getAsJsonObject("ops")); if (requests != before) return; }
        if (!plan.contract && has(t, "op") && t.get("op").getAsString().equals("fundraise") && has(v, "contracts") && has(v.getAsJsonObject("contracts"), "step")) {
            plan.contract = true;
            int before = requests;
            contractStep(cur);
            if (requests != before) return;
        }
        if (!endTurn(cur)) errors.add("could not end the turn: " + v.get("endTurnProblems"));
    }

    static final class Plan {
        final String key;
        int rocketTries;
        boolean op, contract;
        Plan(String key) { this.key = key; }
    }

    Plan plan = new Plan("");

    boolean endTurn(int cur) {
        JsonArray problems = view().getAsJsonArray("endTurnProblems");
        if (problems != null && problems.size() > 0) return false;
        return send(cur, "events.endTurn", "[]");
    }

    /** Pick and perform one Operation from what the view says is possible. */
    void operation(int cur, JsonObject ops) {
        JsonObject v = view();
        List<Runnable> choices = new ArrayList<>();
        JsonObject pl = me();
        int aquas = pl.get("aquas").getAsInt();
        JsonArray hand = v.getAsJsonArray("hand");
        if (ok(ops, "income")) choices.add(() -> send(cur, "ops.income", "[]"));
        if (ok(ops, "fundraise")) { choices.add(() -> send(cur, "ops.fundraise", "[]")); choices.add(() -> send(cur, "ops.fundraise", "[]")); }
        // research: an auction (competitive) or a purchase (solitaire)
        if (ok(ops, "auction")) {
            List<String> decks = researchDecks(cur);
            if (!decks.isEmpty()) {
                boolean solo = state().getAsJsonArray("players").size() == 1;
                String d = decks.get(rnd.nextInt(decks.size()));
                if (solo) {
                    JsonObject offer = has(v, "research") && v.getAsJsonObject("research").has(d) ? v.getAsJsonObject("research").getAsJsonObject(d) : null;
                    if (offer != null && offer.get("cost").getAsInt() <= aquas) choices.add(() -> send(cur, "ops.research", "[\"" + d + "\"]"));
                } else choices.add(() -> send(cur, "ops.startAuction", "[\"" + d + "\"]"));
            }
        }
        if (ok(ops, "boost")) for (JsonElement e : hand) {
            JsonObject c = e.getAsJsonObject();
            if (!has(c, "boostBlock") && c.get("mass").getAsInt() <= aquas && !c.get("deck").getAsString().equals("bernal")) {
                int idx = c.get("idx").getAsInt();
                choices.add(() -> send(cur, "ops.boost", "[[{\"handIdx\":" + idx + "}]]"));
            }
        }
        if (ok(ops, "freeMarket")) for (JsonElement e : hand) {
            JsonObject c = e.getAsJsonObject();
            if (!has(c, "sellBlock") && !c.get("contract").getAsBoolean()) { int idx = c.get("idx").getAsInt(); choices.add(() -> send(cur, "ops.sellHand", "[" + idx + "]")); break; }
        }
        if (choices.isEmpty()) return;
        choices.get(rnd.nextInt(choices.size())).run();
    }

    static boolean ok(JsonObject ops, String k) { return ops != null && ops.has(k) && ops.getAsJsonObject(k).get("ok").getAsBoolean(); }

    List<String> researchDecks(int cur) {
        List<String> out = new ArrayList<>();
        JsonObject v = view();
        JsonObject blocks = v.getAsJsonArray("bidBlocks").get(cur).getAsJsonObject();
        for (var e : state().getAsJsonObject("decks").entrySet()) {
            if (e.getValue().getAsJsonArray().size() == 0 || blocks.has(e.getKey())) continue;
            out.add(e.getKey());
        }
        return out;
    }

    /** The auction step of a Fundraise (Module 4): mostly take a contract. */
    void contractStep(int cur) {
        JsonObject step = view().getAsJsonObject("contracts").getAsJsonObject("step");
        if (!step.get("ok").getAsBoolean()) return;
        List<String> decks = new ArrayList<>();
        for (JsonElement d : step.getAsJsonArray("decks")) if (d.getAsJsonObject().get("ok").getAsBoolean() && !has(d.getAsJsonObject(), "auctionBlock")) decks.add(d.getAsJsonObject().get("deck").getAsString());
        if (decks.isEmpty() || rnd.nextInt(4) == 0) { send(cur, "contracts.abandon", "[]"); return; }
        send(cur, "contracts.startAuction", "[\"" + decks.get(rnd.nextInt(decks.size())) + "\"]");
    }

    /* ------------------------------------------------------------------ Rocket and movement */

    /** Build a Rocket from a boosted thruster and fly it a little. Returns whether it did something this loop. */
    boolean rocketStuff(int cur) {
        JsonObject st = state(), v = view();
        JsonObject pl = me();
        JsonObject stacks = pl.getAsJsonObject("stacks");
        boolean moved = bool(st.getAsJsonObject("turn"), "moved");
        if (moved) return false;
        if (!has(stacks, "rocket")) {
            // a thruster card in LEO goes into a new Rocket
            JsonArray leo = stacks.getAsJsonObject("leo").getAsJsonArray("cards");
            for (int i = 0; i < leo.size(); i++) {
                JsonObject c = leo.get(i).getAsJsonObject();
                if (has(c, "crew") || !has(c, "id")) continue;
                String deck = deckOf(c.get("id").getAsString());
                if ("thruster".equals(deck) && rnd.nextInt(2) == 0) { send(cur, "actions.transfer", "[\"leo\",\"rocket\",[" + i + "],0,0]"); return true; }
            }
            return false;
        }
        JsonObject rocket = stacks.getAsJsonObject("rocket");
        JsonArray opts = v.getAsJsonArray("thrustOptions");
        // fuel: Aquas of the Bank into the Fuel Strip while it has room
        int aquas = pl.get("aquas").getAsInt();
        JsonObject fuel = has(rocket, "fuel") ? rocket.getAsJsonObject("fuel") : null;
        int wet = fuel == null ? 0 : fuel.get("wet").getAsInt(), dry = fuel == null ? 0 : fuel.get("dry").getAsInt();
        if (opts != null) for (JsonElement e : opts) {
            JsonObject o = e.getAsJsonObject();
            if (o.get("ok").getAsBoolean()) {
                if (rnd.nextInt(3) == 0) return false;
                send(cur, "movement.start", "[" + o.get("idx").getAsInt() + ",false,null,null]");
                return true;
            }
        }
        boolean atBank = rocket.get("node").getAsString().equals(v.getAsJsonArray("players").get(cur).getAsJsonObject().get("bankNode").getAsString());
        if (atBank && aquas >= 2 && wet - dry < 6 && rnd.nextInt(2) == 0) return send(cur, "actions.loadFuel", "[\"leo\",2]");
        return false;
    }

    void move() {
        JsonObject st = state(), v = view();
        int cur = st.get("current").getAsInt();
        JsonObject m = st.getAsJsonObject("move");
        JsonArray opts = v.getAsJsonArray("moveOptions");
        boolean canEnd = bool(v.getAsJsonObject("canEnd"), "ok");
        List<String> safe = new ArrayList<>();
        if (opts != null && m.getAsJsonArray("path").size() < 8) for (JsonElement e : opts) {
            JsonObject o = e.getAsJsonObject();
            if (!bool(o, "legal") || has(o, "hazard") || bool(o, "hazardRoll") || has(o, "factoryOwner") || has(o, "rocketplane") || (bool(o, "cantStop") && !bool(o, "canContinue"))) continue;
            safe.add(o.get("to").getAsString());
        }
        if (!safe.isEmpty() && rnd.nextInt(3) != 0) { send(cur, "movement.step", "[\"" + safe.get(rnd.nextInt(safe.size())) + "\",{}]"); return; }
        if (canEnd) { send(cur, "movement.end", "[]"); return; }
        if (!safe.isEmpty()) { send(cur, "movement.step", "[\"" + safe.get(0) + "\",{}]"); return; }
        if (m.getAsJsonArray("path").size() == 1) { send(cur, "movement.cancel", "[]"); return; }
        errors.add("stuck in a move at " + m.get("node") + ": no legal step and the move cannot end");
    }

    Map<String, Integer> coverage() { return new HashMap<>(sent); }
}
