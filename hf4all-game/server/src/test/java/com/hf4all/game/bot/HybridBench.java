package com.hf4all.game.bot;

import com.hf4all.game.Main;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.data.Rules;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.CardStats;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Colonists;
import com.hf4all.game.engine.FreighterStack;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Isotope;
import com.hf4all.game.engine.Promotion;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Score;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import com.hf4all.game.util.Json;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Multi-seed KPI benchmark runner for {@link HybridBot}.
 * Usage: {@code mvn -q -B test-compile exec:java -Dexec.classpathScope=test -Dexec.mainClass=com.hf4all.game.bot.HybridBench -Dexec.args="7 13 23 41"}
 */
public final class HybridBench {

    private static final Pattern CMD_LINE = Pattern.compile("^\\s+Y\\d+\\s+t\\d+\\s+P\\d+\\s+P(\\d+)\\s+>\\s+(\\S+)\\s+(.*)$");

    public static void main(String[] args) throws Exception {
        GameData.load(Main.gameRoot());
        if (args.length > 0 && "--info".equals(args[0])) {
            printHomeOrbitDiagnostics();
            return;
        }

        String botKind = "hybrid";
        Path paramsFile = null;
        Path jsonOut = null;
        Path dumpDefaults = null;
        Path normalizeIn = null;
        Path normalizeOut = null;
        int cycles = 7;
        int seatsCount = 3;
        int untilYear = Integer.MAX_VALUE;
        long timeLimitSec = 1500;
        boolean writeLogFile = true;
        boolean quiet = false;
        boolean withM4 = true;
        boolean noIsobank = true;
        boolean noPromotionImplants = true;
        List<Long> seeds = new ArrayList<>();
        Path historyDir = null;

        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            switch (a) {
                case "--bot" -> botKind = args[++i];
                case "--params" -> paramsFile = Path.of(args[++i]);
                case "--json-out" -> jsonOut = Path.of(args[++i]);
                case "--dump-defaults" -> dumpDefaults = Path.of(args[++i]);
                case "--normalize" -> { normalizeIn = Path.of(args[++i]); normalizeOut = Path.of(args[++i]); }
                case "--cycles" -> cycles = Integer.parseInt(args[++i]);
                case "--seats" -> seatsCount = Integer.parseInt(args[++i]);
                case "--until-year" -> untilYear = Integer.parseInt(args[++i]);
                case "--time-limit" -> timeLimitSec = Long.parseLong(args[++i]);
                case "--no-m4" -> { withM4 = false; noIsobank = false; noPromotionImplants = false; }
                case "--no-log-file" -> writeLogFile = false;
                case "--quiet" -> quiet = true;
                case "--history-dir" -> historyDir = Path.of(args[++i]);
                default -> {
                    if (!a.startsWith("-")) seeds.add(Long.parseLong(a));
                    else throw new IllegalArgumentException("Unknown option: " + a);
                }
            }
        }

        if (dumpDefaults != null) {
            BotParams bp = "goal".equalsIgnoreCase(botKind) ? BotParams.defaults() : HybridBot.hybridDefaults();
            if (dumpDefaults.getParent() != null) Files.createDirectories(dumpDefaults.getParent());
            Files.writeString(dumpDefaults, Json.GSON.toJson(bp), StandardCharsets.UTF_8);
            return;
        }
        if (normalizeIn != null && normalizeOut != null) {
            BotParams bp = BotParams.load(normalizeIn);
            if (normalizeOut.getParent() != null) Files.createDirectories(normalizeOut.getParent());
            Files.writeString(normalizeOut, Json.GSON.toJson(bp), StandardCharsets.UTF_8);
            return;
        }

        if (!quiet) printHomeOrbitDiagnostics();
        if (seeds.isEmpty()) seeds = List.of(7L, 13L, 23L, 41L);

        BotParams params = paramsFile != null ? BotParams.load(paramsFile) : BotParams.defaults();
        boolean exactParams = paramsFile != null;
        BotFactory factory = "goal".equalsIgnoreCase(botKind)
                ? GoalBot::new
                : (exactParams ? HybridBot::withExactParams : HybridBot::new);

