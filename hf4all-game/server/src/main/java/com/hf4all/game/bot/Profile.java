package com.hf4all.game.bot;

import java.util.Locale;

/**
 * Where a plan's time goes (PRUNING-PLANERA-2026-11-04): the {@link Simulator}'s snapshots and restores, the route searches of
 * {@link GoalContext#routes} (hits in the cache apart), the trial boosts of Bernal bundles ({@code goals.BernalKit.tryBundle}), the
 * goals' distances, and the trials the planner made, skipped or pruned. Per thread (the tests run bots in parallel): {@link #reset}
 * at the start of a plan, {@link #line} for the plan's line in the decision log.
 */
public final class Profile {

    public static final int SNAPSHOT = 0, RESTORE = 1, ROUTES = 2, ROUTE_HITS = 3, ROUTE_MISSES = 4, BUNDLES = 5, BUNDLE_N = 6, DISTANCES = 7,
            TRIALS = 8, SKIPPED = 9, PRUNED = 10;
    private static final int N = 11;

    private static final ThreadLocal<long[]> COUNTERS = ThreadLocal.withInitial(() -> new long[N]);

    private Profile() {}

    public static void reset() { java.util.Arrays.fill(COUNTERS.get(), 0); }

    /** Add {@code n} to counter {@code key} (nanoseconds for the timed ones). */
    public static void add(int key, long n) { COUNTERS.get()[key] += n; }

    public static long get(int key) { return COUNTERS.get()[key]; }

    /** The counters as one line, times in ms. */
    public static String line() {
        long[] c = COUNTERS.get();
        return String.format(Locale.ROOT, "snapshot %d ms, restore %d ms, routes %d ms (%d searches, %d cache hits), bundles %d ms (%d), distances %d ms; trials %d, skipped %d, pruned %d",
                c[SNAPSHOT] / 1_000_000, c[RESTORE] / 1_000_000, c[ROUTES] / 1_000_000, c[ROUTE_MISSES], c[ROUTE_HITS], c[BUNDLES] / 1_000_000, c[BUNDLE_N],
                c[DISTANCES] / 1_000_000, c[TRIALS], c[SKIPPED], c[PRUNED]);
    }
}
