package com.hf4all.game.bot;

import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The weight normalization (BOT-KONCEPCJA-3, section 7a): every weight of {@link BotParams} belongs to a group with an invariant,
 * and {@link #normalize} restores the invariants after any change (at the end of {@link BotParams#parse}, after a tuning step,
 * after matching a human's moves). A tuning step changes {@code log w}; the normalization is a gauge: it never needs a weight to go
 * to infinity (raising one goal is lowering the others), it is idempotent and defined for any positive values. The bundled
 * {@code bot/bot-params.json} is already normalized, so loading it changes nothing. The groups ({@link #GROUPS}, the sections'
 * {@code "_group"} keys in the file):
 * <pre>
 *   priority  every goal's own importance constant (*.priority): sum = the number of them (mean 1); the scale cannot change a
 *             decision, the importances of a decision being a unit sum ({@link Importances})
 *   decision  the planner's relative constants, shares of an importance of the decision: planner.continuationBonus in [0, 1]
 *             (of the continued goal's), writeOff.stuckBonus in [0, 1] (of the stuck goal's), planner.neverWaitFloor in [-1, 0] (of
 *             the decision's largest importance, x VP), dag.boostCap > 0 (of the strongest parent's importance)
 *   stage     the coarse stages of a strategic goal (*.stageValue): sum = the goal's VP-equivalent (homeBernal.homeValue,
 *             *.value); the shares of a VP (*.stageShare): sum = 1; ratios kept
 *   currency  weights.*: VP = 1 is the anchor (every utility weight divided by weights.vp), weights.turn and weights.aqua in
 *             (0, 1]; planner.riskWeight at least 0
 *   siteMap   siteMap.w*: the want of a Site is a product of factors, read only by its order and by want / the best want, so a
 *             factor's scale cannot matter; the invariant is the shape: every body weight wType > 0, wZone in (0, 1]
 *             (factors that lower the want), the other w* at least 0
 *   edges     the boost strengths dag.strength.low/mid/high: the strongest = 1, the others fractions of it; per source goal
 *             of dag.edges its strongest edge is the strongest level (a source asks at full strength at least once)
 * </pre>
 */
public final class Normalizer {

    private Normalizer() {}

    /** Relative tolerance below which an invariant counts as holding (no rescale: normalizing twice changes nothing). */
    static final double TOLERANCE = 1e-9;

    /** Every goal's own importance constant (the {@code priority} group). */
    public static final List<String> PRIORITIES = List.of("homeBernal.priority", "factoryNetwork.priority",
            "colonies.priority", "dirtside.priority", "endgame.priority", "politics.priority", "futures.priority", "freighter.priority",
            "elevator.priority", "powersatGoal.priority", "gwRocket.priority", "promotions.priority", "goodRocket.cruisePriority", "goodRocket.landerPriority", "goodRocket.strongPriority", "goodRocket.pickupPriority",
            "crewHome.priority", "glitchRepair.priority", "aquas.priority", "handHygiene.priority", "stuckShip.priority");

    /** The planner's relative constants (shares of an importance of the decision). */
    public static final List<String> DECISION = List.of("dag.boostCap", "planner.continuationBonus", "writeOff.stuckBonus", "planner.neverWaitFloor",
            "progress.bonus", "progress.bonusCap", "progress.otherShare");

    /** The stage tables (dotted key) with the dotted key of the VP-equivalent they sum to (null: a share table, sum 1). */
    public static final Map<String, String> STAGES = stageTables();

    /** The currency weights. */
    public static final List<String> CURRENCY = List.of("weights.vp", "weights.turn", "weights.aqua", "weights.risk", "weights.continuation",
            "weights.uniqueType", "weights.elevator", "weights.hydration", "planner.riskWeight");

    /** The site map's factor weights. */
    public static final List<String> SITE_MAP = List.of("siteMap.wType", "siteMap.wSpec", "siteMap.wZone", "siteMap.wHydration",
            "siteMap.wPowersat", "siteMap.wPushSite", "siteMap.wCompetition");

    /** The boost strengths. */
    public static final List<String> EDGES = List.of("dag.strength.low", "dag.strength.mid", "dag.strength.high");

    /** Group name to its dotted keys (for the tests and the file's {@code "_group"} keys). */
    public static final Map<String, List<String>> GROUPS = groups();

    private static Map<String, String> stageTables() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("homeBernal.stageValue", "homeBernal.homeValue");
        m.put("factoryNetwork.stageValue", "factoryNetwork.value");
        m.put("dirtside.stageValue", "dirtside.value");
        m.put("freighter.stageValue", "freighter.value");
        m.put("gwRocket.stageValue", "gwRocket.value");
        m.put("colonies.stageShare", null);
        m.put("stuckShip.stageShare", null);
        return m;
    }

    private static Map<String, List<String>> groups() {
        Map<String, List<String>> m = new LinkedHashMap<>();
        m.put("priority", PRIORITIES);
        m.put("decision", DECISION);
        m.put("stage", List.copyOf(STAGES.keySet()));
        m.put("currency", CURRENCY);
        m.put("siteMap", SITE_MAP);
        m.put("edges", EDGES);
        return m;
    }

    /** Restore every group's invariant in {@code p} (in place); returns {@code p}. */
    public static BotParams normalize(BotParams p) {
        currency(p);
        priorities(p);
        decision(p);
        for (Map.Entry<String, String> e : STAGES.entrySet()) stage(p, e.getKey(), e.getValue());
        siteMap(p.siteMap);
        edges(p.dag);
        return p;
    }

    /** {@code weights.vp} = 1 (every utility weight divided by it), turn and aqua in (0, 1], riskWeight at least 0. */
    private static void currency(BotParams p) {
        BotParams.Weights w = p.weights;
        if (w.vp > 0 && Math.abs(w.vp - 1) > TOLERANCE) {
            double k = 1 / w.vp;
            w.turn *= k; w.aqua *= k; w.risk *= k; w.continuation *= k; w.uniqueType *= k; w.elevator *= k; w.hydration *= k;
            w.vp = 1;
        }
        w.turn = clampUnit(w.turn);
        w.aqua = clampUnit(w.aqua);
        p.planner.riskWeight = Math.max(0, p.planner.riskWeight);
    }

    /** A weight in (0, 1]: at most 1, a non-positive one becomes the smallest positive step. */
    private static double clampUnit(double v) { return v <= 0 ? 1e-6 : Math.min(1, v); }

    /** Sum of the priorities = their number. */
    private static void priorities(BotParams p) {
        double sum = 0;
        for (String k : PRIORITIES) sum += Math.max(0, get(p, k));
        if (sum <= 0) return;
        double k = PRIORITIES.size() / sum;
        if (Math.abs(k - 1) <= TOLERANCE) return;
        for (String key : PRIORITIES) set(p, key, Math.max(0, get(p, key)) * k);
    }

    /** The decision-unit constants within their signs (a cap of 0 would silence every boost: the smallest positive step). */
    private static void decision(BotParams p) {
        if (p.dag.boostCap <= 0) p.dag.boostCap = 1e-6;
        p.planner.continuationBonus = Math.max(0, Math.min(1, p.planner.continuationBonus)); // shares of an importance: at most all of it
        p.writeOff.stuckBonus = Math.max(0, Math.min(1, p.writeOff.stuckBonus));
        p.planner.neverWaitFloor = Math.min(0, Math.max(-1, p.planner.neverWaitFloor));
        p.progress.bonus = Math.max(0, p.progress.bonus); // change 253 (HUB-05): the watchdog's push, a share of the largest importance
        p.progress.bonusCap = Math.max(0, p.progress.bonusCap);
        p.progress.otherShare = Math.max(0, Math.min(1, p.progress.otherShare));
    }

    /** A stage table scaled to sum to its goal's VP-equivalent ({@code valueKey}, null: 1), ratios kept. */
    private static void stage(BotParams p, String tableKey, String valueKey) {
        @SuppressWarnings("unchecked") Map<String, Double> t = (Map<String, Double>) field(p, tableKey);
        if (t == null || t.isEmpty()) return;
        double target = valueKey == null ? 1 : get(p, valueKey);
        double sum = 0;
        for (double v : t.values()) sum += Math.max(0, v);
        if (sum <= 0 || target <= 0 || Math.abs(sum - target) <= TOLERANCE * target) return;
        double k = target / sum;
        Map<String, Double> out = new LinkedHashMap<>();
        for (Map.Entry<String, Double> e : t.entrySet()) out.put(e.getKey(), Math.max(0, e.getValue()) * k);
        setField(p, tableKey, out);
    }

    /** The site map's shape: body weights positive, the lowering factors in (0, 1], the raising ones at least 0. */
    private static void siteMap(BotParams.SiteMap s) {
        if (s.wType != null) {
            Map<String, Double> t = new LinkedHashMap<>();
            for (Map.Entry<String, Double> e : s.wType.entrySet()) t.put(e.getKey(), e.getValue() <= 0 ? 1e-6 : e.getValue());
            if (!t.equals(s.wType)) s.wType = t;
        }
        if (s.wSpec != null) {
            Map<String, Double> t = new LinkedHashMap<>();
            for (Map.Entry<String, Double> e : s.wSpec.entrySet()) t.put(e.getKey(), e.getValue() <= 0 ? 1e-6 : e.getValue());
            if (!t.equals(s.wSpec)) s.wSpec = t;
        }
        s.wZone = clampUnit(s.wZone);
        s.wHydration = Math.max(0, s.wHydration);
        s.wPowersat = Math.max(0, s.wPowersat);
        s.wPushSite = Math.max(0, s.wPushSite);
        s.wCompetition = Math.max(0, s.wCompetition);
    }

    /**
     * The strongest boost strength = 1, the others at least 0 and scaled alike; per source of {@code dag.edges}, its strongest
     * edges named by the strongest level.
     */
    private static void edges(BotParams.Dag dag) {
        BotParams.Strength s = dag.strength;
        s.low = Math.max(0, s.low);
        s.mid = Math.max(0, s.mid);
        s.high = Math.max(0, s.high);
        double max = Math.max(s.high, Math.max(s.mid, s.low));
        if (max > 0 && Math.abs(max - 1) > TOLERANCE) { s.low /= max; s.mid /= max; s.high /= max; }
        if (dag.edges == null || dag.edges.isEmpty()) return;
        Boost.Strength top = s.high >= s.mid && s.high >= s.low ? Boost.Strength.HIGH : s.mid >= s.low ? Boost.Strength.MID : Boost.Strength.LOW;
        Map<String, Boost.Strength> best = new LinkedHashMap<>();
        Map<String, Double> bestWeight = new java.util.HashMap<>();
        BotParams.Dag probe = new BotParams.Dag();
        probe.strength = s;
        for (Map.Entry<String, String> e : dag.edges.entrySet()) {
            String from = e.getKey().split("->")[0];
            Boost.Strength st = Boost.Strength.of(e.getValue());
            if (st.weight(probe) > bestWeight.getOrDefault(from, -1.0)) { bestWeight.put(from, st.weight(probe)); best.put(from, st); }
        }
        Map<String, String> out = new LinkedHashMap<>();
        boolean changed = false;
        for (Map.Entry<String, String> e : dag.edges.entrySet()) {
            String from = e.getKey().split("->")[0];
            boolean strongest = Boost.Strength.of(e.getValue()) == best.get(from) && best.get(from) != top;
            out.put(e.getKey(), strongest ? top.name().toLowerCase(java.util.Locale.ROOT) : e.getValue());
            changed |= strongest;
        }
        if (changed) dag.edges = out;
    }

    /* ---------------------------------------------------------------- dotted keys */

    /** The number at the dotted key {@code "section.field"} (or {@code "section.object.field"}). */
    public static double get(BotParams p, String key) { return ((Number) field(p, key)).doubleValue(); }

    static void set(BotParams p, String key, double v) { setField(p, key, v); }

    /** The value at the dotted key. */
    public static Object field(BotParams p, String key) {
        String[] k = key.split("[.]");
        try {
            Object o = p;
            for (String part : k) o = o.getClass().getField(part).get(o);
            return o;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("No parameter " + key, e);
        }
    }

    private static void setField(BotParams p, String key, Object v) {
        String[] k = key.split("[.]");
        try {
            Object o = p;
            for (int i = 0; i < k.length - 1; i++) o = o.getClass().getField(k[i]).get(o);
            Field f = o.getClass().getField(k[k.length - 1]);
            if (f.getType() == double.class) f.setDouble(o, ((Number) v).doubleValue());
            else f.set(o, v);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("No parameter " + key, e);
        }
    }
}
