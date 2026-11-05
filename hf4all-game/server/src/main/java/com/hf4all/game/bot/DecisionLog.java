package com.hf4all.game.bot;

import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * The bot's decision log: for every choice the candidates with their scores and the one taken, every command sent with
 * the engine's answer, and every invariant warning. Plain text lines, one game per log, readable without tools.
 */
public final class DecisionLog {

    /** One scored candidate of a choice. */
    public record Candidate(String name, double score, String detail) {}

    private final List<String> lines = new ArrayList<>();
    private final boolean echo;
    private int commands;
    private int refusals;
    private int hardViolations;
    private int softViolations;
    /** The real Turn ({@link #where} and the seat) whose importances were printed last: one block per real Turn. */
    private String importancesTurn;
    /** Per-seat counters for the tuning metrics ({@code bot.tune.GameMetrics}): kept here so no metric is parsed from text. */
    private final TreeMap<Integer, int[]> bySeat = new TreeMap<>();
    private static final int REFUSALS = 0, HARD = 1, SOFT = 2, TURNS = 3, FROZEN = 4, HOME_YEAR = 5;

    public DecisionLog() { this(false); }

    /** {@code echo}: also print every line to stdout (the runner's console). */
    public DecisionLog(boolean echo) { this.echo = echo; }

    private void add(String s) {
        lines.add(s);
        if (echo) System.out.println(s);
    }

    static String where(GameState g) {
        return "Y" + g.year + " t" + g.turnNo + " P" + g.current;
    }

    public void turn(GameState g, int pi, String summary) { add("== " + where(g) + " seat " + pi + " | " + summary); }

    public void note(GameState g, int pi, String text) { add("   " + where(g) + " P" + pi + ": " + text); }

    /** A choice: every candidate with its score, the chosen one marked. */
    public void choice(GameState g, int pi, String kind, List<Candidate> candidates, String chosen) {
        StringBuilder b = new StringBuilder("   " + where(g) + " P" + pi + " " + kind + ":");
        for (Candidate c : candidates) {
            b.append("\n      ").append(c.name().equals(chosen) ? "* " : "  ").append(String.format(Locale.ROOT, "%-28s %8.2f", c.name(), c.score()));
            if (c.detail() != null && !c.detail().isEmpty()) b.append("  ").append(c.detail());
        }
        if (candidates.isEmpty()) b.append(" (no candidates) -> ").append(chosen);
        add(b.toString());
    }

    public void command(GameState g, int pi, Cmd c, String refusal) {
        commands++;
        if (refusal != null) { refusals++; seat(pi)[REFUSALS]++; }
        add("   " + where(g) + " P" + pi + " > " + c + (refusal != null ? "\n      REFUSED: " + refusal : ""));
    }

    public void violation(GameState g, int pi, Invariants.Violation v, Cmd c) {
        if (v.hard()) { hardViolations++; seat(pi)[HARD]++; } else { softViolations++; seat(pi)[SOFT]++; }
        add("   " + where(g) + " P" + pi + (v.hard() ? " !! INVARIANT " : " ! warning ") + v.rule() + ": " + v.message() + "  [" + c + "]");
    }

    /** A line of the engine's own game log, written after the command that produced it. */
    public void engine(String text) { add("      ~ " + text); }

