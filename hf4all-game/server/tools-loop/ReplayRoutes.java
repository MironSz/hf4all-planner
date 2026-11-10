import com.hf4all.game.Main;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.RouteTrace;
import com.hf4all.game.data.GameData;
import com.hf4all.planner.api.*;
import com.hf4all.planner.pathfinder.Pathfinder;

import java.nio.file.*;
import java.util.*;
import java.util.stream.IntStream;

/**
 * speed-01: runs the planner searches of a route trace again ({@code -Dbot.routeTrace=FILE} on a game, bot.RouteTrace), with no game:
 * the CPU time of each search and whether its answer is the same as in the trace (the digest). For timing a planner change and for
 * showing it decision-neutral on every search a game made.
 *
 *   java -cp target/classes:GSON tools-loop/ReplayRoutes.java TRACE [--from N] [--limit N] [--repeat N] [--top N] [--every N] [--out FILE]
 * --every N replays every Nth search only (a sample of the whole game). The digest is this tool's own (independent of the classes run);
 * --canonical: plain digests read the answer as the bot does - per endpoint in the planner's order, each route's nodes from the root
 * with every field but the tree id - so the order of siblings in the tree (set by identity hashes in Pathfinder.buildResponse, which differ
 * from JVM to JVM) does not count.
 * --sorted compares with a trace whose plain digests took the endpoints sorted by Space (the first trace format); --out always writes the strict one.
 * --out writes the trace again with this run's CPU times and digests (to compare two builds' answers).
 */
public class ReplayRoutes {
    public static void main(String[] a) throws Exception {
        Path trace = Path.of(a[0]);
        int from = 0, limit = Integer.MAX_VALUE, repeat = 1, top = 15, every = 1;
        boolean sorted = false, canonical = false;
        Path out = null;
        for (int i = 1; i < a.length; i++) {
            switch (a[i]) {
                case "--from" -> from = Integer.parseInt(a[++i]);
                case "--limit" -> limit = Integer.parseInt(a[++i]);
                case "--repeat" -> repeat = Integer.parseInt(a[++i]);
                case "--top" -> top = Integer.parseInt(a[++i]);
                case "--every" -> every = Integer.parseInt(a[++i]);
                case "--sorted" -> sorted = true;
                case "--canonical" -> canonical = true;
                case "--out" -> out = Path.of(a[++i]);
                default -> throw new IllegalArgumentException(a[i]);
            }
        }
        if (System.getProperty("planner.search.max.turns") == null)
            System.setProperty("planner.search.max.turns", String.valueOf(BotParams.defaults().planner.maxTurns));
        GameData.load(Main.gameRoot());
        var map = GameData.get().map.solar();
        List<String> lines = Files.readAllLines(trace);
        int end = (int) Math.min(lines.size(), (long) from + limit);
        java.io.PrintWriter w = out == null ? null : new java.io.PrintWriter(Files.newBufferedWriter(out));
        long tracedCpu = 0, cpuAll = 0, cpuP = 0, cpuT = 0;
        int mismatches = 0, nP = 0, nT = 0;
        record Slow(long micros, String line) {}
        PriorityQueue<Slow> slow = new PriorityQueue<>(Comparator.comparingLong(Slow::micros));
        long wall0 = System.nanoTime();
        for (int r = 0; r < repeat; r++) {
            for (int i = from; i < end; i += every) {
                String[] f = lines.get(i).split(" ");
                String kind = f[0], start = f[1], target = f[5];
                int dry = Integer.parseInt(f[2]), fuel = Integer.parseInt(f[3]), year = Integer.parseInt(f[4]);
                List<EngineSpec> engines = RouteTrace.parseEngines(f[6]);
                long traced = Long.parseLong(f[7]);
                String digest, cmp;
                long nodes;
                long c0 = RouteTrace.cpu();
                if (kind.equals("P")) {
                    TraverseResponse res = Pathfinder.traverse(map, new TraverseRequest(start, engines, dry, fuel, true, year));
                    long c = RouteTrace.cpu() - c0;
                    digest = canonical ? canonicalDigest(res) : digest(res, false);
                    cmp = sorted ? digest(res, true) : digest;
                    nodes = RouteTrace.nodes(res);
                    cpuP += c; nP++; c0 = c;
                } else {
                    List<Integer> idx = IntStream.range(0, engines.size()).boxed().toList();
                    MultiLegResponse res = Pathfinder.traverseLegs(map, new MultiLegRequest(start, engines, dry, fuel, true, year, List.of(new MultiLegRequest.Leg(target, idx, 0))));
                    long c = RouteTrace.cpu() - c0;
                    digest = digest(res);
                    cmp = digest;
                    nodes = res.routes().size();
                    cpuT += c; nT++; c0 = c;
                }
                long micros = c0 / 1000;
                cpuAll += c0;
                if (r == 0) {
                    tracedCpu += traced;
                    if (!cmp.equals(f[9])) {
                        mismatches++;
                        if (mismatches <= 20) System.out.println("MISMATCH line " + (i + 1) + ": " + lines.get(i));
                    }
                    slow.add(new Slow(micros, (i + 1) + ": " + kind + " " + start + "->" + target + " dry " + dry + " fuel " + fuel + " y" + year + " eng " + f[6] + " nodes " + nodes + " traced " + traced / 1000 + " ms"));
                    if (slow.size() > top) slow.poll();
                    if (w != null) w.println(kind + " " + start + " " + dry + " " + fuel + " " + year + " " + target + " " + f[6] + " " + micros + " " + nodes + " " + digest);
                }
            }
        }
        if (w != null) w.close();
        int n = (end - from + every - 1) / every;
        System.out.printf("searches %d (plain %d, to target %d) x%d; cpu %.1f s (plain %.1f, to target %.1f); traced cpu %.1f s; wall %.1f s; mismatches %d%n",
                n, nP / repeat, nT / repeat, repeat, cpuAll / 1e9, cpuP / 1e9, cpuT / 1e9, tracedCpu / 1e6, (System.nanoTime() - wall0) / 1e9, mismatches);
        List<Slow> s = new ArrayList<>(slow);
        s.sort(Comparator.comparingLong(Slow::micros).reversed());
        for (Slow x : s) System.out.println("  " + x.micros / 1000 + " ms  " + x.line);
    }

