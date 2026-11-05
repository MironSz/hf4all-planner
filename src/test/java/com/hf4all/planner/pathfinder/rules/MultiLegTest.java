package com.hf4all.planner.pathfinder.rules;

import com.google.gson.Gson;
import com.hf4all.planner.api.EngineSpec;
import com.hf4all.planner.api.MultiLegRequest;
import com.hf4all.planner.api.MultiLegRequest.Leg;
import com.hf4all.planner.api.MultiLegResponse;
import com.hf4all.planner.api.PathNode;
import com.hf4all.planner.api.TraverseRequest;
import com.hf4all.planner.api.TraverseResponse;
import com.hf4all.planner.map.MapLoader;
import com.hf4all.planner.model.FuelStrip;
import com.hf4all.planner.model.SolarMap;
import com.hf4all.planner.pathfinder.Pathfinder;
import com.hf4all.planner.server.handler.MultiLegHandler;
import com.hf4all.planner.support.MapSubgraph;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link Pathfinder#traverseLegs}: a flight through given Spaces in one pass. The plain
 * {@link Pathfinder#traverse} serves as the oracle: one leg without a mass change has to give its
 * costs exactly, and a flight has to match plain searches chained by hand over the F2b chit move.
 */
class MultiLegTest {

    private static final String LEO = "90";
    private static final String SHACKLETON = "115";
    private static final EngineSpec MID = new EngineSpec(5, 2, false, 0);
    private static final EngineSpec STRONG = new EngineSpec(13, 2, false, 0);

    private static SolarMap sub;
    /** Non-decorative Spaces of the subgraph the craft can stop on, a few hops from LEO. */
    private static List<String> stops;

    @BeforeAll
    static void load() {
        sub = MapSubgraph.extract(MapLoader.loadDefault(), LEO, 10);
        TraverseResponse all = Pathfinder.traverse(sub, new TraverseRequest(LEO, List.of(STRONG), 4, 29, true, 1));
        stops = new ArrayList<>();
        for (String id : new TreeSet<>(all.endpoints().keySet())) {
            var n = sub.nodeById(id);
            if (!id.equals(LEO) && n.landing().isZero() && !n.isDecorative() && !n.isFlyby()) stops.add(id);
        }
        assertTrue(stops.size() > 10, "the fixture has places to go: " + stops);
    }

    private static MultiLegRequest flight(String start, List<EngineSpec> engines, int dry, int fuel, boolean jettison, int year, Leg... legs) {
        return new MultiLegRequest(start, engines, dry, fuel, jettison, year, List.of(legs));
    }

    private static Leg leg(String to, int massChange) {
        return new Leg(to, List.of(0), massChange);
    }

    private static String vector(int fuel, int turn, int hazards, int rad) {
        return fuel + "|" + turn + "|" + hazards + "|" + rad;
    }

    private static Set<String> vectors(MultiLegResponse r) {
        Set<String> out = new TreeSet<>();
        for (MultiLegResponse.Route route : r.routes()) {
            out.add(vector(route.fuelStepsRemaining(), route.turns(), route.hazards(), route.worstRadRoll()));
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

    /** The plain search's arrivals at {@code to}. */
    private static List<PathNode> arrivals(TraverseRequest req, String to) {
        TraverseResponse r = Pathfinder.traverse(sub, req);
        assertEquals("ok", r.status());
        Map<Integer, PathNode> nodes = byId(r.tree());
        List<PathNode> out = new ArrayList<>();
        for (int id : r.endpoints().getOrDefault(to, List.of())) out.add(nodes.get(id));
        return out;
    }

    private static Set<String> plainVectors(TraverseRequest req, String to) {
        Set<String> out = new TreeSet<>();
        for (PathNode n : arrivals(req, to)) out.add(vector(n.fuelStepsRemaining(), n.turns(), n.hazards(), n.worstRadRoll()));
        return out;
    }

    // -------------------------------------------------------------------------
    // One leg is the plain search
    // -------------------------------------------------------------------------

    @Test
    void oneLegWithoutMassGivesThePlainSearchsCosts() {
        for (int year : new int[] {1, 7}) {
            for (boolean jettison : new boolean[] {false, true}) {
                for (String to : stops) {
                    if (to.hashCode() % 3 != 0) continue;
                    Set<String> legs = vectors(Pathfinder.traverseLegs(sub, flight(LEO, List.of(MID), 4, 29, jettison, year, leg(to, 0))));
                    assertEquals(plainVectors(new TraverseRequest(LEO, List.of(MID), 4, 29, jettison, year), to), legs,
                            "to " + to + ", year " + year + ", jettison " + jettison);
                }
            }
        }
    }

    @Test
    void aLoadAtTheStartIsThePlainSearchOfTheLoadedCraft() {
        int fuelAfter = FuelStrip.fuelStepsAfterCargo(4, 12, 6);
        MultiLegResponse r = Pathfinder.traverseLegs(sub, flight(LEO, List.of(STRONG), 4, 12, false, 3, leg(LEO, 2), leg(SHACKLETON, 0)));
        assertEquals(plainVectors(new TraverseRequest(LEO, List.of(STRONG), 6, fuelAfter, false, 3), SHACKLETON), vectors(r));
        MultiLegResponse.Leg load = r.routes().get(0).legs().get(0);
        assertTrue(load.path().isEmpty(), "the load takes no flight");
        assertEquals(1, load.arrivalTurn(), "and no Turn");
        assertEquals(6, load.dryMassAfter());
        assertEquals(fuelAfter, load.fuelStepsAfter());
    }

    @Test
    void aMassChangeOnTheStartAloneIsARouteOfNoFlight() {
        MultiLegResponse r = Pathfinder.traverseLegs(sub, flight(LEO, List.of(), 4, 12, false, 3, new Leg(LEO, null, -1)));
        assertEquals("at least one engine required", r.status(), "the request still names the craft's engines");
        r = Pathfinder.traverseLegs(sub, flight(LEO, List.of(MID), 4, 12, false, 3, new Leg(LEO, null, -1)));
        assertEquals("ok", r.status());
        assertEquals(1, r.routes().size());
        assertEquals(3, r.routes().get(0).dryMass());
        assertEquals(FuelStrip.fuelStepsAfterCargo(4, 12, 3), r.routes().get(0).fuelStepsRemaining());
    }

    // -------------------------------------------------------------------------
    // A flight against plain searches chained by hand
    // -------------------------------------------------------------------------

    /** Every chained route is matched or beaten, and every leg of an answer is a real flight of the plain search. */
    @Test
    void aFlightMatchesPlainSearchesChainedOverTheChitMove() {
        int checked = 0;
        for (int i = 0; i + 4 < stops.size(); i += 4) {
            for (int massChange : new int[] {0, 3, -1}) {
                String a = stops.get(i);
                String b = stops.get(i + 2);
                if (sub.nodeById(a).isSite() && massChange > 0) continue; // the light Sites stay reachable by the other cases
                int year = 1 + i % 12;
                MultiLegResponse r = Pathfinder.traverseLegs(sub,
                        flight(LEO, List.of(STRONG), 5, 21, false, year, leg(a, massChange), leg(b, 0)));
                assertEquals(r.routes().isEmpty() ? "no route through the given spaces" : "ok", r.status());

                for (String chained : chained(a, b, 5, 21, massChange, year)) {
                    assertTrue(vectors(r).stream().anyMatch(v -> atLeastAsGood(v, chained)),
                            a + " " + massChange + " " + b + " year " + year + ": " + chained + " not in " + vectors(r));
                    checked++;
                }
                for (MultiLegResponse.Route route : r.routes()) assertLegsAreFlights(route, year);
            }
        }
        assertTrue(checked > 20, "the cases find routes: " + checked);
    }

    /** The costs of plain searches a to b chained at a, with the turn and year shifted by hand. */
    private static Set<String> chained(String a, String b, int dry, int fuel, int massChange, int year) {
        Set<String> out = new TreeSet<>();
        int newDry = dry + massChange;
        for (PathNode first : arrivals(new TraverseRequest(LEO, List.of(STRONG), dry, fuel, false, year), a)) {
            int after = FuelStrip.fuelStepsAfterCargo(dry, first.fuelStepsRemaining(), newDry);
            int nextYear = (year - 1 + first.turns()) % 12 + 1;
            for (PathNode second : arrivals(new TraverseRequest(a, List.of(STRONG), newDry, after, false, nextYear), b)) {
                out.add(vector(second.fuelStepsRemaining(), first.turns() + second.turns(),
                        first.hazards() + second.hazards(), Math.max(first.worstRadRoll(), second.worstRadRoll())));
            }
        }
        return out;
    }

    private static boolean atLeastAsGood(String v, String than) {
        int[] x = parts(v);
        int[] y = parts(than);
        return x[0] >= y[0] && x[1] <= y[1] && x[2] <= y[2] && x[3] <= y[3];
    }

    private static int[] parts(String v) {
        String[] s = v.split("\\|");
        return new int[] {Integer.parseInt(s[0]), Integer.parseInt(s[1]), Integer.parseInt(s[2]), Integer.parseInt(s[3])};
    }

    private static void assertLegsAreFlights(MultiLegResponse.Route route, int year) {
        int hazardsBefore = 0;
        for (MultiLegResponse.Leg l : route.legs()) {
            if (l.path().isEmpty()) continue;
            int legYear = (year - 1 + l.startTurn() - 1) % 12 + 1;
            MultiLegResponse.Step end = l.path().get(l.path().size() - 1);
            String flown = vector(l.fuelStepsAtArrival(), l.arrivalTurn() - l.startTurn() + 1, end.hazards() - hazardsBefore, 0);
            Set<String> plain = plainVectors(new TraverseRequest(l.fromNodeId(), List.of(STRONG), l.dryMass(), l.fuelStepsAtStart(), false, legYear), l.toNodeId());
            assertTrue(plain.stream().anyMatch(p -> {
                int[] x = parts(p);
                int[] y = parts(flown);
                return x[0] >= y[0] && x[1] <= y[1] && x[2] <= y[2];
            }), "the leg " + l.fromNodeId() + " to " + l.toNodeId() + " " + flown + " is no flight of " + plain);
            assertEquals(l.toNodeId(), end.nodeId());
            hazardsBefore = end.hazards();
        }
    }

    // -------------------------------------------------------------------------
    // The mass and the fuel steps
    // -------------------------------------------------------------------------

    @Test
    void theNextLegFliesTheChangedCraft() {
        String a = stops.get(0);
        MultiLegResponse r = Pathfinder.traverseLegs(sub, flight(LEO, List.of(STRONG), 5, 21, false, 1, leg(a, 3), leg(LEO, -2)));
        assertEquals("ok", r.status(), "there and back");
        MultiLegResponse.Route route = r.routes().get(0);
        MultiLegResponse.Leg out = route.legs().get(0);
        MultiLegResponse.Leg back = route.legs().get(1);
        assertEquals(5, out.dryMass());
        assertEquals(8, out.dryMassAfter());
        assertEquals(FuelStrip.fuelStepsAfterCargo(5, out.fuelStepsAtArrival(), 8), out.fuelStepsAfter());
        assertEquals(8, back.dryMass());
        assertEquals(out.fuelStepsAfter(), back.fuelStepsAtStart());
        assertEquals(out.arrivalTurn() + 1, back.startTurn(), "free actions wait for the end of the movement (H1c)");
        assertEquals(6, back.dryMassAfter());
        assertEquals(FuelStrip.fuelStepsAfterCargo(8, back.fuelStepsAtArrival(), 6), route.fuelStepsRemaining());
        assertEquals(6, route.dryMass());
        assertEquals(FuelStrip.wetMassAt(6, route.fuelStepsRemaining()), route.wetMass());
        for (MultiLegResponse.Step step : back.path()) {
            assertEquals(FuelStrip.wetMassAt(8, step.fuelStepsRemaining()), step.wetMass(), "the Wet Mass of the changed craft");
        }
    }

    /** Net thrust reads the new Wet Mass: Cargo taken on the way drops the craft out of the class that lands on Luna in one Turn. */
    @Test
    void aHeavierCraftLosesTheThrustOfItsWeightClass() {
        EngineSpec gated = new EngineSpec(9, 1, 2, false, 0, 0, 0, false, false);
        // Dry 3 and 5 fuel steps sit on step 20, the top of the Probe class (see PathfinderTest).
        assertEquals(1, earliest(gated, 3, 5, 0, SHACKLETON), "the plain Probe, loaded at the start with nothing");
        int light = earliest(gated, 2, 5, 1, SHACKLETON);
        int heavy = earliest(gated, 2, 5, 6, SHACKLETON);
        assertTrue(light < heavy, "the Cargo costs Turns: " + light + " against " + heavy);
    }

    private static int earliest(EngineSpec e, int dry, int fuel, int massChange, String to) {
        MultiLegResponse r = Pathfinder.traverseLegs(sub, flight(LEO, List.of(e), dry, fuel, false, 5, leg(LEO, massChange), leg(to, 0)));
        return r.routes().isEmpty() ? Integer.MAX_VALUE : r.routes().get(0).turns();
    }

    @Test
    void noRoomForTheCargoWithoutAJettison() {
        String a = stops.get(0);
        // A full strip: after a short flight 8 more would pass Wet Mass 32 (F3a).
        MultiLegRequest noDump = flight(LEO, List.of(STRONG), 10, 23, false, 1, leg(a, 8));
        MultiLegRequest dump = flight(LEO, List.of(STRONG), 10, 23, true, 1, leg(a, 8));
        int wet = FuelStrip.wetMassAt(10, 23);
        assertTrue(wet + 8 > FuelStrip.MAX_WET_MASS, "the fixture: wet " + wet);

        MultiLegResponse dumped = Pathfinder.traverseLegs(sub, dump);
        assertEquals("ok", dumped.status());
        boolean found = false;
        for (MultiLegResponse.Route route : dumped.routes()) {
            MultiLegResponse.Leg l = route.legs().get(0);
            assertTrue(FuelStrip.wetMassAt(l.dryMassAfter(), l.fuelStepsAfter()) <= FuelStrip.MAX_WET_MASS);
            found |= l.jettisonedForRoom() > 0;
            if (l.jettisonedForRoom() > 0) {
                assertEquals(-1, FuelStrip.fuelStepsAfterCargo(10, l.fuelStepsAtArrival() - l.jettisonedForRoom() + 1, 18),
                        "the least that makes room");
            }
        }
        assertTrue(found, "a route dumps Fuel for the Cargo");

        for (MultiLegResponse.Route route : Pathfinder.traverseLegs(sub, noDump).routes()) {
            MultiLegResponse.Leg l = route.legs().get(0);
            assertEquals(0, l.jettisonedForRoom(), "a route without the jettison has burned down to the room");
            assertTrue(FuelStrip.fuelStepsAfterCargo(10, l.fuelStepsAtArrival(), 18) >= 0);
        }
    }

    @Test
    void theChitMoveOfTheRules() {
        // F2b's example: Dry 4 and Wet 4-1/3, Cargo of 2 dropped: Dry 2 and Wet 2-1/6, one step past the label.
        assertEquals(1, FuelStrip.fuelStepsAfterCargo(4, 1, 2));
        // Wet Mass does not pass 32, with or without a remainder on the way.
        assertEquals(-1, FuelStrip.fuelStepsAfterCargo(23, FuelStrip.stepsBetween(23, 32), 24));
        assertEquals(0, FuelStrip.fuelStepsAfterCargo(3, 0, 8), "an empty tank stays empty");
        // A shift into a narrow interval keeps what fits: Dry 1, Wet 5 steps past 2; up one mass, to 3 and its
        // last step of 4: step 15 + 3 from Dry 2 at step 9.
        assertEquals(9, FuelStrip.fuelStepsAfterCargo(1, 9 + 5, 2));
        // No move, no change, all over the strip.
        for (int dry = 1; dry <= 23; dry++) {
            for (int fuel = 0; fuel <= FuelStrip.stepsBetween(dry, 32); fuel++) {
                assertEquals(fuel, FuelStrip.fuelStepsAfterCargo(dry, fuel, dry), dry + "/" + fuel);
            }
        }
    }

    /** The search prunes on this: more fuel before a chit move is never less after it. */
    @Test
    void theChitMoveKeepsTheOrderOfFuelLevels() {
        for (int dry = 1; dry <= 23; dry++) {
            for (int newDry = 1; newDry <= FuelStrip.MAX_WET_MASS; newDry++) {
                int before = -1;
                for (int fuel = 0; fuel <= FuelStrip.stepsBetween(dry, FuelStrip.MAX_WET_MASS); fuel++) {
                    int after = FuelStrip.fuelStepsAfterCargo(dry, fuel, newDry);
                    if (after < 0) break;
                    assertTrue(after >= before, dry + "/" + fuel + " to " + newDry);
                    before = after;
                }
            }
        }
    }

    /** A strong engine floods the whole map: the plain search stops at its cap, a flight to known Spaces does not. */
    @Test
    void aKnownDestinationKeepsAHeavySearchUnderTheCap() {
        SolarMap full = MapLoader.loadDefault();
        MultiLegResponse r = Pathfinder.traverseLegs(full, flight(LEO, List.of(STRONG), 6, 20, false, 5, leg(SHACKLETON, 2), leg(LEO, 0)));
        assertEquals("ok", r.status());
        assertFalse(r.truncated(), "the search finished");
    }

    // -------------------------------------------------------------------------
    // Engines per leg
    // -------------------------------------------------------------------------

    @Test
    void eachLegFliesOnItsOwnEngines() {
        EngineSpec weak = new EngineSpec(1, 1, false, 0);
        String a = stops.get(0);
        List<EngineSpec> both = List.of(weak, STRONG);
        MultiLegResponse strongOnly = Pathfinder.traverseLegs(sub, flight(LEO, both, 4, 20, false, 1,
                new Leg(a, List.of(1), 0), new Leg(SHACKLETON, List.of(1), 0)));
        assertFalse(strongOnly.routes().isEmpty());
        for (MultiLegResponse.Route route : strongOnly.routes()) {
            for (MultiLegResponse.Leg l : route.legs()) {
                for (MultiLegResponse.Step s : l.path()) assertEquals(1, s.engineIndex());
            }
        }
        MultiLegResponse weakLast = Pathfinder.traverseLegs(sub, flight(LEO, both, 4, 20, false, 1,
                new Leg(a, List.of(1), 0), new Leg(SHACKLETON, List.of(0), 0)));
        assertTrue(weakLast.routes().isEmpty(), "the weak engine lands nowhere near Luna: " + vectors(weakLast));
        assertEquals("no route through the given spaces", weakLast.status());
    }

    /** Lagrange 97 is a hazard Space, so a sail stopping there has burned up (H6b): the card is gone for the rest of the flight. */
    @Test
    void aSailLostOnOneLegStaysLostOnTheNext() {
        String hazard = "97";
        assertTrue(sub.nodeById(hazard).hazard(), "the fixture");
        EngineSpec sail = new EngineSpec(13, 2, 1, false, 0, 0, 0, false, true);
        EngineSpec sameWithoutTheBurnUp = new EngineSpec(13, 2, 1, false, 0, 0, 0, false, false);

        assertFalse(Pathfinder.traverseLegs(sub, flight(LEO, List.of(sameWithoutTheBurnUp), 4, 20, false, 5,
                leg(hazard, 0), leg(LEO, 0))).routes().isEmpty(), "the flight itself exists");
        assertFalse(Pathfinder.traverseLegs(sub, flight(LEO, List.of(sail), 4, 20, false, 5,
                leg(hazard, 0))).routes().isEmpty(), "the sail gets there");
        assertTrue(Pathfinder.traverseLegs(sub, flight(LEO, List.of(sail), 4, 20, false, 5,
                leg(hazard, 0), leg(LEO, 0))).routes().isEmpty(), "and does not leave");

        // A second engine flies the next leg, though the leg offers both.
        MultiLegResponse backup = Pathfinder.traverseLegs(sub, flight(LEO, List.of(sail, sameWithoutTheBurnUp), 4, 20, false, 5,
                new Leg(hazard, List.of(0), 0), new Leg(LEO, List.of(0, 1), 0)));
        assertFalse(backup.routes().isEmpty());
        for (MultiLegResponse.Route route : backup.routes()) {
            for (MultiLegResponse.Step step : route.legs().get(1).path()) assertEquals(1, step.engineIndex(), "the sail is gone");
        }
    }

    /** The engines [13/2, 5/1] of the case that ran into the iteration cap: the weak one cannot leave Luna, so the second leg never starts. */
    @Test
    void aLegNoEngineCanStartIsAnsweredWithoutASearch() {
        String a = stops.get(0);
        MultiLegResponse r = Pathfinder.traverseLegs(MapLoader.loadDefault(), flight(LEO, List.of(STRONG, new EngineSpec(5, 1, false, 0)), 6, 20, false, 5,
                new Leg(SHACKLETON, List.of(0, 1), 2), new Leg(a, List.of(1), 0)));
        assertTrue(r.routes().isEmpty());
        assertTrue(r.status().contains("leg 2: no engine of the leg can lift off " + SHACKLETON), r.status());
        assertFalse(r.truncated());
    }

    /** The check refuses only what the plain search cannot fly either, at every thrust around the gate. */
    @Test
    void theLiftoffCheckAgreesWithThePlainSearch() {
        int refused = 0;
        for (int base = 1; base <= 14; base++) {
            for (int fuel : new int[] {0, 8}) {
                for (EngineSpec e : List.of(new EngineSpec(base, 1, false, 0), new EngineSpec(base, 1, 1, false, 0, 1, 2, false, false))) {
                    TraverseResponse plain = Pathfinder.traverse(sub, new TraverseRequest(SHACKLETON, List.of(e), 8, fuel, false, 5));
                    boolean leaves = plain.endpoints().keySet().stream().anyMatch(id -> !id.equals(SHACKLETON));
                    MultiLegResponse r = Pathfinder.traverseLegs(sub, flight(SHACKLETON, List.of(e), 8, fuel, false, 5, leg(LEO, 0)));
                    boolean stuck = r.status().contains("lift off");
                    if (stuck) {
                        refused++;
                        assertFalse(leaves, "base " + base + ", fuel " + fuel + " leaves Luna in the plain search");
                    }
                }
            }
        }
        assertTrue(refused > 0, "the weak engines are refused");
    }

    // -------------------------------------------------------------------------
    // Validation and the endpoint
    // -------------------------------------------------------------------------

    @Test
    void badRequestsAreRefused() {
        List<EngineSpec> e = List.of(MID);
        String a = stops.get(0);
        assertStatus("empty request", null);
        assertStatus("unknown node", flight("nope", e, 4, 12, false, 1, leg(a, 0)));
        assertStatus("at least one engine", flight(LEO, List.of(), 4, 12, false, 1, leg(a, 0)));
        assertStatus("at least one leg", flight(LEO, e, 4, 12, false, 1));
        assertStatus("startingYear", flight(LEO, e, 4, 12, false, 13, leg(a, 0)));
        assertStatus("unknown node", flight(LEO, e, 4, 12, false, 1, leg("nope", 0)));
        assertStatus("at least one engine", flight(LEO, e, 4, 12, false, 1, new Leg(a, null, 0)));
        assertStatus("no engine 5", flight(LEO, e, 4, 12, false, 1, new Leg(a, List.of(5), 0)));
        assertStatus("the same space", flight(LEO, e, 4, 12, false, 1, leg(a, 1), leg(a, 1)));
        assertStatus("cannot move", flight(LEO, e, 20, 1, false, 1, leg(a, 5), leg(LEO, 0)));
        assertStatus("past the end", flight(LEO, e, 20, 1, false, 1, leg(a, 13)));
    }

    private static void assertStatus(String part, MultiLegRequest request) {
        MultiLegResponse r = Pathfinder.traverseLegs(sub, request);
        assertTrue(r.status().contains(part), part + ": " + r.status());
        assertTrue(r.routes().isEmpty());
    }

    @Test
    void theEndpointAnswersInJson() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/traverse-legs", new MultiLegHandler(sub));
        server.start();
        try {
            URI uri = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/api/traverse-legs");
            Gson gson = new Gson();
            MultiLegRequest request = flight(LEO, List.of(STRONG), 5, 21, false, 1, leg(stops.get(0), 2), leg(SHACKLETON, 0));

            HttpResponse<String> ok = post(uri, gson.toJson(request));
            assertEquals(200, ok.statusCode(), ok.body());
            assertEquals(vectors(Pathfinder.traverseLegs(sub, request)), vectors(gson.fromJson(ok.body(), MultiLegResponse.class)));

            assertEquals(400, post(uri, gson.toJson(flight("nope", List.of(STRONG), 5, 21, false, 1, leg(LEO, 0)))).statusCode());
            assertEquals(400, post(uri, "{not json").statusCode());
            List<EngineSpec> five = List.of(MID, MID, MID, MID, MID);
            assertTrue(post(uri, gson.toJson(flight(LEO, five, 5, 21, false, 1, leg(LEO, 0)))).body().contains("engines allowed"));
            List<Leg> many = new ArrayList<>();
            for (int i = 0; i < 9; i++) many.add(leg(i % 2 == 0 ? stops.get(0) : LEO, 0));
            assertTrue(post(uri, gson.toJson(new MultiLegRequest(LEO, List.of(MID), 5, 21, false, 1, many))).body().contains("legs allowed"));

            HttpClient client = HttpClient.newHttpClient();
            assertEquals(405, client.send(HttpRequest.newBuilder(uri).GET().build(), HttpResponse.BodyHandlers.ofString()).statusCode());
        } finally {
            server.stop(0);
        }
    }

    private static HttpResponse<String> post(URI uri, String body) throws Exception {
        return HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(uri).POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
    }
}
