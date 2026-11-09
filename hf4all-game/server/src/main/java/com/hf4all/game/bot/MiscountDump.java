package com.hf4all.game.bot;

import com.hf4all.game.util.Json;
import com.hf4all.game.model.GameState;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.Map;

/**
 * Debug hook of the miscount hunt (2026-11-08): with {@code -Dbot.miscount.dump=DIR}, every scored action that a goal it serves reads as a
 * step away (its distance rose) is written to {@code DIR/miscounts.txt}; the position before the action is saved as JSON for the first
 * {@link #STATES} cases of each (goal, action kind), so the case can be replayed in a test. Off by default: no cost.
 */
public final class MiscountDump {

    private static final String DIR = System.getProperty("bot.miscount.dump");
    static final int STATES = 2;
    private static final Map<String, Integer> seen = new HashMap<>();

    private MiscountDump() {}

    public static boolean on() { return DIR != null; }

    private static String kind(String label) {
        String s = label.replaceAll("\\[[^\\]]*\\]", "[..]").replaceAll("\\d+", "N").replaceAll("\\(.*?\\)", "(..)");
        String[] w = s.split("\\s+");
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < Math.min(5, w.length); i++) b.append(i == 0 ? "" : " ").append(w[i]);
        return b.toString();
    }

    static synchronized void record(MacroAction a, Goal g, GameState before, int me, Double b, double af) {
        try {
            Path dir = Path.of(DIR);
            Files.createDirectories(dir);
            String goal = g.id().split("\\[")[0];
            String key = goal + " | " + kind(a.label());
            int n = seen.merge(key, 1, Integer::sum);
            String file = "";
            if (n <= STATES) {
                file = "state-" + Math.abs(key.hashCode()) + "-" + n + ".json";
                Files.writeString(dir.resolve(file), Json.write(before), StandardCharsets.UTF_8);
            }
            String line = String.format(java.util.Locale.ROOT, "Y%d P%d %s | %s | %.3f -> %.3f | %s | %s%n", before.year, me, g.id(), a.label(), b, af, key, file);
            Files.writeString(dir.resolve("miscounts.txt"), line, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
