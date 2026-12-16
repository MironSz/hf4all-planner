package com.hf4all.game.bot;

import com.hf4all.game.model.GameState;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * The importances of the goals in one position: one propagation over the goal DAG (BOT-KONCEPCJA-3, section 2), run once
 * per decision of the {@link GoalPlanner}.
 *
 * <pre>
 *   imp(g)  = (max(0, own(g)) + min(dag.boostCap × max_source imp(from), Σ_source max_boost weight(strength) × imp(from))) / S
 *   own(g)  = g.importance(position)
 *   S       = Σ over the goals taking part of the numerator     (the importances of a decision sum to 1, section 7a)
 * </pre>
 * The cap is a share of the strongest parent's importance (a goal boosted by several sources may rise above any one of them, by
 * {@code dag.boostCap - 1} of the strongest at most). The division by {@code S} makes the importances of a decision a unit sum, so
 * the planner's constants are relative: the continuation bonus a share of the continued goal's own importance
 * ({@code planner.continuationBonus}), the never-wait floor of the decision's largest importance, the stuck bonus of the stuck
 * goal's importance (both in {@link GoalPlanner}).
 * The goals are visited in the order of the {@link BoostGraph} (layer, then topological), so a source's importance is final
 * before its boosts are read. Boosts to the same receiver are merged per source goal name by {@code max} (two instances
 * of one goal, or two boosts of one goal, count once) and summed over the different source names, then capped. A receiver
 * that {@linkplain Goal#satisfies satisfies} the parameters drops the boost; a boost to an inactive or unknown goal is dropped.
 * A boost of a parameterized goal creates (or keeps alive) its instance in the {@link GoalRegistry} (named by the factory's
 * {@link GoalFactory#identity}); only the instances boosted in this position take part. Before its importance is read,
 * every goal taking part gets its accepted boosts ({@link Goal#receive}). The planner's continuation bonus is added last and does not propagate.
 * <p>
 * One owner per cost (BOT-KONCEPCJA-3, section 2): a capability goal prices the steps it asks of the leaves (the cards, the
 * boost, the flight). A leaf of no own importance boosted by a capability goal is that capability's <em>executor</em>
 * ({@link #executor}): it proposes and its importance is read as usual, but the planner does not count its distance gain - the
 * capability's own distance already moves by the same step. A capability boosted by another keeps its gain: it is the
 * specialist that prices its part (the support chain of a Bernal kit).
 */
public final class Importances {

    /** The importance of one goal split by source: own, every source goal name, the continuation bonus. */
    public record Entry(String id, double own, Map<String, Double> bySource, boolean capped, double continuation, double total, boolean executor) {

        /** "acquire-card[deck=reactor]: 2.1 = own 0 + factory-kit 1.5 + good-rocket 0.6" (cap and continuation when present). */
        public String line() {
            StringBuilder b = new StringBuilder(id).append(": ").append(num(total)).append(" = own ").append(num(own));
            for (Map.Entry<String, Double> e : bySource.entrySet()) b.append(" + ").append(e.getKey()).append(' ').append(num(e.getValue()));
            if (capped) b.append(" (boosts capped)");
            if (continuation != 0) b.append(" + continuation ").append(num(continuation));
            if (executor) b.append(" (executor: its gain is priced by the capability)");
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
    /** Per goal id, the ids of the goals whose boost it accepted in this position. */
    private final Map<String, Set<String>> sources = new HashMap<>();
    /** The sum the propagated importances were divided by ({@link #toUnitSum}); 1 when it was 0. */
    private double unitSum = 1;

    private Importances() {}

    /** {@code ids} and every goal above them: the goals that boosted them, and those that boosted those. */
    public Set<String> withSources(Set<String> ids) {
        Set<String> out = new HashSet<>(ids);
        List<String> open = new ArrayList<>(ids);
        while (!open.isEmpty()) for (String from : sources.getOrDefault(open.remove(open.size() - 1), Set.of())) if (out.add(from)) open.add(from);
        return out;
    }

    /** The sum of the propagated importances before the division (the raw scale of this decision; the log's "importance sum"). */
    public double unitSum() { return unitSum; }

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

    /** Is goal {@code id} an executor (a leaf of no own importance boosted by a capability goal that prices its step)? */
    public boolean executor(String id) {
        Entry e = entries.get(id);
        return e != null && e.executor();
    }

    /** The boosts arriving at one receiver: per source goal name the largest. */
    private static final class Incoming {
        final Map<String, Double> weighted = new LinkedHashMap<>();
        /** Every accepted boost in the order of arrival, for {@link Goal#receive}. */
        final List<Boost> accepted = new ArrayList<>();
        /** A capability goal (layer 2) is among the sources. */
        boolean fromCapability;
        /** The importance of the strongest source (the cap is a share of it). */
        double maxSource;
    }

    /**
     * Propagate over {@code active} (the active goals of the bot's list) in position {@code g}: see the class comment.
     * {@code lastGoal} gets {@code continuation} x its own (unit-sum) importance on top (0 = none).
     */
    public static Importances propagate(GameState g, int me, List<Goal> active, Goal lastGoal, double continuation,
                                        BoostGraph graph, GoalRegistry registry, BotParams.Dag dag, GoalContext ctx) {
        Importances out = new Importances();
        Map<String, Goal> byName = new HashMap<>();
        for (Goal goal : active) byName.put(goal.name(), goal);
        Map<String, Incoming> incoming = new HashMap<>();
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
            for (Boost b : goal.boosts(g, me, ctx)) {
                if (!graph.declared(goal.name(), b.to())) throw new IllegalStateException("Undeclared boost " + goal.id() + " -> " + b.to() + " (Goal.boostsTo)");
                Goal to = byName.get(b.to());
                if (to != null && registry.knows(b.to()) && !registry.idOf(b.to(), b.params()).toString().equals(to.id())) to = null; // another instance than the listed one
                if (to == null && registry.knows(b.to())) {
                    GoalId id = registry.idOf(b.to(), b.params());
                    to = instances.get(id.toString());
                    if (to == null) {
                        Goal inst = registry.obtain(b.to(), b.params());
                        inst.begin(ctx);
                        if (!inst.active(g, me) || inst.satisfiedBy(g, me, b)) continue;
                        to = inst;
                        instances.put(id.toString(), inst);
                        registry.boosted(inst);
                        boostedInstances.add(inst);
                        seq.put(inst, seq.size());
                        queue.add(inst);
                    }
                }
                if (to == null) continue; // a goal this bot does not have, or an inactive one
                if (to.satisfiedBy(g, me, b)) continue;
                if (out.entries.containsKey(to.id())) throw new IllegalStateException("Boost " + goal.id() + " -> " + to.id() + " against the propagation order");
                Incoming in = incoming.computeIfAbsent(to.id(), k -> new Incoming());
                in.weighted.merge(goal.name(), b.strength().weight(dag) * e.total(), Math::max);
                in.maxSource = Math.max(in.maxSource, e.total());
                in.accepted.add(b);
                out.sources.computeIfAbsent(to.id(), k -> new HashSet<>()).add(goal.id());
                if (goal.layer() == Goal.CAPABILITY) in.fromCapability = true;
            }
        }
        out.goals.addAll(active);
        boostedInstances.sort((a, b) -> Integer.compare(graph.rank(a.name()), graph.rank(b.name())));
        out.goals.addAll(boostedInstances);
        out.toUnitSum();
        if (lastGoal != null && continuation > 0 && out.entries.containsKey(lastGoal.id())) {
            Entry e = out.entries.get(lastGoal.id());
            double bonus = continuation * e.total();
            out.entries.put(e.id(), new Entry(e.id(), e.own(), e.bySource(), e.capped(), bonus, e.total() + bonus, e.executor()));
        }
        return out;
    }

    /** Every importance divided by their sum over the goals taking part (nothing when the sum is 0). */
    private void toUnitSum() {
        double sum = 0;
        for (Goal goal : goals) sum += entries.get(goal.id()).total();
        if (sum <= 0) return;
        unitSum = sum;
        for (Goal goal : goals) {
            Entry e = entries.get(goal.id());
            Map<String, Double> split = new LinkedHashMap<>();
            for (Map.Entry<String, Double> w : e.bySource().entrySet()) split.put(w.getKey(), w.getValue() / sum);
            entries.put(e.id(), new Entry(e.id(), e.own() / sum, split, e.capped(), 0, e.total() / sum, e.executor()));
        }
    }

    /**
     * FW-07: while a project plan is built, only these goals have an importance of their own; the others weigh only what the project's
     * goals ask of them (the boosts). Null: every goal its own.
     */
    static final ThreadLocal<java.util.Set<String>> OWN_ONLY = new ThreadLocal<>();

    /** The importance of one goal from its own formula and what arrived ({@code share}: the cap as a share of the strongest source). */
    private static Entry entry(GameState g, int me, Goal goal, Incoming in, double share) {
        java.util.Set<String> only = OWN_ONLY.get();
        double own = only != null && !only.contains(goal.id()) ? 0 : Math.max(0, goal.importance(g, me));
        double total = own;
        Map<String, Double> split = new LinkedHashMap<>();
        boolean capped = false;
        if (in != null) {
            double cap = share * in.maxSource;
            double sum = 0;
            for (double v : in.weighted.values()) sum += v;
            if (sum > 0) {
                capped = sum > cap;
                double scale = capped ? cap / sum : 1;
                total += Math.min(cap, sum);
                for (Map.Entry<String, Double> w : in.weighted.entrySet()) split.merge(w.getKey(), w.getValue() * scale, Double::sum);
            }
        }
        return new Entry(goal.id(), own, split, capped, 0, total, goal.isLeaf() && own == 0 && in != null && in.fromCapability);
    }
}
