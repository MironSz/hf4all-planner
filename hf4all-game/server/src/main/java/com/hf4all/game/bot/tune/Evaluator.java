package com.hf4all.game.bot.tune;

import com.hf4all.game.bot.BotGame;
import com.hf4all.game.bot.BotParams;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

/**
 * Evaluates a candidate (BOT-TUNING sections 1 and 3.2-3.3): it plays every seat of every seed against opponents drawn
 * from a pool by rotation ({@link #opponents}), scores each game by {@link #gameScore} and averages them into {@code J}. Every game is appended to a CSV
 * file (one row, the header once) and served from it again for the same (parameters hash, seed, seat, pool hash, commit,
 * cycles), so no game is replayed. An {@linkplain GameMetrics#interrupted interrupted} game is the exception: it may say more of
 * the machine than of the parameters, so it is played once more at once and, interrupted again, counts for this evaluation only.
 * A game a rival crashed ({@link #rivalCrashed}) stays in the file but not in {@code J}. Racing: the seeds go in batches of
 * {@link #BATCH_SEEDS}; after each batch a candidate whose {@code J} is below {@code bestJ - 2 SE(diff)} is dropped.
 */
public final class Evaluator {

    /** Weight of the candidate's absolute VP next to its margin (BOT-TUNING section 8.1). */
    public static final double LAMBDA_ABS = 0.2;
    /** Per engine refusal, hard invariant hit or truncated / failed game of the candidate. */
    public static final double FAULT_PENALTY = 100;
    /** Per minute of game time over the time limit. */
    public static final double TIME_PENALTY_PER_MINUTE = 1.0;
    /** Seeds per racing batch: 4 seeds x 3 seats = 12 games, one round of the process pool. */
    public static final int BATCH_SEEDS = 4;

    /** One game to play: the candidate on {@code candidateSeat}, the opponents on the other seats in order. */
    public record Job(long seed, int candidateSeat, BotParams candidate, List<BotParams> opponents) {}

    /** Plays jobs and returns their metrics in the same order ({@link ProcessGameRunner}, or a fake in tests). */
    public interface GameRunner {
        List<GameMetrics> run(List<Job> jobs);
    }

    /** The outcome: {@code J}, its standard error, the games behind it (played now or cached) and whether racing stopped it early. */
    public record Evaluation(double j, double se, int games, int played, boolean dropped, List<GameMetrics> metrics) {}

    private final GameRunner runner;
    private final BotGame.Config base;
    private final Path csv;
    private final String commit;
    private final long timeLimitMillis;
    private final Map<String, GameMetrics> cache = new HashMap<>();

    /**
     * @param csv             the results file ({@code tuning/results.csv}); read now for the cache, appended to after every batch
     * @param timeLimitMillis the game time over which {@link #TIME_PENALTY_PER_MINUTE} applies
     */
    public Evaluator(GameRunner runner, BotGame.Config base, Path csv, String commit, long timeLimitMillis) {
        this.runner = runner;
        this.base = base;
        this.csv = csv;
        this.commit = commit;
        this.timeLimitMillis = timeLimitMillis;
        for (GameMetrics m : ResultsCsv.read(csv)) cache.put(key(m.candidateHash(), m.seed(), m.candidateSeat(), m.poolHash(), m.commit(), m.cycles()), m);
    }

    /** The id of the code that plays (a part of the cache's key). */
    public String commit() { return commit; }

    /** Another seat's act threw or made no progress: the game ended there, every seat 0 VP, and says nothing of the candidate. */
    public static boolean rivalCrashed(GameMetrics m) { return m.crashSeat() >= 0 && m.crashSeat() != m.candidateSeat(); }

    /** The games that count for the candidate: all but the ones a rival crashed. */
    public static List<GameMetrics> scored(List<GameMetrics> games) {
        List<GameMetrics> out = new ArrayList<>();
        for (GameMetrics m : games) if (!rivalCrashed(m)) out.add(m);
        return out;
    }

