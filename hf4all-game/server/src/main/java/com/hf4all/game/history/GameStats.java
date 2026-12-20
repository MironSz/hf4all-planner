package com.hf4all.game.history;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.goals.ShipQuality;
import com.hf4all.game.util.Json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Supplier;

/**
 * Per-game, per-seat statistics computed from a game's events alone ({@code events.jsonl}) and its {@code meta.json}, so a run stays comparable
 * after the state format changes. {@code stats.json} is {@code {gameId, years, turns, gameOver, winner, seats: [{seat, crew, <stat>: {...}, ...}]}}.
 *
 * <p>Adding a stat: write a {@link SeatStat} (it sees every event of its seat and the seat-less ones - YearStart, GameOver) and add its
 * constructor to {@link #STATS}. Its {@link SeatStat#name} is its key in the seat's object.
 */
public final class GameStats {

    /** The game, as a stat sees it. */
    public record Ctx(int seat, int seats, int cycles, int endYear, BotParams params) {
        /** The last year of the first half (factsum.py's HALF: 42 in a 7-cycle game). */
        public int half() { return cycles * 6; }
    }

    /** One statistic of one seat. */
    public interface SeatStat {
        String name();
        void accept(JsonObject e, Ctx c);
        JsonElement result(Ctx c);
    }

    /** Every stat, in the order of stats.json. */
    public static final List<Supplier<SeatStat>> STATS = List.of(
            Summary::new, Factories::new, Gw::new, Dirtside::new, Flights::new, Ships::new, BlackSides::new, CrewBurns::new,
            ColonistFree::new, Fundraise::new, Contracts::new, Ops::new, Burns::new);

    private final JsonObject json = new JsonObject();

    private GameStats() {}

    public JsonObject toJson() { return json; }

    public static GameStats of(List<JsonObject> events, JsonObject meta) {
        GameStats s = new GameStats();
        JsonArray seatsMeta = meta.getAsJsonArray("seats");
        int n = seatsMeta.size();
        int cycles = meta.getAsJsonObject("config").get("cycles").getAsInt();
        int endYear = 0, maxTurn = 0;
        JsonObject over = null;
        for (JsonObject e : events) {
            endYear = Math.max(endYear, e.get("year").getAsInt());
            maxTurn = Math.max(maxTurn, e.get("turnNo").getAsInt());
            if ("GameOver".equals(type(e))) over = e;
        }
        s.json.addProperty("gameId", meta.get("gameId").getAsString());
        s.json.addProperty("seed", meta.get("seed").getAsLong());
        s.json.addProperty("endYear", endYear);
        s.json.addProperty("endTurnNo", maxTurn);
        s.json.addProperty("gameOver", over != null);
        s.json.addProperty("winner", over == null ? null : over.getAsJsonArray("ranking").get(0).getAsInt());
        s.json.addProperty("events", events.size());
        JsonArray seats = new JsonArray();
        for (int i = 0; i < n; i++) {
            JsonObject sm = seatsMeta.get(i).getAsJsonObject();
            BotParams bp = sm.has("params") && sm.get("params").isJsonObject() ? Json.GSON.fromJson(sm.get("params"), BotParams.class) : BotParams.defaults();
            Ctx c = new Ctx(i, n, cycles, endYear, bp);
            List<SeatStat> stats = new ArrayList<>();
            for (Supplier<SeatStat> f : STATS) stats.add(f.get());
            for (JsonObject e : events) {
                JsonElement se = e.get("seat");
                if (se != null && !se.isJsonNull() && se.getAsInt() != i) continue;
                for (SeatStat st : stats) st.accept(e, c);
            }
            JsonObject o = new JsonObject();
            o.addProperty("seat", i);
            o.addProperty("crew", sm.has("crew") ? sm.get("crew").getAsString() : null);
            o.addProperty("name", sm.has("name") ? sm.get("name").getAsString() : null);
            for (SeatStat st : stats) o.add(st.name(), st.result(c));
            seats.add(o);
        }
        s.json.add("seats", seats);
        return s;
    }

    /* ------------------------------------------------------------------ helpers */

    static String type(JsonObject e) { return e.get("type").getAsString(); }

    static int year(JsonObject e) { return e.get("year").getAsInt(); }

    static int turn(JsonObject e) { return e.get("turnNo").getAsInt(); }

    static String str(JsonObject e, String k) { JsonElement v = e.get(k); return v == null || v.isJsonNull() ? null : v.getAsString(); }

