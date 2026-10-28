package com.hf4all.game.bot.tune;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.util.Json;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * The search space of the tuning harness (BOT-TUNING section 2): the {@code _tune} section of {@code bot/bot-params.json}
 * maps every tunable numeric key (dotted, {@code "weights.turn"}) to a range and a scale. Values are read and written
 * through the JSON tree of {@link BotParams}, so a new parameter needs only its {@code _tune} line, no code here.
 */
public final class ParamSpace {

    /** How a parameter moves: {@code log} by relative steps (min > 0), {@code lin} by absolute steps, {@code int} rounded. */
    public enum Scale { LOG, LIN, INT }

    /** One tunable key's range. */
    public record Range(double min, double max, Scale scale) {
        public double clamp(double v) {
            double c = Math.max(min, Math.min(max, v));
            return scale == Scale.INT ? Math.round(c) : c;
        }

        /** The value's position in the range, 0..1 (log scale: of the logarithm). */
        public double encode(double v) {
            double c = clamp(v);
            if (max == min) return 0;
            return scale == Scale.LOG ? Math.log(c / min) / Math.log(max / min) : (c - min) / (max - min);
        }

        public double decode(double u) {
            double t = Math.max(0, Math.min(1, u));
            return clamp(scale == Scale.LOG ? min * Math.pow(max / min, t) : min + t * (max - min));
        }
    }

    private final Map<String, Range> ranges;

    public ParamSpace(Map<String, Range> ranges) { this.ranges = Collections.unmodifiableMap(new LinkedHashMap<>(ranges)); }

    /** The space of the bundled {@code bot/bot-params.json}. */
    public static ParamSpace bundled() {
        try (InputStream in = BotParams.class.getResourceAsStream(BotParams.RESOURCE)) {
            if (in == null) throw new IllegalStateException("Missing " + BotParams.RESOURCE);
            return parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The space of a parameter file's {@code _tune} section (empty when it has none). */
    public static ParamSpace parse(String paramsJson) {
        JsonObject root = Json.parse(paramsJson).getAsJsonObject();
        Map<String, Range> out = new LinkedHashMap<>();
        if (root.has("_tune")) {
            for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("_tune").entrySet()) {
                if (e.getKey().startsWith("_")) continue;
                JsonObject r = e.getValue().getAsJsonObject();
                Scale scale = Scale.valueOf(r.get("scale").getAsString().toUpperCase(Locale.ROOT));
                double min = r.get("min").getAsDouble(), max = r.get("max").getAsDouble();
                if (!(min <= max) || (scale == Scale.LOG && min <= 0)) throw new IllegalArgumentException("Bad _tune range for " + e.getKey() + ": " + r);
                out.put(e.getKey(), new Range(min, max, scale));
            }
        }
        return new ParamSpace(out);
    }

    /** The tunable keys, in the file's order (the order of {@link #encode}). */
    public List<String> keys() { return new ArrayList<>(ranges.keySet()); }

    public Range range(String key) {
        Range r = ranges.get(key);
        if (r == null) throw new IllegalArgumentException("Not in the tuning space: " + key);
        return r;
    }

    public double get(BotParams p, String key) { return leaf(tree(p), key).getAsDouble(); }

    /** A deep copy of {@code p} with {@code key} set to {@code value}, clamped to its range. */
    public BotParams with(BotParams p, String key, double value) { return with(p, Map.of(key, value)); }

    /** A deep copy of {@code p} with every key of {@code values} set (each clamped to its range). */
    public BotParams with(BotParams p, Map<String, Double> values) {
        JsonObject tree = tree(p);
        for (Map.Entry<String, Double> e : values.entrySet()) {
            String key = e.getKey();
            double v = range(key).clamp(e.getValue());
            // An int field takes an integral number (Gson refuses 2.5 for an int, and a lin range may span an int field).
            Number old = leaf(tree, key).getAsNumber();
            boolean integral = old instanceof Integer || old instanceof Long;
            String[] path = key.split("\\.");
            tree.getAsJsonObject(path[0]).add(path[1], integral ? new JsonPrimitive(Math.round(v)) : new JsonPrimitive(v));
        }
        return Json.GSON.fromJson(tree, BotParams.class);
    }

    /** {@code p} with every tunable value clamped to its range. */
    public BotParams clamp(BotParams p) {
        Map<String, Double> values = new LinkedHashMap<>();
        for (String k : ranges.keySet()) values.put(k, get(p, k));
        return with(p, values);
    }

    /** The tunable values as a unit vector, in {@link #keys()} order (the optimiser's coordinates). */
    public double[] encode(BotParams p) {
        JsonObject tree = tree(p);
        double[] u = new double[ranges.size()];
        int i = 0;
        for (Map.Entry<String, Range> e : ranges.entrySet()) u[i++] = e.getValue().encode(leaf(tree, e.getKey()).getAsDouble());
        return u;
    }

    /** {@code base} with the tunable values of the unit vector {@code u} (the inverse of {@link #encode}). */
    public BotParams decode(BotParams base, double[] u) {
        if (u.length != ranges.size()) throw new IllegalArgumentException("Expected " + ranges.size() + " coordinates, got " + u.length);
        Map<String, Double> values = new LinkedHashMap<>();
        int i = 0;
        for (Map.Entry<String, Range> e : ranges.entrySet()) values.put(e.getKey(), e.getValue().decode(u[i++]));
        return with(base, values);
    }

    /**
     * A stable id of the parameters: SHA-1 of the canonical form (sorted keys, numbers without trailing zeros) of every
     * value {@link BotParams#isTunable} allows, numeric or not; the {@code notTunable} keys and the list itself are left out.
     */
    public static String hash(BotParams p) {
        TreeMap<String, String> canon = new TreeMap<>();
        for (Map.Entry<String, JsonElement> sec : tree(p).entrySet()) {
            if (!sec.getValue().isJsonObject()) continue;
            for (Map.Entry<String, JsonElement> e : sec.getValue().getAsJsonObject().entrySet()) {
                String key = sec.getKey() + "." + e.getKey();
                if (p.isTunable(key)) canon.put(key, canonical(e.getValue()));
            }
        }
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, String> e : canon.entrySet()) b.append(e.getKey()).append('=').append(e.getValue()).append('\n');
        return sha1(b.toString());
    }

    static String sha1(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static JsonObject tree(BotParams p) { return Json.GSON.toJsonTree(p).getAsJsonObject(); }

    private static String canonical(JsonElement e) {
        if (e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber()) return new BigDecimal(e.getAsString()).stripTrailingZeros().toPlainString();
        if (e.isJsonObject()) {
            TreeMap<String, String> m = new TreeMap<>();
            for (Map.Entry<String, JsonElement> x : e.getAsJsonObject().entrySet()) m.put(x.getKey(), canonical(x.getValue()));
            return m.toString();
        }
        if (e.isJsonArray()) {
            List<String> l = new ArrayList<>();
            for (JsonElement x : e.getAsJsonArray()) l.add(canonical(x));
            return l.toString();
        }
        return e.toString();
    }

    private static JsonPrimitive leaf(JsonObject tree, String key) {
        String[] path = key.split("\\.");
        if (path.length != 2 || !tree.has(path[0]) || !tree.getAsJsonObject(path[0]).has(path[1])) throw new IllegalArgumentException("No parameter " + key);
        JsonElement v = tree.getAsJsonObject(path[0]).get(path[1]);
        if (!v.isJsonPrimitive() || !v.getAsJsonPrimitive().isNumber()) throw new IllegalArgumentException("Not a number: " + key + " = " + v);
        return v.getAsJsonPrimitive();
    }
}
