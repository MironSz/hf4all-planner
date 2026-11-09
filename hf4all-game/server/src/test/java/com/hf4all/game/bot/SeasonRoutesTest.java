package com.hf4all.game.bot;

import com.hf4all.game.TestSupport;
import com.hf4all.planner.api.TraverseResponse;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * sim-vs-real 02: a route is searched for the Sunspot space of its departure, not the first of its season. Seed 23 P1 Y38 (cycle position 1,
 * the last blue year): searched as the season's first year, a 3-Turn route over the Venus flyby (H8c: blue only) read blue on every Turn; the
 * kit left the Bank with fuel 0, the season turned yellow at Y39 and the Rocket stood in Radiation Belt #38 with no fuel.
 */
class SeasonRoutesTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    /** Records the cycle position of every search it is asked. */
    private static final class Recording implements RoutePlanner {
        final List<Integer> asked = new ArrayList<>();

        @Override public Routes routes(Query q) {
            asked.add(q.cyclePos());
            return new Routes(q, new TraverseResponse(q.startNode(), null, Map.of(), "ok"));
        }

        @Override public Routes routesTo(Query q, String target) { return routes(q); }
    }

    @Test
    void everySunspotSpaceOfASeasonIsSearchedForItself() {
        for (boolean bands : new boolean[] {false, true}) for (boolean targets : new boolean[] {false, true}) {
            BotParams params = BotParams.defaults();
            params.planner.routeFuelBands = bands;
            params.planner.routeTargets = targets;
            Recording rec = new Recording();
            GoalContext ctx = new GoalContext(null, params, null, rec, null, null);
            // Positions 10, 11, 0, 1 are the four blue years (planner years 1-4); 13 is position 1 again.
            for (int pos : new int[] {10, 11, 0, 1, 13}) {
                RoutePlanner.Query q = new RoutePlanner.Query("482", List.of(), 5, 3, pos);
                if (targets) ctx.routesTo(q, "38"); else ctx.routes(q);
            }
            assertEquals(List.of(10, 11, 0, 1), rec.asked, "bands " + bands + " targets " + targets + ": one search per Sunspot space, each for its own");
        }
    }
}
