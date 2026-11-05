package com.hf4all.planner.pathfinder.rules;

import com.hf4all.planner.api.EngineSpec;
import com.hf4all.planner.api.MultiLegRequest;
import com.hf4all.planner.api.MultiLegRequest.Leg;
import com.hf4all.planner.api.MultiLegResponse;
import com.hf4all.planner.api.PathNode;
import com.hf4all.planner.api.TraverseRequest;
import com.hf4all.planner.api.TraverseResponse;
import com.hf4all.planner.map.MapLoader;
import com.hf4all.planner.model.Fraction;
import com.hf4all.planner.model.MapNode;
import com.hf4all.planner.model.SolarMap;
import com.hf4all.planner.pathfinder.LegBounds;
import com.hf4all.planner.pathfinder.Pathfinder;
import com.hf4all.planner.rules.MoveRules;
import com.hf4all.planner.support.MapSubgraph;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link LegBounds} and the A* it steers: the search stays correct only while the matrices
 * never exceed a real flight, so they are held against what the plain search really flies.
 */
class LegBoundsTest {

    private static final String LEO = "90";
    private static final String HYGIEA = "480";
    private static final EngineSpec STRONG = new EngineSpec(13, 2, false, 0);
    private static final EngineSpec MID = new EngineSpec(5, 2, false, 0);
    private static final EngineSpec WEAK = new EngineSpec(1, 1, false, 0);
    private static final EngineSpec HALF = new EngineSpec(9, 1, 2, false, 0, 0, 0, false, false);
    private static final EngineSpec AFTERBURNER = new EngineSpec(3, 1, 3, false, 1, 1, 1, false, false);
    private static final EngineSpec SOLAR = new EngineSpec(7, 1, true, 0);
    private static final EngineSpec MAG_SAIL = new EngineSpec(4, 1, 1, false, 0, 0, 0, true, false);
    private static final List<EngineSpec> ENGINES = List.of(STRONG, MID, HALF, AFTERBURNER, SOLAR, MAG_SAIL);

    private static SolarMap map;
    /** Parts of the map with a start each: around LEO, Jupiter's flybys and Solar Oberth. */
    private static List<SolarMap> parts;
    private static List<String> partStarts;

    @BeforeAll
    static void load() {
        map = MapLoader.loadDefault();
        parts = new ArrayList<>();
        partStarts = new ArrayList<>();
        for (String center : List.of(LEO, "528", "1486")) {
            SolarMap part = MapSubgraph.extract(map, center, 10);
            parts.add(part);
            partStarts.add(MoveRules.canStop(part.nodeById(center)) ? center : stops(part).get(0));
        }
    }

    private static List<String> stops(SolarMap part) {
        List<String> out = new ArrayList<>();
        for (MapNode n : part.allNodes()) if (MoveRules.canStop(n)) out.add(n.id());
        out.sort(String::compareTo);
        return out;
    }

    private static Set<String> vectors(MultiLegResponse r) {
        Set<String> out = new TreeSet<>();
        for (MultiLegResponse.Route x : r.routes()) {
            out.add(x.fuelStepsRemaining() + "|" + x.turns() + "|" + x.hazards() + "|" + x.worstRadRoll());
        }
        return out;
    }

    private static Map<Integer, PathNode> byId(PathNode root) {
        Map<Integer, PathNode> out = new HashMap<>();
        List<PathNode> open = new ArrayList<>(List.of(root));
        while (!open.isEmpty()) {
            PathNode n = open.remove(open.size() - 1);
            out.put(n.id(), n);
            open.addAll(n.children());
        }
        return out;
    }

    @Test
    void theHardcodedMatricesAreTheOnesOfTheMap() {
        assertEquals(LegBounds.mapHash(map), LegBounds.hardcoded().mapHash(),
                "the map changed: run LegBounds.main to write " + LegBounds.RESOURCE + " again");
        LegBounds fresh = LegBounds.compute(map, LegBounds.targets(map));
        for (String target : LegBounds.targets(map)) {
            for (MapNode from : map.allNodes()) {
                assertEquals(fresh.halfBurns(from.id(), target), LegBounds.hardcoded().halfBurns(from.id(), target), from.id() + " to " + target);
                assertEquals(fresh.hazards(from.id(), target), LegBounds.hardcoded().hazards(from.id(), target), from.id() + " to " + target);
            }
        }
    }

    @Test
    void aTargetIsNoDistanceFromItself() {
        assertEquals(0, LegBounds.hardcoded().halfBurns(LEO, LEO));
        assertEquals(0, LegBounds.hardcoded().hazards(LEO, LEO));
        assertTrue(LegBounds.hardcoded().halfBurns(LEO, "115") > 0, "Luna takes burns");
    }

    /** Every arrival of a plain search is a real flight: no cost of it may be under the matrix. */
    @Test
    void noRealFlightCostsLessThanTheMatrices() {
        int checked = 0;
        for (int p = 0; p < parts.size(); p++) {
            String start = partStarts.get(p);
            for (EngineSpec engine : ENGINES) {
                TraverseResponse r = Pathfinder.traverse(parts.get(p), new TraverseRequest(start, List.of(engine), 3, 25, false, 1));
                Map<Integer, PathNode> nodes = byId(r.tree());
                Fraction burn = engine.fuelConsumption();
                for (Map.Entry<String, List<Integer>> endpoint : r.endpoints().entrySet()) {
                    int halfBurns = LegBounds.hardcoded().halfBurns(start, endpoint.getKey());
                    int hazards = LegBounds.hardcoded().hazards(start, endpoint.getKey());
                    if (halfBurns < 0) continue; // not a Space a leg may end on
                    String flight = start + " to " + endpoint.getKey() + " on " + engine;
                    assertNotEquals(255, halfBurns, flight);
                    for (int id : endpoint.getValue()) {
                        PathNode arrival = nodes.get(id);
                        assertTrue(arrival.hazards() >= hazards, flight + ": " + arrival.hazards() + " Hazards, at least " + hazards);
                        long spent = 25 - arrival.fuelStepsRemaining();
                        assertTrue(spent * 2 * burn.denominator() >= (long) halfBurns * burn.numerator(),
                                flight + ": " + spent + " steps, at least " + halfBurns + " half burns");
                        checked++;
                    }
                }
            }
        }
        assertTrue(checked > 1000, "checked " + checked);
    }

