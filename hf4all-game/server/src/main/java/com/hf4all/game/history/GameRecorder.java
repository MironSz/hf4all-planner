package com.hf4all.game.history;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.GameObserver;
import com.hf4all.game.bot.goals.GwRocketGoal;
import com.hf4all.game.engine.GameEvents;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import com.hf4all.game.util.Json;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

/**
 * Writes the history of one headless game into its directory ({@link HistoryStore} reads it back):
 * <ul>
 * <li>{@code meta.json}: gameId, seed, config, the bot version and parameters per seat (git sha + dirty flag, the params file, its hash and the full
 * BotParams JSON), the start state id, and at the end the end year / Turn, the result and counters;</li>
 * <li>{@code events.jsonl}: the typed events, one JSON per line ({@code engine.GameEvents} plus the bot side's {@code Gw} and {@code Ship}, and
 * the Flight's ship quality), each with {@code gameId, seq, cmd, turnNo, year, seat, type};</li>
 * <li>{@code turns/<turnNo>.json.gz}: the full state when each Turn began (id {@code <gameId>:<turnNo>}), {@code turns/final.json.gz} the end;</li>
 * <li>{@code trace.jsonl.gz}: every accepted command {@code {i, turnNo, year, pending, seat, fn, args}} (the position it was sent in), so the
 * state after any command is a Turn snapshot plus that Turn's commands;</li>
 * <li>{@code stats.json}: {@link GameStats} of the events, written at the end.</li>
 * </ul>
 * Bot-side events: {@code Gw} - the gw-rocket goal's own stages ({@link GwRocketGoal}: made = a GW/TW card in space, operational, isotopes) and
 * the TW, checked when each Turn begins and emitted when one changes (once at the start with {@code initial}); {@code Ship} - each seat's Rocket
 * when each year begins, with its engines and ship quality ({@link ShipQ}); every {@code Flight} gets the flying stack's engines and Q too.
 */
public final class GameRecorder implements GameObserver {

    /** One seat's bot: its kind, parameters and the file they came from (null: the defaults). */
    public record Seat(String kind, BotParams params, String paramsFile) {}

    private final Path dir;
    private final String gameId;
    private final Long seed;
    private final List<Seat> seats;
    private final String startFrom;
    private final JsonObject meta = new JsonObject();
    private BufferedWriter events;
    private BufferedWriter trace;
    private int cmd;
    private long seq;
    private int turnNo, year;
    private String pending;
    private int startTurnNo;
    private long t0;
    private boolean[][] gw;
    private boolean finished;

    /**
     * @param dir       the game's directory (created)
     * @param gameId    the id the states and events carry (a run's directory name)
     * @param seed      the game's seed, null when resumed from a state
     * @param seats     each seat's bot (a shorter list repeats its last entry)
     * @param startFrom where the start state came from (a state id or file), null for a new game
     */
    public GameRecorder(Path dir, String gameId, Long seed, List<Seat> seats, String startFrom) {
        if (!HistoryStore.validGameId(gameId)) throw new IllegalArgumentException("Bad game id (letters, digits, - _ . only): " + gameId);
        this.dir = dir;
        this.gameId = gameId;
        this.seed = seed;
        this.seats = seats;
        this.startFrom = startFrom;
    }

    /** One bot kind and parameter set for every seat. */
    public static GameRecorder of(Path dir, String gameId, Long seed, String kind, BotParams params, String paramsFile, String startFrom) {
        return new GameRecorder(dir, gameId, seed, List.of(new Seat(kind, params, paramsFile)), startFrom);
    }

    public String gameId() { return gameId; }

    public Path dir() { return dir; }

    private Seat seat(int i) { return seats.get(Math.min(i, seats.size() - 1)); }

    /* ------------------------------------------------------------------ GameObserver */

