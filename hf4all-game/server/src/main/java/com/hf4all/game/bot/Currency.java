package com.hf4all.game.bot;

/**
 * The one unit every goal measures in (BOT-KONCEPCJA-2, section 1): the VP-equivalent. A goal's {@link Goal#distance} is the
 * VP-equivalent still between the position and the goal done; the planner compares goals and actions only in this unit.
 * The exchange rates are {@code params.weights}:
 * <ul>
 *   <li>1 VP = {@code weights.vp};</li>
 *   <li>1 Turn (of ours) = {@code weights.turn};</li>
 *   <li>1 Aqua = {@code weights.aqua};</li>
 *   <li>a missing card = what getting it costs: the Turns it takes plus the Aquas it costs ({@link #card}).</li>
 * </ul>
 * Infinity stands for "unreachable"; the planner caps it at {@link #UNREACHABLE} when it subtracts distances.
 */
public final class Currency {

    /** The VP-equivalent the planner uses for an infinite distance when it compares two positions. */
    public static final double UNREACHABLE = 1000;

    private final BotParams.Weights w;

    public Currency(BotParams params) { this.w = params.weights; }

    public double vp(double n) { return n * w.vp; }

    public double turns(double n) { return n * w.turn; }

    public double aquas(double n) { return n * w.aqua; }

    /** A card still to get: the Turns and the Aquas it costs. */
    public double card(double turns, double aquas) { return turns(turns) + aquas(aquas); }

    /** A distance as the planner subtracts it: infinity becomes {@link #UNREACHABLE}. */
    public static double capped(double d) { return Double.isInfinite(d) || Double.isNaN(d) ? UNREACHABLE : Math.min(d, UNREACHABLE); }
}
