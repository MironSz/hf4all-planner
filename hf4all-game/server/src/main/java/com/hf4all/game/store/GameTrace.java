package com.hf4all.game.store;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.hf4all.game.api.GameService;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.bot.Suggestion;
import com.hf4all.game.engine.Movement;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.util.Json;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;

/**
 * The move trace of a server game: {@code <id>.trace.jsonl} in the saves directory, one JSON record per line.
 * <ul>
 * <li>The first record is the game's origin: {@code {fn: "state.newGame", args: [config], seats: {"0": "human", "1": "bot:goal"}, t}} with the
 * config exactly as {@code TraceReplayTest} expects it ({@code seed, cycles, players: [{name, crew, face}], modules, quickStart, futures, heroism}),
 * or {@code {fn: "state.import", args: [state], seats, t}} for a game imported from a file (and the demo positions).</li>
 * <li>Then one record per executed command, in order: {@code {t, seat, who: "human" | "bot", fn, args, version, label?, suggested?}}. The commands of one
 * batch share the {@code version} the batch produced. {@code label} is the bot's reading of its own command; {@code suggested} (on the first command of a
 * human step) is what the bot would have done in the human's place ({@link Suggestion}), when the bot kind explains itself.</li>
 * <li>An undo is {@code {t, who: "human", fn: "undo", version}}.</li>
 * </ul>
 * {@link #replay} runs a trace from its origin with the server's undo rules and yields the final state: with the same seed it is the game's state.
 */
public final class GameTrace {

    public static final String SUFFIX = ".trace.jsonl";
    public static final String NEW_GAME = "state.newGame";
    public static final String IMPORT = "state.import";
    public static final String UNDO = "undo";

    private GameTrace() {}

    /* ------------------------------------------------------------------ records */

    public static JsonObject newGameRecord(JsonObject config, Map<Integer, String> seats) {
        JsonObject r = origin(NEW_GAME, seats);
        JsonArray args = new JsonArray();
        args.add(config);
        r.add("args", args);
        return r;
    }

    public static JsonObject importRecord(GameState state, Map<Integer, String> seats) {
        JsonObject r = origin(IMPORT, seats);
        JsonArray args = new JsonArray();
        args.add(Json.GSON.toJsonTree(state));
        r.add("args", args);
        return r;
    }

    private static JsonObject origin(String fn, Map<Integer, String> seats) {
        JsonObject r = new JsonObject();
        r.addProperty("fn", fn);
        JsonObject s = new JsonObject();
        for (var e : seats.entrySet()) s.addProperty(String.valueOf(e.getKey()), e.getValue());
        r.add("seats", s);
        r.addProperty("t", Instant.now().toString());
        return r;
    }

    /** One executed command. {@code seat} may be null (a hot-seat command without a seat); {@code label} and {@code suggested} may be null. */
    public static JsonObject commandRecord(Integer seat, boolean bot, String fn, JsonArray args, int version, String label, List<Suggestion> suggested) {
        JsonObject r = new JsonObject();
        r.addProperty("t", Instant.now().toString());
        r.addProperty("seat", seat);
        r.addProperty("who", bot ? "bot" : "human");
        r.addProperty("fn", fn);
        r.add("args", args == null ? new JsonArray() : args.deepCopy());
        r.addProperty("version", version);
        if (label != null) r.addProperty("label", label);
        if (suggested != null && !suggested.isEmpty()) {
            JsonArray a = new JsonArray();
            for (Suggestion s : suggested) {
                JsonObject o = new JsonObject();
                o.addProperty("label", s.label());
                o.addProperty("cmd", s.cmd().cmd());
                o.add("args", s.cmd().args());
                o.addProperty("score", s.score());
                o.add("contributions", Json.GSON.toJsonTree(s.contributions()));
                a.add(o);
            }
            r.add("suggested", a);
        }
        return r;
    }

    public static JsonObject undoRecord(int version) {
        JsonObject r = new JsonObject();
        r.addProperty("t", Instant.now().toString());
        r.addProperty("who", "human");
        r.addProperty("fn", UNDO);
        r.addProperty("version", version);
        return r;
    }

    /* ------------------------------------------------------------------ the file */

    public static Path file(Path dir, String id) { return dir.resolve(id + SUFFIX); }

