package com.hf4all.game.bot;

import java.util.Map;
import java.util.Set;

/**
 * Builds the instances of one parameterized goal ({@code acquire-card[...]}, {@code flight[...]}) when a boost first asks
 * for them ({@link GoalRegistry}). The factory states the goal's layer and the goals its instances may boost, so the goal DAG
 * is checked before any instance exists ({@link BoostGraph}), and which of a boost's parameters name the instance.
 */
public interface GoalFactory {

    /** The goal's name: the {@link Boost#to()} it answers. */
    String name();

    /** The layer of every instance ({@link Goal#layer()}). */
    int layer();

    /** The goals the instances may boost ({@link Goal#boostsTo()}). */
    default Set<String> boostsTo() { return Set.of(); }

    /**
     * The parameters of a boost that name the instance it goes to (all of them by default). The others (an amount, a deadline)
     * reach the instance through {@link Goal#receive}: boosts that differ only in them go to one instance.
     */
    default Map<String, String> identity(Map<String, String> params) { return params; }

    /** A new instance with these (identity) parameters: its {@link Goal#name()} is {@link #name()} and its {@link Goal#params()} these. */
    Goal create(Map<String, String> params);
}
