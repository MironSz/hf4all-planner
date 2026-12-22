package com.hf4all.game.bot.portfolio;

import com.hf4all.game.Main;
import com.hf4all.game.bot.BotGame;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.DecisionLog;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Isotope;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.LogEntry;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Score;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Multi-seed KPI Benchmark Runner for {@link PortfolioBot}.
 * Measures every long-term KPI requested by the user:
 * <ul>
 *   <li>Factories (target >= 5) and Distinct Spectral Types (target >= 3)</li>
 *   <li>Anchored Bernals (target 2) and Promoted Bernals/Labs (target >= 1, ideally 2)</li>
 *   <li>Outer-Zone (Jupiter+) Bernal adjacent to >= 3 Dirtside Factories with avg Hydration >= 3.0</li>
 *   <li>Colonist free actions used (Prospector, Industrialist, Miner, Engineer)</li>
 * </ul>
 */
public final class PortfolioBench {

    public record SeatKpi(
            long seed, int seat, int vp, int factories, int distinctTypes,
            int anchoredBernals, int promotedBernals,
            boolean hasOuterBernal, String outerZone, int outerDirtsides, double outerAvgHyd,
            int colonies, int colonistFreeOps, boolean hasGw, boolean hasTw, int futures,
            int refusals, int hardViolations, long millis
    ) {
        boolean meetsFactoryKpi() { return factories >= 5 && distinctTypes >= 3; }
        boolean meetsBernalKpi() {
            return anchoredBernals >= 2 && promotedBernals >= 1
                    && hasOuterBernal && outerDirtsides >= 3 && outerAvgHyd >= 3.0;
        }
    }

    public static void main(String[] args) throws Exception {
        GameData.load(Main.gameRoot());
        String seedsProp = System.getProperty("seeds", "1,2,3,4,5,6");
        String modsProp = System.getProperty("modules", "m0,m1,m2,m4");
        String botKind = System.getProperty("bot", "portfolio");
        boolean saveLogs = Boolean.parseBoolean(System.getProperty("saveLogs", "true"));
        List<Long> seeds = new ArrayList<>();
        for (String tok : seedsProp.split(",")) {
            tok = tok.trim();
            if (!tok.isEmpty()) seeds.add(Long.parseLong(tok));
        }
        List<String> modules = new ArrayList<>();
        for (String tok : modsProp.split(",")) {
            tok = tok.trim();
            if (!tok.isEmpty()) modules.add(tok);
        }
        com.hf4all.game.bot.BotFactory factory = "goal".equalsIgnoreCase(botKind)
                ? com.hf4all.game.bot.GoalBot::new
                : PortfolioBot::new;

        List<SeatKpi> all = new ArrayList<>();
        System.out.println("==============================================================================================================================");
        System.out.println(botKind.toUpperCase(Locale.ROOT) + " BOT BENCHMARK (7 cycles, " + String.join("+", modules) + "+futures, 2 seats)");
        System.out.println("Seed | P |  VP | Fac(Typ) | Bern(Lab) | OuterBernal(Zone,Dirt,AvgHyd) | Col | ColFree | GW/TW | Fut | Ref/Hard |   ms");
        System.out.println("------------------------------------------------------------------------------------------------------------------------------");

        for (long seed : seeds) {
            BotGame.Config cfg = new BotGame.Config(seed, 7, List.of("CW", "CY"),
                    modules, true, true, false, false);
            DecisionLog log = new DecisionLog(false);
            BotGame.Result res = BotGame.play(cfg, List.of(BotParams.defaults()), log, 80_000, factory);

            if (saveLogs) {
                Path dir = Path.of("target/portfolio-bench");
                Files.createDirectories(dir);
                log.writeTo(dir.resolve("seed-" + seed + ".log"));
            }

            GameState g = res.state();
            int[] colFreeBySeat = countColonistFreeActions(g);

            for (int pi = 0; pi < g.players.size(); pi++) {
                SeatKpi kpi = extractKpi(seed, pi, g, res, colFreeBySeat[pi]);
                all.add(kpi);
                String outerStr = kpi.hasOuterBernal
                        ? String.format(Locale.ROOT, "YES(%s,%d,%.1f)", kpi.outerZone, kpi.outerDirtsides, kpi.outerAvgHyd)
                        : "NO";
                String gwTw = (kpi.hasTw ? "TW" : kpi.hasGw ? "GW" : "-");
                System.out.printf(Locale.ROOT,
                        "%4d | %d | %3d |  %2d (%d)  |   %d (%d)   | %-29s |  %2d |   %3d   |  %-4s |  %d  |  %2d / %2d | %4d%n",
                        kpi.seed, kpi.seat, kpi.vp, kpi.factories, kpi.distinctTypes,
                        kpi.anchoredBernals, kpi.promotedBernals, outerStr,
                        kpi.colonies, kpi.colonistFreeOps, gwTw, kpi.futures,
                        kpi.refusals, kpi.hardViolations, kpi.millis);
            }
        }

        System.out.println("------------------------------------------------------------------------------------------------------------------------------");
        double n = Math.max(1, all.size());
        double avgVp = all.stream().mapToInt(SeatKpi::vp).average().orElse(0);
        double avgFac = all.stream().mapToInt(SeatKpi::factories).average().orElse(0);
        double avgTyp = all.stream().mapToInt(SeatKpi::distinctTypes).average().orElse(0);
        double avgBern = all.stream().mapToInt(SeatKpi::anchoredBernals).average().orElse(0);
        double avgLab = all.stream().mapToInt(SeatKpi::promotedBernals).average().orElse(0);
        double avgFree = all.stream().mapToInt(SeatKpi::colonistFreeOps).average().orElse(0);
        long facHit = all.stream().filter(SeatKpi::meetsFactoryKpi).count();
        long bernHit = all.stream().filter(SeatKpi::meetsBernalKpi).count();
        long outerHit = all.stream().filter(SeatKpi::hasOuterBernal).count();
        long totalHard = all.stream().mapToInt(SeatKpi::hardViolations).sum();

        System.out.printf(Locale.ROOT,
                "AVG (%d seats): VP=%.1f | Fac=%.2f (Types=%.2f) | Bern=%.2f (Labs=%.2f) | OuterBern=%d/%d | ColFree=%.1f | HardViol=%d%n",
                all.size(), avgVp, avgFac, avgTyp, avgBern, avgLab, outerHit, all.size(), avgFree, totalHard);
        System.out.printf(Locale.ROOT,
                "KPI HIT RATE: Factory(>=5 & >=3typ)=%d/%d (%.0f%%) | Bernal(2, >=1Lab, Outer>=3dirt>=3hyd)=%d/%d (%.0f%%)%n",
                facHit, all.size(), 100.0 * facHit / n, bernHit, all.size(), 100.0 * bernHit / n);
        System.out.println("==============================================================================================================================");
    }

