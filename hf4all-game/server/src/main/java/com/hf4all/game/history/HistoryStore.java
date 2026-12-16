package com.hf4all.game.history;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.engine.Movement;
import com.hf4all.game.model.GameState;
import com.hf4all.game.util.Json;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;

/**
 * Reads the game histories {@link GameRecorder} writes. A root directory holds one directory per game (named by its gameId, as the loop's
 * {@code runs/NAME}); a game directory itself works as a root of one game.
 *
 * <p>State ids: {@code G:T} - game G when its Turn T began ({@code turns/T.json.gz}); {@code G:T.k} - the same Turn after k of its commands
 * (the snapshot plus k commands of the trace, replayed); {@code G:final} - where the game stopped. {@link #next} / {@link #prev} step by Turn,
 * or by command with {@code byCommand}.
 */
public final class HistoryStore {

    public static final String META = "meta.json", EVENTS = "events.jsonl", STATS = "stats.json", TURNS = "turns", TRACE = "trace.jsonl.gz",
            TRACE_PLAIN = "trace.jsonl", FINAL = "final";

    private static final Pattern GAME_ID = Pattern.compile("[A-Za-z0-9._-]{1,80}");
    private static final Pattern STATE_ID = Pattern.compile("([A-Za-z0-9._-]{1,80}):(?:(\\d+)(?:\\.(\\d+))?|(final))");

    private final Path root;

    public HistoryStore(Path root) { this.root = root; }

    public Path root() { return root; }

    public static boolean validGameId(String id) { return id != null && GAME_ID.matcher(id).matches() && !id.equals(".") && !id.equals(".."); }

    /** A parsed state id: {@code cmd} null for the Turn's start; {@code turn} null for {@code final}. */
    public record StateId(String game, Integer turn, Integer cmd) {
        public static StateId parse(String s) {
            Matcher m = STATE_ID.matcher(s == null ? "" : s.strip());
            if (!m.matches()) throw new IllegalArgumentException("A state id is GAME:TURN, GAME:TURN.CMD or GAME:final, not " + s);
            if (m.group(4) != null) return new StateId(m.group(1), null, null);
            return new StateId(m.group(1), Integer.parseInt(m.group(2)), m.group(3) == null ? null : Integer.parseInt(m.group(3)));
        }
        @Override public String toString() { return game + ":" + (turn == null ? FINAL : turn + (cmd == null || cmd == 0 ? "" : "." + cmd)); }
    }

    /* ------------------------------------------------------------------ games */

    /** The directory of game {@code id}: {@code root/id}, or the root itself when it is that game. */
    public Path gameDir(String id) {
        if (!validGameId(id)) throw new IllegalArgumentException("Bad game id: " + id);
        Path d = root.resolve(id);
        if (Files.isRegularFile(d.resolve(META))) return d;
        if (Files.isRegularFile(root.resolve(META)) && id.equals(meta(root).get("gameId").getAsString())) return root;
        throw new IllegalArgumentException("No game " + id + " under " + root);
    }

    /** The game ids under the root (directories with a meta.json), sorted. */
    public List<String> games() {
        Set<String> out = new TreeSet<>();
        if (Files.isRegularFile(root.resolve(META))) out.add(meta(root).get("gameId").getAsString());
        try (Stream<Path> s = Files.list(root)) {
            s.filter(p -> Files.isRegularFile(p.resolve(META))).forEach(p -> out.add(p.getFileName().toString()));
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot list " + root, e);
        }
        return new ArrayList<>(out);
    }

    public JsonObject meta(String game) { return meta(gameDir(game)); }

    static JsonObject meta(Path dir) { return JsonParser.parseString(read(dir.resolve(META))).getAsJsonObject(); }

    /* ------------------------------------------------------------------ states */

