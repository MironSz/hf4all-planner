package com.hf4all.game.bot;

import com.hf4all.game.data.GameData;
import com.hf4all.planner.api.EngineSpec;
import com.hf4all.planner.api.PathNode;

import java.util.ArrayList;
import java.util.List;

/**
 * One planner route cut into Turns, as the bot flies it: per leg the engine, the afterburn and jettison at the Turn
 * start, the real Spaces entered in order (decorative points skipped) and the fuel left at the end. Built from a
 * root-to-leaf path of the planner's tree the way {@code PlannerCrossCheck} replays one.
 */
public final class RoutePlan {

    /** One Turn of flight. {@code engine} indexes the request's engine list; {@code hazards} counts the Hazard Spaces entered. */
    public record Leg(int turn, String from, int engine, boolean afterburn, int jettison, List<String> steps, String to, int fuelAfter, int hazards) {
        public boolean moves() { return !steps.isEmpty(); }
    }

    public final String start;
    public final String end;
    public final int turns;
    public final int hazards;
    public final int worstBelt;
    public final int fuelSpent;
    public final int fuelLeft;
    public final List<Leg> legs;
    /** The request's engine list, the one {@link Leg#engine} indexes (empty when not known). */
    public final List<EngineSpec> engines;

    RoutePlan(String start, String end, int turns, int hazards, int worstBelt, int fuelSpent, int fuelLeft, List<Leg> legs) {
        this(start, end, turns, hazards, worstBelt, fuelSpent, fuelLeft, legs, List.of());
    }

    RoutePlan(String start, String end, int turns, int hazards, int worstBelt, int fuelSpent, int fuelLeft, List<Leg> legs, List<EngineSpec> engines) {
        this.start = start;
        this.end = end;
        this.turns = turns;
        this.hazards = hazards;
        this.worstBelt = worstBelt;
        this.fuelSpent = fuelSpent;
        this.fuelLeft = fuelLeft;
        this.legs = legs;
        this.engines = engines;
    }

    /** The engine a leg was planned on, or null when not known. */
    public EngineSpec engineOf(Leg leg) { return leg.engine() >= 0 && leg.engine() < engines.size() ? engines.get(leg.engine()) : null; }

    /** The route of a root-to-leaf path ({@code path.get(0)} is the start). */
    static RoutePlan of(List<PathNode> path, List<EngineSpec> engines) {
        var map = GameData.get().map;
        List<Leg> legs = new ArrayList<>();
        int i = 0;
        int firstTurn = path.get(0).turns();
        int turn = firstTurn;
        int hazBefore = 0;
        while (i < path.size()) {
            int j = i + 1;
            while (j < path.size() && path.get(j).turns() == turn) j++;
            PathNode ts = path.get(i);
            List<PathNode> moves = path.subList(i + 1, j);
            int ab = ts.afterburnedHere(), jet = ts.jettisonedHere();
            // The turn-1 seed may be a separate child carrying afterburn / jettison (same Space, same turn).
            if (turn == firstTurn && !moves.isEmpty() && moves.get(0).nodeId().equals(ts.nodeId()) && (moves.get(0).afterburnedHere() > 0 || moves.get(0).jettisonedHere() > 0)) {
                ab = moves.get(0).afterburnedHere();
                jet = moves.get(0).jettisonedHere();
            }
            List<String> steps = new ArrayList<>();
            String at = ts.nodeId();
            int engine = -1;
            for (PathNode n : moves) {
                if (engine < 0 && n.engineIndex() >= 0 && !n.nodeId().equals(ts.nodeId())) engine = n.engineIndex();
                if (n.nodeId().equals(at)) continue;
                var node = map.node(n.nodeId());
                if (node != null && "decorative".equals(node.t)) { at = n.nodeId(); continue; }
                steps.add(n.nodeId());
                at = n.nodeId();
            }
            if (engine < 0) engine = moves.stream().filter(n -> n.engineIndex() >= 0).map(PathNode::engineIndex).findFirst().orElse(0);
            PathNode last = path.get(j - 1);
            int haz = last.hazards() - hazBefore;
            hazBefore = last.hazards();
            legs.add(new Leg(turn - firstTurn + 1, ts.nodeId(), engine, ab > 0, jet, steps, last.nodeId(), last.fuelStepsRemaining(), Math.max(0, haz)));
            if (j >= path.size()) break;
            turn = path.get(j).turns();
            i = j;
        }
        PathNode end = path.get(path.size() - 1);
        int turns = 0;
        for (Leg l : legs) if (l.moves()) turns = Math.max(turns, l.turn());
        return new RoutePlan(path.get(0).nodeId(), end.nodeId(), turns, end.hazards(), end.worstRadRoll(), end.fuelSpent(), end.fuelStepsRemaining(), legs, engines);
    }

