package com.hf4all.game.bot.tune;

import com.hf4all.game.bot.BotParams;

import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * The parameter search of the tuning harness (BOT-TUNING sections 5.1-5.3), no external libraries: a sensitivity screen,
 * coordinate ascent and a (1+λ)-ES, all on an {@link Evaluator} (racing, the results cache). The parent of every search is
 * {@code best.json} in the tuning directory when present, else {@code BotParams.defaults()}. Outputs in the tuning
 * directory: {@code screen.csv}, {@code best.json} (written on every improvement), {@code generations.log} (one line per
 * trial) and {@code state-<command>.json} ({@link TuneState}: a killed command resumes where it stopped, a finished one does
 * nothing, so a night started again goes straight to the phase it was killed in). With a deadline
 * ({@code tune.deadline}, epoch milliseconds: the night script's wall-clock budget) a search stops before the first trial
 * that would start after it, its state saved, so the next run of the same command resumes there.
 */
public final class Optimizer {

    /** Coordinate ascent: the factors of a log key, the step of a lin key as a share of its range. */
    public static final double ASCENT_DOWN = 0.7, ASCENT_UP = 1.4, LIN_STEP = 0.2;
    /** ES: a generation counts as progress only with a gain of the parent's J at least this large. */
    public static final double ES_MIN_GAIN = 0.5;
    /** ES: the 1/5 success rule's factor and the bounds of sigma (unit space). */
    public static final double SIGMA_FACTOR = 1.22, SIGMA_MIN = 0.01, SIGMA_MAX = 0.5;

    /**
     * One row of the screen: the two probes of a key (J and faults per game of each) and the larger |ΔJ| against the baseline
     * of the clean probes (NaN when neither is clean), {@code noise} = 2 SE of that difference, {@code significant} = |ΔJ| above
     * it. A probe is faulty when its candidate has more faults per game than the baseline: its J is the fault penalty, not the
     * key's effect, so it is reported, not ranked.
     */
    public record ScreenRow(String key, double lowValue, double lowJ, double lowFaults, double highValue, double highJ, double highFaults,
                            double deltaJ, double noise, boolean significant, int games) {
        /** The ranking class: 0 significant, 1 within the noise, 2 no clean probe. */
        int rank() { return Double.isNaN(deltaJ) ? 2 : significant ? 0 : 1; }
    }

    /** The screen's order: significant keys, then the ones within the noise, then those without a clean probe; |ΔJ| down. */
    static final Comparator<ScreenRow> SCREEN_ORDER = Comparator.comparingInt(ScreenRow::rank)
            .thenComparing(Comparator.comparingDouble((ScreenRow r) -> Double.isNaN(r.deltaJ()) ? 0 : r.deltaJ()).reversed());

    /** What a search ends with: the best parameters and their evaluation. */
    public record Outcome(BotParams best, double j, double se, int trials, int generations, boolean stalled) {}

    private final Evaluator evaluator;
    private final ParamSpace space;
    private final Path dir;
    private final List<Long> seeds;
    private final List<BotParams> pool;
    private final PrintStream out;

    public Optimizer(Evaluator evaluator, ParamSpace space, Path dir, List<Long> seeds, List<BotParams> pool, PrintStream out) {
        this.evaluator = evaluator;
        this.space = space;
        this.dir = dir;
        this.seeds = List.copyOf(seeds);
        this.pool = List.copyOf(pool);
        this.out = out;
    }

    /** The wall-clock deadline ({@code tune.deadline}, epoch ms), none by default. */
    private long deadline = Long.getLong("tune.deadline", Long.MAX_VALUE);

    /** Overrides {@code tune.deadline} (tests). */
    Optimizer deadline(long epochMillis) { this.deadline = epochMillis; return this; }

    /** The deadline passed: say so once and stop the search (its state is saved by the caller's loop). */
    private boolean timeUp(String phase) {
        if (System.currentTimeMillis() < deadline) return false;
        out.println(phase + ": the time budget is used up; the state is saved, the same command resumes here");
        return true;
    }

    public Path bestFile() { return dir.resolve("best.json"); }

    public Path stateFile(String command) { return dir.resolve("state-" + command + ".json"); }

    /** {@code best.json}, else the defaults. */
    public BotParams parent() { return Files.exists(bestFile()) ? BotParams.load(bestFile()) : BotParams.defaults(); }

    /** What a state's signature takes from the run: a new pool or new code starts every phase again. */
    private String runId() { return " pool=" + Evaluator.poolHash(pool) + " commit=" + evaluator.commit(); }

    /* ------------------------------------------------------------------ screen */

    /** The two probes of a key: log x0.5 / x2, lin the range's bounds, int -/+ max(1, 25 %); clamped to the range. */
    double[] probes(String key, double v) {
        ParamSpace.Range r = space.range(key);
        return switch (r.scale()) {
            case LOG -> new double[] {r.clamp(v * 0.5), r.clamp(v * 2)};
            case LIN -> new double[] {r.min(), r.max()};
            case INT -> {
                long step = Math.max(1, Math.round(Math.abs(v) * 0.25));
                yield new double[] {r.clamp(v - step), r.clamp(v + step)};
            }
        };
    }

    /**
     * The sensitivity screen: per key two probes, each raced against the baseline; {@code screen.csv} in {@link #SCREEN_ORDER}
     * (so {@code top:N} takes significant, fault-free keys first). A probe is significant when its |ΔJ| exceeds 2 SE of the
     * difference (the probe's and the baseline's SE over their games; the between-seed SE of the baseline is no noise line: in
     * self-play its per-seed mean margin is 0 by symmetry). A probe equal to the baseline value (at a bound) is not played.
     * A screen that finished with these arguments is not repeated (no rows, {@code screen.csv} stays), whatever {@code best.json}
     * holds now: deleting {@code state-screen.json} screens the new parent.
     */
    public List<ScreenRow> screen(List<String> keys) {
        String sig = "seeds=" + seeds + " keys=" + keys + runId();
        TuneState st = TuneState.load(stateFile("screen"));
        if (st != null && st.resumes("screen", sig) && st.finished()) {
            out.println("screen: already done with these arguments; screen.csv stays");
            return List.of();
        }
        BotParams base = parent();
        Evaluator.Evaluation b = evaluator.evaluate(base, seeds, pool, Double.NaN);
        double baseFaults = Evaluator.faultRate(b.metrics());
        int from = st != null && st.resumes("screen", sig) && st.parentHash().equals(ParamSpace.hash(base)) ? st.index() : 0;
        if (from > 0) out.println("screen: resuming at key " + (from + 1) + " of " + keys.size());
        st = TuneState.fresh("screen", sig, ParamSpace.hash(base), b.j(), b.se(), 0);
        List<ScreenRow> rows = new ArrayList<>();
        boolean complete = true;
        for (int i = 0; i < keys.size(); i++) {
            if (i >= from && timeUp("screen")) { complete = false; break; }
            String key = keys.get(i);
            double v = space.get(base, key);
            double[] p = probes(key, v);
            double[] js = new double[2], ses = new double[2], fs = new double[2];
            int games = 0;
            for (int s = 0; s < 2; s++) {
                if (p[s] == v) { js[s] = b.j(); ses[s] = b.se(); fs[s] = baseFaults; continue; }
                Evaluator.Evaluation e = evaluator.evaluate(space.with(base, key, p[s]), seeds, pool, b.j());
                js[s] = e.j();
                ses[s] = e.se();
                fs[s] = Evaluator.faultRate(e.metrics());
                games += e.games();
                if (i >= from) log("screen", key, p[s], e, false);
            }
            double delta = Double.NaN, noise = Double.NaN;
            for (int s = 0; s < 2; s++) {
                if (fs[s] > baseFaults + 1e-9) continue;
                double d = Math.abs(js[s] - b.j());
                if (Double.isNaN(delta) || d > delta) { delta = d; noise = 2 * Math.sqrt(ses[s] * ses[s] + b.se() * b.se()); }
            }
            rows.add(new ScreenRow(key, p[0], js[0], fs[0], p[1], js[1], fs[1], delta, noise, !Double.isNaN(delta) && delta > noise, games));
            st = st.withStep(i + 1, 0);
            st.save(stateFile("screen"));
            writeScreen(rows);
        }
        rows.sort(SCREEN_ORDER);
        writeScreen(rows);
        if (complete) st.done().save(stateFile("screen"));
        out.println(String.format(Locale.ROOT, "baseline J %.3f (SE %.3f, %d games, %.2f faults per game); a key is significant when |dJ| > 2 SE of the difference",
                b.j(), b.se(), b.games(), baseFaults));
        String[] heads = {"significant", "within the noise", "no clean probe (more faults per game than the baseline: narrow the range)"};
        int shown = -1;
        for (ScreenRow r : rows) {
            if (r.rank() != shown) { shown = r.rank(); out.println("---------------- " + heads[shown]); }
            out.println(String.format(Locale.ROOT, "%-36s |dJ| %8.3f  noise %7.3f   low %10.4g -> J %8.3f (%.2f faults)   high %10.4g -> J %8.3f (%.2f faults)   (%d games)",
                    r.key(), r.deltaJ(), r.noise(), r.lowValue(), r.lowJ(), r.lowFaults(), r.highValue(), r.highJ(), r.highFaults(), r.games()));
        }
        return rows;
    }

    private void writeScreen(List<ScreenRow> rows) {
        List<ScreenRow> sorted = new ArrayList<>(rows);
        sorted.sort(SCREEN_ORDER);
        StringBuilder b = new StringBuilder("key,lowValue,lowJ,lowFaults,highValue,highJ,highFaults,deltaJ,noise,significant,games\n");
        for (ScreenRow r : sorted) b.append(String.format(Locale.ROOT, "%s,%s,%.4f,%.3f,%s,%.4f,%.3f,%.4f,%.4f,%s,%d%n", r.key(), num(r.lowValue()), r.lowJ(), r.lowFaults(),
                num(r.highValue()), r.highJ(), r.highFaults(), r.deltaJ(), r.noise(), r.significant(), r.games()));
        write(dir.resolve("screen.csv"), b.toString());
    }

    /** The first {@code n} keys of {@code screen.csv} (in {@link #SCREEN_ORDER}). */
    public static List<String> topKeys(Path screenCsv, int n) {
        try {
            List<String> out = new ArrayList<>();
            List<String> lines = Files.readAllLines(screenCsv, StandardCharsets.UTF_8);
            for (String l : lines.subList(1, lines.size())) if (!l.isBlank() && out.size() < n) out.add(l.split(",")[0]);
            return out;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /* ------------------------------------------------------------------ coordinate ascent */

    /** The two trials of a key from {@code v}: log x0.7 / x1.4, lin -/+ 20 % of the range, int -/+ 1. */
    double[] steps(String key, double v) {
        ParamSpace.Range r = space.range(key);
        return switch (r.scale()) {
            case LOG -> new double[] {r.clamp(v * ASCENT_DOWN), r.clamp(v * ASCENT_UP)};
            case LIN -> new double[] {r.clamp(v - LIN_STEP * (r.max() - r.min())), r.clamp(v + LIN_STEP * (r.max() - r.min()))};
            case INT -> new double[] {r.clamp(v - 1), r.clamp(v + 1)};
        };
    }

    /**
     * Coordinate ascent: for each key in order the two trials, the first whose {@code J} beats the parent's by more than the
     * trial's SE replaces the parent ({@code best.json}); {@code passes} passes over the keys. An ascent that finished with
     * these arguments is not repeated, even when a later phase moved {@code best.json}.
     */
    public Outcome ascent(List<String> keys, int passes) {
        BotParams parent = parent();
        String sig = "seeds=" + seeds + " keys=" + keys + " passes=" + passes + runId();
        TuneState st = TuneState.load(stateFile("ascent"));
        Evaluator.Evaluation pe = evaluator.evaluate(parent, seeds, pool, Double.NaN);
        if (st != null && st.resumes("ascent", sig) && st.finished()) {
            out.println("ascent: already done with these arguments");
            return new Outcome(parent, pe.j(), pe.se(), 0, 0, false);
        }
        if (st != null && st.resumes("ascent", sig) && st.parentHash().equals(ParamSpace.hash(parent))) {
            out.println("ascent: resuming at pass " + (st.pass() + 1) + ", key " + (st.index() + 1));
        } else {
            st = TuneState.fresh("ascent", sig, ParamSpace.hash(parent), pe.j(), pe.se(), 0);
        }
        double bestJ = pe.j(), bestSe = pe.se();
        int trials = 0;
        for (int pass = st.pass(); pass < passes; pass++) {
            for (int i = pass == st.pass() ? st.index() : 0; i < keys.size(); i++) {
                if (timeUp("ascent")) return new Outcome(parent, bestJ, bestSe, trials, 0, false);
                String key = keys.get(i);
                double v = space.get(parent, key);
                for (double t : steps(key, v)) {
                    if (t == v) continue;
                    BotParams cand = space.with(parent, key, t);
                    Evaluator.Evaluation e = evaluator.evaluate(cand, seeds, pool, bestJ);
                    trials++;
                    boolean accept = !e.dropped() && e.j() > bestJ + e.se();
                    log("ascent p" + (pass + 1), key, t, e, accept);
                    if (accept) {
                        parent = cand;
                        bestJ = e.j();
                        bestSe = e.se();
                        write(bestFile(), parent.toJson());
                        out.println(String.format(Locale.ROOT, "ascent: %s = %s improves J to %.3f (SE %.3f)", key, num(t), bestJ, bestSe));
                        break;
                    }
                }
                st = st.withParent(ParamSpace.hash(parent), bestJ, bestSe).withStep(i + 1, pass);
                st.save(stateFile("ascent"));
            }
            st = st.withStep(0, pass + 1);
            st.save(stateFile("ascent"));
        }
        st.done().save(stateFile("ascent"));
        return new Outcome(parent, bestJ, bestSe, trials, 0, false);
    }

    /* ------------------------------------------------------------------ (1+λ)-ES */

    /**
     * (1+λ)-ES in the unit cube of the chosen keys ({@link ParamSpace#encode}): each child adds {@code sigma x N(0,1)} to every
     * coordinate (log keys are encoded by their logarithm, so the step is log-normal in the parameter; int keys are rounded by
     * the decoding). The best child replaces the parent when its J is higher; sigma follows the 1/5 success rule. Stops after
     * {@code maxGen} generations or {@code stall} generations without a gain of {@link #ES_MIN_GAIN}. The children of a
     * generation come from a generator seeded by the parent's hash and the generation, so a resumed run replays them from
     * the cache.
     */
    public Outcome es(List<String> keys, int lambda, double sigma0, int maxGen, int stallLimit) {
        BotParams parent = parent();
        String sig = "seeds=" + seeds + " keys=" + keys + " lambda=" + lambda + " sigma=" + sigma0 + runId();
        Evaluator.Evaluation pe = evaluator.evaluate(parent, seeds, pool, Double.NaN);
        TuneState st = TuneState.load(stateFile("es"));
        if (st != null && st.resumes("es", sig) && st.parentHash().equals(ParamSpace.hash(parent))) {
            out.println("es: resuming at generation " + (st.generation() + 1) + ", sigma " + st.sigma());
        } else {
            st = TuneState.fresh("es", sig, ParamSpace.hash(parent), pe.j(), pe.se(), sigma0);
        }
        List<String> all = space.keys();
        int[] idx = new int[keys.size()];
        for (int k = 0; k < keys.size(); k++) {
            idx[k] = all.indexOf(keys.get(k));
            if (idx[k] < 0) throw new IllegalArgumentException("Not in the tuning space: " + keys.get(k));
        }
        double parentJ = pe.j(), parentSe = pe.se(), sigma = st.sigma(), stallRef = st.stallRefJ();
        int stall = st.stall(), gen = st.generation(), trials = 0;
        while (gen < maxGen && stall < stallLimit) {
            Random rnd = new Random(ParamSpace.hash(parent).hashCode() * 31L + gen);
            double[] u = space.encode(parent);
            BotParams bestChild = null;
            Evaluator.Evaluation bestEval = null;
            int successes = 0;
            for (int c = 0; c < lambda; c++) {
                if (timeUp("es")) return new Outcome(parent, parentJ, parentSe, trials, gen, false);
                double[] v = u.clone();
                for (int i : idx) v[i] = Math.max(0, Math.min(1, v[i] + sigma * rnd.nextGaussian()));
                BotParams child = space.decode(parent, v);
                Evaluator.Evaluation e = evaluator.evaluate(child, seeds, pool, parentJ);
                trials++;
                if (e.j() > parentJ && !e.dropped()) successes++;
                log("es g" + (gen + 1), "child " + (c + 1), sigma, e, false);
                if (!e.dropped() && !Double.isNaN(e.j()) && (bestEval == null || e.j() > bestEval.j())) { bestChild = child; bestEval = e; }
            }
            if (bestEval != null && bestEval.j() > parentJ) {
                parent = bestChild;
                parentJ = bestEval.j();
                parentSe = bestEval.se();
                write(bestFile(), parent.toJson());
                log("es g" + (gen + 1), "new parent", sigma, bestEval, true);
            }
            if (parentJ >= stallRef + ES_MIN_GAIN) { stall = 0; stallRef = parentJ; } else stall++;
            double rate = successes / (double) lambda;
            sigma = Math.max(SIGMA_MIN, Math.min(SIGMA_MAX, rate > 0.2 ? sigma * SIGMA_FACTOR : rate < 0.2 ? sigma / SIGMA_FACTOR : sigma));
            gen++;
            out.println(String.format(Locale.ROOT, "es: generation %d: parent J %.3f (SE %.3f), %d/%d children better, sigma %.3f, stall %d",
                    gen, parentJ, parentSe, successes, lambda, sigma, stall));
            st = st.withParent(ParamSpace.hash(parent), parentJ, parentSe).withGeneration(gen, sigma, stall, stallRef);
            st.save(stateFile("es"));
        }
        return new Outcome(parent, parentJ, parentSe, trials, gen, stall >= stallLimit);
    }

    /* ------------------------------------------------------------------ output */

    private void log(String phase, String what, double value, Evaluator.Evaluation e, boolean accepted) {
        String line = String.format(Locale.ROOT, "%s  %-12s %-32s %12s  J %8.3f  SE %6.3f  games %3d (played %3d)%s%s%n",
                LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME), phase, what, num(value), e.j(), e.se(), e.games(), e.played(),
                e.dropped() ? "  dropped" : "", accepted ? "  ACCEPTED" : "");
        try {
            Files.createDirectories(dir);
            Files.writeString(dir.resolve("generations.log"), line, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private static String num(double v) { return v == Math.rint(v) && Math.abs(v) < 1e15 ? String.valueOf((long) v) : String.format(Locale.ROOT, "%.6g", v); }

    private static void write(Path f, String text) {
        try {
            if (f.toAbsolutePath().getParent() != null) Files.createDirectories(f.toAbsolutePath().getParent());
            Files.writeString(f, text, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Keys from {@code top:N} (the screen's ranking), a file of keys (first column, a header line allowed) or a comma list. */
    public static List<String> keys(String spec, Path dir, ParamSpace space) {
        if (spec == null || spec.isBlank()) return space.keys();
        if (spec.startsWith("top:")) return topKeys(dir.resolve("screen.csv"), Integer.parseInt(spec.substring(4)));
        Path f = Path.of(spec);
        List<String> out = new ArrayList<>();
        if (Files.isRegularFile(f)) {
            try {
                for (String l : Files.readAllLines(f, StandardCharsets.UTF_8)) {
                    String k = l.split(",")[0].trim();
                    if (!k.isEmpty() && !k.equals("key")) out.add(k);
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        } else for (String k : spec.split(",")) if (!k.isBlank()) out.add(k.trim());
        for (String k : out) if (!space.keys().contains(k)) throw new IllegalArgumentException("Not in the tuning space: " + k);
        return out;
    }
}
