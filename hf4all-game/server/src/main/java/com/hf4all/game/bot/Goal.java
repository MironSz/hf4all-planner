package com.hf4all.game.bot;

import com.hf4all.game.model.GameState;

import java.util.List;
import java.util.Map;

/**
 * One goal of the bot (BOT-KONCEPCJA-2, section 1). The {@link GoalPlanner} scores a macro-action by how much it brings the
 * active goals closer: {@code importance x (distance before - distance after)}, every distance in the VP-equivalent of
 * {@link Currency}. A goal does not simulate: its distance is a naive count from the position (missing Aquas, Turns of
 * flight, missing cards); the planner runs the engine.
 */
public interface Goal {

    String id();

    /** Called by the planner before every plan (and by the bot before it uses the goal outside a plan): the context with the memo. */
    default void begin(GoalContext ctx) {}

    /** Worth considering at all in this position (a goal already achieved for good, or impossible, is not). */
    boolean active(GameState g, int me);

    /** How much the goal matters now (>= 0): the goal's own formula, including its rise or fall with the years left. */
    double importance(GameState g, int me);

    /**
     * VP-equivalent still between the position and the goal done (>= 0; {@code Double.POSITIVE_INFINITY} = unreachable).
     * Monotone and consistent between positions: closer to done is smaller.
     */
    double distance(GameState g, int me);

    /** Only for goals without a computable distance: a hand score of the change, -10..10. */
    default double manualScore(GameState before, GameState after, MacroAction a, int me) { return 0; }

    /** Up to {@code params.goals.maxProposals} macro-actions legal now that serve the goal. */
    List<MacroAction> propose(GameState g, int me, GoalContext ctx);

    /** Importance this goal adds to other goals, by id: a dependency that carries a concrete need. */
    default Map<String, Double> boosts(GameState g, int me) { return Map.of(); }

    /**
     * The goal is stuck (its distance unchanged and none of its actions taken for {@code planner.stuckTurns} Turns): choose
     * another target (Site, orbit, ship) if it keeps one. Returns whether anything changed.
     */
    default boolean retarget(GameState g, int me, GoalContext ctx) { return false; }

    /**
     * The Aquas the goal waits for to take its next step (a boost it cannot pay yet), 0 when it waits for none: the research to
     * sell is proposed only while some goal waits ({@link com.hf4all.game.bot.goals.AquasGoal}).
     */
    default int aquasShort(GameState g, int me) { return 0; }

    /** A short reading of where the goal stands, for the decision log at the start of a Turn (null = nothing to say). */
    default String status(GameState g, int me) { return null; }

    /** How much the goal values keeping this card (0 = not needed; the bot then may sell it, and does not bid for it). */
    default double cardValue(GameState g, int me, String cardId) { return 0; }
}
