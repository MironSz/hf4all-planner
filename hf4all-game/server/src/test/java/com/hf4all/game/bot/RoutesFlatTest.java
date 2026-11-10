package com.hf4all.game.bot;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.goals.Goals;
import com.hf4all.game.bot.goals.RocketKit;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import com.hf4all.planner.api.PathNode;
import com.hf4all.planner.api.TraverseRequest;
import com.hf4all.planner.api.TraverseResponse;
import com.hf4all.planner.pathfinder.Pathfinder;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * memory-01 (change 175): {@link Routes} keeps the planner's tree flattened into arrays. Its answers are those of the tree itself, read the way
 * the old {@code Routes} read it (nodes indexed by id in a map, parents in another): the same endpoints in the same order, the same routes in
 * the same order with the same legs, the same cut answers by fuel, the same season gates.
 */
class RoutesFlatTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    /** The old reading of a tree: every Pareto route to {@code node}, root to end. */
    private static List<RoutePlan> reference(RoutePlanner.Query q, TraverseResponse res, String node, int maxFuel) {
        Map<Integer, PathNode> byId = new HashMap<>();
        Map<Integer, Integer> parent = new HashMap<>();
        index(res.tree(), null, byId, parent);
        List<RoutePlan> out = new ArrayList<>();
        List<Integer> ids = res.endpoints() == null ? null : res.endpoints().get(node);
        if (ids == null) return out;
        for (int id : ids) {
            List<PathNode> path = new ArrayList<>();
            for (Integer x = id; x != null; x = parent.get(x)) path.add(0, byId.get(x));
            if (path.size() <= 1) continue;
            RoutePlan r = RoutePlan.of(path, q.engines());
            if (r.fuelSpent <= maxFuel) out.add(maxFuel == Integer.MAX_VALUE ? r : r.withLessFuel(q.fuelSteps() - maxFuel));
        }
        return out;
    }

    private static void index(PathNode n, Integer parentId, Map<Integer, PathNode> byId, Map<Integer, Integer> parent) {
        byId.put(n.id(), n);
        if (parentId != null) parent.put(n.id(), parentId);
        for (PathNode c : n.children()) index(c, n.id(), byId, parent);
    }

    private static String text(RoutePlan r) { return r + " " + r.legs; }

    private static RoutePlanner.Query query(String at, int tanks, int cyclePos) {
        BotParams params = BotParams.defaults();
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        GameState g = FeaturesTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        Stack r = Stack.at(at);
        r.cards.add(crew);
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        for (int i = 0; i < tanks; i++) FuelTrack.addFuel(r.fuel, 1, "water");
        RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", planner.context());
        return new RoutePlanner.Query(at, ship.engines().stream().map(Engines.Handle::spec).toList(), ship.dry(), FuelTrack.fuelSteps(r.fuel), cyclePos);
    }

    @Test
    void theFlatTreeAnswersAsTheTree() {
        int checked = 0;
        for (String at : List.of("482", "96")) for (int tanks : new int[] {2, 6}) for (int pos : new int[] {0, 5}) {
            RoutePlanner.Query q = query(at, tanks, pos);
            TraverseResponse res = Pathfinder.traverse(GameData.get().map.solar(),
                    new TraverseRequest(q.startNode(), q.engines(), q.dryMass(), q.fuelSteps(), true, InProcessRoutePlanner.plannerYear(q.cyclePos())));
            Routes flat = new Routes(q, res);
            String where = at + " tanks " + tanks + " pos " + pos;
            assertEquals(List.copyOf(res.endpoints().keySet()), List.copyOf(flat.reachable()), where + ": the endpoints in the planner's order");
            Map<Integer, PathNode> byId = new HashMap<>();
            index(res.tree(), null, byId, new HashMap<>());
            assertEquals(Math.max(1, byId.size()), flat.size(), where);
            for (int fuel : new int[] {Integer.MAX_VALUE, q.fuelSteps() - 1, q.fuelSteps() / 2}) {
                if (fuel < 0) continue;
                Routes view = fuel == Integer.MAX_VALUE ? flat : flat.withFuel(fuel);
                int bound = fuel == Integer.MAX_VALUE || fuel >= q.fuelSteps() ? Integer.MAX_VALUE : fuel;
                for (String end : res.endpoints().keySet()) {
                    List<String> want = reference(q, res, end, bound).stream().map(RoutesFlatTest::text).toList();
                    assertEquals(want, view.all(end).stream().map(RoutesFlatTest::text).toList(), where + " fuel " + fuel + " to " + end);
                    assertEquals(!want.isEmpty() || bound == Integer.MAX_VALUE, view.reaches(end), where + " fuel " + fuel + " reaches " + end);
                    checked += want.size();
                }
            }
            for (int p = 0; p < 12; p++) {
                boolean shut = false;
                if (p != q.cyclePos())
                    for (PathNode n : byId.values())
                        if (GoalContext.gateShut(n.nodeId(), p + n.turns() - 1) && !GoalContext.gateShut(n.nodeId(), q.cyclePos() + n.turns() - 1)) { shut = true; break; }
                assertEquals(shut, flat.shutAt(p), where + ": gates at " + p);
            }
        }
        assertTrue(checked > 100, "routes compared: " + checked);
    }
}