        int totalTwIso = 0;
        int totalDirtLab = 0;
        int totalDirt = 0;
        int totalHomeLab = 0;
        int totalColPromo = 0;
        int totalFreeColActs = 0;
        int totalContracts = 0;
        int totalContractVp = 0;
        int totalDefaults = 0;
        int totalImplants = 0;
        int totalRefusals = 0;
        int totalHardViol = 0;
        int seedsWithTw = 0;
        int seedsWithDirtLab = 0;
        List<SeedSummary> summaries = new ArrayList<>();

        for (long seed : seeds) {
            InProcessRoutePlanner.clearSharedCache();
            DecisionLog log = new DecisionLog(false);
            List<String> crews = seatsCount == 2 ? List.of("CW", "CY") : List.of("CW", "CY", "CP");
            List<String> mods = withM4 ? List.of("m0", "m1", "m2", "m4") : List.of("m0", "m1", "m2");
            BotGame.Config cfg = new BotGame.Config(seed, cycles, crews, mods, true, true, noIsobank, noPromotionImplants);
            long deadline = timeLimitSec > 0 ? System.currentTimeMillis() + timeLimitSec * 1000L : Long.MAX_VALUE;
            BotGame.Result r;
            if (historyDir == null) r = BotGame.play(cfg, List.of(params), log, 200_000, deadline, untilYear, factory);
            else {
                // --history-dir DIR: the game's events, meta and stats.json (history.GameStats) in DIR/seed-<seed>; the Turn snapshots are dropped.
                Path dir = historyDir.resolve("seed-" + seed);
                var rec = com.hf4all.game.history.GameRecorder.of(dir, dir.getFileName().toString(), seed, botKind.toLowerCase(Locale.ROOT), params,
                        paramsFile == null ? null : paramsFile.toString(), null);
                GameData.load(com.hf4all.game.Main.gameRoot());
                List<com.hf4all.game.engine.StateOps.PlayerConfig> ps = new ArrayList<>();
                for (String c : cfg.crews()) ps.add(new com.hf4all.game.engine.StateOps.PlayerConfig(null, c, 0));
                var g0 = com.hf4all.game.engine.StateOps.newGame(cfg.seed(), cfg.cycles(), ps, cfg.modules(), false, cfg.futures(), null,
                        cfg.noPadExplosion(), cfg.noIsobank(), cfg.noPromotionImplants());
                r = BotGame.resume(g0, List.of(params), log, 200_000, deadline, untilYear, factory, rec);
                writeFutures(dir.resolve("futures.json"), r.state());
                Path turns = dir.resolve(com.hf4all.game.history.HistoryStore.TURNS);
                if (Files.isDirectory(turns)) try (var w = Files.walk(turns)) {
                    for (Path f : w.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(f);
                }
            }
            String logText;
            if (writeLogFile) {
                Path out = Path.of("target/bench-seed" + seed + ".log");
                log.writeTo(out);
                logText = Files.readString(out);
            } else {
                logText = String.join("\n", log.lines());
            }

            SeedSummary s = summarize(seed, r, log, logText);
            summaries.add(s);
            if (!quiet) printSummary(s);

            totalTwIso += s.sumOpTwIso;
            totalDirtLab += s.sumDirtLab;
            totalDirt += s.sumDirtB;
            totalHomeLab += s.sumHomeLab;
            totalColPromo += s.sumColPromo;
            totalFreeColActs += s.sumFreeColActs;
            totalContracts += s.sumContracts;
            totalContractVp += s.sumContractVp;
            totalDefaults += s.sumDefaults;
            totalImplants += s.sumImplants;
            totalRefusals += s.refusals;
            totalHardViol += s.hardViol;
            if (s.sumOpTwIso > 0) seedsWithTw++;
            if (s.sumDirtLab > 0) seedsWithDirtLab++;
        }

        if (jsonOut != null) {
            if (jsonOut.getParent() != null) Files.createDirectories(jsonOut.getParent());
            Map<String, Object> report = new java.util.LinkedHashMap<>();
            report.put("bot", botKind);
            report.put("cycles", cycles);
            report.put("seats", seatsCount);
            report.put("withM4", withM4);
            report.put("noIsobank", noIsobank);
            report.put("noPromotionImplants", noPromotionImplants);
            report.put("untilYear", untilYear == Integer.MAX_VALUE ? null : untilYear);
            report.put("seeds", summaries);
            Files.writeString(jsonOut, Json.GSON.toJson(report), StandardCharsets.UTF_8);
        }

        if (!quiet) {
            System.out.println(String.format(Locale.ROOT,
                    "%n=== AGGREGATE (%d seeds) ===%n  seedsWithOpTW+iso=%d/%d (total=%d) | seedsWithDirtLab=%d/%d (dirtB=%d, dirtLab=%d, homeLab=%d)%n  colPromo=%d | freeColActs=%d | contracts=%d (netVP=%d, defaults=%d, implants=%d) | refusals=%d | hardViol=%d",
                    seeds.size(), seedsWithTw, seeds.size(), totalTwIso,
                    seedsWithDirtLab, seeds.size(), totalDirt, totalDirtLab, totalHomeLab,
                    totalColPromo, totalFreeColActs, totalContracts, totalContractVp, totalDefaults, totalImplants, totalRefusals, totalHardViol));
            if (RouteStats.ON) System.out.println("\n=== ROUTE STATS ===\n" + RouteStats.report());
        }
    }

