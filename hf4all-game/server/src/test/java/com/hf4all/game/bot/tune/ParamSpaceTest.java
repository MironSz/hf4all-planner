package com.hf4all.game.bot.tune;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The tuning space of {@code bot-params.json}: complete, generic and stable. */
class ParamSpaceTest {

    private final ParamSpace space = ParamSpace.bundled();

    /** Every numeric leaf of the parameters (tables included: {@code homeBernal.stageValue.kit}), as dotted keys. */
    private static TreeSet<String> numericKeys(BotParams p) {
        TreeSet<String> out = new TreeSet<>();
        for (Map.Entry<String, JsonElement> sec : Json.GSON.toJsonTree(p).getAsJsonObject().entrySet()) {
            if (sec.getValue().isJsonObject()) numericLeaves(sec.getKey(), sec.getValue().getAsJsonObject(), out);
        }
        return out;
    }

    private static void numericLeaves(String prefix, JsonObject o, TreeSet<String> out) {
        for (Map.Entry<String, JsonElement> e : o.entrySet()) {
            String key = prefix + "." + e.getKey();
            if (e.getValue().isJsonObject()) numericLeaves(key, e.getValue().getAsJsonObject(), out);
            else if (e.getValue().isJsonPrimitive() && e.getValue().getAsJsonPrimitive().isNumber()) out.add(key);
        }
    }

    /** The number at a dotted key of the JSON tree, with its Java type (Integer for an int field). */
    private static Number number(BotParams p, String key) {
        String[] path = key.split("\\.");
        JsonObject o = Json.GSON.toJsonTree(p).getAsJsonObject();
        for (int i = 0; i < path.length - 1; i++) o = o.getAsJsonObject(path[i]);
        return o.get(path[path.length - 1]).getAsNumber();
    }

    @Test
    void everyTunableNumberHasARangeAndNoOtherKeyHasOne() {
        BotParams d = BotParams.defaults();
        TreeSet<String> tunable = new TreeSet<>();
        for (String k : numericKeys(d)) if (d.isTunable(k)) tunable.add(k);
        TreeSet<String> covered = new TreeSet<>(space.keys());
        covered.addAll(space.gauges());
        assertEquals(tunable, covered, "the _tune section and its gauges cover exactly the tunable numeric keys");
        for (String g : space.gauges()) assertTrue(!space.keys().contains(g), g + ": a gauge is not searched");
        assertEquals(250, space.keys().size()); // futures Q3: anchorageBonus, anchoredShare; home-lab: the thirteen homeLab.* keys; change 313: the seven factoryNetwork.plan* keys of the type plan; change 253: the six progress.* keys of the watchdog; change 176-177, 179: aquas.fadeYears, endShare, research.richBidShare, maxBidRich, factoryNetwork.minYearsFit; change 160: factoryNetwork.kitIsruValue, kitMassValue, goodRocket.etTripTurns; change 218: factoryNetwork.missTrips; change 189: the four colonies.*PerYear rates; change 206: rocketCatalog.pTop, pDeep, pGeneric; change 209: rocketCatalog.askDrop; change 170: dirtside.stageValue.promoted
        for (String k : space.keys()) {
            ParamSpace.Range r = space.range(k);
            double v = space.get(d, k);
            assertTrue(r.min() <= v && v <= r.max(), k + " = " + v + " inside " + r);
            Number n = number(d, k);
            boolean intField = n instanceof Integer || n instanceof Long;
            assertEquals(intField, r.scale() == ParamSpace.Scale.INT, k + ": int fields have the int scale and only they");
        }
    }

