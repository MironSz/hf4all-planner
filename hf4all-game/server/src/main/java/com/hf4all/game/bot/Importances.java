package com.hf4all.game.bot;

import com.hf4all.game.model.GameState;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * The importances of the goals in one position: one propagation over the goal DAG (BOT-KONCEPCJA-3, section 2), run once
 * per decision of the {@link GoalPlanner}.
 *
 * <pre>
 *   imp(g)  = max(0, own(g)) + Σ fixed(g) + min(dag.boostCap, Σ_source max_boost weight(strength) × imp(from))
 *   own(g)  = g.importance(position)
 *   fixed   = the v2 adapters' absolute boosts ({@link Boost.Strength#FIXED}), summed in the order of the goal list
 * </pre>
 * The goals are visited in the order of the {@link BoostGraph} (layer, then topological), so a source's importance is final
 * before its boosts are read. Boosts to the same receiver are merged per source goal name by {@code max} (two instances
 * of one goal, or two boosts of one goal, count once) and summed over the different source names, then capped. A receiver
 * that {@linkplain Goal#satisfies satisfies} the parameters drops the boost; a boost to an inactive or unknown goal is dropped.
 * A boost of a parameterized goal creates (or keeps alive) its instance in the {@link GoalRegistry} (named by the factory's
 * {@link GoalFactory#identity}); only the instances boosted in this position take part. Before its importance is read,
 * every goal taking part gets its accepted boosts ({@link Goal#receive}). The planner's continuation bonus is added last and does not propagate.
 */
public final class Importances {

    /** The importance of one goal split by source: own, every source goal name, the continuation bonus. */
    public record Entry(String id, double own, Map<String, Double> bySource, boolean capped, double continuation, double total) {

        /** "acquire-card[deck=reactor]: 2.1 = own 0 + factory-kit 1.5 + good-rocket 0.6" (cap and continuation when present). */
        public String line() {
            StringBuilder b = new StringBuilder(id).append(": ").append(num(total)).append(" = own ").append(num(own));
            for (Map.Entry<String, Double> e : bySource.entrySet()) b.append(" + ").append(e.getKey()).append(' ').append(num(e.getValue()));
            if (capped) b.append(" (boosts capped)");
            if (continuation != 0) b.append(" + continuation ").append(num(continuation));
            return b.toString();
        }
    }

    /** A number with at most three decimals, without trailing zeros. */
    static String num(double v) {
        String s = String.format(Locale.ROOT, "%.3f", v);
        s = s.contains(".") ? s.replaceAll("0+$", "").replaceAll("\\.$", "") : s;
        return s.equals("-0") ? "0" : s;
    }

    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private final List<Goal> goals = new ArrayList<>();

    private Importances() {}

    /** The importance of every goal taking part, by id. */
    public Map<String, Double> values() {
        Map<String, Double> out = new LinkedHashMap<>();
        for (Goal g : goals) out.put(g.id(), entries.get(g.id()).total());
        return out;
    }

    /** The goals taking part: the active goals of the list in its order, then the boosted instances in propagation order. */
    public List<Goal> goals() { return Collections.unmodifiableList(goals); }

    /** The split of every goal's importance, in the order of {@link #goals()}. */
    public List<Entry> entries() {
        List<Entry> out = new ArrayList<>();
        for (Goal g : goals) out.add(entries.get(g.id()));
        return out;
    }

    public Entry entry(String id) { return entries.get(id); }

    /** The boosts arriving at one receiver: per source goal name the largest, fixed and weighted apart. */
    private static final class Incoming {
        final Map<String, Double> fixed = new LinkedHashMap<>();
        final Map<String, Double> weighted = new LinkedHashMap<>();
        /** Every accepted boost in the order of arrival, for {@link Goal#receive}. */
        final List<Boost> accepted = new ArrayList<>();
    }

    /**
     * Propagate over {@code active} (the active goals of the bot's list) in position {@code g}: see the class comment.
     * {@code lastGoal} gets {@code continuation} on top (0 = none).
     */
    public static Importances propagate(GameState g, int me, List<Goal> active, Goal lastGoal, double continuation,
                                        BoostGraph graph, GoalRegistry registry, BotParams.Dag dag, GoalContext ctx) {
        Importances out = new Importances();
        Map<String, Goal> byName = new HashMap<>();
        for (Goal goal : active) byName.put(goal.name(), goal);
        Map<String, Incoming> incoming = new HashMap<>();
        Map<String, List<Boost>> outgoing = new HashMap<>();
        // The fixed boosts first, in the order of the list: they read no propagated importance (v2 summed them so).
        for (Goal goal : active) {
            List<Boost> bs = goal.boosts(g, me, ctx);
            outgoing.put(goal.id(), bs);
            for (Boost b : bs) {
                if (!b.fixed()) continue;
                Goal to = byName.get(b.to());
                if (to == null || to == goal || to.satisfies(g, me, b.params())) continue;
                Incoming in = incoming.computeIfAbsent(to.id(), k -> new Incoming());
                in.fixed.merge(goal.name(), b.amount(), Math::max);
                in.accepted.add(b);
            }
        }
        Map<Goal, Integer> seq = new HashMap<>();
        PriorityQueue<Goal> queue = new PriorityQueue<>((a, b) -> {
            int c = Integer.compare(graph.rank(a.name()), graph.rank(b.name()));
            return c != 0 ? c : Integer.compare(seq.get(a), seq.get(b));
        });
        for (Goal goal : active) { seq.put(goal, seq.size()); queue.add(goal); }
        Map<String, Goal> instances = new HashMap<>();
        List<Goal> boostedInstances = new ArrayList<>();
        while (!queue.isEmpty()) {
            Goal goal = queue.poll();
            Incoming arrived = incoming.get(goal.id());
            goal.receive(g, me, arrived == null ? List.of() : arrived.accepted);
            Entry e = entry(g, me, goal, incoming.get(goal.id()), dag.boostCap);
            out.entries.put(goal.id(), e);
            List<Boost> bs = outgoing.containsKey(goal.id()) ? outgoing.get(goal.id()) : goal.boosts(g, me, ctx);
            for (Boost b : bs) {
                if (b.fixed()) {
                    if (outgoing.containsKey(goal.id())) continue; // routed above
                    throw new IllegalStateException("A FIXED boost from the instance " + goal.id() + ": FIXED boosts are the v2 adapters of the goal list");
                }
                if (!graph.declared(goal.name(), b.to())) throw new IllegalStateException("Undeclared boost " + goal.id() + " -> " + b.to() + " (Goal.boostsTo)");
                Goal to = byName.get(b.to());
                if (to == null && registry.knows(b.to())) {
                    GoalId id = registry.idOf(b.to(), b.params());
                    to = instances.get(id.toString());
                    if (to == null) {
                        Goal inst = registry.obtain(b.to(), b.params());
                        inst.begin(ctx);
                        if (!inst.active(g, me) || inst.satisfies(g, me, b.params())) continue;
                        to = inst;
                        instances.put(id.toString(), inst);
                        registry.boosted(inst);
                        boostedInstances.add(inst);
                        seq.put(inst, seq.size());
                        queue.add(inst);
                    }
                }
                if (to == null) continue; // a goal this bot does not have, or an inactive one
                if (to.satisfies(g, me, b.params())) continue;
                if (out.entries.containsKey(to.id())) throw new IllegalStateException("Boost " + goal.id() + " -> " + to.id() + " against the propagation order");
                Incoming in = incoming.computeIfAbsent(to.id(), k -> new Incoming());
                in.weighted.merge(goal.name(), b.strength().weight(dag) * e.total(), Math::max);
                in.accepted.add(b);
            }
        }
        out.goals.addAll(active);
        boostedInstances.sort((a, b) -> Integer.compare(graph.rank(a.name()), graph.rank(b.name())));
        out.goals.addAll(boostedInstances);
        if (lastGoal != null && continuation > 0 && out.entries.containsKey(lastGoal.id())) {
            Entry e = out.entries.get(lastGoal.id());
            out.entries.put(e.id(), new Entry(e.id(), e.own(), e.bySource(), e.capped(), continuation, e.total() + continuation));
        }
        return out;
    }

    /** The importance of one goal from its own formula and what arrived. */
    private static Entry entry(GameState g, int me, Goal goal, Incoming in, double cap) {
        double own = Math.max(0, goal.importance(g, me));
        double total = own;
        Map<String, Double> split = new LinkedHashMap<>();
        boolean capped = false;
        if (in != null) {
            for (Map.Entry<String, Double> f : in.fixed.entrySet()) {
                total += f.getValue();
                split.merge(f.getKey(), f.getValue(), Double::sum);
            }
            double sum = 0;
            for (double v : in.weighted.values()) sum += v;
            if (sum > 0) {
                capped = sum > cap;
                double scale = capped ? cap / sum : 1;
                total += Math.min(cap, sum);
                for (Map.Entry<String, Double> w : in.weighted.entrySet()) split.merge(w.getKey(), w.getValue() * scale, Double::sum);
            }
        }
        return new Entry(goal.id(), own, split, capped, 0, total);
    }
}