    /**
     * The rest of the route once its first moving leg is flown: it starts where that leg ends, with the Turns, Hazards and fuel
     * still ahead (the worst Belt Roll is kept: the planner gives it for the whole route). Null when nothing is left to fly.
     */
    public RoutePlan rest() {
        int first = -1;
        for (int i = 0; i < legs.size(); i++) if (legs.get(i).moves()) { first = i; break; }
        if (first < 0) return null;
        Leg flown = legs.get(first);
        List<Leg> rest = new ArrayList<>();
        int turns = 0, hazards = 0;
        for (int i = first + 1; i < legs.size(); i++) {
            Leg l = legs.get(i);
            Leg r = new Leg(l.turn() - flown.turn(), l.from(), l.engine(), l.afterburn(), l.jettison(), l.steps(), l.to(), l.fuelAfter(), l.hazards());
            rest.add(r);
            if (r.moves()) { turns = Math.max(turns, r.turn()); hazards += r.hazards(); }
        }
        if (rest.stream().noneMatch(Leg::moves)) return null;
        return new RoutePlan(flown.to(), end, turns, hazards, worstBelt, Math.max(0, flown.fuelAfter() - fuelLeft), fuelLeft, rest, engines);
    }

    /** This route for a craft that starts with {@code less} fuel steps fewer: the same burn, as much less at the end of every leg. */
    RoutePlan withLessFuel(int less) {
        List<Leg> lighter = new ArrayList<>(legs.size());
        for (Leg l : legs) lighter.add(new Leg(l.turn(), l.from(), l.engine(), l.afterburn(), l.jettison(), l.steps(), l.to(), l.fuelAfter() - less, l.hazards()));
        return new RoutePlan(start, end, turns, hazards, worstBelt, fuelSpent, fuelLeft - less, lighter, engines);
    }

    /** This route for a craft that starts it with {@code fuel} steps aboard: its fuel left falls below zero when they do not do for the burn. */
    public RoutePlan withFuelAboard(int fuel) {
        int less = fuelLeft + fuelSpent - fuel;
        return less == 0 ? this : withLessFuel(less);
    }

    /** The legs that actually move (a leg without steps is a Turn of waiting at the same Space). */
    public List<Leg> movingLegs() { return legs.stream().filter(Leg::moves).toList(); }

    /**
     * The first moving leg when it is flown this Turn (its {@code turn} is 1), else null: the route waits first (e.g. for the Venus flyby
     * to open in season blue, H8c) and its first moving leg belongs to a later Turn. {@link #movingLegs} drops the waiting legs, so
     * {@code movingLegs().get(0)} flown now runs a later Turn's leg in this Turn's season (85747 P2 Y44-Y46: "leg 4/3/2 ... 33" flown in red,
     * the step onto Venus refused every Turn, the HomeLab trip given up with the Home Bernal unanchored for 30 years).
     */
    public Leg legNow() {
        for (Leg l : legs) if (l.moves()) return l.turn() <= 1 ? l : null;
        return null;
    }

    /** The Turn of the first moving leg (1 = this Turn), or 0 when nothing moves. */
    public int firstMoveTurn() {
        for (Leg l : legs) if (l.moves()) return l.turn();
        return 0;
    }

    @Override public String toString() {
        StringBuilder b = new StringBuilder(start + "->" + end + " T" + turns + " haz" + hazards + " belt" + worstBelt + " fuel-" + fuelSpent + " left" + fuelLeft + ":");
        for (Leg l : legs) if (l.moves()) b.append(" [T").append(l.turn()).append(l.afterburn() ? "+AB" : "").append(l.jettison() > 0 ? "-J" + l.jettison() : "").append(' ').append(String.join(" ", l.steps())).append(']');
        return b.toString();
    }
}
