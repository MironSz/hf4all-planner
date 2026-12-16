package com.hf4all.game.bot;

import com.hf4all.game.model.GameState;

/**
 * Continuous game-phase controller (Cross-cutting Phase Manager).
 * Computes normalized timeline progress {@code p in [0, 1]} and smooth phase weights
 * shifting evaluation from engine-building (early/mid) to direct VP conversion (late).
 */
public final class PhaseManager {

    private PhaseManager() {}

    /** Normalized progress in {@code [0, 1]} over the game's total years. */
    public static double progress(GameState g) {
        if (g == null || g.config == null) return 0.0;
        int totalYears = Math.max(1, g.config.cycles * 12);
        return Math.max(0.0, Math.min(1.0, (double) g.year / totalYears));
    }

    /** Smooth sigmoid weight in {@code (0, 1)} for VP scoring as a function of {@code progress}. */
    public static double vpWeight(double progress) {
        double clamped = Math.max(0.0, Math.min(1.0, progress));
        return 1.0 / (1.0 + Math.exp(-9.0 * (clamped - 0.78)));
    }

    /** Smooth sigmoid weight in {@code (0, 1)} for direct VP scoring at {@code g}. */
    public static double vpWeight(GameState g) {
        return vpWeight(progress(g));
    }

    /** Complement of {@link #vpWeight(GameState)}: weight of long-term engine development. */
    public static double engineWeight(GameState g) {
        return 1.0 - vpWeight(g);
    }

    /**
     * Late-game damper in {@code [0.15, 1.0]} applied to the option value of unbuilt auction cards
     * whose payback horizon shrinks as the game nears its final cycle.
     */
    public static double auctionDamper(GameState g) {
        double p = progress(g);
        return Math.max(0.15, 1.0 - 0.85 * Math.pow(p, 2.5));
    }

    /** True once the game enters the late VP-conversion window. */
    public static boolean isEndgame(GameState g) {
        return Currency.yearsLeft(g) <= 14 || progress(g) >= 0.82;
    }

    /** Coarse phase label for logging and diagnostics. */
    public static String phaseName(GameState g) {
        double p = progress(g);
        if (p < 0.30) return "EARLY";
        if (p < 0.72) return "MID";
        return "LATE";
    }
}
