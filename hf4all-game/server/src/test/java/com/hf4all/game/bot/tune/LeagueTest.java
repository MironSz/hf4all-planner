package com.hf4all.game.bot.tune;

import com.hf4all.game.bot.BotGame;
import com.hf4all.game.bot.BotParams;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The pool, its rotation, the held-out gate, the installation of a candidate and the league file, on fake games. */
class LeagueTest {

    private static final long LIMIT = 600_000;

    /** Fake games: the candidate scores {@code vp}, a seat's VP is 20 for every rival; {@code refusals} for the candidate. */
    private static Evaluator.GameRunner fake(int vp, int refusals) {
        return jobs -> {
            List<GameMetrics> out = new ArrayList<>();
            for (Evaluator.Job j : jobs) {
                GameMetrics m = TuneTest.game(j.seed(), j.candidateSeat(), vp + (int) (j.seed() % 2), 20, ParamSpace.hash(j.candidate()));
                List<Integer> r = new ArrayList<>(m.refusals());
                r.set(j.candidateSeat(), refusals);
                out.add(new GameMetrics(m.seed(), m.cycles(), m.modules(), m.futures(), m.candidateSeat(), m.commit(), m.poolHash(), m.paramsHash(), m.vp(),
                        m.homeBernalYear(), m.frozenTurns(), m.turns(), m.aquas(), m.factories(), m.colonies(), m.parades(), m.claims(), r, m.hardViolations(),
                        m.softViolations(), m.routeSearches(), m.routeMillis(), m.commands(), m.millis(), m.truncated(), m.error()));
            }
            return out;
        };
    }

    private static Evaluator evaluator(Evaluator.GameRunner r, Path dir) {
        return new Evaluator(r, BotGame.Config.standard(0), dir.resolve("results.csv"), "c", LIMIT);
    }

    @Test
    void theRotationGivesEveryVersionEqualTurns() {
        ParamSpace space = ParamSpace.bundled();
        BotParams d = BotParams.defaults();
        List<BotParams> pool = List.of(d, space.with(d, "weights.turn", 0.3), space.with(d, "weights.turn", 0.4));
        for (long seed : List.of(7L, 8L, 9L)) {
            Map<String, Integer> count = new HashMap<>();
            for (int seat = 0; seat < 3; seat++)
                for (BotParams p : Evaluator.opponents(pool, seed, seat, 2)) count.merge(ParamSpace.hash(p), 1, Integer::sum);
            assertEquals(3, count.size(), "every version plays on seed " + seed);
            for (int c : count.values()) assertEquals(2, c, "twice per seed");
        }
        assertTrue(Evaluator.opponents(pool, 7, 0, 2).get(0) != Evaluator.opponents(pool, 8, 0, 2).get(0), "the seed shifts the rotation");
        assertEquals(List.of(d, d), Evaluator.opponents(List.of(d), 5, 2, 2));
    }

    @Test
    void theGatePassesAWinnerAndFailsALoserOrAFault(@TempDir Path dir) {
        BotParams d = BotParams.defaults();
        List<Long> seeds = League.heldOut();
        assertEquals(List.of(101L, 103L, 107L, 109L, 113L, 127L), seeds);
        League.Gate win = League.gate(evaluator(fake(22, 0), dir.resolve("a")), d, seeds, List.of(d));
        assertTrue(win.passed());
        assertEquals(18, win.games());
        assertEquals(3.0, win.margin(), 1e-9, "23 (odd seeds) against 20");
        assertFalse(League.gate(evaluator(fake(18, 0), dir.resolve("b")), d, seeds, List.of(d)).passed(), "a negative margin fails");
        League.Gate fault = League.gate(evaluator(fake(30, 1), dir.resolve("c")), d, seeds, List.of(d));
        assertFalse(fault.passed(), "a refusal fails whatever the margin");
        assertEquals(18, fault.faults());
    }

    @Test
    void installWritesTheNumbersAndKeepsTheFile() throws Exception {
        String file;
        try (InputStream in = BotParams.class.getResourceAsStream(BotParams.RESOURCE)) { file = new String(in.readAllBytes(), StandardCharsets.UTF_8); }
        ParamSpace space = ParamSpace.bundled();
        BotParams d = BotParams.defaults();
        BotParams c = space.with(space.with(space.with(d, "weights.turn", 0.35), "planner.stuckTurns", 5), "factoryNetwork.priority", 1.5);
        String out = League.install(file, c, space);
        assertEquals(ParamSpace.hash(c), ParamSpace.hash(BotParams.parse(out)));
        assertTrue(out.contains("\"turn\": 0.35,") && out.contains("\"stuckTurns\": 5,"), "the values in place");
        assertTrue(out.contains("\"_tune\"") && out.contains("\"_doc\""), "the docs and the ranges stay");
        assertEquals(file.lines().count(), out.lines().count(), "line for line");
        assertEquals(file, League.install(file, d, space), "the defaults change nothing");
        BotParams switched = BotParams.parse(d.toJson());
        switched.economy.sellSpareCards = false;
        assertThrows(IllegalStateException.class, () -> League.install(file, switched, space), "a switch is not written by the harness");
    }

