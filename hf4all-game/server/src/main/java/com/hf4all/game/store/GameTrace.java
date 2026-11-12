package com.hf4all.game.store;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The move trace of a server game: {@code <id>.trace.jsonl} in the saves directory, one JSON record per line.
 * <ul>
 * <li>The first record is the game's origin: {@code {fn: "state.newGame", args: [config], seats: {"0": "human", "1": "bot:goal"}, t}} with the
 * config exactly as {@code TraceReplayTest} expects it ({@code seed, cycles, players: [{name, crew, face}], modules, quickStart, futures, heroism}),
 * or {@code {fn: "state.import", args: [state], seats, t}} for a game imported from a file (and the demo positions).</li>
 * <li>Then one record per executed command, in order: {@code {t, seat, who: "human" | "bot", fn, args, version, year, turnNo, pending, label?, suggested?}}.
 * {@code year}, {@code turnNo} and {@code pending} (the open decision's type, or null) describe the position the command was sent in. The commands of
 * one batch share the {@code version} the batch produced. {@code label} is the bot's reading of its own command; {@code suggested} (on the first command
 * of a human step) is what the bot would have done in the human's place ({@link Suggestion}), when the bot kind explains itself.</li>
 * <li>An undo is {@code {t, who: "human", fn: "undo", version}} (one step back: the last batch) or {@code {t, who: "human", fn: "undo", to, version}}
 * (back to the position before record {@code to}). Nothing is ever deleted from the trace: the abandoned branch stays, and the
 * <b>live line</b> ({@link #liveLine}) is what the undo records leave in force.</li>
 * </ul>
 * {@link #replay} runs the live line from the origin and yields the game's state (with the same seed, exactly).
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

    /** The position a command is sent in: {@code year}, {@code turnNo} and the open decision's type (for the undo points and the fitting). */
    public record Where(int year, int turnNo, String pending) {
        public static Where of(GameState g) { return new Where(g.year, g.turnNo, g.pending == null ? null : g.pending.type); }
    }

    /**
     * One executed command. {@code seat} may be null (a hot-seat command without a seat); {@code where}, {@code label} and {@code suggested} may be null.
     */
    public static JsonObject commandRecord(Integer seat, boolean bot, String fn, JsonArray args, int version, Where where, String label, List<Suggestion> suggested) {
        JsonObject r = new JsonObject();
        r.addProperty("t", Instant.now().toString());
        r.addProperty("seat", seat);
        r.addProperty("who", bot ? "bot" : "human");
        r.addProperty("fn", fn);
        r.add("args", args == null ? new JsonArray() : args.deepCopy());
        r.addProperty("version", version);
        if (where != null) {
            r.addProperty("year", where.year());
            r.addProperty("turnNo", where.turnNo());
            r.addProperty("pending", where.pending());
        }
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

    /** One step back (the last batch of the live line). */
    public static JsonObject undoRecord(int version) { return undoRecord(version, null); }

    /** Back to the position before record {@code to} of the trace (null: one step back). */
    public static JsonObject undoRecord(int version, Integer to) {
        JsonObject r = new JsonObject();
        r.addProperty("t", Instant.now().toString());
        r.addProperty("who", "human");
        r.addProperty("fn", UNDO);
        if (to != null) r.addProperty("to", to);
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

    /* ------------------------------------------------------------------ the live line */

    static boolean isUndo(JsonObject r) { return UNDO.equals(r.get("fn").getAsString()); }

    static int version(JsonObject r) { return r.get("version").getAsInt(); }

    /**
     * The indices of the command records still in force after every undo, in order: an undo without {@code to} drops the last batch (the
     * records that share the last version), an undo with {@code to} drops every record from index {@code to} on.
     */
    public static List<Integer> liveLine(List<JsonObject> recs) {
        List<Integer> live = new ArrayList<>();
        for (int i = 1; i < recs.size(); i++) {
            JsonObject r = recs.get(i);
            if (!isUndo(r)) { live.add(i); continue; }
            if (r.has("to") && !r.get("to").isJsonNull()) {
                int to = r.get("to").getAsInt();
                while (!live.isEmpty() && live.get(live.size() - 1) >= to) live.remove(live.size() - 1);
            } else {
                if (live.isEmpty()) throw new IllegalStateException("Record #" + i + ": undo with nothing to undo.");
                int v = version(recs.get(live.get(live.size() - 1)));
                while (!live.isEmpty() && version(recs.get(live.get(live.size() - 1))) == v) live.remove(live.size() - 1);
            }
        }
        return live;
    }

    /**
     * A point the game can go back to: the position before record {@code to} (a command of the live line). {@code turnStart}: the seat's first
     * command of that Turn that answers no decision (its first free move of the Turn; a tally or auction answered before it is a point of its own).
     */
    public record Point(int to, int version, Integer seat, String who, String fn, Integer year, Integer turnNo, String pending, boolean turnStart) {}

    /** Every live command record as a {@link Point}, in trace order (a client lists the human's, newest first). */
    public static List<Point> points(List<JsonObject> recs) {
        List<Point> out = new ArrayList<>();
        Map<String, String> lastTurn = new java.util.HashMap<>(); // seat -> "year:turnNo" of its last free (non-decision) command
        for (int i : liveLine(recs)) {
            JsonObject r = recs.get(i);
            Integer year = r.has("year") && !r.get("year").isJsonNull() ? r.get("year").getAsInt() : null;
            Integer turnNo = r.has("turnNo") && !r.get("turnNo").isJsonNull() ? r.get("turnNo").getAsInt() : null;
            String pending = r.has("pending") && !r.get("pending").isJsonNull() ? r.get("pending").getAsString() : null;
            String who = r.get("who").getAsString();
            Integer seat = r.has("seat") && !r.get("seat").isJsonNull() ? r.get("seat").getAsInt() : null;
            boolean turnStart = false;
            if (pending == null && year != null) {
                String key = year + ":" + turnNo;
                turnStart = !key.equals(lastTurn.put(who + ":" + seat, key));
            }
            out.add(new Point(i, version(r), seat, who, r.get("fn").getAsString(), year, turnNo, pending, turnStart));
        }
        return out;
    }

    /* ------------------------------------------------------------------ replay */

    /** A new game from a recorded config ({@code seed, cycles?, players: [{name?, crew, face}], modules?, quickStart?, futures?, heroism?, noPadExplosion?, noIsobank?, noPromotionImplants?}). */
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
        boolean noPad = cfg.has("noPadExplosion") && !cfg.get("noPadExplosion").isJsonNull() && cfg.get("noPadExplosion").getAsBoolean();
        boolean noIsobank = cfg.has("noIsobank") && !cfg.get("noIsobank").isJsonNull() && cfg.get("noIsobank").getAsBoolean();
        boolean noImplants = cfg.has("noPromotionImplants") && !cfg.get("noPromotionImplants").isJsonNull() && cfg.get("noPromotionImplants").getAsBoolean();
        return StateOps.newGame(cfg.get("seed").getAsLong(), cycles, pcs, modules, quickStart, futures, heroism, noPad, noIsobank, noImplants);
    }

    /** The origin's state: the recorded config's new game, or the imported state. */
    public static GameState origin(List<JsonObject> records) {
        if (records.isEmpty()) throw new IllegalArgumentException("Empty trace.");
        JsonObject first = records.get(0);
        String fn0 = first.get("fn").getAsString();
        if (fn0.equals(NEW_GAME)) return newGame(first.getAsJsonArray("args").get(0).getAsJsonObject());
        if (fn0.equals(IMPORT)) return Json.GSON.fromJson(first.getAsJsonArray("args").get(0), GameState.class);
        throw new IllegalArgumentException("A trace starts with " + NEW_GAME + " or " + IMPORT + ", not " + fn0 + ".");
    }

    /** Run the live line from the origin: the game's state after everything recorded (undo records honoured). */
    public static GameState replay(List<JsonObject> records) { return replayBefore(records, records.size()); }

    /**
     * Run the live line up to, not including, record {@code to}: the position the game was in when record {@code to} was sent (as long as
     * {@code to} is on the live line; {@code records.size()} means everything).
     */
    public static GameState replayBefore(List<JsonObject> records, int to) {
        GameState g = origin(records);
        List<Integer> live = liveLine(records);
        for (int k = 0; k < live.size(); k++) {
            int i = live.get(k);
            if (i >= to) break;
            JsonObject c = records.get(i);
            Rpc.call(g, c.get("fn").getAsString(), c.getAsJsonArray("args"));
            Movement.pruneEngines(g);
            // The end of a step (the next live record has another version): the step's events were announced once, never stored (as the service does).
            boolean stepEnd = k + 1 >= live.size() || live.get(k + 1) >= to || version(records.get(live.get(k + 1))) != version(c);
            if (stepEnd) { g.booms = null; g.lastEvent = null; }
        }
        return g;
    }
}