    /** The candidate's faults in one game: engine refusals + hard invariant hits + 1 for a truncated (or killed) game; none in a game a rival crashed. */
    public static int faults(GameMetrics m) {
        if (rivalCrashed(m)) return 0;
        int c = m.candidateSeat();
        return m.refusals().get(c) + m.hardViolations().get(c) + (m.truncated() ? 1 : 0);
    }

    /** The candidate's faults per game over {@code games} (0 for none). */
    public static double faultRate(List<GameMetrics> games) {
        if (games.isEmpty()) return 0;
        double f = 0;
        for (GameMetrics m : games) f += faults(m);
        return f / games.size();
    }

    /** The objective of one game for the candidate: margin + λ_abs VP - fault and time penalties. */
    public static double gameScore(GameMetrics m, long timeLimitMillis) {
        double faults = faults(m);
        double overMinutes = Math.max(0, m.millis() - timeLimitMillis) / 60_000.0;
        return m.candidateVp() - m.opponentsMeanVp() + LAMBDA_ABS * m.candidateVp() - FAULT_PENALTY * faults - TIME_PENALTY_PER_MINUTE * overMinutes;
    }

    /** {@code J} (the mean game score) and its standard error over the games that count ({@link #scored}); NaN when none does. */
    public static double[] jAndSe(List<GameMetrics> games, long timeLimitMillis) {
        List<GameMetrics> counted = scored(games);
        int n = counted.size();
        if (n == 0) return new double[] {Double.NaN, Double.NaN};
        double sum = 0, sq = 0;
        for (GameMetrics m : counted) sum += gameScore(m, timeLimitMillis);
        double mean = sum / n;
        for (GameMetrics m : counted) { double d = gameScore(m, timeLimitMillis) - mean; sq += d * d; }
        double se = n > 1 ? Math.sqrt(sq / (n - 1) / n) : Double.POSITIVE_INFINITY;
        return new double[] {mean, se};
    }

    /**
     * The between-seed standard error: the SE over seeds of each seed's mean game score (all its seats; a seat's advantage
     * averages out within a seed). Printed by {@code Tune baseline}; not the screen's noise line (in self-play against the
     * pool's copy of itself a seed's mean margin is 0 by symmetry).
     */
    public static double seedSe(List<GameMetrics> games, long timeLimitMillis) {
        Map<Long, double[]> bySeed = new LinkedHashMap<>();
        for (GameMetrics m : scored(games)) {
            double[] a = bySeed.computeIfAbsent(m.seed(), k -> new double[2]);
            a[0] += gameScore(m, timeLimitMillis);
            a[1]++;
        }
        int n = bySeed.size();
        if (n < 2) return Double.POSITIVE_INFINITY;
        double sum = 0, sq = 0;
        for (double[] a : bySeed.values()) sum += a[0] / a[1];
        double mean = sum / n;
        for (double[] a : bySeed.values()) { double d = a[0] / a[1] - mean; sq += d * d; }
        return Math.sqrt(sq / (n - 1) / n);
    }

    public long timeLimitMillis() { return timeLimitMillis; }

    /** The pool's id: the SHA-1 of its members' parameter hashes in order. */
    public static String poolHash(List<BotParams> pool) {
        StringBuilder b = new StringBuilder();
        for (BotParams p : pool) b.append(ParamSpace.hash(p)).append('\n');
        return ParamSpace.sha1(b.toString());
    }

    /**
     * The opponents of one game, a rotation over the pool: the {@code i}-th opponent of seat {@code seat} on seed {@code seed}
     * is {@code pool[(seed + seat + i) mod size]}, so over the seats of a seed every version plays equally often and the
     * seed shifts which one starts.
     */
    static List<BotParams> opponents(List<BotParams> pool, long seed, int seat, int count) {
        List<BotParams> out = new ArrayList<>();
        for (int i = 0; i < count; i++) out.add(pool.get((int) Math.floorMod(seed + seat + i, (long) pool.size())));
        return out;
    }

