package com.hf4all.game.bot.tune;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotGame;
import com.hf4all.game.bot.BotParams;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The tuning harness: metrics, the objective, racing, the results cache and the determinism of a game. */
class TuneTest {

    private static final long LIMIT = 600_000;

    /** A hand-made 3-seat game: the candidate's VP on its seat, {@code opp} on the others. */
    static GameMetrics game(long seed, int seat, int vp, int opp, String hash) {
        List<Integer> vps = new ArrayList<>(List.of(opp, opp, opp));
        vps.set(seat, vp);
        List<String> hashes = new ArrayList<>(List.of("o", "o", "o"));
        hashes.set(seat, hash);
        List<Integer> zero = List.of(0, 0, 0);
        return new GameMetrics(seed, 7, List.of("m0", "m1", "m2"), true, seat, "c", "", hashes, vps,
                List.of(14, -1, 23), List.of(3, 4, 5), List.of(80, 80, 80), List.of(10, 2, 30), List.of(1, 0, 0), zero, List.of(2, 0, 1), List.of(2, 1, 1),
                zero, zero, zero, List.of(100L, 200L, 300L), List.of(1000L, 2000L, 3000L), 5000, 200_000, false, null);
    }

    @Test
    void aFailedGameIsATruncatedFault() {
        GameMetrics m = GameMetrics.failed(7, BotGame.Config.standard(0), 1, List.of("o", "c", "o"), 1_500_000, "killed after 1500 s");
        assertEquals(List.of(0, 0, 0), m.vp());
        assertEquals("c", m.candidateHash());
        assertTrue(m.truncated());
        assertEquals(1, Evaluator.faults(m), "a killed game is one fault");
        assertEquals(m, GameMetrics.fromJson(m.toJson()));
    }

    @Test
    void metricsRoundTripThroughJson() {
        GameMetrics m = game(7, 1, 20, 10, "abc");
        assertEquals(m, GameMetrics.fromJson(m.toJson()));
        assertEquals(m, GameMetrics.fromJson(m.withRun("x", "y").withRun("c", "").toJson()));
    }

    @Test
    void theObjectiveIsTheMarginPlusAbsoluteVpLessPenalties() {
        GameMetrics m = game(7, 0, 20, 10, "h");
        assertEquals(20 - 10 + 0.2 * 20, Evaluator.gameScore(m, LIMIT), 1e-9);
        List<Integer> vps = List.of(30, 20, 10);
        GameMetrics uneven = new GameMetrics(7, 7, m.modules(), true, 0, "c", "", m.paramsHash(), vps, m.homeBernalYear(), m.frozenTurns(), m.turns(), m.aquas(),
                m.factories(), m.colonies(), m.parades(), m.claims(), List.of(1, 5, 5), List.of(1, 0, 0), List.of(9, 9, 9), m.routeSearches(), m.routeMillis(),
                1, LIMIT + 120_000, false, null);
        // margin 30 - 15, lambda 6, one refusal and one hard hit of the candidate (the rivals' and the soft hits do not count), 2 minutes over
        assertEquals(15 + 6 - 200 - 2, Evaluator.gameScore(uneven, LIMIT), 1e-9);
        GameMetrics cut = new GameMetrics(7, 7, m.modules(), true, 0, "c", "", m.paramsHash(), m.vp(), m.homeBernalYear(), m.frozenTurns(), m.turns(), m.aquas(),
                m.factories(), m.colonies(), m.parades(), m.claims(), m.refusals(), m.hardViolations(), m.softViolations(), m.routeSearches(), m.routeMillis(),
                1, LIMIT, true, null);
        assertEquals(10 + 4 - 100, Evaluator.gameScore(cut, LIMIT), 1e-9, "a truncated game is a fault");
        double[] js = Evaluator.jAndSe(List.of(game(1, 0, 20, 10, "h"), game(2, 0, 10, 10, "h")), LIMIT);
        assertEquals((14 + 2) / 2.0, js[0], 1e-9);
        assertEquals(6.0, js[1], 1e-9, "SE = sd / sqrt(n) = (12 / sqrt 2) / sqrt 2");
    }