    @Test
    void withChangesOneValueInACopy() {
        BotParams d = BotParams.defaults();
        BotParams p = space.with(d, "weights.turn", 0.35);
        assertEquals(0.35, p.weights.turn, 1e-12);
        assertEquals(0.2, d.weights.turn, 1e-12, "the original is untouched");
        assertEquals(d.toJson().replace("\"turn\":0.2,", "\"turn\":0.35,"), p.toJson(), "nothing else changed");
        assertEquals(5, space.with(d, "planner.stuckTurns", 4.6).planner.stuckTurns, "an int key is rounded");
        assertEquals(8, space.with(d, "planner.stuckTurns", 99).planner.stuckTurns, "and clamped to its range");
        assertEquals(0.35, space.get(p, "weights.turn"), 1e-12);
        BotParams back = space.with(p, "weights.turn", space.get(d, "weights.turn"));
        assertEquals(d.toJson(), back.toJson(), "with round-trips");
    }

    @Test
    void aStepIsNormalizedAgainstItsGroup() {
        BotParams d = BotParams.defaults();
        BotParams p = space.with(d, "factoryNetwork.priority", 2 * d.factoryNetwork.priority);
        double sum = 0;
        for (String k : com.hf4all.game.bot.Normalizer.PRIORITIES) sum += com.hf4all.game.bot.Normalizer.get(p, k);
        assertEquals(com.hf4all.game.bot.Normalizer.PRIORITIES.size(), sum, 1e-9, "the priorities still sum to their number");
        assertTrue(p.factoryNetwork.priority > d.factoryNetwork.priority && p.homeBernal.priority < d.homeBernal.priority,
                "raising one priority lowers the others");
        BotParams s = space.with(d, "homeBernal.stageValue.card", 6.0);
        double stages = 0;
        for (double v : s.homeBernal.stageValue.values()) stages += v;
        assertEquals(s.homeBernal.homeValue, stages, 1e-9, "a stage table leaf is tunable and the table still sums to its value");
        assertTrue(s.homeBernal.stageValue.get("card") > s.homeBernal.stageValue.get("atOrbit"), "and the step's ratio is kept");
    }

    @Test
    void encodeDecodeRoundTrips() {
        BotParams d = BotParams.defaults();
        double[] u = space.encode(d);
        for (double x : u) assertTrue(x >= 0 && x <= 1);
        BotParams back = space.decode(d, u);
        assertArrayEquals(u, space.encode(back), 1e-9);
        for (String k : space.keys()) assertEquals(space.get(d, k), space.get(back, k), 1e-9 * Math.max(1, Math.abs(space.get(d, k))), k);
        double[] mid = new double[u.length];
        java.util.Arrays.fill(mid, 0.5);
        BotParams m = space.decode(d, mid);
        assertEquals(Math.sqrt(0.05 * 1.0), m.weights.turn, 1e-9, "log scale: the middle is the geometric mean");
        assertArrayEquals(space.encode(m), space.encode(space.decode(d, space.encode(m))), 1e-9);
    }

    @Test
    void hashIgnoresDocsTuneRangesAndConfiguration() {
        BotParams d = BotParams.defaults();
        String h = ParamSpace.hash(d);
        JsonObject raw = Json.parse(d.toJson()).getAsJsonObject();
        raw.getAsJsonObject("weights").addProperty("_doc", "another text");
        raw.add("_tune", new JsonObject());
        assertEquals(h, ParamSpace.hash(BotParams.parse(raw.toString())), "_doc and _tune do not count");
        BotParams cfg = BotParams.parse(d.toJson());
        cfg.planner.horizon = 4;
        cfg.goals.maxProposals = 1;
        assertEquals(h, ParamSpace.hash(cfg), "notTunable keys do not count");
        assertNotEquals(h, ParamSpace.hash(space.with(d, "weights.turn", 0.3)), "a tunable number counts");
        BotParams switched = BotParams.parse(d.toJson());
        switched.economy.sellSpareCards = false;
        assertNotEquals(h, ParamSpace.hash(switched), "a tunable switch counts");
        assertEquals(h, ParamSpace.hash(BotParams.parse(d.toJson())), "stable across a JSON round trip");
    }
}
