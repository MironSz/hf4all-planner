package com.hf4all.game.bot.tune;

import com.hf4all.game.Main;
import com.hf4all.game.bot.BotGame;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.DecisionLog;
import com.hf4all.game.data.GameData;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The tuning harness's entry point (BOT-TUNING section 5). Sub-commands:
 * <ul>
 *   <li>{@code determinism <seed>}: the same game twice in this process, the two decision logs compared without their
 *       timings; prints the first differing line.</li>
 *   <li>{@code baseline <seedsCsv>}: the bundled defaults evaluated against a pool of the defaults with the process pool;
 *       prints J, SE, the games and games per hour.</li>
 * </ul>
 * System properties: {@code tune.dir} (default {@code tuning}: {@code results.csv} and the work directory {@code games/}),
 * {@code tune.parallel}, {@code tune.timeLimit} (seconds, default 600), {@code tune.hardLimit} (seconds, default twice the
 * time limit: the game is stopped and counted as a fault), {@code tune.cycles}, {@code tune.childJvmArgs}.
 */
public final class Tune {

    private Tune() {}

    private static final Pattern MILLIS = Pattern.compile("\\d+ ms\\b");

    /** A log line without its timings ("plan: 3 Turns in 412 ms"). */
    static String untimed(String line) { return MILLIS.matcher(line).replaceAll("# ms"); }

    /** The first line where the two logs differ, without timings: -1 when they are equal. */
    static int firstDifference(DecisionLog a, DecisionLog b) {
        List<String> x = a.lines(), y = b.lines();
        int n = Math.min(x.size(), y.size());
        for (int i = 0; i < n; i++) if (!untimed(x.get(i)).equals(untimed(y.get(i)))) return i;
        return x.size() == y.size() ? -1 : n;
    }

    public static void main(String[] args) {
        if (args.length < 2) {
            System.err.println("usage: Tune determinism <seed> | Tune baseline <seedsCsv>");
            System.exit(2);
        }
        GameData.load(Main.gameRoot());
        switch (args[0]) {
            case "determinism" -> determinism(Long.parseLong(args[1]));
            case "baseline" -> baseline(seeds(args[1]));
            default -> {
                System.err.println("unknown sub-command " + args[0]);
                System.exit(2);
            }
        }
    }

    static List<Long> seeds(String csv) {
        List<Long> out = new ArrayList<>();
        for (String s : csv.split(",")) if (!s.isBlank()) out.add(Long.parseLong(s.trim()));
        return out;
    }

    private static void determinism(long seed) {
        BotParams d = BotParams.defaults();
        BotGame.Config base = TuneGame.baseConfig();
        long limit = Long.MAX_VALUE / 4;
        TuneGame.Played a = TuneGame.run(seed, d, 0, List.of(d, d), base, limit);
        TuneGame.Played b = TuneGame.run(seed, d, 0, List.of(d, d), base, limit);
        Path dir = Path.of(System.getProperty("tune.dir", "tuning"));
        a.log().writeTo(dir.resolve("determinism-" + seed + "-a.log"));
        b.log().writeTo(dir.resolve("determinism-" + seed + "-b.log"));
        int i = firstDifference(a.log(), b.log());
        System.out.println("seed " + seed + ", " + base.cycles() + " cycles: " + a.log().lines().size() + " / " + b.log().lines().size() + " log entries, "
                + a.metrics().millis() + " / " + b.metrics().millis() + " ms, VP " + a.metrics().vp() + " / " + b.metrics().vp());
        if (i < 0) {
            System.out.println("IDENTICAL (timings ignored)");
            return;
        }
        System.out.println("DIFFERENT at log entry " + i + ":");
        System.out.println("  a: " + (i < a.log().lines().size() ? a.log().lines().get(i) : "<end>"));
        System.out.println("  b: " + (i < b.log().lines().size() ? b.log().lines().get(i) : "<end>"));
        System.exit(1);
    }

    private static void baseline(List<Long> seeds) {
        BotParams d = BotParams.defaults();
        BotGame.Config base = TuneGame.baseConfig();
        Path dir = Path.of(System.getProperty("tune.dir", "tuning"));
        long timeLimit = Long.getLong("tune.timeLimit", 600);
        long hardLimit = Long.getLong("tune.hardLimit", 2 * timeLimit);
        String commit = TuneGame.commit();
        ProcessGameRunner runner = new ProcessGameRunner(ProcessGameRunner.defaultParallel(), dir.resolve("games"), base, commit, hardLimit);
        Evaluator ev = new Evaluator(runner, base, dir.resolve("results.csv"), commit, timeLimit * 1000);
        System.out.println("baseline: seeds " + seeds + ", " + base.cycles() + " cycles, " + runner.parallel() + " processes, commit " + commit);
        long t0 = System.currentTimeMillis();
        Evaluator.Evaluation e = ev.evaluate(d, seeds, List.of(d), Double.NaN);
        long wall = System.currentTimeMillis() - t0;
        System.out.println("seed seat  VP(c)  VP(opp) score  home-years     frozen/turns         aquas       fact col par claims  route s     game s  trunc");
        for (GameMetrics m : e.metrics()) {
            List<String> ft = new ArrayList<>();
            for (int i = 0; i < m.seats(); i++) ft.add(m.frozenTurns().get(i) + "/" + m.turns().get(i));
            long routeMs = 0;
            for (long x : m.routeMillis()) routeMs += x;
            System.out.println(String.format(Locale.ROOT, "%4d %4d %6d %8.2f %6.2f  %-14s %-20s %-11s %-4s %-3s %-3s %-6s %7.0f %10.0f  %s",
                    m.seed(), m.candidateSeat(), m.candidateVp(), m.opponentsMeanVp(), Evaluator.gameScore(m, timeLimit * 1000),
                    m.homeBernalYear(), ft, m.aquas(), m.factories().get(m.candidateSeat()), m.colonies().get(m.candidateSeat()),
                    m.parades().get(m.candidateSeat()), m.claims().get(m.candidateSeat()), routeMs / 1000.0, m.millis() / 1000.0, m.truncated() ? "yes" : ""));
        }
        double meanVp = 0;
        for (GameMetrics m : e.metrics()) meanVp += m.candidateVp();
        meanVp /= Math.max(1, e.metrics().size());
        System.out.println(String.format(Locale.ROOT, "J = %.3f  SE = %.3f  (games %d, played now %d; mean candidate VP %.2f, lambda_abs x mean VP = %.3f)",
                e.j(), e.se(), e.games(), e.played(), meanVp, Evaluator.LAMBDA_ABS * meanVp));
        System.out.println(String.format(Locale.ROOT, "wall %.1f s, %.1f games/hour with %d processes", wall / 1000.0,
                e.played() == 0 ? 0 : e.played() * 3_600_000.0 / wall, runner.parallel()));
    }
}
