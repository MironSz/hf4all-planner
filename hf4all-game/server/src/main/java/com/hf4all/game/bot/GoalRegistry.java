package com.hf4all.game.bot;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The parameterized goal instances of one bot (BOT-KONCEPCJA-3, section 2). An instance {@code name[params]} is built by
 * the {@link GoalFactory} of its name when a boost first asks for it, kept while boosts keep coming, and dropped once
 * {@code dag.instanceTtlTurns} real Turns passed without one. Boosts inside the simulation of a plan count for the real Turn
 * the plan was made in.
 */
public final class GoalRegistry {

    /** A live instance and the real Turn (a count of {@link #startTurn}) of its last boost. */
    private record Live(Goal goal, int lastBoost) {}

    private final Map<String, GoalFactory> factories = new LinkedHashMap<>();
    private final Map<GoalId, Live> instances = new LinkedHashMap<>();
    private final int ttl;
    private String turnKey = "";
    private int turn;

    /** {@code ttl}: real Turns an instance survives without a boost. */
    public GoalRegistry(int ttl) { this.ttl = ttl; }

    /** Add the factory of a parameterized goal; one per name. */
    public void register(GoalFactory f) {
        if (factories.putIfAbsent(f.name(), f) != null) throw new IllegalStateException("Two goal factories named " + f.name());
    }

    public Collection<GoalFactory> factories() { return factories.values(); }

    /** Is there a factory for goal {@code name}? */
    public boolean knows(String name) { return factories.containsKey(name); }

    /** The factory of goal {@code name}, or null. */
    public GoalFactory factory(String name) { return factories.get(name); }

    /** The id of the instance a boost of {@code name} with {@code params} goes to ({@link GoalFactory#identity}). */
    public GoalId idOf(String name, Map<String, String> params) { return GoalId.of(name, factories.get(name).identity(params)); }

    /**
     * The instance a boost of {@code name} with {@code params} goes to: the live one, else a new one from the factory - not kept
     * until {@link #boosted} (a boost the new instance already satisfies leaves nothing behind).
     */
    public Goal obtain(String name, Map<String, String> params) {
        GoalFactory f = factories.get(name);
        if (f == null) throw new IllegalStateException("No goal factory for " + name);
        Map<String, String> ident = f.identity(params);
        GoalId id = GoalId.of(name, ident);
        Live e = instances.get(id);
        if (e != null) return e.goal();
        Goal g = f.create(ident);
        if (!GoalId.of(g).equals(id) || !g.id().equals(id.toString()))
            throw new IllegalStateException("The factory of " + id.name() + " built " + g.id() + " for " + id);
        return g;
    }

    /** Instance {@code g} got a boost in the current real Turn: kept (or kept longer). */
    public void boosted(Goal g) { instances.put(GoalId.of(g), new Live(g, turn)); }

    /** A real Turn begins (a new {@code key}): instances without a boost for more than {@code ttl} Turns are dropped. */
    public void startTurn(String key) {
        if (key.equals(turnKey)) return;
        turnKey = key;
        turn++;
        instances.values().removeIf(e -> turn - e.lastBoost() > ttl);
    }

    /** The live instances in the order of their creation. */
    public List<Goal> instances() {
        List<Goal> out = new ArrayList<>();
        for (Live e : instances.values()) out.add(e.goal());
        return out;
    }
}
