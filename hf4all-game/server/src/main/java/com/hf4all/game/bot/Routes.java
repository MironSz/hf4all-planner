package com.hf4all.game.bot;

import com.hf4all.planner.api.MultiLegResponse;
import com.hf4all.planner.api.PathNode;
import com.hf4all.planner.api.TraverseResponse;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The answer of one route query: the planner's tree indexed by node id, with the best route to any endpoint on demand. */
public final class Routes {

    public final RoutePlanner.Query query;
    public final TraverseResponse response;
    private final Map<Integer, PathNode> byId;
    private final Map<Integer, Integer> parent;
    /** Only the routes that burn at most this many fuel steps are answered ({@link #withFuel}); the search's own budget when unbounded. */
    private final int maxFuel;
    /** The answer holds this one target only ({@link RoutePlanner#routesTo}); null when it holds every endpoint. */
    private final String target;
    /** {@link #shutAt} by departure position, kept with the searched answer (shared by its views). */
    private final Map<Integer, Boolean> shut;
    private Set<String> reachable;

    Routes(RoutePlanner.Query query, TraverseResponse response) { this(query, response, null); }

    private Routes(RoutePlanner.Query query, TraverseResponse response, String target) {
        this.query = query;
        this.response = response;
        this.byId = new HashMap<>();
        this.parent = new HashMap<>();
        this.maxFuel = Integer.MAX_VALUE;
        this.target = target;
        this.shut = new HashMap<>();
        if (response.tree() != null) index(response.tree(), null);
    }

    /** The nodes of the answer's route tree (at least 1): the weight of the answer in the route cache ({@code GoalContext}, about 300 bytes a node). */
    public int size() { return Math.max(1, byId.size()); }

    /**
     * Would a craft leaving at Sunspot position {@code cyclePos} meet a season gate shut where this answer's search ({@code query.cyclePos},
     * the first year of the season) went through: a Space of the tree reached in Turn t is a Venus flyby (H8c, blue only) or a Synodic Comet
     * (B7h) open in the search's year of Turn t and shut in the real one. Then the answer is no answer for that departure (sim-vs-real 03).
     */
    public boolean shutAt(int cyclePos) {
        int pos = ((cyclePos % 12) + 12) % 12;
        if (pos == query.cyclePos()) return false;
        return shut.computeIfAbsent(pos, p -> {
            for (PathNode n : byId.values())
                if (GoalContext.gateShut(n.nodeId(), p + n.turns() - 1) && !GoalContext.gateShut(n.nodeId(), query.cyclePos() + n.turns() - 1)) return true;
            return false;
        });
    }

    /** The answer of a search for {@code target} alone, as the tree of a plain search: each route a branch of its own under the start. */
    static Routes toTarget(RoutePlanner.Query query, String target, MultiLegResponse res) {
        int id = 0;
        PathNode root = new PathNode(id++, query.startNode(), query.fuelSteps(), 0, query.fuelSteps(), 1, 0, 1, 0, 0, 0, 1, 0, 0, -1);
        List<Integer> ends = new ArrayList<>();
        for (MultiLegResponse.Route route : res.routes()) {
            PathNode at = root;
            for (MultiLegResponse.Leg leg : route.legs()) for (MultiLegResponse.Step s : leg.path()) {
                int spent = query.fuelSteps() - s.fuelStepsRemaining();
                PathNode next = new PathNode(id++, s.nodeId(), s.fuelStepsRemaining(), spent, s.fuelStepsRemaining(), 1, spent, 1, s.wetMass(), s.jettisonedHere(), s.afterburnedHere(), s.turn(), s.hazards(), s.worstRadRoll(), s.engineIndex());
                at.addChild(next);
                at = next;
            }
            ends.add(at.id());
        }
        return new Routes(query, new TraverseResponse(query.startNode(), root, ends.isEmpty() ? Map.of() : Map.of(target, ends), res.status()), target);
    }

    private Routes(Routes base, int maxFuel) {
        this.query = base.query;
        this.response = base.response;
        this.byId = base.byId;
        this.parent = base.parent;
        this.maxFuel = maxFuel;
        this.target = base.target;
        this.shut = base.shut;
    }

    /**
     * These routes for a craft with {@code fuel} steps aboard instead of the query's: the ones that burn no more than that (a route found for
     * a heavier load of the same weight class is feasible with a lighter one - the same thrust at the start, a lighter craft sooner;
     * {@link GoalContext#fuelBand}), each reading the fuel of that craft ({@link RoutePlan#withLessFuel}).
     */
    public Routes withFuel(int fuel) { return fuel >= query.fuelSteps() ? this : new Routes(this, fuel); }

    private void index(PathNode n, Integer parentId) {
        byId.put(n.id(), n);
        if (parentId != null) parent.put(n.id(), parentId);
        for (PathNode c : n.children()) index(c, n.id());
    }

    /** The Spaces a move can end at (endpoint keys of the planner), within the fuel bound. */
    public Set<String> reachable() {
        if (RouteStats.ON && target == null) RouteStats.scanned(query);
        if (response.endpoints() == null) return Set.of();
        if (maxFuel == Integer.MAX_VALUE) return response.endpoints().keySet();
        if (reachable == null) {
            Set<String> out = new java.util.TreeSet<>();
            for (String node : response.endpoints().keySet()) if (!all(node).isEmpty()) out.add(node);
            reachable = out;
        }
        return reachable;
    }

    public boolean reaches(String node) { if (RouteStats.ON && target == null) RouteStats.read(query, node, response.endpoints() == null || !response.endpoints().containsKey(node)); return maxFuel == Integer.MAX_VALUE ? response.endpoints() != null && response.endpoints().containsKey(node) : reachable().contains(node); }

    /** Every Pareto route to {@code node}. */
    public List<RoutePlan> all(String node) {
        List<RoutePlan> out = new ArrayList<>();
        List<Integer> ids = response.endpoints() == null ? null : response.endpoints().get(node);
        if (RouteStats.ON && target == null) RouteStats.read(query, node, ids == null);
        if (ids == null) return out;
        for (int id : ids) {
            List<PathNode> path = new ArrayList<>();
            for (Integer x = id; x != null; x = parent.get(x)) path.add(0, byId.get(x));
            if (path.isEmpty() || path.size() == 1) continue;
            RoutePlan r = RoutePlan.of(path, query.engines());
            if (r.fuelSpent <= maxFuel) out.add(maxFuel == Integer.MAX_VALUE ? r : r.withLessFuel(query.fuelSteps() - maxFuel));
        }
        return out;
    }

    /** Fewest Turns, then fewest Hazards, then the mildest worst Belt Roll, then the most fuel left. */
    public static final Comparator<RoutePlan> SAFEST_FASTEST = Comparator.comparingInt((RoutePlan r) -> r.turns).thenComparingInt(r -> r.hazards)
            .thenComparingInt(r -> r.worstBelt).thenComparing(Comparator.comparingInt((RoutePlan r) -> r.fuelLeft).reversed());

    /** The best route to {@code node} by {@code order}, or null when unreachable. */
    public RoutePlan best(String node, Comparator<RoutePlan> order) {
        RoutePlan best = null;
        for (RoutePlan r : all(node)) if (best == null || order.compare(r, best) < 0) best = r;
        return best;
    }

    public RoutePlan best(String node) { return best(node, SAFEST_FASTEST); }

    public String status() { return response.status(); }
}