    /** A runner that plays nothing: the candidate scores {@code vp} plus a little seed noise, the rivals 20. */
    private static final class FakeRunner implements Evaluator.GameRunner {
        final int vp;
        int played;
        FakeRunner(int vp) { this.vp = vp; }

        @Override public List<GameMetrics> run(List<Evaluator.Job> jobs) {
            List<GameMetrics> out = new ArrayList<>();
            for (Evaluator.Job j : jobs) out.add(game(j.seed(), j.candidateSeat(), vp + (int) (j.seed() % 3), 20, ParamSpace.hash(j.candidate())));
            played += jobs.size();
            return out;
        }
    }

    @Test
    void racingDropsAClearlyWorseCandidateAfterTwelveGames(@TempDir Path dir) {
        List<Long> seeds = List.of(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L, 11L, 12L);
        BotParams d = BotParams.defaults();
        FakeRunner worse = new FakeRunner(5);
        Evaluator.Evaluation e = new Evaluator(worse, BotGame.Config.standard(0), dir.resolve("results.csv"), "c", LIMIT).evaluate(d, seeds, List.of(d), 4.0);
        assertTrue(e.dropped());
        assertEquals(12, e.games());
        assertEquals(12, worse.played);
        FakeRunner good = new FakeRunner(19);
        BotParams other = ParamSpace.bundled().with(d, "weights.turn", 0.3);
        Evaluator.Evaluation f = new Evaluator(good, BotGame.Config.standard(0), dir.resolve("results.csv"), "c", LIMIT).evaluate(other, seeds, List.of(d), 4.0);
        assertFalse(f.dropped(), "J " + f.j() + " is within 2 SE(diff) of the best");
        assertEquals(36, f.games(), "the full set: 12 seeds x 3 seats");
    }

    @Test
    void aGameIsNeverPlayedTwice(@TempDir Path dir) {
        BotParams d = BotParams.defaults();
        List<Long> seeds = List.of(3L, 5L);
        FakeRunner first = new FakeRunner(15);
        Evaluator.Evaluation a = new Evaluator(first, BotGame.Config.standard(0), dir.resolve("results.csv"), "c", LIMIT).evaluate(d, seeds, List.of(d), Double.NaN);
        assertEquals(6, first.played);
        FakeRunner second = new FakeRunner(99);
        Evaluator.Evaluation b = new Evaluator(second, BotGame.Config.standard(0), dir.resolve("results.csv"), "c", LIMIT).evaluate(d, seeds, List.of(d), Double.NaN);
        assertEquals(0, second.played, "every game comes from results.csv");
        assertEquals(a.metrics(), b.metrics(), "the CSV keeps every metric");
        FakeRunner newCommit = new FakeRunner(15);
        new Evaluator(newCommit, BotGame.Config.standard(0), dir.resolve("results.csv"), "d", LIMIT).evaluate(d, seeds, List.of(d), Double.NaN);
        assertEquals(6, newCommit.played, "results of another commit are not reused");
    }

    @Test
    void theSameGameTwiceGivesTheSameLog() {
        TestSupport.data();
        BotParams d = BotParams.defaults();
        // 2 cycles (24 years, ~1 min a game): without Futures, which always last 7 cycles (1E1)
        BotGame.Config two = new BotGame.Config(7, 2, BotGame.Config.standard(7).crews(), BotGame.Config.standard(7).modules(), false);
        TuneGame.Played a = TuneGame.run(7, d, 0, List.of(d, d), two, Long.MAX_VALUE / 4);
        TuneGame.Played b = TuneGame.run(7, d, 0, List.of(d, d), two, Long.MAX_VALUE / 4);
        int i = Tune.firstDifference(a.log(), b.log());
        assertEquals(-1, i, () -> "the logs differ at entry " + i + ":\n  " + a.log().lines().get(i) + "\n  " + b.log().lines().get(i));
        assertEquals(a.metrics().vp(), b.metrics().vp());
        assertEquals(a.metrics().frozenTurns(), b.metrics().frozenTurns());
        assertNotNull(a.metrics().commit());
        assertEquals(2, a.metrics().cycles());
        assertTrue(a.metrics().turns().get(0) > 0, "the Turns are counted");
    }
}