    /** The Turn numbers with a snapshot, in order. */
    public List<Integer> turns(String game) {
        List<Integer> out = new ArrayList<>();
        try (Stream<Path> s = Files.list(gameDir(game).resolve(TURNS))) {
            s.forEach(p -> {
                String n = p.getFileName().toString();
                if (n.matches("\\d+\\.json\\.gz")) out.add(Integer.parseInt(n.substring(0, n.indexOf('.'))));
            });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        out.sort(null);
        return out;
    }

    /** The state JSON text of an id (a replay for {@code G:T.k}; needs the game data loaded then). */
    public String stateJson(String id) {
        StateId s = StateId.parse(id);
        if (s.cmd() == null || s.cmd() == 0) return gunzip(snapshotFile(s));
        return Json.write(state(id));
    }

    public GameState state(String id) {
        StateId s = StateId.parse(id);
        GameState g = Json.read(gunzip(snapshotFile(s)), GameState.class);
        if (s.cmd() == null || s.cmd() == 0) return g;
        List<JsonObject> cmds = commandsOf(s.game(), s.turn());
        if (s.cmd() > cmds.size()) throw new IllegalArgumentException("Turn " + s.turn() + " of " + s.game() + " has " + cmds.size() + " commands, not " + s.cmd() + ".");
        for (int k = 0; k < s.cmd(); k++) {
            JsonObject c = cmds.get(k);
            Rpc.call(g, c.get("fn").getAsString(), c.getAsJsonArray("args"));
            Movement.pruneEngines(g);
        }
        return g;
    }

    private Path snapshotFile(StateId s) {
        Path f = gameDir(s.game()).resolve(TURNS).resolve((s.turn() == null ? FINAL : String.valueOf(s.turn())) + ".json.gz");
        if (!Files.isRegularFile(f)) throw new IllegalArgumentException("No state " + s + " (no " + f.getFileName() + ")");
        return f;
    }

    /** The trace records of Turn {@code turn} of the game, in order ({@code {i, turnNo, year, pending, seat, fn, args}}). */
    public List<JsonObject> commandsOf(String game, int turn) {
        List<JsonObject> out = new ArrayList<>();
        for (JsonObject c : trace(game)) if (c.get("turnNo").getAsInt() == turn) out.add(c);
        return out;
    }

    /** Every trace record of the game. */
    public List<JsonObject> trace(String game) {
        Path d = gameDir(game);
        Path f = d.resolve(TRACE);
        String text = Files.isRegularFile(f) ? gunzip(f) : read(d.resolve(TRACE_PLAIN));
        List<JsonObject> out = new ArrayList<>();
        for (String l : text.split("\n")) if (!l.isBlank()) out.add(JsonParser.parseString(l).getAsJsonObject());
        return out;
    }

    /** The id after {@code id}: the next Turn (or, {@code byCommand}, the next command); null at the end. */
    public String next(String id, boolean byCommand) {
        StateId s = StateId.parse(id);
        if (s.turn() == null) return null;
        if (byCommand) {
            int k = s.cmd() == null ? 0 : s.cmd();
            if (k < commandsOf(s.game(), s.turn()).size()) return new StateId(s.game(), s.turn(), k + 1).toString();
        }
        for (int t : turns(s.game())) if (t > s.turn()) return new StateId(s.game(), t, null).toString();
        return Files.isRegularFile(gameDir(s.game()).resolve(TURNS).resolve(FINAL + ".json.gz")) ? s.game() + ":" + FINAL : null;
    }

    /** The id before {@code id}: the Turn's start, or the previous Turn (or, {@code byCommand}, the previous command); null at the start. */
    public String prev(String id, boolean byCommand) {
        StateId s = StateId.parse(id);
        List<Integer> ts = turns(s.game());
        if (s.turn() == null) {
            if (ts.isEmpty()) return null;
            int last = ts.get(ts.size() - 1);
            int n = byCommand ? commandsOf(s.game(), last).size() : 0;
            return new StateId(s.game(), last, n == 0 ? null : n).toString();
        }
        if (s.cmd() != null && s.cmd() > 0) return new StateId(s.game(), s.turn(), byCommand && s.cmd() > 1 ? s.cmd() - 1 : null).toString();
        Integer before = null;
        for (int t : ts) if (t < s.turn()) before = t;
        if (before == null) return null;
        int n = byCommand ? commandsOf(s.game(), before).size() : 0;
        return new StateId(s.game(), before, n == 0 ? null : n).toString();
    }

    /* ------------------------------------------------------------------ events and stats */

    /** An events filter: types (empty = all), seat (null = all), years inclusive (null = open). */
    public record Filter(Set<String> types, Integer seat, Integer fromYear, Integer toYear) implements Predicate<JsonObject> {
        public static Filter all() { return new Filter(Set.of(), null, null, null); }
        @Override public boolean test(JsonObject e) {
            if (!types.isEmpty() && !types.contains(e.get("type").getAsString())) return false;
            if (seat != null && (e.get("seat") == null || e.get("seat").isJsonNull() || e.get("seat").getAsInt() != seat)) return false;
            int y = e.get("year").getAsInt();
            return (fromYear == null || y >= fromYear) && (toYear == null || y <= toYear);
        }
    }

    public List<JsonObject> events(String game, Filter f) {
        List<JsonObject> out = new ArrayList<>();
        for (JsonObject e : readEvents(gameDir(game).resolve(EVENTS))) if (f.test(e)) out.add(e);
        return out;
    }

    public static List<JsonObject> readEvents(Path file) {
        List<JsonObject> out = new ArrayList<>();
        try (BufferedReader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            for (String l; (l = r.readLine()) != null; ) if (!l.isBlank()) out.add(JsonParser.parseString(l).getAsJsonObject());
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + file, e);
        }
        return out;
    }

    /** The game's stats: {@code stats.json} as written at its end, or computed from the events now ({@code recompute}, or a game still running). */
    public JsonElement stats(String game, boolean recompute) {
        Path d = gameDir(game);
        if (!recompute && Files.isRegularFile(d.resolve(STATS))) return JsonParser.parseString(read(d.resolve(STATS)));
        return GameStats.of(readEvents(d.resolve(EVENTS)), meta(d)).toJson();
    }

    /* ------------------------------------------------------------------ files */

    static String read(Path f) {
        try {
            return Files.readString(f, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + f, e);
        }
    }

    static String gunzip(Path f) {
        try (InputStream in = new GZIPInputStream(Files.newInputStream(f), 1 << 16); InputStreamReader r = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            StringBuilder b = new StringBuilder();
            char[] buf = new char[1 << 16];
            for (int n; (n = r.read(buf)) > 0; ) b.append(buf, 0, n);
            return b.toString();
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + f, e);
        }
    }
}
