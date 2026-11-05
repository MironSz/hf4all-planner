package com.hf4all.game.bot;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Who asks for the route searches and what is read from them, to tell where a search for known targets
 * ({@code Pathfinder.traverseLegs}) could replace a plain one: per search, the code that asked for it, how long it took, and
 * everything later read from its answer, whoever read it. Off unless {@code -Dbot.routeStats=true}; {@link #report} for the
 * whole JVM, so one game per JVM.
 */
public final class RouteStats {

    public static final boolean ON = Boolean.getBoolean("bot.routeStats");

    /** Classes that only pass a search or a read on; the site is the first frame past them. */
    private static final Set<String> PASSING_ON = Set.of("RouteStats", "Routes", "InProcessRoutePlanner", "GoalContext", "RoutePrice");
    private static final Set<String> PASSING_ON_METHODS = Set.of("RocketKit.routes", "ContractEvaluator.routes", "ContractLoopProject.routes");
    private static final StackWalker WALKER = StackWalker.getInstance();

    private static final class OfQuery {
        long searches;
        long nanos;
        boolean scanned;
        String asker;
        final Set<String> readers = new HashSet<>();
        final Set<String> targets = new HashSet<>();
        final Set<String> noRoute = new HashSet<>();
    }

    private static final Map<RoutePlanner.Query, OfQuery> QUERIES = new HashMap<>();
    private static final Map<String, Long> CACHE_READS = new HashMap<>();
    /** Per asker: searches for one target, their nanos, how many found no route. */
    private static final Map<String, long[]> TO_TARGET = new HashMap<>();

    private RouteStats() {}

    private static String site() {
        return WALKER.walk(frames -> frames
                .map(f -> {
                    String cls = f.getClassName();
                    cls = cls.substring(cls.lastIndexOf('.') + 1);
                    int inner = cls.indexOf('$');
                    return (inner < 0 ? cls : cls.substring(0, inner)) + "." + f.getMethodName();
                })
                .filter(s -> !PASSING_ON.contains(s.substring(0, s.indexOf('.'))) && !PASSING_ON_METHODS.contains(s))
                .findFirst().orElse("?"));
    }

    /** A plain search ran. */
    public static synchronized void searched(RoutePlanner.Query q, long nanos) {
        OfQuery o = QUERIES.computeIfAbsent(q, k -> new OfQuery());
        o.searches++;
        o.nanos += nanos;
        if (o.asker == null) o.asker = site();
    }

    /** A search for one target ran. */
    public static synchronized void searchedTo(RoutePlanner.Query q, long nanos, boolean noRoute) {
        long[] a = TO_TARGET.computeIfAbsent(site(), k -> new long[3]);
        a[0]++;
        a[1] += nanos;
        a[2] += noRoute ? 1 : 0;
    }

    /** The routes to {@code target} were read from the answer to {@code q}. */
    public static synchronized void read(RoutePlanner.Query q, String target, boolean noRoute) {
        OfQuery o = QUERIES.computeIfAbsent(q, k -> new OfQuery());
        String reader = site();
        o.readers.add(reader);
        o.targets.add(target);
        if (noRoute) o.noRoute.add(target);
        CACHE_READS.merge(reader, 1L, Long::sum);
    }

    /** Everything reachable was asked of the answer to {@code q}: known targets could not answer that. */
    public static synchronized void scanned(RoutePlanner.Query q) {
        OfQuery o = QUERIES.computeIfAbsent(q, k -> new OfQuery());
        o.scanned = true;
        o.readers.add(site());
    }

    private static String kind(OfQuery o) {
        if (o.scanned) return "scan of all reachable";
        int n = o.targets.size();
        return n == 0 ? "nothing read" : n == 1 ? "1 target" : n <= 3 ? "2-3 targets" : n <= 10 ? "4-10 targets" : "over 10 targets";
    }

    /** The table of everything seen so far. */
    public static synchronized String report() {
        long searches = 0, nanos = 0;
        Map<String, long[]> byKind = new HashMap<>();
        Map<String, long[]> byAsker = new HashMap<>();
        long knownTargets = 0, knownNoRoute = 0;
        for (OfQuery o : QUERIES.values()) {
            searches += o.searches;
            nanos += o.nanos;
            if (o.searches == 0) continue;
            String kind = kind(o);
            long[] k = byKind.computeIfAbsent(kind, x -> new long[2]);
            k[0] += o.searches;
            k[1] += o.nanos;
            long[] a = byAsker.computeIfAbsent(o.asker, x -> new long[6]);
            a[0] += o.searches;
            a[1] += o.nanos;
            if (o.scanned) {
                a[2] += o.searches;
                a[3] += o.nanos;
            } else {
                a[4] += o.searches;
                a[5] += o.targets.size();
                knownTargets += o.targets.size();
                knownNoRoute += o.noRoute.size();
            }
        }
        StringBuilder b = new StringBuilder();
        b.append(String.format(Locale.ROOT, "route searches %d, %.1f s%n", searches, nanos / 1e9));
        b.append(String.format(Locale.ROOT, "targets read with no scan %d, of them with no route %d%n", knownTargets, knownNoRoute));
        b.append("--- by what was read from the answer: searches, seconds, share of the time\n");
        final long total = Math.max(nanos, 1);
        List<Map.Entry<String, long[]>> kinds = new ArrayList<>(byKind.entrySet());
        kinds.sort(Comparator.comparingLong((Map.Entry<String, long[]> e) -> e.getValue()[1]).reversed());
        for (var e : kinds) {
            b.append(String.format(Locale.ROOT, "%-24s %7d %9.1f %5.1f%%%n", e.getKey(), e.getValue()[0], e.getValue()[1] / 1e9, 100.0 * e.getValue()[1] / total));
        }
        b.append("--- by who asked: searches, seconds, share; of those scanned: searches, seconds; not scanned: searches, targets per search\n");
        List<Map.Entry<String, long[]>> askers = new ArrayList<>(byAsker.entrySet());
        askers.sort(Comparator.comparingLong((Map.Entry<String, long[]> e) -> e.getValue()[1]).reversed());
        for (var e : askers) {
            long[] a = e.getValue();
            b.append(String.format(Locale.ROOT, "%-46s %7d %9.1f %5.1f%% | %7d %9.1f | %7d %6.1f%n", e.getKey(), a[0], a[1] / 1e9, 100.0 * a[1] / total, a[2], a[3] / 1e9,
                    a[4], a[4] == 0 ? 0.0 : (double) a[5] / a[4]));
        }
        b.append("--- searches for one target by who asked: searches, seconds, of them with no route\n");
        for (var e : TO_TARGET.entrySet()) {
            long[] a = e.getValue();
            b.append(String.format(Locale.ROOT, "%-46s %7d %9.1f %7d%n", e.getKey(), a[0], a[1] / 1e9, a[2]));
        }
        b.append("--- reads per reader\n");
        List<Map.Entry<String, Long>> reads = new ArrayList<>(CACHE_READS.entrySet());
        reads.sort(Map.Entry.<String, Long>comparingByValue().reversed());
        for (var e : reads) b.append(String.format(Locale.ROOT, "%-46s %9d%n", e.getKey(), e.getValue()));
        return b.toString();
    }
}
