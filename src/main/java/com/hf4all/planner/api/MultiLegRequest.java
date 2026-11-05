package com.hf4all.planner.api;

import java.util.List;

/**
 * Request of {@code POST /api/traverse-legs}: one craft flown from {@code startNodeId} through the
 * {@code legs} in order. {@code engines}, {@code dryMass}, {@code fuelSteps}, {@code allowFuelJettison}
 * and {@code startingYear} mean what they mean in {@link TraverseRequest}, for the start of the flight.
 */
public record MultiLegRequest(
    String startNodeId,
    List<EngineSpec> engines,
    int dryMass,
    int fuelSteps,
    boolean allowFuelJettison,
    int startingYear,
    List<Leg> legs
) {
    /**
     * One leg: fly to {@code toNodeId} on any of {@code engineIndices} (into the request's {@code engines},
     * so a sail lost on one leg stays lost on the next), end the movement there and gain
     * ({@code massChange > 0}) or lose ({@code < 0}) Dry Mass, both chits moving along the red line
     * (HF4A F2b). The next leg starts on the next Turn. A first leg to the start needs no engines and no
     * Turn: it is only the mass change.
     */
    public record Leg(String toNodeId, List<Integer> engineIndices, int massChange) {}
}
