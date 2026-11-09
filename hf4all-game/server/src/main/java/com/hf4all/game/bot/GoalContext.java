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
    private record TargetKey(RoutePlanner.Query query, String target) {}
    /** Searches for one target ({@link #routesTo}), kept the same way. */
    private final Map<TargetKey, Routes> targetCache = new java.util.LinkedHashMap<>(256, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<TargetKey, Routes> e) { return size() > ROUTE_CACHE_SIZE; }
    };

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
        if (legs.isEmpty()) return true;
        var data = com.hf4all.game.data.GameData.get();
        com.hf4all.planner.model.Season sea = com.hf4all.planner.model.Season.valueOf(data.rules.seasonAt(((cyclePos % 12) + 12) % 12).toUpperCase(java.util.Locale.ROOT));
        RoutePlan.Leg first = legs.get(0);
        com.hf4all.game.data.GameMap.Node from = data.map.node(first.from());
        if (from != null && !com.hf4all.planner.rules.MoveRules.seasonGateOpen(data.map.solar(), from.planner, sea)) return false;
        for (String id : first.steps()) {
            com.hf4all.game.data.GameMap.Node n = data.map.node(id);
            if (n == null) continue;
            if (!com.hf4all.planner.rules.MoveRules.venusOpen(n.planner, sea)) return false;
            if (!com.hf4all.planner.rules.MoveRules.seasonGateOpen(data.map.solar(), n.planner, sea)) return false;
        }
        return true;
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
     * The routes of a query, from the cache kept across plans, else searched (null without a route planner). The search runs for the
     * query's own Sunspot space ({@link #searchPos}), so every Turn of a route reads its own season.
     */
    public Routes routes(RoutePlanner.Query q) {
        if (routes == null) return null;
        int season = searchPos(q.cyclePos());
        if (!params.planner.routeFuelBands) {
            RoutePlanner.Query k = new RoutePlanner.Query(q.startNode(), q.engines(), q.dryMass(), q.fuelSteps(), season);
            Routes r = routeCache.get(k);
            if (r != null) { Profile.add(Profile.ROUTE_HITS, 1); return r; }
            return search(k, k);
        }
        // One entry per weight class: the search made with the most fuel asked so far in the class answers every lower fuel of the class
        // (Routes.withFuel); more fuel than the entry's searches anew and takes its place.
        RoutePlanner.Query band = new RoutePlanner.Query(q.startNode(), q.engines(), q.dryMass(), fuelBand(q.dryMass(), q.fuelSteps()), season);
        Routes r = routeCache.get(band);
        if (r != null && r.query.fuelSteps() >= q.fuelSteps()) { Profile.add(Profile.ROUTE_HITS, 1); return r.withFuel(q.fuelSteps()); }
        return search(new RoutePlanner.Query(q.startNode(), q.engines(), q.dryMass(), q.fuelSteps(), season), band);
    }

    /**
     * {@link #routes(RoutePlanner.Query)} for a caller that reads only the routes to {@code target}: a plain search already made answers it,
     * else a search for that target alone, under the same season and fuel bands. Its answer holds no other Space.
     */
    public Routes routesTo(RoutePlanner.Query q, String target) {
        if (routes == null) return null;
        if (!params.planner.routeTargets) return routes(q);
        int season = searchPos(q.cyclePos());
        RoutePlanner.Query asked = new RoutePlanner.Query(q.startNode(), q.engines(), q.dryMass(), q.fuelSteps(), season);
        RoutePlanner.Query key = params.planner.routeFuelBands ? new RoutePlanner.Query(q.startNode(), q.engines(), q.dryMass(), fuelBand(q.dryMass(), q.fuelSteps()), season) : asked;
        Routes plain = routeCache.get(key);
        if (plain != null && plain.query.fuelSteps() >= q.fuelSteps()) { Profile.add(Profile.ROUTE_HITS, 1); return plain.withFuel(q.fuelSteps()); }
        TargetKey k = new TargetKey(key, target);
        Routes r = targetCache.get(k);
        if (r != null && r.query.fuelSteps() >= q.fuelSteps()) { Profile.add(Profile.ROUTE_HITS, 1); return r.withFuel(q.fuelSteps()); }
        long t0 = System.nanoTime();
        r = routes.routesTo(asked, target);
        targetCache.put(k, r);
        Profile.add(Profile.ROUTES, System.nanoTime() - t0);
        Profile.add(Profile.ROUTE_MISSES, 1);
        return r;
    }

    private Routes search(RoutePlanner.Query q, RoutePlanner.Query cacheKey) {
        long t0 = System.nanoTime();
        Routes r = routes.routes(q);
        routeCache.put(cacheKey, r);
        Profile.add(Profile.ROUTES, System.nanoTime() - t0);
        Profile.add(Profile.ROUTE_MISSES, 1);
        return r;
    }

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

    /**
     * The Sunspot space a route search runs for: {@code cyclePos} itself (mod 12). Searched for the first year of the season (the cache
     * keyed by season, BOT-KONCEPCJA-2 section 3), a route of a later year of the season read its last Turns in the old season: sim-vs-real
     * 02, seed 23 P1 Y38 (the last blue year): the kit left the Bank with fuel 0 on a 3-Turn route over the Venus flyby (H8c: blue only)
     * that the search saw in blue; at Y39 the season was yellow, the Rocket stood in Radiation Belt #38 with no fuel and no way on, the kit
     * was written off. With the search depth (planner.maxTurns 6) longer than a season (4 years) no two spaces of a season fly alike.
     */
    static int searchPos(int cyclePos) { return ((cyclePos % 12) + 12) % 12; }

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