    /**
     * Evaluates the candidate on every seat of {@code seeds} against {@code pool}. With a finite {@code bestJ} it races: after
     * each batch of seeds it stops once {@code J < bestJ - 2 SE(diff)}, where {@code SE(diff) = sqrt(2) SE(J)} (the best
     * candidate's games are taken as equally noisy; a paired difference needs the best's games and comes with the optimiser).
     */
    public Evaluation evaluate(BotParams candidate, List<Long> seeds, List<BotParams> pool, double bestJ) {
        String hash = ParamSpace.hash(candidate), pool0 = poolHash(pool);
        int seats = base.crews().size();
        List<GameMetrics> games = new ArrayList<>();
        int played = 0;
        boolean dropped = false;
        for (int from = 0; from < seeds.size() && !dropped; from += BATCH_SEEDS) {
            List<Job> todo = new ArrayList<>();
            Map<Integer, GameMetrics> batch = new LinkedHashMap<>();
            int idx = 0;
            for (long seed : seeds.subList(from, Math.min(seeds.size(), from + BATCH_SEEDS))) {
                for (int seat = 0; seat < seats; seat++, idx++) {
                    GameMetrics hit = cache.get(key(hash, seed, seat, pool0, commit, base.cycles()));
                    if (hit != null) batch.put(idx, hit);
                    else { batch.put(idx, null); todo.add(new Job(seed, seat, candidate, opponents(pool, seed, seat, seats - 1))); }
                }
            }
            if (!todo.isEmpty()) {
                List<GameMetrics> out = runOrRetry(todo);
                int k = 0;
                for (Map.Entry<Integer, GameMetrics> e : batch.entrySet()) {
                    if (e.getValue() != null) continue;
                    GameMetrics m = out.get(k++).withRun(commit, pool0);
                    e.setValue(m);
                    played++;
                    if (m.interrupted()) continue;
                    cache.put(key(hash, m.seed(), m.candidateSeat(), pool0, commit, m.cycles()), m);
                    ResultsCsv.append(csv, m, gameScore(m, timeLimitMillis));
                }
            }
            games.addAll(batch.values());
            double[] js = jAndSe(games, timeLimitMillis);
            if (Double.isFinite(bestJ) && js[0] < bestJ - 2 * Math.sqrt(2) * js[1]) dropped = true;
        }
        double[] js = jAndSe(games, timeLimitMillis);
        return new Evaluation(js[0], js[1], games.size(), played, dropped, games);
    }

    /** The jobs' games, the interrupted ones played once more (in their places: the second result stands). */
    private List<GameMetrics> runOrRetry(List<Job> jobs) {
        List<GameMetrics> out = new ArrayList<>(runner.run(jobs));
        List<Job> again = new ArrayList<>();
        List<Integer> places = new ArrayList<>();
        for (int i = 0; i < out.size(); i++) {
            if (!out.get(i).interrupted()) continue;
            again.add(jobs.get(i));
            places.add(i);
        }
        if (again.isEmpty()) return out;
        List<GameMetrics> second = runner.run(again);
        for (int i = 0; i < places.size(); i++) out.set(places.get(i), second.get(i));
        return out;
    }

    private static String key(String hash, long seed, int seat, String pool, String commit, int cycles) {
        return hash + "|" + seed + "|" + seat + "|" + pool + "|" + commit + "|" + cycles;
    }

    /** The results file: one row per game, lists (one value per seat) joined by {@code ;}. */
    static final class ResultsCsv {
        static final List<String> HEADER = List.of("commit", "poolHash", "candidateHash", "seed", "seat", "cycles", "modules", "futures",
                "score", "candidateVp", "opponentsMeanVp", "truncated", "error", "millis", "commands",
                "vp", "paramsHash", "homeBernalYear", "frozenTurns", "turns", "aquas", "factories", "colonies", "parades", "claims",
                "refusals", "hardViolations", "softViolations", "routeSearches", "routeMillis", "crashSeat");

        private ResultsCsv() {}