    private static void printHomeOrbitDiagnostics() {
        GameMap map = GameData.get().map;
        System.out.println("=== HomeOrbit Adjacency Diagnostics ===");
        for (Rules.HomeOrbit h : GameData.get().rules.homeOrbits) {
            List<String> sites = map.adjacentSites(h.node());
            System.out.println("  " + h.id() + " (" + h.name() + ") node=" + h.node() + " adjSites=" + sites);
        }
    }

    private record SeatKpi(
            int seat, String name, int vp, int aquas,
            int opTw, int opTwIso, int opGw, int gwInSpace,
            int homeB, int homeLab, int dirtB, int dirtLab, int dirtHyd,
            int colCount, int colPromo, int colonies, int freeColActs,
            int rocketBlk, int rocketPurp, int rocketDry, int rocketBestNet,
            int factories, String specs, int etCnt, int promoCnt, int freighters,
            int contracts, int contractVp, int contractDefaults, int implants) {}

    private record SeedSummary(
            long seed, long ms, int cmds, int refusals, int hardViol, int softViol,
            boolean truncated, int elevators,
            int sumOpTwIso, int sumDirtB, int sumDirtLab, int sumHomeLab, int sumColPromo, int sumFreeColActs,
            int sumContracts, int sumContractVp, int sumDefaults, int sumImplants,
            List<SeatKpi> seats) {}

    /** The size of an ops.etProduce command's 6th argument (the Engineers' extra productions), 0 when absent or unreadable. */
    /**
     * Q0 (docs/BOT-FUTURES-PLAN.md): every seat's Future cards at the end of the game - the Future, its VP, done (a star), ready, and the
     * requirement lines still unmet - into {@code file} (the near-miss table of {@code scripts/tune_games.py --futures}).
     */
    static void writeFutures(Path file, GameState g) {
        try {
            if (!com.hf4all.game.engine.Futures.enabled(g)) return;
            com.google.gson.JsonArray seats = new com.google.gson.JsonArray();
            for (int pi = 0; pi < g.players.size(); pi++) {
                com.google.gson.JsonObject seat = new com.google.gson.JsonObject();
                seat.addProperty("seat", pi);
                com.google.gson.JsonArray fs = new com.google.gson.JsonArray();
                for (var v : com.hf4all.game.bot.goals.FuturesGoal.views(g, pi)) {
                    com.google.gson.JsonObject f = new com.google.gson.JsonObject();
                    f.addProperty("future", v.name);
                    f.addProperty("card", v.card);
                    f.addProperty("stack", v.key);
                    f.addProperty("vp", v.vp);
                    f.addProperty("done", v.done);
                    f.addProperty("ok", v.ok);
                    com.google.gson.JsonArray unmet = new com.google.gson.JsonArray();
                    if (v.items != null) for (var it : v.items) if (!it.ok()) unmet.add(it.text());
                    f.add("unmet", unmet);
                    fs.add(f);
                }
                seat.add("futures", fs);
                seats.add(seat);
            }
            com.google.gson.JsonObject root = new com.google.gson.JsonObject();
            root.addProperty("year", g.year);
            root.add("seats", seats);
            Files.writeString(file, Json.GSON.toJson(root), StandardCharsets.UTF_8);
        } catch (RuntimeException | java.io.IOException e) {
            System.err.println("futures.json: " + e);
        }
    }

