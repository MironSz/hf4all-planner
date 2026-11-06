package com.hf4all.game.api;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.hf4all.game.bot.BotGame;
import com.hf4all.game.engine.DemoFactory;
import com.hf4all.game.engine.Scenarios;
import com.hf4all.game.engine.Movement;
import com.hf4all.game.engine.RuleError;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Roll;
import com.hf4all.game.store.GameStore;
import com.hf4all.game.util.Json;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The games the server holds. Each game keeps its state, a version number
 * (bumped by every accepted command, for optimistic concurrency) and an undo
 * history with the browser's rules: up to 60 steps, cleared when dice are
 * rolled (dice are final) or the turn passes. Every change is saved to disk.
 */
public final class GameService {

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
        /** Both seats are played by the server's bots ({@link BotRun}); kept with the game. */
        boolean botGame;
        /** The bots playing it now (or last, since the server started), or null. */
        BotRun bots;
    }

    /** The pause after each bot act of a bot game, unless the request says otherwise: slow enough to follow in a browser. */
    public static final int BOT_DELAY_MS = 300;

    private final GameStore store;
    private final Map<String, Session> sessions = new HashMap<>();
    private final SecureRandom random = new SecureRandom();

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
        JsonArray arr = cfg.has("players") && cfg.get("players").isJsonArray() ? cfg.getAsJsonArray("players") : new JsonArray();
        RuleError.check(arr.size() >= 1 && arr.size() <= 5, "A game has 1 to 5 players.");
        for (JsonElement e : arr) {
            JsonObject p = e.getAsJsonObject();
            players.add(new StateOps.PlayerConfig(p.has("name") && !p.get("name").isJsonNull() ? p.get("name").getAsString() : null,
                    p.get("crew").getAsString(), p.has("face") ? p.get("face").getAsInt() : 0));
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
        return open(StateOps.newGame(seed, cycles, players, modules, quickStart, futures, heroism, noPad));
    }

    public JsonObject createDemo() { return open(DemoFactory.build()); }

    /** A demo scenario (Scenarios): the new game plus the scenario's title and what to do. */
    public JsonObject createDemo(String scenario) {
        if (scenario == null || scenario.isBlank()) return createDemo();
        JsonObject o = open(Scenarios.build(scenario));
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
        return open(g);
    }

    private JsonObject open(GameState g) { return response(openSession(g, false), null); }

    private Session openSession(GameState g, boolean botGame) {
        Session s = new Session();
        s.botGame = botGame;
        synchronized (sessions) {
            do s.id = newId(); while (sessions.containsKey(s.id) || store.load(s.id) != null);
            s.state = g;
            s.version = 1;
            s.created = s.updated = Instant.now().toString();
            sessions.put(s.id, s);
        }
        synchronized (s) { save(s); }
        return s;
    }

    private String newId() {
        String alphabet = "abcdefghjkmnpqrstuvwxyz23456789";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 10; i++) b.append(alphabet.charAt(random.nextInt(alphabet.length())));
        return b.toString();
    }

    Session session(String id) {
        synchronized (sessions) {
            Session s = sessions.get(id);
            if (s != null) return s;
            JsonObject doc = store.load(id);
            if (doc == null) throw new ApiError(404, "No game " + id + ".");
            s = new Session();
            s.id = id;
            s.version = doc.get("version").getAsInt();
            s.created = doc.has("created") ? doc.get("created").getAsString() : null;
            s.updated = doc.has("updated") ? doc.get("updated").getAsString() : null;
            s.botGame = doc.has("botGame") && doc.get("botGame").getAsBoolean();
            s.state = Json.GSON.fromJson(doc.get("state"), GameState.class);
            sessions.put(id, s);
            return s;
        }
    }

    void save(Session s) {
        JsonObject doc = new JsonObject();
        doc.addProperty("id", s.id);
        doc.addProperty("version", s.version);
        doc.addProperty("created", s.created);
        doc.addProperty("updated", s.updated);
        if (s.botGame) doc.addProperty("botGame", true);
        doc.add("state", Json.GSON.toJsonTree(s.state));
        store.save(s.id, doc);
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
        if (s.botGame) o.addProperty("bots", s.bots != null && s.bots.running());
        JsonArray players = new JsonArray();
        for (Player p : g.players) {
            JsonObject q = new JsonObject();
            q.addProperty("name", p.name);
            q.addProperty("faction", p.faction);
            q.addProperty("color", p.color);
            players.add(q);
        }
        o.add("players", players);
        return o;
    }

    public boolean delete(String id) {
        synchronized (sessions) {
            Session s = sessions.remove(id);
            if (s != null && s.bots != null) s.bots.stop();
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
        for (String crew : cfg.crews()) players.add(new StateOps.PlayerConfig(null, crew, 0));
        Session s = openSession(StateOps.newGame(cfg.seed(), cfg.cycles(), players, cfg.modules(), false, cfg.futures(), null, cfg.noPadExplosion()), true);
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
            if (s.bots != null && s.bots.running()) throw new ApiError(409, "The bots are already playing this game.");
            RuleError.check(s.state.gameOver == null, "The game is over.");
            startBots(s, delayMs);
            return response(s, null);
        }
    }

    private void startBots(Session s, int delayMs) {
        RuleError.check(delayMs >= 0 && delayMs <= 60_000, "delayMs must be 0 to 60000.");
        s.bots = new BotRun(this, s, delayMs, store.dir().resolve(s.id + "-bots.log"));
        s.bots.start();
    }

    /** Stop the bots after their current act; the answer comes at once, {@code bots.stopping} until they are done. */
    public JsonObject stopBots(String id) {
        Session s = session(id);
        synchronized (s) {
            if (s.bots != null) s.bots.stop();
            return botStatus(s);
        }
    }

    /** A browser watching a bot game left it (closed its tab): the bots stop after their current act, as unwatched. */
    public JsonObject leaveBots(String id) {
        Session s = session(id);
        synchronized (s) {
            if (s.bots != null) s.bots.leave();
            return botStatus(s);
        }
    }

    /** What the bots are doing, with the game's version and year: the cheap poll of a browser watching a bot game (it keeps them playing). */
    public JsonObject bots(String id) {
        Session s = session(id);
        synchronized (s) {
            if (s.bots != null) s.bots.seen();
            JsonObject o = botStatus(s);
            o.addProperty("version", s.version);
            o.addProperty("year", s.state.year);
            o.addProperty("gameOver", s.state.gameOver != null);
            return o;
        }
    }

    private static JsonObject botStatus(Session s) { return s.bots != null ? s.bots.status() : BotRun.idle(); }

    /* ------------------------------------------------------------ playing */

    public JsonObject get(String id) {
        Session s = session(id);
        synchronized (s) { return response(s, null); }
    }

    public JsonObject export(String id) {
        Session s = session(id);
        synchronized (s) { return Json.GSON.toJsonTree(s.state).getAsJsonObject(); }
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
        synchronized (s) {
            checkNoBots(s);
            return response(s, apply(s, seat, version, batch, true));
        }
    }

    /**
     * {@link #batch} on a session whose lock the caller holds; returns the events. {@code save}: write the game to disk
     * (a bot game is saved now and then instead, see {@link BotRun}).
     */
    JsonObject apply(Session s, Integer seat, Integer version, JsonArray batch, boolean save) {
        checkVersion(s, version);
        if (batch == null || batch.isEmpty()) throw new ApiError(400, "No command.");
        GameState g = s.state;
        String snap = Json.write(g);
        int rollBefore = g.rollSeq == null ? 0 : g.rollSeq;
        String turnBefore = turnKey(g);
        try {
            for (JsonElement el : batch) {
                JsonObject c = el.getAsJsonObject();
                String cmd = c.has("cmd") && !c.get("cmd").isJsonNull() ? c.get("cmd").getAsString() : null;
                JsonArray args = c.has("args") && c.get("args").isJsonArray() ? c.getAsJsonArray("args") : new JsonArray();
                Rpc.Entry e = cmd == null ? null : Rpc.get(cmd);
                if (e == null || e.kind() != Rpc.Kind.COMMAND) throw new ApiError(400, "Unknown command " + cmd + ".");
                checkSeat(g, seat, cmd, new Args(args));
                Rpc.call(g, cmd, args);
                Movement.pruneEngines(g); // an engine whose card left the Rocket is gone
            }
        } catch (RuntimeException ex) {
            s.state = Json.read(snap, GameState.class);
            throw ex;
        }
        int rollAfter = g.rollSeq == null ? 0 : g.rollSeq;
        boolean rolled = rollAfter != rollBefore;
        if (rolled || !turnKey(g).equals(turnBefore)) s.history.clear();
        else {
            s.history.push(snap);
            while (s.history.size() > 60) s.history.removeLast();
        }
        JsonObject events = new JsonObject();
        // Cards lost in this batch, for the explosion effects (never stored).
        events.add("booms", Json.GSON.toJsonTree(g.booms == null ? List.of() : g.booms));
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
        return events;
    }

    public JsonObject undo(String id, Integer version) {
        Session s = session(id);
        synchronized (s) {
            checkNoBots(s);
            checkVersion(s, version);
            if (s.history.isEmpty()) {
                throw new RuleError(s.state.diceLocked ? "Nothing to undo - dice are final." : "Nothing to undo.");
            }
            s.state = Json.read(s.history.pop(), GameState.class);
            s.version++;
            s.updated = Instant.now().toString();
            save(s);
            return response(s, null);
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
        if (s.bots != null && s.bots.running()) throw new ApiError(409, "The bots are playing this game - stop them first.");
    }

    private static void checkVersion(Session s, Integer version) {
        if (version != null && version != s.version) {
            throw new ApiError(409, "The game changed (version " + s.version + ", yours " + version + "). Reload it.");
        }
    }

    private static final java.util.Set<String> AUCTION_SEAT_CMDS = java.util.Set.of("ops.bid", "ops.pass", "ops.chooseWinner", "contracts.bid", "contracts.pass", "contracts.chooseWinner");

    /** Hot-seat play may omit the seat; when given it must be the deciding player. */
    private static void checkSeat(GameState g, Integer seat, String cmd, Args a) {
        if (seat == null) return;
        int who;
        if (cmd.startsWith("negotiation.")) who = a.integer(0, -1);
        else if ((cmd.equals("events.resolveBudgetCut") || cmd.equals("events.resolveRegime") || cmd.equals("events.resolveGlitch") || cmd.equals("events.resolvePadExplosion") || cmd.equals("events.resolveFreighterDecom") || cmd.equals("politics.resolveTally")
                || cmd.equals("politics.resolveRepresentation") || cmd.equals("politics.resolveMartial") || cmd.equals("politics.resolveInsurance")
                || cmd.equals("politics.resolveLegacy") || cmd.equals("politics.resolveBaton") || cmd.equals("politics.resolveCubeSwap"))
                && g.pending != null && g.pending.queue != null) who = g.pending.queue.get(0);
        else if ((cmd.equals("contracts.resolveLate") || cmd.equals("contracts.resolveInsurance") || cmd.equals("contracts.resolveDelegates") || cmd.equals("contracts.resolveColonyTax") || cmd.equals("colonists.resolveQueue") || cmd.equals("colonists.resolveRobots") || cmd.equals("colonists.resolveFreeze") || cmd.equals("colonists.resolveAge") || cmd.equals("futures.resolveGrant") || cmd.equals("contracts.resolveChipjack") || cmd.equals("contracts.resolveSwap") || cmd.equals("contracts.resolveDiscard") || cmd.equals("contracts.resolveWarden") || cmd.equals("starship.resolvePassenger")) && g.pending != null && g.pending.queue != null) who = g.pending.queue.get(0);
        else if (cmd.equals("ops.resolveAuction") || cmd.equals("contracts.resolveAuction")) // everyone's bids in one command: hot-seat play only (no seat)
            throw new ApiError(403, "With a seat, auctions are bid seat by seat: " + (cmd.startsWith("ops") ? "ops.bid / ops.pass" : "contracts.bid / contracts.pass") + " (see view.pending).");
        else if (AUCTION_SEAT_CMDS.contains(cmd)) who = Pendings.seat(g); // the bidder whose turn it is; after a tie the initiator
        else if (cmd.equals("events.awardHeroism")) who = g.firstPlayer; // decided by vote at the table; over the API the 1st Player records the table's choice
        else who = g.current;
        if (seat != who) throw new ApiError(403, "Seat " + seat + " cannot do that now (it is player " + who + "'s decision).");
    }

    private static String turnKey(GameState g) { return g.year + ":" + g.current + ":" + g.turnNo; }

    private JsonObject response(Session s, JsonObject events) {
        JsonObject o = new JsonObject();
        o.addProperty("id", s.id);
        o.addProperty("version", s.version);
        o.addProperty("canUndo", !s.history.isEmpty());
        o.add("state", Json.GSON.toJsonTree(s.state));
        o.add("view", Json.GSON.toJsonTree(ViewModel.of(s.state)));
        if (s.botGame) o.add("bots", botStatus(s));
        if (events != null) o.add("events", events);
        return o;
    }
}