    static boolean bool(JsonObject e, String k) { JsonElement v = e.get(k); return v != null && !v.isJsonNull() && v.getAsBoolean(); }

    static Integer intOr(JsonObject e, String k) { JsonElement v = e.get(k); return v == null || v.isJsonNull() ? null : v.getAsInt(); }

    static JsonElement num(Integer v) { return v == null ? JsonNull.INSTANCE : new com.google.gson.JsonPrimitive(v); }

    /** Compact card names: {@code id:side}, the Crew {@code crew:CW}. */
    static JsonArray compactCards(JsonObject e) {
        JsonArray out = new JsonArray();
        JsonElement cs = e.get("cards");
        if (cs == null || !cs.isJsonArray()) return out;
        for (JsonElement x : cs.getAsJsonArray()) {
            JsonObject c = x.getAsJsonObject();
            out.add(c.has("crew") ? "crew:" + c.get("crew").getAsString() : c.get("id").getAsString() + ":" + str(c, "side"));
        }
        return out;
    }

    static List<ShipQuality.Engine> engines(JsonObject e) {
        List<ShipQuality.Engine> out = new ArrayList<>();
        JsonElement es = e.get("engines");
        if (es == null || !es.isJsonArray()) return out;
        for (JsonElement x : es.getAsJsonArray()) out.add(new ShipQuality.Engine(x.getAsJsonObject().get("net").getAsInt(), x.getAsJsonObject().get("fuel").getAsDouble()));
        return out;
    }

    /* ------------------------------------------------------------------ the stats */

    /** Turns played, the final VP and rank. */
    static final class Summary implements SeatStat {
        int turns; Integer vp, rank, aquas;
        public String name() { return "summary"; }
        public void accept(JsonObject e, Ctx c) {
            switch (type(e)) {
                case "TurnStart" -> turns++;
                case "GameOver" -> {
                    for (JsonElement x : e.getAsJsonArray("scores")) {
                        JsonObject sc = x.getAsJsonObject();
                        if (sc.get("player").getAsInt() == c.seat()) { vp = sc.get("total").getAsInt(); aquas = sc.get("aquas").getAsInt(); }
                    }
                    JsonArray r = e.getAsJsonArray("ranking");
                    for (int i = 0; i < r.size(); i++) if (r.get(i).getAsInt() == c.seat()) rank = i + 1;
                }
                default -> { }
            }
        }
        public JsonElement result(Ctx c) {
            JsonObject o = new JsonObject();
            o.addProperty("turns", turns);
            o.add("vp", num(vp));
            o.add("rank", num(rank));
            o.add("aquas", num(aquas));
            return o;
        }
    }

    /** Factories: where, when, type, order; the ones lost; a duplicate type built before 4 different types (user 2026-11-19). */
    static final class Factories implements SeatStat {
        final JsonArray built = new JsonArray(), lost = new JsonArray();
        final Map<String, String> held = new LinkedHashMap<>(); // site -> spec
        final Set<String> typesEver = new LinkedHashSet<>();
        int dupBefore4;
        public String name() { return "factories"; }
        public void accept(JsonObject e, Ctx c) {
            switch (type(e)) {
                case "FactoryBuilt" -> {
                    String spec = str(e, "spec"), site = str(e, "site");
                    Set<String> have = new LinkedHashSet<>(held.values());
                    boolean dup = have.contains(spec) && have.size() < 4;
                    if (dup) dupBefore4++;
                    JsonObject o = new JsonObject();
                    o.addProperty("order", built.size() + 1);
                    o.addProperty("site", site);
                    o.addProperty("spec", spec);
                    o.addProperty("year", year(e));
                    o.addProperty("turnNo", turn(e));
                    o.addProperty("how", str(e, "how"));
                    if (dup) o.addProperty("duplicateBefore4Types", true);
                    built.add(o);
                    held.put(site, spec);
                    typesEver.add(spec);
                }
                case "FactoryLost" -> {
                    JsonObject o = new JsonObject();
                    o.addProperty("site", str(e, "site"));
                    o.addProperty("spec", str(e, "spec"));
                    o.addProperty("year", year(e));
                    o.addProperty("why", str(e, "why"));
                    lost.add(o);
                    held.remove(str(e, "site"));
                }
                default -> { }
            }
        }
        public JsonElement result(Ctx c) {
            JsonObject o = new JsonObject();
            o.addProperty("built", built.size());
            o.addProperty("final", held.size());
            List<String> types = new ArrayList<>(held.values());
            types.sort(null);
            o.addProperty("types", String.join(" ", types));
            o.addProperty("distinctTypes", new LinkedHashSet<>(held.values()).size());
            o.addProperty("firstYear", built.isEmpty() ? null : built.get(0).getAsJsonObject().get("year").getAsInt());
            JsonArray years = new JsonArray();
            for (JsonElement b : built) years.add(b.getAsJsonObject().get("year"));
            o.add("years", years);
            o.addProperty("duplicateBefore4Types", dupBefore4);
            o.add("list", built);
            o.add("lost", lost);
            return o;
        }
    }

