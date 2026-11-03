package com.hf4all.game.bot;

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
    private final Map<Integer, PathNode> byId = new HashMap<>();
    private final Map<Integer, Integer> parent = new HashMap<>();

    Routes(RoutePlanner.Query query, TraverseResponse response) {
        this.query = query;
        this.response = response;
        if (response.tree() != null) index(response.tree(), null);
    }

    private void index(PathNode n, Integer parentId) {
        byId.put(n.id(), n);
        if (parentId != null) parent.put(n.id(), parentId);
        for (PathNode c : n.children()) index(c, n.id());
    }

    /** The Spaces a move can end at (endpoint keys of the planner). */
    public Set<String> reachable() { return response.endpoints() == null ? Set.of() : response.endpoints().keySet(); }

    public boolean reaches(String node) { return response.endpoints() != null && response.endpoints().containsKey(node); }

    /** Every Pareto route to {@code node}. */
    public List<RoutePlan> all(String node) {
        List<RoutePlan> out = new ArrayList<>();
        List<Integer> ids = response.endpoints() == null ? null : response.endpoints().get(node);
        if (ids == null) return out;
        for (int id : ids) {
            List<PathNode> path = new ArrayList<>();
            for (Integer x = id; x != null; x = parent.get(x)) path.add(0, byId.get(x));
            if (path.isEmpty() || path.size() == 1) continue;
            out.add(RoutePlan.of(path, query.engines()));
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
