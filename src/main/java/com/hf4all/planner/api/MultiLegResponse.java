package com.hf4all.planner.api;

import java.util.List;

/**
 * Answer of {@code POST /api/traverse-legs}: the Pareto routes over the whole flight, on Turns, fuel left
 * after the last mass change, Hazards and the worst radiation roll, the fewest Turns first.
 *
 * <p>{@code status} is {@code "ok"} or the reason there are no routes. {@code truncated} says the search's
 * iteration cap stopped it, so a route better than the ones given may exist.
 */
public record MultiLegResponse(
    String startNodeId,
    List<Route> routes,
    String status,
    boolean truncated
) {
    /** One whole flight. {@code turns} counts as in {@link PathNode}: a flight within the first Turn has 1. */
    public record Route(int turns, int hazards, int worstRadRoll, int fuelStepsRemaining,
                        int dryMass, int wetMass, List<Leg> legs) {}

    /**
     * One leg of a route: the craft at its start, the fuel on arrival, and the craft after the mass change, which
     * starts the next leg. {@code jettisonedForRoom} is the Fuel dumped so the Cargo fits on the strip (F3a). The
     * {@code path} is empty when the craft did not move, and has a same-node step at every Turn boundary.
     */
    public record Leg(String fromNodeId, String toNodeId, int startTurn, int arrivalTurn,
                      int dryMass, int fuelStepsAtStart, int fuelStepsAtArrival,
                      int massChange, int jettisonedForRoom,
                      int dryMassAfter, int fuelStepsAfter, int wetMassAfter, List<Step> path) {}

    /** A node of a leg's path, as in {@link PathNode}; {@code turn}, {@code hazards} and {@code worstRadRoll} count from the flight's start, {@code engineIndex} is into the request's engines. */
    public record Step(String nodeId, int fuelStepsRemaining, int wetMass, int jettisonedHere, int afterburnedHere,
                       int turn, int hazards, int worstRadRoll, int engineIndex) {}
}