    static int engineerExtras(String args) {
        try {
            // the first JSON value only: a decision line may end with "  (reason)"
            var arr = com.google.gson.JsonParser.parseReader(new com.google.gson.stream.JsonReader(new java.io.StringReader(args.trim()))).getAsJsonArray();
            return arr.size() > 5 && arr.get(5).isJsonArray() ? arr.get(5).getAsJsonArray().size() : 0;
        } catch (RuntimeException e) {
            return 0;
        }
    }

    private static SeedSummary summarize(long seed, BotGame.Result r, DecisionLog log, String logText) {
        GameState g = r.state();
        GameMap map = GameData.get().map;
        int nSeats = g.players.size();
        int[] etCnt = new int[nSeats];
        int[] promoCnt = new int[nSeats];
        int[] freeColActs = new int[nSeats];

        for (String line : logText.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("~ ") && trimmed.contains("as a free action (2C1).")) {
                for (int pi = 0; pi < nSeats; pi++) {
                    if (trimmed.startsWith("~ " + g.players.get(pi).name + "'s ")) {
                        freeColActs[pi]++;
                        break;
                    }
                }
                continue;
            }
            Matcher m = CMD_LINE.matcher(line);
            if (!m.matches()) continue;
            int seat = Integer.parseInt(m.group(1));
            if (seat < 0 || seat >= nSeats) continue;
            String cmd = m.group(2);
            String args = m.group(3);
            if ("ops.etProduce".equals(cmd)) {
                etCnt[seat]++;
                // The Engineers' extra productions: the 6th argument, an array of hand indexes (the old substring parse
                // counted the closing bracket of "[]]" as one extra, so every ET counted twice and as a free action)
                int extraCount = engineerExtras(args);
                etCnt[seat] += extraCount;
                freeColActs[seat] += extraCount;
            } else if ("ops.promote".equals(cmd)) {
                promoCnt[seat]++;
            }
        }

        // Also count actual Engineer extra / free prospect / free industrialize from engine narrative lines if helpful:
        Map<Integer, Integer> vpMap = new HashMap<>();
        Map<Integer, Integer> colMap = new HashMap<>();
        Map<Integer, Integer> conVpMap = new HashMap<>();
        Map<Integer, Integer> defMap = new HashMap<>();
        for (Score s : r.scores()) {
            vpMap.put(s.player, s.total);
            colMap.put(s.player, s.colonies);
            int netCon = (s.contracts == null ? 0 : s.contracts) + (s.unfulfilled == null ? 0 : s.unfulfilled) + (s.defaultChit == null ? 0 : s.defaultChit);
            conVpMap.put(s.player, netCon);
            int def = ((s.unfulfilled != null && s.unfulfilled < 0) || (s.defaultChit != null && s.defaultChit < 0)) ? 1 : 0;
            defMap.put(s.player, def);
        }
        if (vpMap.isEmpty()) {
            for (int pi = 0; pi < nSeats; pi++) {
                Score live = com.hf4all.game.engine.Events.score(g, pi);
                vpMap.put(pi, live.total);
                colMap.put(pi, live.colonies);
                int netCon = (live.contracts == null ? 0 : live.contracts) + (live.unfulfilled == null ? 0 : live.unfulfilled) + (live.defaultChit == null ? 0 : live.defaultChit);
                conVpMap.put(pi, netCon);
                int def = ((live.unfulfilled != null && live.unfulfilled < 0) || (live.defaultChit != null && live.defaultChit < 0)) ? 1 : 0;
                defMap.put(pi, def);
            }
        }

