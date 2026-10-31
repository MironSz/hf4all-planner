package com.hf4all.game.bot;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * The declared edges of the goal DAG (BOT-KONCEPCJA-3, section 1) and the order the importances are propagated in. A goal
 * (or a {@link GoalFactory}) declares the names it may boost ({@link Goal#boostsTo()}); an edge must go to the same layer or
 * a deeper one (1 strategic, 2 capability, 3 leaves), and the edges inside a layer must not close a cycle. A violation is
 * a configuration error: {@link #of} throws with the edge or the cycle named. {@link Boost.Strength#FIXED} boosts (the v2
 * adapters) are not edges of the graph: they do not read the source's propagated importance.
 *
 * <p>A goal of the list may share its name with a factory (the standing instance of a leaf that has an own importance):
 * the listed goal takes the boosts. The order: by layer; inside a layer topological (Kahn), ties in the order the goals were given.
 */
public final class BoostGraph {

    private final Map<String, Integer> rank = new HashMap<>();
    private final Map<String, Set<String>> edges = new LinkedHashMap<>();

    private BoostGraph() {}

    /** The graph of these goals and factories; throws {@link IllegalStateException} on an upward edge or a cycle. */
    public static BoostGraph of(Collection<Goal> goals, Collection<GoalFactory> factories) {
        BoostGraph g = new BoostGraph();
        Map<String, Integer> layer = new LinkedHashMap<>();
        for (Goal goal : goals) g.node(layer, goal.name(), goal.layer(), goal.boostsTo());
        for (GoalFactory f : factories) if (!listed(goals, f.name())) g.node(layer, f.name(), f.layer(), f.boostsTo());
        for (Map.Entry<String, Set<String>> e : g.edges.entrySet()) {
            int lf = layer.get(e.getKey());
            for (String to : e.getValue()) {
                Integer lt = layer.get(to);
                if (lt == null) continue; // a goal this bot does not have: its boosts are dropped
                if (to.equals(e.getKey())) throw new IllegalStateException("Cycle in the goal DAG: " + to + " -> " + to);
                if (lt < lf) throw new IllegalStateException("Boost goes up the goal DAG: " + e.getKey() + " (layer " + lf + ") -> " + to + " (layer " + lt + ")");
            }
        }
        int next = 0;
        for (int l : new TreeSet<>(layer.values())) {
            List<String> names = new ArrayList<>();
            for (Map.Entry<String, Integer> e : layer.entrySet()) if (e.getValue() == l) names.add(e.getKey());
            next = g.order(names, next);
        }
        return g;
    }

    /** A goal of the list stands for the factory of its name (a leaf with an own importance, kept without boosts). */
    private static boolean listed(Collection<Goal> goals, String name) {
        for (Goal goal : goals) if (goal.name().equals(name)) return true;
        return false;
    }

    private void node(Map<String, Integer> layer, String name, int l, Set<String> to) {
        if (layer.putIfAbsent(name, l) != null) throw new IllegalStateException("Two goals named " + name);
        edges.put(name, new LinkedHashSet<>(to));
    }

    /** Kahn's order of one layer from rank {@code next}; what is left (a cycle) is reported. */
    private int order(List<String> names, int next) {
        Set<String> in = new LinkedHashSet<>(names);
        Map<String, Integer> indeg = new HashMap<>();
        for (String n : names) indeg.put(n, 0);
        for (String n : names) for (String t : edges.get(n)) if (in.contains(t)) indeg.merge(t, 1, Integer::sum);
        List<String> left = new ArrayList<>(names);
        String free;
        while ((free = firstFree(left, indeg)) != null) {
            rank.put(free, next++);
            left.remove(free);
            for (String t : edges.get(free)) if (in.contains(t)) indeg.merge(t, -1, Integer::sum);
        }
        if (!left.isEmpty()) throw new IllegalStateException("Cycle in the goal DAG: " + cycle(new LinkedHashSet<>(left)));
        return next;
    }

    private static String firstFree(List<String> left, Map<String, Integer> indeg) {
        for (String n : left) if (indeg.get(n) == 0) return n;
        return null;
    }

    /** One cycle among {@code left} (each of them has an incoming edge from {@code left}), as "a -> b -> a". */
    private String cycle(Set<String> left) {
        Map<String, String> pred = new HashMap<>();
        for (String n : left) for (String t : edges.get(n)) if (left.contains(t)) pred.putIfAbsent(t, n);
        List<String> path = new ArrayList<>();
        String n = left.iterator().next();
        while (!path.contains(n)) { path.add(n); n = pred.get(n); }
        List<String> cyc = new ArrayList<>(path.subList(path.indexOf(n), path.size()));
        Collections.reverse(cyc);
        cyc.add(cyc.get(0));
        return String.join(" -> ", cyc);
    }

    /** The propagation rank of goal {@code name} (a goal unknown to the graph: last). */
    public int rank(String name) { return rank.getOrDefault(name, Integer.MAX_VALUE); }

    /** Did goal {@code from} declare that it boosts {@code to}? */
    public boolean declared(String from, String to) {
        Set<String> s = edges.get(from);
        return s != null && s.contains(to);
    }
}
