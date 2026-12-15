package com.hf4all.game.history;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.hf4all.game.Main;
import com.hf4all.game.data.GameData;
import com.hf4all.game.util.Json;

import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Queries the game histories ({@link HistoryStore}) from the command line. Run it through {@code loop-games/jrun.sh}, from hf4all-game/server:
 * <pre>
 *   java -cp target/classes:GSON com.hf4all.game.history.HistoryCli [--root DIR] COMMAND ...
 *
 *   games                                  the game ids under the root
 *   meta GAME                              meta.json (bot version and params per seat, start, end)
 *   state ID [--out FILE]                  a state: GAME:TURN (when Turn TURN began), GAME:TURN.CMD (after CMD of its commands), GAME:final
 *   turn GAME TURN [--out FILE]            = state GAME:TURN
 *   next ID [--cmd] / prev ID [--cmd]      the id of the next / previous Turn (or command)
 *   turns GAME                             the Turn numbers with a snapshot
 *   trace GAME [--turn T]                  the commands (JSON lines)
 *   events GAME [--type A,B] [--seat N] [--from Y] [--to Y]    the events (JSON lines)
 *   stats GAME [--recompute]               stats.json (or computed from the events now)
 *   table GAME...                          one row per seat, the loop table's columns, from stats.json alone
 * </pre>
 * The root ({@code --root}, else {@code -Dhistory.root}, else the working directory) holds one directory per game; a GAME argument may also be
 * the path of a game directory.
 */
public final class HistoryCli {

    private HistoryCli() {}

    public static void main(String[] argv) {
        PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        List<String> a = new ArrayList<>(List.of(argv));
        Path root = Path.of(opt(a, "--root", System.getProperty("history.root", ".")));
        if (a.isEmpty()) { usage(); return; }
        String cmd = a.remove(0);
        HistoryStore st = new HistoryStore(root);
        switch (cmd) {
            case "games" -> st.games().forEach(out::println);
            case "meta" -> out.println(pretty(store(st, a.get(0)).meta(game(a.get(0)))));
            case "state", "turn" -> {
                String outFile = opt(a, "--out", null);
                String id = cmd.equals("turn") ? game(a.get(0)) + ":" + a.get(1) : a.get(0);
                HistoryStore s = store(st, id.substring(0, id.lastIndexOf(':')));
                id = game(id.substring(0, id.lastIndexOf(':'))) + id.substring(id.lastIndexOf(':'));
                if (HistoryStore.StateId.parse(id).cmd() != null) GameData.load(Main.gameRoot());
                String json = s.stateJson(id);
                if (outFile == null) out.println(json);
                else write(Path.of(outFile), json);
            }
            case "next", "prev" -> {
                boolean byCmd = flag(a, "--cmd");
                String id = a.get(0);
                HistoryStore s = store(st, id.substring(0, id.lastIndexOf(':')));
                id = game(id.substring(0, id.lastIndexOf(':'))) + id.substring(id.lastIndexOf(':'));
                String r = cmd.equals("next") ? s.next(id, byCmd) : s.prev(id, byCmd);
                out.println(r == null ? "-" : r);
            }
            case "turns" -> out.println(store(st, a.get(0)).turns(game(a.get(0))));
            case "trace" -> {
                String t = opt(a, "--turn", null);
                HistoryStore s = store(st, a.get(0));
                for (JsonObject r : t == null ? s.trace(game(a.get(0))) : s.commandsOf(game(a.get(0)), Integer.parseInt(t))) out.println(Json.write(r));
            }
            case "events" -> {
                String types = opt(a, "--type", null), seat = opt(a, "--seat", null), from = opt(a, "--from", null), to = opt(a, "--to", null);
                Set<String> ts = new LinkedHashSet<>();
                if (types != null) for (String x : types.split(",")) if (!x.isBlank()) ts.add(x.strip());
                HistoryStore.Filter f = new HistoryStore.Filter(ts, seat == null ? null : Integer.valueOf(seat), from == null ? null : Integer.valueOf(from), to == null ? null : Integer.valueOf(to));
                for (JsonObject e : store(st, a.get(0)).events(game(a.get(0)), f)) out.println(Json.write(e));
            }
            case "stats" -> {
                boolean re = flag(a, "--recompute");
                out.println(pretty(store(st, a.get(0)).stats(game(a.get(0)), re)));
            }
            case "table" -> {
                out.println("| game seat | GW made / Op / TW | dirtside anchored / promoted | Factories (types) | Factory years | dup<4 | ET 1st/2nd | best Q | sum Q | B-S max | crew burns land/not | colonist free T | fundraise T | contracts | VP |");
                out.println("|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|");
                for (String g : a) for (String row : table(store(st, g).stats(game(g), false).getAsJsonObject())) out.println(row);
            }
            default -> usage();
        }
    }

