package com.hf4all.game.bot;

import com.hf4all.game.TestSupport;
import com.hf4all.planner.api.PathNode;
import com.hf4all.planner.api.TraverseResponse;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * sim-vs-real 03: the route caches are bounded by the nodes they hold, not only by their entries. Seed 87247 (g18) died of OutOfMemoryError at
 * Y63 with -Xmx3g once every Sunspot space was searched for itself (sim-vs-real 02) and the 3000 entries of heavy searches filled up.
 */
class RouteCacheBudgetTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    /** Answers every search with a chain of {@code nodes} nodes; counts the searches. */
    private static final class Sized implements RoutePlanner {
        final int nodes;
        int searches;

        Sized(int nodes) { this.nodes = nodes; }

        @Override public Routes routes(Query q) {
            searches++;
            PathNode root = node(0, q.startNode());
            PathNode at = root;
            for (int i = 1; i < nodes; i++) {
                PathNode next = node(i, "n" + i);
                at.addChild(next);
                at = next;
            }
            return new Routes(q, new TraverseResponse(q.startNode(), root, Map.of(), "ok"));
        }

        private static PathNode node(int id, String at) { return new PathNode(id, at, 0, 0, 0, 1, 0, 1, 0, 0, 0, 1, 0, 0, -1); }
    }

    @Test
    void theCachesHoldNoMoreNodesThanTheBudget() {
        for (boolean targets : new boolean[] {false, true}) {
            BotParams params = BotParams.defaults();
            params.planner.routeTargets = targets;
            params.planner.routeCacheNodes = 1000;
            Sized planner = new Sized(300);
            GoalContext ctx = new GoalContext(null, params, null, planner, null, null);
            for (int i = 0; i < 20; i++) {
                RoutePlanner.Query q = new RoutePlanner.Query("s" + i, List.of(), 5, 3, i % 12);
                if (targets && i % 2 == 0) ctx.routesTo(q, "t"); else ctx.routes(q);
                assertTrue(ctx.cachedNodes() <= 1000, "targets " + targets + ", search " + i + ": " + ctx.cachedNodes() + " nodes held");
            }
            assertEquals(20, planner.searches);
            assertTrue(ctx.cachedNodes() >= 600, "the newest entries stay: " + ctx.cachedNodes());
            ctx.routes(new RoutePlanner.Query("s19", List.of(), 5, 3, 19 % 12));
            assertEquals(20, planner.searches, "the newest entry is still a hit");
        }
    }

    @Test
    void anEntryLargerThanTheBudgetIsStillKeptUntilTheNext() {
        BotParams params = BotParams.defaults();
        params.planner.routeCacheNodes = 100;
        Sized planner = new Sized(300);
        GoalContext ctx = new GoalContext(null, params, null, planner, null, null);
        RoutePlanner.Query q = new RoutePlanner.Query("s", List.of(), 5, 3, 0);
        ctx.routes(q);
        ctx.routes(q);
        assertEquals(1, planner.searches, "asked again in the same plan: no new search");
        ctx.routes(new RoutePlanner.Query("u", List.of(), 5, 3, 0));
        assertEquals(300, ctx.cachedNodes(), "only the newest is held");
    }
}
