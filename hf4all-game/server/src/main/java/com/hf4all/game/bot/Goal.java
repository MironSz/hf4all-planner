package com.hf4all.game.bot;

import com.hf4all.game.model.GameState;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One goal of the bot (BOT-KONCEPCJA-2, section 1), a node of the goal DAG (BOT-KONCEPCJA-3, sections 1-2): its layer
 * (1 strategic, 2 capability, 3 leaves), the goals it boosts and, for a parameterized instance built by a
 * {@link GoalFactory}, its parameters. The {@link GoalPlanner} scores a macro-action by how much it brings the
 * active goals closer: {@code importance x (distance before - distance after)}, every distance in the VP-equivalent of
 * {@link Currency}. A goal does not simulate: its distance is a naive count from the position (missing Aquas, Turns of
 * flight, missing cards); the planner runs the engine.
 */
public interface Goal {

    /** Layer 1: strategic goals (VP; they boost, a v3 one proposes nothing). */
    int STRATEGIC = 1;
    /** Layer 2: capability goals ("it works"). */
    int CAPABILITY = 2;
    /** Layer 3: leaves, the only goals of v3 that propose macro-actions. */
    int LEAF = 3;

    /** The instance's id: {@link GoalId#toString()} of {@link #name()} and {@link #params()} ({@code name[params]}). */
    String id();

    /** The goal's name, the {@link Boost#to()} other goals boost it by (an unparameterized goal: its id). */
    default String name() { return id(); }

    /** The parameters of this instance (none for an unparameterized goal). */
    default Map<String, String> params() { return Map.of(); }

    /** The goal's layer in the DAG ({@link #STRATEGIC}, {@link #CAPABILITY}, {@link #LEAF}). */
    default int layer() { return LEAF; }

    /**
     * A leaf of the DAG: a goal that proposes macro-actions in v3. The v2 goals of the other layers still propose what no leaf
     * does yet (the Operations on the spot: anchoring, prospecting, industrializing, a Colony; transfers), BOT-KONCEPCJA-3 section 8.
     */
    default boolean isLeaf() { return layer() == LEAF; }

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

    /**
     * The instances that are alternatives to one another (flights of one stack to different places, robonauts of different ISRU)
     * share this key: one action serves them once, so the planner counts only the largest distance gain among them.
     */
    default String alternatives() { return id(); }

    /** The goal measures a resource every action draws on (the purse, room in the Hand): its change counts for every action, not only for those that serve it. */
    default boolean resource() { return false; }

    /** Only for goals without a computable distance: a hand score of the change, -10..10. */
    default double manualScore(GameState before, GameState after, MacroAction a, int me) { return 0; }

    /** The distance after a trial of an action that serves the goals {@code served} (with the goals that boost them); by default the plain distance. */
    default double distanceAfter(GameState before, GameState after, int me, java.util.Set<String> served) { return distance(after, me); }

    /** Up to {@code params.goals.maxProposals} macro-actions legal now that serve the goal. */
    default List<MacroAction> propose(GameState g, int me, GoalContext ctx) { return List.of(); }

    /**
     * The boosts this goal gives in the position: dependencies that carry a concrete need ({@link Boost}). Every non-FIXED
     * boost goes to a name declared in {@link #boostsTo()}.
     */
    default List<Boost> boosts(GameState g, int me, GoalContext ctx) { return List.of(); }

    /**
     * The boosts accepted for this goal in the position about to be scored, in the order of arrival (called once per
     * propagation, before {@link #importance}; empty when none arrived): a leaf reads the parameters outside its identity, the
     * notes and the payloads from them.
     */
    default void receive(GameState g, int me, List<Boost> boosts) {}

    /** The names this goal may boost with a weighted boost: its edges in the goal DAG, checked by {@link BoostGraph}. */
    default Set<String> boostsTo() { return Set.of(); }

    /**
     * Does the goal already satisfy a boost with these parameters ("it works": a robonaut with ISRU 3 satisfies [isru<=3]
     * and [isru<=4])? A satisfied boost is ignored.
     */
    default boolean satisfies(GameState g, int me, Map<String, String> params) { return false; }

    /**
     * {@link #satisfies} for boost {@code b}, its payload (the plan behind it) included: the propagation asks before the goal has received it. A goal whose
     * place depends on the plan reads it here (a Rocket assembled at the Bank without the Crew stands at the Bank, not at the Crew's Space).
     */
    default boolean satisfiedBy(GameState g, int me, Boost b) { return satisfies(g, me, b.params()); }

    /**
     * The goal is stuck (its distance unchanged and none of its actions taken for {@code planner.stuckTurns} Turns): choose
     * another target (Site, orbit, ship) if it keeps one. Returns whether anything changed.
     */
    default boolean retarget(GameState g, int me, GoalContext ctx) { return false; }

    /**
     * The goal waits for something it knows how to get (the Aquas of the step it chose, the Rocket on its way back): its distance
     * stands still, but it is not stuck - no re-target, no write-off bonus ({@code GoalBot.stuckCheck}).
     */
    default boolean waiting(GameState g, int me) { return false; }

    /** Called once at the start of every real Turn of ours (never in a simulation): goals that count real Turns read the position here. */
    default void realTurn(GameState g, int me) {}

    /** A short reading of where the goal stands, for the decision log at the start of a Turn (null = nothing to say). */
    default String status(GameState g, int me) { return null; }

    /** How much the goal values keeping this card (0 = not needed; the bot then may sell it, and does not bid for it). */
    default double cardValue(GameState g, int me, String cardId) { return 0; }

    /**
     * The Hand cards this goal holds: never spare, so no other goal sells or discards them ({@code AquasLeaf.spareCards}). Change 260 (the
     * user's rule of 2026-11-11: an important goal already far along hard-blocks the sale of the cards it needs - a reservation, not a price).
     */
    default java.util.Set<String> reservedCards(GameState g, int me) { return java.util.Set.of(); }

    /** The stack cards (uids) this goal holds: no write-off decommissions them ({@code WriteOffLeaf}). Change 265, as {@link #reservedCards}. */
    default java.util.Set<Integer> reservedUids(GameState g, int me) { return java.util.Set.of(); }
}