    /** GW / TW: the first year of each gw-rocket stage, the stages lost, the own Turns with each stage, the Flights the GW / TW flew. */
    static final class Gw implements SeatStat {
        final Map<String, Integer> first = new LinkedHashMap<>();
        final JsonArray lost = new JsonArray();
        final Map<String, Boolean> now = new LinkedHashMap<>();
        final Map<String, Integer> turnsWith = new LinkedHashMap<>();
        Integer twPromoted;
        int gwFlights, twFlights;
        static final String[] STAGES = {"made", "operational", "isotopes", "tw", "twOperational"};
        public String name() { return "gw"; }
        public void accept(JsonObject e, Ctx c) {
            switch (type(e)) {
                case "Gw" -> {
                    for (String st : STAGES) {
                        boolean v = bool(e, st);
                        if (v && !first.containsKey(st)) first.put(st, bool(e, "initial") ? -year(e) : year(e));
                        if (!v && Boolean.TRUE.equals(now.get(st))) {
                            JsonObject o = new JsonObject();
                            o.addProperty("year", year(e));
                            o.addProperty("turnNo", turn(e));
                            o.addProperty("stage", st);
                            lost.add(o);
                        }
                        now.put(st, v);
                    }
                }
                case "TurnStart" -> { for (String st : STAGES) if (Boolean.TRUE.equals(now.get(st))) turnsWith.merge(st, 1, Integer::sum); }
                case "Promote" -> { if ("tw".equals(str(e, "kind")) && twPromoted == null) twPromoted = year(e); }
                case "Flight" -> {
                    if ("gw".equals(str(e, "thrusterDeck"))) { if ("p".equals(str(e, "thrusterSide"))) twFlights++; else gwFlights++; }
                }
                default -> { }
            }
        }
        public JsonElement result(Ctx c) {
            JsonObject o = new JsonObject();
            for (String st : STAGES) o.add(st + "Year", num(first.get(st)));
            o.add("twPromotedYear", num(twPromoted));
            JsonObject tw = new JsonObject();
            for (String st : STAGES) tw.addProperty(st, turnsWith.getOrDefault(st, 0));
            o.add("ownTurnsWith", tw);
            o.addProperty("gwFlights", gwFlights);
            o.addProperty("twFlights", twFlights);
            o.add("lost", lost);
            o.addProperty("note", "a negative year: the stage was already done when the history began (a resumed game)");
            return o;
        }
    }

    /** The Home Bernal and the dirtside (second) Bernal: anchored, promoted to a Lab (goalsum.py's dirtside reading). */
    static final class Dirtside implements SeatStat {
        String homeKey; Integer homeYear, anchoredYear, promotedYear; String secondKey;
        final JsonArray anchors = new JsonArray();
        public String name() { return "dirtside"; }
        public void accept(JsonObject e, Ctx c) {
            switch (type(e)) {
                case "Anchor" -> {
                    String k = str(e, "bernal");
                    JsonObject o = new JsonObject();
                    o.addProperty("year", year(e));
                    o.addProperty("bernal", k);
                    o.addProperty("card", str(e, "card"));
                    o.addProperty("node", str(e, "node"));
                    anchors.add(o);
                    if (homeKey == null) { homeKey = k; homeYear = year(e); }
                    else if (!k.equals(homeKey) && anchoredYear == null) { anchoredYear = year(e); secondKey = k; }
                }
                case "Promote" -> { if ("bernal".equals(str(e, "kind")) && promotedYear == null && anchoredYear != null) promotedYear = year(e); }
                default -> { }
            }
        }
        public JsonElement result(Ctx c) {
            JsonObject o = new JsonObject();
            o.add("homeAnchoredYear", num(homeYear));
            o.add("anchoredYear", num(anchoredYear));
            o.add("promotedYear", num(promotedYear));
            o.add("anchors", anchors);
            return o;
        }
    }

