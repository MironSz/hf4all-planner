package com.hf4all.game.bot.tune;

import com.hf4all.game.Main;
import com.hf4all.game.bot.BotFactory;
import com.hf4all.game.bot.BotGame;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.BotPlayer;
import com.hf4all.game.bot.DecisionLog;
import com.hf4all.game.bot.GameChannel;
import com.hf4all.game.bot.GoalBot;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Events;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Score;
import com.hf4all.game.util.Json;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * One tuning game (BOT-TUNING section 3.1): the candidate's {@link GoalBot} on one seat, the opponents on the others (in
 * seat order), the standard goals, a wall-clock limit; the result is a {@link GameMetrics}. From the command line one JVM
 * process plays the given seeds one after another and writes a JSON array of metrics:
 *
 * <pre>
 *   java -Dgame.root=... -cp ... com.hf4all.game.bot.tune.TuneGame seedsCsv candidate.json candidateSeat opponent.json... out.json
 * </pre>
 *
 * System properties: {@code tune.cycles} (default 7, the standard game), {@code tune.hardLimit} (seconds, default 1200),
 * {@code tune.commit} (the commit id, else read from git).
 */
public final class TuneGame {

    private TuneGame() {}

    /** A played game: the metrics and the decision log (for the determinism check). */
    record Played(GameMetrics metrics, DecisionLog log) {}

    public static GameMetrics play(long seed, BotParams candidate, int candidateSeat, List<BotParams> opponents, BotGame.Config base, long timeLimitMillis) {
        return run(seed, candidate, candidateSeat, opponents, base, timeLimitMillis).metrics();
    }

    static Played run(long seed, BotParams candidate, int candidateSeat, List<BotParams> opponents, BotGame.Config base, long timeLimitMillis) {
        BotGame.Config cfg = new BotGame.Config(seed, base.cycles(), crews(seed, base.crews().size()), base.modules(), base.futures());
        int seats = cfg.crews().size();
        if (candidateSeat < 0 || candidateSeat >= seats) throw new IllegalArgumentException("Candidate seat " + candidateSeat + " of " + seats);
        if (opponents.size() != seats - 1) throw new IllegalArgumentException("Need " + (seats - 1) + " opponents, got " + opponents.size());
        List<BotParams> params = new ArrayList<>();
        for (int i = 0, k = 0; i < seats; i++) params.add(i == candidateSeat ? candidate : opponents.get(k++));
        List<String> hashes = new ArrayList<>();
        for (BotParams p : params) hashes.add(ParamSpace.hash(p));

        DecisionLog log = new DecisionLog();
        InProcessRoutePlanner[] planners = new InProcessRoutePlanner[seats];
        long t0 = System.currentTimeMillis();
        BotGame.Result r = null;
        String error = null;
        int[] acting = {-1};
        try {
            r = BotGame.play(cfg, params, log, 200_000, t0 + timeLimitMillis, tracking((seat, p, routes, l) -> {
                if (routes instanceof InProcessRoutePlanner ip) planners[seat] = ip;
                return new GoalBot(seat, p, routes, l);
            }, acting));
        } catch (RuntimeException e) {
            error = e.getClass().getSimpleName() + ": " + e.getMessage();
        }
        long millis = r != null ? r.millis() : System.currentTimeMillis() - t0;

        List<Integer> vp = new ArrayList<>(), home = new ArrayList<>(), frozen = new ArrayList<>(), turns = new ArrayList<>(), aquas = new ArrayList<>(),
                factories = new ArrayList<>(), colonies = new ArrayList<>(), parades = new ArrayList<>(), claims = new ArrayList<>(),
                refusals = new ArrayList<>(), hard = new ArrayList<>(), soft = new ArrayList<>();
        List<Long> searches = new ArrayList<>(), searchMillis = new ArrayList<>();
        GameState g = r != null ? r.state() : null;
        for (int i = 0; i < seats; i++) {
            Score s = g == null ? null : score(g, i);
            Player p = g == null ? null : g.players.get(i);
            vp.add(s == null ? 0 : s.total);
            claims.add(s == null ? 0 : s.claims);
            factories.add(s == null ? 0 : s.factories);
            colonies.add(s == null ? 0 : s.colonies);
            aquas.add(p == null ? 0 : p.aquas);
            parades.add(p == null ? 0 : p.glories.size());
            home.add(log.homeBernalYear(i));
            frozen.add(log.frozenTurns(i));
            turns.add(log.turns(i));
            refusals.add(log.refusals(i));
            hard.add(log.hardViolations(i));
            soft.add(log.softViolations(i));
            searches.add(planners[i] == null ? 0 : planners[i].searches());
            searchMillis.add(planners[i] == null ? 0 : planners[i].millis());
        }
        GameMetrics m = new GameMetrics(seed, g != null ? g.config.cycles : cfg.cycles(), cfg.modules(), cfg.futures(), candidateSeat, commit(), "", hashes, vp, home, frozen, turns, aquas,
                factories, colonies, parades, claims, refusals, hard, soft, searches, searchMillis, log.commands(), millis,
                error != null || r.truncated(), error, error != null ? acting[0] : -1, r != null && r.truncated() && millis >= timeLimitMillis);
        return new Played(m, log);
    }

