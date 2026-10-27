package com.hf4all.game.bot;

import com.hf4all.game.model.GameState;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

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
        if (refusal != null) refusals++;
        add("   " + where(g) + " P" + pi + " > " + c + (refusal != null ? "\n      REFUSED: " + refusal : ""));
    }

    public void violation(GameState g, int pi, Invariants.Violation v, Cmd c) {
        if (v.hard()) hardViolations++; else softViolations++;
        add("   " + where(g) + " P" + pi + (v.hard() ? " !! INVARIANT " : " ! warning ") + v.rule() + ": " + v.message() + "  [" + c + "]");
    }

    public void result(GameState g) {
        add("== GAME OVER after " + commands + " commands, " + refusals + " refusals, " + hardViolations + " hard / " + softViolations + " soft invariant hits");
        if (g.gameOver != null) for (var s : g.gameOver.scores) add("   P" + s.player + " " + g.players.get(s.player).name + ": " + s.total + " VP (" + s.aquas + " Aquas)");
    }

    public int commands() { return commands; }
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