    static String digest(TraverseResponse res, boolean sortEndpoints) {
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
        if (res.endpoints() != null) {
            Map<String, List<Integer>> ends = sortEndpoints ? new TreeMap<>(res.endpoints()) : res.endpoints();
            for (Map.Entry<String, List<Integer>> e : ends.entrySet()) {
                d.add(e.getKey());
                for (int id : e.getValue()) d.add(id);
                d.add(-1);
            }
        }
        return d.hex();
    }

    static String digest(MultiLegResponse res) {
        Digest d = new Digest();
        d.add(res.startNodeId()).add(res.status()).add(res.truncated() ? 1 : 0).add(res.routes().toString());
        return d.hex();
    }

    /** FNV-1a 64 over the fields (as bot.RouteTrace). */
    static final class Digest {
        long h = 0xcbf29ce484222325L;
        Digest add(int v) { for (int i = 0; i < 4; i++) { h ^= (v >>> (8 * i)) & 0xFF; h *= 0x100000001b3L; } return this; }
        Digest add(String s) { if (s == null) return add(-7); add(s.length()); for (int i = 0; i < s.length(); i++) { h ^= s.charAt(i); h *= 0x100000001b3L; } return this; }
        String hex() { return Long.toHexString(h); }
    }

    static String canonicalDigest(TraverseResponse res) {
        Digest d = new Digest();
        d.add(res.startNodeId()).add(res.status());
        Map<Integer, PathNode> byId = new HashMap<>();
        Map<Integer, Integer> parent = new HashMap<>();
        if (res.tree() != null) {
            Deque<PathNode> todo = new ArrayDeque<>();
            todo.push(res.tree());
            parent.put(res.tree().id(), -1);
            while (!todo.isEmpty()) {
                PathNode p = todo.pop();
                byId.put(p.id(), p);
                for (PathNode c : p.children()) { parent.put(c.id(), p.id()); todo.push(c); }
            }
            d.add(byId.size());
        }
        if (res.endpoints() != null) {
            for (Map.Entry<String, List<Integer>> e : res.endpoints().entrySet()) {
                d.add(e.getKey());
                for (int id : e.getValue()) {
                    List<PathNode> path = new ArrayList<>();
                    for (int at = id; at != -1; at = parent.get(at)) path.add(byId.get(at));
                    Collections.reverse(path);
                    for (PathNode p : path) d.add(p.nodeId()).add(p.fuelStepsRemaining()).add(p.fuelSpent()).add(p.fuelRemainingNum()).add(p.fuelRemainingDen())
                            .add(p.fuelSpentNum()).add(p.fuelSpentDen()).add(p.wetMass()).add(p.jettisonedHere()).add(p.afterburnedHere()).add(p.turns())
                            .add(p.hazards()).add(p.worstRadRoll()).add(p.engineIndex());
                    d.add(-2);
                }
                d.add(-1);
            }
        }
        return d.hex();
    }
}
