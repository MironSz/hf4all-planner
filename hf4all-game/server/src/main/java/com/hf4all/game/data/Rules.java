package com.hf4all.game.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.hf4all.game.util.Json;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Static rule tables from {@code data/rules.js} (read leniently: it is a JS
 * object literal with comments, shared with the browser client).
 */
public final class Rules {

    public final String leo;
    /** The cycler Space next to LEO: shielded from solar flares like LEO (K2d). */
    public final String cycler;
    public final List<Zone> zones = new ArrayList<>();
    public final List<Heroism> heroism = new ArrayList<>();
    public final List<CycleSpace> cycle = new ArrayList<>();
    public final int[] stockPrice;
    public final Map<String, String> spectralTypes = new LinkedHashMap<>();
    public final Map<String, String> playerColors = new LinkedHashMap<>();
    public final Map<String, Privilege> privileges = new LinkedHashMap<>();
    public final List<Operation> operations = new ArrayList<>();

    public record Zone(String id, String name, String symbol, Integer solar, int flare, int gloryX, int gloryY, int gloryVp) {}
    public record Heroism(String id, String name) {}
    public record CycleSpace(String season, boolean event) {}
    public record Privilege(String name, String text) {}
    public record Operation(String id, String name, String ref, String text) {}
    /** A Space Elevator of Module 1 (1B9a): its id and the two Spaces it connects. */
    public record Elevator(String id, String name, String a, String b, String module) {}

    /** The Space Elevators of Module 1 (1B9a), in board order. MODULE 2 HOOK: the GEO elevator (2B4i) is not listed. */
    public final List<Elevator> elevators = new ArrayList<>();

    /** A Home Orbit of Module 2 (2B): an Earth-area Space where a Bernal Stack is anchored (data only so far). */
    public record HomeOrbit(String id, String name, String node) {}

    /** The Module 2 Home Orbits, in board order. */
    public final List<HomeOrbit> homeOrbits = new ArrayList<>();

    /** An Ad Astra exit (Futures, 1D1b): the dead-end exit icon {@code node} and the real Space {@code anchor} from which it is taken. */
    public record Exit(String id, String name, String node, String anchor) {}
    /** A sunlens point (Star Wisp Future, 1D4g): its Space and the VP a Star Wisp there scores. */
    public record Sunlens(String id, String name, String node, int vp) {}

    public final List<Exit> exits = new ArrayList<>();
    public final List<Sunlens> sunlens = new ArrayList<>();

    /**
     * An Ideology of Module 0 (O): {@code color} = the player colour whose faction ideology it is (null for centrist), {@code cube} = the
     * cube colour of a Colonist card of that Ideology, {@code die} = its Purge Roll number (null for centrist), {@code adj} = the neighbours
     * (the six outer ones form a ring in list order; centrist touches all six), {@code lawName}/{@code lawText} its Law, {@code scoring} its O7 line.
     */
    public record Ideology(String id, String name, String color, String cube, Integer die, List<String> adj, String lawName, String lawText, String scoring) {}

    /** The seven Ideologies of Module 0 in placard order: the ring clockwise from the top, then centrist. */
    public final List<Ideology> ideologies = new ArrayList<>();