    @Test
    void installWritesEveryKeyOfTheSpaceTableLeavesToo() throws Exception {
        String file;
        try (InputStream in = BotParams.class.getResourceAsStream(BotParams.RESOURCE)) { file = new String(in.readAllBytes(), StandardCharsets.UTF_8); }
        ParamSpace space = ParamSpace.bundled();
        BotParams d = BotParams.defaults();
        assertTrue(space.keys().contains("homeBernal.stageValue.kit"), "a table leaf is in the space");
        int moved = 0;
        for (String k : space.keys()) {
            ParamSpace.Range r = space.range(k);
            double v = space.get(d, k);
            double t = r.clamp(r.scale() == ParamSpace.Scale.INT ? v + 1 : v * 1.1);
            if (t == v) t = r.clamp(r.scale() == ParamSpace.Scale.INT ? v - 1 : v * 0.9);
            if (t == v) continue;
            BotParams c = space.with(d, k, t);
            String out = League.install(file, c, space);
            assertEquals(ParamSpace.hash(c), ParamSpace.hash(BotParams.parse(out)), k);
            assertEquals(file.lines().count(), out.lines().count(), k + ": line for line");
            moved++;
        }
        assertTrue(moved > 100, "the keys moved: " + moved);
        // every key moved at once, as an es child does
        java.util.Random rnd = new java.util.Random(1);
        for (int n = 0; n < 20; n++) {
            double[] u = space.encode(d);
            for (int i = 0; i < u.length; i++) u[i] = Math.max(0, Math.min(1, u[i] + 0.3 * rnd.nextGaussian()));
            BotParams c = space.decode(d, u);
            assertEquals(ParamSpace.hash(c), ParamSpace.hash(BotParams.parse(League.install(file, c, space))), "child " + n);
        }
    }

    @Test
    void theGateLeavesOutAGameARivalCrashed(@TempDir Path dir) {
        BotParams d = BotParams.defaults();
        Evaluator.GameRunner runner = jobs -> {
            List<GameMetrics> out = new ArrayList<>();
            for (Evaluator.Job j : jobs) {
                GameMetrics m = TuneTest.game(j.seed(), j.candidateSeat(), 22, 20, ParamSpace.hash(j.candidate()));
                out.add(j.seed() == 101L && j.candidateSeat() == 2 ? TuneTest.crashed(j.seed(), j.candidateSeat(), 0, ParamSpace.hash(j.candidate())) : m);
            }
            return out;
        };
        League.Gate g = League.gate(evaluator(runner, dir), d, League.heldOut(), List.of(d));
        assertEquals(17, g.games(), "the crashed game does not count");
        assertEquals(0, g.faults());
        assertEquals(2.0, g.margin(), 1e-9);
        assertTrue(g.passed());
    }

    @Test
    void thePoolAndTheLeagueFile(@TempDir Path dir) throws Exception {
        League league = new League(dir);
        assertEquals(1, league.pool().size(), "v0 is created");
        assertEquals(ParamSpace.hash(BotParams.defaults()), ParamSpace.hash(league.pool().get(0)));
        BotParams c = ParamSpace.bundled().with(BotParams.defaults(), "weights.turn", 0.3);
        assertEquals("v1", league.addToPool(c));
        league.recordPromotion("v1", c, new League.Gate(1.5, 0.5, 0, 18, true), "abc");
        String cross = league.crossPlay(evaluator(fake(21, 0), dir), List.of(101L));
        assertTrue(cross.contains("| v0 |") && cross.contains("| v1 |"), cross);
        String text = Files.readString(league.leagueFile());
        assertTrue(text.contains("| v1 | ") && text.contains("+1.50 +- 0.50"), "the promotion row survives the cross-play: " + text);
        league.crossPlay(evaluator(fake(21, 0), dir), List.of(101L));
        assertEquals(1, Files.readString(league.leagueFile()).split("## Cross-play", -1).length - 1, "the cross-play table is replaced, not repeated");
    }
}
