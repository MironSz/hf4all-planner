import com.hf4all.game.Main;
import com.hf4all.game.api.Pendings;
import com.hf4all.game.api.ViewModel;
import com.hf4all.game.bot.*;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Events;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.*;
import com.hf4all.game.util.Json;

import java.io.PrintWriter;
import java.nio.file.*;
import java.util.*;

/**
 * Loop harness (not part of the build): plays the bots' 2-seat test game (BotGame.Config.twoSeats: 7 cycles, m0+m1+m2, Futures)
 * on a seed and writes into an output directory: decision.log, report.txt (a line per player per year: VP, Aquas, Factories,
 * Bernals, the Rocket's cards with side and Operational flag, GW/TW cards, Black-Sides), state-final.json and a state dump
 * every 6 years (state-yNN.json) for ResumeGame, so a replay can start near the year of a bug.
 *
 * {@code -Dloop.until=Y} stops at the start of year Y (the log and report written as at the end).
 * The game's history (history.GameRecorder: meta.json, events.jsonl, turns/T.json.gz, trace.jsonl.gz, stats.json) goes into the same directory,
 * gameId = its name; {@code -Dhistory=false} plays without it. Query it with history.HistoryCli.
 *
 * Run from hf4all-game/server after mvn compile:
 *   java -cp target/classes:$HOME/.m2/repository/com/google/code/gson/gson/2.11.0/gson-2.11.0.jar tools-loop/LoopGame.java SEED OUTDIR [params.json]
 */
public class LoopGame {
    public static void main(String[] a) throws Exception {
        long seed = Long.parseLong(a[0]);
        Path dir = Path.of(a[1]);
        Files.createDirectories(dir);
        BotParams params = a.length > 2 ? BotParams.load(Path.of(a[2])) : BotParams.defaults();
        GameData.load(Main.gameRoot());
        BotGame.Config cfg = BotGame.Config.twoSeats(seed);
        // Contracts session: -Dloop.m4=true plays m0+m1+m2+m4 with Futures, Module 4 without the isobank and Promotions without implants.
        boolean m4 = Boolean.getBoolean("loop.m4");
        List<String> modules = m4 ? List.of("m0", "m1", "m2", "m4") : cfg.modules();
        List<StateOps.PlayerConfig> ps = new ArrayList<>();
        for (String c : cfg.crews()) ps.add(new StateOps.PlayerConfig(null, c, 0));
        GameState g0 = StateOps.newGame(cfg.seed(), cfg.cycles(), ps, modules, false, cfg.futures(), null, cfg.noPadExplosion(), m4, m4);
        InProcessChannel channel = new InProcessChannel(g0);
        DecisionLog log = new DecisionLog(false);
        List<BotPlayer> bots = new ArrayList<>();
        for (int i = 0; i < g0.players.size(); i++) bots.add(new GoalBot(i, params, new InProcessRoutePlanner(params), log));
        // The game history (history.GameRecorder): meta.json, events.jsonl, a state per Turn, the command trace, stats.json - in the output directory,
        // gameId = its name; -Dhistory=false plays without it.
        com.hf4all.game.history.GameRecorder rec = Boolean.parseBoolean(System.getProperty("history", "true"))
                ? com.hf4all.game.history.GameRecorder.of(dir, dir.toAbsolutePath().getFileName().toString(), seed, "goal", params, a.length > 2 ? a[2] : null, null) : null;
        channel.observe(rec);
        if (rec != null) rec.started(g0);
        PrintWriter rep = new PrintWriter(Files.newBufferedWriter(dir.resolve("report.txt")), true);
        rep.println("seed " + seed + " twoSeats (" + g0.config.cycles + " cycles, " + String.join(" ", modules) + ", futures" + (m4 ? ", noIsobank, noPromotionImplants" : "") + ")");
        int lastYear = -1, acts = 0, idle = 0;
        long t0 = System.currentTimeMillis();
        String error = null;
        int until = Integer.getInteger("loop.until", Integer.MAX_VALUE); // opening-tempo: -Dloop.until=Y stops the game at the start of year Y (short opening probes)
        try {
            while (channel.state().gameOver == null && acts < 600_000 && channel.state().year < until) {
                GameState s = channel.state();
                if (s.year != lastYear && s.pending == null && s.move == null) {
                    lastYear = s.year;
                    report(rep, s);
                    if (s.year % 6 == 0) Files.writeString(dir.resolve(String.format("state-y%02d.json", s.year)), Json.write(s));
                }
                int seat = s.pending != null ? Pendings.seat(s) : s.current;
                int before = channel.commands();
                int year = s.year;
                bots.get(seat).act(channel);
                acts++;
                log.homeBernals(channel.state(), year);
                if (channel.commands() == before) { if (++idle > 3) throw new IllegalStateException("Bot " + seat + " makes no progress in Y" + s.year); } else idle = 0;
            }
        } catch (RuntimeException e) {
            error = e.toString();
            e.printStackTrace();
        } finally {
            GameState end = channel.state();
            if (end.gameOver != null) log.result(end);
            log.writeTo(dir.resolve("decision.log"));
            report(rep, end);
            rep.println("END year " + end.year + (end.gameOver != null ? " gameOver" : " NOT OVER") + (error != null ? " ERROR " + error : "") + " acts " + acts + " commands " + channel.commands() + " ms " + (System.currentTimeMillis() - t0));
            if (end.gameOver != null) for (Score sc : end.gameOver.scores) rep.println("FINAL P" + sc.player + " " + sc.total + " VP " + Json.write(sc));
            rep.close();
            Files.writeString(dir.resolve("state-final.json"), Json.write(end));
            if (rec != null) rec.finished(end, error);
        }
    }

