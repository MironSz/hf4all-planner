package com.hf4all.game.model;

import java.util.ArrayList;
import java.util.List;

/**
 * The switches of a dry simulation ({@code GameState.sim}, transient: never part of the state JSON). A bot plans by running
 * the real engine on a copy of the game; on that copy the Event Rolls are skipped and every die comes from {@link #dice}
 * instead of the RNG, which also records the risk of the outcome it chose. Null on every real game: the engine behaves as
 * without it.
 */
public final class SimHooks {

    /** The die of a simulated roll: {@code label} is the roll's text in the log, {@code player} the rolling player (null for the table). */
    public interface DiceOverride { int d6(GameState g, String label, Integer player); }

    /** A roll the simulation passed with the best outcome: the probability it would have failed and what was at stake. */
    public record RiskEntry(String label, double pFail, String what) {}

    /** True: {@code Events.continueYear} skips the Event Roll (K2); seasons, the Sunspot Cube and seniority still advance. */
    public boolean skipEventRolls;
    /** GT-10: the Rocket's Belt Rolls are priced too ({@code planner.rocketBeltRisk}); off: only another Spacecraft's (the Rocket's craft key is null). */
    public boolean rocketBeltRisk;
    /** The source of the dice (null: the RNG as usual). */
    public DiceOverride dice;
    /** The cards the player could see when the simulation started (the top card of every deck): a goal may judge only these by their face. */
    public java.util.Set<String> visible = new java.util.HashSet<>();
    /**
     * Change 274 (sim-vs-real-09, EXP-01): the Sites (by name) whose Size Roll the simulation loses in the laser Operation it is running -
     * with their rerolls - so the Claims it wins are the ones the Operation is expected to make; null: every Size Roll is won.
     */
    public java.util.Set<String> sizeLosses;
    /** In {@link #sizeLosses}: the Operation's first Site is lost, so is its Blink Telescope re-roll (the label names no Site). */
    public static final String FIRST_SITE = "#first";
    /** The rolls of the simulation with their risk, in order. */
    public final List<RiskEntry> risks = new ArrayList<>();

    /** The probability that every recorded roll succeeds: the product of {@code 1 - pFail}. */
    /** May the player judge this card by its face: always in the real game, in a simulation only a card visible at its start. */
    public static boolean visible(GameState g, String cardId) { return g.sim == null || g.sim.visible.contains(cardId); }

    public double pSuccessAll() {
        double p = 1;
        for (RiskEntry r : risks) p *= 1 - r.pFail();
        return p;
    }
}