    /** The loop table's row per seat (merged/table.py's columns, from stats.json alone). */
    public static List<String> table(JsonObject s) {
        List<String> rows = new ArrayList<>();
        String name = s.get("gameId").getAsString();
        for (JsonElement x : s.getAsJsonArray("seats")) {
            JsonObject p = x.getAsJsonObject();
            JsonObject gw = p.getAsJsonObject("gw"), d = p.getAsJsonObject("dirtside"), f = p.getAsJsonObject("factories"), sh = p.getAsJsonObject("ship"),
                    b = p.getAsJsonObject("blackSides"), cb = p.getAsJsonObject("crewBurns");
            StringBuilder years = new StringBuilder();
            for (JsonElement y : f.getAsJsonArray("years")) years.append(years.length() == 0 ? "" : " ").append(y.getAsInt());
            JsonObject ct = p.getAsJsonObject("contracts");
            String contracts = ct.get("won").getAsInt() + " taken, " + ct.get("fulfilled").getAsInt() + " done" + (ct.get("default").getAsInt() > 0 ? ", " + ct.get("default").getAsInt() + " default" : "");
            rows.add(String.format(Locale.ROOT, "| %s P%d | %s / %s / %s | %s / %s | %d (%s) | %s | %d | %d / %d | %s | %s | %d | %d / %d | %d | %d | %s | %s |",
                    name, p.get("seat").getAsInt(), y(gw, "madeYear"), y(gw, "operationalYear"), y(gw, "twOperationalYear"), y(d, "anchoredYear"), y(d, "promotedYear"),
                    f.get("final").getAsInt(), f.get("types").getAsString(), years, f.get("duplicateBefore4Types").getAsInt(),
                    b.get("madeFirstHalf").getAsInt(), b.get("madeSecondHalf").getAsInt(), y(sh, "bestQ"), y(sh, "sumBestSoFarQ"), sh.get("maxBlackSides").getAsInt(),
                    cb.get("burnsLanding").getAsInt(), cb.get("burnsNotLanding").getAsInt(), p.getAsJsonObject("colonistFree").get("turns").getAsInt(),
                    p.getAsJsonObject("fundraise").get("turns").getAsInt(), contracts, y(p.getAsJsonObject("summary"), "vp")));
        }
        return rows;
    }

    private static String y(JsonObject o, String k) {
        JsonElement v = o.get(k);
        return v == null || v.isJsonNull() ? "-" : v.getAsString();
    }

    /** A store for a GAME argument that may be a game directory's path. */
    private static HistoryStore store(HistoryStore st, String g) {
        Path p = Path.of(g);
        if (g.contains("/") && Files.isRegularFile(p.resolve(HistoryStore.META))) return new HistoryStore(p.toAbsolutePath().normalize());
        return st;
    }

    private static String game(String g) {
        Path p = Path.of(g);
        if (g.contains("/") && Files.isRegularFile(p.resolve(HistoryStore.META))) return HistoryStore.meta(p).get("gameId").getAsString();
        return g;
    }

    private static String opt(List<String> a, String name, String def) {
        int i = a.indexOf(name);
        if (i < 0 || i + 1 >= a.size()) return def;
        String v = a.get(i + 1);
        a.remove(i + 1);
        a.remove(i);
        return v;
    }

    private static boolean flag(List<String> a, String name) { return a.remove(name); }

    private static String pretty(JsonElement e) { return new com.google.gson.GsonBuilder().setPrettyPrinting().serializeNulls().disableHtmlEscaping().create().toJson(e); }

    private static void write(Path f, String s) {
        try {
            Files.writeString(f, s, StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static void usage() {
        System.out.println("HistoryCli [--root DIR] games | meta GAME | state ID [--out F] | turn GAME T | next ID [--cmd] | prev ID [--cmd] | turns GAME | trace GAME [--turn T]"
                + " | events GAME [--type A,B] [--seat N] [--from Y] [--to Y] | stats GAME [--recompute] | table GAME...");
    }
}
