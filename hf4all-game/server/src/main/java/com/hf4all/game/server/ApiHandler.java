package com.hf4all.game.server;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.hf4all.game.api.GameService;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.engine.RuleError;
import com.hf4all.game.engine.Scenarios;
import com.hf4all.game.util.Json;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * JSON API under {@code /api/}:
 * <pre>
 *   GET    /api/health
 *   GET    /api/games                      list of saved games
 *   POST   /api/games                      {players:[{name,crew,face,bot?}], cycles, seed, modules?:["m0","m1","m2"]} -> new game (bot: a bot kind, "goal", plays that seat)
 *   POST   /api/games/demo                 {scenario?} the demo position, or a demo scenario (+ scenario info)
 *   POST   /api/games/bots                 {seed?, delayMs?} a game of two bots, played on the server at once (+ botRun)
 *   GET    /api/scenarios                  the demo scenarios {id, group, title, text}
 *   POST   /api/games/import               {state} (a saved game file)
 *   GET    /api/games/{id}                 {id, version, canUndo, state, view}
 *   POST   /api/games/{id}/commands        {seat?, version?, cmd, args} -> same + events {rolls, lastEvent, booms}
 *   POST   /api/games/{id}/undo            {version?, to?}  one step back, or (to) back to the position before trace record #to
 *   GET    /api/games/{id}/rewinds         the positions the game can go back to: every command of the trace's live line
 *   POST   /api/games/{id}/query           {cmd, args} -> {result}
 *   GET    /api/games/{id}/export          the game state as a file
 *   GET    /api/games/{id}/trace           the game's move trace (JSON lines: the newGame config, then every command of every seat)
 *   GET    /api/games/{id}/bots            what the bots of a bot game do: {running, stopping, acts, delayMs, error?, version, year, gameOver}
 *   POST   /api/games/{id}/bots/start      {delayMs?} new bots play a bot game on; /bots/stop stops them after their current act
 *   POST   /api/games/{id}/bots/leave      the watching browser left (its tab closed): the bots stop as unwatched
 *   DELETE /api/games/{id}
 *   GET    /api/rpc                        every command and query: {name, kind, args, description} (the API reference, API.md)
 *   GET    /api/data/{cards|map|rules|fuelrules}     the static reference data of the browser client as JSON (card database, map, rule tables)
 *   POST   /api/stop                       (local requests only)
 *
 *   Game histories (history.HistoryStore under -Dgame.history, default &lt;saves&gt;/history: the loop's runs directory, say):
 *   GET    /api/history/games                          the game ids
 *   GET    /api/history/games/{G}/meta|stats|turns     meta.json, stats.json (?recompute=1: from the events now), the Turns with a snapshot
 *   GET    /api/history/games/{G}/events?type=A,B&amp;seat=N&amp;from=Y&amp;to=Y   the events, filtered
 *   GET    /api/history/states/{ID}                    a state: G:T (Turn T began), G:T.K (after K of its commands), G:final
 *   GET    /api/history/states/{ID}/next|prev?cmd=1    {id} of the next / previous Turn (or command); null at an end
 * </pre>
 * Rule violations answer 422 {error} with the rule's message, stale versions 409.
 */
final class ApiHandler implements HttpHandler {

    private static final Logger LOG = Logger.getLogger(ApiHandler.class.getName());
    private static final Pattern GAME = Pattern.compile("^/api/games/([a-z0-9-]{1,40})(?:/(commands|undo|query|export|trace|rewinds|bots|bots/start|bots/stop|bots/leave))?/?$");

    private static final Pattern HGAME = Pattern.compile("^/api/history/games/([A-Za-z0-9._-]{1,80})/(meta|stats|turns|events)/?$");
    private static final Pattern HSTATE = Pattern.compile("^/api/history/states/([A-Za-z0-9._-]{1,80}:[0-9a-z.]+)(?:/(next|prev))?/?$");

    private final GameService games;
    private final Runnable stop;
    private final com.hf4all.game.history.HistoryStore history;

    ApiHandler(GameService games, Runnable stop) { this(games, stop, null); }

    ApiHandler(GameService games, Runnable stop, java.nio.file.Path historyRoot) {
        this.games = games;
        this.stop = stop;
        this.history = historyRoot == null ? null : new com.hf4all.game.history.HistoryStore(historyRoot);
    }

    @Override
    public void handle(HttpExchange ex) throws IOException {
        try (ex) {
            String path = ex.getRequestURI().getPath();
            String method = ex.getRequestMethod();
            try {
                route(ex, method, path);
            } catch (RuleError e) {
                error(ex, 422, e.getMessage());
            } catch (GameService.ApiError e) {
                error(ex, e.status, e.getMessage());
            } catch (BadRequest e) {
                error(ex, 400, e.getMessage());
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "API error on " + method + " " + path, e);
                error(ex, 500, "Server error: " + e);
            }
        }
    }

    private void route(HttpExchange ex, String method, String path) throws IOException {
        if (path.equals("/api/health")) {
            JsonObject o = new JsonObject();
            o.addProperty("ok", true);
            json(ex, 200, (JsonElement) o);
            return;
        }
        if (path.equals("/api/rpc") && method.equals("GET")) { json(ex, 200, Json.GSON.toJsonTree(Rpc.docs())); return; }
        if (path.startsWith("/api/data/") && method.equals("GET")) {
            String name = path.substring("/api/data/".length());
            if (!java.util.Set.of("cards", "map", "rules", "fuelrules").contains(name)) { error(ex, 404, "No such data set: " + name + " (cards, map, rules, fuelrules)."); return; }
            json(ex, 200, games.data(name));
            return;
        }
        if (path.equals("/api/stop") && method.equals("POST")) {
            if (!ex.getRemoteAddress().getAddress().isLoopbackAddress()) {
                error(ex, 403, "The stop endpoint only accepts local requests.");
                return;
            }
            JsonObject o = new JsonObject();
            o.addProperty("ok", true);
            json(ex, 200, (JsonElement) o);
            stop.run();
            return;
        }
        if (path.equals("/api/games") || path.equals("/api/games/")) {
            if (method.equals("GET")) { json(ex, 200, Json.GSON.toJsonTree(games.list())); return; }
            if (method.equals("POST")) { json(ex, 201, games.create(body(ex).getAsJsonObject())); return; }
        }
        if (path.equals("/api/games/demo") && method.equals("POST")) { json(ex, 201, games.createDemo(str(body(ex).getAsJsonObject(), "scenario"))); return; }
        if (path.equals("/api/games/bots") && method.equals("POST")) {
            JsonObject b = body(ex).getAsJsonObject();
            Integer seed = integer(b, "seed"), delay = integer(b, "delayMs");
            json(ex, 201, games.createBotGame(seed == null ? null : seed.longValue(), delay == null ? GameService.BOT_DELAY_MS : delay));
            return;
        }
        if (path.equals("/api/scenarios") && method.equals("GET")) { json(ex, 200, Json.GSON.toJsonTree(Scenarios.list())); return; }
        if (path.equals("/api/games/import") && method.equals("POST")) {
            JsonObject b = body(ex).getAsJsonObject();
            json(ex, 201, games.importState(b.has("state") ? b.get("state") : b));
            return;
        }
        if (path.startsWith("/api/history/") && method.equals("GET")) { history(ex, path); return; }
        Matcher m = GAME.matcher(path);
        if (m.matches()) {
            String id = m.group(1), action = m.group(2);
            if (action == null) {
                if (method.equals("GET")) { json(ex, 200, games.get(id)); return; }
                if (method.equals("DELETE")) {
                    JsonObject o = new JsonObject();
                    o.addProperty("deleted", games.delete(id));
                    json(ex, 200, o);
                    return;
                }
            } else if (action.equals("commands") && method.equals("POST")) {
                JsonObject b = body(ex).getAsJsonObject();
                if (b.has("batch") && b.get("batch").isJsonArray()) {
                    json(ex, 200, games.batch(id, integer(b, "seat"), integer(b, "version"), b.getAsJsonArray("batch")));
                    return;
                }
                String cmd = str(b, "cmd");
                if (cmd == null) throw new BadRequest("Missing cmd.");
                json(ex, 200, games.command(id, integer(b, "seat"), integer(b, "version"), cmd, args(b)));
                return;
            } else if (action.equals("undo") && method.equals("POST")) {
                JsonObject b = body(ex).getAsJsonObject();
                Integer to = integer(b, "to");
                json(ex, 200, to == null ? games.undo(id, integer(b, "version")) : games.undoTo(id, integer(b, "version"), to));
                return;
            } else if (action.equals("rewinds") && method.equals("GET")) {
                json(ex, 200, Json.GSON.toJsonTree(games.rewindPoints(id)));
                return;
            } else if (action.equals("query") && method.equals("POST")) {
                JsonObject b = body(ex).getAsJsonObject();
                String cmd = str(b, "cmd");
                if (cmd == null) throw new BadRequest("Missing cmd.");
                JsonObject o = new JsonObject();
                o.add("result", games.query(id, cmd, args(b)));
                json(ex, 200, o);
                return;
            } else if (action.equals("bots") && method.equals("GET")) {
                json(ex, 200, games.bots(id));
                return;
            } else if (action.equals("bots/start") && method.equals("POST")) {
                Integer delay = integer(body(ex).getAsJsonObject(), "delayMs");
                json(ex, 200, games.startBots(id, delay == null ? GameService.BOT_DELAY_MS : delay));
                return;
            } else if (action.equals("bots/leave") && method.equals("POST")) {
                json(ex, 200, games.leaveBots(id)); // a navigator.sendBeacon: the body is not read
                return;
            } else if (action.equals("bots/stop") && method.equals("POST")) {
                json(ex, 200, games.stopBots(id));
                return;
            } else if (action.equals("export") && method.equals("GET")) {
                JsonObject state = games.export(id);
                ex.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"hf4a-" + id + "-year" + state.get("year").getAsInt() + ".json\"");
                json(ex, 200, state);
                return;
            } else if (action.equals("trace") && method.equals("GET")) {
                String trace = games.trace(id);
                ex.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"hf4a-" + id + ".trace.jsonl\"");
                StaticHandler.send(ex, 200, "application/x-ndjson; charset=utf-8", GameServer.utf8(trace));
                return;
            }
        }
        error(ex, 404, "No such endpoint: " + method + " " + path);
    }

    /** The game history endpoints (read only). */
    private void history(HttpExchange ex, String path) throws IOException {
        if (history == null || !java.nio.file.Files.isDirectory(history.root())) { error(ex, 404, "No game history directory (-Dgame.history)."); return; }
        java.util.Map<String, String> q = query(ex);
        try {
            if (path.equals("/api/history/games") || path.equals("/api/history/games/")) { json(ex, 200, Json.GSON.toJsonTree(history.games())); return; }
            Matcher m = HGAME.matcher(path);
            if (m.matches()) {
                String g = m.group(1);
                switch (m.group(2)) {
                    case "meta" -> json(ex, 200, (JsonElement) history.meta(g));
                    case "stats" -> json(ex, 200, history.stats(g, q.containsKey("recompute")));
                    case "turns" -> json(ex, 200, Json.GSON.toJsonTree(history.turns(g)));
                    default -> {
                        java.util.Set<String> types = new java.util.LinkedHashSet<>();
                        if (q.get("type") != null) for (String t : q.get("type").split(",")) if (!t.isBlank()) types.add(t.strip());
                        var f = new com.hf4all.game.history.HistoryStore.Filter(types, intParam(q, "seat"), intParam(q, "from"), intParam(q, "to"));
                        json(ex, 200, Json.GSON.toJsonTree(history.events(g, f)));
                    }
                }
                return;
            }
            m = HSTATE.matcher(path);
            if (m.matches()) {
                String id = m.group(1);
                if (m.group(2) == null) {
                    StaticHandler.send(ex, 200, "application/json; charset=utf-8", GameServer.utf8(history.stateJson(id)));
                    return;
                }
                boolean byCmd = q.containsKey("cmd") && !"0".equals(q.get("cmd"));
                JsonObject o = new JsonObject();
                o.addProperty("id", m.group(2).equals("next") ? history.next(id, byCmd) : history.prev(id, byCmd));
                json(ex, 200, o);
                return;
            }
        } catch (IllegalArgumentException e) {
            error(ex, 404, e.getMessage());
            return;
        }
        error(ex, 404, "No such endpoint: GET " + path);
    }

    private static java.util.Map<String, String> query(HttpExchange ex) {
        java.util.Map<String, String> out = new java.util.HashMap<>();
        String raw = ex.getRequestURI().getRawQuery();
        if (raw == null) return out;
        for (String kv : raw.split("&")) {
            int i = kv.indexOf('=');
            String k = java.net.URLDecoder.decode(i < 0 ? kv : kv.substring(0, i), StandardCharsets.UTF_8);
            out.put(k, i < 0 ? "" : java.net.URLDecoder.decode(kv.substring(i + 1), StandardCharsets.UTF_8));
        }
        return out;
    }

    private static Integer intParam(java.util.Map<String, String> q, String k) {
        String v = q.get(k);
        if (v == null || v.isBlank()) return null;
        try { return Integer.valueOf(v); } catch (NumberFormatException e) { throw new BadRequest(k + " must be a number."); }
    }

    private static final class BadRequest extends RuntimeException {
        BadRequest(String m) { super(m, null, false, false); }
    }

    private static JsonElement body(HttpExchange ex) throws IOException {
        try (InputStream in = ex.getRequestBody()) {
            String s = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            if (s.isBlank()) return new JsonObject();
            JsonElement e = JsonParser.parseString(s);
            if (!e.isJsonObject()) throw new BadRequest("The request body must be a JSON object.");
            return e;
        } catch (RuntimeException e) {
            if (e instanceof BadRequest) throw e;
            throw new BadRequest("Malformed JSON: " + e.getMessage());
        }
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : null;
    }

    private static Integer integer(JsonObject o, String k) {
        if (!o.has(k) || o.get(k).isJsonNull()) return null;
        try { return o.get(k).getAsInt(); } catch (RuntimeException e) { throw new BadRequest(k + " must be a number."); }
    }

    private static JsonArray args(JsonObject b) {
        if (!b.has("args") || b.get("args").isJsonNull()) return new JsonArray();
        if (!b.get("args").isJsonArray()) throw new BadRequest("args must be a list.");
        return b.getAsJsonArray("args");
    }

    static void json(HttpExchange ex, int status, JsonElement body) throws IOException {
        StaticHandler.send(ex, status, "application/json; charset=utf-8", GameServer.utf8(Json.write(body)));
    }

    static void json(HttpExchange ex, int status, Object body) throws IOException {
        StaticHandler.send(ex, status, "application/json; charset=utf-8", GameServer.utf8(Json.write(body)));
    }

    static void error(HttpExchange ex, int status, String message) throws IOException {
        JsonObject o = new JsonObject();
        o.addProperty("error", message);
        json(ex, status, (JsonElement) o);
    }
}