    public Rules(Path rulesJs) {
        JsonObject r = Json.readJsData(rulesJs).getAsJsonObject();
        leo = r.get("LEO").getAsString();
        cycler = r.has("CYCLER") ? r.get("CYCLER").getAsString() : null;
        for (JsonElement e : r.getAsJsonArray("zones")) {
            JsonObject z = e.getAsJsonObject();
            var g = z.getAsJsonArray("glory");
            zones.add(new Zone(z.get("id").getAsString(), z.get("name").getAsString(), z.get("symbol").getAsString(),
                    z.get("solar").isJsonNull() ? null : z.get("solar").getAsInt(), z.get("flare").getAsInt(),
                    g.get(0).getAsInt(), g.get(1).getAsInt(), z.get("gloryVp").getAsInt()));
        }
        for (JsonElement e : r.getAsJsonArray("heroism")) {
            JsonObject h = e.getAsJsonObject();
            heroism.add(new Heroism(h.get("id").getAsString(), h.get("name").getAsString()));
        }
        for (JsonElement e : r.getAsJsonObject("cycle").getAsJsonArray("spaces")) {
            JsonObject s = e.getAsJsonObject();
            cycle.add(new CycleSpace(s.get("season").getAsString(), s.has("event") && s.get("event").getAsBoolean()));
        }
        var sp = r.getAsJsonArray("stockPrice");
        stockPrice = new int[sp.size()];
        for (int i = 0; i < sp.size(); i++) stockPrice[i] = sp.get(i).getAsInt();
        r.getAsJsonObject("spectralTypes").entrySet().forEach(en -> spectralTypes.put(en.getKey(), en.getValue().getAsString()));
        r.getAsJsonObject("playerColors").entrySet().forEach(en -> playerColors.put(en.getKey(), en.getValue().getAsString()));
        r.getAsJsonObject("privileges").entrySet().forEach(en -> {
            JsonObject p = en.getValue().getAsJsonObject();
            privileges.put(en.getKey(), new Privilege(p.get("name").getAsString(), p.get("text").getAsString()));
        });
        if (r.has("elevators")) {
            for (JsonElement e : r.getAsJsonArray("elevators")) {
                JsonObject o = e.getAsJsonObject();
                elevators.add(new Elevator(o.get("id").getAsString(), o.get("name").getAsString(), o.get("a").getAsString(), o.get("b").getAsString(), o.has("module") ? o.get("module").getAsString() : null));
            }
        }
        if (r.has("homeOrbits")) {
            for (JsonElement e : r.getAsJsonArray("homeOrbits")) {
                JsonObject o = e.getAsJsonObject();
                homeOrbits.add(new HomeOrbit(o.get("id").getAsString(), o.get("name").getAsString(), o.get("node").getAsString()));
            }
        }
        if (r.has("ideologies")) {
            for (JsonElement e : r.getAsJsonArray("ideologies")) {
                JsonObject o = e.getAsJsonObject();
                JsonObject law = o.getAsJsonObject("law");
                List<String> adj = new ArrayList<>();
                for (JsonElement a : o.getAsJsonArray("adj")) adj.add(a.getAsString());
                ideologies.add(new Ideology(o.get("id").getAsString(), o.get("name").getAsString(),
                        o.get("color").isJsonNull() ? null : o.get("color").getAsString(), o.get("cube").isJsonNull() ? null : o.get("cube").getAsString(),
                        o.get("die").isJsonNull() ? null : o.get("die").getAsInt(), List.copyOf(adj),
                        law.get("name").getAsString(), law.get("text").getAsString(), o.get("scoring").getAsString()));
            }
        }
        if (r.has("adAstra")) {
            JsonObject aa = r.getAsJsonObject("adAstra");
            for (JsonElement e : aa.getAsJsonArray("exits")) {
                JsonObject o = e.getAsJsonObject();
                exits.add(new Exit(o.get("id").getAsString(), o.get("name").getAsString(), o.get("node").getAsString(), o.get("anchor").getAsString()));
            }
            for (JsonElement e : aa.getAsJsonArray("sunlens")) {
                JsonObject o = e.getAsJsonObject();
                sunlens.add(new Sunlens(o.get("id").getAsString(), o.get("name").getAsString(), o.get("node").getAsString(), o.get("vp").getAsInt()));
            }
        }
        for (JsonElement e : r.getAsJsonArray("operations")) {
            JsonObject o = e.getAsJsonObject();
            operations.add(new Operation(o.get("id").getAsString(), o.get("name").getAsString(), o.get("ref").getAsString(), o.get("text").getAsString()));
        }
    }

    public Zone zone(String id) {
        for (Zone z : zones) if (z.id().equals(id)) return z;
        return null;
    }

    public int zoneIndex(String id) {
        for (int i = 0; i < zones.size(); i++) if (zones.get(i).id().equals(id)) return i;
        return -1;
    }

    public String seasonAt(int cyclePos) { return cycle.get(cyclePos).season(); }

    public Ideology ideology(String id) {
        for (Ideology i : ideologies) if (i.id().equals(id)) return i;
        return null;
    }

    public Heroism heroism(String id) {
        for (Heroism h : heroism) if (h.id().equals(id)) return h;
        return null;
    }
}
