package com.hf4all.game.bot;

import com.hf4all.game.model.GameState;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * What a goal may use: the goal planner, the parameters, the currency, the route planner, the contract evaluator, the log,
 * the bot's goals (to ask what they value) and a memo for expensive answers (routes, bundles) that the planner clears at
 * the start of every plan.
 */
public final class GoalContext {

    private final GoalPlanner planner;
    private final BotParams params;
    private final Currency currency;
    private final RoutePlanner routes;
    private final ContractEvaluator evaluator;
    private final DecisionLog log;
    private final Map<Object, Object> memo = new HashMap<>();
    /** Route searches by query, kept across plans (a route depends only on the query): the least recently used go first. */
    private final Map<RoutePlanner.Query, Routes> routeCache = new java.util.LinkedHashMap<>(256, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<RoutePlanner.Query, Routes> e) { return size() > ROUTE_CACHE_SIZE; }
    };

    /**
     * Route memory, kept across plans and real Turns: a multi-Turn flight continues on the route it was chosen on (the rest after
     * each flown leg), keyed by the stack, the Space it stands on and its fuel; valid in the Turn it was stored and the next
     * one (the season of the route). A stop without a continuation (7 P0 on 482 for 25 years) is not re-searched from scratch.
     */
    private final Map<String, Object[]> routeMemory = new java.util.LinkedHashMap<>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Object[]> e) { return size() > ROUTE_CACHE_SIZE; }
    };

    /** Remember the rest of a route after a leg: stack {@code key} now at {@code node} with {@code fuel} steps, in season position {@code cyclePos}. */
    public void remember(String key, String node, int fuel, int cyclePos, RoutePlan rest) {
        if (rest == null || !node.equals(rest.start)) return;
        routeMemory.put(key + "@" + node + "/" + fuel, new Object[] {rest, cyclePos});
    }

    /** Forget the remembered route of stack {@code key} at {@code node} with {@code fuel} steps (the engine refused its next leg). */
    public void forget(String key, String node, int fuel) { routeMemory.remove(key + "@" + node + "/" + fuel); }

    /** The remembered rest of a route for stack {@code key} at {@code node} with {@code fuel} steps toward {@code dest} (null = any), or null. */
    public RoutePlan remembered(String key, String node, int fuel, int cyclePos, String dest) {
        Object[] e = routeMemory.get(key + "@" + node + "/" + fuel);
        if (e == null) return null;
        RoutePlan r = (RoutePlan) e[0];
        int c = (Integer) e[1];
        if (cyclePos % 12 != c % 12 && cyclePos % 12 != (c + 1) % 12) return null;
        return dest == null || dest.equals(r.end) ? r : null;
    }

    /** Water per Turn at the last source each stack stood at, kept across plans and real Turns ({@code goals.RoutePrice}). */
    private final Map<String, Double> waterRates = new HashMap<>();

    /** The water per Turn at the last source stack {@code key} stood at (1 before any: what a Bank sells). */
    public double waterRate(String key) { return waterRates.getOrDefault(key, 1.0); }

    public void waterRate(String key, double rate) { waterRates.put(key, rate); }

    /** Route searches kept by {@link #routes(RoutePlanner.Query)}. */
    public static final int ROUTE_CACHE_SIZE = 3000;
    private List<Goal> goals = List.of();

    public GoalContext(GoalPlanner planner, BotParams params, Currency currency, RoutePlanner routes, ContractEvaluator evaluator, DecisionLog log) {
        this.planner = planner;
        this.params = params;
        this.currency = currency;
        this.routes = routes;
        this.evaluator = evaluator;
        this.log = log;
    }

    public GoalPlanner planner() { return planner; }

    /** Is goal {@code id} stuck ({@link GoalPlanner#isStuck}): it may propose its escapes (a write-off). */
    public boolean stuck(String id) { return planner != null && planner.isStuck(id); }
    public BotParams params() { return params; }
    public Currency currency() { return currency; }
    /** The route planner (null in tests that need none). */
    public RoutePlanner routes() { return routes; }
    public ContractEvaluator evaluator() { return evaluator; }
    /** The decision log (may be null). */
    public DecisionLog log() { return log; }

    /**
     * The routes of a query, from the cache kept across plans, else searched (null without a route planner). The search runs
     * for the first year of the query's season (the cache is keyed by season, BOT-KONCEPCJA-2 section 3): a leg flown later is
     * checked Space by Space by {@link Flight} anyway.
     */
    public Routes routes(RoutePlanner.Query q) {
        if (routes == null) return null;
        RoutePlanner.Query k = new RoutePlanner.Query(q.startNode(), q.engines(), q.dryMass(), q.fuelSteps(), seasonStart(q.cyclePos()));
        Routes r = routeCache.get(k);
        if (r == null) { r = routes.routes(k); routeCache.put(k, r); }
        return r;
    }

    /** The first Sunspot space of the season {@code cyclePos} lies in. */
    static int seasonStart(int cyclePos) {
        var rules = com.hf4all.game.data.GameData.get().rules;
        int p = ((cyclePos % 12) + 12) % 12;
        for (int i = 0; i < 11 && rules.seasonAt((p + 11) % 12).equals(rules.seasonAt(p)); i++) p = (p + 11) % 12;
        return p;
    }

    /** Answers kept for the current plan; keys carry everything the answer depends on. */
    public Map<Object, Object> memo() { return memo; }

    /** At most this many proposals per goal. */
    public int maxProposals() { return params.goals.maxProposals; }

    /** The bot's goals (set by the planner for every plan). */
    public List<Goal> goals() { return goals; }

    public void setGoals(List<Goal> goals) { this.goals = List.copyOf(goals); }

    /** How much any goal of the bot values keeping this card (0 = spare). */
    public double cardValue(GameState g, int me, String cardId) {
        double v = 0;
        for (Goal goal : goals) v = Math.max(v, goal.cardValue(g, me, cardId));
        return v;
    }
}
