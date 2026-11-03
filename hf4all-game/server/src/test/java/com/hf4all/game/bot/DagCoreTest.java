package com.hf4all.game.bot;

import com.hf4all.game.TestSupport;
import com.hf4all.game.model.GameState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The core of the goal DAG (BOT-KONCEPCJA-3, section 2): instances from boosts, the merge and the cap, satisfies, cycles, the log. */
class DagCoreTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    /** A goal with a fixed own importance and fixed boosts. */
    static final class Stub implements Goal {
        final String name;
        final Map<String, String> params;
        final int layer;
        double own;
        final Set<String> to;
        final List<Boost> boosts = new ArrayList<>();
        Predicate<Map<String, String>> satisfied = p -> false;

        Stub(String name, Map<String, String> params, int layer, double own, String... to) {
            this.name = name;
            this.params = params;
            this.layer = layer;
            this.own = own;
            this.to = Set.of(to);
        }

        Stub(String name, int layer, double own, String... to) { this(name, Map.of(), layer, own, to); }

        /** Add a weighted boost of {@code to[params]}. */
        Stub boost(String target, Map<String, String> p, Boost.Strength s) {
            boosts.add(Boost.of(GoalId.of(this), target, p, s, "test"));
            return this;
        }

        @Override public String id() { return GoalId.of(name, params).toString(); }
        @Override public String name() { return name; }
        @Override public Map<String, String> params() { return params; }
        @Override public int layer() { return layer; }
        @Override public Set<String> boostsTo() { return to; }
        @Override public boolean active(GameState g, int me) { return true; }
        @Override public double importance(GameState g, int me) { return own; }
        @Override public double distance(GameState g, int me) { return 0; }
        @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) { return List.of(); }
        @Override public List<Boost> boosts(GameState g, int me, GoalContext ctx) { return boosts; }
        @Override public boolean satisfies(GameState g, int me, Map<String, String> p) { return satisfied.test(p); }
    }

    /** The factory of the leaf {@code leaf[params]}: own importance 0, satisfied by {@code done=yes}. */
    static GoalFactory leaves() {
        return new GoalFactory() {
            @Override public String name() { return "leaf"; }
            @Override public int layer() { return Goal.LEAF; }
            @Override public Goal create(Map<String, String> params) {
                Stub s = new Stub("leaf", params, Goal.LEAF, 0);
                s.satisfied = p -> "yes".equals(p.get("done"));
                return s;
            }
        };
    }

    static BotParams params() {
        BotParams p = BotParams.defaults();
        p.planner.continuationBonus = 0;
        p.dag.boostCap = 100;
        p.dag.strength.low = 0.3;
        p.dag.strength.mid = 0.6;
        p.dag.strength.high = 1.0;
        p.dag.instanceTtlTurns = 3;
        return p;
    }

    /** The importance of {@code id} before the division to a unit sum (the propagation's own arithmetic). */
    static double raw(Importances imps, String id) { return imps.values().get(id) * imps.unitSum(); }

    static GoalPlanner planner(BotParams p) {
        GoalPlanner planner = new GoalPlanner(p, null, null, null);
        planner.registry().register(leaves());
        return planner;
    }

    @Test
    void aBoostCreatesAParameterizedInstanceThatExpires() {
        GameState g = FeaturesTest.game();
        GoalPlanner planner = planner(params());
        Stub big = new Stub("big", Goal.STRATEGIC, 2, "leaf").boost("leaf", Map.of("deck", "reactor"), Boost.Strength.HIGH);
        List<Goal> goals = List.of(big);
        planner.begin(goals);
        GoalRegistry reg = planner.registry();
        reg.startTurn("Y1");
        Importances imps = planner.propagate(g, 0, goals, null);
        assertEquals(2.0, raw(imps, "leaf[deck=reactor]"), 1e-9, "HIGH x importance(big): " + imps.values());
        assertEquals(1.0, imps.values().values().stream().mapToDouble(Double::doubleValue).sum(), 1e-9, "the importances of a decision sum to 1");
        assertEquals(List.of("big", "leaf[deck=reactor]"), imps.goals().stream().map(Goal::id).toList(), "the instance takes part after the list's goals");
        assertEquals(1, reg.instances().size());
        Goal leaf = reg.instances().get(0);
        assertEquals(Map.of("deck", "reactor"), leaf.params());
        planner.propagate(g, 0, goals, null);
        assertEquals(1, reg.instances().size());
        assertTrue(reg.instances().get(0) == leaf, "the same instance is found again");

        big.boosts.clear();
        for (String t : List.of("Y2", "Y2", "Y3", "Y4")) {
            reg.startTurn(t);
            assertEquals(1, reg.instances().size(), "kept for " + params().dag.instanceTtlTurns + " Turns without a boost (" + t + ")");
            assertFalse(planner.propagate(g, 0, goals, null).values().containsKey(leaf.id()), "a live instance without a boost takes no part");
        }
        reg.startTurn("Y5");
        assertTrue(reg.instances().isEmpty(), "dropped after more than 3 Turns without a boost");
    }

    @Test
    void aBoostWithParametersOfAListedGoalGoesToItsOwnInstance() {
        GameState g = FeaturesTest.game();
        GoalPlanner planner = planner(params());
        Stub big = new Stub("big", Goal.STRATEGIC, 2, "leaf")
                .boost("leaf", Map.of(), Boost.Strength.HIGH)
                .boost("leaf", Map.of("net", "9"), Boost.Strength.MID);
        Stub standing = new Stub("leaf", Goal.LEAF, 0.5);
        List<Goal> goals = List.of(big, standing);
        planner.begin(goals);
        Importances imps = planner.propagate(g, 0, goals, null);
        assertEquals(0.5 + 2.0, raw(imps, "leaf"), 1e-9, "no parameters: the listed goal: " + imps.values());
        assertEquals(1.2, raw(imps, "leaf[net=9]"), 1e-9, "parameters: an instance of their own: " + imps.values());
    }

    @Test
    void boostsMergeByMaxPerSourceSumAcrossSourcesAndSaturate() {
        GameState g = FeaturesTest.game();
        BotParams p = params();
        GoalPlanner planner = planner(p);
        Map<String, String> x = Map.of("deck", "reactor");
        Stub big = new Stub("big", Goal.STRATEGIC, 2, "leaf", "mid")
                .boost("leaf", x, Boost.Strength.HIGH)
                .boost("leaf", x, Boost.Strength.LOW); // the same source and parameters: the max (2), not 2.6
        Stub mid = new Stub("mid", Goal.CAPABILITY, 1, "leaf").boost("leaf", x, Boost.Strength.MID);
        List<Goal> goals = List.of(big, mid);
        planner.begin(goals);
        Importances imps = planner.propagate(g, 0, goals, null);
        assertEquals(2.0 + 0.6, raw(imps, "leaf[deck=reactor]"), 1e-9, "max of big's two boosts + mid's: " + imps.entries());
        assertEquals(2.0, imps.entry("leaf[deck=reactor]").bySource().get("big") * imps.unitSum(), 1e-9);
        assertEquals(0.6, imps.entry("leaf[deck=reactor]").bySource().get("mid") * imps.unitSum(), 1e-9);

        // A boosted source passes its whole importance on: big -> mid (MID) -> leaf.
        big.boost("mid", Map.of(), Boost.Strength.MID);
        imps = planner.propagate(g, 0, goals, null);
        assertEquals(1 + 1.2, raw(imps, "mid"), 1e-9);
        assertEquals(2.0 + 0.6 * 2.2, raw(imps, "leaf[deck=reactor]"), 1e-9, "mid's boost reads its propagated importance");

        // Different parameters are different instances.
        mid.boosts.clear();
        mid.boost("leaf", Map.of("deck", "generator"), Boost.Strength.LOW);
        imps = planner.propagate(g, 0, goals, null);
        assertEquals(2.0, raw(imps, "leaf[deck=reactor]"), 1e-9);
        assertEquals(0.3 * 2.2, raw(imps, "leaf[deck=generator]"), 1e-9);

        // The cap: the weighted boosts saturate at dag.boostCap x the strongest source (big, 2), the split is scaled to it.
        p.dag.boostCap = 1.0;
        big.boosts.remove(2);
        mid.boosts.clear();
        mid.boost("leaf", x, Boost.Strength.MID);
        imps = planner.propagate(g, 0, goals, null);
        Importances.Entry e = imps.entry("leaf[deck=reactor]");
        assertEquals(2.0, e.total() * imps.unitSum(), 1e-9, "capped at the strongest source's importance: " + e.line());
        assertTrue(e.capped());
        assertEquals(2.0, e.bySource().values().stream().mapToDouble(Double::doubleValue).sum() * imps.unitSum(), 1e-9);
    }

    @Test
    void aSatisfiedBoostIsDropped() {
        GameState g = FeaturesTest.game();
        GoalPlanner planner = planner(params());
        Stub big = new Stub("big", Goal.STRATEGIC, 2, "leaf", "mid")
                .boost("leaf", Map.of("deck", "reactor", "done", "yes"), Boost.Strength.HIGH)
                .boost("mid", Map.of("isru", "3"), Boost.Strength.HIGH)
                .boost("mid", Map.of("isru", "1"), Boost.Strength.LOW);
        Stub mid = new Stub("mid", Goal.CAPABILITY, 1);
        mid.satisfied = p -> Integer.parseInt(p.get("isru")) >= 3; // a robonaut with ISRU 3 works for [isru 3] and worse
        List<Goal> goals = List.of(big, mid);
        planner.begin(goals);
        Importances imps = planner.propagate(g, 0, goals, null);
        assertFalse(imps.values().containsKey("leaf[deck=reactor, done=yes]"), "no instance for a satisfied boost: " + imps.values());
        assertTrue(planner.registry().instances().isEmpty());
        assertEquals(1 + 0.3 * 2, raw(imps, "mid"), 1e-9, "only the unsatisfied [isru 1] counts");
    }

    @Test
    void aCycleOrAnUpwardEdgeIsAConfigurationError() {
        GoalPlanner planner = planner(params());
        Stub a = new Stub("transport", Goal.CAPABILITY, 1, "good-rocket");
        Stub b = new Stub("good-rocket", Goal.CAPABILITY, 1, "support-chain");
        Stub c = new Stub("support-chain", Goal.CAPABILITY, 1, "transport");
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> planner.begin(List.of(a, b, c)));
        assertTrue(e.getMessage().contains("transport -> good-rocket -> support-chain -> transport")
                || e.getMessage().contains("good-rocket -> support-chain -> transport -> good-rocket")
                || e.getMessage().contains("support-chain -> transport -> good-rocket -> support-chain"), e.getMessage());

        Stub leaf = new Stub("refuel", Goal.LEAF, 0, "home-bernal");
        Stub home = new Stub("home-bernal", Goal.STRATEGIC, 1);
        e = assertThrows(IllegalStateException.class, () -> planner.begin(List.of(home, leaf)));
        assertTrue(e.getMessage().contains("refuel (layer 3) -> home-bernal (layer 1)"), e.getMessage());

        Stub self = new Stub("glitch-repair", Goal.CAPABILITY, 1, "glitch-repair");
        assertThrows(IllegalStateException.class, () -> planner.begin(List.of(self)));

        // The fixed order of layer 2 (BOT-KONCEPCJA-3, section 1) is a valid DAG.
        Stub transport = new Stub("transport", Goal.CAPABILITY, 1, "good-rocket");
        Stub rocket = new Stub("good-rocket", Goal.CAPABILITY, 1, "support-chain");
        Stub chain = new Stub("support-chain", Goal.CAPABILITY, 1, "leaf");
        planner.begin(List.of(chain, rocket, transport));

        // An undeclared edge is refused when it is used.
        Stub sneaky = new Stub("big", Goal.STRATEGIC, 1).boost("leaf", Map.of("deck", "x"), Boost.Strength.LOW);
        planner.begin(List.of(sneaky));
        GameState g = FeaturesTest.game();
        e = assertThrows(IllegalStateException.class, () -> planner.propagate(g, 0, List.of(sneaky), null));
        assertTrue(e.getMessage().contains("Undeclared boost big -> leaf"), e.getMessage());
    }

    @Test
    void theLogSplitsTheImportanceBySource() {
        GameState g = FeaturesTest.game();
        BotParams p = params();
        p.planner.continuationBonus = 1;
        GoalPlanner planner = planner(p);
        Map<String, String> x = Map.of("deck", "reactor", "not", "x");
        Stub kit = new Stub("factory-kit", Goal.CAPABILITY, 1.5, "leaf").boost("leaf", x, Boost.Strength.HIGH);
        Stub rocket = new Stub("good-rocket", Goal.CAPABILITY, 1, "leaf").boost("leaf", x, Boost.Strength.MID);
        List<Goal> goals = List.of(kit, rocket);
        planner.begin(goals);
        Importances imps = planner.propagate(g, 0, goals, rocket);
        // Raw 2.1 = 0 + 1.5 + 0.6, the kit 1.5 and the rocket 1: the unit sum divides by 4.6; the continuation (a share of 1 = the
        // continued goal's own importance again) is added after.
        assertEquals(4.6, imps.unitSum(), 1e-9);
        assertEquals("leaf[deck=reactor, not=x]: 0.457 = own 0 + factory-kit 0.326 + good-rocket 0.13 (executor: its gain is priced by the capability)", imps.entry("leaf[deck=reactor, not=x]").line());
        assertEquals("good-rocket: 0.435 = own 0.217 + continuation 0.217", imps.entry("good-rocket").line());
        DecisionLog log = new DecisionLog();
        log.importances(g, 0, imps);
        String text = log.text();
        assertTrue(text.contains(" importances:"), text);
        assertTrue(text.contains("\n      factory-kit: 0.326 = own 0.326"), text);
        assertTrue(text.contains("\n      leaf[deck=reactor, not=x]: 0.457 = own 0 + factory-kit 0.326 + good-rocket 0.13"), text);
    }
}
