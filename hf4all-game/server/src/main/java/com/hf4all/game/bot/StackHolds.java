package com.hf4all.game.bot;

import com.google.gson.JsonElement;
import com.hf4all.game.model.GameState;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Stacks a committed multi-Turn driver ({@link HomeLab}) holds: the goals' commands that would fly or unload a held stack are refused, in the
 * real game ({@code GoalBot.RealOps}) as in every planning simulation ({@link Simulator}), so no plan is built on them. The holder's own
 * commands run inside {@link #bypass}. Keyed by the game's seed and the seat (simulation copies keep the seed).
 */
final class StackHolds {

    private StackHolds() {}

    private static final Map<String, Set<String>> HOLDS = new ConcurrentHashMap<>();
    private static final ThreadLocal<Boolean> BYPASS = ThreadLocal.withInitial(() -> false);

    private static String id(GameState g, int pi) { return g.seed + ":" + pi; }

    static void set(GameState g, int pi, Set<String> keys) {
        if (keys == null || keys.isEmpty()) HOLDS.remove(id(g, pi));
        else HOLDS.put(id(g, pi), Set.copyOf(keys));
    }

    static Set<String> held(GameState g, int pi) { return HOLDS.getOrDefault(id(g, pi), Set.of()); }

    /** Runs {@code body} with the holds lifted (the holder's own commands and simulations). */
    static <T> T bypass(Supplier<T> body) {
        boolean was = BYPASS.get();
        BYPASS.set(true);
        try {
            return body.get();
        } finally {
            BYPASS.set(was);
        }
    }

    /** Why command {@code c} of seat {@code pi} is refused by a hold; null when it is not. */
    static String veto(GameState g, int pi, Cmd c) {
        if (BYPASS.get() || HOLDS.isEmpty()) return null;
        Set<String> held = held(g, pi);
        if (held.isEmpty()) return null;
        String cmd = c.cmd();
        if (cmd.equals("movement.start") || cmd.equals("movement.startEngine")) {
            String craft = c.args().size() > 3 && !c.args().get(3).isJsonNull() ? c.str(3) : "rocket";
            return held.contains(craft) ? "the " + craft + " is held by the home-lab trip" : null;
        }
        if (cmd.equals("actions.loadFuel") || cmd.startsWith("movement.")) return null; // fuel helps the trip; steps belong to a started move
        for (JsonElement e : c.args()) {
            if (e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isString() && held.contains(e.getAsString()))
                return "the " + e.getAsString() + " is held by the home-lab trip";
        }
        return null;
    }
}
