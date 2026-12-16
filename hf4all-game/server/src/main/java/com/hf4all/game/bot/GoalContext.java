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
    /**
     * Route searches by query, kept across plans (a route depends only on the query): the least recently used go first, beyond
     * {@link #ROUTE_CACHE_SIZE} entries or {@code planner.routeCacheNodes} nodes of the two caches together ({@link #cache}).
     */
    private final Map<RoutePlanner.Query, Routes> routeCache = new java.util.LinkedHashMap<>(256, 0.75f, true);
    private record TargetKey(RoutePlanner.Query query, String target) {}
    /** Searches for one target ({@link #routesTo}), kept the same way. */
    private final Map<TargetKey, Routes> targetCache = new java.util.LinkedHashMap<>(256, 0.75f, true);
    /** The route-tree nodes held by {@link #routeCache} and {@link #targetCache} ({@link Routes#size}). */
    private long cachedNodes;

    /**
     * Route memory, kept across plans and real Turns: a multi-Turn flight continues on the route it was chosen on (the rest after
     * each flown leg), keyed by the stack, the Space it stands on and its fuel; valid in the Turn it was stored and the next
     * one (the season of the route). A stop without a continuation (7 P0 on 482 for 25 years) is not re-searched from scratch.
     */
    private final Map<String, Memory> routeMemory = new java.util.LinkedHashMap<>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Memory> e) { return size() > ROUTE_CACHE_SIZE; }
    };

    /** One remembered rest of a route: with the season position it was stored in, the stack's cards then (null = not recorded) and its Dry Mass. */
    private record Memory(RoutePlan rest, int cyclePos, List<String> cards, int dry) {}

    /** The signature of a stack's cards for the route memory: the ids of its cards but the Crews, sorted (null for no stack). */
    public static List<String> cardsOf(com.hf4all.game.model.Stack s) {
        if (s == null) return null;
        List<String> ids = new java.util.ArrayList<>();
        for (com.hf4all.game.model.CardInst c : s.cards) if (c.crew == null) ids.add(c.id);
        ids.sort(null);
        return ids;
    }

    /** Remember the rest of a route after a leg: stack {@code key} now at {@code node} with {@code fuel} steps, in season position {@code cyclePos}. */
    public void remember(String key, String node, int fuel, int cyclePos, RoutePlan rest) { remember(key, node, fuel, null, 0, cyclePos, rest); }

    /** As {@link #remember(String, String, int, int, RoutePlan)}, with the stack's cards ({@link #cardsOf}) and Dry Mass: a stack changed on the way does not continue on the route. */
    public void remember(String key, String node, int fuel, List<String> cards, int dry, int cyclePos, RoutePlan rest) {
        if (rest == null || !node.equals(rest.start)) return;
        routeMemory.put(key + "@" + node + "/" + fuel, new Memory(rest, cyclePos, cards == null ? null : List.copyOf(cards), dry));
    }

    /** Forget the remembered route of stack {@code key} at {@code node} with {@code fuel} steps (the engine refused its next leg). */
    public void forget(String key, String node, int fuel) { routeMemory.remove(key + "@" + node + "/" + fuel); }

    /** The remembered rest of a route for stack {@code key} at {@code node} with {@code fuel} steps toward {@code dest} (null = any), or null: valid for as many season positions as the rest takes (at least the next one). */
    public RoutePlan remembered(String key, String node, int fuel, int cyclePos, String dest) { return remembered(key, node, fuel, null, cyclePos, dest, false); }

    /**
     * As {@link #remembered(String, String, int, int, String)}, for a stack holding {@code cards} ({@link #cardsOf}; null = any: a memory recorded
     * with other cards is no route of this stack) and, with {@code sameSeason}, only in the season the memory was stored in (a flight under way
     * continues on it without a fresh search, {@code goals.leaf.FlightLeaf#bestDistance}).
     */
    public RoutePlan remembered(String key, String node, int fuel, List<String> cards, int cyclePos, String dest, boolean sameSeason) {
        Memory m = routeMemory.get(key + "@" + node + "/" + fuel);
        if (m == null) return null;
        if (cards != null && m.cards() != null && !m.cards().equals(cards)) return null;
        int c = m.cyclePos();
        // Valid for as many season positions as the rest of the route takes (at least the next one): the route was searched for its whole
        // duration (game F of 2026-11-04, P0: a 4-Turn trip lost its memory after two positions, the fresh search from the third Space found
        // nothing with the fuel aboard and the kit was written off one leg short of its Site).
        int ahead = ((cyclePos - c) % 12 + 12) % 12;
        if (sameSeason ? seasonStart(cyclePos) != seasonStart(c) : ahead > Math.max(1, m.rest().turns)) return null;
        if (!firstLegOpen(m.rest(), cyclePos)) return null; // change 137: a leg the season shuts is no route now, the fresh search decides
        return dest == null || dest.equals(m.rest().end) ? m.rest() : null;
    }

    /**
     * Change 137: the first moving leg of {@code rest} passes the season gates of its Spaces in the season of {@code cyclePos} - the Venus flyby
     * only in blue (H8c), a Synodic Comet entered or left only in its season (B7h). Seed 131 fix130 P1 Y63-Y67: the kit's remembered rest to
     * Unitas went over the Venus flyby out of season; every trial stopped the leg short of it ("step to 33 is not legal now"), the flight scored
     * -0.346 and the kit stood one Space out of LEO for 5 years, while a fresh search from there flew it (+0.70).
     */
    static boolean firstLegOpen(RoutePlan rest, int cyclePos) {
        List<RoutePlan.Leg> legs = rest.movingLegs();
        return legs.isEmpty() || legOpen(legs.get(0), cyclePos);
    }

    /**
     * Every moving leg of {@code route}, left at {@code cyclePos}, passes the season gates of its Spaces in the season of the Turn it is flown in
     * (leg Turn 1: {@code cyclePos}). Change 162 (seed 23 P1 Y38, the last blue year, et-upgrades-03): the kit left the Bank with fuel 0 on a 3-Turn
     * route to Himalia whose later leg counted on the Venus flyby (H8c: blue only) - the search runs for the first year of the season; at Y39
     * (yellow) the Rocket stood in Radiation Belt #38 with no fuel and no way on, and the kit was written off. A post-filter on a few candidate
     * routes, not a search per Sunspot space (sim-vs-real-02, reverted: the cache grew threefold).
     */
    public static boolean legsOpen(RoutePlan route, int cyclePos) {
        for (RoutePlan.Leg l : route.movingLegs()) if (!legOpen(l, cyclePos + Math.max(0, l.turn() - 1))) return false;
        return true;
    }

    /** Leg {@code leg} flown at Sunspot position {@code cyclePos}: no season gate shut on its way ({@link #gateShut}). */
    private static boolean legOpen(RoutePlan.Leg leg, int cyclePos) {
        if (gateShut(leg.from(), cyclePos, false)) return false;
        for (String id : leg.steps()) if (gateShut(id, cyclePos, true)) return false;
        return true;
    }

    /**
     * Space {@code id} is shut at Sunspot position {@code cyclePos}: the Venus flyby out of season blue (H8c), a Synodic Comet out of its
     * season (B7h: entered or left only then).
     */
    static boolean gateShut(String id, int cyclePos) { return gateShut(id, cyclePos, true); }

    /** {@link #gateShut(String, int)}; {@code entered} false: a Space left, where only the Synodic Comet's gate holds (the Venus flyby gates entering). */
    private static boolean gateShut(String id, int cyclePos, boolean entered) {
        var data = com.hf4all.game.data.GameData.get();
        com.hf4all.game.data.GameMap.Node n = data.map.node(id);
        if (n == null) return false;
        boolean venus = entered && "venus".equals(n.t);
        if (!venus && data.map.solar().synodicGate(n.planner) == null) return false;
        com.hf4all.planner.model.Season sea = com.hf4all.planner.model.Season.valueOf(data.rules.seasonAt(((cyclePos % 12) + 12) % 12).toUpperCase(java.util.Locale.ROOT));
        return venus && !com.hf4all.planner.rules.MoveRules.venusOpen(n.planner, sea) || !com.hf4all.planner.rules.MoveRules.seasonGateOpen(data.map.solar(), n.planner, sea);
    }

    /** Legs flown by each stack since it last left a Bank (the real game only): the length of the trip a route change would abandon. */
    private final Map<String, Integer> legsFlown = new HashMap<>();

    /** The destination of each stack's last leg and the year it was flown (change 157). */
    private final Map<String, String> legDest = new HashMap<>();
    private final Map<String, Integer> legYear = new HashMap<>();

    /** A leg of stack {@code key} flown on the real game; {@code atBank}: it ended at a Bank, the trip is over. */
    public void legFlown(String key, boolean atBank) { if (atBank) legsFlown.remove(key); else legsFlown.merge(key, 1, Integer::sum); }

    /**
     * As {@link #legFlown(String, boolean)}, on a route to {@code dest} in {@code year}: a leg toward another destination than the last one starts
     * a new trip (change 157: seed 131 fix140 P0 flew home from Phoebe, its Factory built, after one leg toward a weak pickup at Mars; the legs of
     * the whole finished Saturn expedition were charged to the route change, -0.27, and the Rocket stood Y63-Y67).
     */
    public void legFlown(String key, boolean atBank, String dest, int year) {
        if (dest != null && !dest.equals(legDest.get(key))) legsFlown.remove(key);
        if (dest != null) legDest.put(key, dest);
        legYear.put(key, year);
        legFlown(key, atBank);
    }

    /** Years since stack {@code key} last flew a leg on the real game, or -1 when none is recorded. */
    public int yearsSinceLeg(String key, int year) {
        Integer y = legYear.get(key);
        return y == null ? -1 : year - y;
    }

    /** Legs stack {@code key} has flown since it last left a Bank. */
    public int legsFlown(String key) { return legsFlown.getOrDefault(key, 0); }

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
     * The routes of a query, from the cache kept across plans, else searched (null without a route planner). The search runs for the first
     * year of the query's season (the cache is keyed by season, BOT-KONCEPCJA-2 section 3), unless that answer went through a season gate
     * shut in the query's own years ({@link Routes#shutAt}): then for the query's own Sunspot space (sim-vs-real 03) - the whole query when
     * that search is cached, else at the first read of an endpoint the shut gate touches ({@link Routes#lazy}, change 222, {@code planner.lazyDepartures}).
     */
    public Routes routes(RoutePlanner.Query q) {
        if (routes == null) return null;
        int season = seasonStart(q.cyclePos());
        int depart = ((q.cyclePos() % 12) + 12) % 12;
        traceTag = "season";
        Routes r = routesAt(q, season);
        if (depart == season || !r.shutAt(depart)) return r;
        if (!params.planner.lazyDepartures) {
            traceTag = "depart";
            return routesAt(q, depart);
        }
        Routes searched = cachedAt(q, depart);
        if (searched != null) return searched;
        return r.lazy(depart, () -> {
            traceTag = "depart";
            return routesAt(q, depart);
        });
    }

    /** The whole query's answer for Sunspot space {@code pos} when the cache holds it, else null (no search). */
    private Routes cachedAt(RoutePlanner.Query q, int pos) {
        RoutePlanner.Query k = params.planner.routeFuelBands ? new RoutePlanner.Query(q.startNode(), q.engines(), q.dryMass(), fuelBand(q.dryMass(), q.fuelSteps()), pos)
                : new RoutePlanner.Query(q.startNode(), q.engines(), q.dryMass(), q.fuelSteps(), pos);
        Routes r = routeCache.get(k);
        if (r == null || r.query.fuelSteps() < q.fuelSteps()) return null;
        Profile.add(Profile.ROUTE_HITS, 1);
        return r.withFuel(q.fuelSteps());
    }

    /** Change 215: which search {@link #routes} / {@link #routesTo} runs now, for {@link RouteTrace}: "season" (the season's first year) or "depart" (the query's own year, an answer through a shut gate). */
    private static String traceTag = "-";

    static String tracePosition() { return traceTag; }

    /** {@link #routes(RoutePlanner.Query)} searched for Sunspot space {@code pos}. */
    private Routes routesAt(RoutePlanner.Query q, int pos) {
        if (!params.planner.routeFuelBands) {
            RoutePlanner.Query k = new RoutePlanner.Query(q.startNode(), q.engines(), q.dryMass(), q.fuelSteps(), pos);
            Routes r = routeCache.get(k);
            if (r != null) { Profile.add(Profile.ROUTE_HITS, 1); return r; }
            return search(k, k);
        }
        // One entry per weight class: the search made with the most fuel asked so far in the class answers every lower fuel of the class
        // (Routes.withFuel); more fuel than the entry's searches anew and takes its place.
        RoutePlanner.Query band = new RoutePlanner.Query(q.startNode(), q.engines(), q.dryMass(), fuelBand(q.dryMass(), q.fuelSteps()), pos);
        Routes r = routeCache.get(band);
        if (r != null && r.query.fuelSteps() >= q.fuelSteps()) { Profile.add(Profile.ROUTE_HITS, 1); return r.withFuel(q.fuelSteps()); }
        return search(new RoutePlanner.Query(q.startNode(), q.engines(), q.dryMass(), q.fuelSteps(), pos), band);
    }

    /**
     * {@link #routes(RoutePlanner.Query)} for a caller that reads only the routes to {@code target}: a plain search already made answers it,
     * else a search for that target alone, under the same season and fuel bands. Its answer holds no other Space.
     */
    public Routes routesTo(RoutePlanner.Query q, String target) {
        if (routes == null) return null;
        if (!params.planner.routeTargets) return routes(q);
        int season = seasonStart(q.cyclePos());
        int depart = ((q.cyclePos() % 12) + 12) % 12;
        traceTag = "season";
        Routes r = routesToAt(q, target, season);
        if (depart == season) return r;
        // change 222: the caller reads the target only - a plain answer's other endpoints do not matter
        boolean shut = params.planner.lazyDepartures ? r.taintedAt(depart).contains(target) : r.shutAt(depart);
        if (!shut) return r;
        traceTag = "depart";
        return routesToAt(q, target, depart);
    }

    private Routes routesToAt(RoutePlanner.Query q, String target, int pos) {
        RoutePlanner.Query asked = new RoutePlanner.Query(q.startNode(), q.engines(), q.dryMass(), q.fuelSteps(), pos);
        RoutePlanner.Query key = params.planner.routeFuelBands ? new RoutePlanner.Query(q.startNode(), q.engines(), q.dryMass(), fuelBand(q.dryMass(), q.fuelSteps()), pos) : asked;
        Routes plain = routeCache.get(key);
        if (plain != null && plain.query.fuelSteps() >= q.fuelSteps()) { Profile.add(Profile.ROUTE_HITS, 1); return plain.withFuel(q.fuelSteps()); }
        TargetKey k = new TargetKey(key, target);
        Routes r = targetCache.get(k);
        if (r != null && r.query.fuelSteps() >= q.fuelSteps()) { Profile.add(Profile.ROUTE_HITS, 1); return r.withFuel(q.fuelSteps()); }
        long t0 = System.nanoTime();
        r = routes.routesTo(asked, target);
        cache(targetCache, k, r);
        Profile.add(Profile.ROUTES, System.nanoTime() - t0);
        Profile.add(Profile.ROUTE_MISSES, 1);
        return r;
    }

    private Routes search(RoutePlanner.Query q, RoutePlanner.Query cacheKey) {
        long t0 = System.nanoTime();
        Routes r = routes.routes(q);
        cache(routeCache, cacheKey, r);
        Profile.add(Profile.ROUTES, System.nanoTime() - t0);
        Profile.add(Profile.ROUTE_MISSES, 1);
        return r;
    }

    /**
     * Keep {@code r} in {@code into}, then drop the least recently used entries: of {@code into} beyond {@link #ROUTE_CACHE_SIZE}, and of
     * {@code into}, then of the other cache, while the two hold more than {@code planner.routeCacheNodes} nodes (0 = no bound). sim-vs-real 03:
     * a node held about 300 bytes (about 64 since memory-01, change 175: Routes flattened), a search of a heavy ship from the outer zones up to 14k nodes; with every Sunspot space searched for itself
     * (sim-vs-real 02, reverted) the 3000 entries filled up and seeds 87247 (g18) and 92919 (g16) died at Y63 of OutOfMemoryError with -Xmx3g.
     */
    private <K> void cache(Map<K, Routes> into, K key, Routes r) {
        Routes old = into.put(key, r);
        if (old != null) cachedNodes -= old.size();
        cachedNodes += r.size();
        trim(into, true);
        if (into == routeCache) trim(targetCache, false); else trim(routeCache, false);
    }

    private <K> void trim(Map<K, Routes> m, boolean keepNewest) {
        long budget = params.planner.routeCacheNodes;
        var it = m.values().iterator();
        while (it.hasNext() && (m.size() > ROUTE_CACHE_SIZE || (budget > 0 && cachedNodes > budget)) && (!keepNewest || m.size() > 1)) {
            cachedNodes -= it.next().size();
            it.remove();
        }
    }

    /** The route-tree nodes the route caches hold now. */
    long cachedNodes() { return cachedNodes; }

    /**
     * The fuel band of the route cache: the fuel steps a craft of {@code dry} Mass holds at the top of the weight class its {@code steps} put it
     * in - the key of the class's entry. Within a class the thrust at the start is the same, so a route found with more fuel is feasible for
     * the lighter craft that burns no more than it holds (it only gets lighter sooner, {@link Routes#withFuel}); searching with the class's
     * top fuel instead of the fuel asked tripled the search time (GoalBotTest 2026-11-04), so the entry holds the largest fuel actually asked.
     */
    static int fuelBand(int dry, int steps) {
        int bottom = com.hf4all.game.engine.FuelTrack.massToStep(Math.max(1, dry));
        int wet = Math.min(com.hf4all.game.engine.FuelTrack.MAX_STEP, bottom + Math.max(0, steps));
        int top = Math.min(com.hf4all.game.engine.FuelTrack.MAX_STEP, com.hf4all.game.engine.FuelTrack.weightClass(wet).top());
        return Math.max(steps, top - bottom);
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

    /**
     * FW-29c: all the bot's goals, whose holds ({@link #reservedCards}, {@link #reservedUids}) stand also while a plan of a few of them is
     * built (a committed project's plan, {@code GoalPlanner.planProject}: {@link #goals} is the project's goals then). g108 fw29b P0 Y49:
     * the factory project's plan sold the Levitated Dipole "spare" - GwRocketGoal, which holds it, was not among the factory's goals.
     */
    private List<Goal> holders;

    public void setHolders(List<Goal> holders) { this.holders = holders == null ? null : List.copyOf(holders); }

    /** The goals of the plan and every goal of the bot ({@link #setHolders}). */
    public List<Goal> allGoals() { return holding(); }

    private List<Goal> holding() {
        if (holders == null) return goals;
        List<Goal> out = new java.util.ArrayList<>(goals);
        for (Goal h : holders) if (!out.contains(h)) out.add(h);
        return out;
    }

    /** The Hand cards some goal of the bot holds ({@link Goal#reservedCards}, change 260): never spare. */
    public java.util.Set<String> reservedCards(GameState g, int me) {
        java.util.Set<String> out = new java.util.HashSet<>();
        for (Goal goal : holding()) out.addAll(goal.reservedCards(g, me));
        return out;
    }

    /** The stack cards (uids) some goal of the bot holds ({@link Goal#reservedUids}, change 265): no write-off takes them. */
    public java.util.Set<Integer> reservedUids(GameState g, int me) {
        java.util.Set<Integer> out = new java.util.HashSet<>();
        for (Goal goal : holding()) out.addAll(goal.reservedUids(g, me));
        return out;
    }

    /** How much any goal of the bot values keeping this card (0 = spare). */
    public double cardValue(GameState g, int me, String cardId) {
        double v = 0;
        for (Goal goal : goals) v = Math.max(v, goal.cardValue(g, me, cardId));
        return v;
    }
}