    @Override public void started(GameState g) {
        try {
            Files.createDirectories(dir.resolve(HistoryStore.TURNS));
            events = Files.newBufferedWriter(dir.resolve(HistoryStore.EVENTS), StandardCharsets.UTF_8);
            trace = Files.newBufferedWriter(dir.resolve(HistoryStore.TRACE_PLAIN), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot start the history of " + gameId + " in " + dir, e);
        }
        t0 = System.currentTimeMillis();
        turnNo = g.turnNo;
        year = g.year;
        startTurnNo = g.turnNo;
        pending = g.pending == null ? null : g.pending.type;
        snapshot(g, String.valueOf(g.turnNo));
        writeMeta(g, null);
        gw = new boolean[g.players.size()][];
        List<Map<String, Object>> evs = new ArrayList<>();
        botEvents(g, evs, true, true);
        write(evs);
    }

    @Override public void accepted(GameState g, int seatNo, Cmd c, List<Map<String, Object>> evs) {
        cmd++;
        JsonObject t = new JsonObject();
        t.addProperty("i", cmd);
        t.addProperty("turnNo", turnNo);
        t.addProperty("year", year);
        t.addProperty("pending", pending);
        t.addProperty("seat", seatNo);
        t.addProperty("fn", c.cmd());
        t.add("args", c.args() == null ? new JsonArray() : c.args());
        line(trace, Json.write(t));
        List<Map<String, Object>> out = new ArrayList<>(evs);
        for (Map<String, Object> e : evs) if ("Flight".equals(e.get("type"))) enrichFlight(g, e);
        boolean newTurn = g.turnNo != turnNo, newYear = g.year != year;
        if (newTurn) snapshot(g, String.valueOf(g.turnNo));
        if (newTurn || newYear) botEvents(g, out, newTurn, newYear);
        write(out);
        turnNo = g.turnNo;
        year = g.year;
        pending = g.pending == null ? null : g.pending.type;
    }

    @Override public void finished(GameState g, String error) {
        if (finished || events == null) return;
        finished = true;
        try {
            events.close();
            trace.close();
            gzip(dir.resolve(HistoryStore.TRACE_PLAIN), dir.resolve(HistoryStore.TRACE));
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot close the history of " + gameId, e);
        }
        snapshot(g, HistoryStore.FINAL);
        JsonObject end = new JsonObject();
        end.addProperty("year", g.year);
        end.addProperty("turnNo", g.turnNo);
        end.addProperty("stateId", gameId + ":" + HistoryStore.FINAL);
        end.addProperty("gameOver", g.gameOver != null);
        if (g.gameOver != null) end.add("result", Json.GSON.toJsonTree(g.gameOver));
        end.addProperty("commands", cmd);
        end.addProperty("events", seq);
        end.addProperty("turns", g.turnNo - startTurnNo + 1);
        end.addProperty("millis", System.currentTimeMillis() - t0);
        end.addProperty("error", error);
        writeMeta(g, end);
        GameStats stats = GameStats.of(HistoryStore.readEvents(dir.resolve(HistoryStore.EVENTS)), meta);
        writeString(dir.resolve(HistoryStore.STATS), Json.write(stats.toJson()));
    }

    /* ------------------------------------------------------------------ the bot side */

    /** The flying stack's engines and Q, valued with the seat's own parameters. */
    private void enrichFlight(GameState g, Map<String, Object> e) {
        String craft = (String) e.get("craft");
        Integer s = (Integer) e.get("seat");
        if (s == null || craft == null || craft.equals("freighter") || craft.startsWith("cube")) return;
        Stack st = g.players.get(s).stacks.get(craft);
        if (st == null) return;
        Map<String, Object> q = ShipQ.of(g, s, st.cards, st.node, seat(s).params());
        e.put("engines", q.get("engines"));
        e.put("dry", q.get("dry"));
        e.put("q", q.get("q"));
    }

    /** {@code Gw} when the gw-rocket stages of a seat changed (each new Turn), {@code Ship} for every seat each new year. */
    private void botEvents(GameState g, List<Map<String, Object>> out, boolean newTurn, boolean newYear) {
        for (Player p : g.players) {
            int i = p.idx;
            if (newTurn) {
                String k = GwRocketGoal.gwStack(g, i);
                boolean made = k != null;
                boolean op = made && GwRocketGoal.operational(g, i) && !GwRocketGoal.isOutpost(k);
                boolean iso = made && GwRocketGoal.fuelled(g, i);
                boolean tw = made && GwRocketGoal.promotedTw(g, i);
                boolean[] now = {made, op, iso, tw, tw && op};
                boolean[] was = gw[i];
                if (was == null || !java.util.Arrays.equals(was, now)) {
                    String[] names = {"made", "operational", "isotopes", "tw", "twOperational"};
                    List<String> changes = new ArrayList<>();
                    if (was != null) for (int j = 0; j < names.length; j++) if (was[j] != now[j]) changes.add((now[j] ? "+" : "-") + names[j]);
                    Map<String, Object> e = event(g, "Gw", i);
                    for (int j = 0; j < names.length; j++) e.put(names[j], now[j]);
                    e.put("stack", k);
                    if (was == null) e.put("initial", true);
                    else e.put("changes", changes);
                    out.add(e);
                    gw[i] = now;
                }
            }
            if (newYear) {
                Map<String, Object> e = event(g, "Ship", i);
                Stack r = p.stacks.rocket;
                e.put("rocket", r != null && !r.cards.isEmpty());
                if (r != null && !r.cards.isEmpty()) {
                    int black = 0;
                    for (CardInst c : r.cards) if ("b".equals(c.side)) black++;
                    e.put("node", r.node);
                    e.put("cards", GameEvents.cards(r.cards));
                    e.put("ncards", r.cards.size());
                    e.put("blackSides", black);
                    e.putAll(ShipQ.of(g, i, r.cards, r.node, seat(i).params()));
                }
                out.add(e);
            }
        }
    }

    private static Map<String, Object> event(GameState g, String type, Integer seat) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("turnNo", g.turnNo);
        m.put("year", g.year);
        m.put("seat", seat);
        m.put("type", type);
        return m;
    }

