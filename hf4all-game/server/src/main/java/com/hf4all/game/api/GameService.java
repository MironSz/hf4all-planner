package com.hf4all.game.api;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.hf4all.game.bot.BotGame;
import com.hf4all.game.bot.BotKinds;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.BotPlayer;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.DecisionLog;
import com.hf4all.game.bot.GameChannel;
import com.hf4all.game.bot.Suggestion;
import com.hf4all.game.engine.DemoFactory;
import com.hf4all.game.engine.Scenarios;
import com.hf4all.game.engine.Movement;
import com.hf4all.game.engine.RuleError;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Roll;
import com.hf4all.game.store.GameStore;
import com.hf4all.game.store.GameTrace;
import com.hf4all.game.util.Json;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The games the server holds. Each game keeps its state, a version number
 * (bumped by every accepted command, for optimistic concurrency) and an undo
 * history with the browser's rules: up to 60 steps, cleared when dice are
 * rolled (dice are final) or the turn passes. Every change is saved to disk,
 * and every executed command is appended to the game's move trace ({@link GameTrace}).
 *
 * <p><b>Bot seats.</b> A game may seat the server's bots ({@code players[i].bot}, see {@link BotKinds}). Whenever the game changes and the
 * seat that may act now (the open decision's seat, else the current player) is a bot's, the bot acts on a background thread
 * ({@link #kick}) until a human seat is up or the game is over. A bot's step runs under the game's lock, through the same
 * code path as an HTTP command (seat check, version bump, save, trace), so the version and undo semantics stay the same; a bot's
 * step is never undoable (it clears the history), and a human cannot act for a bot seat (403). A bot that fails or makes no
 * progress stops, and the game reports it ({@code botError}).
 */
public final class GameService {

    private static final Logger LOG = Logger.getLogger(GameService.class.getName());

    /** Undo steps kept per game (the browser's rule). */
    public static final int UNDO_DEPTH = 60;

    /** HTTP-mappable failures: 404 unknown game, 409 stale version, 403 wrong seat. */
    public static final class ApiError extends RuntimeException {
        public final int status;
        public ApiError(int status, String message) {
            super(message, null, false, false);
            this.status = status;
        }
    }

    static final class Session {
        String id;
        GameState state;
        int version;
        String created;
        String updated;
        final Deque<String> history = new ArrayDeque<>();
        /** Every seat is played by the server's bots on a thread of their own ({@link BotRun}); kept with the game. */
        boolean botGame;
        /** The bots of a bot game playing it now (or last, since the server started), or null. */
        BotRun botRun;
        /** The bot seats: seat -> bot kind (empty in a game of humans). */
        final Map<Integer, String> botKinds = new TreeMap<>();
        final Map<Integer, BotPlayer> bots = new HashMap<>();
        /** Bots in the human seats' place, asked what they would do before every human step ({@link BotPlayer#suggest}). */
        final Map<Integer, BotPlayer> shadows = new HashMap<>();
        DecisionLog botLog;
        int botLogWritten;
        final AtomicBoolean botRunning = new AtomicBoolean();
        volatile boolean botRerun;
        volatile String botError;
        volatile boolean closed;
        /**
         * The cards of the human seats lost against their will ({@link GameState#booms}), numbered by {@link #lossSeq}, for the client's
         * list of losses - also those of a bot's step, which has no response of its own. In memory only, the last {@link #LOSSES_KEPT}.
         */
        final Deque<JsonObject> losses = new ArrayDeque<>();
        int lossSeq;
    }

    /** The pause after each bot act of a bot game, unless the request says otherwise: slow enough to follow in a browser. */
    public static final int BOT_DELAY_MS = 300;

    private static final int LOSSES_KEPT = 100;

    private final GameStore store;
    private final Map<String, Session> sessions = new HashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final ExecutorService botExec = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "bot-seat");
        t.setDaemon(true);
        return t;
    });

    private final java.nio.file.Path root;

    public GameService(GameStore store) { this(store, null); }

    /** {@code root}: the hf4all-game directory, whose data/*.js tables {@link #data} serves as JSON. */
    public GameService(GameStore store, java.nio.file.Path root) { this.store = store; this.root = root; }

    /** A static reference table of the client (cards, map, rules): the data/NAME.js file without its {@code window.X =} wrapper, as JSON. */
    public JsonElement data(String name) {
        if (name.equals("fuelrules")) return Json.GSON.toJsonTree(com.hf4all.game.engine.FuelTrack.clientRules()); // the Fuel Strip table
        try {
            java.nio.file.Path p = (root == null ? com.hf4all.game.Main.gameRoot() : root).resolve("data").resolve(name + ".js");
            String src = java.nio.file.Files.readString(p);
            int a = src.indexOf("= {");
            int b = src.lastIndexOf('}');
            if (a < 0 || b < a) throw new ApiError(404, "No data " + name + ".");
            return com.google.gson.JsonParser.parseString(src.substring(a + 2, b + 1));
        } catch (java.io.IOException e) {
            throw new ApiError(404, "No data " + name + ".");
        }
    }

    /* ------------------------------------------------------------ lifecycle */

    public JsonObject create(JsonObject cfg) {
        List<StateOps.PlayerConfig> players = new ArrayList<>();
        Map<Integer, String> bots = new TreeMap<>();
        JsonArray arr = cfg.has("players") && cfg.get("players").isJsonArray() ? cfg.getAsJsonArray("players") : new JsonArray();
        RuleError.check(arr.size() >= 1 && arr.size() <= 5, "A game has 1 to 5 players.");
        JsonArray recPlayers = new JsonArray();
        for (int i = 0; i < arr.size(); i++) {
            JsonObject p = arr.get(i).getAsJsonObject();
            String name = p.has("name") && !p.get("name").isJsonNull() ? p.get("name").getAsString() : null;
            int face = p.has("face") && !p.get("face").isJsonNull() ? p.get("face").getAsInt() : 0;
            players.add(new StateOps.PlayerConfig(name, p.get("crew").getAsString(), face));
            if (p.has("bot") && !p.get("bot").isJsonNull() && !p.get("bot").getAsString().isBlank()) {
                String kind = p.get("bot").getAsString();
                RuleError.check(BotKinds.known(kind), "Unknown bot \"" + kind + "\" for seat " + i + " (known: " + BotKinds.all() + ").");
                bots.put(i, kind);
            }
            JsonObject rp = new JsonObject();
            rp.addProperty("name", name);
            rp.addProperty("crew", p.get("crew").getAsString());
            rp.addProperty("face", face);
            recPlayers.add(rp);
        }
        long seed = cfg.has("seed") && !cfg.get("seed").isJsonNull() ? cfg.get("seed").getAsLong() : (random.nextInt() & 0x7fffffffL);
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
        GameState g = StateOps.newGame(seed, cycles, players, modules, quickStart, futures, heroism, noPad, noIsobank, noImplants);
        // The origin of the trace: the config as resolved (the seed drawn here included), in the shape TraceReplayTest reads.
        JsonObject rec = new JsonObject();
        rec.addProperty("seed", seed);
        rec.addProperty("cycles", cycles);
        rec.add("players", recPlayers);
        rec.add("modules", modules == null ? null : Json.GSON.toJsonTree(modules));
        rec.addProperty("quickStart", quickStart);
        rec.addProperty("futures", futures);
        rec.addProperty("heroism", heroism);
        if (noPad) rec.addProperty("noPadExplosion", true);
        if (noIsobank) rec.addProperty("noIsobank", true);
        if (noImplants) rec.addProperty("noPromotionImplants", true);
        return open(g, bots, s -> GameTrace.newGameRecord(rec, seatRoles(s)));
    }

    public JsonObject createDemo() { return open(DemoFactory.build(), Map.of(), s -> GameTrace.importRecord(s.state, seatRoles(s))); }

    /** A demo scenario (Scenarios): the new game plus the scenario's title and what to do. */
    public JsonObject createDemo(String scenario) {
        if (scenario == null || scenario.isBlank()) return createDemo();
        JsonObject o = open(Scenarios.build(scenario), Map.of(), s -> GameTrace.importRecord(s.state, seatRoles(s)));
        o.add("scenario", Json.GSON.toJsonTree(Scenarios.info(scenario)));
        return o;
    }

    /** A game file saved by the client (or exported earlier) becomes a server game. */
    public JsonObject importState(JsonElement state) {
        RuleError.check(state != null && state.isJsonObject() && state.getAsJsonObject().has("players") && state.getAsJsonObject().has("decks"), "Not a game file.");
        GameState g;
        try {
            g = Json.GSON.fromJson(state, GameState.class);
        } catch (RuntimeException e) {
            throw new RuleError("Not a game file: " + e.getMessage());
        }
        RuleError.check(g.players != null && !g.players.isEmpty() && g.turn != null, "Not a game file.");
        return open(g, Map.of(), s -> GameTrace.importRecord(s.state, seatRoles(s)));
    }

    /** {@code "human"} or {@code "bot:<kind>"} per seat, for the trace's origin record (every seat of a bot game is a GoalBot's). */
    private static Map<Integer, String> seatRoles(Session s) {
        Map<Integer, String> m = new TreeMap<>();
        for (int i = 0; i < s.state.players.size(); i++) m.put(i, s.botGame ? "bot:goal" : s.botKinds.containsKey(i) ? "bot:" + s.botKinds.get(i) : "human");
        return m;
    }

    private JsonObject open(GameState g, Map<Integer, String> bots, java.util.function.Function<Session, JsonObject> origin) {
        Session s = openSession(g, false, bots, origin);
        JsonObject out;
        synchronized (s) { out = response(s, null); }
        kick(s);
        return out;
    }

    /** A new session, saved, with the trace's origin record ({@code bots}: the bot seats of a game against the bot). */
    private Session openSession(GameState g, boolean botGame, Map<Integer, String> bots, java.util.function.Function<Session, JsonObject> origin) {
        Session s = new Session();
        s.botGame = botGame;
        synchronized (sessions) {
            do s.id = newId(); while (sessions.containsKey(s.id) || store.load(s.id) != null);
            s.state = g;
            s.version = 1;
            s.created = s.updated = Instant.now().toString();
            for (var e : bots.entrySet()) {
                RuleError.check(e.getKey() >= 0 && e.getKey() < g.players.size(), "No seat " + e.getKey() + " for a bot.");
                s.botKinds.put(e.getKey(), e.getValue());
            }
            seatBots(s);
            sessions.put(s.id, s);
        }
        synchronized (s) {
            save(s);
            store.appendTrace(s.id, origin.apply(s));
        }
        return s;
    }

    /** Build the bot of every bot seat (and a shadow bot per human seat, for the suggestions) from {@code botKinds}. */
    private void seatBots(Session s) {
        if (s.botKinds.isEmpty()) return;
        if (s.botLog == null) s.botLog = new DecisionLog(false);
        s.bots.clear();
        s.shadows.clear();
        for (var e : s.botKinds.entrySet()) s.bots.put(e.getKey(), BotKinds.create(e.getValue(), e.getKey(), BotParams.defaults(), s.botLog));
        String kind = s.botKinds.values().iterator().next();
        for (int i = 0; i < s.state.players.size(); i++) {
            if (!s.botKinds.containsKey(i)) s.shadows.put(i, BotKinds.create(kind, i, BotParams.defaults(), new DecisionLog(false)));
        }
    }

    private String newId() {
        String alphabet = "abcdefghjkmnpqrstuvwxyz23456789";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 10; i++) b.append(alphabet.charAt(random.nextInt(alphabet.length())));
        return b.toString();
    }

    Session session(String id) {
        Session s;
        boolean loaded = false;
        synchronized (sessions) {
            s = sessions.get(id);
            if (s == null) {
                JsonObject doc = store.load(id);
                if (doc == null) throw new ApiError(404, "No game " + id + ".");
                s = new Session();
                s.id = id;
                s.version = doc.get("version").getAsInt();
                s.created = doc.has("created") ? doc.get("created").getAsString() : null;
                s.updated = doc.has("updated") ? doc.get("updated").getAsString() : null;
                s.botGame = doc.has("botGame") && doc.get("botGame").getAsBoolean();
                s.state = Json.GSON.fromJson(doc.get("state"), GameState.class);
                if (doc.has("bots") && doc.get("bots").isJsonObject()) {
                    for (var e : doc.getAsJsonObject("bots").entrySet()) if (BotKinds.known(e.getValue().getAsString())) s.botKinds.put(Integer.parseInt(e.getKey()), e.getValue().getAsString());
                    seatBots(s);
                }
                sessions.put(id, s);
                loaded = true;
            }
        }
        if (loaded) kick(s); // a saved game whose bot was interrupted (server restart) goes on
        return s;
    }

    /** Load every saved game so that a bot whose Turn a server stop interrupted plays on (called once at server start). */
    public void resumeBots() {
        for (String id : store.ids()) {
            try {
                JsonObject doc = store.load(id);
                if (doc != null && doc.has("bots") && doc.get("bots").isJsonObject() && !doc.getAsJsonObject("bots").isEmpty()) session(id);
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "Cannot resume game " + id, e);
            }
        }
    }

    void save(Session s) {
        if (s.closed) return;
        JsonObject doc = new JsonObject();
        doc.addProperty("id", s.id);
        doc.addProperty("version", s.version);
        doc.addProperty("created", s.created);
        doc.addProperty("updated", s.updated);
        if (s.botGame) doc.addProperty("botGame", true);
        doc.add("state", Json.GSON.toJsonTree(s.state));
        if (!s.botKinds.isEmpty()) doc.add("bots", botsJson(s));
        store.save(s.id, doc);
    }

    private static JsonObject botsJson(Session s) {
        JsonObject b = new JsonObject();
        for (var e : s.botKinds.entrySet()) b.addProperty(String.valueOf(e.getKey()), e.getValue());
        return b;
    }

    public List<JsonObject> list() {
        List<JsonObject> out = new ArrayList<>();
        for (String id : store.ids()) {
            try {
                Session s = session(id);
                synchronized (s) { out.add(summary(s)); }
            } catch (RuntimeException e) {
                // An unreadable save is skipped, not fatal.
            }
        }
        out.sort((a, b) -> b.get("updated").getAsString().compareTo(a.get("updated").getAsString()));
        return out;
    }

    private JsonObject summary(Session s) {
        GameState g = s.state;
        JsonObject o = new JsonObject();
        o.addProperty("id", s.id);
        o.addProperty("version", s.version);
        o.addProperty("updated", s.updated == null ? "" : s.updated);
        o.addProperty("year", g.year);
        o.addProperty("totalYears", g.config.cycles * 12);
        o.addProperty("current", g.current);
        o.addProperty("gameOver", g.gameOver != null);
        if (s.botGame) o.addProperty("botRun", s.botRun != null && s.botRun.running());
        JsonArray players = new JsonArray();
        for (Player p : g.players) {
            JsonObject q = new JsonObject();
            q.addProperty("name", p.name);
            q.addProperty("faction", p.faction);
            q.addProperty("color", p.color);
            players.add(q);
        }
        o.add("players", players);
        o.add("bots", s.botKinds.isEmpty() ? null : botsJson(s));
        return o;
    }

    public boolean delete(String id) {
        synchronized (sessions) {
            Session s = sessions.remove(id);
            if (s != null) {
                s.closed = true;
                if (s.botRun != null) s.botRun.stop();
            }
            return store.delete(id);
        }
    }

    /* ------------------------------------------------------------ bot games */

    /**
     * A game of bots ({@link BotRun}): the bots' test game ({@code BotGame.Config.twoSeats}: 2 players, 7 cycles,
     * Modules 0-2 with Futures, no Pad Explosions), started at once. {@code seed} null: a random one; {@code delayMs}: the
     * pause after each bot act, so a browser can follow the game.
     */
    public JsonObject createBotGame(Long seed, int delayMs) {
        BotGame.Config cfg = BotGame.Config.twoSeats(seed != null ? seed : (random.nextInt() & 0x7fffffffL));
        List<StateOps.PlayerConfig> players = new ArrayList<>();
        JsonArray recPlayers = new JsonArray();
        for (String crew : cfg.crews()) {
            players.add(new StateOps.PlayerConfig(null, crew, 0));
            JsonObject rp = new JsonObject();
            rp.addProperty("crew", crew);
            rp.addProperty("face", 0);
            recPlayers.add(rp);
        }
        JsonObject rec = new JsonObject();
        rec.addProperty("seed", cfg.seed());
        rec.addProperty("cycles", cfg.cycles());
        rec.add("players", recPlayers);
        rec.add("modules", cfg.modules() == null ? null : Json.GSON.toJsonTree(cfg.modules()));
        rec.addProperty("futures", cfg.futures());
        if (cfg.noPadExplosion()) rec.addProperty("noPadExplosion", true);
        if (cfg.noIsobank()) rec.addProperty("noIsobank", true);
        if (cfg.noPromotionImplants()) rec.addProperty("noPromotionImplants", true);
        GameState g = StateOps.newGame(cfg.seed(), cfg.cycles(), players, cfg.modules(), false, cfg.futures(), null, cfg.noPadExplosion(), cfg.noIsobank(), cfg.noPromotionImplants());
        Session s = openSession(g, true, Map.of(), x -> GameTrace.newGameRecord(rec, seatRoles(x)));
        synchronized (s) {
            startBots(s, delayMs);
            return response(s, null);
        }
    }

    /** Let the bots (new ones, with no memory of the game so far) play a bot game on from where it stands. */
    public JsonObject startBots(String id, int delayMs) {
        Session s = session(id);
        synchronized (s) {
            if (!s.botGame) throw new ApiError(409, "Game " + id + " is not a bot game.");
            if (s.botRun != null && s.botRun.running()) throw new ApiError(409, "The bots are already playing this game.");
            RuleError.check(s.state.gameOver == null, "The game is over.");
            startBots(s, delayMs);
            return response(s, null);
        }
    }

    private void startBots(Session s, int delayMs) {
        RuleError.check(delayMs >= 0 && delayMs <= 60_000, "delayMs must be 0 to 60000.");
        s.botRun = new BotRun(this, s, delayMs, store.dir().resolve(s.id + "-bots.log"));
        s.botRun.start();
    }

    /** Stop the bots after their current act; the answer comes at once, {@code stopping} until they are done. */
    public JsonObject stopBots(String id) {
        Session s = session(id);
        synchronized (s) {
            if (s.botRun != null) s.botRun.stop();
            return botStatus(s);
        }
    }

    /** A browser watching a bot game left it (closed its tab): the bots stop after their current act, as unwatched. */
    public JsonObject leaveBots(String id) {
        Session s = session(id);
        synchronized (s) {
            if (s.botRun != null) s.botRun.leave();
            return botStatus(s);
        }
    }

    /** What the bots are doing, with the game's version and year: the cheap poll of a browser watching a bot game (it keeps them playing). */
    public JsonObject bots(String id) {
        Session s = session(id);
        synchronized (s) {
            if (s.botRun != null) s.botRun.seen();
            JsonObject o = botStatus(s);
            o.addProperty("version", s.version);
            o.addProperty("year", s.state.year);
            o.addProperty("gameOver", s.state.gameOver != null);
            return o;
        }
    }

    private static JsonObject botStatus(Session s) { return s.botRun != null ? s.botRun.status() : BotRun.idle(); }

    /* ------------------------------------------------------------ playing */

    public JsonObject get(String id) {
        Session s = session(id);
        synchronized (s) { return response(s, null); }
    }

    public JsonObject export(String id) {
        Session s = session(id);
        synchronized (s) { return Json.GSON.toJsonTree(s.state).getAsJsonObject(); }
    }

    /** The game's move trace as JSON lines ({@link GameTrace}); 404 when the game is unknown. */
    public String trace(String id) {
        Session s = session(id);
        synchronized (s) {
            String t = store.readTrace(id);
            if (t == null) throw new ApiError(404, "Game " + id + " has no trace.");
            return t;
        }
    }

    /**
     * Run a command. {@code seat} (the acting player, optional in hot-seat play)
     * must be the player whose decision it is; {@code version} (optional) must be current.
     */
    public JsonObject command(String id, Integer seat, Integer version, String cmd, JsonArray args) {
        JsonObject one = new JsonObject();
        one.addProperty("cmd", cmd);
        one.add("args", args == null ? new JsonArray() : args);
        JsonArray batch = new JsonArray();
        batch.add(one);
        return batch(id, seat, version, batch);
    }

    /**
     * Run several commands as one step (one version, one undo step); if any
     * fails, none of them is applied.
     */
    public JsonObject batch(String id, Integer seat, Integer version, JsonArray batch) {
        Session s = session(id);
        JsonObject out;
        synchronized (s) {
            checkNoBots(s);
            out = apply(s, seat, version, batch, null, null, true);
        }
        kick(s);
        return out;
    }

    /**
     * The step itself, under the session's lock: {@code bot} is the bot seat sending it (null for a human / HTTP step), {@code label} the
     * bot's reading of its command for the trace. {@code save}: write the game to disk (a bot game is saved now and then instead, see
     * {@link BotRun}).
     */
    JsonObject apply(Session s, Integer seat, Integer version, JsonArray batch, Integer bot, String label, boolean save) {
        checkVersion(s, version);
        if (batch == null || batch.isEmpty()) throw new ApiError(400, "No command.");
        GameState g = s.state;
        String snap = Json.write(g);
        int rollBefore = g.rollSeq == null ? 0 : g.rollSeq;
        String turnBefore = turnKey(g);
        List<Suggestion> suggested = null;
        List<Object[]> done = new ArrayList<>();
        try {
            for (JsonElement el : batch) {
                JsonObject c = el.getAsJsonObject();
                String cmd = c.has("cmd") && !c.get("cmd").isJsonNull() ? c.get("cmd").getAsString() : null;
                JsonArray args = c.has("args") && c.get("args").isJsonArray() ? c.getAsJsonArray("args") : new JsonArray();
                Rpc.Entry e = cmd == null ? null : Rpc.get(cmd);
                if (e == null || e.kind() != Rpc.Kind.COMMAND) throw new ApiError(400, "Unknown command " + cmd + ".");
                Args a = new Args(args);
                checkSeat(g, seat, cmd, a);
                int who = decider(g, cmd, a); // the deciding seat (recorded in the trace even for a hot-seat command without a seat)
                if (bot == null && !s.bots.isEmpty()) {
                    if (who == HOT_SEAT_ONLY) throw new ApiError(403, "In a game with a bot, auctions are bid seat by seat (see view.pending).");
                    if (s.bots.containsKey(who)) throw new ApiError(403, "Seat " + who + " is played by the bot" + (s.botError != null ? " (stopped: " + s.botError + ")" : "") + ".");
                    if (done.isEmpty() && s.shadows.containsKey(who)) suggested = suggest(s.shadows.get(who), g, who);
                }
                GameTrace.Where where = GameTrace.Where.of(g);
                Rpc.call(g, cmd, args);
                Movement.pruneEngines(g); // an engine whose card left the Rocket is gone
                done.add(new Object[] { cmd, args, seat != null ? seat : who >= 0 ? Integer.valueOf(who) : null, where });
            }
        } catch (RuntimeException ex) {
            s.state = Json.read(snap, GameState.class);
            throw ex;
        }
        if (undoable(rollBefore, turnBefore, g, bot != null)) {
            s.history.push(snap);
            while (s.history.size() > UNDO_DEPTH) s.history.removeLast();
        } else s.history.clear();
        JsonObject events = new JsonObject();
        // Cards lost in this batch, for the explosion effects (never stored).
        events.add("booms", Json.GSON.toJsonTree(g.booms == null ? List.of() : g.booms));
        if (g.booms != null) for (GameState.Boom b : g.booms) {
            if (s.botGame || s.botKinds.containsKey(b.player())) continue; // only a human sees the list of their losses
            JsonObject o = Json.GSON.toJsonTree(b).getAsJsonObject();
            o.addProperty("seq", ++s.lossSeq);
            s.losses.addLast(o);
            while (s.losses.size() > LOSSES_KEPT) s.losses.removeFirst();
        }
        g.booms = null;
        List<Roll> rolls = new ArrayList<>();
        for (Roll r : g.rolls) if (r.seq > rollBefore) rolls.add(r);
        events.add("rolls", Json.GSON.toJsonTree(rolls));
        // A sunspot event is announced once, then cleared (as the browser did).
        events.add("lastEvent", Json.GSON.toJsonTree(g.lastEvent));
        g.lastEvent = null;
        s.version++;
        s.updated = Instant.now().toString();
        if (save) save(s);
        for (int i = 0; i < done.size(); i++) {
            Object[] d = done.get(i);
            store.appendTrace(s.id, GameTrace.commandRecord(bot != null ? bot : (Integer) d[2], bot != null, (String) d[0], (JsonArray) d[1], s.version, (GameTrace.Where) d[3], label, i == 0 ? suggested : null));
        }
        return bot != null ? null : response(s, events); // a bot's step needs no view
    }

    /** What the shadow bot would do in the human's place; a failing bot never blocks the human's command. */
    private static List<Suggestion> suggest(BotPlayer shadow, GameState g, int seat) {
        try {
            List<Suggestion> out = shadow.suggest(Json.read(Json.write(g), GameState.class), seat);
            return out == null || out.isEmpty() ? null : out;
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "suggest() failed for seat " + seat, e);
            return null;
        }
    }

    /**
     * The undo rule of a step: a step that rolled dice or passed the Turn cannot be taken back, and neither can a bot's step
     * (the human would otherwise take back the bot's decisions); the history is then cleared.
     */
    public static boolean undoable(int rollBefore, String turnBefore, GameState after, boolean bot) {
        int rollAfter = after.rollSeq == null ? 0 : after.rollSeq;
        return rollAfter == rollBefore && turnKey(after).equals(turnBefore) && !bot;
    }

    public JsonObject undo(String id, Integer version) {
        Session s = session(id);
        synchronized (s) {
            checkNoBots(s);
            checkVersion(s, version);
            if (s.history.isEmpty()) {
                throw new RuleError(s.bots.containsKey(Pendings.seat(s.state)) ? "Nothing to undo - the bot is playing." : s.state.diceLocked ? "Nothing to undo - dice are final." : "Nothing to undo.");
            }
            s.state = Json.read(s.history.pop(), GameState.class);
            s.version++;
            s.updated = Instant.now().toString();
            save(s);
            store.appendTrace(s.id, GameTrace.undoRecord(s.version));
            JsonObject out = response(s, null);
            kick(s);
            return out;
        }
    }

    /**
     * Back to the position before trace record {@code to} (a command on the live line, see {@link GameTrace#liveLine}): the state is rebuilt by
     * replaying the trace up to that record, nothing is deleted from the trace (an {@code undo} record with {@code to} is appended), the
     * one-step history is cleared and the game's bots start afresh from the new position (their plan memory is gone; a bot seat that is up acts).
     */
    public JsonObject undoTo(String id, Integer version, int to) {
        Session s = session(id);
        synchronized (s) {
            checkNoBots(s);
            checkVersion(s, version);
            List<JsonObject> recs = GameTrace.read(store.traceFile(id));
            RuleError.check(to >= 1 && to < recs.size() && !GameTrace.UNDO.equals(recs.get(to).get("fn").getAsString()), "No command #" + to + " in the trace.");
            RuleError.check(GameTrace.liveLine(recs).contains(to), "Command #" + to + " was already undone.");
            GameState g;
            try {
                g = GameTrace.replayBefore(recs, to);
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "Game " + id + ": replay to #" + to + " failed", e);
                throw new RuleError("The trace cannot be replayed to #" + to + ": " + e.getMessage());
            }
            s.state = g;
            s.history.clear();
            s.version++;
            s.updated = Instant.now().toString();
            save(s);
            store.appendTrace(s.id, GameTrace.undoRecord(s.version, to));
            if (!s.botKinds.isEmpty()) {
                if (s.botLog != null) s.botLog.note(g, s.botKinds.keySet().iterator().next(), "the game went back to trace record #" + to + " (version " + s.version + "): the bots start afresh");
                seatBots(s);
                s.botError = null;
            }
            JsonObject out = response(s, null);
            kick(s);
            return out;
        }
    }

    /** The positions the game can go back to ({@link GameTrace#points}): every command of the live line, in trace order. */
    public List<GameTrace.Point> rewindPoints(String id) {
        Session s = session(id);
        synchronized (s) {
            String t = store.readTrace(id);
            if (t == null) throw new ApiError(404, "Game " + id + " has no trace.");
            return GameTrace.points(GameTrace.parse(t));
        }
    }

    /** A read-only query (dialog previews); runs on a copy so it can never change the game. */
    public JsonElement query(String id, String cmd, JsonArray args) {
        Session s = session(id);
        GameState copy;
        synchronized (s) { copy = Json.read(Json.write(s.state), GameState.class); }
        Rpc.Entry e = Rpc.get(cmd);
        if (e == null || e.kind() != Rpc.Kind.QUERY) throw new ApiError(400, "Unknown query " + cmd + ".");
        return Json.GSON.toJsonTree(Rpc.call(copy, cmd, args));
    }

    /** While the bots play a game, nobody else moves in it. */
    private static void checkNoBots(Session s) {
        if (s.botRun != null && s.botRun.running()) throw new ApiError(409, "The bots are playing this game - stop them first.");
    }

    private static void checkVersion(Session s, Integer version) {
        if (version != null && version != s.version) {
            throw new ApiError(409, "The game changed (version " + s.version + ", yours " + version + "). Reload it.");
        }
    }

    private static final java.util.Set<String> AUCTION_SEAT_CMDS = java.util.Set.of("ops.bid", "ops.pass", "ops.chooseWinner", "contracts.bid", "contracts.pass", "contracts.chooseWinner");

    /** {@link #decider}'s answer for the one-shot auction resolution, which hot-seat play alone may send (no seat). */
    private static final int HOT_SEAT_ONLY = -2;

    /** The seat whose decision {@code cmd} is right now (or {@link #HOT_SEAT_ONLY}). */
    private static int decider(GameState g, String cmd, Args a) {
        if (cmd.startsWith("negotiation.")) return a.integer(0, -1);
        if ((cmd.equals("events.resolveBudgetCut") || cmd.equals("events.resolveRegime") || cmd.equals("events.resolveGlitch") || cmd.equals("events.resolvePadExplosion") || cmd.equals("events.resolveFreighterDecom") || cmd.equals("politics.resolveTally")
                || cmd.equals("politics.resolveRepresentation") || cmd.equals("politics.resolveMartial") || cmd.equals("politics.resolveInsurance")
                || cmd.equals("politics.resolveLegacy") || cmd.equals("politics.resolveBaton") || cmd.equals("politics.resolveCubeSwap"))
                && g.pending != null && g.pending.queue != null) return g.pending.queue.get(0);
        if ((cmd.equals("contracts.resolveLate") || cmd.equals("contracts.resolveInsurance") || cmd.equals("contracts.resolveDelegates") || cmd.equals("contracts.resolveColonyTax") || cmd.equals("colonists.resolveQueue") || cmd.equals("colonists.resolveRobots") || cmd.equals("colonists.resolveFreeze") || cmd.equals("colonists.resolveAge") || cmd.equals("futures.resolveGrant") || cmd.equals("contracts.resolveChipjack") || cmd.equals("contracts.resolveSwap") || cmd.equals("contracts.resolveDiscard") || cmd.equals("contracts.resolveWarden") || cmd.equals("starship.resolvePassenger")) && g.pending != null && g.pending.queue != null) return g.pending.queue.get(0);
        if (cmd.equals("ops.resolveAuction") || cmd.equals("contracts.resolveAuction")) return HOT_SEAT_ONLY; // everyone's bids in one command: hot-seat play only (no seat)
        if (AUCTION_SEAT_CMDS.contains(cmd)) return Pendings.seat(g); // the bidder whose turn it is; after a tie the initiator
        if (cmd.equals("events.awardHeroism")) return g.firstPlayer; // decided by vote at the table; over the API the 1st Player records the table's choice
        return g.current;
    }

    /** Hot-seat play may omit the seat; when given it must be the deciding player. */
    private static void checkSeat(GameState g, Integer seat, String cmd, Args a) {
        if (seat == null) return;
        int who = decider(g, cmd, a);
        if (who == HOT_SEAT_ONLY)
            throw new ApiError(403, "With a seat, auctions are bid seat by seat: " + (cmd.startsWith("ops") ? "ops.bid / ops.pass" : "contracts.bid / contracts.pass") + " (see view.pending).");
        if (seat != who) throw new ApiError(403, "Seat " + seat + " cannot do that now (it is player " + who + "'s decision).");
    }

    public static String turnKey(GameState g) { return g.year + ":" + g.current + ":" + g.turnNo; }

    private JsonObject response(Session s, JsonObject events) {
        JsonObject o = new JsonObject();
        o.addProperty("id", s.id);
        o.addProperty("version", s.version);
        o.addProperty("canUndo", !s.history.isEmpty());
        o.add("state", Json.GSON.toJsonTree(s.state));
        o.add("view", Json.GSON.toJsonTree(ViewModel.of(s.state)));
        if (s.botGame) o.add("botRun", botStatus(s));
        if (events != null) o.add("events", events);
        o.addProperty("lossSeq", s.lossSeq);
        JsonArray losses = new JsonArray();
        for (JsonObject l : s.losses) losses.add(l);
        o.add("losses", losses);
        if (!s.botKinds.isEmpty()) {
            o.add("bots", botsJson(s));
            o.addProperty("botBusy", s.botRunning.get());
            o.addProperty("botError", s.botError);
        }
        return o;
    }

    /* ------------------------------------------------------------ the bot seats */

    /** The game as the bot reaches it: a command goes through {@link #apply} under the session's lock, like an HTTP command. */
    private final class ServiceChannel implements GameChannel {
        private final Session s;

        ServiceChannel(Session s) { this.s = s; }

        @Override public GameState state() { return s.state; }

        @Override public Result send(int seat, Cmd c) {
            JsonObject one = new JsonObject();
            one.addProperty("cmd", c.cmd());
            one.add("args", c.args());
            JsonArray batch = new JsonArray();
            batch.add(one);
            try {
                apply(s, seat, null, batch, seat, c.label(), true);
                return new Result(true, null);
            } catch (RuleError | ApiError e) {
                return new Result(false, e.getMessage());
            }
        }
    }

    /** Let the game's bots act if a bot seat is up (returns at once; the bot plays on a background thread). */
    private void kick(Session s) {
        if (s.bots.isEmpty() || s.botError != null || s.closed) return;
        s.botRerun = true;
        if (s.botRunning.compareAndSet(false, true)) botExec.submit(() -> runBots(s));
    }

    /** The bot runner: one {@link BotPlayer#act} per iteration while a bot seat is up, with {@code BotGame}'s idle guard. */
    private void runBots(Session s) {
        int idle = 0;
        try {
            while (true) {
                s.botRerun = false;
                synchronized (s) {
                    if (s.closed) return;
                    GameState g = s.state;
                    if (g.gameOver != null) return;
                    int seat = Pendings.seat(g);
                    BotPlayer bot = s.bots.get(seat);
                    if (bot == null) return;
                    int before = s.version;
                    try {
                        bot.act(new ServiceChannel(s));
                    } catch (RuntimeException e) {
                        s.botError = "Bot " + seat + " failed at " + where(s.state) + ": " + e;
                        LOG.log(Level.WARNING, "Game " + s.id + ": " + s.botError, e);
                        return;
                    } finally {
                        flushBotLog(s);
                    }
                    if (s.version == before) {
                        if (++idle > 3) {
                            GameState now = s.state;
                            s.botError = "Bot " + seat + " makes no progress at " + where(now) + (now.pending != null ? " pending " + now.pending.type : "") + (now.move != null ? " move at " + now.move.node : "") + " op=" + now.turn.op;
                            LOG.warning("Game " + s.id + ": " + s.botError);
                            return;
                        }
                    } else idle = 0;
                }
            }
        } finally {
            s.botRunning.set(false);
            if (s.botRerun) kick(s); // a change that arrived while the runner was finishing
        }
    }

    private static String where(GameState g) { return "Y" + g.year + " t" + g.turnNo + " P" + g.current; }

    /** The bots' decision log goes to {@code <id>.bot.log} as it grows. */
    private void flushBotLog(Session s) {
        if (s.botLog == null || s.closed) return;
        List<String> lines = s.botLog.lines();
        if (lines.size() > s.botLogWritten) {
            try {
                store.appendBotLog(s.id, new ArrayList<>(lines.subList(s.botLogWritten, lines.size())));
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "Cannot write the bot log of " + s.id, e);
            }
            s.botLogWritten = lines.size();
        }
    }
}
