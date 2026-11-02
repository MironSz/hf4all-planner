package com.hf4all.game.bot;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The weight normalization (BOT-KONCEPCJA-3, section 7a): idempotent, every invariant restored after a perturbation. */
class NormalizerTest {

    private static double sum(BotParams p, List<String> keys) {
        double s = 0;
        for (String k : keys) s += Normalizer.get(p, k);
        return s;
    }

    @SuppressWarnings("unchecked")
    private static double tableSum(BotParams p, String key) {
        double s = 0;
        for (double v : ((Map<String, Double>) Normalizer.field(p, key)).values()) s += v;
        return s;
    }

    /** Every group's invariant. */
    private static void assertInvariants(BotParams p) {
        assertEquals(Normalizer.PRIORITIES.size(), sum(p, Normalizer.PRIORITIES), 1e-9, "the priorities' mean is 1");
        for (Map.Entry<String, String> e : Normalizer.STAGES.entrySet())
            assertEquals(e.getValue() == null ? 1 : Normalizer.get(p, e.getValue()), tableSum(p, e.getKey()), 1e-9, e.getKey());
        assertEquals(1.0, p.weights.vp, 1e-12, "VP is the anchor");
        assertTrue(p.weights.turn > 0 && p.weights.turn <= 1 && p.weights.aqua > 0 && p.weights.aqua <= 1, "turn and aqua in (0, 1]");
        assertTrue(p.planner.riskWeight >= 0);
        assertTrue(p.siteMap.wZone > 0 && p.siteMap.wZone <= 1 && p.siteMap.wSafety > 0 && p.siteMap.wSafety <= 1);
        assertTrue(p.siteMap.wType.values().stream().allMatch(v -> v > 0));
        assertEquals(1.0, Math.max(p.dag.strength.high, Math.max(p.dag.strength.mid, p.dag.strength.low)), 1e-12, "the strongest edge is 1");
        assertTrue(p.dag.boostCap > 0 && p.planner.continuationBonus >= 0 && p.writeOff.stuckBonus >= 0 && p.planner.neverWaitFloor <= 0);
        assertTrue(p.planner.continuationBonus < 1 && p.writeOff.stuckBonus < 1 && p.planner.neverWaitFloor > -1, "shares of an importance");
    }

    @Test
    void theBundledFileIsAlreadyNormalized() {
        BotParams p = BotParams.defaults(); // parse normalizes
        BotParams raw = com.hf4all.game.util.Json.GSON.fromJson(readBundled(), BotParams.class);
        assertEquals(raw.toJson(), p.toJson(), "loading the file changes nothing");
        assertInvariants(p);
    }

    @Test
    void normalizingTwiceChangesNothing() {
        BotParams p = BotParams.defaults();
        p.homeBernal.priority *= 7;
        p.weights.vp = 3;
        p.factoryNetwork.stageValue.put("kit", 9.0);
        Normalizer.normalize(p);
        String once = p.toJson();
        Normalizer.normalize(p);
        assertEquals(once, p.toJson());
    }

    @Test
    void everyInvariantHoldsAfterAPerturbation() {
        for (double f : new double[] {10, 0.1}) {
            for (String key : Normalizer.PRIORITIES) {
                BotParams p = BotParams.defaults();
                if (Normalizer.get(p, key) == 0) continue;
                Normalizer.set(p, key, Normalizer.get(p, key) * f);
                assertInvariants(Normalizer.normalize(p));
            }
            for (String key : List.of("weights.vp", "weights.turn", "weights.aqua", "siteMap.wZone", "siteMap.wSafety", "siteMap.wHydration")) {
                BotParams p = BotParams.defaults();
                Normalizer.set(p, key, Normalizer.get(p, key) * f);
                assertInvariants(Normalizer.normalize(p));
            }
            for (String table : Normalizer.STAGES.keySet()) {
                BotParams p = BotParams.defaults();
                @SuppressWarnings("unchecked") Map<String, Double> t = (Map<String, Double>) Normalizer.field(p, table);
                String first = t.keySet().iterator().next();
                t.put(first, t.get(first) * f);
                assertInvariants(Normalizer.normalize(p));
            }
        }
    }

    @Test
    void thePrioritiesAreAGauge() {
        // One goal raised: after the normalization the others fall with it, their ratios kept; the decision-unit constants stay.
        BotParams p = BotParams.defaults();
        p.homeBernal.priority *= 2;
        double home = p.homeBernal.priority, factory = p.factoryNetwork.priority, cap = p.dag.boostCap, bonus = p.writeOff.stuckBonus;
        Normalizer.normalize(p);
        assertEquals(home / factory, p.homeBernal.priority / p.factoryNetwork.priority, 1e-9);
        assertTrue(p.homeBernal.priority < home, "the raised goal is scaled down with the rest");
        assertEquals(cap, p.dag.boostCap, 0);
        assertEquals(bonus, p.writeOff.stuckBonus, 0);
    }

    @Test
    void theStrongestEdgeOfEverySourceIsFull() {
        BotParams p = BotParams.defaults();
        p.dag.strength.high = 2; // the levels scaled to a maximum of 1
        p.dag.edges = new java.util.LinkedHashMap<>(Map.of("a->x", "low", "a->y", "mid", "b->z", "high"));
        Normalizer.normalize(p);
        assertEquals(1.0, p.dag.strength.high, 1e-12);
        assertEquals(BotParams.defaults().dag.strength.low / 2, p.dag.strength.low, 1e-12);
        assertEquals("high", p.dag.edges.get("a->y"), "a's strongest edge is full");
        assertEquals("low", p.dag.edges.get("a->x"));
        assertEquals("high", p.dag.edges.get("b->z"));
    }

    private static String readBundled() {
        try (var in = BotParams.class.getResourceAsStream(BotParams.RESOURCE)) {
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
