package com.hf4all.game.bot;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.hf4all.game.util.Json;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One engine command as the API takes it: the registered name ({@code "ops.boost"}) and its positional arguments.
 * {@code label} is a short human reading for the decision log; {@code evidence} is what the deciding layer knows and the
 * invariants may ask for (the routed contract behind a bid, see {@link Invariants}).
 */
public record Cmd(String cmd, JsonArray args, String label, Map<String, Object> evidence) {

    /** Build a command; each argument is turned into JSON by Gson (null stays null, lists become arrays, maps objects). */
    public static Cmd of(String cmd, Object... args) {
        JsonArray a = new JsonArray();
        for (Object x : args) a.add(x == null ? com.google.gson.JsonNull.INSTANCE : Json.GSON.toJsonTree(x));
        return new Cmd(cmd, a, null, null);
    }

    public Cmd labeled(String text) { return new Cmd(cmd, args, text, evidence); }

    public Cmd withEvidence(String key, Object value) {
        Map<String, Object> m = evidence == null ? new LinkedHashMap<>() : new LinkedHashMap<>(evidence);
        m.put(key, value);
        return new Cmd(cmd, args, label, m);
    }

    /** A routed contract as the evidence of a contract auction command. */
    public Cmd withEvidence(ContractEvaluator.Eval ev) { return withEvidence(Invariants.EV_CONTRACT, ev); }

    /** Argument {@code i} as text (a deck, a stack key...), or null. */
    public String str(int i) {
        if (i >= args.size()) return null;
        JsonElement e = args.get(i);
        return e.isJsonNull() ? null : e.isJsonPrimitive() ? e.getAsString() : e.toString();
    }

    @Override public String toString() { return cmd + " " + args + (label != null ? "  (" + label + ")" : ""); }
}
