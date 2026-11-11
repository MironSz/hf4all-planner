package com.hf4all.game.bot;

import com.hf4all.planner.api.MultiLegResponse;
import com.hf4all.planner.api.PathNode;
import com.hf4all.planner.api.TraverseResponse;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The answer of one route query: the planner's tree, flattened into arrays (memory-01, change 175: a node in 14 ints, its Space and its parent's
 * index, about 64 bytes instead of the ~300 of a {@link PathNode} indexed in two {@code HashMap}s of boxed ids), with the best route to any
 * endpoint on demand. The route caches of {@link GoalContext} hold up to {@code planner.routeCacheNodes} of these nodes per seat.
 */
public final class Routes {

    /** The ints of a node in {@link #data}: the fields of its {@link PathNode} but its Space and its children. */
    private static final int ID = 0, FUEL_LEFT = 1, FUEL_SPENT = 2, REMAIN_NUM = 3, REMAIN_DEN = 4, SPENT_NUM = 5, SPENT_DEN = 6, WET = 7, JETTISON = 8,
            AFTERBURN = 9, TURNS = 10, HAZARDS = 11, WORST_RAD = 12, ENGINE = 13, STRIDE = 14;

    public final RoutePlanner.Query query;
    /** The tree's nodes in pre-order (the root at 0): their Spaces, their parents' indexes (-1 for the root) and their fields ({@link #STRIDE} a node). */
    private final String[] nodeIds;
    private final int[] parent;
    private final int[] data;
    /** The planner's endpoints: per Space the indexes of the nodes that end a Pareto route there, in the planner's order (null = none answered). */
    private final Map<String, int[]> endpoints;
    private final String status;
    /** Only the routes that burn at most this many fuel steps are answered ({@link #withFuel}); the search's own budget when unbounded. */
    private final int maxFuel;
    /** The answer holds this one target only ({@link RoutePlanner#routesTo}); null when it holds every endpoint. */
    private final String target;
    /** {@link #shutAt} by departure position, kept with the searched answer (shared by its views). */
    private final Map<Integer, Boolean> shut;
    /** Change 232: only the routes that enter no aerobrake hazard ({@link #withoutAerobrake}). */
    private final boolean noAero;
    private Set<String> reachable;

    Routes(RoutePlanner.Query query, TraverseResponse response) { this(query, response, null); }

    private Routes(RoutePlanner.Query query, TraverseResponse response, String target) {
        this.query = query;
        this.status = response.status();
        this.maxFuel = Integer.MAX_VALUE;
        this.target = target;
        this.shut = new HashMap<>();
        this.noAero = false;
        List<PathNode> order = new ArrayList<>();
        List<Integer> parents = new ArrayList<>();
        if (response.tree() != null) {
            Deque<PathNode> todo = new ArrayDeque<>();
            Deque<Integer> todoParent = new ArrayDeque<>();
            todo.push(response.tree());
            todoParent.push(-1);
            while (!todo.isEmpty()) {
                PathNode n = todo.pop();
                int at = order.size();
                order.add(n);
                parents.add(todoParent.pop());
                List<PathNode> children = n.children();
                for (int i = children.size() - 1; i >= 0; i--) { todo.push(children.get(i)); todoParent.push(at); }
            }
        }
        int count = order.size();
        this.nodeIds = new String[count];
        this.parent = new int[count];
        this.data = new int[count * STRIDE];
        Map<Integer, Integer> indexOf = new HashMap<>(Math.max(16, count * 2));
        for (int i = 0; i < count; i++) {
            PathNode n = order.get(i);
            nodeIds[i] = n.nodeId();
            parent[i] = parents.get(i);
            int b = i * STRIDE;
            data[b + ID] = n.id();
            data[b + FUEL_LEFT] = n.fuelStepsRemaining();
            data[b + FUEL_SPENT] = n.fuelSpent();
            data[b + REMAIN_NUM] = n.fuelRemainingNum();
            data[b + REMAIN_DEN] = n.fuelRemainingDen();
            data[b + SPENT_NUM] = n.fuelSpentNum();
            data[b + SPENT_DEN] = n.fuelSpentDen();
            data[b + WET] = n.wetMass();
            data[b + JETTISON] = n.jettisonedHere();
            data[b + AFTERBURN] = n.afterburnedHere();
            data[b + TURNS] = n.turns();
            data[b + HAZARDS] = n.hazards();
            data[b + WORST_RAD] = n.worstRadRoll();
            data[b + ENGINE] = n.engineIndex();
            indexOf.putIfAbsent(n.id(), i);
        }
        if (response.endpoints() == null) this.endpoints = null;
        else {
            Map<String, int[]> ends = new LinkedHashMap<>(Math.max(4, response.endpoints().size() * 2));
            for (Map.Entry<String, List<Integer>> e : response.endpoints().entrySet()) {
                int[] idx = new int[e.getValue().size()];
                for (int i = 0; i < idx.length; i++) idx[i] = indexOf.getOrDefault(e.getValue().get(i), -1);
                ends.put(e.getKey(), idx);
            }
            this.endpoints = ends;
        }
    }

