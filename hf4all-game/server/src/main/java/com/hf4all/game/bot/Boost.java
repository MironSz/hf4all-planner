package com.hf4all.game.bot;

import java.util.Map;

/**
 * One edge of the goal DAG in a position (BOT-KONCEPCJA-3, section 2): goal {@code from} raises the importance of goal
 * {@code to} with parameters {@code params} by {@code strengthWeight x importance(from)}. The receiving instance is created
 * by the first boost with these parameters ({@link GoalRegistry}; its {@link GoalFactory#identity} picks the parameters that
 * name the instance); a receiver that already {@linkplain Goal#satisfies satisfies} the parameters ignores the boost. The
 * receiver gets every accepted boost ({@link Goal#receive}): the parameters outside its identity (an amount, a deadline),
 * the {@code note} (the label of the action it asks for) and the {@code payload} (a plan the source computed, e.g. the
 * route of a flight) are what it acts on.
 *
 * <p>{@link Strength#FIXED} is the v2 adapter: {@code amount} is added to the target's importance as is - no weight, outside
 * the cap, independent of the propagation order (it was computed from the source's own importance, as v2's boost maps
 * were). It disappears with the v2 goals (BOT-KONCEPCJA-3, section 8, fragment 6).
 */
public record Boost(GoalId from, String to, Map<String, String> params, Strength strength, double amount, String note, Object payload) {

    /** How much of the source's importance the edge carries ({@code dag.strength.*}). */
    public enum Strength {
        LOW, MID, HIGH,
        /** The v2 adapter: an absolute importance ({@code amount}). */
        FIXED;

        /** The weight of this strength in the parameters (FIXED: 1, applied to {@code amount}). */
        public double weight(BotParams.Dag dag) {
            return switch (this) {
                case LOW -> dag.strength.low;
                case MID -> dag.strength.mid;
                case HIGH -> dag.strength.high;
                case FIXED -> 1.0;
            };
        }

        /** The strength named in the parameters ("low", "mid", "high"). */
        public static Strength of(String name) { return valueOf(name.toUpperCase(java.util.Locale.ROOT)); }
    }

    public Boost {
        params = params == null ? Map.of() : Map.copyOf(params);
    }

    /** A boost of {@code to[params]} by {@code strength} x the importance of {@code from}. */
    public static Boost of(GoalId from, String to, Map<String, String> params, Strength strength, String note) {
        if (strength == Strength.FIXED) throw new IllegalArgumentException("A FIXED boost carries an amount: Boost.fixed");
        return new Boost(from, to, params, strength, 0, note, null);
    }

    /** The v2 adapter: {@code amount} of importance added to the unparameterized goal {@code to}. */
    public static Boost fixed(GoalId from, String to, double amount, String note) { return fixed(from, to, Map.of(), amount, note); }

    /** The v2 adapter with parameters for the receiver (an amount of Aquas asked for, with no importance: {@code amount} 0). */
    public static Boost fixed(GoalId from, String to, Map<String, String> params, double amount, String note) {
        return new Boost(from, to, params, Strength.FIXED, amount, note, null);
    }

    /** This boost carrying {@code payload} (the plan behind it). */
    public Boost with(Object payload) { return new Boost(from, to, params, strength, amount, note, payload); }

    /** The id of the receiving instance when its identity is all of its parameters. */
    public GoalId target() { return GoalId.of(to, params); }

    public boolean fixed() { return strength == Strength.FIXED; }
}
