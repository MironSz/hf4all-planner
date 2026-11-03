package com.hf4all.game.bot.tune;

import com.hf4all.game.Main;
import com.hf4all.game.bot.BotGame;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.DecisionLog;
import com.hf4all.game.data.GameData;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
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
 *   <li>{@code screen <seedsCsv> [keys]}, {@code ascent <seedsCsv> <keys.csv|top:N|k1,k2> [--passes 2]},
 *       {@code es <seedsCsv> <keys> [--lambda 8] [--sigma 0.3] [--maxGen 1000] [--stall 5]}: the {@link Optimizer}'s searches,
 *       resumable through {@code state-<command>.json}.</li>
 *   <li>{@code gate <candidate.json>}, {@code promote <candidate.json>}, {@code league}: the {@link League}'s held-out gate,
 *       the promotion to {@code bot-params.json} and the pool (gate, the JUnit suite with the candidate installed, then the
 *       pool and {@code league.md}), the cross-play of the pool versions.</li>
 *   <li>{@code diff <candidate.json>}: the tunable numbers that differ from the defaults, {@code key: old -> new}.</li>
 * </ul>
 * System properties: {@code tune.dir} (default {@code tuning}: {@code results.csv} and the work directory {@code games/}),
 * {@code tune.parallel}, {@code tune.timeLimit} (seconds, default 900: above a game's time on a loaded machine, so the load
 * does not reach the penalty), {@code tune.hardLimit} (seconds, default twice the time limit: the game is stopped and counted
 * as a fault), {@code tune.cycles}, {@code tune.seats}, {@code tune.childJvmArgs}.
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
        if (args.length < 1 || (args.length < 2 && !"league".equals(args[0]))) {
            System.err.println("usage: Tune determinism <seed> | baseline <seeds> | screen <seeds> [keys] | ascent <seeds> <keys> [--passes N]"
                    + " | es <seeds> <keys> [--lambda N] [--sigma S] [--maxGen N] [--stall N] | gate <candidate.json> | promote <candidate.json> | league | diff <candidate.json>");
            System.exit(2);
        }
        GameData.load(Main.gameRoot());
        switch (args[0]) {
            case "determinism" -> determinism(Long.parseLong(args[1]));
            case "baseline" -> baseline(seeds(args[1]));
            case "screen" -> optimizer(seeds(args[1])).screen(Optimizer.keys(args.length > 2 ? args[2] : null, dir(), ParamSpace.bundled()));
            case "ascent" -> {
                Optimizer.Outcome o = optimizer(seeds(args[1])).ascent(Optimizer.keys(arg(args, 2), dir(), ParamSpace.bundled()), (int) option(args, "--passes", 2));
                System.out.println(String.format(Locale.ROOT, "ascent done: J %.3f (SE %.3f) after %d trials; best.json %s", o.j(), o.se(), o.trials(), ParamSpace.hash(o.best())));
            }
            case "gate" -> System.exit(gate(BotParams.load(Path.of(args[1]))).passed() ? 0 : 1);
            case "promote" -> System.exit(promote(Path.of(args[1])) ? 0 : 1);
            case "league" -> System.out.println(new League(dir()).crossPlay(evaluator(TuneGame.baseConfig()), League.heldOut()));
            case "diff" -> diff(BotParams.load(Path.of(args[1])), BotParams.defaults()).forEach(System.out::println);
            case "es" -> {
                Optimizer.Outcome o = optimizer(seeds(args[1])).es(Optimizer.keys(arg(args, 2), dir(), ParamSpace.bundled()), (int) option(args, "--lambda", 8),
                        option(args, "--sigma", 0.3), (int) option(args, "--maxGen", 1000), (int) option(args, "--stall", 5));
                System.out.println(String.format(Locale.ROOT, "es done: J %.3f (SE %.3f) after %d generations%s", o.j(), o.se(), o.generations(), o.stalled() ? " (stalled)" : ""));
            }
            default -> {
                System.err.println("unknown sub-command " + args[0]);
                System.exit(2);
            }
        }
    }

    private static String arg(String[] args, int i) {
        if (args.length <= i || args[i].startsWith("--")) throw new IllegalArgumentException("missing argument " + (i + 1));
        return args[i];
    }

    /** The number after {@code name} in the arguments, else {@code dflt}. */
    static double option(String[] args, String name, double dflt) {
        for (int i = 0; i + 1 < args.length; i++) if (args[i].equals(name)) return Double.parseDouble(args[i + 1]);
        return dflt;
    }

    static Path dir() { return Path.of(System.getProperty("tune.dir", "tuning")); }

    static long timeLimitSeconds() { return Long.getLong("tune.timeLimit", 900); }

    /** The evaluator of the real runs: the process pool, {@code results.csv} in the tuning directory. */
    static Evaluator evaluator(BotGame.Config base) {
        String commit = TuneGame.commit();
        ProcessGameRunner runner = new ProcessGameRunner(ProcessGameRunner.defaultParallel(), dir().resolve("games"), base, commit,
                Long.getLong("tune.hardLimit", 2 * timeLimitSeconds()));
        System.out.println(base.cycles() + " cycles, " + runner.parallel() + " processes, commit " + commit);
        return new Evaluator(runner, base, dir().resolve("results.csv"), commit, timeLimitSeconds() * 1000);
    }

    private static Optimizer optimizer(List<Long> seeds) {
        BotParams d = BotParams.defaults();
        return new Optimizer(evaluator(TuneGame.baseConfig()), ParamSpace.bundled(), dir(), seeds, new League(dir()).pool(), System.out);
    }

    private static League.Gate gate(BotParams candidate) {
        League league = new League(dir());
        League.Gate g = League.gate(evaluator(TuneGame.baseConfig()), candidate, League.heldOut(), league.pool());
        System.out.println(String.format(Locale.ROOT, "gate on held-out seeds %s against %d pool versions: margin %+.3f (SE %.3f), %d faults in %d games: %s",
                League.heldOut(), league.pool().size(), g.margin(), g.se(), g.faults(), g.games(), g.passed() ? "PASSED" : "FAILED"));
        return g;
    }

    /**
     * The gate, then the JUnit suite ({@code mvn -o -q test}, {@code tune.mvn}) with the candidate's values written into
     * {@code bot-params.json}; the file is restored when the suite fails, else the candidate joins the pool and {@code league.md}.
     */
    private static boolean promote(Path candidateFile) {
        BotParams candidate = BotParams.load(candidateFile);
        League.Gate g = gate(candidate);
        if (!g.passed()) return false;
        Path server = Main.gameRoot().resolve("server");
        Path params = server.resolve("src/main/resources/bot/bot-params.json");
        try {
            String original = Files.readString(params, StandardCharsets.UTF_8);
            Files.writeString(params, League.install(original, candidate, ParamSpace.bundled()), StandardCharsets.UTF_8);
            Path log = dir().resolve("promote-test.log");
            Files.createDirectories(dir());
            System.out.println("promote: running the test suite with the candidate installed (log " + log.toAbsolutePath() + ")");
            Process p = new ProcessBuilder(mvn(), "-o", "-q", "-B", "test").directory(server.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
            if (p.waitFor() != 0) {
                Files.writeString(params, original, StandardCharsets.UTF_8);
                System.out.println("promote: the test suite FAILED; bot-params.json restored");
                return false;
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
        League league = new League(dir());
        String v = league.addToPool(candidate);
        league.recordPromotion(v, candidate, g, TuneGame.commit());
        System.out.println("promote: bot-params.json updated, the candidate is pool version " + v);
        return true;
    }

    /** {@code tune.mvn}, else the Maven 3.9.9 distribution of the wrapper in {@code ~/.m2} (mvnw is broken here), else {@code mvn}. */
    static String mvn() {
        String prop = System.getProperty("tune.mvn");
        if (prop != null) return prop;
        Path dists = Path.of(System.getProperty("user.home"), ".m2", "wrapper", "dists", "apache-maven-3.9.9-bin");
        boolean win = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        try (var dirs = Files.list(dists)) {
            for (Path d : dirs.toList()) {
                Path bin = d.resolve("apache-maven-3.9.9").resolve("bin").resolve(win ? "mvn.cmd" : "mvn");
                if (Files.isRegularFile(bin)) return bin.toString();
            }
        } catch (IOException e) {
            // no wrapper distribution: Maven from the PATH
        }
        return win ? "mvn.cmd" : "mvn";
    }

    /** The tunable numbers of {@code p} that differ from {@code base}, one {@code key: old -> new} line each. */
    static List<String> diff(BotParams p, BotParams base) {
        ParamSpace space = ParamSpace.bundled();
        List<String> out = new ArrayList<>();
        for (String k : space.keys()) {
            double a = space.get(base, k), b = space.get(p, k);
            if (a != b) out.add(k + ": " + fmt(a) + " -> " + fmt(b));
        }
        if (out.isEmpty()) out.add("(no tunable number differs from the defaults)");
        return out;
    }

    private static String fmt(double v) { return new java.math.BigDecimal(String.format(Locale.ROOT, "%.6g", v)).stripTrailingZeros().toPlainString(); }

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
        Path dir = dir();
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
        long timeLimit = timeLimitSeconds();
        System.out.print("baseline: seeds " + seeds + ", ");
        Evaluator ev = evaluator(base);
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
                e.played() == 0 ? 0 : e.played() * 3_600_000.0 / wall, ProcessGameRunner.defaultParallel()));
        System.out.println(String.format(Locale.ROOT, "between-seed SE %.3f", Evaluator.seedSe(e.metrics(), timeLimit * 1000)));
    }
}