    /** Every Flight: its cards and its ship quality Q (the Crew counts). */
    static final class Flights implements SeatStat {
        final JsonArray list = new JsonArray();
        Double bestQ; Integer bestYear;
        int crew, rocket;
        public String name() { return "flights"; }
        public void accept(JsonObject e, Ctx c) {
            if (!"Flight".equals(type(e))) return;
            JsonObject o = new JsonObject();
            o.addProperty("year", year(e));
            o.addProperty("turnNo", turn(e));
            o.addProperty("craft", str(e, "craft"));
            o.addProperty("node", str(e, "node"));
            o.addProperty("thruster", str(e, "thruster"));
            o.addProperty("crewEngine", bool(e, "crew"));
            o.add("net", e.get("net"));
            o.add("fuelPerBurn", e.get("fuelPerBurn"));
            o.add("q", e.has("q") ? e.get("q") : JsonNull.INSTANCE);
            o.add("blackSides", e.get("blackSides"));
            o.add("cards", compactCards(e));
            list.add(o);
            if (bool(e, "crew")) crew++;
            if ("rocket".equals(str(e, "craft"))) rocket++;
            if (e.has("q") && !e.get("q").isJsonNull() && (bestQ == null || e.get("q").getAsDouble() < bestQ)) { bestQ = e.get("q").getAsDouble(); bestYear = year(e); }
        }
        public JsonElement result(Ctx c) {
            JsonObject o = new JsonObject();
            o.addProperty("count", list.size());
            o.addProperty("rocket", rocket);
            o.addProperty("crewEngine", crew);
            o.addProperty("bestQ", bestQ);
            o.add("bestQYear", num(bestYear));
            o.add("list", list);
            return o;
        }
    }

    /** The Rocket when each year begins (QStat.java's reading, from real cards): best Q, the sum of the best-so-far Q, the profile. */
    static final class Ships implements SeatStat {
        final TreeMap<Integer, JsonObject> byYear = new TreeMap<>();
        public String name() { return "ship"; }
        public void accept(JsonObject e, Ctx c) { if ("Ship".equals(type(e))) byYear.putIfAbsent(year(e), e); }
        public JsonElement result(Ctx c) {
            int end = c.cycles() * 12;
            List<JsonObject> held = new ArrayList<>();
            double sumBest = 0, sumNow = 0, bestQ = Double.POSITIVE_INFINITY;
            int years = 0, none = 0, bestYear = -1, maxB = 0, yB = -1, maxNet = 0, yN = -1, maxNet1 = 0, yN1 = -1;
            JsonArray perYear = new JsonArray();
            for (var en : byYear.entrySet()) {
                int y = en.getKey();
                JsonObject s = en.getValue();
                List<ShipQuality.Engine> es = engines(s);
                if (!bool(s, "rocket") || es.isEmpty()) { none++; continue; }
                held.add(s);
                double now = ShipQ.fixed(es, s.get("dry").getAsInt(), y, end, c.params()), best = Double.POSITIVE_INFINITY;
                for (JsonObject h : held) best = Math.min(best, ShipQ.fixed(engines(h), h.get("dry").getAsInt(), y, end, c.params()));
                sumNow += now; sumBest += best; years++;
                if (now < bestQ) { bestQ = now; bestYear = y; }
                int b = s.get("blackSides").getAsInt();
                if (b > maxB) { maxB = b; yB = y; }
                for (ShipQuality.Engine x : es) {
                    if (x.net() > maxNet) { maxNet = x.net(); yN = y; }
                    if (x.fuel() <= 1.0 + 1e-9 && x.net() > maxNet1) { maxNet1 = x.net(); yN1 = y; }
                }
                JsonObject r = new JsonObject();
                r.addProperty("year", y);
                r.addProperty("q", ShipQ.round(now));
                r.addProperty("bestSoFar", ShipQ.round(best));
                r.add("cards", compactCards(s));
                perYear.add(r);
            }
            JsonObject o = new JsonObject();
            o.addProperty("bestQ", years == 0 ? null : ShipQ.round(bestQ));
            o.add("bestQYear", num(years == 0 ? null : bestYear));
            o.addProperty("sumBestSoFarQ", ShipQ.round(sumBest));
            o.addProperty("sumOwnQ", ShipQ.round(sumNow));
            o.addProperty("yearsWithRocket", years);
            o.addProperty("yearsWithout", none);
            o.addProperty("maxBlackSides", maxB);
            o.add("maxBlackSidesYear", num(yB < 0 ? null : yB));
            o.addProperty("maxNet", maxNet);
            o.add("maxNetYear", num(yN < 0 ? null : yN));
            o.addProperty("maxNetAtFuel1", maxNet1);
            o.add("maxNetAtFuel1Year", num(yN1 < 0 ? null : yN1));
            o.add("perYear", perYear);
            return o;
        }
    }

