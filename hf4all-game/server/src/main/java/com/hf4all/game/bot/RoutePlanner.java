package com.hf4all.game.bot;

import com.hf4all.planner.api.EngineSpec;

import java.util.List;

/**
 * The route search the bot uses (layer 6). One query = one craft configuration from one Space; the answer holds every
 * Pareto route to every reachable endpoint, so one call serves many targets. The interface is the place for a route cache
 * (targets x hubs x weight class x season) in a later stage: a caching implementation wraps {@link InProcessRoutePlanner}.
 */
public interface RoutePlanner {

    /** A craft at {@code startNode} with these engines (the planner's model, see {@link Engines}), Dry Mass, fuel steps and the Sunspot Cube position at departure. */
    record Query(String startNode, List<EngineSpec> engines, int dryMass, int fuelSteps, int cyclePos) {}

    Routes routes(Query q);

    /**
     * The routes of {@code q} to {@code target}, for a caller that reads nothing else from the answer. A planner with no such search answers
     * with everything.
     */
    default Routes routesTo(Query q, String target) { return routes(q); }
}
