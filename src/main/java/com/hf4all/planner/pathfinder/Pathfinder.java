package com.hf4all.planner.pathfinder;

import com.hf4all.planner.config.Config;
import com.hf4all.planner.model.Fraction;
import com.hf4all.planner.model.FuelStrip;
import com.hf4all.planner.model.MapNode;
import com.hf4all.planner.model.NodeType;
import com.hf4all.planner.model.Season;
import com.hf4all.planner.model.SolarMap;
import com.hf4all.planner.rules.MoveRules;
import com.hf4all.planner.api.*;

import java.util.*;

/**
 * Multi-objective Pareto-optimal pathfinder for the HF4A solar map.
 *
 * <p>Mass-aware variant: the search tracks Wet Mass on the (non-linear)
 * fuel strip. Net thrust is recomputed at the start of each movement
 * (HF4A H3) using the engine's base thrust + the current weight-class
 * modifier (H3c) + the heliocentric solar modifier (H3c). Fractional
 * fuel consumption (H5b) accumulates across burns within a movement and
 * is rounded up at end-of-movement. With {@code allowFuelJettison}, the
 * player may dump fuel at the start of any turn to drop into a lighter
 * weight class — branched in the search only at amounts that actually
 * change the class (intermediate dumps are strictly Pareto-dominated).
 *
 * <p>The result is a search tree rooted at the starting position, plus
 * an endpoint index mapping each reachable site to the tree node IDs of
 * its Pareto-optimal arrival states.
 *
 * <p>{@link #traverseLegs} runs the same search for a flight through given
 * Spaces in order, with the Dry Mass changing at each of them and each leg on
 * its own engines. The state then also carries how many of the Spaces it has
 * been to, and the answer is the Pareto routes to the last one. Knowing where the
 * flight goes, it steers and prunes on {@link LegBounds}, which a plain search has no use for.
 */
public final class Pathfinder {

    private final SolarMap map;
    private final List<EngineSpec> engines;
    private final int dryMass;
    private final int initialFuelSteps;
    private final boolean allowFuelJettison;
    /** Year on the Sol Sunspot Cycle when turn 1 begins (1..12). Drives
     *  the season-aware gates: Belt Roll +2 in red (H10b), Venus flyby
     *  bonus blue-only (H8c), synodic-comet site/adjacent-space match. */
    private final int startingYear;

    /** Dry Mass per leg; a plain search has the one leg. Index n is the craft after the last Space. */
    private final int[] dryByLeg;
    /** Engines a turn-start may activate, per leg, as a bitmask over {@link #engines}. */
    private final long[] enginesByLeg;
    /** The node to reach per leg; {@code null} in a plain search, which has no such stops. */
    private final int[] legTargetIdx;
    /** The leg the seeds fly and their fuel: a flight whose first Space is the start has already changed mass there. */
    private int seedLeg;
    private int seedFuel;
    /** The Pareto routes to the flight's last Space so far, the shortest path per cost vector. */
    private List<LegArrival> legArrivals;
    /** The most fuel a craft settled on leg [i]'s Space with [f] fuel steps can end the flight with, -1 if it cannot finish. */
    private int[][] fuelCeiling;
    /** {@link LegBounds}: at least this many half burns and Hazards from a node [n] to leg [i]'s Space. */
    private byte[][] legHalfBurns;
    private byte[][] legHazards;
    /** The cheapest burn of leg [i]'s engines. */
    private Fraction[] legBurnFuel;
    /** The most net thrust leg [i] can ever have: lightest craft, best solar zone, afterburning. */
    private int[] legMaxThrust;
    /** At least this many Turns and Hazards the legs after [i] add. */
    private int[] laterTurns;
    private int[] laterHazards;
    /** The iteration cap stopped this run. */
    private boolean truncatedRun;

    // Search-scoped mutable state — initialised in run(), shared with the
    // lazy-jettison helpers so they can enqueue alternatives without
    // threading the queue + frontier map through every call.
    //
    // The frontier is keyed by the full comparability context
    // (nodeIdx, engineIndex, entryLabel, prevNodeIdx) so every bucket
    // contains only states that are directly comparable via notDominatedBy.
    // Keying on just nodeIdx would fold incomparable states together and
    // force every dominance check to re-test the context discriminators —
    // a large class of wasted work on maps with multi-engine / labelled-
    // edge traffic.
    private Map<FrontierKey, List<SearchState>> bestFound;
    private Frontier queue;

    /** Option A — scoped thrust dominance. Per-query (NOT static: searches run
     *  concurrently) map from node to the highest clearable gate "thrust needed"
     *  reachable within the hop horizon. {@code null} disables the feature. */
    private Map<MapNode, Integer> thrustGateCap;

    /** Proposal 1 — thrust-in-key dominance. When &gt; 0, every state's frozen
     *  net thrust (clamped to this cap) plus its afterburn bit becomes part of
     *  the {@link FrontierKey}, so states with behaviourally distinct thrust
     *  are never compared (sound), while states above the cap collapse (no
     *  clearable gate distinguishes them and every belt roll floors the same).
     *  0 disables the feature (falls back to Option A / off). Per-query. */
    private int keyThrustCap;

    /** Sound once-per-move-site dominance (pathfinder.dom.bonusSitesSound,
     *  default OFF — measured ~9× slower; see SearchState.notDominatedBy). */
    private boolean bonusSitesSound;

    /** Lazy thrust-boost branching (pathfinder.boost.lazy, default ON; renamed
     *  from {@code pathfinder.ab.lazy} when fuel jettison and afterburn were
     *  unified into the single {@link ThrustBoost} mechanism). When true,
     *  {@link #addTurnStartStates} emits only the no-afterburn branch per
     *  engine; the afterburn sibling is spawned on demand by
     *  {@link #maybeSpawnBoostAlt} at the points where the +gain could
     *  actually change a route (see that method's trigger taxonomy). When
     *  false, the eager branch B in {@code addTurnStartStates} is restored:
     *  every AB-capable engine emits its AB variant at every turn-start — this
     *  is the eager full-menu validation harness for A/B comparison against
     *  the lazy default. Read fresh in {@link #run} like the
     *  {@code pathfinder.dom.*} flags. */
    private boolean abLazy;

    /** Total states enqueued this run — reported when {@code pathfinder.stats}
     *  is set. Iterations + enqueues are deterministic per (query, flags), so
     *  they benchmark search-space size independent of clock speed / power
     *  state, unlike wallclock. */
    private long statEnqueued;

    // Streaming support. {@code sink} is non-null only for a streaming run;
    // the plain traverse() path leaves it null and therefore skips every
    // year-boundary bookkeeping branch below, staying perf-identical.
    private PartialSink sink;
    private String startNodeId;
    // queuedByTurn[t] = number of states with turn == t currently in the
    // priority queue. Once it (and every lower bucket) hits zero, mission
    // year t can gain no further route — turn is monotonic non-decreasing
    // across expansion — so its partial is final and we publish it. Allocated
    // only when streaming. minQueuedTurn / emittedYear are the advancing
    // cursor over fully-drained years.
    private int[] queuedByTurn;
    private int minQueuedTurn;
    private int emittedYear;
    // Delta emission: a stable tree-node id per on-path SearchState (assigned
    // once, reused across every chunk), the running id counter (0 = synthetic
    // root), whether the root has been emitted, and which (endpoint nodeId →
    // output-cost vector) pairs have already been sent. Together these let each
    // chunk transmit only the newly-finalised subtree, so the whole tree crosses
    // the wire exactly once.
    //
    // The sent-set is keyed by COST VECTOR, not tree id: a per-year finalPrune
    // may pick a different state object as the representative for the same
    // output-cost vector across emits (its tie-break depends on bestFound's
    // growing iteration order), and ids are per-object. Deduping by cost vector
    // makes the stream emit exactly one route per (node, cost vector), matching
    // the one-shot finalPrune instead of double-counting the re-picked route.
    private IdentityHashMap<SearchState, Integer> streamNodeId;
    private int streamNextId;
    private boolean rootEmitted;
    private Map<String, Set<String>> sentEndpointCostVectors;