        List<SeatKpi> seats = new ArrayList<>();
        int sumOpTwIso = 0, sumDirtB = 0, sumDirtLab = 0, sumHomeLab = 0, sumColPromo = 0, sumFreeColActs = 0;
        int sumContracts = 0, sumContractVp = 0, sumDefaults = 0, sumImplants = 0;

        for (int pi = 0; pi < nSeats; pi++) {
            Player p = g.players.get(pi);
            boolean pushed = StateOps.hasPowersat(g, p);
            int opTw = 0, opTwIso = 0, opGw = 0, gwInSpace = 0;
            int homeB = 0, homeLab = 0, dirtB = 0, dirtLab = 0, dirtHyd = 0;
            int colPromo = 0;
            int rocketBlk = 0, rocketPurp = 0, rocketDry = 0, rocketBestNet = 0;
            int freighters = 0;

            String homeKey = BernalStack.homeKey(p);
            if (homeKey != null) {
                homeB = 1;
                Stack hs = p.stacks.get(homeKey);
                int bi = BernalStack.indexOfCard(hs.cards);
                if (bi >= 0 && Promotion.isPromoted(hs.cards.get(bi))) homeLab = 1;
            }
            for (String bk : BernalStack.KEYS) {
                if (bk.equals(homeKey)) continue;
                Stack bs = p.stacks.get(bk);
                if (BernalStack.isAnchored(bs) && !BernalStack.isHomeOrbit(bs.node)) {
                    dirtB++;
                    int bi = BernalStack.indexOfCard(bs.cards);
                    if (bi >= 0 && Promotion.isPromoted(bs.cards.get(bi))) dirtLab++;
                    for (BernalStack.Dirtside d : BernalStack.dirtsidesOf(g, pi, bk)) {
                        dirtHyd += map.node(d.site()).water;
                    }
                }
            }

            if (p.stacks.freighter != null) freighters++;
            for (String key : StateOps.STACKS) {
                Stack st = p.stacks.get(key);
                if (st == null || "leo".equals(key)) continue;
                String node = StateOps.stackNode(p, key);
                String zone = map.zoneOf(node);
                Cards.Analysis an = Cards.analyze(st.cards, zone, pushed);
                int dryMass = Math.max(0, StateOps.cargoMass(p, key));
                int wMod = dryMass == 0 ? 0 : FuelTrack.weightClass(FuelTrack.massToStep(dryMass)).mod();
                boolean hasIso = FuelPump.isotopes(st) > 0 || FuelPump.freeGw(st);

                if ("rocket".equals(key)) rocketDry = dryMass;

                for (int i = 0; i < st.cards.size(); i++) {
                    CardInst c = st.cards.get(i);
                    if (c.crew != null) continue;
                    if (Colonists.isColonist(c) && Colonists.isPromoted(c)) colPromo++;
                    boolean op = Cards.operational(an, i);
                    if (Isotope.isGw(c)) {
                        gwInSpace++;
                        if (op && Promotion.isPromoted(c)) {
                            opTw++;
                            if (hasIso) opTwIso++;
                        } else if (op) {
                            opGw++;
                        }
                    }
                    if ("rocket".equals(key)) {
                        if ("b".equals(c.side) && !Colonists.isColonist(c)) rocketBlk++;
                        if ("p".equals(c.side) && !Colonists.isColonist(c)) rocketPurp++;
                        CardStats cs = an.st.get(i);
                        if (op && cs.thrust != null) {
                            rocketBestNet = Math.max(rocketBestNet, cs.thrust.t + wMod);
                        }
                    }
                }
            }

            int facts = 0;
            Set<String> specs = new TreeSet<>();
            int coloniesCount = colMap.getOrDefault(pi, 0);
            for (String sid : StateOps.siteIds(g)) {
                Site site = g.sites.get(sid);
                if (site == null || site.claim == null || site.claim != pi) continue;
                if (site.factory) {
                    facts++;
                    GameMap.Node n = map.node(sid);
                    if (n != null && n.spec != null) specs.add(n.spec);
                }
                if (coloniesCount == 0 && site.colony) coloniesCount++;
            }

            int contracts = p.enterprises == null ? 0 : p.enterprises.size();
            int contractVp = conVpMap.getOrDefault(pi, 0);
            int contractDef = defMap.getOrDefault(pi, 0);
            int implants = 0;
            for (Colonists.Held ch : Colonists.inPlay(p)) {
                implants += com.hf4all.game.engine.Augmentations.of(ch.card()).size();
            }

            SeatKpi kpi = new SeatKpi(
                    pi, p.name, vpMap.getOrDefault(pi, 0), p.aquas,
                    opTw, opTwIso, opGw, gwInSpace,
                    homeB, homeLab, dirtB, dirtLab, dirtHyd,
                    Colonists.count(p), colPromo, coloniesCount, freeColActs[pi],
                    rocketBlk, rocketPurp, rocketDry, rocketBestNet,
                    facts, String.join(",", specs), etCnt[pi], promoCnt[pi], freighters,
                    contracts, contractVp, contractDef, implants);
            seats.add(kpi);
            sumOpTwIso += opTwIso;
            sumDirtB += dirtB;
            sumDirtLab += dirtLab;
            sumHomeLab += homeLab;
            sumColPromo += colPromo;
            sumFreeColActs += freeColActs[pi];
            sumContracts += contracts;
            sumContractVp += contractVp;
            sumDefaults += contractDef;
            sumImplants += implants;
        }