    /* ------------------------------------------------------------------ files */

    private void write(List<Map<String, Object>> evs) {
        for (Map<String, Object> e : evs) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("gameId", gameId);
            m.put("seq", ++seq);
            m.put("cmd", cmd);
            m.putAll(e);
            line(events, Json.write(m));
        }
        try {
            if (!evs.isEmpty()) events.flush();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void line(BufferedWriter w, String s) {
        try {
            w.write(s);
            w.write('\n');
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void snapshot(GameState g, String name) {
        Path f = dir.resolve(HistoryStore.TURNS).resolve(name + ".json.gz");
        try (OutputStream o = new GZIPOutputStream(Files.newOutputStream(f), 1 << 16)) {
            o.write(Json.write(g).getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot write " + f, e);
        }
    }

    private static void gzip(Path from, Path to) throws IOException {
        try (InputStream in = Files.newInputStream(from); OutputStream o = new GZIPOutputStream(Files.newOutputStream(to), 1 << 16)) {
            in.transferTo(o);
        }
        Files.delete(from);
    }

    private void writeMeta(GameState g, JsonObject end) {
        meta.addProperty("gameId", gameId);
        if (!meta.has("created")) meta.addProperty("created", Instant.now().toString());
        meta.addProperty("seed", seed != null ? seed : g.seed);
        meta.addProperty("resumed", startFrom != null);
        meta.add("config", Json.GSON.toJsonTree(g.config));
        if (!meta.has("seats")) {
            BotVersion v = BotVersion.detect();
            JsonArray seatsJ = new JsonArray();
            for (Player p : g.players) {
                Seat s = seat(p.idx);
                JsonObject o = new JsonObject();
                o.addProperty("seat", p.idx);
                o.addProperty("name", p.name);
                o.addProperty("crew", p.crew);
                o.addProperty("faction", p.faction);
                o.addProperty("bot", s.kind());
                JsonObject ver = new JsonObject();
                ver.addProperty("sha", v.sha());
                ver.addProperty("dirty", v.dirty());
                ver.addProperty("source", v.source());
                o.add("version", ver);
                o.addProperty("paramsFile", s.paramsFile());
                String pj = s.params() == null ? null : s.params().toJson();
                o.addProperty("paramsHash", pj == null ? null : sha256(pj));
                if (pj != null) o.add("params", Json.parse(pj));
                seatsJ.add(o);
            }
            meta.add("seats", seatsJ);
            JsonObject start = new JsonObject();
            start.addProperty("stateId", gameId + ":" + g.turnNo);
            start.addProperty("turnNo", g.turnNo);
            start.addProperty("year", g.year);
            start.addProperty("from", startFrom);
            meta.add("start", start);
        }
        if (end != null) meta.add("end", end);
        writeString(dir.resolve(HistoryStore.META), Json.write(meta));
    }

    static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))).substring(0, 16);
        } catch (Exception e) {
            return null;
        }
    }

    private static void writeString(Path f, String s) {
        try {
            Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
            Files.writeString(tmp, s, StandardCharsets.UTF_8);
            Files.move(tmp, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot write " + f, e);
        }
    }

    /** The meta document as written so far. */
    public JsonElement meta() { return meta; }
}
