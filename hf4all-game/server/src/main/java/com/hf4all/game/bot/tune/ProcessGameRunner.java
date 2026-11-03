package com.hf4all.game.bot.tune;

import com.google.gson.reflect.TypeToken;
import com.hf4all.game.Main;
import com.hf4all.game.bot.BotGame;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.util.Json;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Plays every game in its own JVM ({@link TuneGame#main}), {@code parallel} at a time: separate processes because the
 * engine's and the planner's static caches carry no proof of thread safety. The parameter files and each game's console
 * output go to a work directory ({@code <name>.log} next to {@code <name>.json}); the child inherits this JVM's class path,
 * {@code game.root} and {@code tune.childJvmArgs} (default {@code -Xmx2g -XX:+UseParallelGC}). The child stops its game
 * itself at the hard limit, but only between acts; a child still running {@link #killGraceSeconds} after it (one act that
 * never ends, a machine that slept) is killed, and a killed or failed child counts as a truncated, interrupted game
 * ({@link GameMetrics#failed}) instead of stopping the run: the {@link Evaluator} plays it once more and does not keep it.
 */
public final class ProcessGameRunner implements Evaluator.GameRunner {

    private final int parallel;
    private final Path work;
    private final BotGame.Config base;
    private final String commit;
    private final long hardLimitSeconds;

    public ProcessGameRunner(int parallel, Path work, BotGame.Config base, String commit, long hardLimitSeconds) {
        this.parallel = Math.max(1, parallel);
        this.work = work;
        this.base = base;
        this.commit = commit;
        this.hardLimitSeconds = hardLimitSeconds;
    }

    /**
     * {@code tune.parallel}, default 6 (at most the logical cores). Measured 2026-10-28 on the 16-thread laptop: 6 games with
     * a 3 GB G1 heap took 386 s each (55 games/h), 6 with a 2 GB ParallelGC heap 348 s (62/h); 8 at a time slowed each game
     * to 560-630 s (45/h), and 12 nearly filled the 34 GB of memory (a game's JVM takes about 1.6 GB).
     */
    public static int defaultParallel() { return Integer.getInteger("tune.parallel", Math.min(6, Runtime.getRuntime().availableProcessors())); }

    /** The child JVM's options: {@code tune.childJvmArgs}, space separated, default a 2 GB heap with the parallel collector (the fastest measured). */
    static String childJvmArgs() { return System.getProperty("tune.childJvmArgs", "-Xmx2g -XX:+UseParallelGC"); }

    public int parallel() { return parallel; }

    /** Seconds past the hard limit a child may still take to stop by itself: {@code tune.killGrace}, default 300. */
    static long killGraceSeconds() { return Long.getLong("tune.killGrace", 300); }

    @Override public List<GameMetrics> run(List<Evaluator.Job> jobs) {
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(parallel, Math.max(1, jobs.size())));
        try {
            List<Future<GameMetrics>> futures = new ArrayList<>();
            for (Evaluator.Job j : jobs) futures.add(pool.submit(() -> play(j)));
            List<GameMetrics> out = new ArrayList<>();
            for (Future<GameMetrics> f : futures) out.add(f.get());
            return out;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        } finally {
            pool.shutdownNow();
        }
    }

    private GameMetrics play(Evaluator.Job j) throws IOException, InterruptedException {
        Files.createDirectories(work);
        List<String> cmd = new ArrayList<>();
        cmd.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        for (String a : childJvmArgs().trim().split("\\s+")) if (!a.isEmpty()) cmd.add(a);
        cmd.add("-Dgame.root=" + Main.gameRoot());
        cmd.add("-Dtune.commit=" + commit);
        cmd.add("-Dtune.cycles=" + base.cycles());
        cmd.add("-Dtune.seats=" + base.crews().size());
        cmd.add("-Dtune.hardLimit=" + hardLimitSeconds);
        cmd.add("-cp");
        cmd.add(System.getProperty("java.class.path"));
        cmd.add(TuneGame.class.getName());
        cmd.add(String.valueOf(j.seed()));
        cmd.add(paramsFile(j.candidate()).toString());
        cmd.add(String.valueOf(j.candidateSeat()));
        for (BotParams p : j.opponents()) cmd.add(paramsFile(p).toString());
        String name = "game-" + j.seed() + "-" + j.candidateSeat() + "-" + ParamSpace.hash(j.candidate()).substring(0, 10);
        Path out = work.resolve(name + ".json");
        cmd.add(out.toString());
        Files.deleteIfExists(out);
        long t0 = System.currentTimeMillis();
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(work.resolve(name + ".log").toFile()).start();
        if (!p.waitFor(hardLimitSeconds + killGraceSeconds(), TimeUnit.SECONDS)) {
            p.descendants().forEach(ProcessHandle::destroyForcibly);
            p.destroyForcibly().waitFor(30, TimeUnit.SECONDS);
            return failed(j, t0, "killed after " + (System.currentTimeMillis() - t0) / 1000 + " s, see " + name + ".log");
        }
        int exit = p.exitValue();
        if (exit != 0 || !Files.exists(out)) return failed(j, t0, "game process failed (exit " + exit + "), see " + name + ".log");
        List<GameMetrics> ms = Json.GSON.fromJson(Files.readString(out, StandardCharsets.UTF_8), new TypeToken<List<GameMetrics>>() {}.getType());
        return ms.get(0);
    }

    private GameMetrics failed(Evaluator.Job j, long t0, String error) {
        System.err.println("seed " + j.seed() + " seat " + j.candidateSeat() + ": " + error);
        List<String> hashes = new ArrayList<>();
        for (int i = 0, k = 0; i < j.opponents().size() + 1; i++) hashes.add(ParamSpace.hash(i == j.candidateSeat() ? j.candidate() : j.opponents().get(k++)));
        return GameMetrics.failed(j.seed(), base, j.candidateSeat(), hashes, System.currentTimeMillis() - t0, error);
    }

    /** The parameters as a file named by the SHA-1 of their whole JSON (written once; the same parameters share it). */
    private Path paramsFile(BotParams p) {
        String json = p.toJson();
        Path f = work.resolve("params-" + ParamSpace.sha1(json) + ".json");
        try {
            synchronized (this) {
                if (!Files.exists(f)) Files.writeString(f, json, StandardCharsets.UTF_8);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return f;
    }
}