    /** Append one record as a line (the file is created when missing). */
    public static void append(Path file, JsonObject record) {
        try {
            Files.writeString(file, Json.write(record) + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot write the trace " + file, e);
        }
    }

    public static List<JsonObject> read(Path file) {
        try {
            return parse(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read the trace " + file, e);
        }
    }

    /** The records of a trace text (one JSON object per line; blank lines are skipped). */
    public static List<JsonObject> parse(String text) {
        List<JsonObject> out = new ArrayList<>();
        for (String line : text.split("\r?\n")) {
            if (line.isBlank()) continue;
            out.add(JsonParser.parseString(line).getAsJsonObject());
        }
        return out;
    }

    /* ------------------------------------------------------------------ replay */

    /** A new game from a recorded config ({@code seed, cycles?, players: [{name?, crew, face}], modules?, quickStart?, futures?, heroism?}). */
    public static GameState newGame(JsonObject cfg) {
        List<StateOps.PlayerConfig> pcs = new ArrayList<>();
        for (JsonElement e : cfg.getAsJsonArray("players")) {
            JsonObject p = e.getAsJsonObject();
            pcs.add(new StateOps.PlayerConfig(p.has("name") && !p.get("name").isJsonNull() ? p.get("name").getAsString() : null,
                    p.get("crew").getAsString(), p.has("face") && !p.get("face").isJsonNull() ? p.get("face").getAsInt() : 0));
        }
        int cycles = cfg.has("cycles") && !cfg.get("cycles").isJsonNull() ? cfg.get("cycles").getAsInt() : 4;
        List<String> modules = null;
        if (cfg.has("modules") && cfg.get("modules").isJsonArray()) {
            modules = new ArrayList<>();
            for (JsonElement m : cfg.getAsJsonArray("modules")) modules.add(m.getAsString());
        }
        boolean quickStart = cfg.has("quickStart") && !cfg.get("quickStart").isJsonNull() && cfg.get("quickStart").getAsBoolean();
        boolean futures = cfg.has("futures") && !cfg.get("futures").isJsonNull() && cfg.get("futures").getAsBoolean();
        Boolean heroism = cfg.has("heroism") && !cfg.get("heroism").isJsonNull() ? cfg.get("heroism").getAsBoolean() : null;
        return StateOps.newGame(cfg.get("seed").getAsLong(), cycles, pcs, modules, quickStart, futures, heroism);
    }

    /**
     * Run the trace from its first record: every command is applied as the server applied it (pruned engines, the undo history
     * cleared by dice, a Turn change or a bot's step), every undo pops the history. Returns the final state.
     */
    public static GameState replay(List<JsonObject> records) {
        if (records.isEmpty()) throw new IllegalArgumentException("Empty trace.");
        JsonObject first = records.get(0);
        String fn0 = first.get("fn").getAsString();
        GameState g;
        if (fn0.equals(NEW_GAME)) g = newGame(first.getAsJsonArray("args").get(0).getAsJsonObject());
        else if (fn0.equals(IMPORT)) g = Json.GSON.fromJson(first.getAsJsonArray("args").get(0), GameState.class);
        else throw new IllegalArgumentException("A trace starts with " + NEW_GAME + " or " + IMPORT + ", not " + fn0 + ".");
        Deque<String> history = new ArrayDeque<>();
        int i = 1;
        while (i < records.size()) {
            JsonObject rec = records.get(i);
            String fn = rec.get("fn").getAsString();
            if (fn.equals(UNDO)) {
                if (history.isEmpty()) throw new IllegalStateException("Record #" + i + ": undo with an empty history.");
                g = Json.read(history.pop(), GameState.class);
                i++;
                continue;
            }
            // One step = the consecutive commands that share a version (a batch).
            int version = rec.get("version").getAsInt();
            boolean bot = "bot".equals(rec.get("who").getAsString());
            String snap = Json.write(g);
            int rollBefore = g.rollSeq == null ? 0 : g.rollSeq;
            String turnBefore = GameService.turnKey(g);
            while (i < records.size() && !records.get(i).get("fn").getAsString().equals(UNDO) && records.get(i).get("version").getAsInt() == version) {
                JsonObject c = records.get(i);
                Rpc.call(g, c.get("fn").getAsString(), c.getAsJsonArray("args"));
                Movement.pruneEngines(g);
                i++;
            }
            g.booms = null;     // announced once with the step's events, never stored (as the service does)
            g.lastEvent = null;
            if (GameService.undoable(rollBefore, turnBefore, g, bot)) {
                history.push(snap);
                while (history.size() > GameService.UNDO_DEPTH) history.removeLast();
            } else history.clear();
        }
        return g;
    }
}
