package com.hf4all.planner.pathfinder;

import com.hf4all.planner.map.MapLoader;
import com.hf4all.planner.model.MapNode;
import com.hf4all.planner.model.SolarMap;
import com.hf4all.planner.rules.MoveRules;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Lower bounds on what is left of a flight to a known Space, for the A* of
 * {@link Pathfinder#traverseLegs}: two matrices over (Space, target), the least
 * burns and the least Hazards between the two for ANY craft. Hard-coded for the
 * map in {@value #RESOURCE}; {@link #main} writes the file again and
 * {@code LegBoundsTest} fails when it no longer matches the map.
 *
 * <p>Burns are counted in half burns, the cost of a half lander burn (H5e). The
 * search stays correct only while a matrix never exceeds a real flight, so every
 * rule that could lower the real cost is relaxed here for all engines at once:
 * <ul>
 *   <li>Pivots are free, as if every engine had endless Bonus Pivots (H4c).</li>
 *   <li>No thrust gates, seasons, U-turn ban or ban on re-entering a flyby.</li>
 *   <li>Every belt gives a Mag Sail's Bonus Burn (H8f), and past Solar Oberth the
 *       movement's burns are free (H8e depends on the engine's thrust).</li>
 * </ul>
 * Flyby bonuses are not simply subtracted from the burn count: a bonus pays only
 * later burns of its own movement, and a plain subtraction would give negative
 * edges and cycles. The values are shortest paths over (Space, lane, bonus), read
 * at the Space with no lane and no bonus; a state holding Bonus Burns takes them
 * off the value (each pays at most one full burn), and no lane can only be cheaper
 * than any lane. All of this is why the bound holds on a part of the map too.
 */
public final class LegBounds {

    private static final Logger LOG = Logger.getLogger(LegBounds.class.getName());

    public static final String RESOURCE = "leg-bounds-hf4-v2.bin.gz";

    /** A matrix cell with no way to the target, on any engine. */
    static final int UNREACHABLE = 255;

    /** Half burns of a full and of a half burn. */
    private static final int FULL_BURN = 2;
    private static final int HALF_BURN = 1;

    /** No bounds at all: the search is then correct and only slower. */
    public static final LegBounds NONE = new LegBounds(0L, Map.of(), Map.of());

    private final long mapHash;
    private final Map<String, Integer> indexOfNode;
    /** Target id to {half burns, Hazards}, each indexed by {@link #indexOfNode}. */
    private final Map<String, byte[][]> rows;

    private LegBounds(long mapHash, Map<String, Integer> indexOfNode, Map<String, byte[][]> rows) {
        this.mapHash = mapHash;
        this.indexOfNode = indexOfNode;
        this.rows = rows;
    }

    private static final class Holder {
        static final LegBounds HARDCODED = load();
    }

    /** The matrices shipped for the map. */
    public static LegBounds hardcoded() {
        return Holder.HARDCODED;
    }

    private static LegBounds load() {
        try (InputStream in = LegBounds.class.getClassLoader().getResourceAsStream(RESOURCE)) {
            if (in == null) {
                LOG.warning(RESOURCE + " is not on the classpath: multi-leg searches run without bounds");
                return NONE;
            }
            return read(in);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read " + RESOURCE, e);
        }
    }

    /**
     * {half burns, Hazards} from each of {@code map}'s nodes to {@code target}, by the
     * map's own index. All zero, which bounds nothing, on a map these matrices do not cover.
     */
    byte[][] rowsFor(SolarMap map, MapNode target) {
        byte[] burns = new byte[map.nodeCount()];
        byte[] hazards = new byte[map.nodeCount()];
        byte[][] row = rows.get(target.id());
        if (row == null) return new byte[][] {burns, hazards};
        for (MapNode node : map.allNodes()) {
            Integer at = indexOfNode.get(node.id());
            if (at == null) return new byte[][] {new byte[map.nodeCount()], new byte[map.nodeCount()]};
            int i = map.indexOf(node);
            burns[i] = row[0][at];
            hazards[i] = row[1][at];
        }
        return new byte[][] {burns, hazards};
    }

    /** The hash of the map these matrices were computed from. */
    public long mapHash() {
        return mapHash;
    }

    /** Least half burns from {@code from} to {@code target}, 255 if there is no way, -1 if the matrix has no such cell. */
    public int halfBurns(String from, String target) {
        return cell(0, from, target);
    }

    /** Least Hazards from {@code from} to {@code target}, 255 if there is no way, -1 if the matrix has no such cell. */
    public int hazards(String from, String target) {
        return cell(1, from, target);
    }

    private int cell(int matrix, String from, String target) {
        byte[][] row = rows.get(target);
        Integer at = indexOfNode.get(from);
        return row == null || at == null ? -1 : row[matrix][at] & 0xFF;
    }

    /** Every Space a leg may end on, the rows {@link #main} writes. */
    public static List<String> targets(SolarMap map) {
        List<String> out = new ArrayList<>();
        for (MapNode n : map.allNodes()) if (MoveRules.canStop(n)) out.add(n.id());
        return out;
    }

    /** Fingerprint of what the matrices read from the map. */
    public static long mapHash(SolarMap map) {
        StringBuilder text = new StringBuilder();
        for (String id : new TreeSet<>(map.nodesById().keySet())) {
            MapNode n = map.nodeById(id);
            text.append(id).append(':').append(n.type()).append(':').append(n.landing()).append(':').append(n.hazard())
                    .append(':').append(n.flybyBoost()).append(':').append(n.solarOberth());
            TreeSet<String> edges = new TreeSet<>();
            for (MapNode to : map.neighboursOf(n)) edges.add(to.id() + "=" + map.edgeLabel(n, to));
            text.append(edges).append('\n');
        }
        long hash = 0xcbf29ce484222325L;
        for (byte b : text.toString().getBytes(StandardCharsets.UTF_8)) hash = (hash ^ b) * 0x100000001b3L;
        return hash;
    }

    /** Computes the rows of {@code targets} from the map; {@link #main} does this for all of them. */
    public static LegBounds compute(SolarMap map, Collection<String> targets) {
        RelaxedGraph graph = new RelaxedGraph(map);
        Map<String, Integer> index = new LinkedHashMap<>();
        for (MapNode n : map.allNodes()) index.put(n.id(), map.indexOf(n));
        Map<String, byte[][]> rows = new ConcurrentHashMap<>();
        targets.parallelStream().forEach(id -> rows.put(id, graph.row(map.nodeById(id))));
        return new LegBounds(mapHash(map), index, rows);
    }

    private void write(Path file) throws IOException {
        try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(Files.newOutputStream(file)))) {
            out.writeLong(mapHash);
            String[] ids = new String[indexOfNode.size()];
            indexOfNode.forEach((id, i) -> ids[i] = id);
            out.writeInt(ids.length);
            for (String id : ids) out.writeUTF(id);
            TreeSet<String> targets = new TreeSet<>(rows.keySet());
            out.writeInt(targets.size());
            for (String id : targets) {
                out.writeUTF(id);
                out.write(rows.get(id)[0]);
                out.write(rows.get(id)[1]);
            }
        }
    }

    private static LegBounds read(InputStream raw) throws IOException {
        try (DataInputStream in = new DataInputStream(new GZIPInputStream(raw))) {
            long hash = in.readLong();
            int nodes = in.readInt();
            Map<String, Integer> index = new HashMap<>();
            for (int i = 0; i < nodes; i++) index.put(in.readUTF(), i);
            int targets = in.readInt();
            Map<String, byte[][]> rows = new HashMap<>();
            for (int t = 0; t < targets; t++) {
                String id = in.readUTF();
                byte[][] row = new byte[2][nodes];
                in.readFully(row[0]);
                in.readFully(row[1]);
                rows.put(id, row);
            }
            return new LegBounds(hash, index, rows);
        }
    }

    /** Writes the matrices of the default map. Argument: the file, normally {@code src/main/resources/} + {@value #RESOURCE}. */
    public static void main(String[] args) throws IOException {
        SolarMap map = MapLoader.loadDefault();
        long t = System.currentTimeMillis();
        LegBounds bounds = compute(map, targets(map));
        bounds.write(Path.of(args[0]));
        System.out.println(bounds.rows.size() + " targets over " + map.nodeCount() + " Spaces in "
                + (System.currentTimeMillis() - t) + " ms, " + Files.size(Path.of(args[0])) + " bytes");
    }

    /**
     * The map as states (Space, lane, Bonus Burns) with the costs of the relaxed rules, stored
     * backwards so one shortest-path run gives a whole row. The highest bonus stands for "endless":
     * it does not run out, which keeps the bound sound whatever the real bonus would be.
     */
    private static final class RelaxedGraph {
        private final SolarMap map;
        private final int endlessBonus;
        private final Map<String, Integer>[] laneIndex;
        private final int[] firstState;
        private final int stateCount;
        // Reverse adjacency: edges into state s are edgeStart[s] until edgeStart[s + 1].
        private final int[] edgeStart;
        private final int[] edgeFrom;
        private final byte[] edgeBurns;
        private final byte[] edgeHazards;

        @SuppressWarnings("unchecked")
        RelaxedGraph(SolarMap map) {
            this.map = map;
            int bonuses = 1;
            for (MapNode n : map.allNodes()) {
                bonuses += (n.isFlyby() ? n.flybyBoost() : 0) + (n.isRadhaz() ? MoveRules.MAG_SAIL_BELT_BONUS : 0);
            }
            this.endlessBonus = bonuses;
            int n = map.nodeCount();
            this.laneIndex = new Map[n];
            this.firstState = new int[n];
            int total = 0;
            for (int i = 0; i < n; i++) {
                MapNode node = map.nodeByIndex(i);
                Map<String, Integer> lanes = new HashMap<>();
                lanes.put("", 0);
                for (MapNode to : map.neighboursOf(node)) {
                    String out = map.edgeLabel(node, to);
                    if (out != null) lanes.putIfAbsent(out, lanes.size());
                }
                laneIndex[i] = lanes;
                firstState[i] = total;
                total += lanes.size() * (endlessBonus + 1);
            }
            this.stateCount = total;

            Edges edges = new Edges();
            for (int i = 0; i < n; i++) {
                MapNode node = map.nodeByIndex(i);
                for (Map.Entry<String, Integer> lane : laneIndex[i].entrySet()) {
                    String label = lane.getKey().isEmpty() ? null : lane.getKey();
                    List<Pathfinder.Neighbor> moves = Pathfinder.neighbors(map, node, label);
                    for (int bonus = 0; bonus <= endlessBonus; bonus++) addMoves(edges, i, node, label, bonus, moves);
                }
            }
            this.edgeStart = new int[stateCount + 1];
            for (int e = 0; e < edges.size; e++) edgeStart[edges.to[e] + 1]++;
            for (int s = 0; s < stateCount; s++) edgeStart[s + 1] += edgeStart[s];
            this.edgeFrom = new int[edges.size];
            this.edgeBurns = new byte[edges.size];
            this.edgeHazards = new byte[edges.size];
            int[] filled = Arrays.copyOf(edgeStart, stateCount);
            for (int e = 0; e < edges.size; e++) {
                int at = filled[edges.to[e]]++;
                edgeFrom[at] = edges.from[e];
                edgeBurns[at] = edges.burns[e];
                edgeHazards[at] = edges.hazards[e];
            }
        }

        private void addMoves(Edges edges, int nodeIdx, MapNode node, String label, int bonus, List<Pathfinder.Neighbor> moves) {
            int from = state(nodeIdx, label, bonus);
            // The movement ends here (H5e): the next one starts on no lane and with no bonus.
            if (MoveRules.canStop(node)) edges.add(from, state(nodeIdx, null, 0), 0, 0);
            for (Pathfinder.Neighbor move : moves) {
                MapNode dest = move.node();
                if (dest.equals(node)) {
                    // A change of lane: free turn, or a Pivot, which is free here.
                    edges.add(from, state(nodeIdx, move.direction(), bonus), 0, 0);
                    continue;
                }
                int destIdx = map.indexOf(dest);
                boolean oneWay = MoveRules.isOneWay(map.edgeLabel(node, dest));
                int hazard = dest.hazard() ? 1 : 0;
                if (dest.isBurn()) {
                    int cost = dest.landing().isZero() || dest.landing().numerator() * 2 != dest.landing().denominator()
                            ? FULL_BURN : HALF_BURN;
                    int after = dest.solarOberth() ? endlessBonus : bonus;
                    edges.add(from, state(destIdx, move.direction(), MoveRules.bonusAfterOneWay(after, oneWay, true)), cost, hazard);
                    if (bonus > 0 && MoveRules.bonusPaysBurn(dest)) {
                        int spent = dest.solarOberth() || bonus == endlessBonus ? endlessBonus : bonus - 1;
                        edges.add(from, state(destIdx, move.direction(), MoveRules.bonusAfterOneWay(spent, oneWay, true)), 0, hazard);
                    }
                } else if (dest.isSite()) {
                    // H2b: the movement ends on a Site, so the next one is all that is left of it.
                    edges.add(from, state(destIdx, null, 0), 0, hazard);
                } else {
                    int gained = (dest.isFlyby() ? dest.flybyBoost() : 0) + (dest.isRadhaz() ? MoveRules.MAG_SAIL_BELT_BONUS : 0);
                    int after = dest.solarOberth() ? endlessBonus : Math.min(bonus + gained, endlessBonus);
                    edges.add(from, state(destIdx, move.direction(), MoveRules.bonusAfterOneWay(after, oneWay, true)), 0, hazard);
                }
            }
        }

        private int state(int nodeIdx, String label, int bonus) {
            Integer lane = laneIndex[nodeIdx].get(label == null ? "" : label);
            return firstState[nodeIdx] + (lane == null ? 0 : lane) * (endlessBonus + 1) + bonus;
        }

        byte[][] row(MapNode target) {
            int n = map.nodeCount();
            byte[][] row = new byte[2][n];
            for (int matrix = 0; matrix < 2; matrix++) {
                int[] dist = shortest(map.indexOf(target), matrix == 0 ? edgeBurns : edgeHazards);
                for (int i = 0; i < n; i++) {
                    int d = dist[state(i, null, 0)];
                    if (d != Integer.MAX_VALUE && d >= UNREACHABLE) throw new IllegalStateException("a bound does not fit a byte: " + d);
                    row[matrix][i] = (byte) Math.min(d, UNREACHABLE);
                }
            }
            return row;
        }

        /** Shortest paths to every state of {@code targetIdx}, in a queue with one bucket per distance. */
        private int[] shortest(int targetIdx, byte[] weight) {
            int[] dist = new int[stateCount];
            Arrays.fill(dist, Integer.MAX_VALUE);
            IntStack[] buckets = new IntStack[UNREACHABLE + FULL_BURN + 1];
            for (int b = 0; b < buckets.length; b++) buckets[b] = new IntStack();
            int states = laneIndex[targetIdx].size() * (endlessBonus + 1);
            for (int s = 0; s < states; s++) {
                dist[firstState[targetIdx] + s] = 0;
                buckets[0].push(firstState[targetIdx] + s);
            }
            for (int d = 0; d < buckets.length; d++) {
                IntStack bucket = buckets[d];
                while (bucket.size > 0) {
                    int s = bucket.pop();
                    if (dist[s] != d) continue;
                    for (int e = edgeStart[s]; e < edgeStart[s + 1]; e++) {
                        int nd = d + weight[e];
                        if (nd < dist[edgeFrom[e]] && nd < buckets.length) {
                            dist[edgeFrom[e]] = nd;
                            buckets[nd].push(edgeFrom[e]);
                        }
                    }
                }
            }
            return dist;
        }
    }

    private static final class Edges {
        int size;
        int[] from = new int[1 << 16];
        int[] to = new int[1 << 16];
        byte[] burns = new byte[1 << 16];
        byte[] hazards = new byte[1 << 16];

        void add(int f, int t, int b, int h) {
            if (size == from.length) {
                from = Arrays.copyOf(from, size * 2);
                to = Arrays.copyOf(to, size * 2);
                burns = Arrays.copyOf(burns, size * 2);
                hazards = Arrays.copyOf(hazards, size * 2);
            }
            from[size] = f;
            to[size] = t;
            burns[size] = (byte) b;
            hazards[size] = (byte) h;
            size++;
        }
    }

    private static final class IntStack {
        int size;
        int[] items = new int[16];

        void push(int v) {
            if (size == items.length) items = Arrays.copyOf(items, size * 2);
            items[size++] = v;
        }

        int pop() {
            return items[--size];
        }
    }
}