    /** The nodes of the answer's route tree (at least 1): the weight of the answer in the route cache ({@code GoalContext}, about 64 bytes a node). */
    public int size() { return Math.max(1, nodeIds.length); }

    /** The planner's node at index {@code i}, as it was in the tree (without its children). */
    private PathNode node(int i) {
        int b = i * STRIDE;
        return new PathNode(data[b + ID], nodeIds[i], data[b + FUEL_LEFT], data[b + FUEL_SPENT], data[b + REMAIN_NUM], data[b + REMAIN_DEN],
                data[b + SPENT_NUM], data[b + SPENT_DEN], data[b + WET], data[b + JETTISON], data[b + AFTERBURN], data[b + TURNS], data[b + HAZARDS],
                data[b + WORST_RAD], data[b + ENGINE]);
    }

    /**
     * Would a craft leaving at Sunspot position {@code cyclePos} meet a season gate shut where this answer's search ({@code query.cyclePos},
     * the first year of the season) went through: a Space of the tree reached in Turn t is a Venus flyby (H8c, blue only) or a Synodic Comet
     * (B7h) open in the search's year of Turn t and shut in the real one. Then the answer is no answer for that departure (sim-vs-real 03).
     */
    public boolean shutAt(int cyclePos) {
        int pos = ((cyclePos % 12) + 12) % 12;
        if (pos == query.cyclePos()) return false;
        return shut.computeIfAbsent(pos, p -> {
            for (int i = 0; i < nodeIds.length; i++) {
                int turns = data[i * STRIDE + TURNS];
                if (GoalContext.gateShut(nodeIds[i], p + turns - 1) && !GoalContext.gateShut(nodeIds[i], query.cyclePos() + turns - 1)) return true;
            }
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

    private Routes(Routes base, int maxFuel) { this(base, maxFuel, base.noAero); }

    private Routes(Routes base, int maxFuel, boolean noAero) {
        this.noAero = noAero;
        this.query = base.query;
        this.nodeIds = base.nodeIds;
        this.parent = base.parent;
        this.data = base.data;
        this.endpoints = base.endpoints;
        this.status = base.status;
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

    /**
     * Change 232 (colonists-02): these routes for a craft that may not enter an aerobrake hazard - a Colonist aboard with the noAerobrake
     * icon (2C4; {@code RocketKit.noAerobrake}). The planner tells no aerobrake from a crash hazard, so the routes that enter a Space whose
     * hazard is an aerobrake ({@code GameMap.Node.haz} "aero") are dropped; a Space reached only through one is out of reach.
     */
    public Routes withoutAerobrake() { return noAero ? this : new Routes(this, maxFuel, true); }

    /** Does the route from the root to node {@code id} enter an aerobrake hazard (the start not counted)? */
    private boolean entersAero(int id) {
        var map = com.hf4all.game.data.GameData.get().map;
        for (int x = id; x >= 0 && parent[x] >= 0; x = parent[x]) {
            if (nodeIds[x].equals(nodeIds[parent[x]])) continue;
            var n = map.node(nodeIds[x]);
            if (n != null && "aero".equals(n.haz)) return true;
        }
        return false;
    }

    /** The Spaces a move can end at (endpoint keys of the planner), within the fuel bound. */
    public Set<String> reachable() {
        if (RouteStats.ON && target == null) RouteStats.scanned(query);
        if (endpoints == null) return Set.of();
        if (maxFuel == Integer.MAX_VALUE && !noAero) return java.util.Collections.unmodifiableSet(endpoints.keySet());
        if (reachable == null) {
            Set<String> out = new java.util.TreeSet<>();
            for (String node : endpoints.keySet()) if (!all(node).isEmpty()) out.add(node);
            reachable = out;
        }
        return reachable;
    }

    public boolean reaches(String node) { if (RouteStats.ON && target == null) RouteStats.read(query, node, endpoints == null || !endpoints.containsKey(node)); return maxFuel == Integer.MAX_VALUE && !noAero ? endpoints != null && endpoints.containsKey(node) : reachable().contains(node); }

    /** Every Pareto route to {@code node}. */
    public List<RoutePlan> all(String node) {
        List<RoutePlan> out = new ArrayList<>();
        int[] ids = endpoints == null ? null : endpoints.get(node);
        if (RouteStats.ON && target == null) RouteStats.read(query, node, ids == null);
        if (ids == null) return out;
        for (int id : ids) {
            if (id < 0 || parent[id] < 0) continue; // not in the tree, or the start alone
            if (noAero && entersAero(id)) continue; // change 232
            List<PathNode> path = new ArrayList<>();
            for (int x = id; x >= 0; x = parent[x]) path.add(node(x));
            java.util.Collections.reverse(path);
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

    public String status() { return status; }
}