    static void report(PrintWriter rep, GameState g) {
        CardDb db = GameData.get().cards;
        ViewModel v = ViewModel.of(g);
        for (Player p : g.players) {
            Score sc = Events.score(g, p.idx);
            int fac = 0, col = 0, claims = 0;
            for (Site s : g.sites.values()) if (s.claim != null && s.claim == p.idx) { claims++; if (s.factory) fac++; if (s.colony) col++; }
            StringBuilder b = new StringBuilder();
            b.append(String.format("Y%02d P%d vp=%d aq=%d claims=%d fac=%d col=%d", g.year, p.idx, sc.total, p.aquas, claims, fac, col));
            for (String k : StateOps.STACKS) {
                com.hf4all.game.model.Stack st = p.stacks.get(k);
                if (st == null || (k.equals("leo") && st.cards.isEmpty())) continue;
                Map<String, ViewModel.StackView> sv = p.idx < v.stacks.size() ? v.stacks.get(p.idx) : null;
                ViewModel.StackView view = sv == null ? null : sv.get(k);
                b.append(" | ").append(k).append("@").append(st.node);
                if (st.anchored != null) b.append("[anch]");
                if (st.fuel != null) b.append(" fuel=").append(st.fuel.dry).append("/").append(st.fuel.wet).append(st.fuel.grade);
                if (st.allFts() > 0) b.append(" fts=").append(st.ftsOr0()).append("+iso").append(st.isoFtsOr0());
                b.append(" {");
                for (int i = 0; i < st.cards.size(); i++) {
                    CardInst c = st.cards.get(i);
                    String name;
                    if (c.isCrew()) name = "CREW";
                    else {
                        CardDb.CardDef d = db.def(c.id);
                        CardDb.CardSide side = d == null ? null : d.side(c.side);
                        name = (side == null ? c.id : side.name) + ":" + db.deckOf(c.id);
                        if (side != null && side.thrust != null) name += "(" + side.thrust.t + "/" + side.thrust.f + ")";
                    }
                    boolean ok = view != null && view.ok() != null && i < view.ok().size() && Boolean.TRUE.equals(view.ok().get(i));
                    b.append(name).append("[").append(c.side).append(ok ? "" : ",nonop").append("]");
                    if (i + 1 < st.cards.size()) b.append(", ");
                }
                b.append("}");
            }
            List<String> hand = new ArrayList<>();
            for (String id : p.hand) {
                CardDb.CardDef d = db.def(id);
                hand.add(db.deckOf(id) + ":" + (d == null || d.front() == null ? id : d.front().name));
            }
            b.append(" | hand=").append(hand);
            rep.println(b);
        }
    }
}