        static synchronized void append(Path csv, GameMetrics m, double score) {
            try {
                if (csv.toAbsolutePath().getParent() != null) Files.createDirectories(csv.toAbsolutePath().getParent());
                StringBuilder b = new StringBuilder();
                if (!Files.exists(csv) || Files.size(csv) == 0) b.append(String.join(",", HEADER)).append('\n');
                List<String> row = List.of(m.commit(), m.poolHash(), m.candidateHash(), String.valueOf(m.seed()), String.valueOf(m.candidateSeat()),
                        String.valueOf(m.cycles()), String.join(";", m.modules()), String.valueOf(m.futures()),
                        String.format(Locale.ROOT, "%.3f", score), String.valueOf(m.candidateVp()),
                        String.format(Locale.ROOT, "%.3f", m.opponentsMeanVp()), String.valueOf(m.truncated()),
                        m.error() == null ? "" : m.error().replaceAll("[,;\\r\\n\"]", " "), String.valueOf(m.millis()), String.valueOf(m.commands()),
                        list(m.vp()), String.join(";", m.paramsHash()), list(m.homeBernalYear()), list(m.frozenTurns()), list(m.turns()), list(m.aquas()),
                        list(m.factories()), list(m.colonies()), list(m.parades()), list(m.claims()),
                        list(m.refusals()), list(m.hardViolations()), list(m.softViolations()), list(m.routeSearches()), list(m.routeMillis()), String.valueOf(m.crashSeat()));
                b.append(String.join(",", row)).append('\n');
                Files.writeString(csv, b.toString(), StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        /** Every game of the file (none when it does not exist); columns are found by the header's names. */
        static List<GameMetrics> read(Path csv) {
            List<GameMetrics> out = new ArrayList<>();
            if (!Files.exists(csv)) return out;
            List<String> lines;
            try {
                lines = Files.readAllLines(csv, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            if (lines.isEmpty()) return out;
            Map<String, Integer> col = new HashMap<>();
            String[] head = lines.get(0).split(",", -1);
            for (int i = 0; i < head.length; i++) col.put(head[i], i);
            for (String line : lines.subList(1, lines.size())) {
                if (line.isBlank()) continue;
                String[] c = line.split(",", -1);
                Function<String, String> f = name -> c[col.get(name)];
                out.add(new GameMetrics(Long.parseLong(f.apply("seed")), Integer.parseInt(f.apply("cycles")), strings(f.apply("modules")),
                        Boolean.parseBoolean(f.apply("futures")), Integer.parseInt(f.apply("seat")), f.apply("commit"), f.apply("poolHash"),
                        strings(f.apply("paramsHash")), ints(f.apply("vp")), ints(f.apply("homeBernalYear")), ints(f.apply("frozenTurns")),
                        ints(f.apply("turns")), ints(f.apply("aquas")), ints(f.apply("factories")), ints(f.apply("colonies")), ints(f.apply("parades")),
                        ints(f.apply("claims")), ints(f.apply("refusals")), ints(f.apply("hardViolations")), ints(f.apply("softViolations")),
                        longs(f.apply("routeSearches")), longs(f.apply("routeMillis")), Integer.parseInt(f.apply("commands")),
                        Long.parseLong(f.apply("millis")), Boolean.parseBoolean(f.apply("truncated")), f.apply("error").isEmpty() ? null : f.apply("error"),
                        col.containsKey("crashSeat") ? Integer.parseInt(f.apply("crashSeat")) : -1, false));
            }
            return out;
        }

        private static String list(List<? extends Number> l) {
            List<String> s = new ArrayList<>();
            for (Number n : l) s.add(String.valueOf(n));
            return String.join(";", s);
        }

        private static List<String> strings(String cell) { return cell.isEmpty() ? List.of() : List.of(cell.split(";")); }

        private static List<Integer> ints(String cell) {
            List<Integer> out = new ArrayList<>();
            for (String s : strings(cell)) out.add(Integer.parseInt(s));
            return out;
        }

        private static List<Long> longs(String cell) {
            List<Long> out = new ArrayList<>();
            for (String s : strings(cell)) out.add(Long.parseLong(s));
            return out;
        }
    }
}