    /** Black-Sides: ET-produced (per half, per Factory) and flown (Flights with Black-Side cards aboard). */
    static final class BlackSides implements SeatStat {
        int first, second, flightsWith, maxAboard, cardFlights;
        final Map<String, int[]> bySite = new TreeMap<>();
        public String name() { return "blackSides"; }
        public void accept(JsonObject e, Ctx c) {
            switch (type(e)) {
                case "EtProduce" -> {
                    if (!"b".equals(str(e, "side"))) return;
                    int n = 1 + (e.has("extra") && e.get("extra").isJsonArray() ? e.getAsJsonArray("extra").size() : 0);
                    boolean early = year(e) <= c.half();
                    if (early) first += n; else second += n;
                    bySite.computeIfAbsent(str(e, "site") + " " + str(e, "spec"), k -> new int[2])[early ? 0 : 1] += n;
                }
                case "Flight" -> {
                    int b = e.get("blackSides").getAsInt();
                    if (b > 0) flightsWith++;
                    cardFlights += b;
                    maxAboard = Math.max(maxAboard, b);
                }
                default -> { }
            }
        }
        public JsonElement result(Ctx c) {
            JsonObject o = new JsonObject();
            o.addProperty("made", first + second);
            o.addProperty("madeFirstHalf", first);
            o.addProperty("madeSecondHalf", second);
            JsonObject s = new JsonObject();
            for (var en : bySite.entrySet()) {
                JsonArray a = new JsonArray();
                a.add(en.getValue()[0]);
                a.add(en.getValue()[1]);
                s.add(en.getKey(), a);
            }
            o.add("madeBySite", s);
            o.addProperty("flightsWithBlackSides", flightsWith);
            o.addProperty("blackSideCardFlights", cardFlights);
            o.addProperty("maxAboardInFlight", maxAboard);
            return o;
        }
    }

    /** Moves on the Crew's own engine: Burns of moves that ended in a landing, and of those that did not. */
    static final class CrewBurns implements SeatStat {
        int moves, landedMoves, burnsLanded, burnsNotLanded, landerBurns, allMoves, allBurns;
        public String name() { return "crewBurns"; }
        public void accept(JsonObject e, Ctx c) {
            if (!"Burn".equals(type(e))) return;
            int b = e.get("burns").getAsInt();
            allMoves++;
            allBurns += b;
            if (!bool(e, "crew")) return;
            moves++;
            if (bool(e, "landed")) { landedMoves++; burnsLanded += b; } else burnsNotLanded += b;
            landerBurns += (int) Math.round(e.get("landerBurns").getAsDouble());
        }
        public JsonElement result(Ctx c) {
            JsonObject o = new JsonObject();
            o.addProperty("moves", moves);
            o.addProperty("landingMoves", landedMoves);
            o.addProperty("burnsLanding", burnsLanded);
            o.addProperty("burnsNotLanding", burnsNotLanded);
            o.addProperty("landerBurnSpaces", landerBurns);
            o.addProperty("allMoves", allMoves);
            o.addProperty("allBurns", allBurns);
            return o;
        }
    }

    /** Every move's Burns by thruster (GW: a gw-deck thruster on its white side, TW: on its purple side) and the Fuel steps they cost. */
    static final class Burns implements SeatStat {
        int moves, burns, fuelSteps, gwBurns, twBurns, gwFuel, twFuel;
        public String name() { return "burns"; }
        public void accept(JsonObject e, Ctx c) {
            if (!"Burn".equals(type(e))) return;
            int b = e.get("burns").getAsInt();
            int f = e.has("fuelSteps") && !e.get("fuelSteps").isJsonNull() ? e.get("fuelSteps").getAsInt() : 0;
            moves++;
            burns += b;
            fuelSteps += f;
            if ("gw".equals(str(e, "thrusterDeck"))) {
                if ("p".equals(str(e, "thrusterSide"))) { twBurns += b; twFuel += f; } else { gwBurns += b; gwFuel += f; }
            }
        }
        public JsonElement result(Ctx c) {
            JsonObject o = new JsonObject();
            o.addProperty("moves", moves);
            o.addProperty("burns", burns);
            o.addProperty("fuelSteps", fuelSteps);
            o.add("fuelPerBurn", burns == 0 ? JsonNull.INSTANCE : new com.google.gson.JsonPrimitive(Math.round(100.0 * fuelSteps / burns) / 100.0));
            o.addProperty("gwBurns", gwBurns);
            o.addProperty("gwFuelSteps", gwFuel);
            o.addProperty("twBurns", twBurns);
            o.addProperty("twFuelSteps", twFuel);
            return o;
        }
    }

