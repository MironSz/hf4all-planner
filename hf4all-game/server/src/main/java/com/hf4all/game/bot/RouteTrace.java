package com.hf4all.game.bot;

import com.hf4all.planner.api.EngineSpec;
import com.hf4all.planner.api.MultiLegResponse;
import com.hf4all.planner.api.PathNode;
import com.hf4all.planner.api.TraverseResponse;

import java.io.IOException;
import java.io.PrintWriter;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;

/**
 * speed-01 (change 212): a trace of every planner search the bot makes, one line each, off unless {@code -Dbot.routeTrace=FILE}. A line holds
 * the request, the CPU time of the search and a digest of its answer, so {@code tools-loop/ReplayRoutes.java} can run the same searches again
 * without a game: to time a change to the planner in CPU time, and to show its answers are the same.
 *
 * <p>Line: {@code P|T start dry fuel plannerYear target|- engines cpuMicros nodes digest asker seat:season:depart}, engines as
 * {@code thrust,num,den,solar,pivots,abCost,abGain,magSail,decom} joined by {@code ;}.
 */
public final class RouteTrace {

    public static final String FILE = System.getProperty("bot.routeTrace");
    public static final boolean ON = FILE != null;
    private static final ThreadMXBean THREADS = ManagementFactory.getThreadMXBean();
    private static PrintWriter out;

    private RouteTrace() {}

    /** The current thread's CPU time in ns. */
    public static long cpu() { return THREADS.getCurrentThreadCpuTime(); }

    public static synchronized void plain(String start, List<EngineSpec> engines, int dry, int fuel, int year, long cpuNanos, TraverseResponse res) {
        write("P", start, engines, dry, fuel, year, "-", cpuNanos, nodes(res), digest(res));
    }

    public static synchronized void toTarget(String start, List<EngineSpec> engines, int dry, int fuel, int year, String target, long cpuNanos, MultiLegResponse res) {
        write("T", start, engines, dry, fuel, year, target, cpuNanos, res.routes().size(), digest(res));
    }

    private static void write(String kind, String start, List<EngineSpec> engines, int dry, int fuel, int year, String target, long cpuNanos, long nodes, String digest) {
        try {
            if (out == null) out = new PrintWriter(Files.newBufferedWriter(Path.of(FILE)), true);
        } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
        out.println(kind + " " + start + " " + dry + " " + fuel + " " + year + " " + target + " " + engines(engines) + " " + cpuNanos / 1000 + " " + nodes + " " + digest
                + " " + asker() + " " + GoalContext.tracePosition());
    }

    /** Classes that only pass a search on; the asker is the first frames past them. */
    private static final java.util.Set<String> PASSING_ON = java.util.Set.of("RouteTrace", "InProcessRoutePlanner", "GoalContext", "Routes", "RoutePrice", "RocketKit");
    private static final StackWalker WALKER = StackWalker.getInstance();

    /** Who asked for the search (change 215): the first 3 frames past the routing classes, innermost first, joined by {@code <}. */
    private static String asker() {
        return WALKER.walk(frames -> frames
                .map(f -> {
                    String cls = f.getClassName();
                    cls = cls.substring(cls.lastIndexOf('.') + 1);
                    int inner = cls.indexOf('$');
                    return (inner < 0 ? cls : cls.substring(0, inner)) + "." + f.getMethodName();
                })
                .filter(x -> !PASSING_ON.contains(x.substring(0, x.indexOf('.'))))
                .limit(3)
                .reduce((a, b) -> a + "<" + b).orElse("?"));
    }

    public static String engines(List<EngineSpec> engines) {
        StringBuilder b = new StringBuilder();
        for (EngineSpec e : engines) {
            if (b.length() > 0) b.append(';');
            b.append(e.baseThrust()).append(',').append(e.fuelConsumptionNum()).append(',').append(e.fuelConsumptionDen()).append(',')
                    .append(e.solarPowered() ? 1 : 0).append(',').append(e.bonusPivots()).append(',').append(e.afterburnFuelCost()).append(',')
                    .append(e.afterburnThrustGain()).append(',').append(e.magSail() ? 1 : 0).append(',').append(e.decommissionsOnAerobrake() ? 1 : 0);
        }
        return b.toString();
    }

    public static List<EngineSpec> parseEngines(String s) {
        List<EngineSpec> out = new ArrayList<>();
        for (String e : s.split(";")) {
            String[] f = e.split(",");
            out.add(new EngineSpec(Integer.parseInt(f[0]), Integer.parseInt(f[1]), Integer.parseInt(f[2]), f[3].equals("1"), Integer.parseInt(f[4]),
                    Integer.parseInt(f[5]), Integer.parseInt(f[6]), f[7].equals("1"), f[8].equals("1")));
        }
        return out;
    }

    public static long nodes(TraverseResponse res) {
        if (res.tree() == null) return 0;
        long n = 0;
        Deque<PathNode> todo = new ArrayDeque<>();
        todo.push(res.tree());
        while (!todo.isEmpty()) { PathNode p = todo.pop(); n++; for (PathNode c : p.children()) todo.push(c); }
        return n;
    }

    /** A digest of everything in the answer: the tree in pre-order with every field, the endpoints sorted by Space, the status. */
    public static String digest(TraverseResponse res) {
        Digest d = new Digest();
        d.add(res.startNodeId()).add(res.status());
        if (res.tree() != null) {
            Deque<PathNode> todo = new ArrayDeque<>();
            todo.push(res.tree());
            while (!todo.isEmpty()) {
                PathNode p = todo.pop();
                d.add(p.nodeId()).add(p.id()).add(p.fuelStepsRemaining()).add(p.fuelSpent()).add(p.fuelRemainingNum()).add(p.fuelRemainingDen())
                        .add(p.fuelSpentNum()).add(p.fuelSpentDen()).add(p.wetMass()).add(p.jettisonedHere()).add(p.afterburnedHere()).add(p.turns())
                        .add(p.hazards()).add(p.worstRadRoll()).add(p.engineIndex()).add(p.children().size());
                for (int i = p.children().size() - 1; i >= 0; i--) todo.push(p.children().get(i));
            }
        }
        // The endpoints in the planner's own order (the bot reads them in it).
        if (res.endpoints() != null) {
            for (Map.Entry<String, List<Integer>> e : res.endpoints().entrySet()) {
                d.add(e.getKey());
                for (int id : e.getValue()) d.add(id);
                d.add(-1);
            }
        }
        return d.hex();
    }

    public static String digest(MultiLegResponse res) {
        Digest d = new Digest();
        d.add(res.startNodeId()).add(res.status()).add(res.truncated() ? 1 : 0).add(res.routes().toString());
        return d.hex();
    }

    /** FNV-1a 64 over the fields. */
    private static final class Digest {
        long h = 0xcbf29ce484222325L;
        Digest add(int v) { for (int i = 0; i < 4; i++) { h ^= (v >>> (8 * i)) & 0xFF; h *= 0x100000001b3L; } return this; }
        Digest add(String s) { if (s == null) return add(-7); add(s.length()); for (int i = 0; i < s.length(); i++) { h ^= s.charAt(i); h *= 0x100000001b3L; } return this; }
        String hex() { return Long.toHexString(h); }
    }
}
