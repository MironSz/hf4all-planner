package com.hf4all.game.bot;

import com.hf4all.game.TestSupport;
import com.hf4all.planner.api.PathNode;
import com.hf4all.planner.api.TraverseResponse;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * sim-vs-real 03: a route is searched for the first year of its season (one search a season, as before sim-vs-real 02); an answer that went
 * through a season gate shut in the query's own years is searched again for the query's own Sunspot space. Seed 23 g09 P1 Y38 (cycle position
 * 1, the last blue year): a 3-Turn kit route over the Venus flyby (H8c: blue only) in its second Turn, searched as the season's first year, sent
 * the kit out on fuel 0; at Y39 the season was yellow and the Rocket stood in Radiation Belt #38 with no fuel.
 */
class SeasonRoutesTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    /**
     * Records the cycle position of every search. Its answer, as the planner's: when Turn 2 is blue, GEO #96 -> #7 (Turn 1) -> the Venus flyby
     * #33 -> #76 (Turn 2); otherwise #96 -> #7 (Turn 1), on to #76 in Turn 3.
     */
    private static final class Recording implements RoutePlanner {
        final List<Integer> asked = new ArrayList<>();

        @Override public Routes routes(Query q) {
            asked.add(q.cyclePos());
            boolean blue = "blue".equals(com.hf4all.game.data.GameData.get().rules.seasonAt((q.cyclePos() + 1) % 12));
            PathNode root = node(0, "96", 1);
            PathNode a = node(1, "7", 1);
            PathNode b = node(2, "7", 2);
            root.addChild(a);
            a.addChild(b);
            int end;
            if (blue) {
                PathNode c = node(3, "33", 2);
                PathNode d = node(4, "76", 2);
                b.addChild(c);
                c.addChild(d);
                end = 4;
            } else {
                PathNode c = node(3, "7", 3);
                PathNode d = node(4, "76", 3);
                b.addChild(c);
                c.addChild(d);
                end = 4;
            }
            // Change 222: #7 itself ends a route (Turn 1, no gate), and three more Spaces end routes past the flyby's place.
            Map<String, List<Integer>> ends = new java.util.LinkedHashMap<>();
            ends.put("76", List.of(end));
            ends.put("7", List.of(1));
            PathNode via = blue ? b.children().get(0) : b.children().get(0);
            int id = 5;
            for (String more : List.of("77", "78", "79")) {
                PathNode e = node(id, more, blue ? 2 : 3);
                via.addChild(e);
                ends.put(more, List.of(id++));
            }
            return new Routes(q, new TraverseResponse(q.startNode(), root, ends, "ok"));
        }

        private static PathNode node(int id, String at, int turn) { return new PathNode(id, at, 3, 0, 3, 1, 0, 1, 0, 0, 0, turn, 0, 0, id == 0 ? -1 : 0); }
    }

    @Test
    void oneSearchASeasonAndAnotherWhereItsGateShuts() {
        for (boolean bands : new boolean[] {false, true}) for (boolean targets : new boolean[] {false, true}) {
            BotParams params = BotParams.defaults();
            params.planner.routeFuelBands = bands;
            params.planner.routeTargets = targets;
            Recording rec = new Recording();
            GoalContext ctx = new GoalContext(null, params, null, rec, null, null);
            String label = "bands " + bands + " targets " + targets;
            // Positions 10, 11, 0, 1 are the four blue years (planner years 1-4), 2 the first yellow one; 13 is position 1 again.
            for (int pos : new int[] {10, 11, 0}) {
                RoutePlan r = routes(ctx, targets, pos).best("76");
                assertTrue(r != null && r.turns == 2, label + ": leaving at " + pos + " the flyby comes in blue: " + r);
            }
            assertEquals(List.of(10), rec.asked, label + ": the season's search answers its first three years");
            for (int pos : new int[] {1, 13}) {
                RoutePlan r = routes(ctx, targets, pos).best("76");
                assertTrue(r != null && r.turns == 3 && r.legs.stream().noneMatch(l -> l.steps().contains("33")),
                        label + ": leaving at " + pos + " (the last blue year) the flyby would come in yellow: " + r);
            }
            assertEquals(List.of(10, 1), rec.asked, label + ": the last blue year searched for itself, once");
        }
    }

    /**
     * Change 222 (sim-vs-real-06): the answer of a later year of the season is searched again only when a caller reads an endpoint the shut
     * gate touches - one whole search for the real year, which then answers everything; an endpoint the gate does not touch needs none.
     */
    @Test
    void aLaterYearSearchesAgainOnlyWhenAnEndpointTheShutGateTouchesIsRead() {
        BotParams params = BotParams.defaults();
        assertTrue(params.planner.lazyDepartures);
        Recording rec = new Recording();
        GoalContext ctx = new GoalContext(null, params, null, rec, null, null);
        RoutePlanner.Query q = new RoutePlanner.Query("96", List.of(), 5, 3, 1); // the last blue year: the flyby comes in yellow
        Routes r = ctx.routes(q);
        assertEquals(List.of(10), rec.asked, "the season's search only");
        assertTrue(r.reaches("7") && r.best("7") != null && r.best("7").turns == 1, "#7 is reached before the flyby");
        assertEquals(List.of(10), rec.asked, "no search for an endpoint the gate does not touch");
        RoutePlan to76 = r.best("76");
        assertTrue(to76 != null && to76.turns == 3 && to76.legs.stream().noneMatch(l -> l.steps().contains("33")), "#76 read for its real year: " + to76);
        assertEquals(List.of(10, 1), rec.asked, "one whole search for the real year");
        r.best("77");
        r.best("79");
        r.best("7");
        r.reachable();
        assertEquals(2, rec.asked.size(), "then everything from it");
        ctx.routes(q).best("78");
        assertEquals(2, rec.asked.size(), "a later call: the cached search for the real year");

        BotParams whole = BotParams.defaults();
        whole.planner.lazyDepartures = false;
        Recording rec2 = new Recording();
        new GoalContext(null, whole, null, rec2, null, null).routes(q).best("7");
        assertEquals(List.of(10, 1), rec2.asked, "lazyDepartures off: the whole query at once (sim-vs-real-03)");
    }

    private static Routes routes(GoalContext ctx, boolean targets, int pos) {
        RoutePlanner.Query q = new RoutePlanner.Query("96", List.of(), 5, 3, pos);
        return targets ? ctx.routesTo(q, "76") : ctx.routes(q);
    }

    @Test
    void theVenusFlybyIsShutOutOfBlue() {
        assertFalse(GoalContext.gateShut("33", 1), "position 1: blue");
        assertTrue(GoalContext.gateShut("33", 2), "position 2: yellow");
        assertTrue(GoalContext.gateShut("33", 9), "position 9: red");
        assertFalse(GoalContext.gateShut("33", 10), "position 10: blue");
        assertFalse(GoalContext.gateShut("7", 2), "a Lagrange point has no gate");
        Routes r = new Recording().routes(new RoutePlanner.Query("96", List.of(), 5, 3, 10));
        assertFalse(r.shutAt(10) || r.shutAt(11) || r.shutAt(0), "Turn 2 in blue");
        assertTrue(r.shutAt(1) && r.shutAt(13), "Turn 2 in yellow");
    }
}
