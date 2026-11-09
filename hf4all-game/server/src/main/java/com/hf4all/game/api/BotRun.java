package com.hf4all.game.api;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.BotPlayer;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.DecisionLog;
import com.hf4all.game.bot.GameChannel;
import com.hf4all.game.bot.GoalBot;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.engine.RuleError;
import com.hf4all.game.model.GameState;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The {@link GoalBot}s playing every seat of a server game, on a thread of their own: the runner of {@code BotGame}
 * (the seat that may act gets the next unit of work, until {@code gameOver}), with each command going through
 * {@link GameService#apply} under the session's lock, so the version moves and a browser watching the game sees every
 * step. The bots start with no memory of the game so far, as {@code BotGame.resume} does. The game is saved every
 * {@link #SAVE_EVERY_MS} and when the run ends; the decision log goes to {@code <saves>/<id>-bots.log}.
 *
 * <p>The bots play only while a browser watches the game: its poll calls {@link #seen}, closing the tab calls
 * {@link #leave}, and with no poll for {@link #WATCH_TIMEOUT_MS} the bots stop by themselves. Either way the status says
 * {@code unwatched}, and the next browser that opens the game lets new bots play on (a Stop asked for stays).
 */
final class BotRun {

    private static final Logger LOG = Logger.getLogger(BotRun.class.getName());
    private static final long SAVE_EVERY_MS = 2000;
    /** Longer than a minute: a browser polls a hidden tab only about once a minute. */
    static final long WATCH_TIMEOUT_MS = 90_000;
    private static final Set<String> AUCTION_CMDS = Set.of("ops.bid", "ops.pass", "ops.chooseWinner", "contracts.bid", "contracts.pass", "contracts.chooseWinner");

    private final GameService games;
    private final GameService.Session s;
    private final int delayMs;
    private final Path logFile;
    private final DecisionLog log = new DecisionLog(false);
    private volatile boolean stop;
    private volatile boolean running = true;
    private volatile int acts;
    private volatile String error;
    private volatile long seen = System.currentTimeMillis();
    /** Why the bots stop: "stopped" (asked for) or "unwatched" (nobody watches the game); the first reason stays. */
    private volatile String stopReason;
    private int commands;
    private long saved = System.currentTimeMillis();

    BotRun(GameService games, GameService.Session s, int delayMs, Path logFile) {
        this.games = games;
        this.s = s;
        this.delayMs = delayMs;
        this.logFile = logFile;
    }

    void start() { Thread.ofPlatform().name("bots-" + s.id).daemon().start(this::run); }

    boolean running() { return running; }

    /** Stop after the current act (a bot's unit of work is never cut in half). */
    void stop() { stop("stopped"); }

    /** The last browser watching the game left it: stop as {@link #stop} does, as unwatched. */
    void leave() { stop("unwatched"); }

    /** A browser watches the game. */
    void seen() { seen = System.currentTimeMillis(); }

    private synchronized void stop(String why) {
        if (stopReason == null) stopReason = why;
        stop = true;
    }

    JsonObject status() {
        JsonObject o = new JsonObject();
        o.addProperty("running", running);
        o.addProperty("stopping", running && stop);
        o.addProperty("acts", acts);
        o.addProperty("delayMs", delayMs);
        if ("unwatched".equals(stopReason)) o.addProperty("unwatched", true);
        if (error != null) o.addProperty("error", error);
        return o;
    }

    /** The status of a bot game nobody plays now (the server restarted, or never started its bots): unwatched, so an opening browser lets bots play on. */
    static JsonObject idle() {
        JsonObject o = new JsonObject();
        o.addProperty("running", false);
        o.addProperty("acts", 0);
        o.addProperty("unwatched", true);
        return o;
    }

    private void run() {
        try {
            BotParams params = BotParams.defaults();
            Channel channel = new Channel();
            List<BotPlayer> bots = new ArrayList<>();
            for (int i = 0; i < s.state.players.size(); i++) bots.add(new GoalBot(i, params, new InProcessRoutePlanner(params), log));
            int idle = 0;
            while (!stop && s.state.gameOver == null) {
                if (System.currentTimeMillis() - seen > WATCH_TIMEOUT_MS) {
                    leave();
                    break;
                }
                GameState g = s.state;
                int seat = g.pending != null ? Pendings.seat(g) : g.current;
                int before = commands;
                int year = g.year;
                bots.get(seat).act(channel);
                acts++;
                log.homeBernals(s.state, year);
                if (commands == before) {
                    if (++idle > 3) throw new IllegalStateException("Bot " + seat + " makes no progress in year " + s.state.year + (s.state.pending != null ? " (pending " + s.state.pending.type + ")" : ""));
                } else idle = 0;
                if (delayMs > 0) Thread.sleep(delayMs);
            }
            if (s.state.gameOver != null) log.result(s.state);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException | OutOfMemoryError e) {
            error = e.toString();
            LOG.log(Level.WARNING, "The bots of game " + s.id + " stopped", e);
        } finally {
            synchronized (s) { games.save(s); }
            running = false;
            try {
                log.writeTo(logFile);
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "Cannot write the bot log " + logFile, e);
            }
        }
    }

    /** The bots' way into the session: {@code InProcessChannel}'s guarantees, through {@link GameService#apply}. */
    private final class Channel implements GameChannel {

        @Override public GameState state() { return s.state; }

        @Override public Result send(int seat, Cmd c) {
            GameState g = s.state;
            int who = AUCTION_CMDS.contains(c.cmd()) || g.pending != null ? Pendings.seat(g) : g.current;
            if (c.cmd().startsWith("negotiation.")) who = seat;
            if (seat != who) throw new IllegalStateException("Bot " + seat + " sends " + c.cmd() + " but it is seat " + who + "'s decision.");
            JsonObject one = new JsonObject();
            one.addProperty("cmd", c.cmd());
            one.add("args", c.args() == null ? new JsonArray() : c.args());
            JsonArray batch = new JsonArray();
            batch.add(one);
            commands++;
            synchronized (s) {
                try {
                    long now = System.currentTimeMillis();
                    boolean save = now - saved >= SAVE_EVERY_MS;
                    games.apply(s, null, null, batch, seat, c.label(), save);
                    if (save) saved = now;
                    return new Result(true, null);
                } catch (RuleError e) {
                    return new Result(false, e.getMessage());
                }
            }
        }
    }
}
