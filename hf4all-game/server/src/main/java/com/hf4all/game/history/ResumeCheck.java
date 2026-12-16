package com.hf4all.game.history;

import com.google.gson.JsonObject;
import com.hf4all.game.Main;
import com.hf4all.game.bot.BotGame;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.DecisionLog;
import com.hf4all.game.bot.GoalBot;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.GameState;
import com.hf4all.game.util.Json;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * How faithful a resume is: fresh {@link GoalBot}s (no memory of stored plans, routes, stuck counters) from Turn snapshots of a recorded game,
 * played for some years, their commands compared with the original game's from the same Turn. Prints, per start Turn, how many commands and Turns
 * matched before the first difference, and the two commands there (once the commands differ, the dice differ and the games part for good).
 * Args: root gameId years turn... (the original's params from its meta.json; the resumed histories go to {@code root/<gameId>-rT}).
 *
 * <p>Measured 2026-12-15 on seed 27364 (m0+m1+m2+m4, merged.json), 4 years from each start: from Y11, Y23 and Y35 the fresh bots played every
 * command of the original (19, 26, 68 commands); from Y47 they differed at the first command (the original went on with a stored flight, the fresh
 * bot implanted), from Y59 one Turn later (the original ET-produced into the Rocket, the fresh bot boosted). So the memory matters from the middle
 * game on, while plans are under way. It is not serialized: a GoalBot's memory is plan objects with {@code Predicate<GameState>} lambdas, project
 * plans, per-goal state, progress watches and route caches - no cheap JSON form. A resumed game is a faithful start position, not a faithful
 * continuation; compare outcomes over a window, not commands.
 */
public final class ResumeCheck {

    private ResumeCheck() {}

    public record Result(int turn, int year, int commands, int sameCommands, Integer divergeTurn, Integer divergeYear, String original, String resumed) {}

    public static void main(String[] a) throws Exception {
        GameData.load(Main.gameRoot());
        Path root = Path.of(a[0]);
        String game = a[1];
        int years = Integer.parseInt(a[2]);
        HistoryStore st = new HistoryStore(root);
        JsonObject meta = st.meta(game);
        JsonObject s0 = meta.getAsJsonArray("seats").get(0).getAsJsonObject();
        BotParams params = s0.has("params") && s0.get("params").isJsonObject() ? Json.GSON.fromJson(s0.get("params"), BotParams.class) : BotParams.defaults();
        String pf = s0.has("paramsFile") && !s0.get("paramsFile").isJsonNull() ? s0.get("paramsFile").getAsString() : null;
        List<JsonObject> orig = st.trace(game);
        for (int i = 3; i < a.length; i++) {
            int t = Integer.parseInt(a[i]);
            Result r = check(st, game, orig, t, years, params, pf);
            System.out.printf(Locale.ROOT, "%s:%d (Y%d): %d of %d commands the same; %s%n", game, r.turn(), r.year(), r.sameCommands(), r.commands(),
                    r.divergeTurn() == null ? "no difference" : "first difference in Turn " + r.divergeTurn() + " (Y" + r.divergeYear() + ", " + (r.divergeTurn() - r.turn())
                            + " Turns later): original " + r.original() + " | resumed " + r.resumed());
        }
    }

    public static Result check(HistoryStore st, String game, List<JsonObject> orig, int turn, int years, BotParams params, String paramsFile) {
        GameState g = st.state(game + ":" + turn);
        int year = g.year;
        String id = game + "-r" + turn;
        Path dir = st.root().resolve(id);
        GameRecorder rec = GameRecorder.of(dir, id, null, "goal", params, paramsFile, game + ":" + turn);
        BotGame.resume(g, List.of(params), new DecisionLog(false), 400_000, Long.MAX_VALUE, year + years, GoalBot::new, rec);
        List<JsonObject> res = st.trace(id);
        List<JsonObject> o = new ArrayList<>();
        for (JsonObject c : orig) if (c.get("turnNo").getAsInt() >= turn) o.add(c);
        int n = Math.min(o.size(), res.size()), same = 0;
        for (; same < n; same++) if (!key(o.get(same)).equals(key(res.get(same)))) break;
        if (same == n && o.size() >= res.size()) return new Result(turn, year, res.size(), same, null, null, null, null);
        JsonObject oc = same < o.size() ? o.get(same) : null, rc = same < res.size() ? res.get(same) : null;
        JsonObject at = rc != null ? rc : oc;
        return new Result(turn, year, res.size(), same, at.get("turnNo").getAsInt(), at.get("year").getAsInt(), oc == null ? "-" : key(oc), rc == null ? "-" : key(rc));
    }

    static String key(JsonObject c) { return c.get("seat").getAsInt() + " " + c.get("fn").getAsString() + " " + Json.write(c.get("args")); }

}
