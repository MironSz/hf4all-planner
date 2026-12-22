package com.hf4all.game.bot.portfolio;

import com.hf4all.game.bot.GameOps;
import com.hf4all.game.model.GameState;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * Layer 3b: Core unit of high-level decision making — a concrete multi-turn Project.
 *
 * <p>Unlike loose goals that bid on isolated actions, an {@code MpcProject} encapsulates:
 * <ul>
 *   <li>an end-to-end verified execution step (for the current turn) and estimated ETA to completion,</li>
 *   <li>hard resource reservations (spacecraft slots, card IDs/UIDs, Aquas, cubes),</li>
 *   <li>a unified VP-equivalent ROI score ({@link #roi(ShadowPrices)}),</li>
 *   <li>a milestone fingerprint for the Stall Guard,</li>
 *   <li>optional piggyback composition ({@link Kind#BUNDLE}).</li>
 * </ul>
 */
public final class MpcProject {

    public enum Kind {
        RECOVER,
        HOME_BERNAL,
        FACTORY,
        CONTRACT,
        GW_TW,
        SHIP_UPGRADE,
        DIRTSIDE_LAB,
        FREIGHTER,
        ELEVATOR,
        COLONY_IMPLANT,
        FUTURE,
        ENDGAME,
        BUNDLE
    }

    public enum PriorityClass { EMERGENCY, PRIMARY, BACKGROUND }

    /**
     * Executable step for the current turn (run against {@link GameOps}, either {@code Simulator} during
     * validation or real {@code GameChannel} during execution). Returns whether any progress command succeeded.
     */
    @FunctionalInterface
    public interface TurnExecutor {
        boolean execute(GameOps ops);
    }

    private final String id;
    private final Kind kind;
    private final PriorityClass priorityClass;
    private final String label;
    private final String targetNode;

    private final Set<String> requiredSlots;
    private final Set<String> reservedCards;
    private final Set<Integer> reservedUids;
    private final int reservedAquas;
    private final int reservedCubes;

    private final double vpGain;
    private final double capabilityGain;
    private final double riskCost;
    private final int etaTurns;
    private final int opsNeeded;
    private final boolean usesOperationThisTurn;

    private final TurnExecutor turnExecutor;
    private final Function<GameState, String> milestoneFn;

    public MpcProject(
            String id, Kind kind, PriorityClass priorityClass, String label, String targetNode,
            Set<String> requiredSlots, Set<String> reservedCards, Set<Integer> reservedUids,
            int reservedAquas, int reservedCubes,
            double vpGain, double capabilityGain, double riskCost,
            int etaTurns, int opsNeeded, boolean usesOperationThisTurn,
            TurnExecutor turnExecutor, Function<GameState, String> milestoneFn) {
        this.id = id;
        this.kind = kind;
        this.priorityClass = priorityClass;
        this.label = label;
        this.targetNode = targetNode;
        this.requiredSlots = Collections.unmodifiableSet(requiredSlots);
        this.reservedCards = Collections.unmodifiableSet(reservedCards);
        this.reservedUids = Collections.unmodifiableSet(reservedUids);
        this.reservedAquas = Math.max(0, reservedAquas);
        this.reservedCubes = Math.max(0, reservedCubes);
        this.vpGain = vpGain;
        this.capabilityGain = capabilityGain;
        this.riskCost = Math.max(0.0, riskCost);
        this.etaTurns = Math.max(1, etaTurns);
        this.opsNeeded = Math.max(0, opsNeeded);
        this.usesOperationThisTurn = usesOperationThisTurn;
        this.turnExecutor = turnExecutor;
        this.milestoneFn = milestoneFn;
    }

    public String id() { return id; }
    public Kind kind() { return kind; }
    public PriorityClass priorityClass() { return priorityClass; }
    public String label() { return label; }
    public String targetNode() { return targetNode; }
    public Set<String> requiredSlots() { return requiredSlots; }
    public Set<String> reservedCards() { return reservedCards; }
    public Set<Integer> reservedUids() { return reservedUids; }
    public int reservedAquas() { return reservedAquas; }
    public int reservedCubes() { return reservedCubes; }
    public double vpGain() { return vpGain; }
    public double capabilityGain() { return capabilityGain; }
    public double riskCost() { return riskCost; }
    public int etaTurns() { return etaTurns; }
    public int opsNeeded() { return opsNeeded; }
    public boolean usesOperationThisTurn() { return usesOperationThisTurn; }
    public TurnExecutor executor() { return turnExecutor; }

    public String milestone(GameState g) {
        return milestoneFn == null ? "" : milestoneFn.apply(g);
    }

    /** Net VP-equivalent value divided by Cost-of-Delay (weighted ETA + Operations). */
    public double roi(ShadowPrices prices) {
        if (priorityClass == PriorityClass.EMERGENCY) return 1000.0 + vpGain;
        double net = vpGain + capabilityGain - riskCost;
        if (net <= 0.0) return net;
        double denom = Math.max(1.0, etaTurns * 0.70 + opsNeeded * 0.55);
        // Urgency boost if project barely fits before endgame
        int slack = prices.regime().yearsLeft - etaTurns;
        if (slack < 0) return -100.0; // cannot finish before game ends
        double urgency = slack <= 3 ? 1.25 : 1.0;
        return (net / denom) * urgency;
    }

    public String summary(ShadowPrices prices) {
        return String.format(java.util.Locale.ROOT, "%s [%s] roi=%.2f (vp=%.1f cap=%.1f risk=%.1f eta=%dT ops=%d aqua=%d) %s",
                id, priorityClass, roi(prices), vpGain, capabilityGain, riskCost, etaTurns, opsNeeded, reservedAquas, label);
    }
}