    @Test
    void theBoundsChangeNoRouteOfRandomFlights() {
        Random rnd = new Random(20261105);
        int withRoutes = 0;
        for (int i = 0; i < 90; i++) {
            int p = i % parts.size();
            SolarMap part = parts.get(p);
            List<String> stops = stops(part);
            EngineSpec a = ENGINES.get(rnd.nextInt(ENGINES.size()));
            EngineSpec b = ENGINES.get(rnd.nextInt(ENGINES.size()));
            List<EngineSpec> engines = rnd.nextBoolean() ? List.of(a) : List.of(a, b);
            List<Integer> all = engines.size() == 1 ? List.of(0) : List.of(0, 1);
            List<Leg> legs = new ArrayList<>();
            String at = partStarts.get(p);
            int count = 1 + rnd.nextInt(3);
            for (int k = 0; k < count; k++) {
                String to;
                do { to = stops.get(rnd.nextInt(stops.size())); } while (to.equals(at));
                legs.add(new Leg(to, all, rnd.nextInt(5) - 2));
                at = to;
            }
            MultiLegRequest request = new MultiLegRequest(partStarts.get(p), engines, 2 + rnd.nextInt(6), 8 + rnd.nextInt(16),
                    rnd.nextBoolean(), 1 + rnd.nextInt(12), legs);
            MultiLegResponse without = Pathfinder.traverseLegs(part, request, LegBounds.NONE);
            MultiLegResponse with = Pathfinder.traverseLegs(part, request);
            assertFalse(without.truncated(), "the case is small enough to be exact: " + request);
            assertFalse(with.truncated(), "the case is small enough to be exact: " + request);
            assertEquals(vectors(without), vectors(with), request.toString());
            if (!with.routes().isEmpty()) withRoutes++;
        }
        assertTrue(withRoutes > 15, "flights with a route: " + withRoutes);
    }

    @Test
    void theBoundsChangeNoRouteOfAFlightOnTheWholeMap() {
        MultiLegRequest request = new MultiLegRequest(LEO, List.of(STRONG), 6, 20, false, 5,
                List.of(new Leg("115", List.of(0), 2), new Leg(LEO, List.of(0), 0)));
        MultiLegResponse with = Pathfinder.traverseLegs(map, request);
        assertFalse(with.routes().isEmpty());
        assertEquals(vectors(Pathfinder.traverseLegs(map, request, LegBounds.NONE)), vectors(with));
    }

    @Test
    void aSiteNoEngineCanLandOnIsRefusedBeforeTheSearch() {
        MultiLegResponse r = Pathfinder.traverseLegs(map, new MultiLegRequest(LEO, List.of(WEAK), 6, 10, false, 1,
                List.of(new Leg(HYGIEA, List.of(0), 0))));
        assertTrue(r.routes().isEmpty());
        assertFalse(r.truncated());
        assertEquals("leg 1: no engine of the leg can land on 480 (size 5) at Dry Mass 6", r.status());
    }

    @Test
    void theCheckReadsTheEnginesOfEachLeg() {
        MultiLegResponse r = Pathfinder.traverseLegs(map, new MultiLegRequest(LEO, List.of(STRONG, WEAK), 6, 10, false, 1,
                List.of(new Leg("334", List.of(0), 0), new Leg(HYGIEA, List.of(1), 0))));
        assertEquals("leg 2: no engine of the leg can land on 480 (size 5) at Dry Mass 6", r.status());
        r = Pathfinder.traverseLegs(map, new MultiLegRequest(LEO, List.of(STRONG, WEAK), 6, 10, false, 1,
                List.of(new Leg(HYGIEA, List.of(0, 1), 0))));
        assertFalse(r.status().contains("can land"), r.status());
    }

    /** The check must not refuse what the search can do: an aerobrake, a solar engine's best zone, a light craft. */
    @Test
    void theCheckRefusesNoSiteAPlainSearchLandsOn() {
        int sites = 0;
        for (int p = 0; p < parts.size(); p++) {
            SolarMap part = parts.get(p);
            String start = partStarts.get(p);
            for (EngineSpec engine : List.of(WEAK, new EngineSpec(2, 1, false, 0), SOLAR, AFTERBURNER)) {
                TraverseResponse r = Pathfinder.traverse(part, new TraverseRequest(start, List.of(engine), 2, 25, false, 1));
                for (String id : r.endpoints().keySet()) {
                    if (!part.nodeById(id).isSite() || id.equals(start)) continue;
                    MultiLegResponse legs = Pathfinder.traverseLegs(part, new MultiLegRequest(start, List.of(engine), 2, 25, false, 1,
                            List.of(new Leg(id, List.of(0), 0))));
                    assertFalse(legs.status().contains("can land"), id + " on " + engine + ": " + legs.status());
                    assertFalse(legs.routes().isEmpty(), id + " on " + engine + ": " + legs.status());
                    sites++;
                }
            }
        }
        assertTrue(sites > 5, "sites " + sites);
    }
}
