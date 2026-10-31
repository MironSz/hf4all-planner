package com.hf4all.game.bot;

import java.util.Map;
import java.util.StringJoiner;
import java.util.TreeMap;

/**
 * The identity of a goal instance in the goal DAG (BOT-KONCEPCJA-3, section 2): the goal's name and its parameters in a
 * canonical string (keys sorted, {@code key=value} joined by {@code ", "}). An unparameterized goal is its name alone; a
 * parameterized one prints as {@code name[params]}, e.g. {@code acquire-card[deck=reactor, not=CX091]}.
 */
public record GoalId(String name, String params) {

    /** The id of goal {@code name} with these parameters (none: an empty map). */
    public static GoalId of(String name, Map<String, String> params) { return new GoalId(name, canonical(params)); }

    /** The id of an unparameterized goal. */
    public static GoalId of(String name) { return new GoalId(name, ""); }

    /** The id of a goal instance: its {@link Goal#name()} and {@link Goal#params()}. */
    public static GoalId of(Goal g) { return of(g.name(), g.params()); }

    /** The parameters in their canonical order: {@code key=value} by key, joined by {@code ", "}. */
    public static String canonical(Map<String, String> params) {
        if (params == null || params.isEmpty()) return "";
        StringJoiner j = new StringJoiner(", ");
        for (Map.Entry<String, String> e : new TreeMap<>(params).entrySet()) j.add(e.getKey() + "=" + e.getValue());
        return j.toString();
    }

    @Override public String toString() { return params.isEmpty() ? name : name + "[" + params + "]"; }
}