    private static SeatKpi extractKpi(long seed, int pi, GameState g, BotGame.Result res, int colFree) {
        Player p = g.players.get(pi);
        GameMap map = GameData.get().map;
        int vp = 0;
        for (Score s : res.scores()) if (s.player == pi) vp = s.total;

        int factories = 0, colonies = 0;
        Set<String> specs = new HashSet<>();
        for (String sid : StateOps.siteIds(g)) {
            Site st = g.sites.get(sid);
            if (st == null || st.claim == null || st.claim != pi) continue;
            if (st.factory) {
                factories++;
                GameMap.Node n = map.node(sid);
                if (n != null && n.spec != null) specs.add(n.spec);
            }
            if (st.colony) colonies++;
        }

        int anchored = 0, promoted = 0;
        boolean hasOuter = false;
        String outerZone = "";
        int bestOuterDirtsides = 0;
        double bestOuterAvgHyd = 0.0;

        for (String bk : BernalStack.KEYS) {
            Stack bs = p.stacks.get(bk);
            if (bs == null || !BernalStack.isAnchored(bs)) continue;
            anchored++;
            boolean isLab = bs.cards.stream().anyMatch(c -> BernalStack.isBernalCard(c) && "p".equals(c.side));
            if (isLab) promoted++;
            String zone = map.zoneOf(bs.node);
            if (zone != null && OuterClusterPlanner.OUTER_ZONES.contains(zone)) {
                List<String> adj = map.adjacentSites(bs.node);
                int dirtFacs = 0;
                int waterSum = 0;
                for (String sid : adj) {
                    Site st = g.sites.get(sid);
                    if (st != null && st.factory && st.claim != null && st.claim == pi) {
                        dirtFacs++;
                        GameMap.Node sn = map.node(sid);
                        if (sn != null) waterSum += sn.water;
                    }
                }
                double avgH = dirtFacs > 0 ? (double) waterSum / dirtFacs : 0.0;
                if (!hasOuter || dirtFacs > bestOuterDirtsides || (dirtFacs == bestOuterDirtsides && avgH > bestOuterAvgHyd)) {
                    hasOuter = true;
                    outerZone = zone;
                    bestOuterDirtsides = dirtFacs;
                    bestOuterAvgHyd = avgH;
                }
            }
        }

        boolean hasGw = false, hasTw = false;
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null) continue;
            for (CardInst c : s.cards) {
                if (Isotope.isGw(c)) {
                    hasGw = true;
                    if ("p".equals(c.side)) hasTw = true;
                }
            }
        }

        int futures = p.stars == null ? 0 : p.stars.size();
        int refusals = res.log().refusals(pi);
        int hard = res.log().hardViolations(pi);

        return new SeatKpi(seed, pi, vp, factories, specs.size(), anchored, promoted,
                hasOuter, outerZone, bestOuterDirtsides, bestOuterAvgHyd,
                colonies, colFree, hasGw, hasTw, futures, refusals, hard, res.millis());
    }

    /** Counts colonist-assisted free actions / bonuses from the engine log (Prospector, Industrialist, Engineer, Miner). */
    private static int[] countColonistFreeActions(GameState g) {
        int[] counts = new int[g.players.size()];
        for (LogEntry e : g.log) {
            if (e.text == null) continue;
            String t = e.text.toLowerCase(Locale.ROOT);
            boolean colonistBonus = t.contains("2c1") || t.contains("free action")
                    || t.contains("engineer makes an extra") || t.contains("miner");
            if (!colonistBonus) continue;
            // Match player name prefix in engine log
            for (int pi = 0; pi < g.players.size(); pi++) {
                String pname = g.players.get(pi).name;
                if (pname != null && e.text.contains(pname)) {
                    counts[pi]++;
                    break;
                }
            }
        }
        return counts;
    }
}
