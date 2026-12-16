package com.hf4all.game.bot;

import com.hf4all.game.data.GameData;
import com.hf4all.planner.api.EngineSpec;
import com.hf4all.planner.api.MultiLegRequest;
import com.hf4all.planner.api.MultiLegResponse;
import com.hf4all.planner.api.TraverseRequest;
import com.hf4all.planner.api.TraverseResponse;
import com.hf4all.planner.pathfinder.Pathfinder;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/**
 * The planner of this repository called in process ({@link Pathfinder#traverse} on the game's {@code SolarMap}), no
 * HTTP, no JSON. The search depth comes from the bot parameters: {@code planner.search.max.turns} is set once, before the
 * first search, unless the JVM already set it (the Pathfinder reads it in a static initializer).
 */
public final class InProcessRoutePlanner implements RoutePlanner {

    private static volatile boolean configured;

    private static final int MAX_SHARED_ENTRIES = 8_000;
    private static final int MAX_SHARED_NODES = 2_500_000;

    /** Clears the process-wide shared route caches (e.g., between games in multi-seed benchmarks). */
    public static void clearSharedCache() {
        synchronized (PLAIN_CACHE) {
            PLAIN_CACHE.clear();
            TARGET_CACHE.clear();
            sharedNodes = 0;
        }
    }

    private record PlainKey(int maxTurns, String startNode, List<EngineSpec> engines, int dryMass, int fuelSteps, int normCyclePos) {}
    private record TargetKey(PlainKey base, String target) {}

    private static final Map<PlainKey, Routes> PLAIN_CACHE = new LinkedHashMap<>(256, 0.75f, true);
    private static final Map<TargetKey, Routes> TARGET_CACHE = new LinkedHashMap<>(256, 0.75f, true);
    private static long sharedNodes;

    private final int maxTurns;
    private final boolean routeFuelBands;
    private long searches;
    private long millis;

    public InProcessRoutePlanner(BotParams params) {
        this.maxTurns = params.planner.maxTurns;
        this.routeFuelBands = params.planner.routeFuelBands;
    }

    private void configure() {
        if (configured) return;
        synchronized (InProcessRoutePlanner.class) {
            if (configured) return;
            if (System.getProperty("planner.search.max.turns") == null) System.setProperty("planner.search.max.turns", String.valueOf(maxTurns));
            configured = true;
        }
    }

    /** The game's cycle position as the planner's year (years 1-4 blue, 5-8 yellow, 9-12 red). */
    static int plannerYear(int cyclePos) { return (((cyclePos % 12) + 12) % 12 + 2) % 12 + 1; }

    private static int normCyclePos(int cyclePos) { return ((cyclePos % 12) + 12) % 12; }

    private int keyFuel(Query q) {
        return routeFuelBands ? GoalContext.fuelBand(q.dryMass(), q.fuelSteps()) : q.fuelSteps();
    }

    private static <K> void putShared(Map<K, Routes> cache, K key, Routes r) {
        synchronized (PLAIN_CACHE) {
            Routes prev = cache.get(key);
            if (prev != null && prev.query.fuelSteps() > r.query.fuelSteps()) return;
            Routes old = cache.put(key, r);
            if (old != null) sharedNodes -= old.size();
            sharedNodes += r.size();
            trimShared(cache);
            if (sharedNodes > MAX_SHARED_NODES) {
                trimShared(cache == PLAIN_CACHE ? TARGET_CACHE : PLAIN_CACHE);
            }
        }
    }

    private static void trimShared(Map<?, Routes> cache) {
        var it = cache.entrySet().iterator();
        while (it.hasNext() && (cache.size() > MAX_SHARED_ENTRIES || sharedNodes > MAX_SHARED_NODES)) {
            Routes dropped = it.next().getValue();
            it.remove();
            sharedNodes -= dropped.size();
        }
    }