    /** The factory's bots with {@code acting[0]} set to the seat about to act: when the game throws, the seat to blame. */
    static BotFactory tracking(BotFactory factory, int[] acting) {
        return (seat, p, routes, l) -> {
            BotPlayer bot = factory.create(seat, p, routes, l);
            return new BotPlayer() {
                @Override public int seat() { return bot.seat(); }

                @Override public boolean act(GameChannel channel) {
                    acting[0] = seat;
                    return bot.act(channel);
                }
            };
        };
    }

    /** The seat's final score, or the live preview when the game did not end. */
    private static Score score(GameState g, int seat) {
        if (g.gameOver != null) for (Score s : g.gameOver.scores) if (s.player != null && s.player == seat) return s;
        return Events.score(g, seat);
    }

    /* ------------------------------------------------------------------ the game's code version */

    private static volatile String commit;

    /**
     * The id of the code that plays: {@code tune.commit}, else {@code git rev-parse HEAD} with {@code +<sha1 prefix>} of the
     * uncommitted changes (tracked diff and untracked sources) when the tree is dirty, so a cached result never outlives an
     * edit; fails when git cannot tell. Read once per JVM.
     */
    public static String commit() {
        if (commit != null) return commit;
        synchronized (TuneGame.class) {
            if (commit != null) return commit;
            String prop = System.getProperty("tune.commit");
            commit = prop != null ? prop : readCommit();
            return commit;
        }
    }

    private static String readCommit() {
        try {
            Path root = Main.gameRoot();
            String top = git(root, "rev-parse", "--show-toplevel").trim();
            String head = git(root, "rev-parse", "HEAD").trim();
            StringBuilder dirty = new StringBuilder(git(root, "diff", "HEAD"));
            for (String f : git(root, "ls-files", "--full-name", "-o", "--exclude-standard", "--", top + "/hf4all-game/server/src", top + "/src/main").split("\n")) {
                if (f.isBlank()) continue;
                dirty.append("\n+++ ").append(f).append('\n').append(new String(Files.readAllBytes(Path.of(top).resolve(f.trim())), StandardCharsets.ISO_8859_1)); // bytes as chars: an untracked binary (a PNG under src/main) is no UTF-8
            }
            return dirty.isEmpty() ? head : head + "+" + ParamSpace.sha1(dirty.toString()).substring(0, 10);
        } catch (IOException | RuntimeException e) {
            // Without a code id the cache would mix results of different code: refuse rather than guess.
            throw new IllegalStateException("Cannot read the git commit (" + e.getMessage() + "); pass -Dtune.commit=<id>", e);
        }
    }

    private static String git(Path dir, String... args) throws IOException {
        List<String> cmd = new ArrayList<>(List.of("git", "-C", dir.toString()));
        cmd.addAll(Arrays.asList(args));
        Process p = new ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start(); // stderr unread would fill its pipe and block git (CRLF warnings on a dirty tree)
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream in = p.getInputStream()) { in.transferTo(out); }
        try {
            if (p.waitFor() != 0) throw new IOException("git " + String.join(" ", args) + " failed");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    /* ------------------------------------------------------------------ the command line */

    /**
     * The base game of the harness: the standard game with {@code tune.cycles} cycles; a shorter game plays without Futures
     * (a game with Futures always lasts 7 cycles, 1E1).
     */
    static BotGame.Config baseConfig() {
        BotGame.Config std = BotGame.Config.standard(0);
        int cycles = Integer.getInteger("tune.cycles", std.cycles());
        return new BotGame.Config(0, cycles, crews(0, Integer.getInteger("tune.seats", std.crews().size())), std.modules(), std.futures() && cycles == std.cycles());
    }

    /** The crews of a game of {@code seats} seats: all of the standard ones in their order, fewer by rotation over the seeds, so no pair is tuned alone. */
    static List<String> crews(long seed, int seats) {
        List<String> std = BotGame.Config.standard(0).crews();
        if (seats >= std.size()) return std;
        List<String> out = new ArrayList<>();
        for (int i = 0; i < seats; i++) out.add(std.get((int) Math.floorMod(seed + i, (long) std.size())));
        return out;
    }

    public static void main(String[] args) {
        if (args.length < 4) {
            System.err.println("usage: TuneGame seedsCsv candidate.json candidateSeat opponent.json... out.json");
            System.exit(2);
        }
        GameData.load(Main.gameRoot());
        BotParams candidate = BotParams.load(Path.of(args[1]));
        int seat = Integer.parseInt(args[2]);
        List<BotParams> opponents = new ArrayList<>();
        for (int i = 3; i < args.length - 1; i++) opponents.add(BotParams.load(Path.of(args[i])));
        Path out = Path.of(args[args.length - 1]);
        long limit = Long.getLong("tune.hardLimit", 1200) * 1000;
        List<GameMetrics> all = new ArrayList<>();
        for (String s : args[0].split(",")) {
            GameMetrics m = play(Long.parseLong(s.trim()), candidate, seat, opponents, baseConfig(), limit);
            all.add(m);
            System.out.println("seed " + m.seed() + " seat " + seat + ": VP " + m.vp() + " in " + m.millis() + " ms" + (m.truncated() ? " (truncated)" : ""));
        }
        try {
            if (out.toAbsolutePath().getParent() != null) Files.createDirectories(out.toAbsolutePath().getParent());
            Files.writeString(out, Json.GSON.toJson(all), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