    /**
     * A goal plan: per planned Turn the chosen actions, then the candidates of each decision with every goal's contribution
     * (best first, the top {@code perDecision}), then the goals' distances at the start and the end and the risks the plan took.
     */
    public void plan(GameState g, int pi, GoalPlanner.Plan plan, int perDecision) {
        StringBuilder b = new StringBuilder("   " + where(g) + " P" + pi + " plan: " + plan.turns().size() + " Turns in " + plan.millis() + " ms"
                + (plan.stopped() != null ? " (stopped: " + plan.stopped() + ")" : "") + (plan.timing() != null ? " [" + plan.timing() + "]" : ""));
        int t = 0;
        for (GoalPlanner.TurnPlan tp : plan.turns()) {
            t++;
            List<String> chosen = new ArrayList<>();
            for (GoalPlanner.Scored s : tp.actions()) chosen.add(s.action().label());
            b.append("\n      T").append(t).append(" Y").append(tp.year()).append(": ").append(chosen.isEmpty() ? "nothing" : String.join(" -> ", chosen));
            int d = 0;
            for (GoalPlanner.Decision dec : tp.decisions()) {
                d++;
                int lines = 0;
                for (GoalPlanner.Scored s : dec.candidates()) {
                    if (lines >= perDecision) break;
                    lines++;
                    b.append("\n         ").append(s == dec.chosen() ? "* " : "  ").append(d).append(" ")
                            .append(String.format(Locale.ROOT, "%-34s %8.3f", s.action().label(), s.score()));
                    for (Map.Entry<String, Double> e : s.contributions().entrySet()) b.append(String.format(Locale.ROOT, "  %s %+.3f", e.getKey(), e.getValue()));
                }
            }
        }
        b.append("\n      distances:");
        for (Map.Entry<String, Double> e : plan.finalDistances().entrySet()) {
            b.append(String.format(Locale.ROOT, "  %s %.3f -> %.3f", e.getKey(), plan.initialDistances().getOrDefault(e.getKey(), Double.NaN), e.getValue()));
        }
        if (!plan.risks().isEmpty()) {
            double p = 1;
            for (var r : plan.risks()) p *= 1 - r.pFail();
            b.append(String.format(Locale.ROOT, "\n      risks: P(all succeed) %.3f", p));
            for (var r : plan.risks()) b.append(String.format(Locale.ROOT, "\n         %s  p=%.3f  %s", r.label(), r.pFail(), r.what()));
        }
        add(b.toString());
    }

    /**
     * The importances of the goals at the start of a plan, each split by source ({@link Importances.Entry#line()}); printed once per
     * real Turn (the first plan of the Turn), the re-plans of the same Turn skip it.
     */
    public void importances(GameState g, int pi, Importances imps) {
        String turn = where(g) + " " + pi;
        if (turn.equals(importancesTurn)) return;
        importancesTurn = turn;
        StringBuilder b = new StringBuilder("   " + where(g) + " P" + pi + " importances:");
        for (Importances.Entry e : imps.entries()) b.append("\n      ").append(e.line());
        b.append(String.format(Locale.ROOT, "\n      (the raw importances summed to %.2f: these are their shares, BOT-KONCEPCJA-3 section 7a)", imps.unitSum()));
        add(b.toString());
    }

    public void result(GameState g) {
        add("== GAME OVER after " + commands + " commands, " + refusals + " refusals, " + hardViolations + " hard / " + softViolations + " soft invariant hits");
        if (g.gameOver != null) for (var s : g.gameOver.scores) add("   P" + s.player + " " + g.players.get(s.player).name + ": " + s.total + " VP (" + s.aquas + " Aquas)");
    }

    private int[] seat(int pi) { return bySeat.computeIfAbsent(pi, k -> new int[] {0, 0, 0, 0, 0, -1}); }

    /**
     * A real Turn's chosen actions were decided; {@code frozen}: they were only a plain Fundraise or nothing (the "frozen
     * Turn" of BOT-TUNING section 1, an early warning of a stuck bot).
     */
    public void turnChosen(int pi, boolean frozen) {
        seat(pi)[TURNS]++;
        if (frozen) seat(pi)[FROZEN]++;
    }

    /** Records {@code year} for every seat whose first Home Bernal (2B3) stands in {@code g}; called by the runner after every act. */
    public void homeBernals(GameState g, int year) {
        for (Player p : g.players) {
            int[] c = seat(p.idx);
            if (c[HOME_YEAR] < 0 && BernalStack.homeKey(p) != null) c[HOME_YEAR] = year;
        }
    }

    public int commands() { return commands; }
    public int refusals(int pi) { return seat(pi)[REFUSALS]; }
    public int hardViolations(int pi) { return seat(pi)[HARD]; }
    public int softViolations(int pi) { return seat(pi)[SOFT]; }
    /** Real Turns the seat's {@link GoalBot} decided. */
    public int turns(int pi) { return seat(pi)[TURNS]; }
    public int frozenTurns(int pi) { return seat(pi)[FROZEN]; }
    /** The year the seat's first Home Bernal was anchored, or -1. */
    public int homeBernalYear(int pi) { return seat(pi)[HOME_YEAR]; }
    public int refusals() { return refusals; }
    public int hardViolations() { return hardViolations; }
    public int softViolations() { return softViolations; }
    public List<String> lines() { return lines; }

    public String text() { return String.join(System.lineSeparator(), lines) + System.lineSeparator(); }

    public void writeTo(Path file) {
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            Files.writeString(file, text(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