        int elevators = g.elevators == null ? 0 : g.elevators.size();
        return new SeedSummary(
                seed, r.millis(), r.commands(), log.refusals(), log.hardViolations(), log.softViolations(),
                r.truncated(), elevators,
                sumOpTwIso, sumDirtB, sumDirtLab, sumHomeLab, sumColPromo, sumFreeColActs,
                sumContracts, sumContractVp, sumDefaults, sumImplants, seats);
    }

    private static void printSummary(SeedSummary s) {
        System.out.println(String.format(Locale.ROOT,
                "%n--- Seed %d | %dms | cmds=%d | ref=%d | hard=%d soft=%d | trunc=%s | elev=%d ---",
                s.seed, s.ms, s.cmds, s.refusals, s.hardViol, s.softViol, s.truncated, s.elevators));
        for (SeatKpi k : s.seats) {
            System.out.println(String.format(Locale.ROOT,
                    "  P%d %-26s VP=%2d Aq=%2d | TW=%d(iso=%d) GW=%d(sp=%d) | Home=%d(Lab=%d) Dirt=%d(Lab=%d,Hyd=%d) | Col=%d(p=%d) Colonies=%d Free=%d | Rkt(B=%d,P=%d,Dry=%d,Net=%d) | Fact=%d[%s] ET=%d Promo=%d Fr=%d | Con=%d(%+dVP,def=%d,imp=%d)",
                    k.seat, k.name, k.vp, k.aquas,
                    k.opTw, k.opTwIso, k.opGw, k.gwInSpace,
                    k.homeB, k.homeLab, k.dirtB, k.dirtLab, k.dirtHyd,
                    k.colCount, k.colPromo, k.colonies, k.freeColActs,
                    k.rocketBlk, k.rocketPurp, k.rocketDry, k.rocketBestNet,
                    k.factories, k.specs, k.etCnt, k.promoCnt, k.freighters,
                    k.contracts, k.contractVp, k.contractDefaults, k.implants));
        }
    }
}
