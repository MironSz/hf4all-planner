package com.hf4all.game.bot.tune;

import com.hf4all.game.bot.BotParams;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The opponent pool and the regression gates (BOT-TUNING sections 3.5 and 4): {@code tuning/pool/v0.json} (the defaults,
 * written when missing), {@code v1.json}... the promoted versions; the held-out seeds ({@code tune.heldOut}); the gate (the
 * candidate's margin on the held-out seeds against the pool, no faults); the promotion of a candidate to
 * {@code bot-params.json}; the cross-play of the pool versions. {@code tuning/league.md} keeps a promotion row per version
 * and, below its {@code ## Cross-play} heading, the last cross-play table.
 */
public final class League {

    /** The held-out seeds of {@code tune.heldOut}: never used in training. */
    public static final String HELD_OUT = "101,103,107,109,113,127";

    /** The gate's verdict: the candidate's margin over the pool's mean, its SE, its faults (refusals + hard invariant hits + truncated games). */
    public record Gate(double margin, double se, int faults, int games, boolean passed) {}

    private final Path dir;

    public League(Path dir) { this.dir = dir; }

    public Path poolDir() { return dir.resolve("pool"); }

    public Path leagueFile() { return dir.resolve("league.md"); }

    public static List<Long> heldOut() { return Tune.seeds(System.getProperty("tune.heldOut", HELD_OUT)); }

    /** The pool's files in version order, {@code v0.json} (the defaults) created when missing. */
    public List<Path> poolFiles() {
        try {
            Files.createDirectories(poolDir());
            Path v0 = poolDir().resolve("v0.json");
            if (!Files.exists(v0)) Files.writeString(v0, BotParams.defaults().toJson(), StandardCharsets.UTF_8);
            List<Path> out = new ArrayList<>();
            for (int v = 0; Files.exists(poolDir().resolve("v" + v + ".json")); v++) out.add(poolDir().resolve("v" + v + ".json"));
            return out;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public List<BotParams> pool() {
        List<BotParams> out = new ArrayList<>();
        for (Path f : poolFiles()) out.add(BotParams.load(f));
        return out;
    }

    /**
     * The candidate on every seat of the held-out seeds against the pool: passes with margin >= 0 and no faults. A game a rival
     * crashed says nothing of the candidate and is left out ({@link Evaluator#rivalCrashed}).
     */
    public static Gate gate(Evaluator ev, BotParams candidate, List<Long> seeds, List<BotParams> pool) {
        List<GameMetrics> games = Evaluator.scored(ev.evaluate(candidate, seeds, pool, Double.NaN).metrics());
        int n = games.size(), faults = 0;
        double sum = 0, sq = 0;
        for (GameMetrics m : games) {
            faults += Evaluator.faults(m);
            sum += m.candidateVp() - m.opponentsMeanVp();
        }
        double mean = n == 0 ? Double.NaN : sum / n;
        for (GameMetrics m : games) { double d = m.candidateVp() - m.opponentsMeanVp() - mean; sq += d * d; }
        double se = n > 1 ? Math.sqrt(sq / (n - 1) / n) : Double.POSITIVE_INFINITY;
        return new Gate(mean, se, faults, n, n > 0 && mean >= 0 && faults == 0);
    }

    /* ------------------------------------------------------------------ promotion */

    private static final Pattern SECTION = Pattern.compile("(?m)^  \"([A-Za-z]+)\": \\{");

    /**
     * The parameter file's text with the candidate's tunable numbers written in place (comments, {@code _doc} and
     * {@code _tune} untouched). Fails when the result does not parse to the candidate's hash (a changed non-numeric value).
     */
    public static String install(String fileText, BotParams candidate, ParamSpace space) {
        String text = fileText;
        for (String key : space.keys()) {
            String[] k = key.split("\\.");
            Matcher sec = SECTION.matcher(text);
            int start = -1;
            while (sec.find()) if (sec.group(1).equals(k[0])) { start = sec.end(); break; }
            if (start < 0) throw new IllegalStateException("No section " + k[0] + " in the parameter file");
            int end = text.indexOf("\n  }", start);
            for (int i = 1; i < k.length - 1; i++) { // a leaf of a table ("section.table.entry"): inside the table's braces
                Matcher open = Pattern.compile("\"" + Pattern.quote(k[i]) + "\": \\{").matcher(text).region(start, end);
                if (open.find()) { start = open.end(); end = closingBrace(text, start); } else end = start;
            }
            Matcher val = Pattern.compile("\"" + Pattern.quote(k[k.length - 1]) + "\": (-?[0-9.eE+-]+)").matcher(text).region(start, end);
            double v = space.get(candidate, key);
            // int fields have the int scale (ParamSpaceTest), the others are written as doubles ("14.0").
            String num = space.range(key).scale() == ParamSpace.Scale.INT ? String.valueOf(Math.round(v)) : Double.toString(v);
            if (!val.find()) {
                // A key missing from the file keeps the class default; write it only when the candidate differs from that.
                if (space.get(BotParams.parse(text), key) != v) throw new IllegalStateException("Key " + key + " is not in the parameter file");
                continue;
            }
            if (Double.parseDouble(val.group(1)) != v) text = text.substring(0, val.start(1)) + num + text.substring(val.end(1)); // unchanged: the file's spelling stays
        }
        if (!ParamSpace.hash(BotParams.parse(text)).equals(ParamSpace.hash(candidate)))
            throw new IllegalStateException("The candidate differs from the parameter file in a value the harness does not write (a list, a switch or a string)");
        return text;
    }

    /** The index of the brace that closes the object whose content starts at {@code from}. */
    private static int closingBrace(String text, int from) {
        int depth = 1;
        for (int i = from; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '{') depth++;
            else if (c == '}' && --depth == 0) return i;
        }
        throw new IllegalStateException("Unbalanced braces in the parameter file");
    }

    /** Appends {@code candidate} to the pool as the next version; returns its name ({@code v3}). */
    public String addToPool(BotParams candidate) {
        int v = poolFiles().size();
        try {
            Files.writeString(poolDir().resolve("v" + v + ".json"), candidate.toJson(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return "v" + v;
    }

    /** A promotion row in {@code league.md} (above the cross-play section). */
    public void recordPromotion(String version, BotParams candidate, Gate g, String commit) {
        String row = String.format(Locale.ROOT, "| %s | %s | %s | %+.2f +- %.2f | %d | %s |", version, LocalDate.now(), ParamSpace.hash(candidate).substring(0, 10),
                g.margin(), g.se(), g.games(), commit);
        String text = readLeague();
        int cross = text.indexOf("\n## Cross-play");
        String head = cross < 0 ? text : text.substring(0, cross + 1);
        String tail = cross < 0 ? "" : text.substring(cross + 1);
        if (!head.contains("## Promotions")) head = "# Bot parameter league\n\n## Promotions\n\n| version | date | params hash | gate margin | games | commit |\n|---|---|---|---|---|---|\n";
        writeLeague(head + row + "\n" + (tail.isEmpty() ? "" : "\n" + tail));
    }

    /* ------------------------------------------------------------------ cross-play */

    /**
     * Every pool version against every other on the seeds: version A on each seat, both rivals B. Writes the table of A's
     * margins (rows) against B (columns) below {@code ## Cross-play} in {@code league.md} and returns it as text.
     */
    public String crossPlay(Evaluator ev, List<Long> seeds) {
        List<BotParams> pool = pool();
        int n = pool.size();
        StringBuilder t = new StringBuilder("## Cross-play\n\n" + LocalDate.now() + ", seeds " + seeds + ": A's margin over B (VP, +- SE), A on every seat against two B.\n\n| A \\ B |");
        for (int b = 0; b < n; b++) t.append(" v").append(b).append(" |");
        t.append(" beats all |\n|---|");
        for (int b = 0; b <= n; b++) t.append("---|");
        t.append('\n');
        for (int a = 0; a < n; a++) {
            t.append("| v").append(a).append(" |");
            boolean all = n > 1;
            for (int b = 0; b < n; b++) {
                if (a == b) { t.append(" - |"); continue; }
                Gate g = gate(ev, pool.get(a), seeds, List.of(pool.get(b)));
                if (g.margin() <= 0) all = false;
                t.append(String.format(Locale.ROOT, " %+.2f +- %.2f |", g.margin(), g.se()));
            }
            t.append(all ? " yes |" : " no |").append('\n');
        }
        String text = readLeague();
        int cross = text.indexOf("## Cross-play");
        writeLeague((cross < 0 ? (text.isEmpty() ? "# Bot parameter league\n\n" : text + "\n") : text.substring(0, cross)) + t);
        return t.toString();
    }

    private String readLeague() {
        try {
            return Files.exists(leagueFile()) ? Files.readString(leagueFile(), StandardCharsets.UTF_8) : "";
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void writeLeague(String text) {
        try {
            Files.createDirectories(dir);
            Files.writeString(leagueFile(), text, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