    /** Frontier-bucket key: groups states that are directly comparable by
     *  the {@link SearchState#notDominatedBy} context gates.
     *
     *  <p>{@code turnMod12} ({@code (turn-1) % 12}) discriminates states by
     *  position in the 12-year Sunspot Cycle (K1). Two states in the same
     *  mod-12 class are at the same calendar year, so every future event
     *  (Belt-Roll +2 in red H10b, synodic-comet gating B7h, Venus blue-only
     *  H8c) lands on the same season for both — they are fully comparable
     *  on the turn dim and lower-turn dominates. Two states in different
     *  mod-12 classes have different calendar years going forward; their
     *  future season-conditioned costs may diverge in either direction, so
     *  they must remain incomparable on turn even when otherwise tied.
     *
     *  <p>This is the "identical-except-turn ⇒ incomparable, with cycle
     *  closure at 12 turns" rule — the user's "up to 11 more turns
     *  tolerance" specified literally. A coarser season-bucket (3 buckets
     *  instead of 12) was tried as a performance hedge but is incorrect:
     *  it allowed a turn-5-yellow state to dominate a turn-8-yellow state
     *  even though their downstream radhaz crossings may fall in different
     *  seasons (turn 13 red vs turn 16 yellow → +2 penalty asymmetry).
     *
     *  <p>{@code thrustKey} / {@code afterburned} (Proposal 1): the frozen
     *  net thrust clamped to the global sound cap, and the once-per-move
     *  afterburn bit. Frozen thrust changes future costs in ways no other
     *  dimension captures — gate clearance (landing/liftoff/landing-burn)
     *  and belt-roll mitigation ({@code rad − thrust}) — for the remainder
     *  of the current movement, and movement reach is unbounded (free
     *  coasting), so no hop horizon is sound. Clamping at the global cap is
     *  sound because above it every clearable gate clears and every belt
     *  roll floors identically. The afterburn bit matters via the Solar
     *  Oberth afterburn bonus (H8e). {@code decommissioned} separates states whose set of
     *  permanently dead engines differs — a state that lost its sail must
     *  never displace one that kept it. All three are sentinel (0/false/0)
     *  when the feature is off.
     */
    private record FrontierKey(int nodeIdx, int engineIndex,
                               String entryLabel, int prevNodeIdx,
                               int turnMod12, int thrustKey, boolean afterburned,
                               long decommissioned, int legIndex) {
        /** The generated record hash of several small dense ints clusters
         *  badly in a multi-hundred-thousand-key HashMap (the String ids it
         *  replaced hashed wide). Fibonacci-mix each component so nearby
         *  indices land in distant buckets. equals() stays generated. */
        @Override
        public int hashCode() {
            int h = nodeIdx;
            h = h * 0x9E3779B1 + prevNodeIdx;
            h = h * 0x9E3779B1 + turnMod12;
            h = h * 0x9E3779B1 + engineIndex;
            h = h * 0x9E3779B1 + thrustKey;
            h = h * 0x9E3779B1 + (afterburned ? 1 : 0);
            h = h * 0x9E3779B1 + (int) (decommissioned ^ (decommissioned >>> 32));
            h = h * 0x9E3779B1 + (entryLabel == null ? 0 : entryLabel.hashCode());
            // Mixed only when set: a plain search keeps its exact bucket order,
            // and with it the representative route finalPrune picks per cost.
            if (legIndex != 0) h = h * 0x9E3779B1 + legIndex;
            return h ^ (h >>> 16);
        }

        /** The record's equality, written out (speed-01): the generated one goes through method handles. */
        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof FrontierKey k)) return false;
            return nodeIdx == k.nodeIdx && prevNodeIdx == k.prevNodeIdx && engineIndex == k.engineIndex
                    && turnMod12 == k.turnMod12 && thrustKey == k.thrustKey && afterburned == k.afterburned
                    && decommissioned == k.decommissioned && legIndex == k.legIndex
                    && Objects.equals(entryLabel, k.entryLabel);
        }
    }


    private FrontierKey keyOf(SearchState s) {
        int turnMod = ((s.turn - 1) % 12 + 12) % 12;
        int thrustKey = keyThrustCap > 0 ? Math.min(s.thrust, keyThrustCap) : 0;
        boolean ab = keyThrustCap > 0 && s.afterburnedThisMove();
        long decom = keyThrustCap > 0 ? s.decommissionedEngines : 0L;
        return new FrontierKey(s.nodeIdx, s.engineIndex, s.entryLabel,
                s.previousNodeIdx, turnMod, thrustKey, ab, decom, s.legIndex);
    }

    private static final int MAX_TURNS = Config.searchMaxTurns();
    private static final int MAX_ITERATIONS = Config.searchMaxIterations();

    /** Canonical ordering for the priority queue: earliest turn first, then
     *  more remaining fuel (cheaper plans), then fewer hazards. */
    private static final Comparator<SearchState> BY_COST =
            Comparator.comparingInt((SearchState s) -> s.turn)
                      .thenComparingInt(s -> -s.fuelStepsRemaining)
                      .thenComparingInt(s -> s.hazards);

    // -------------------------------------------------------------------------
    // Frontier — the expansion queue for the Pareto label-correcting BFS.
    //
    // At the scale this search runs (5–11M live entries per heavy query), the
    // dominant cost of a binary-heap PriorityQueue is not the O(log n) shape
    // work but the sheer VOLUME of BY_COST comparator invocations: each push
    // and pop sifts through log2(n) ≈ 23 levels, and every level runs the
    // three-key comparator (turn, −fuel, hazards). That is tens of millions of
    // comparator calls, and they dominate the profile.
    //
    // The insight that unlocks an O(1) structure is that both leading BY_COST
    // keys have a small, fixed integer range verified in the surrounding code:
    //   * turn ∈ [1, MAX_TURNS]  — states with turn > MAX_TURNS are filtered
    //     out before enqueue (see the `next.turn > MAX_TURNS` guards in the
    //     search loop and waitTurn), so nothing above the bound ever lands here.
    //   * fuelStepsRemaining ∈ [0, 56] — the fuel-strip geometry bound enforced
    //     by FuelStrip.validateFuelSteps (wetStep ≤ 56).
    // A value in a bounded integer range needs no comparator to be ordered — a
    // radix (bucket) layout indexes it directly. That is Implementation A.
    // -------------------------------------------------------------------------

    /** Abstraction over the expansion queue so the search can swap a bucketed
     *  radix frontier for the classic binary-heap frontier at runtime without
     *  touching the loop. Both implementations honour the same primary/secondary
     *  ordering; they differ only in whether they pay the comparator cost. */
    private interface Frontier {
        void add(SearchState s);
        /** Add under an order other than the state's own turn and fuel, for the A* of a multi-leg flight. */
        default void add(SearchState s, int turn, int fuel) { add(s); }
        SearchState poll();
        boolean isEmpty();
    }

    /** Upper bound (inclusive) on {@code fuelStepsRemaining} — the fuel-strip
     *  geometry caps the Wet chit at step 56 (FuelStrip.validateFuelSteps),
     *  so the fuel axis of the radix buckets needs indices 0..56. */
    private static final int MAX_FUEL_STEPS = 56;

    /**
     * Implementation A — a turn-bucketed radix frontier that reproduces the
     * primary and secondary keys of {@link #BY_COST} in O(1) per add/poll,
     * with no comparator calls at all.
     *
     * <p><b>Ordering contract.</b> Polls emerge in exactly BY_COST's first two
     * keys: turn ascending (primary), then fuelStepsRemaining <em>descending</em>
     * (secondary — more remaining fuel is a cheaper plan), FIFO within a
     * (turn, fuel) bucket. BY_COST's tertiary key (hazards ascending) is
     * <em>intentionally dropped</em>: it only ever broke ties between states
     * already equal on turn and fuel, and the Pareto frontier / output-prune
     * stages downstream do not depend on that tie-break for correctness — they
     * re-derive the true Pareto set. Two states equal on (turn, fuel) but
     * differing on hazards will therefore pop in insertion order rather than
     * hazards order; this changes only the exploration sequence, never the set
     * of routes found.
     *
     * <p><b>Layout.</b> {@code buckets[turn][fuel]} is a lazily-allocated grid
     * of FIFO deques. Turn is the major axis (ascending scan) and fuel the minor
     * axis (descending scan), matching the key precedence above. Rows and cells
     * are allocated on first use to keep the memory footprint proportional to
     * the live turn/fuel combinations rather than MAX_TURNS × 57.
     *
     * <p><b>Cursors.</b> {@code turnCursor} is the lowest turn known to possibly
     * hold work; {@code fuelCursor} is the highest fuel index scanned so far
     * within {@code turnCursor}. Turn is monotonic across expansion (children
     * are same-turn or turn+1; lazy-jettison alts are same-turn), so the poll
     * cursor normally only ever advances forward. add() nonetheless moves the
     * cursor <em>back</em> if an entry ever lands strictly below it — cheap
     * (a couple of comparisons and assignments) and defensive, so a stray
     * lower-turn or higher-fuel insert can never be stranded behind the cursor.
     */
    private static final class RadixFrontier implements Frontier {
        private final int maxTurn;
        // buckets[turn][fuel]; rows and cells allocated lazily.
        @SuppressWarnings("unchecked")
        private final ArrayDeque<SearchState>[][] buckets;
        private int size;
        // Poll cursor: turnCursor = lowest turn that may hold work; fuelCursor =
        // current fuel index within that turn (scanned high→low). Both start at
        // the "nothing scanned yet" origin (turn 1, fuel = MAX_FUEL_STEPS).
        private int turnCursor;
        private int fuelCursor;

        @SuppressWarnings("unchecked")
        RadixFrontier(int maxTurn) {
            this.maxTurn = maxTurn;
            // Index by turn directly (1..maxTurn); slot 0 unused so no −1 offset.
            this.buckets = new ArrayDeque[maxTurn + 1][];
            this.turnCursor = 1;
            this.fuelCursor = MAX_FUEL_STEPS;
        }

        @Override
        public void add(SearchState s) {
            add(s, s.turn, s.fuelStepsRemaining);
        }

        @Override
        public void add(SearchState s, int turn, int fuel) {
            // turn is guaranteed in [1, maxTurn] by the enqueue-time filters;
            // clamp defensively so a stray value can never index out of bounds.
            if (turn < 1) turn = 1;
            else if (turn > maxTurn) turn = maxTurn;
            if (fuel < 0) fuel = 0;
            else if (fuel > MAX_FUEL_STEPS) fuel = MAX_FUEL_STEPS;

            ArrayDeque<SearchState>[] row = buckets[turn];
            if (row == null) {
                row = new ArrayDeque[MAX_FUEL_STEPS + 1];
                buckets[turn] = row;
            }
            ArrayDeque<SearchState> cell = row[fuel];
            if (cell == null) {
                cell = new ArrayDeque<>();
                row[fuel] = cell;
            }
            cell.addLast(s);            // FIFO within a (turn, fuel) bucket
            size++;

            // Keep the cursor at or below any live entry. Turn monotonicity
            // means this branch is essentially never taken during normal
            // expansion, but honouring it keeps correctness independent of that
            // assumption: an entry must never sit behind the scan position.
            if (turn < turnCursor) {
                turnCursor = turn;
                fuelCursor = fuel;
            } else if (turn == turnCursor && fuel > fuelCursor) {
                fuelCursor = fuel;
            }
        }

        @Override
        public SearchState poll() {
            if (size == 0) return null;
            // Advance (turn asc, fuel desc) to the next non-empty bucket. The
            // total scan work across a whole search is bounded by
            // maxTurn × (MAX_FUEL_STEPS + 1) cell visits plus the pops, so this
            // stays O(1) amortised per element — no comparator ever runs.
            while (turnCursor <= maxTurn) {
                ArrayDeque<SearchState>[] row = buckets[turnCursor];
                if (row != null) {
                    while (fuelCursor >= 0) {
                        ArrayDeque<SearchState> cell = row[fuelCursor];
                        if (cell != null && !cell.isEmpty()) {
                            SearchState s = cell.pollFirst();
                            size--;
                            return s;
                        }
                        fuelCursor--;
                    }
                }
                // Row exhausted (or absent): drop to the next turn, rewind the
                // fuel scan to the top (highest fuel first within the new turn).
                turnCursor++;
                fuelCursor = MAX_FUEL_STEPS;
            }
            return null; // size said non-empty but nothing found — unreachable
        }

        @Override
        public boolean isEmpty() {
            return size == 0;
        }
    }

    /** Implementation B — a thin wrapper around the classic binary-heap
     *  {@link PriorityQueue} ordered by {@link #BY_COST}. Retained as the
     *  reference frontier for A/B comparison against {@link RadixFrontier};
     *  selected when {@code pathfinder.queue.radix=false}. */
    private static final class HeapFrontier implements Frontier {
        private final PriorityQueue<SearchState> pq = new PriorityQueue<>(BY_COST);

        @Override
        public void add(SearchState s) { pq.add(s); }

        @Override
        public SearchState poll() { return pq.poll(); }

        @Override
        public boolean isEmpty() { return pq.isEmpty(); }
    }

    /** Package-private (rather than private) so unit tests in this package
     *  can build an instance directly to exercise instance methods like
     *  {@link #boostMenu} without going through a full {@link #traverse} run. */
    Pathfinder(SolarMap map, List<EngineSpec> engines,
                       int dryMass, int initialFuelSteps,
                       boolean allowFuelJettison,
                       int startingYear) {
        this(map, engines, dryMass, initialFuelSteps, allowFuelJettison, startingYear,
                new int[] {dryMass}, new long[] {-1L}, null);
    }

    private Pathfinder(SolarMap map, List<EngineSpec> engines,
                       int dryMass, int initialFuelSteps,
                       boolean allowFuelJettison,
                       int startingYear,
                       int[] dryByLeg, long[] enginesByLeg, int[] legTargetIdx) {
        this.map = map;
        this.engines = engines;
        this.dryMass = dryMass;
        this.initialFuelSteps = initialFuelSteps;
        this.allowFuelJettison = allowFuelJettison;
        this.startingYear = startingYear;
        this.dryByLeg = dryByLeg;
        this.enginesByLeg = enginesByLeg;
        this.legTargetIdx = legTargetIdx;
        this.seedFuel = initialFuelSteps;
    }

    /** Season at the start of a given mission turn (turn 1 = startingYear).
     *  Pure function — no Pareto-frontier interaction beyond what {@code turn}
     *  already provides as a search dimension. */
    private Season seasonAtTurn(int turn) {
        return Season.atYear(startingYear + turn - 1);
    }

    // -------------------------------------------------------------------------
    // Option A — scoped thrust dominance precompute
    // -------------------------------------------------------------------------

    /** Hop horizon for thrust sensitivity: how far ahead of a thrust gate a
     *  state can still be when the gate matters (a movement's reach). */
    private int thrustScopeHops() {
        return Integer.getInteger("pathfinder.dom.thrustScopeHops", 5);
    }

    /**
     * Per node, the maximum gate "thrust needed to clear" reachable within the
     * hop horizon — the clamp cap used by {@link SearchState#notDominatedBy}.
     * Nodes absent from the map have no reachable gate (pure-fuel dominance).
     *
     * <p>Only gates a ship in this query could actually clear are counted
     * ({@code need ≤ maxAchievableThrust}): a gate no weight class can clear is
     * never contested, so it would only bloat the frontier with no route to
     * preserve. Built with a bounded BFS from each gate over the undirected
     * graph (an over-approximation of in-movement reachability — safe: it only
     * widens the sensitive zone, never narrows it).
     */
    private Map<MapNode, Integer> computeThrustGateCaps() {
        int hops = thrustScopeHops();
        int maxAch = maxAchievableThrust();

        Map<MapNode, Integer> need = new IdentityHashMap<>();
        for (MapNode n : map.allNodes()) {
            int g = gateNeed(n);
            if (g > 0 && g <= maxAch) need.put(n, g);
        }

        Map<MapNode, Integer> caps = new IdentityHashMap<>();
        for (var entry : need.entrySet()) {
            int gn = entry.getValue();
            // Bounded BFS from this gate; every node within `hops` takes the max.
            Map<MapNode, Integer> dist = new IdentityHashMap<>();
            Deque<MapNode> q = new ArrayDeque<>();
            dist.put(entry.getKey(), 0);
            q.add(entry.getKey());
            while (!q.isEmpty()) {
                MapNode u = q.poll();
                int du = dist.get(u);
                caps.merge(u, gn, Math::max);
                if (du == hops) continue;
                for (MapNode v : map.neighboursOf(u)) {
                    if (!dist.containsKey(v)) {
                        dist.put(v, du + 1);
                        q.add(v);
                    }
                }
            }
        }
        return caps;
    }

    /** Scoped-thrust clamp cap for a node (0 = no reachable gate / feature off). */
    private int thrustCapFor(MapNode node) {
        if (thrustGateCap == null) return 0;
        Integer c = thrustGateCap.get(node);
        return c == null ? 0 : c;
    }

    /**
     * Proposal 1 — the global sound thrust clamp. Two frozen-thrust values at
     * or above this cap are behaviourally identical anywhere on the map:
     * <ul>
     *   <li>every clearable gate clears ({@code maxClearableGateNeed});</li>
     *   <li>every belt roll floors to 0 even with the season-RED +2
     *       ({@code maxRadiation + 2}, H10b).</li>
     * </ul>
     * Values below the cap can differ in future cost, so they stay distinct
     * in the {@link FrontierKey}. Unlike the per-node hop-horizon cap this
     * needs no reachability assumption — movement reach is unbounded via
     * free coasting, so only a map-global bound is sound.
     */
    private int computeGlobalThrustCap() {
        int maxAch = maxAchievableThrust();
        int cap = 0;
        boolean oberth = false;
        boolean hazard = false;
        for (MapNode n : map.allNodes()) {
            int g = gateNeed(n);
            if (g <= maxAch) cap = Math.max(cap, g);
            if (n.radiation() > 0) cap = Math.max(cap, n.radiation() + 2);
            oberth |= n.solarOberth();
            hazard |= n.hazard();
        }
        // Zero-cap guard: keyOf keys the afterburn bit AND the dead-engine mask
        // only when the cap is positive. On a map with no clearable gate and no
        // belt the cap would be 0, dropping both even though each can still
        // change future costs in ways no dominance axis captures:
        //  - H8e (afterburn bit): a pending Solar-Oberth afterburn bonus distinguishes an
        //    afterburned state from its no-AB sibling for the rest of the
        //    movement — the no-AB sibling would unsoundly dominate it once the
        //    extra burns are spent, pre-harvest. Needs an Oberth node and an
        //    AB-capable engine to matter.
        //  - H6b (dead-engine mask): a decommissioned sail bars that engine
        //    from every future turn-start (engineOperationalAt), which no
        //    Pareto dimension mirrors — a dead-sail state that skipped a
        //    detour could dominate and prune a live-sail state whose best
        //    plans need the sail. Needs a hazard node and an engine that
        //    decommissions on aerobrake to matter.
        // Floor the cap at 1 when either arm is live so both key components
        // stay armed. The resulting min(thrust, 1) merges all positive
        // thrusts, which is sound here: with no gates and no belts, frozen
        // thrust acts only through the burns budget, which is already a
        // dominance axis.
        if (cap == 0 && ((oberth && anyEngineCanAfterburn())
                      || (hazard && anyEngineDecommissions()))) {
            cap = 1;
        }
        return cap;
    }

    /** True if any engine in this query can afterburn (H3a). */
    private boolean anyEngineCanAfterburn() {
        for (EngineSpec e : engines) {
            if (e.canAfterburn()) return true;
        }
        return false;
    }

    /** True if any engine in this query is destroyed by an aerobrake hazard
     *  entry (H6b — sails). */
    private boolean anyEngineDecommissions() {
        for (EngineSpec e : engines) {
            if (e.decommissionsOnAerobrake()) return true;
        }
        return false;
    }

    /** Thrust required to clear a node's gate, or 0 if it has none. Sites gate
     *  landing AND liftoff at {@code thrust > siteSize} (need = size+1);
     *  landing-burn nodes gate at {@code thrust ≥ thrustRequired}. */
    private static int gateNeed(MapNode n) {
        if (n.isSite() && n.thrustRequired() > 0) return n.thrustRequired() + 1;
        if (!n.landing().isZero() && n.thrustRequired() > 0) return n.thrustRequired();
        return 0;
    }

    /** Upper bound on net thrust any engine in this query can reach: base +
     *  the lightest weight class (+2 Wisp) + best-case solar zone (solar only)
     *  + afterburn gain (if able). Gates above this are never clearable. */
    private int maxAchievableThrust() {
        int bestSolar = 0;
        for (MapNode n : map.allNodes()) bestSolar = Math.max(bestSolar, n.solarMod());
        int best = 0;
        for (EngineSpec e : engines) {
            int t = e.baseThrust() + 2
                    + (e.solarPowered() ? Math.max(bestSolar, 0) : 0)
                    + (e.canAfterburn() ? e.afterburnThrustGain() : 0);
            best = Math.max(best, t);
        }
        return best;
    }

    // -------------------------------------------------------------------------
    // Public entry point
    // -------------------------------------------------------------------------

    /**
     * Callback for {@link #traverseStreaming}: receives each cumulative
     * partial result as a mission year is fully planned, then a final
     * {@code done} chunk. Implementations typically serialise the chunk to
     * the HTTP response; throwing from {@code accept} (e.g. on client
     * disconnect) unwinds the search and stops it promptly.
     */
    @FunctionalInterface
    public interface PartialSink {
        void accept(TraverseStreamChunk chunk);
    }

    /** Non-streaming entry point — runs the search to completion and returns
     *  the full result. Behaviour is unchanged from before streaming existed;
     *  every test and the benchmark use this form. */
    public static TraverseResponse traverse(SolarMap map, TraverseRequest request) {
        return traverseInternal(map, request, null);
    }

    /** Streaming entry point — same search, but pushes a cumulative partial
     *  result to {@code sink} each time a mission year is fully planned, plus
     *  a final {@code done} chunk carrying the complete result. On a
     *  validation failure the lone {@code done} chunk carries the error. */
    public static void traverseStreaming(SolarMap map, TraverseRequest request, PartialSink sink) {
        traverseInternal(map, request, sink);
    }

    private static TraverseResponse traverseInternal(SolarMap map, TraverseRequest request,
                                                     PartialSink sink) {
        MapNode start = map.nodeById(request.startNodeId());
        String validationMsg = validationError(map, request, start);
        if (validationMsg != null) {
            TraverseResponse err = error(request.startNodeId(), validationMsg);
            // Deliver validation failures through the same channel so the
            // frontend's streaming reader sees a uniform shape: one done chunk,
            // year 0, nothing planned, with the message carried in `status`.
            if (sink != null) {
                sink.accept(new TraverseStreamChunk(0, MAX_TURNS, true,
                        request.startNodeId(), List.of(), Map.of(), validationMsg));
            }
            return err;
        }
        return new Pathfinder(map, request.engines(),
                request.dryMass(), request.fuelSteps(),
                request.allowFuelJettison(),
                request.startingYear()).run(start, sink);
    }

    /** Shared request validation for both entry points. Returns the error
     *  message, or {@code null} when the request is runnable. Check order
     *  matches the original traverse() so the error text is unchanged. */
    private static String validationError(SolarMap map, TraverseRequest request, MapNode start) {
        if (start == null) return "unknown node: " + request.startNodeId();
        if (request.engines() == null || request.engines().isEmpty()) {
            return "at least one engine required";
        }
        try {
            FuelStrip.validateFuelSteps(request.dryMass(), request.fuelSteps());
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
        int year = request.startingYear();
        if (year < 1 || year > 12) {
            return "startingYear must be in 1..12 (got " + year + ")";
        }
        return null;
    }

    private static TraverseResponse error(String startId, String message) {
        return new TraverseResponse(startId, null, Map.of(), message);
    }

    // -------------------------------------------------------------------------
    // A flight through given Spaces
    // -------------------------------------------------------------------------

    /**
     * Pareto routes of one craft through the request's Spaces in order: one pass over
     * the graph, whose states carry how many of the Spaces they have been to. Costs
     * and dominance work as in {@link #traverse}, per leg; the mass change at a Space
     * moves the state to the next leg (see {@link #endLeg}).
     */
    public static MultiLegResponse traverseLegs(SolarMap map, MultiLegRequest request) {
        return traverseLegs(map, request, LegBounds.hardcoded());
    }

    /** {@link #traverseLegs(SolarMap, MultiLegRequest)} on the given bounds; the routes must not depend on them. */
    public static MultiLegResponse traverseLegs(SolarMap map, MultiLegRequest request, LegBounds bounds) {
        String error = legsValidationError(map, request);
        if (error != null) {
            return new MultiLegResponse(request == null ? null : request.startNodeId(), List.of(), error, false);
        }
        List<MultiLegRequest.Leg> legs = request.legs();
        int n = legs.size();
        int[] dry = new int[n + 1];
        long[] allowed = new long[n + 1];
        int[] target = new int[n];
        dry[0] = request.dryMass();
        for (int i = 0; i < n; i++) {
            MultiLegRequest.Leg leg = legs.get(i);
            dry[i + 1] = Math.max(FuelStrip.MIN_DRY_MASS, dry[i] + leg.massChange());
            target[i] = map.indexOf(map.nodeById(leg.toNodeId()));
            if (leg.engineIndices() != null) {
                for (int e : leg.engineIndices()) allowed[i] |= 1L << e;
            }
        }
        return new Pathfinder(map, request.engines(), request.dryMass(), request.fuelSteps(),
                request.allowFuelJettison(), request.startingYear(), dry, allowed, target)
                .runLegs(map.nodeById(request.startNodeId()), legs, bounds);
    }

    /** What is wrong with the request, or null. */
    public static String legsValidationError(SolarMap map, MultiLegRequest request) {
        if (request == null) return "empty request";
        if (request.startNodeId() == null || request.startNodeId().isBlank()) return "startNodeId is required";
        MapNode start = map.nodeById(request.startNodeId());
        if (start == null) return "unknown node: " + request.startNodeId();
        if (!MoveRules.canStop(start)) return "cannot start on this space (HF4A H5e): " + request.startNodeId();
        if (request.engines() == null || request.engines().isEmpty()) return "at least one engine required";
        if (request.engines().size() > Long.SIZE) return "at most " + Long.SIZE + " engines allowed";
        if (request.startingYear() < 1 || request.startingYear() > 12) {
            return "startingYear must be in 1..12 (got " + request.startingYear() + ")";
        }
        try {
            FuelStrip.validateFuelSteps(request.dryMass(), request.fuelSteps());
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
        if (request.legs() == null || request.legs().isEmpty()) return "at least one leg required";
        String at = request.startNodeId();
        int dry = request.dryMass();
        for (int i = 0; i < request.legs().size(); i++) {
            MultiLegRequest.Leg leg = request.legs().get(i);
            String name = "leg " + (i + 1) + ": ";
            if (leg == null || leg.toNodeId() == null || leg.toNodeId().isBlank()) return name + "toNodeId is required";
            MapNode node = map.nodeById(leg.toNodeId());
            if (node == null) return name + "unknown node: " + leg.toNodeId();
            if (!MoveRules.canStop(node)) return name + "cannot stop on this space (HF4A H5e): " + leg.toNodeId();
            if (leg.toNodeId().equals(at)) {
                if (i > 0) return name + "the same space as the leg before: give one leg with the whole mass change";
            } else {
                if (leg.engineIndices() == null || leg.engineIndices().isEmpty()) return name + "at least one engine required";
                for (int e : leg.engineIndices()) {
                    if (e < 0 || e >= request.engines().size()) return name + "no engine " + e;
                }
                if (dry > FuelStrip.MAX_DRY_MASS) {
                    return name + "Dry Mass " + dry + " cannot move (at most " + FuelStrip.MAX_DRY_MASS + ", HF4A F2a)";
                }
            }
            dry = Math.max(FuelStrip.MIN_DRY_MASS, dry + leg.massChange());
            if (dry > FuelStrip.MAX_WET_MASS) {
                return name + "Dry Mass " + dry + " is past the end of the fuel strip (" + FuelStrip.MAX_WET_MASS + ")";
            }
            at = leg.toNodeId();
        }
        return null;
    }

    private MultiLegResponse runLegs(MapNode start, List<MultiLegRequest.Leg> legs, LegBounds bounds) {
        this.startNodeId = start.id();
        this.legArrivals = new ArrayList<>();
        prepareBounds(bounds);
        prepareSearch();
        // A first Space that is the start needs no flight: the craft loads and then leaves.
        if (legTargetIdx[0] == map.indexOf(start)) {
            LegMassChange change = massChangeAt(0, initialFuelSteps);
            if (change == null) {
                return new MultiLegResponse(start.id(), List.of(), "no room on the fuel strip for the mass at " + start.id(), false);
            }
            seedLeg = 1;
            seedFuel = change.fuelSteps();
            // legTargetIdx[1] differs from the start (validated), so the search cannot re-trigger here.
            if (legs.size() == 1) recordArrival(seedState(start), new LegMassChange(seedFuel, change.jettisoned()));
        }
        String stuck = noLiftoff(start);
        if (stuck == null) stuck = noLanding();
        if (stuck != null) return new MultiLegResponse(start.id(), List.of(), stuck, false);
        if (seedLeg < legs.size()) search(start);

        List<LegArrival> routes = new ArrayList<>(legArrivals);
        routes.sort(Comparator.<LegArrival>comparingInt(a -> a.state().turn)
                .thenComparingInt(a -> a.state().hazards)
                .thenComparingInt(a -> a.state().worstRadRoll)
                .thenComparingInt(a -> -a.fuelSteps()));
        List<MultiLegResponse.Route> out = new ArrayList<>();
        for (LegArrival a : routes) out.add(toRoute(a, start, legs));
        String status = !out.isEmpty() ? "ok"
                : truncatedRun ? "no route found before the search's iteration cap" : "no route through the given spaces";
        return new MultiLegResponse(start.id(), out, status, truncatedRun);
    }

    /**
     * The leg no engine can start, or null. A leg leaving a Site needs net thrust past its size (H6a) and the
     * lightest craft of the leg, afterburning, is the most thrust it will ever have there. A leg that cannot lift off
     * would otherwise only show after the search has exhausted the legs before it, which may take it to the iteration cap.
     */
    private String noLiftoff(MapNode start) {
        for (int leg = seedLeg; leg < legTargetIdx.length; leg++) {
            MapNode from = leg == 0 ? start : map.nodeByIndex(legTargetIdx[leg - 1]);
            if (!from.isSite()) continue;
            boolean lifts = false;
            for (int e = 0; e < engines.size(); e++) {
                if ((enginesByLeg[leg] & (1L << e)) == 0) continue;
                EngineSpec engine = engines.get(e);
                int thrust = effectiveThrust(e, from, 0, leg) + (engine.canAfterburn() ? engine.afterburnThrustGain() : 0);
                lifts |= MoveRules.poweredLanding(thrust, from.thrustRequired());
            }
            if (!lifts) {
                return "leg " + (leg + 1) + ": no engine of the leg can lift off " + from.id()
                        + " (size " + from.thrustRequired() + ") at Dry Mass " + dryByLeg[leg];
            }
        }
        return null;
    }

    /**
     * The leg whose Site no engine of the leg can land on, or null. As with {@link #noLiftoff}, this would
     * otherwise only show after the search has exhausted everything on the way, which may be the iteration cap.
     */
    private String noLanding() {
        for (int leg = seedLeg; leg < legTargetIdx.length; leg++) {
            MapNode site = map.nodeByIndex(legTargetIdx[leg]);
            if (site.isSite() && !canLand(site, legMaxThrust[leg])) {
                return "leg " + (leg + 1) + ": no engine of the leg can land on " + site.id()
                        + " (size " + site.thrustRequired() + ") at Dry Mass " + dryByLeg[leg];
            }
        }
        return null;
    }

    /** With this much net thrust: a way into {@code site} past its landing gate (H6a, H6b) and the lander burns before it (H5e). */
    private boolean canLand(MapNode site, int thrust) {
        Deque<MapNode> open = new ArrayDeque<>(List.of(site));
        Set<MapNode> seen = new HashSet<>(open);
        while (!open.isEmpty()) {
            MapNode to = open.poll();
            for (MapNode from : map.neighboursOf(to)) {
                if (MoveRules.isOneWay(map.edgeLabel(to, from))) continue;
                if (to == site && !MoveRules.poweredLanding(thrust, site.thrustRequired())
                        && !MoveRules.aerobrakeLanding(MoveRules.isOneWay(map.edgeLabel(from, to)), from.isDecorative(),
                                false, site.thrustRequired(), false)) {
                    continue;
                }
                if (from.landing().isZero()) return true;
                if (MoveRules.landerBurnThrustOk(from, thrust, true) && seen.add(from)) open.add(from);
            }
        }
        return false;
    }

    /** Strict Pareto dominance on the route's output costs, as {@link #outputDominates}. */
    private static boolean arrivalBeats(LegArrival a, LegArrival b) {
        SearchState x = a.state();
        SearchState y = b.state();
        return a.fuelSteps() >= b.fuelSteps() && x.turn <= y.turn
                && x.hazards <= y.hazards && x.worstRadRoll <= y.worstRadRoll
                && (a.fuelSteps() > b.fuelSteps() || x.turn < y.turn
                    || x.hazards < y.hazards || x.worstRadRoll < y.worstRadRoll);
    }

    private static boolean sameCosts(LegArrival a, LegArrival b) {
        SearchState x = a.state();
        SearchState y = b.state();
        return a.fuelSteps() == b.fuelSteps() && x.turn == y.turn
                && x.hazards == y.hazards && x.worstRadRoll == y.worstRadRoll;
    }

    /** Cuts a route's parent chain into its legs. */
    private MultiLegResponse.Route toRoute(LegArrival arrival, MapNode start, List<MultiLegRequest.Leg> legs) {
        List<SearchState> chain = new ArrayList<>();
        for (SearchState s = arrival.state(); s != null; s = s.parent) chain.add(s);
        Collections.reverse(chain);

        List<MultiLegResponse.Leg> out = new ArrayList<>();
        String from = start.id();
        int fuelAtStart = initialFuelSteps;
        int startTurn = 1;
        int next = 0;
        for (int leg = 0; leg < legs.size(); leg++) {
            List<MultiLegResponse.Step> path = new ArrayList<>();
            SearchState last = null;
            while (next < chain.size() && chain.get(next).legIndex == leg) {
                last = chain.get(next++);
                path.add(toStep(last));
            }
            // No state on a leg: the first Space was the start, the craft has not moved.
            int fuelAtArrival = last == null ? fuelAtStart : last.effectiveFuelStepsRemaining();
            int arrivalTurn = last == null ? startTurn : last.turn;
            LegMassChange change = massChangeAt(leg, fuelAtArrival);
            String to = legs.get(leg).toNodeId();
            out.add(new MultiLegResponse.Leg(from, to, startTurn, arrivalTurn, dryByLeg[leg],
                    fuelAtStart, fuelAtArrival,
                    dryByLeg[leg + 1] - dryByLeg[leg], change.jettisoned(), dryByLeg[leg + 1], change.fuelSteps(),
                    FuelStrip.wetMassAt(dryByLeg[leg + 1], change.fuelSteps()), path));
            from = to;
            fuelAtStart = change.fuelSteps();
            startTurn = last == null ? startTurn : arrivalTurn + 1;
        }
        SearchState end = arrival.state();
        int finalDry = dryByLeg[legs.size()];
        return new MultiLegResponse.Route(end.turn, end.hazards, end.worstRadRoll, arrival.fuelSteps(),
                finalDry, FuelStrip.wetMassAt(finalDry, arrival.fuelSteps()), out);
    }

    private MultiLegResponse.Step toStep(SearchState s) {
        int eff = s.effectiveFuelStepsRemaining();
        // As in buildResponse: the boost shows on the turn-start where it happened.
        boolean isTurnStart = s.turnStart == null;
        return new MultiLegResponse.Step(s.node.id(), eff, FuelStrip.wetMassAt(dryByLeg[s.legIndex], eff),
                isTurnStart ? s.jettisonedAtTurnStart() : 0,
                isTurnStart && s.afterburnedThisMove() ? engines.get(s.engineIndex).afterburnThrustGain() : 0,
                s.turn, s.hazards, s.worstRadRoll, s.engineIndex);
    }

    // -------------------------------------------------------------------------
    // Algorithm phases
    // -------------------------------------------------------------------------

    private TraverseResponse run(MapNode start, PartialSink sink) {
        this.sink = sink;
        this.startNodeId = start.id();
        prepareSearch();
        if (sink != null) {
            streamNodeId = new IdentityHashMap<>();
            streamNextId = 1;            // 0 is reserved for the synthetic root
            rootEmitted = false;
            sentEndpointCostVectors = new HashMap<>();
        }
        Map<FrontierKey, List<SearchState>> result = search(start);
        if (sink != null) {
            // Final message: flush any subtree deeper than the last partial year
            // and mark done. Every node has now been sent exactly once across the
            // deltas — there is no full resend.
            emitDelta(Integer.MAX_VALUE, MAX_TURNS, true);
            return null; // streaming callers ignore the return value
        }
        Map<String, List<SearchState>> endpoints = finalPrune(result, Integer.MAX_VALUE);
        return buildResponse(start.id(), endpoints);
    }

    /** Reads the search flags and creates the frontier. */
    private void prepareSearch() {
        // Thrust-dominance soundness, in preference order (flags read fresh each
        // run so a single JVM can A/B all modes):
        //   1. Proposal 1 (default): clamped frozen thrust + afterburn bit in the
        //      FrontierKey. Fully sound for thrust (gates AND radiation, no
        //      horizon); Option A's per-node caps are not computed.
        //   2. Option A (thrustKeyed=false, thrustScoped=true): per-node clamped
        //      thrust as an in-bucket dominance axis, hop-horizon scoped.
        //      Kept for A/B probes — known unsound (horizon + radiation).
        //   3. Off (both false): thrust ignored entirely (pre-fix behaviour).
        boolean thrustKeyed =
                Boolean.parseBoolean(System.getProperty("pathfinder.dom.thrustKeyed", "true"));
        this.keyThrustCap = thrustKeyed ? computeGlobalThrustCap() : 0;
        this.bonusSitesSound =
                Boolean.parseBoolean(System.getProperty("pathfinder.dom.bonusSitesSound", "false"));
        this.abLazy =
                Boolean.parseBoolean(System.getProperty("pathfinder.boost.lazy", "true"));
        this.thrustGateCap =
                (!thrustKeyed && Boolean.parseBoolean(
                        System.getProperty("pathfinder.dom.thrustScoped", "true")))
                        ? computeThrustGateCaps()
                        : null;
        // Frontier selection — read fresh each run so a single JVM can A/B the
        // radix and heap frontiers (same pattern as the pathfinder.dom.* flags
        // above). Default is the O(1) radix frontier; setting it false falls
        // back to the reference binary-heap frontier.
        boolean useRadix =
                Boolean.parseBoolean(System.getProperty("pathfinder.queue.radix", "true"));
        bestFound = new HashMap<>();
        queue = useRadix ? new RadixFrontier(MAX_TURNS) : new HeapFrontier();
    }

    /** Phase 1 — Pareto-optimal BFS. */
    private Map<FrontierKey, List<SearchState>> search(MapNode start) {

        // Seed: one initial state per engine. Weight class derived from the
        // user-supplied (dryMass, fuel); jettison at turn 1 is NOT a branch
        // — the player committed to the starting load by entering it.
        // Afterburn IS a branch on turn 1 though (eager): for engines that
        // can afterburn we emit both no-AB and AB variants alongside the
        // baseline so the search treats turn 1 like every other turn-start.
        List<SearchState> seeds = new ArrayList<>(engines.size() * 2);
        SearchState pseudoCurrent = seedState(start);
        addTurnStartStates(seeds, pseudoCurrent, seedFuel, /*jettisoned=*/ 0,
                /*turn=*/ 1, /*parent=*/ null);
        if (sink != null) {
            queuedByTurn = new int[MAX_TURNS + 2];
            minQueuedTurn = 1;
            emittedYear = 0;
        }
        for (SearchState s : seeds) {
            if (addIfBest(s, bestFound)) enqueue(s);
        }

        int iterations = 0;
        while (!queue.isEmpty()) {
            if (++iterations > MAX_ITERATIONS) break;

            SearchState current = queue.poll();
            // Decrement before the stale-skip so dominated (dropped) states
            // still free their turn bucket. turn is monotonic, so a bucket
            // reaching zero genuinely means that year has no more active work.
            if (sink != null) queuedByTurn[Math.min(current.turn, MAX_TURNS + 1)]--;
            if (!isStillBest(current, bestFound)) continue;

            // Reached the Space this leg flies to: the mass changes and the next
            // leg starts, or the flight is over. Flying on past it unchanged can
            // only come back no better.
            if (legTargetIdx != null) {
                if (current.nodeIdx == legTargetIdx[current.legIndex] && endLeg(current)) continue;
                if (beatenByArrival(current)) continue;
            }

            // Expand to graph neighbors - unless the move just landed on a Site
            // (H2b: entering a Site ends the movement; only the wait-turn below
            // continues from it, and the next turn may lift off).
            boolean landed = MoveRules.movementEndsOn(current.node, current.turnStart != null);
            for (Neighbor neighbor : landed ? List.<Neighbor>of() : getNeighbors(current)) {
                for (SearchState next : expandToNeighbor(current, neighbor)) {
                    if (!isAllowed(current, next)) {
                        // Lazy thrust-boost trigger: if this transition was
                        // blocked by a thrust gate, see if a jettison alt OR
                        // the afterburn sibling at the current turn-start
                        // would have unblocked it (both raise the frozen net
                        // thrust that the gate compares against). This site
                        // knows the concrete required thrust, so it passes it
                        // as minThrustNeeded — the cheapest option that clears
                        // the actual gate, not just "any improvement".
                        int req = requiredThrustForTransition(current.node, next.node);
                        if (req > current.thrust) {
                            maybeSpawnBoostAlt(current, req, TriggerKind.THRUST_GATE);
                        }
                        continue;
                    }
                    if (next.turn > MAX_TURNS) continue;
                    if (addIfBest(next, bestFound)) enqueue(next);
                }
            }

            // Wait-turn option. HF4A lets a player decline to move and just
            // advance the Sunspot Cube — so waitTurn is available not only
            // mid-turn (settling partial fuel after a move) but also at
            // turn-start (a no-move turn that costs nothing). Without the
            // turn-start branch the search has to move out and back to
            // waste a turn at the start node, which spends a paid burn just
            // to wait — exactly what's needed when timing a season-gated
            // departure (e.g. waiting for blue to enter Venus).
            // canEndTurnHere already excludes landing burns (H5e) and
            // decoratives, so this is the same gate isAllowed enforces
            // for the same-node-different-turn transition.
            if (canEndTurnHere(current)) {
                for (SearchState wait : waitTurn(current)) {
                    if (!isAllowed(current, wait)) continue;
                    if (wait.turn > MAX_TURNS) continue;
                    if (addIfBest(wait, bestFound)) enqueue(wait);
                }
            }

            // Streaming: now that this state's same-turn children are enqueued
            // and counted, publish any mission year that just drained to zero.
            // Because turn is monotonic non-decreasing across expansion, a year
            // with no queued state at or below it can never gain another route,
            // so its partial is final. Emit one snapshot per newly-drained year;
            // the queue-not-empty guard leaves the tail to the final done send
            // instead of re-emitting identical snapshots as the search winds down.
            if (sink != null && !queue.isEmpty()) {
                while (minQueuedTurn <= MAX_TURNS && queuedByTurn[minQueuedTurn] == 0) {
                    minQueuedTurn++;
                }
                while (emittedYear + 1 < minQueuedTurn) {
                    emittedYear++;
                    emitDelta(emittedYear, emittedYear, false);
                }
            }
        }
        truncatedRun = iterations > MAX_ITERATIONS;
        if (Boolean.getBoolean("pathfinder.stats")) {
            long frontierStates = 0;
            for (List<SearchState> l : bestFound.values()) frontierStates += l.size();
            boolean truncated = iterations > MAX_ITERATIONS;
            System.out.printf(
                    "[pathfinder.stats] iterations=%d enqueued=%d buckets=%d frontierStates=%d truncated=%b%n",
                    Math.min(iterations, MAX_ITERATIONS), statEnqueued,
                    bestFound.size(), frontierStates, truncated);
        }
        return bestFound;
    }

    /** The state before the first move: the seeds' turn-start is built from it. */
    private SearchState seedState(MapNode start) {
        return new SearchState(
                start, map.indexOf(start), null, 0, 0, 0, 0, 0,
                seedFuel, Fraction.ZERO, ThrustBoost.base(0),
                1, 0, 0,                       // turn=1 hazards=0 worstRadRoll=0
                1, -1, null, List.of(),        // previousNodeIdx=-1 (no prior move)
                null, 0L, seedLeg);
    }

    /**
     * {@code current} stands on the Space of its leg. Free actions wait for the end of
     * the movement (H1c), so it ends here: the fuel settles (H5b), the mass changes
     * (F2b), and the next leg starts on the next Turn. The last leg's route is recorded
     * instead. Returns false when the state cannot end its leg here and flies on as it
     * is: no room for the Cargo (F3a), or a Space it may not stop on this movement.
     */
    private boolean endLeg(SearchState current) {
        int leg = current.legIndex;
        LegMassChange change = massChangeAt(leg, current.effectiveFuelStepsRemaining());
        if (change == null) return false;
        if (leg + 1 == legTargetIdx.length) {
            recordArrival(current, change);
            return true;
        }
        List<SearchState> next = new ArrayList<>(engines.size());
        addTurnStartStates(next, current, change.fuelSteps(), 0, current.turn + 1, current, leg + 1);
        for (SearchState s : next) {
            if (!isAllowed(current, s)) return false;
            if (s.turn > MAX_TURNS) continue;
            if (addIfBest(s, bestFound)) enqueue(s);
        }
        return true;
    }

    /** F2b on leg {@code leg}'s Space with {@code fuelSteps} on board. Fuel that does not
     *  fit goes first if jettison is allowed (G1f, F3a); null when it cannot be made to fit. */
    private LegMassChange massChangeAt(int leg, int fuelSteps) {
        for (int jettison = 0; jettison <= fuelSteps; jettison++) {
            int after = FuelStrip.fuelStepsAfterCargo(dryByLeg[leg], fuelSteps - jettison, dryByLeg[leg + 1]);
            if (after >= 0) return new LegMassChange(after, jettison);
            if (!allowFuelJettison) return null;
        }
        return null;
    }

    private record LegMassChange(int fuelSteps, int jettisoned) {}

    /** A route over the whole flight: the state on the last Space and the fuel after its mass change. */
    private record LegArrival(SearchState state, int fuelSteps) {}

    private void recordArrival(SearchState state, LegMassChange change) {
        LegArrival arrival = new LegArrival(state, change.fuelSteps());
        for (LegArrival o : legArrivals) {
            if (arrivalBeats(o, arrival)) return;
            if (sameCosts(o, arrival) && o.state().visitedNodes <= state.visitedNodes) return;
        }
        legArrivals.removeIf(o -> arrivalBeats(arrival, o) || sameCosts(arrival, o));
        legArrivals.add(arrival);
    }

    /**
     * A route already found is at least as good as the best {@code s} can still become, so the
     * search need not go on from it. Being a lower bound on the costs left is all this needs: the
     * search has no closed set and its dominance reads real costs only, so an optimistic bound can
     * make it work more but never lose a route. Dropping {@code s} cannot lose a thrust boost spawned
     * from it later either: the boosted sibling flies the same way with no more fuel and the same
     * Hazards, a belt already behind {@code s} spawned it already, and {@link #turnsLeft} allows for it.
     */
    private boolean beatenByArrival(SearchState s) {
        if (legArrivals.isEmpty()) return false;
        int fuel = finalFuelAtMost(s);
        int turn = s.turn + turnsLeft(s);
        int hazards = s.hazards + hazardsLeft(s);
        for (LegArrival a : legArrivals) {
            SearchState x = a.state();
            if (a.fuelSteps() >= fuel && x.turn <= turn && x.hazards <= hazards && x.worstRadRoll <= s.worstRadRoll) {
                return true;
            }
        }
        return false;
    }

    /** Half burns from here to the leg's Space that this state's Bonus Burns do not cover; a Bonus Burn pays at most a full burn. */
    private int halfBurnsLeft(SearchState s) {
        return Math.max((legHalfBurns[s.legIndex][s.nodeIdx] & 0xFF) - 2 * s.freeBurns, 0);
    }

    /** The most fuel {@code s} can end the flight with, -1 if it cannot finish. */
    private int finalFuelAtMost(SearchState s) {
        if ((legHalfBurns[s.legIndex][s.nodeIdx] & 0xFF) == LegBounds.UNREACHABLE) return -1;
        Fraction spent = s.partialStepsThisMove;
        Fraction burn = legBurnFuel[s.legIndex];
        long den = 2L * burn.denominator() * spent.denominator();
        long left = s.fuelStepsRemaining * den - spent.numerator() * 2L * burn.denominator()
                - (long) halfBurnsLeft(s) * burn.numerator() * spent.denominator();
        return left < 0 ? -1 : fuelCeiling[s.legIndex][(int) Math.min(left / den, MAX_FUEL_STEPS)];
    }

    /**
     * Turns past this one {@code s} needs at least. Each Turn pays at most the leg's burn limit. This
     * movement counts with what the state has left, unless a thrust boost could still raise that:
     * the sibling then has up to the whole limit, and the state must not be dropped for what it could reach.
     */
    private int turnsLeft(SearchState s) {
        int leg = s.legIndex;
        int limit = MoveRules.burnLimit(legMaxThrust[leg]);
        int burns = (halfBurnsLeft(s) + 1) / 2;
        int now = allowFuelJettison || engines.get(s.engineIndex).canAfterburn() ? limit : s.burnsRemaining;
        return laterTurns[leg] + (burns <= now ? 0 : turnsFor(burns - now, limit));
    }

    private int hazardsLeft(SearchState s) {
        return (legHazards[s.legIndex][s.nodeIdx] & 0xFF) + laterHazards[s.legIndex];
    }

    /** Turns that pay {@code burns} at {@code limit} per Turn; past the Turn cap if they cannot be paid at all. */
    private static int turnsFor(int burns, int limit) {
        return burns <= 0 ? 0 : limit <= 0 ? MAX_TURNS + 1 : (burns + limit - 1) / limit;
    }

    /** Reads the bounds of this flight's legs and what follows from them per leg. */
    private void prepareBounds(LegBounds bounds) {
        int n = legTargetIdx.length;
        legHalfBurns = new byte[n][];
        legHazards = new byte[n][];
        legBurnFuel = new Fraction[n];
        legMaxThrust = new int[n];
        int bestSolar = Integer.MIN_VALUE;
        for (MapNode node : map.allNodes()) {
            if (!MoveRules.solarShutdown(true, node.solarMod())) bestSolar = Math.max(bestSolar, node.solarMod());
        }
        for (int leg = 0; leg < n; leg++) {
            byte[][] rows = bounds.rowsFor(map, map.nodeByIndex(legTargetIdx[leg]));
            legHalfBurns[leg] = rows[0];
            legHazards[leg] = rows[1];
            int lightest = FuelStrip.weightClassMod(dryByLeg[leg], 0);
            legBurnFuel[leg] = Fraction.ZERO;
            boolean first = true;
            for (int e = 0; e < engines.size(); e++) {
                if ((enginesByLeg[leg] & (1L << e)) == 0) continue;
                EngineSpec engine = engines.get(e);
                int thrust = MoveRules.netThrust(engine.baseThrust(), lightest, engine.solarPowered() ? bestSolar : 0)
                        + (engine.canAfterburn() ? engine.afterburnThrustGain() : 0);
                legMaxThrust[leg] = first ? thrust : Math.max(legMaxThrust[leg], thrust);
                if (first || engine.fuelConsumption().compareTo(legBurnFuel[leg]) < 0) legBurnFuel[leg] = engine.fuelConsumption();
                first = false;
            }
        }
        laterTurns = new int[n];
        laterHazards = new int[n];
        for (int leg = n - 2; leg >= 0; leg--) {
            int next = leg + 1;
            int halfBurns = legHalfBurns[next][legTargetIdx[leg]] & 0xFF;
            // Every leg after this one starts on a Turn of its own.
            laterTurns[leg] = laterTurns[next] + Math.max(1, turnsFor((halfBurns + 1) / 2, MoveRules.burnLimit(legMaxThrust[next])));
            laterHazards[leg] = laterHazards[next] + (legHazards[next][legTargetIdx[leg]] & 0xFF);
        }
        fuelCeiling = computeFuelCeiling();
    }

    /** {@link #fuelCeiling}: only the Fuel that has to go for the Cargo to fit, and the burns of the legs after it. Sound because the
     *  chit move keeps the order of fuel levels ({@link FuelStrip#fuelStepsAfterCargo}). */
    private int[][] computeFuelCeiling() {
        int n = legTargetIdx.length;
        int[][] ceiling = new int[n][MAX_FUEL_STEPS + 1];
        for (int leg = n - 1; leg >= 0; leg--) {
            for (int f = 0; f <= MAX_FUEL_STEPS; f++) {
                int after = -1;
                for (int fits = f; after < 0 && fits >= 0; fits--) {
                    after = FuelStrip.fuelStepsAfterCargo(dryByLeg[leg], fits, dryByLeg[leg + 1]);
                }
                if (leg == n - 1 || after < 0) {
                    ceiling[leg][f] = after;
                    continue;
                }
                int halfBurns = legHalfBurns[leg + 1][legTargetIdx[leg]] & 0xFF;
                Fraction burn = legBurnFuel[leg + 1];
                long left = (long) after * 2 * burn.denominator() - (long) halfBurns * burn.numerator();
                ceiling[leg][f] = halfBurns == LegBounds.UNREACHABLE || left < 0 ? -1
                        : ceiling[leg + 1][(int) Math.min(left / (2L * burn.denominator()), MAX_FUEL_STEPS)];
            }
        }
        return ceiling;
    }

    /** Enqueue a frontier state, tracking its turn for the streaming
     *  year-cursor. The per-turn count lets {@link #search} detect when a
     *  mission year has no remaining active states (and is therefore final).
     *  The count is skipped entirely when not streaming. */
    private void enqueue(SearchState s) {
        if (legTargetIdx != null) {
            enqueueOnFlight(s);
            return;
        }
        queue.add(s);
        statEnqueued++;
        if (sink != null) queuedByTurn[Math.min(s.turn, MAX_TURNS + 1)]++;
    }

    /**
     * The A* of a multi-leg flight: a state goes by the Turn and the fuel it can end the flight with at
     * best, not those it has now, so a route is found early and {@link #beatenByArrival} cuts the rest.
     * One that cannot finish at all, burns or Turns, does not go in; this is what ends a flight with no route.
     */
    private void enqueueOnFlight(SearchState s) {
        int fuel = finalFuelAtMost(s);
        if (fuel < 0) return;
        int turn = s.turn + turnsLeft(s);
        if (turn > MAX_TURNS) return;
        queue.add(s, turn, fuel);
        statEnqueued++;
    }

    /**
     * Emit a streaming delta: everything reachable within {@code pruneYear}
     * mission years that hasn't been sent yet. {@code reportYear} is stamped on
     * the chunk (= pruneYear for a partial; MAX_TURNS for the final flush).
     *
     * <p>Correctness rests on the superset property: a Pareto-optimal route
     * completing in ≤ pruneYear years is never dominated later (a later state
     * has a strictly greater turn and so cannot dominate on the turn dimension),
     * so each year's Pareto subtree contains the previous year's. The delta is
     * therefore purely additive — every on-path state is assigned a stable id
     * once and each node / endpoint entry is transmitted exactly once.
     */
    private void emitDelta(int pruneYear, int reportYear, boolean done) {
        Map<String, List<SearchState>> endpoints = finalPrune(bestFound, pruneYear);

        // Drop any endpoint whose output-cost vector this node already emitted
        // in an earlier delta, BEFORE assigning ids — so a re-picked
        // representative for an already-sent route neither gets a fresh id nor
        // leaves an orphan subtree on the wire. What remains is exactly the set
        // of routes new to this chunk.
        Map<String, List<SearchState>> fresh = new LinkedHashMap<>();
        for (var entry : endpoints.entrySet()) {
            String nodeId = entry.getKey();
            Set<String> sent = sentEndpointCostVectors.computeIfAbsent(nodeId, k -> new HashSet<>());
            for (SearchState ep : entry.getValue()) {
                if (sent.add(costVectorKey(ep))) {
                    fresh.computeIfAbsent(nodeId, k -> new ArrayList<>()).add(ep);
                }
            }
        }

        List<StreamNode> addedNodes = new ArrayList<>();
        if (!rootEmitted) {
            addedNodes.add(rootStreamNode());
            rootEmitted = true;
        }

        // Assign ids to any on-path states not yet seen, parents before
        // children, emitting each as a flat delta node exactly once.
        for (List<SearchState> states : fresh.values()) {
            for (SearchState ep : states) {
                List<SearchState> chain = null;
                for (SearchState s = ep; s != null && !hasId(s); s = s.parent) {
                    if (chain == null) chain = new ArrayList<>();
                    chain.add(s);
                }
                if (chain == null) continue;
                // Ancestor-first so each node's parent already has an id.
                for (int i = chain.size() - 1; i >= 0; i--) {
                    SearchState s = chain.get(i);
                    int id = streamNextId++;
                    streamNodeId.put(s, id);
                    int parentId = (s.parent == null) ? 0 : idOf(s.parent);
                    addedNodes.add(toStreamNode(s, id, parentId));
                }
            }
        }

        // Endpoint delta: map node id → tree node ids of the routes new to this
        // chunk (one per not-yet-seen cost vector, per the dedup above).
        Map<String, List<Integer>> addedEndpoints = new LinkedHashMap<>();
        for (var entry : fresh.entrySet()) {
            List<Integer> ids = new ArrayList<>();
            for (SearchState ep : entry.getValue()) {
                ids.add(idOf(ep));
            }
            if (!ids.isEmpty()) addedEndpoints.put(entry.getKey(), ids);
        }

        sink.accept(new TraverseStreamChunk(reportYear, MAX_TURNS, done,
                startNodeId, addedNodes, addedEndpoints, "ok"));
    }

    /** A plain turn-1 seed (no afterburn, no jettison) is folded into the
     *  synthetic root rather than getting its own node — matching
     *  {@link #buildResponse}. Such states resolve to root id 0. */
    private static boolean isPlainSeed(SearchState s) {
        return s.parent == null && !s.afterburnedThisMove() && s.jettisonedAtTurnStart() == 0;
    }

    /** True once a state already has a stable id (or is folded into the root). */
    private boolean hasId(SearchState s) {
        return isPlainSeed(s) || streamNodeId.containsKey(s);
    }

    /** Stable id of an already-seen state (root id 0 for a plain seed). */
    private int idOf(SearchState s) {
        return isPlainSeed(s) ? 0 : streamNodeId.get(s);
    }

    /** The synthetic root: the start position before any move (id 0).
     *  Mirrors the root node built by {@link #buildResponse}. */
    private StreamNode rootStreamNode() {
        int rootWetMass = FuelStrip.wetMassAt(dryMass, initialFuelSteps);
        return new StreamNode(0, -1, startNodeId,
                initialFuelSteps, 0, initialFuelSteps, 1, 0, 1,
                rootWetMass, 0, 0, 1, 0, 0, -1);
    }

    /** Flatten a search state to a delta tree node, mirroring the per-node
     *  field computation in {@link #buildResponse}. */
    private StreamNode toStreamNode(SearchState s, int id, int parentId) {
        int eff   = s.effectiveFuelStepsRemaining();
        int wm    = FuelStrip.wetMassAt(dryMass, eff);
        int spent = initialFuelSteps - eff;
        Fraction remainFrac = Fraction.of(s.fuelStepsRemaining).subtract(s.partialStepsThisMove);
        Fraction spentFrac  = Fraction.of(initialFuelSteps).subtract(remainFrac);
        // jettison / afterburn badges are reported only on the turn-start node
        // where they happened (same rule as buildResponse).
        boolean isTurnStart = (s.turnStart == null);
        int jettisonedHere  = isTurnStart ? s.jettisonedAtTurnStart() : 0;
        int afterburnedHere = (isTurnStart && s.afterburnedThisMove())
                ? engines.get(s.engineIndex).afterburnThrustGain() : 0;
        return new StreamNode(id, parentId, s.node.id(),
                eff, spent,
                remainFrac.numerator(), remainFrac.denominator(),
                spentFrac.numerator(),  spentFrac.denominator(),
                wm, jettisonedHere, afterburnedHere,
                s.turn, s.hazards, s.worstRadRoll, s.engineIndex);
    }

    /**
     * Phase 2 — prune to the output dimensions at every non-decorative node,
     * then collapse states with identical output-cost vectors to the shortest
     * path so the UI shows one route per (cost, destination).
     *
     * <p>Since the search frontier is keyed by {@link FrontierKey} (full
     * comparability context), all buckets for the same nodeId must be
     * flattened together before the per-node output Pareto step.
     */
    private Map<String, List<SearchState>> finalPrune(Map<FrontierKey, List<SearchState>> bestFound,
                                                      int maxTurn) {
        // Collapse context-keyed buckets to a per-nodeId list, dropping states
        // deeper than maxTurn. A partial snapshot keeps only routes ≤ year; the
        // final result passes Integer.MAX_VALUE to keep everything.
        Map<String, List<SearchState>> byNode = new LinkedHashMap<>();
        for (var entry : bestFound.entrySet()) {
            MapNode node = map.nodeByIndex(entry.getKey().nodeIdx());
            if (node == null || node.isDecorative()) continue;
            // Output map keys must remain the String node ids exactly as before.
            String nodeId = node.id();
            List<SearchState> into = null; // speed-01: looked up once per bucket, at its first state kept (as before)
            for (SearchState s : entry.getValue()) {
                if (s.turn <= maxTurn) {
                    if (into == null) into = byNode.computeIfAbsent(nodeId, k -> new ArrayList<>());
                    into.add(s);
                }
            }
        }

        Map<String, List<SearchState>> endpoints = new LinkedHashMap<>();
        for (var entry : byNode.entrySet()) {
            List<SearchState> survivors = paretoOnOutputCosts(entry.getValue());
            List<SearchState> deduped   = keepShortestPerCostVector(survivors);
            if (!deduped.isEmpty()) endpoints.put(entry.getKey(), deduped);
        }
        return endpoints;
    }

    /** Keep only states not strictly dominated on (fuelRemaining, turn, hazards, radRoll). */
    private static List<SearchState> paretoOnOutputCosts(List<SearchState> states) {
        // speed-01: dominance reads only the 4 output costs and a cost vector never dominates itself, so each distinct
        // vector is tested against the other distinct ones (a node's thousands of states have tens of vectors), in ints,
        // then the states are kept as their vector is: the same set in the same order as testing every pair of states.
        int n = states.size();
        int[] fuel = new int[n], turn = new int[n], haz = new int[n], rad = new int[n];
        int[] vec = new int[n];
        int k = 0;
        long[] table = new long[Integer.highestOneBit(Math.max(4, n) * 2) * 2];
        int[] slot = new int[table.length];
        java.util.Arrays.fill(slot, -1);
        int mask = table.length - 1;
        for (int i = 0; i < n; i++) {
            SearchState s = states.get(i);
            int f = s.effectiveFuelStepsRemaining();
            long key = ((long) f << 48) ^ ((long) (s.turn & 0xFFFF) << 32) ^ ((long) (s.hazards & 0xFFFF) << 16) ^ (s.worstRadRoll & 0xFFFF);
            int h = (int) ((key * 0x9E3779B97F4A7C15L) >>> 40) & mask;
            int at = -1;
            while (slot[h] >= 0) {
                int j = slot[h];
                if (table[h] == key && fuel[j] == f && turn[j] == s.turn && haz[j] == s.hazards && rad[j] == s.worstRadRoll) { at = j; break; }
                h = (h + 1) & mask;
            }
            if (at < 0) {
                at = k++;
                fuel[at] = f; turn[at] = s.turn; haz[at] = s.hazards; rad[at] = s.worstRadRoll;
                table[h] = key;
                slot[h] = at;
            }
            vec[i] = at;
        }
        boolean[] dominated = new boolean[k];
        for (int a = 0; a < k; a++) {
            for (int b = 0; b < k; b++) {
                if (a == b) continue;
                // outputDominates(b, a)
                boolean le = fuel[b] >= fuel[a] && turn[b] <= turn[a] && haz[b] <= haz[a] && rad[b] <= rad[a];
                boolean lt = fuel[b] > fuel[a] || turn[b] < turn[a] || haz[b] < haz[a] || rad[b] < rad[a];
                if (le && lt) { dominated[a] = true; break; }
            }
        }
        List<SearchState> result = new ArrayList<>();
        for (int i = 0; i < n; i++) if (!dominated[vec[i]]) result.add(states.get(i));
        return result;
    }

    /** Strict Pareto dominance on the 4 output cost dimensions. Higher
     *  effective fuel remaining is better (cheaper); lower turns/hazards/
     *  radRoll are better. */
    private static boolean outputDominates(SearchState a, SearchState b) {
        int aFuel = a.effectiveFuelStepsRemaining();
        int bFuel = b.effectiveFuelStepsRemaining();
        boolean le = aFuel >= bFuel && a.turn <= b.turn
                  && a.hazards <= b.hazards && a.worstRadRoll <= b.worstRadRoll;
        boolean lt = aFuel >  bFuel || a.turn <  b.turn
                  || a.hazards <  b.hazards || a.worstRadRoll <  b.worstRadRoll;
        return le && lt;
    }

    /**
     * Collapses states with identical output-cost vectors, keeping the one with
     * the fewest visited nodes (shortest path) as a deterministic tiebreaker.
     */
    private static List<SearchState> keepShortestPerCostVector(List<SearchState> states) {
        Map<String, SearchState> bestPerCost = new LinkedHashMap<>();
        for (SearchState s : states) {
            String key = costVectorKey(s);
            SearchState existing = bestPerCost.get(key);
            if (existing == null || s.visitedNodes < existing.visitedNodes) {
                bestPerCost.put(key, s);
            }
        }
        return new ArrayList<>(bestPerCost.values());
    }

    /** Stable string key for the 4 output-cost dimensions. Two states with the
     *  same key represent the same route cost — collapsed to one in
     *  {@link #keepShortestPerCostVector} and deduped per node by the streaming
     *  delta emitter. */
    private static String costVectorKey(SearchState s) {
        return s.effectiveFuelStepsRemaining() + ":" + s.turn
             + ":" + s.hazards + ":" + s.worstRadRoll;
    }

    /** Phase 3 — Build the PathNode tree and endpoint index from parent pointers. */
    private TraverseResponse buildResponse(String startNodeId,
                                           Map<String, List<SearchState>> endpoints) {
        // Collect all endpoint search states
        Set<SearchState> endpointStates = Collections.newSetFromMap(new IdentityHashMap<>());
        for (List<SearchState> states : endpoints.values()) {
            endpointStates.addAll(states);
        }

        // Walk parent chains to mark every state on an optimal path
        Set<SearchState> onPath = Collections.newSetFromMap(new IdentityHashMap<>());
        for (SearchState ep : endpointStates) {
            for (SearchState s = ep; s != null && onPath.add(s); s = s.parent) {
                // walk up
            }
        }

        // Build parent → children map (identity-based)
        Map<SearchState, List<SearchState>> childrenMap = new IdentityHashMap<>();
        for (SearchState s : onPath) {
            if (s.parent != null && onPath.contains(s.parent)) {
                childrenMap.computeIfAbsent(s.parent, k -> new ArrayList<>()).add(s);
            }
        }

        // Root: merged representation of all initial states (all share the same output costs).
        // engineIndex = -1 marks "no engine in use yet" — used at the starting node before any move.
        int nextId = 0;
        int rootWetMass = FuelStrip.wetMassAt(dryMass, initialFuelSteps);
        PathNode root = new PathNode(nextId++, startNodeId,
                initialFuelSteps, /* fuelSpent = */ 0,
                /* remainNum */ initialFuelSteps, /* remainDen */ 1,
                /* spentNum */  0, /* spentDen */  1,
                rootWetMass, 0, 0,
                1, 0, 0, -1);

        Map<SearchState, PathNode> stateToNode = new IdentityHashMap<>();
        Deque<SearchState> buildQueue = new ArrayDeque<>();
        for (SearchState s : onPath) {
            if (s.parent == null) {
                // Turn-1 seeds and lazy-jettison alts are parent-null. A seed
                // that EITHER jettisoned OR afterburned at turn 1 carries info
                // (badge + costs) that would be silently dropped if collapsed
                // into the shared root, so it gets its own PathNode under root.
                boolean abAtSeed  = s.afterburnedThisMove();
                boolean jetAtSeed = s.jettisonedAtTurnStart() > 0;
                if (jetAtSeed || abAtSeed) {
                    int eff   = s.effectiveFuelStepsRemaining();
                    int wm    = FuelStrip.wetMassAt(dryMass, eff);
                    int spent = initialFuelSteps - eff;
                    Fraction remainFrac = Fraction.of(s.fuelStepsRemaining)
                            .subtract(s.partialStepsThisMove);
                    Fraction spentFrac  = Fraction.of(initialFuelSteps)
                            .subtract(remainFrac);
                    int abGain = abAtSeed
                            ? engines.get(s.engineIndex).afterburnThrustGain() : 0;
                    PathNode seedRoot = new PathNode(nextId++, s.node.id(),
                            eff, spent,
                            remainFrac.numerator(), remainFrac.denominator(),
                            spentFrac.numerator(),  spentFrac.denominator(),
                            wm, s.jettisonedAtTurnStart(), abGain,
                            s.turn, s.hazards, s.worstRadRoll, s.engineIndex);
                    root.addChild(seedRoot);
                    stateToNode.put(s, seedRoot);
                } else {
                    stateToNode.put(s, root);
                }
                buildQueue.add(s);
            }
        }

        while (!buildQueue.isEmpty()) {
            SearchState current = buildQueue.poll();
            PathNode currentPN = stateToNode.get(current);
            for (SearchState child : childrenMap.getOrDefault(current, List.of())) {
                int eff = child.effectiveFuelStepsRemaining();
                int wm  = FuelStrip.wetMassAt(dryMass, eff);
                int spent = initialFuelSteps - eff;

                // Exact rational remaining / spent, preserving fractional
                // partial-consumption info before H5b end-of-move rounding.
                // remaining = fuelStepsRemaining - partialStepsThisMove
                // spent     = initialFuelSteps - remaining
                Fraction remainFrac = Fraction.of(child.fuelStepsRemaining)
                        .subtract(child.partialStepsThisMove);
                Fraction spentFrac  = Fraction.of(initialFuelSteps)
                        .subtract(remainFrac);

                // jettisonedAtTurnStart and afterburnedThisMove are both
                // inherited by every mid-turn descendant. Report them on the
                // PathNode ONLY at the actual turn-start (where the event
                // occurred) so the UI doesn't splash badges across the turn.
                boolean isTurnStart = (child.turnStart == null);
                int jettisonedOnNode = isTurnStart ? child.jettisonedAtTurnStart() : 0;
                int afterburnedOnNode = (isTurnStart && child.afterburnedThisMove())
                        ? engines.get(child.engineIndex).afterburnThrustGain() : 0;

                PathNode childPN = new PathNode(nextId++, child.node.id(),
                        eff, spent,
                        remainFrac.numerator(), remainFrac.denominator(),
                        spentFrac.numerator(),  spentFrac.denominator(),
                        wm, jettisonedOnNode, afterburnedOnNode,
                        child.turn, child.hazards, child.worstRadRoll,
                        child.engineIndex);
                currentPN.addChild(childPN);
                stateToNode.put(child, childPN);
                buildQueue.add(child);
            }
        }

        Map<String, List<Integer>> endpointIndex = new LinkedHashMap<>();
        for (var entry : endpoints.entrySet()) {
            List<Integer> ids = new ArrayList<>();
            for (SearchState s : entry.getValue()) {
                PathNode pn = stateToNode.get(s);
                if (pn != null) ids.add(pn.id());
            }
            if (!ids.isEmpty()) endpointIndex.put(entry.getKey(), ids);
        }

        return new TraverseResponse(startNodeId, root, endpointIndex, "ok");
    }

    // -------------------------------------------------------------------------
    // Neighbor generation
    // -------------------------------------------------------------------------

    /** A move: the Space and the lane it arrives on; speed-01: with the Space's index and whether the edge from the
     *  node it leaves is one-way (the label of that edge), read once when the move list is built. */
    record Neighbor(MapNode node, String direction, int destIdx, boolean oneWayEdge) {}

    /**
     * Generates logical neighbors for the current search state, following
     * Hohmann direction-label semantics.
     *
     * Two kinds of transitions:
     * <ol>
     *   <li>Same-node direction change at Hohmann intersections (pivot/turn).</li>
     *   <li>Cross-node move to a physical graph neighbor.</li>
     * </ol>
     */
    private List<Neighbor> getNeighbors(SearchState current) {
        // speed-01: a pure function of (node, lane), asked once per expanded state; kept per search, the lanes
        // none / "1" / "2" (the Hohmann labels) in an array, any other in a map.
        String lane = current.entryLabel;
        int code = lane == null ? 0 : lane.length() == 1 && (lane.charAt(0) == '1' || lane.charAt(0) == '2') ? lane.charAt(0) - '0' : -1;
        if (code < 0) {
            if (otherLaneNeighbors == null) otherLaneNeighbors = new HashMap<>();
            return otherLaneNeighbors.computeIfAbsent(current.nodeIdx + "|" + lane, k -> neighbors(map, current.node, lane));
        }
        if (neighborCache == null) neighborCache = new List[map.nodeCount() * 3];
        int at = current.nodeIdx * 3 + code;
        List<Neighbor> n = neighborCache[at];
        if (n == null) neighborCache[at] = n = neighbors(map, current.node, lane);
        return n;
    }

    /** {@link #getNeighbors} by node index x 3 + lane (none, "1", "2"); other lanes in {@link #otherLaneNeighbors}. */
    private List<Neighbor>[] neighborCache;
    private Map<String, List<Neighbor>> otherLaneNeighbors;

    /** Where a move at {@code node} on lane {@code dir} may go; also the moves {@link LegBounds} is computed over. */
    static List<Neighbor> neighbors(SolarMap map, MapNode node, String dir) {
        List<MapNode> adjList = map.neighboursOf(node);
        int n = adjList.size();

        // Single pass: cache both directed labels per neighbor so Parts 1 & 2
        // below don't re-hit the edgeLabel map three times per adjacency.
        String[] labelFromNode = new String[n];
        String[] labelAtAdj    = new String[n];
        boolean nodeHasLabels  = false;
        for (int i = 0; i < n; i++) {
            MapNode adj = adjList.get(i);
            labelFromNode[i] = map.edgeLabel(node, adj);
            labelAtAdj[i]    = map.edgeLabel(adj, node);
            if (labelFromNode[i] != null) nodeHasLabels = true;
        }

        List<Neighbor> neighbors = new ArrayList<>();

        // Part 1: Same-node direction changes (Hohmann pivots).
        Set<String> seenLabels = new HashSet<>();
        for (int i = 0; i < n; i++) {
            String label = labelFromNode[i];
            if (label != null && !MoveRules.isOneWay(label) && !label.equals(dir)
                    && seenLabels.add(label)) {
                neighbors.add(new Neighbor(node, label, map.indexOf(node), MoveRules.isOneWay(map.edgeLabel(node, node))));
            }
        }

        // Part 2: Cross-node moves.
        for (int i = 0; i < n; i++) {
            String labelAtAdjI = labelAtAdj[i];
            if (MoveRules.isOneWay(labelAtAdjI)) continue;

            if (MoveRules.leavesOffLane(nodeHasLabels, labelFromNode[i], dir)) continue;

            MapNode adj = adjList.get(i);
            String arrivalDir = labelAtAdjI;

            if (node.equals(adj) && dir != null && arrivalDir == null) continue;

            neighbors.add(new Neighbor(adj, arrivalDir, map.indexOf(adj), MoveRules.isOneWay(labelFromNode[i])));
        }

        return neighbors;
    }

    // -------------------------------------------------------------------------
    // State expansion
    // -------------------------------------------------------------------------

    /**
     * Expands the current state toward a single neighbor, dispatching on the
     * edge kind (burn / same-node turn / cruise).
     */
    private List<SearchState> expandToNeighbor(SearchState current, Neighbor neighbor) {
        MapNode dest = neighbor.node;
        boolean sameNode = current.node.equals(dest);

        // H8c — Venus flyby is fully gated by season: passage AND boost are
        // both restricted to BLUE. Outside blue, the spacecraft cannot enter
        // a Venus node at all (handled here so every flavour of expand* sees
        // the same gate; the bonus-burn check inside expandCruise is now
        // structurally unreachable outside blue).
        if (!sameNode && dest.type() == NodeType.VENUS
                && !MoveRules.venusOpen(dest, seasonAtTurn(current.turn))) {
            return List.of();
        }

        int prevNode = sameNode ? current.previousNodeIdx : current.nodeIdx;
        // Destination's dense index — resolved ONCE per expansion (same-node
        // reuses the cached current index) and threaded into the expand*
        // constructors, so per-state key building never probes the map.
        int destIdx = sameNode ? current.nodeIdx : neighbor.destIdx;

        // Crossing a one-way edge (aerobrake-style) consumes all free burns:
        // the maneuver is passive, not a powered burn.
        boolean oneWay = !sameNode && neighbor.oneWayEdge;

        if (!sameNode && dest.isBurn()) {
            return expandBurn(current, neighbor, destIdx, prevNode, oneWay);
        }
        if (isPivot(current, neighbor, sameNode)) {
            return expandTurn(current, neighbor, prevNode);
        }
        return expandCruise(current, neighbor, destIdx, prevNode, oneWay, sameNode);
    }

    private static boolean isPivot(SearchState current, Neighbor neighbor, boolean sameNode) {
        return sameNode && MoveRules.isPivot(neighbor.node, current.entryLabel, neighbor.direction);
    }

    /**
     * Radiation is applied on node entry. Severity is the node's raw
     * radiation minus the ship's current thrust (floor 0; original HF4A
     * rule {@code Math.max(RADIATION - thrust, 0)}). The new
     * {@code worstRadRoll} is the running max over the path.
     *
     * <p>HF4A H10b: in season RED, every Belt Roll suffers a +2 penalty.
     * Applied here before the floor so a radhaz with rad=2 + season-red
     * still produces a positive severity even when thrust would normally
     * cancel it.
     */
    private int updatedRadRoll(int currentWorst, MapNode dest, int thrust, int turn) {
        return Math.max(currentWorst, radSeverityUnder(dest, thrust, turn));
    }

    /**
     * Belt-Roll severity on entering {@code dest} under a given frozen
     * {@code thrust} at {@code turn}: raw radiation minus thrust, plus the
     * H10b season-RED +2 penalty, floored at 0. Shared by
     * {@link #updatedRadRoll} (which maxes it into worstRadRoll) and the
     * radiation triggers in {@link #expandBurn}/{@link #expandCruise}, which
     * spawn the afterburn alt when this is still positive (a higher frozen
     * thrust would mitigate a worse roll better).
     */
    private int radSeverityUnder(MapNode dest, int thrust, int turn) {
        return Math.max(MoveRules.beltSeverity(dest.radiation(), thrust, seasonAtTurn(turn)), 0);
    }

    /** BURN edge: either a free burn (if available) or a paid burn. */
    private List<SearchState> expandBurn(SearchState current, Neighbor neighbor,
                                         int destIdx, int prevNode, boolean oneWay) {
        MapNode dest = neighbor.node;
        // J3a operational gate: a solar engine is non-operational only in
        // the hard-shutdown zone (Neptune J, solarMod ≤
        // SOLAR_SHUTDOWN_SOLAR_MOD). Elsewhere a recomputed thrust ≤ 0 does
        // NOT bar burn entry: the paid-burn budget is the H3 net thrust
        // frozen at turn start (burnsRemaining), and accumulated Bonus
        // Burns stay spendable even on a non-operational thruster (H2b
        // coasting examples). So entry is never rejected wholesale here —
        // only the paid-burn option (B) and the Oberth bonus pickup
        // require operationality.
        boolean operationalAtDest = engineOperationalAt(current, dest);
        // Lazy-jettison trigger (kept from the old destThrust entry gate):
        // destination-zone thrust ≤ 0 at the current weight means a class
        // drop — possibly onto a different engine — may revive paid burns
        // here, which waiting alone never would. DEAD_ENGINE: jettison
        // responds (as before); AB also responds under the phase-2 mask —
        // verified bit-identical against the phase-0/1 baseline (see gate).
        if (effectiveThrust(current.engineIndex, dest, current.fuelStepsRemaining, current.legIndex) <= 0) {
            maybeSpawnBoostAlt(current, 0, TriggerKind.DEAD_ENGINE);
        }

        EngineSpec engine = engines.get(current.engineIndex);
        List<SearchState> out = new ArrayList<>(2);
        boolean isHazard  = dest.hazard();
        boolean isLanding = !dest.landing().isZero();
        int newHazards   = current.hazards + (isHazard ? 1 : 0);
        // Belt-roll mitigation uses the H3 FROZEN net thrust, same as cruise
        // entries — destThrust above is only the operational gate (H2b).
        // Recomputing mitigation from current fuel inverted fuel dominance
        // (heavier = worse mitigation) and was the last order-sensitive
        // soundness gap (user-confirmed rules call, 2026-07-04).
        int newRadRoll   = updatedRadRoll(current.worstRadRoll, dest, current.thrust, current.turn);
        // Radiation trigger: entering a belt whose post-mitigation severity is
        // still positive under the current frozen thrust. Afterburn's +gain
        // raises that frozen thrust, so its sibling would suffer a lower (or
        // zero) Belt Roll here — a strictly better radRoll route. (Same-node is
        // impossible in expandBurn: burns are always cross-node entries.)
        if (dest.radiation() > 0
                && radSeverityUnder(dest, current.thrust, current.turn) > 0) {
            maybeSpawnBoostAlt(current, 0, TriggerKind.RADIATION);
        }
        // H5e: half-burn lander spaces (landing = 1/2) cost half the fuel
        // steps of a full burn. landing == 1 (full burn) leaves cost unchanged.
        Fraction burnCost = MoveRules.burnFuel(engine.fuelConsumption(), 1, dest.landing());
        int visitedInc   = dest.isDecorative() ? 0 : 1;

        Fraction newPartial = current.partialStepsThisMove.add(burnCost);

        // H8e Solar Oberth flyby: lander burn that grants Bonus Burns equal
        // to the activated thruster's BASE thrust (not net), plus the
        // afterburn gain if the ship afterburned this movement (+1 for MW,
        // the afterburn bonus for GW/TW). Once per move per node (use bonusSites).
        boolean oberthBoost = dest.solarOberth() && operationalAtDest
                && !current.bonusSites.contains(dest.id());
        int oberthBonusBurns = 0;
        List<String> bonusSitesAfterEntry = current.bonusSites;
        if (oberthBoost) {
            oberthBonusBurns = MoveRules.oberthBonus(engine.baseThrust(),
                    current.afterburnedThisMove() ? engine.afterburnThrustGain() : 0);
            bonusSitesAfterEntry = new ArrayList<>(current.bonusSites);
            bonusSitesAfterEntry.add(dest.id());
        }
        // Solar-Oberth trigger: entering an Oberth node without having
        // afterburned this movement. The AB sibling harvests the afterburn
        // gain as extra Oberth bonus burns (H8e), a strictly better route this movement.
        if (dest.solarOberth() && !current.afterburnedThisMove()) {
            maybeSpawnBoostAlt(current, 0, TriggerKind.OBERTH);
        }

        // H6b sail-aerobrake decommission: a sail entering a hazard node
        // is destroyed. Engine becomes permanently non-operational for the
        // rest of the search; the resulting state has thrust=0, burns=0,
        // and the engine's bit set in decommissionedEngines.
        boolean willDecommission = MoveRules.sailBurnsUp(isHazard, /* aerobrake: not told apart */ false, false)
                && engine.decommissionsOnAerobrake()
                && (current.decommissionedEngines & (1L << current.engineIndex)) == 0;
        long newDecom    = willDecommission
                ? current.decommissionedEngines | (1L << current.engineIndex)
                : current.decommissionedEngines;
        int  thrustAfter = willDecommission ? 0 : current.thrust;
        int  burnsAfter  = willDecommission ? 0 : current.burnsRemaining;

        // Option A: free burn (not allowed on a landing approach)
        if (current.freeBurns > 0 && MoveRules.bonusPaysBurn(dest)) {
            out.add(new SearchState(
                    dest, destIdx, neighbor.direction, current.engineIndex,
                    burnsAfter, current.pivotsRemaining,
                    MoveRules.bonusAfterOneWay(current.freeBurns - 1 + oberthBonusBurns, oneWay, true), thrustAfter,
                    current.fuelStepsRemaining, current.partialStepsThisMove,
                    current.boost,
                    current.turn, newHazards, newRadRoll,
                    current.visitedNodes + visitedInc, prevNode, current,
                    bonusSitesAfterEntry,
                    current.turnStart(),
                    newDecom, current.legIndex));
        }
        // Option B: paid burn — needs an Operational thruster (J2a) plus
        // the H5d gate: fractional partial ≤ remaining
        if (operationalAtDest && current.burnsRemaining > 0
                && MoveRules.fuelCovers(newPartial, current.fuelStepsRemaining)) {
            // burnsAfter accounts for paid-burn decrement *after* decommission
            // (so post-decommission state has 0 burns, not −1).
            int paidBurnsAfter = willDecommission ? 0 : (current.burnsRemaining - 1);
            out.add(new SearchState(
                    dest, destIdx, neighbor.direction, current.engineIndex,
                    paidBurnsAfter, current.pivotsRemaining,
                    MoveRules.bonusAfterOneWay(current.freeBurns + oberthBonusBurns, oneWay, true), thrustAfter,
                    current.fuelStepsRemaining, newPartial,
                    current.boost,
                    current.turn, newHazards, newRadRoll,
                    current.visitedNodes + visitedInc, prevNode, current,
                    bonusSitesAfterEntry,
                    current.turnStart(),
                    newDecom, current.legIndex));
        }
        // Note: we deliberately do NOT trigger lazy jettison when we simply
        // ran out of burns this turn (burnsRemaining == 0). That fires for
        // almost every multi-burn path and the alt's extra burn rarely
        // unlocks anything the no-jet sibling couldn't reach over more
        // turns. Real thrust-failure triggers (destThrust ≤ 0 here, the
        // landing/liftoff gates in isAllowed) are more selective.
        //
        // Afterburn IS different: its entire value is buying more burns per
        // turn, so a burns-exhausted paid burn is exactly where it pays off —
        // the AB sibling can spend the extra burn to reach dest this turn
        // rather than after a wasted waitTurn (arrive earlier). Fired once per
        // expandBurn attempt (not per neighbor variant), and only when no paid
        // burn was possible because the budget was empty (burnsRemaining == 0);
        // when burns remained but the H5d fuel cap blocked the burn, afterburn
        // can't help — it only reduces fuel.
        if (current.burnsRemaining == 0) {
            maybeSpawnBoostAlt(current, 0, TriggerKind.BURNS_EXHAUSTED);
        }
        return out;
    }

    /**
     * Same-node direction change at a Hohmann intersection (H4c Pivot). Paid
     * in a fixed order, as in the game: a Bonus Pivot if one is left (always
     * spent — keeping it for a later Pivot is not offered), else the move's
     * Bonus Burns (up to both burns), else paid burns for the rest.
     */
    private List<SearchState> expandTurn(SearchState current, Neighbor neighbor, int prevNode) {
        MapNode dest = neighbor.node;

        // Option A: use a pivot (free, no fuel)
        if (current.pivotsRemaining > 0) {
            return List.of(new SearchState(
                    dest, current.nodeIdx, neighbor.direction, current.engineIndex,
                    current.burnsRemaining, current.pivotsRemaining - 1,
                    current.freeBurns, current.thrust,
                    current.fuelStepsRemaining, current.partialStepsThisMove,
                    current.boost,
                    current.turn, current.hazards, current.worstRadRoll,
                    current.visitedNodes, prevNode, current,
                    current.bonusSites,
                    current.turnStart(),
                    current.decommissionedEngines, current.legIndex));
        }
        // Option B: force-turn via 2 burns, Bonus Burns first. The Bonus Burn
        // part needs no fuel and no operational thruster (H2b coasting
        // examples); a paid part needs an operational thruster.
        int fromBonus = MoveRules.pivotBurnsFromBonus(current.freeBurns);
        int pivotBurns = MoveRules.PIVOT_BURNS - fromBonus;
        if (pivotBurns == 0 || (current.burnsRemaining >= pivotBurns && current.thrust > 0)) {
            Fraction pivotFuel = MoveRules.burnFuel(engines.get(current.engineIndex).fuelConsumption(), pivotBurns, null);
            Fraction newPartial = current.partialStepsThisMove.add(pivotFuel);
            if (MoveRules.fuelCovers(newPartial, current.fuelStepsRemaining)) {
                return List.of(new SearchState(
                        dest, current.nodeIdx, neighbor.direction, current.engineIndex,
                        current.burnsRemaining - pivotBurns, current.pivotsRemaining,
                        current.freeBurns - fromBonus, current.thrust,
                        current.fuelStepsRemaining, newPartial,
                        current.boost,
                        current.turn, current.hazards, current.worstRadRoll,
                        current.visitedNodes, prevNode, current,
                        current.bonusSites,
                        current.turnStart(),
                    current.decommissionedEngines, current.legIndex));
            }
        } else if (current.thrust <= 0) {
            // Engine non-operational (e.g. solar in deep outer zone) and too
            // few Bonus Burns: the force-turn is dead.
            // Jettison would lift wet mass → improve weight class → revive
            // the engine; afterburn would raise the frozen net thrust the same
            // way. (Jettison doesn't trigger on burnsRemaining < 2 alone:
            // that's just running out of budget this turn.)
            maybeSpawnBoostAlt(current, 0, TriggerKind.DEAD_ENGINE);
        } else {
            // Force-turn skipped for burn BUDGET (thrust > 0, burnsRemaining
            // below the paid part). Afterburn's extra burn is exactly the
            // missing budget, so the AB sibling may make this force-turn —
            // without this trigger lazy mode loses max-burn sprint routes that
            // need a 2-burn turn late in a movement (verified: eager-only
            // 1:2:0:0 at 728/734).
            maybeSpawnBoostAlt(current, 0, TriggerKind.FORCE_TURN_BUDGET);
        }
        return List.of();
    }

    /** Free passage: Lagrange, flyby, radhaz, site, decorative, etc. */
    private List<SearchState> expandCruise(SearchState current, Neighbor neighbor,
                                           int destIdx, int prevNode,
                                           boolean oneWay, boolean sameNode) {
        MapNode dest = neighbor.node;
        // Net thrust is FROZEN for the entire movement per H3 ("calculated
        // once before movement begins"). Base thrust, weight class (post-
        // jettison), solar mod (at START node), afterburn — all snapshotted
        // at turn-start. Crossing a heliocentric-zone boundary mid-move does
        // NOT update net thrust: the H3 calculation uses solar mod at the
        // start node, and that's what gates landing/liftoff/burn-limit/
        // force-turn for the rest of the move (H3, H5c, H6a).
        //
        // Engine operational status is a separate concern (J3a: solar
        // engines shut down in the Neptune zone) — engineOperationalAt
        // gates paid burns and new-bonus pickups, but never the spending
        // of accumulated Bonus Burns (H2b) and never the frozen net thrust.
        EngineSpec engine = engines.get(current.engineIndex);
        int newThrust = current.thrust;
        boolean isHazard = !sameNode && dest.hazard();
        int newHazards   = current.hazards + (isHazard ? 1 : 0);
        int newRadRoll   = sameNode
                ? current.worstRadRoll
                : updatedRadRoll(current.worstRadRoll, dest, newThrust, current.turn);
        // Radiation trigger (cross-node entries only): a belt still severe under
        // the frozen thrust. The afterburn sibling's higher thrust mitigates a
        // lower Belt Roll — a strictly better radRoll route (H10b).
        if (!sameNode && dest.radiation() > 0
                && radSeverityUnder(dest, newThrust, current.turn) > 0) {
            maybeSpawnBoostAlt(current, 0, TriggerKind.RADIATION);
        }
        int visitedInc   = (!sameNode && !dest.isDecorative()) ? 1 : 0;

        int newFreeBurns = current.freeBurns;
        List<String> newBonusSites = new ArrayList<>(current.bonusSites);
        // H8a: picking up NEW Bonus Burns (flyby, mag-sail belt, Oberth)
        // requires an Operational activated thruster — coasting qualifies,
        // a decommissioned sail or a shutdown-zone solar card does not.
        // Already-accumulated bonuses stay spendable regardless (H2b).
        boolean operationalAtDest = engineOperationalAt(current, dest);
        if (!sameNode && dest.isFlyby() && operationalAtDest) {
            // H8c Venus passage is fully season-gated upstream in
            // expandToNeighbor — by the time we get here, a Venus dest is
            // guaranteed to be in BLUE, so the +flybyBoost is unconditional
            // for all flyby types.
            newFreeBurns += MoveRules.flybyBonus(dest, true);
            newBonusSites.add(dest.id());
        }
        // H8f Mag Sail: every radiation belt entered confers ONE Bonus Burn,
        // once per belt per movement. The Sails-module text pins the count:
        // "receives one Bonus Burn in the same manner as a flyby (H8b) for
        // each Radiation Belt entered" — NOT the belt's radiation severity.
        if (!sameNode && dest.isRadhaz() && engine.magSail() && operationalAtDest
                && !current.bonusSites.contains(dest.id())) {
            newFreeBurns += MoveRules.MAG_SAIL_BELT_BONUS;
            newBonusSites.add(dest.id());
        }
        // H8e Solar Oberth flyby (cruise entry): some maps tag a non-burn
        // node (e.g. central lagrange of an Oberth structure) with the
        // Oberth flag. Grant base-thrust bonus burns once per move.
        // (expandBurn handles the canonical lander-burn-typed Oberth.)
        if (!sameNode && dest.solarOberth() && operationalAtDest
                && !current.bonusSites.contains(dest.id())) {
            newFreeBurns += MoveRules.oberthBonus(engine.baseThrust(),
                    current.afterburnedThisMove() ? engine.afterburnThrustGain() : 0);
            newBonusSites.add(dest.id());
        }
        // Solar-Oberth trigger (cross-node entries only): entering an Oberth
        // node without having afterburned this movement. The AB sibling
        // harvests the afterburn gain as extra Oberth bonus burns (H8e), a strictly better route.
        if (!sameNode && dest.solarOberth() && !current.afterburnedThisMove()) {
            maybeSpawnBoostAlt(current, 0, TriggerKind.OBERTH);
        }
        // One-way edge zeroes out free burns (applies after flyby/magsail boost too).
        newFreeBurns = MoveRules.bonusAfterOneWay(newFreeBurns, oneWay, true);

        // H6b sail-aerobrake decommission: a sail entering a hazard node
        // is destroyed. Engine becomes permanently non-operational; state
        // gets thrust=0 burns=0 so coasting is the only option for the rest
        // of the move and waitTurn skips this engine onward.
        boolean willDecommission = MoveRules.sailBurnsUp(isHazard, /* aerobrake: not told apart */ false, false)
                && engine.decommissionsOnAerobrake()
                && (current.decommissionedEngines & (1L << current.engineIndex)) == 0;
        long newDecom    = willDecommission
                ? current.decommissionedEngines | (1L << current.engineIndex)
                : current.decommissionedEngines;
        int  thrustAfter = willDecommission ? 0 : newThrust;
        int  burnsAfter  = willDecommission ? 0 : current.burnsRemaining;

        return List.of(new SearchState(
                dest, destIdx, neighbor.direction, current.engineIndex,
                burnsAfter, current.pivotsRemaining,
                newFreeBurns, thrustAfter,
                current.fuelStepsRemaining, current.partialStepsThisMove,
                current.boost,
                current.turn, newHazards, newRadRoll,
                current.visitedNodes + visitedInc,
                prevNode, current, newBonusSites,
                current.turnStart(),
                newDecom, current.legIndex));
    }

    /**
     * End the current turn: round up partial fuel use (H5b) and start the
     * next movement with the freshly-computed weight-class-modified net
     * thrust.
     *
     * <p>Spawns only the no-jettison branch. Jettison alternatives are
     * generated lazily by {@link #maybeSpawnBoostAlt} when a downstream
     * transition fails for thrust reasons that a class drop would resolve.
     * Eagerly spawning all class-change alternatives floods the search with
     * branches that get strictly dominated at the output Pareto step (less
     * fuel, same other dims) unless they actually unblock something — which
     * only the search itself can determine.
     */
    private List<SearchState> waitTurn(SearchState current) {
        // Apply end-of-move rounding (H5b) to settle the chit.
        int settledFuel = MoveRules.settledFuel(current.fuelStepsRemaining, current.partialStepsThisMove);
        if (settledFuel < 0) settledFuel = 0; // defensive; H5d should have prevented

        List<SearchState> results = new ArrayList<>(engines.size());
        addTurnStartStates(results, current, settledFuel, 0,
                /* turn = */ current.turn + 1, /* parent = */ current);
        return results;
    }

    /**
     * Spawn fresh-turn states per available engine, given the settled fuel
     * level. Used by {@link #waitTurn}, {@link #maybeSpawnBoostAlt}, and
     * the search seed.
     *
     * <p>For each engine we always emit the afterburn-off branch (branch A).
     * The afterburn-on branch (branch B) is governed by {@link #abLazy}:
     * <ul>
     *   <li>{@code abLazy == false} (eager): when the engine can afterburn and
     *       fuel covers the cost we ALSO emit an afterburn-on branch here, so
     *       every AB-capable engine forks at every turn-start. This is the
     *       historical behaviour, kept behind the flag for A/B comparison.</li>
     *   <li>{@code abLazy == true} (default): branch B is suppressed; the AB
     *       sibling is instead spawned on demand by
     *       {@link #maybeSpawnAfterburnAlt} only when the search reaches a point
     *       where the +gain could change a route. Benchmarks showed the eager
     *       fork costs +60–100% search iterations even where AB never matters.</li>
     * </ul>
     * Per the project decision: weight class is derived from {@code newFuelSteps}
     * (post-jettison, pre-afterburn). Afterburn gain is layered on top of the
     * resulting net thrust; the cost is deducted from the AB branch's fuel
     * budget but does NOT feed back into weight class.
     */
    private void addTurnStartStates(List<SearchState> out, SearchState current,
                                    int newFuelSteps, int jettisoned,
                                    int turn, SearchState parent) {
        addTurnStartStates(out, current, newFuelSteps, jettisoned, turn, parent, current.legIndex);
    }

    private void addTurnStartStates(List<SearchState> out, SearchState current,
                                    int newFuelSteps, int jettisoned,
                                    int turn, SearchState parent, int leg) {
        long decom = current.decommissionedEngines;
        long allowed = enginesByLeg[leg];
        for (int i = 0; i < engines.size(); i++) {
            // Skip engines that have been permanently decommissioned (e.g.
            // sail destroyed by an aerobrake hazard, H6b).
            if ((decom & (1L << i)) != 0) continue;
            // An engine this leg does not fly on.
            if ((allowed & (1L << i)) == 0) continue;

            EngineSpec engine = engines.get(i);
            int noAbThrust = effectiveThrust(i, current.node, newFuelSteps, leg);

            // Branch A: no afterburn (always present).
            out.add(buildTurnStart(current, i, engine,
                    new ThrustBoost(0, noAbThrust, 0, jettisoned),
                    newFuelSteps, turn, parent, leg));

            // Branch B: afterburn. Eager only — under lazy mode this branch is
            // spawned on demand by maybeSpawnBoostAlt from the no-AB sibling
            // instead of unconditionally here.
            if (!abLazy) {
                int cost = engine.afterburnFuelCost();
                if (engine.canAfterburn() && newFuelSteps >= cost) {
                    int abThrust = noAbThrust + engine.afterburnThrustGain();
                    out.add(buildTurnStart(current, i, engine,
                            new ThrustBoost(cost, abThrust, 1, jettisoned),
                            newFuelSteps - cost, turn, parent, leg));
                }
            }
        }
    }

    /** Builds a single turn-start SearchState from a chosen {@link ThrustBoost}.
     *  Centralises the constructor call so the AB-vs-no-AB branching above
     *  stays readable. {@code boost.thrust()} is the frozen net thrust for
     *  the movement; {@code fuelSteps} is the resulting fuel level AFTER the
     *  boost's spend (already deducted by the caller — kept as an explicit
     *  parameter rather than re-derived from {@code current.fuelStepsRemaining
     *  - boost.fuelCost()} because callers pass the settled post-waitTurn
     *  fuel level, which the boost's cost was computed against). */
    private SearchState buildTurnStart(SearchState current, int engineIndex,
                                       EngineSpec engine, ThrustBoost boost,
                                       int fuelSteps, int turn, SearchState parent, int leg) {
        int thrust = boost.thrust();
        int burns = MoveRules.burnLimit(thrust);
        return new SearchState(
                current.node, current.nodeIdx, null, engineIndex,
                burns, engine.bonusPivots(), 0, thrust,
                fuelSteps, Fraction.ZERO, boost,
                turn,
                current.hazards, current.worstRadRoll,
                current.visitedNodes, -1, parent, List.of(),
                null /* this IS a turn-start */,
                current.decommissionedEngines, leg);
    }

    /**
     * Solar-powered engines become non-operational in zones whose solar
     * modifier is at or below this threshold (H3c — Neptune J zone). The
     * map marks the Neptune zone {@code solarMod = −6}; this guard makes it
     * a hard shutdown rather than letting a high-base-thrust engine still
     * produce positive net thrust there.
     */
    private static final int SOLAR_SHUTDOWN_SOLAR_MOD = MoveRules.SOLAR_SHUTDOWN_SOLAR_MOD;

    /**
     * Net thrust for an engine at a given node, with the weight class read
     * from the Wet chit's strip step ({@code dryStep + fuelStepsRemaining}):
     * {@code baseThrust + weightClassMod(step) + (solar ? node.solarMod : 0)}.
     *
     * <p>Afterburn (H3a) is intentionally NOT folded in here. By project
     * decision, afterburn is a flat layer on top of the post-weight-class
     * thrust — the cost is deducted from the AB turn-start's fuel budget
     * but does not feed back into weight class. Callers in
     * {@link #addTurnStartStates} add {@code engine.afterburnThrustGain()}
     * after this method returns.
     */
    private int effectiveThrust(int engineIndex, MapNode node, int fuelStepsRemaining, int leg) {
        EngineSpec engine = engines.get(engineIndex);
        // H3c hard shutdown: solar engines in deep outer zones are non-
        // operational regardless of base thrust. Returning 0 zeroes the
        // paid-burn budget of movements that START here; entry-time
        // operationality is gated separately by engineOperationalAt.
        if (MoveRules.solarShutdown(engine.solarPowered(), node.solarMod())) {
            return 0;
        }
        // H3c: the class is the band above the chit's exact strip step, which
        // can differ from the class of the integer Wet Mass label below it.
        int weightMod = FuelStrip.weightClassMod(dryByLeg[leg], fuelStepsRemaining);
        return MoveRules.netThrust(engine.baseThrust(), weightMod, engine.solarPowered() ? node.solarMod() : 0);
    }

    /**
     * The full menu of turn-start thrust boosts available to {@code engineIndex}
     * at {@code node} with {@code fuelSteps} fuel on hand: "spend x fuel steps
     * at movement start to get frozen net thrust y" (H3/H3a/F3d/G1f), unifying
     * fuel jettison and afterburn into one option list.
     *
     * <p>Menu contents, before pruning:
     * <ul>
     *   <li><b>base</b> — {@code (0, effectiveThrust(F), 0, 0)}: no spend, the
     *       plain weight-class thrust.</li>
     *   <li><b>AB</b> — {@code (cost, effectiveThrust(F)+gain, 1, 0)}, when the
     *       engine can afterburn and can afford it. Weight class is NOT
     *       recomputed from the post-AB fuel (project rule H3a): the gain
     *       layers on top of the base thrust.</li>
     *   <li><b>jettison rungs</b> — one per {@link FuelStrip#jettisonAmountsForClassChange}
     *       entry {@code x_k}: {@code (x_k, effectiveThrust(F-x_k), 0, x_k)}.</li>
     *   <li><b>rung+AB combos</b> — each rung layered with afterburn when
     *       affordable: {@code (x_k+cost, thrust_k+gain, 1, x_k)}.</li>
     * </ul>
     *
     * <p>Jettison-bearing options ({@code jettisonedSteps > 0}) are excluded
     * when {@code turnOne} (the player committed to the starting load — F3d)
     * or {@code !allowJettison} (request-level opt-out).
     *
     * <p>The result is sorted by {@code fuelCost} ascending, then Pareto-pruned:
     * an option is dropped if another surviving option is at least as good on
     * every axis (fuelCost no greater, thrust no smaller, oberthBonus no
     * smaller) — a straight improvement-or-tie, so the dropped option can
     * never be the uniquely best choice for any trigger.
     */
    List<ThrustBoost> boostMenu(int engineIndex, MapNode node, int fuelSteps,
                                boolean turnOne, boolean allowJettison) {
        return boostMenu(engineIndex, node, fuelSteps, turnOne, allowJettison, 0);
    }

    private List<ThrustBoost> boostMenu(int engineIndex, MapNode node, int fuelSteps,
                                        boolean turnOne, boolean allowJettison, int leg) {
        EngineSpec engine = engines.get(engineIndex);
        List<ThrustBoost> menu = new ArrayList<>();

        int baseThrust = effectiveThrust(engineIndex, node, fuelSteps, leg);
        menu.add(new ThrustBoost(0, baseThrust, 0, 0));

        int abCost = engine.afterburnFuelCost();
        boolean canAb = engine.canAfterburn();
        if (canAb && fuelSteps >= abCost) {
            menu.add(new ThrustBoost(abCost, baseThrust + engine.afterburnThrustGain(), 1, 0));
        }

        boolean jettisonEligible = allowJettison && !turnOne;
        if (jettisonEligible) {
            int[] rungs = FuelStrip.jettisonAmountsForClassChange(dryByLeg[leg], fuelSteps);
            for (int x : rungs) {
                int newFuel = fuelSteps - x;
                int rungThrust = effectiveThrust(engineIndex, node, newFuel, leg);
                menu.add(new ThrustBoost(x, rungThrust, 0, x));
                if (canAb && newFuel >= abCost) {
                    menu.add(new ThrustBoost(x + abCost, rungThrust + engine.afterburnThrustGain(),
                            1, x));
                }
            }
        }

        menu.sort(Comparator.comparingInt(ThrustBoost::fuelCost));
        return pruneBoostMenu(menu);
    }

    /**
     * Pareto-prune a boost menu: drop any option dominated by another —
     * i.e. another option with {@code fuelCost <=}, {@code thrust >=}, and
     * {@code oberthBonus >=} (with the pair not identical on all three, so an
     * option never removes itself). {@code jettisonedSteps} is provenance
     * only and does not participate in dominance.
     */
    private static List<ThrustBoost> pruneBoostMenu(List<ThrustBoost> menu) {
        List<ThrustBoost> survivors = new ArrayList<>(menu.size());
        for (ThrustBoost candidate : menu) {
            boolean dominated = false;
            for (ThrustBoost other : menu) {
                if (other == candidate) continue;
                boolean noWorse = other.fuelCost() <= candidate.fuelCost()
                        && other.thrust() >= candidate.thrust()
                        && other.oberthBonus() >= candidate.oberthBonus();
                boolean strictlyBetter = other.fuelCost() < candidate.fuelCost()
                        || other.thrust() > candidate.thrust()
                        || other.oberthBonus() > candidate.oberthBonus();
                if (noWorse && strictlyBetter) {
                    dominated = true;
                    break;
                }
            }
            if (!dominated) survivors.add(candidate);
        }
        return survivors;
    }

    /**
     * J2/J3 operational status of the state's activated engine while at
     * {@code node}. Non-operational when (a) solar-powered in the hard-
     * shutdown zone (J3a — Neptune J, {@code solarMod ≤
     * SOLAR_SHUTDOWN_SOLAR_MOD}), or (b) already decommissioned this
     * search (H6b sail aerobrake). A merely negative net thrust elsewhere
     * does NOT de-activate the card — it only zeroes the paid-burn budget
     * of movements that start there (H3/H5c). Non-operational blocks paid
     * burns (J2a) and picking up new Bonus Burns (H8a), but never the
     * spending of bonuses accumulated earlier in the move (H2b).
     */
    private boolean engineOperationalAt(SearchState state, MapNode node) {
        if ((state.decommissionedEngines & (1L << state.engineIndex)) != 0) return false;
        EngineSpec engine = engines.get(state.engineIndex);
        return !MoveRules.solarShutdown(engine.solarPowered(), node.solarMod());
    }

    // -------------------------------------------------------------------------
    // Lazy thrust-boost triggers (HF4A F3d / G1f jettison, H3a afterburn)
    //
    // Eager boost branching at every waitTurn floods the search with siblings
    // that are strictly dominated at output-Pareto time (less fuel, same
    // other dims) UNLESS they actually unlock a transition the base sibling
    // can't make. The trigger below spawns boost alternatives only when a
    // forward expansion blocks (or could be improved) for thrust reasons that
    // a menu option would resolve.
    // -------------------------------------------------------------------------

    /**
     * The situations where a bigger thrust boost than the current turn-start's
     * could unblock or improve a route. See {@link #maybeSpawnBoostAlt} for
     * the per-kind response mask.
     */
    private enum TriggerKind { THRUST_GATE, DEAD_ENGINE, FORCE_TURN_BUDGET, BURNS_EXHAUSTED, RADIATION, OBERTH }

    /**
     * Look at the most recent turn-start ancestor of {@code current} and
     * lazily enqueue the cheapest {@link #boostMenu} option that improves on
     * it: {@code thrust > ts.thrust} in general, or {@code thrust >=
     * minThrustNeeded} when the caller knows a concrete gate requirement
     * (currently only the search-loop {@link TriggerKind#THRUST_GATE} site,
     * via {@link #requiredThrustForTransition}; every other caller passes 0
     * and gets the plain "improves on ts.thrust" rule). {@code kind} is
     * retained for callers/documentation of the trigger taxonomy but no
     * longer masks which options may respond (phase 3 — every trigger
     * considers the full menu, jettison rungs, the pure-AB option, and
     * rung+AB combos alike); the distinction between "jettison" and
     * "afterburn" now exists only as data inside the {@link ThrustBoost}
     * options themselves.
     *
     * <p><b>Spawn mode (phase 3 — unified).</b> A jettisoning option (with or
     * without a combined afterburn) spawns via {@link #addTurnStartStates} at
     * its fuel level — this naturally covers every engine, since a fuel dump
     * changes weight class for the whole ship, not just the triggering engine
     * (matching phases 0–2). A PURE afterburn option (no jettison) instead
     * builds just the triggering engine's single state via
     * {@link #buildTurnStart}: afterburn cost/gain are per-engine card
     * parameters, so "spending engine A's afterburn" has no coherent meaning
     * for engine B's turn-start — spawning every other engine's plain sibling
     * at the same fuel level would just re-derive states {@link #waitTurn}
     * already produces, and charging them engine A's afterburn cost would be
     * wrong. This single-engine restriction for the pure-AB case is a
     * deliberate, documented choice (the plan's phase-3 fallback for an
     * "incoherent" fully-uniform path), not a leftover asymmetry: every
     * OPTION now comes from the same unified {@link #boostMenu}, and only the
     * final materialisation step (all engines vs. one) still branches on
     * whether the option touches fuel-strip weight class or not.
     *
     * <p><b>Over-firing is safe</b> (dedup via {@link #addIfBest}); under-firing
     * silently loses routes, so callers err toward triggering. Chaining is
     * preserved: a spawned alt's subtree can itself trigger further alts (e.g.
     * a jettison rung that still can't clear a gate re-triggers a bigger rung,
     * or a rung whose sibling still needs AB re-triggers the combo) exactly as
     * before, since every spawn goes through the normal {@code addIfBest}/
     * {@code enqueue} path and re-enters {@code expand*}/the search loop.
     */
    private void maybeSpawnBoostAlt(SearchState current, int minThrustNeeded, TriggerKind kind) {
        SearchState ts = current.turnStart();
        // speed-01: the option and the states it spawns depend only on ts and minThrustNeeded (the trigger kind masks
        // nothing). Once offered to the frontier, an equal state is refused for good: it stays in its bucket, or what
        // evicted it dominates it as well (dominance is transitive), so a repeat would only rebuild the menu.
        long bit = 1L << Math.min(Math.max(minThrustNeeded, 0), 63);
        if (minThrustNeeded < 63) {
            if ((ts.boostTried & bit) != 0) return;
            ts.boostTried |= bit;
        }
        List<ThrustBoost> menu = boostMenu(ts.engineIndex, ts.node, ts.fuelStepsRemaining,
                /*turnOne=*/ ts.parent == null, allowFuelJettison, ts.legIndex);

        int threshold = ts.thrust;
        ThrustBoost best = null;
        for (ThrustBoost option : menu) {
            if (option.fuelCost() == 0) continue; // base: identical to ts, never worth spawning
            // H3a: afterburn is once per movement. When ts itself already
            // afterburned, every AB-bearing option in its menu would charge
            // the (already-spent) afterburn cost a second time — the menu is
            // built from ts's post-AB fuel, so materialising such an option
            // double-deducts abCost while applying the gain once. Restores
            // the old maybeSpawnAfterburnAlt early-return; jettison-only
            // rungs stay eligible (matching the old jettison spawner, which
            // had no such guard).
            if (option.afterburned() && ts.afterburnedThisMove()) continue;
            boolean improves = minThrustNeeded > 0
                    ? option.thrust() >= minThrustNeeded
                    : option.thrust() > threshold;
            if (!improves) continue;
            if (best == null || option.fuelCost() < best.fuelCost()) {
                best = option;
            }
        }
        if (best == null) return;

        // Materialise the chosen option in two independent parts, because a
        // rung+AB combo is BOTH a jettison and an afterburn and each has a
        // different spawn scope. Routing a combo through a single branch (as an
        // earlier version did, keyed on jettisonedSteps > 0) fed the AB-reduced
        // fuel into addTurnStartStates, which re-derived weight class from it
        // (H3a violation) and, under lazy mode, dropped the afterburn gain/bit
        // entirely — silently losing any route that needs jettison AND afterburn
        // together to clear a thrust gate.
        int jettison = best.jettisonedSteps();
        if (jettison > 0) {
            // Jettison is ship-wide: it lifts the weight class for EVERY engine,
            // so spawn each engine's plain turn-start at the post-jettison fuel
            // level. Only the jettison is deducted here — per H3a any afterburn
            // cost must not feed the weight-class snapshot (that layer is added
            // below, on the triggering engine only).
            List<SearchState> spawned = new ArrayList<>(engines.size());
            addTurnStartStates(spawned, ts, ts.fuelStepsRemaining - jettison, jettison,
                    ts.turn, ts.parent);
            for (SearchState s : spawned) {
                if (addIfBest(s, bestFound)) enqueue(s);
            }
        }
        if (best.afterburned()) {
            // Afterburn is a per-engine card, layered on the TRIGGERING engine's
            // turn-start on top of any jettison already applied. Use the option's
            // precomputed thrust (base+gain, H3a) directly — never re-derived from
            // the AB-reduced fuel. best.fuelCost() covers jettison + AB cost, so
            // the combo lands at the correct post-jettison-and-AB fuel level.
            EngineSpec engine = engines.get(ts.engineIndex);
            SearchState s = buildTurnStart(ts, ts.engineIndex, engine, best,
                    ts.fuelStepsRemaining - best.fuelCost(), ts.turn, ts.parent, ts.legIndex);
            if (addIfBest(s, bestFound)) enqueue(s);
        }
    }

    /**
     * Minimum {@code thrust} a transition would need to clear the thrust
     * gates inside {@link #isAllowed} (landing-burn, site-landing, site-
     * liftoff). Returns 0 when the transition has no thrust gate.
     *
     * <p>Used by the search loop to decide whether an {@code isAllowed}
     * rejection was thrust-related (and therefore a candidate for lazy
     * jettison) vs. structural (no-U-turn, flyby reentry, etc.).
     */
    private int requiredThrustForTransition(MapNode from, MapNode to) {
        int required = 0;
        // Landing-burn gate (≥)
        if (!to.landing().isZero() && to.thrustRequired() > 0) {
            required = Math.max(required, to.thrustRequired());
        }
        // Powered-landing gate (>), modulo aerobrake bypass for size ≥ 6
        if (to.isSite()) {
            int siteReq = to.thrustRequired();
            if (siteReq > 0) {
                boolean viaDecChain = from.isDecorative();
                boolean viaOneWayIn = MoveRules.isOneWay(map.edgeLabel(from, to));
                boolean aerobrakeEligible = MoveRules.aerobrakeLanding(viaOneWayIn, viaDecChain, false, siteReq, false);
                if (!aerobrakeEligible) {
                    required = Math.max(required, siteReq + 1);
                }
            }
        }
        // Liftoff gate (>)
        if (from.isSite() && from.thrustRequired() > 0) {
            required = Math.max(required, from.thrustRequired() + 1);
        }
        return required;
    }

    // -------------------------------------------------------------------------
    // Transition restrictions — movement rules that can't be expressed by the
    // edge-cost model alone. Each rule is its own predicate for readability.
    // -------------------------------------------------------------------------

    /** Composite gate: every rule must permit the transition for it to be allowed. */
    private boolean isAllowed(SearchState from, SearchState to) {
        // Flyby re-entry applies unconditionally (same-node or cross-node).
        if (isFlybyReentry(from, to)) return false;

        boolean sameNode = from.node.equals(to.node);
        if (!sameNode) {
            if (!passesLandingBurnThrustGate(to))   return false;
            if (!passesSiteLandingRule(from, to))   return false;
            if (!passesSiteLiftoffRule(from, to))   return false;
            if (!passesSynodicSeasonGate(from, to)) return false;
            if (isReversingLastMove(from, to))      return false;
        } else if (from.turn != to.turn) {
            // Same-node different-turn = waitTurn.
            if (!canEndTurnHere(from))              return false;
        }
        return true;
    }

    /**
     * HF4A B7h/H6: synodic comet sites and their adjacent coloured spaces
     * are gated by season — a Spacecraft can only enter or leave them when
     * the Sunspot Cube is in the matching season. The "adjacent coloured
     * space" is auto-derived as the closest non-decorative neighbour of
     * each tagged site (see {@link SolarMap#synodicGate(MapNode)}).
     *
     * <p>Both endpoints of the transition are checked: if either side is
     * a gated node and the current season doesn't match, the transition
     * is rejected. This naturally enforces both entry AND exit semantics.
     */
    private boolean passesSynodicSeasonGate(SearchState from, SearchState to) {
        // Fast path: most Spaces have no gate, and the season is only needed for one.
        if (!synodicGated(to.nodeIdx) && !synodicGated(from.nodeIdx)) return true;
        // Liftoff: 'from' was reached at from.turn; the move into 'to'
        // happens during to.turn (which equals from.turn unless this
        // transition crosses a turn boundary, but that's only true for
        // waitTurn — handled separately by sameNode branch above).
        Season season = seasonAtTurn(to.turn);
        return MoveRules.seasonGateOpen(map, to.node, season) && MoveRules.seasonGateOpen(map, from.node, season);
    }

    /** speed-01: per node index, 1 = a synodic gate ({@link SolarMap#synodicGate}), -1 = none, 0 = not looked up yet. */
    private byte[] synodicGateByIdx;

    private boolean synodicGated(int idx) {
        if (synodicGateByIdx == null) synodicGateByIdx = new byte[map.nodeCount()];
        byte b = synodicGateByIdx[idx];
        if (b == 0) synodicGateByIdx[idx] = b = map.synodicGate(map.nodeByIndex(idx)) != null ? (byte) 1 : (byte) -1;
        return b > 0;
    }

    /** A landing-burn node requires {@code thrust ≥ thrustRequired}. */
    private static boolean passesLandingBurnThrustGate(SearchState to) {
        return MoveRules.landerBurnThrustOk(to.node, to.thrust, true);
    }

    /**
     * H6a / H6b: powered landing on a site requires {@code thrust > siteSize};
     * aerobrake landings bypass this gate when {@code siteSize ≥ 6}. Aerobrake
     * entry takes one of two forms in the HF4A data:
     * <ol>
     *   <li>dec-chain entry: the "0" one-way label sits upstream, so by the
     *       time we reach the site the source node is a decorative.</li>
     *   <li>direct entry: the "0" one-way label sits on the final edge
     *       leading into the site (e.g. haz-lagrange → Mars: north pole).</li>
     * </ol>
     */
    private boolean passesSiteLandingRule(SearchState from, SearchState to) {
        if (!to.node.isSite()) return true;
        int required = to.node.thrustRequired();
        if (MoveRules.poweredLanding(to.thrust, required)) return true;

        boolean viaDecChain = from.node.isDecorative();
        boolean viaOneWayIn = MoveRules.isOneWay(map.edgeLabel(from.node, to.node));
        return MoveRules.aerobrakeLanding(viaOneWayIn, viaDecChain, false, required, false);
    }

    /** H6a: liftoff from a site requires {@code thrust > siteSize}. */
    private static boolean passesSiteLiftoffRule(SearchState from, SearchState to) {
        if (!from.node.isSite()) return true;
        return MoveRules.poweredLanding(to.thrust, from.node.thrustRequired());
    }

    /** Cannot end a turn on a landing-burn node or a decorative (mid-edge) node. */
    private static boolean canEndTurnHere(SearchState at) {
        return MoveRules.canStop(at.node);
    }

    /** No-U-turn: cannot immediately return to the node we just came from. */
    private static boolean isReversingLastMove(SearchState from, SearchState to) {
        return MoveRules.isUTurn(from.previousNodeIdx, to.nodeIdx);
    }

    /** Cannot re-enter a flyby node already used this turn. */
    private static boolean isFlybyReentry(SearchState from, SearchState to) {
        return !MoveRules.flybyEntryAllowed(from.bonusSites.contains(to.node.id()), false);
    }

    // -------------------------------------------------------------------------
    // Pareto-frontier management
    // -------------------------------------------------------------------------

    /**
     * Attempts to insert {@code state} into the Pareto frontier at its
     * comparability-context bucket. Returns true (and updates the frontier)
     * if the state is non-dominated. Bucket members are guaranteed to share
     * (nodeIdx, engineIndex, entryLabel, prevNodeIdx) by construction,
     * so {@link SearchState#notDominatedBy}'s context early-returns are
     * structurally dead here — every call exercises only the cost dims.
     */
    private boolean addIfBest(SearchState state, Map<FrontierKey, List<SearchState>> bestFound) {
        FrontierKey key = keyOf(state);
        // speed-01: a first bucket of 4 (ArrayList() makes room for 10 at the first add); most buckets stay small.
        Bucket existing = (Bucket) bestFound.computeIfAbsent(key, k -> new Bucket());

        // Thrust handling inside the bucket:
        //  - Proposal 1 (thrust in key): every bucket member shares the same
        //    clamped thrust by construction, so the in-bucket thrust axis is
        //    structurally dead — pass 0 to skip it.
        //  - Option A: every bucket member shares this node, so the scoped
        //    clamp cap is the same for all comparisons here — look it up once.
        final int cap = keyThrustCap > 0 ? 0 : thrustCapFor(state.node);

        // Reject if any existing state dominates or equals the new state, else evict the existing states the new one
        // dominates. speed-01: one pass (SearchState.relation) answers both questions per member; the evictions are only
        // marked on the way and made when no member rejected the state, as the two passes did. An equal member
        // (equalState) dominates by the visitedNodes tie-break: the bucket's members share node, engine, lane and
        // previous node, the rest of equalState is the dominance dimensions.
        final boolean sites = bonusSitesSound;
        int n = existing.size();
        int evict = 0;
        boolean packed = cap == 0 && !sites && state.dom >= 0;
        long[] dom = existing.dom;
        int[] num = existing.num, den = existing.den, visited = existing.visited;
        for (int i = 0; i < n; i++) {
            int r = packed && dom[i] >= 0
                    ? SearchState.relation(state.dom, state.partialNum, state.partialDen, state.visitedNodes, dom[i], num[i], den[i], visited[i])
                    : state.relation(existing.get(i), cap, sites);
            if (r == SearchState.OTHER_DOMINATES) {
                for (int j = 0; j < i && evict > 0; j++) {
                    SearchState e = existing.get(j);
                    if (e.evicted) { e.evicted = false; evict--; }
                }
                return false;
            }
            if (r == SearchState.THIS_DOMINATES) {
                existing.get(i).evicted = true;
                evict++;
            }
        }
        if (evict > 0) existing.removeEvicted();

        existing.add(state);
        // No sort needed — the priority queue governs expansion order; this list
        // is only scanned for dominance/identity, both order-independent.
        return true;
    }

    /**
     * speed-01: a frontier bucket, the states in insertion order with their dominance fields alongside in flat arrays
     * ({@link SearchState#dom}, the fractional fuel, visitedNodes), so the scan of {@link #addIfBest} reads contiguous
     * memory instead of one object per member. A List of its states for everything else.
     */
    static final class Bucket extends AbstractList<SearchState> implements RandomAccess {
        private SearchState[] items = new SearchState[4];
        long[] dom = new long[4];
        int[] num = new int[4], den = new int[4], visited = new int[4];
        private int size;

        @Override public SearchState get(int i) {
            Objects.checkIndex(i, size);
            return items[i];
        }

        @Override public int size() { return size; }

        @Override public boolean add(SearchState s) {
            if (size == items.length) {
                int cap = size * 2;
                items = Arrays.copyOf(items, cap);
                dom = Arrays.copyOf(dom, cap);
                num = Arrays.copyOf(num, cap);
                den = Arrays.copyOf(den, cap);
                visited = Arrays.copyOf(visited, cap);
            }
            items[size] = s;
            dom[size] = s.dom;
            num[size] = s.partialNum;
            den[size] = s.partialDen;
            visited[size] = s.visitedNodes;
            size++;
            modCount++;
            return true;
        }

        /** Drops the members marked {@link SearchState#evicted}, the others keeping their order. */
        void removeEvicted() {
            int w = 0;
            for (int r = 0; r < size; r++) {
                SearchState s = items[r];
                if (s.evicted) continue;
                items[w] = s;
                dom[w] = dom[r];
                num[w] = num[r];
                den[w] = den[r];
                visited[w] = visited[r];
                w++;
            }
            for (int i = w; i < size; i++) items[i] = null;
            size = w;
            modCount++;
        }
    }

    /**
     * Returns true if the state is still present in its comparability-context
     * bucket (it may have been evicted by a state enqueued after it).
     */
    private boolean isStillBest(SearchState state, Map<FrontierKey, List<SearchState>> bestFound) {
        // speed-01: every enqueued state went into its bucket (addIfBest), and only the eviction there takes one out,
        // so the flag answers what the bucket scan did, without the key and the scan.
        return !state.evicted;
    }
}