    @Override public Routes routes(Query q) {
        configure();
        int pos = normCyclePos(q.cyclePos());
        PlainKey key = new PlainKey(maxTurns, q.startNode(), List.copyOf(q.engines()), q.dryMass(), keyFuel(q), pos);
        Routes cached;
        synchronized (PLAIN_CACHE) {
            cached = PLAIN_CACHE.get(key);
        }
        if (cached != null && cached.query.fuelSteps() >= q.fuelSteps()) {
            return cached.withFuel(q.fuelSteps());
        }

        Query normQ = q.cyclePos() == pos ? q : new Query(q.startNode(), q.engines(), q.dryMass(), q.fuelSteps(), pos);
        TraverseRequest req = new TraverseRequest(normQ.startNode(), normQ.engines(), normQ.dryMass(), normQ.fuelSteps(), true, plannerYear(pos));
        long t0 = System.currentTimeMillis(), c0 = RouteTrace.ON ? RouteTrace.cpu() : 0;
        TraverseResponse res = Pathfinder.traverse(GameData.get().map.solar(), req);
        millis += System.currentTimeMillis() - t0;
        if (RouteTrace.ON) RouteTrace.plain(req.startNodeId(), req.engines(), req.dryMass(), req.fuelSteps(), req.startingYear(), RouteTrace.cpu() - c0, res);
        if (RouteStats.ON) RouteStats.searched(normQ, (System.currentTimeMillis() - t0) * 1_000_000);
        searches++;
        Routes out = new Routes(normQ, res);
        putShared(PLAIN_CACHE, key, out);
        return out;
    }

    /** One leg of {@link Pathfinder#traverseLegs}: steered by the target's bounds, it visits a fraction of what a plain search does. */
    @Override public Routes routesTo(Query q, String target) {
        if (q.startNode().equals(target)) return routes(q); // nothing to fly: not a leg
        configure();
        int pos = normCyclePos(q.cyclePos());
        PlainKey base = new PlainKey(maxTurns, q.startNode(), List.copyOf(q.engines()), q.dryMass(), keyFuel(q), pos);
        TargetKey key = new TargetKey(base, target);
        Routes cached;
        synchronized (PLAIN_CACHE) {
            cached = PLAIN_CACHE.get(base);
            if (cached == null || cached.query.fuelSteps() < q.fuelSteps()) {
                cached = TARGET_CACHE.get(key);
            }
        }
        if (cached != null && cached.query.fuelSteps() >= q.fuelSteps()) {
            return cached.withFuel(q.fuelSteps());
        }

        Query normQ = q.cyclePos() == pos ? q : new Query(q.startNode(), q.engines(), q.dryMass(), q.fuelSteps(), pos);
        List<Integer> engines = IntStream.range(0, normQ.engines().size()).boxed().toList();
        MultiLegRequest req = new MultiLegRequest(normQ.startNode(), normQ.engines(), normQ.dryMass(), normQ.fuelSteps(), true, plannerYear(pos), List.of(new MultiLegRequest.Leg(target, engines, 0)));
        long t0 = System.currentTimeMillis(), c0 = RouteTrace.ON ? RouteTrace.cpu() : 0;
        MultiLegResponse res = Pathfinder.traverseLegs(GameData.get().map.solar(), req);
        millis += System.currentTimeMillis() - t0;
        if (RouteTrace.ON) RouteTrace.toTarget(req.startNodeId(), req.engines(), req.dryMass(), req.fuelSteps(), req.startingYear(), target, RouteTrace.cpu() - c0, res);
        if (RouteStats.ON) RouteStats.searchedTo(normQ, (System.currentTimeMillis() - t0) * 1_000_000, res.routes().isEmpty());
        searches++;
        Routes out = Routes.toTarget(normQ, target, res);
        putShared(TARGET_CACHE, key, out);
        return out;
    }

    public long searches() { return searches; }
    public long millis() { return millis; }
}