    /** Turns in which a Colonist used its free action (2C1), and the free actions: Industrialists' and Prospectors', Engineers' extra ET. */
    static final class ColonistFree implements SeatStat {
        final Set<Integer> turns = new LinkedHashSet<>();
        final Map<String, Integer> byWhat = new TreeMap<>();
        int actions;
        public String name() { return "colonistFree"; }
        public void accept(JsonObject e, Ctx c) {
            if ("EtProduce".equals(type(e))) {
                // Engineers' extra ET productions (2C1): each one a free action
                int x = e.has("extra") && e.get("extra").isJsonArray() ? e.getAsJsonArray("extra").size() : 0;
                if (x > 0) { actions += x; turns.add(turn(e)); byWhat.merge("engineer: extra ET", x, Integer::sum); }
                return;
            }
            if (!"ColonistFreeAction".equals(type(e))) return;
            actions++;
            turns.add(turn(e));
            byWhat.merge(str(e, "profession") + ": " + str(e, "what"), 1, Integer::sum);
        }
        public JsonElement result(Ctx c) {
            JsonObject o = new JsonObject();
            o.addProperty("turns", turns.size());
            o.addProperty("actions", actions);
            o.add("byWhat", Json.GSON.toJsonTree(byWhat));
            return o;
        }
    }

    /** Fundraise Operations: Turns and Aquas. */
    static final class Fundraise implements SeatStat {
        int turns, income;
        final Map<Integer, Integer> perHalf = new TreeMap<>();
        public String name() { return "fundraise"; }
        public void accept(JsonObject e, Ctx c) {
            if (!"Fundraise".equals(type(e))) return;
            turns++;
            income += e.get("income").getAsInt();
            perHalf.merge(year(e) <= c.half() ? 1 : 2, 1, Integer::sum);
        }
        public JsonElement result(Ctx c) {
            JsonObject o = new JsonObject();
            o.addProperty("turns", turns);
            o.addProperty("income", income);
            o.addProperty("turnsFirstHalf", perHalf.getOrDefault(1, 0));
            o.addProperty("turnsSecondHalf", perHalf.getOrDefault(2, 0));
            return o;
        }
    }

    /** Module 4 contracts: won, fulfilled, late, defaulted, paid off (contracts/ctstats.py's counts). */
    static final class Contracts implements SeatStat {
        final Map<String, Integer> n = new TreeMap<>();
        int vp;
        public String name() { return "contracts"; }
        public void accept(JsonObject e, Ctx c) {
            if (!"Contract".equals(type(e))) return;
            n.merge(str(e, "what"), 1, Integer::sum);
            if ("fulfilled".equals(str(e, "what")) && e.has("vp") && !e.get("vp").isJsonNull()) vp += e.get("vp").getAsInt();
        }
        public JsonElement result(Ctx c) {
            JsonObject o = new JsonObject();
            for (String k : List.of("won", "fulfilled", "late", "default", "paidOff")) o.addProperty(k, n.getOrDefault(k, 0));
            o.addProperty("fulfilledVp", vp);
            return o;
        }
    }

    /** Operations by kind, and the own Turns without one. */
    static final class Ops implements SeatStat {
        final Map<String, Integer> byOp = new TreeMap<>();
        final Set<Integer> opTurns = new LinkedHashSet<>();
        int turns;
        public String name() { return "ops"; }
        public void accept(JsonObject e, Ctx c) {
            switch (type(e)) {
                case "Op" -> { byOp.merge(str(e, "op"), 1, Integer::sum); opTurns.add(turn(e)); }
                case "TurnStart" -> turns++;
                default -> { }
            }
        }
        public JsonElement result(Ctx c) {
            JsonObject o = Json.GSON.toJsonTree(byOp).getAsJsonObject();
            o.addProperty("turnsWithoutOp", Math.max(0, turns - opTurns.size()));
            return o;
        }
    }
}
