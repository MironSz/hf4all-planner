package com.hf4all.game.bot.tune;

import com.hf4all.game.bot.BotGame;
import com.hf4all.game.bot.BotParams;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.ToDoubleFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The searches of the {@link Optimizer} on fake games whose candidate VP is a known function of the parameters. */
class OptimizerTest {

    private static final long LIMIT = 600_000;
    private static final List<Long> SEEDS = List.of(1L, 2L, 3L, 4L);
    private final ParamSpace space = ParamSpace.bundled();

    /**
     * Games where the candidate scores {@code vp(params)} plus a noise of -1, 0 or +1 per game, drawn by the seed and the
     * seat (and with {@code paramNoise} by the parameters too: a change with no effect still moves J a little); the rivals 20.
     */
    private static final class Fake implements Evaluator.GameRunner {
        final ToDoubleFunction<BotParams> vp;
        final boolean paramNoise;
        /** Engine refusals of the candidate per game (none by default). */
        java.util.function.ToIntFunction<BotParams> refusals = p -> 0;
        int played;
        /** The driver dies when a round would take the games played past this. */
        int killAt = Integer.MAX_VALUE;
        Fake(ToDoubleFunction<BotParams> vp) { this(vp, false); }
        Fake(ToDoubleFunction<BotParams> vp, boolean paramNoise) { this.vp = vp; this.paramNoise = paramNoise; }

        @Override public List<GameMetrics> run(List<Evaluator.Job> jobs) {
            if (played + jobs.size() > killAt) throw new IllegalStateException("killed");
            List<GameMetrics> out = new ArrayList<>();
            for (Evaluator.Job j : jobs) {
                int noise = new Random(j.seed() * 7 + j.candidateSeat() + (paramNoise ? ParamSpace.hash(j.candidate()).hashCode() : 0)).nextInt(3) - 1;
                GameMetrics m = TuneTest.game(j.seed(), j.candidateSeat(), (int) Math.round(vp.applyAsDouble(j.candidate())) + noise, 20, ParamSpace.hash(j.candidate()));
                int r = refusals.applyAsInt(j.candidate());
                if (r > 0) {
                    List<Integer> rs = new ArrayList<>(List.of(0, 0, 0));
                    rs.set(j.candidateSeat(), r);
                    m = new GameMetrics(m.seed(), m.cycles(), m.modules(), m.futures(), m.candidateSeat(), m.commit(), m.poolHash(), m.paramsHash(), m.vp(),
                            m.homeBernalYear(), m.frozenTurns(), m.turns(), m.aquas(), m.factories(), m.colonies(), m.parades(), m.claims(), rs,
                            m.hardViolations(), m.softViolations(), m.routeSearches(), m.routeMillis(), m.commands(), m.millis(), m.truncated(), m.error());
                }
                out.add(m);
            }
            played += jobs.size();
            return out;
        }
    }

    private Optimizer optimizer(Fake fake, Path dir) {
        Evaluator ev = new Evaluator(fake, BotGame.Config.standard(0), dir.resolve("results.csv"), "c", LIMIT);
        return new Optimizer(ev, space, dir, SEEDS, List.of(BotParams.defaults()), new PrintStream(new ByteArrayOutputStream()));
    }

    @Test
    void theScreenRanksTheKeyThatMovesJ(@TempDir Path dir) {
        // weights.turn moves the VP by 40 per unit (0.1 -> -4, 0.4 -> +8); weights.aqua does nothing
        Fake fake = new Fake(p -> 20 + 40 * (p.weights.turn - 0.2));
        List<Optimizer.ScreenRow> rows = optimizer(fake, dir).screen(List.of("weights.aqua", "weights.turn"));
        assertEquals("weights.turn", rows.get(0).key());
        assertTrue(rows.get(0).deltaJ() > 5, "the moving key's |dJ| " + rows.get(0).deltaJ());
        assertEquals(0.0, rows.get(1).deltaJ(), 1e-9, "the idle key's J does not change");
        assertEquals(List.of("weights.turn"), Optimizer.topKeys(dir.resolve("screen.csv"), 1));
        assertEquals(List.of("weights.turn", "weights.aqua"), Optimizer.keys("top:2", dir, space));
    }

    @Test
    void aProbeWithEngineFaultsIsReportedNotRanked(@TempDir Path dir) {
        // any step of weights.risk makes the candidate refuse a command per game (J -100 each): the largest |dJ|, but a fault,
        // not an effect; weights.turn moves the VP a little, beyond the noise; weights.aqua does nothing
        Fake fake = new Fake(p -> 20 + 40 * (p.weights.turn - 0.2));
        fake.refusals = p -> Math.abs(p.weights.risk - 2.0) > 1e-9 ? 1 : 0;
        List<Optimizer.ScreenRow> rows = optimizer(fake, dir).screen(List.of("weights.risk", "weights.aqua", "weights.turn"));
        assertEquals(List.of("weights.turn", "weights.aqua", "weights.risk"), rows.stream().map(Optimizer.ScreenRow::key).toList());
        assertTrue(rows.get(0).significant(), "the moving key is significant: " + rows.get(0));
        assertTrue(!rows.get(1).significant(), "the idle key is within the noise: " + rows.get(1));
        Optimizer.ScreenRow risk = rows.get(2);
        assertEquals(1.0, risk.lowFaults(), 1e-9, "the faulty probes' faults per game are reported");
        assertEquals(1.0, risk.highFaults(), 1e-9);
        assertTrue(Double.isNaN(risk.deltaJ()), "no clean probe, no |dJ|: " + risk);
        assertEquals(List.of("weights.turn"), Optimizer.topKeys(dir.resolve("screen.csv"), 1));
    }

    @Test
    void aSearchStopsAtTheDeadlineAndResumes(@TempDir Path dir) {
        Fake fake = new Fake(p -> 20 + 30 * Math.min(p.weights.turn, 0.28));
        Optimizer.Outcome stopped = optimizer(fake, dir).deadline(0).ascent(List.of("weights.turn", "weights.aqua"), 1);
        assertEquals(0, stopped.trials(), "past the deadline no trial starts");
        assertEquals(SEEDS.size() * 3, fake.played, "only the parent's games were played");
        Optimizer.Outcome resumed = optimizer(fake, dir).ascent(List.of("weights.turn", "weights.aqua"), 1);
        assertEquals(0.28, resumed.best().weights.turn, 1e-9, "the next run does the work");
        Optimizer.Outcome es = optimizer(fake, dir).deadline(0).es(List.of("weights.turn"), 4, 0.3, 5, 3);
        assertEquals(0, es.generations(), "es stops before its first child too");
    }

    @Test
    void aNightStartedAgainGoesStraightToThePhaseItWasKilledIn(@TempDir Path dir) throws Exception {
        List<String> keys = List.of("weights.turn", "weights.aqua");
        Fake fake = new Fake(p -> 20 + 30 * Math.min(p.weights.turn, 0.28));
        optimizer(fake, dir).screen(keys);
        String screen = Files.readString(dir.resolve("screen.csv"));

        // killed in the ascent, after both trials of weights.turn: the second moved best.json
        fake.killAt = fake.played + 2 * SEEDS.size() * 3;
        assertThrows(IllegalStateException.class, () -> optimizer(fake, dir).ascent(keys, 1));
        assertEquals(0.28, BotParams.load(dir.resolve("best.json")).weights.turn, 1e-9);
        fake.killAt = Integer.MAX_VALUE;

        int before = fake.played;
        assertTrue(optimizer(fake, dir).screen(keys).isEmpty(), "the finished screen does not start again for the new best.json");
        assertEquals(before, fake.played, "and plays nothing");
        assertEquals(screen, Files.readString(dir.resolve("screen.csv")), "its ranking stays");

        Optimizer.Outcome resumed = optimizer(fake, dir).ascent(keys, 1);
        assertEquals(0.28, resumed.best().weights.turn, 1e-9);
        assertTrue(fake.played - before <= 2 * SEEDS.size() * 3, "only the trials of weights.aqua are left: " + (fake.played - before));

        // the es phase moves best.json too: neither finished phase starts again
        Fake better = new Fake(p -> 20 + 30 * Math.min(p.weights.turn, 0.28) + 50 * p.goodRocket.wNet);
        optimizer(better, dir).es(List.of("goodRocket.wNet"), 4, 0.3, 2, 2);
        int afterEs = better.played;
        String best = Files.readString(dir.resolve("best.json"));
        assertTrue(optimizer(better, dir).screen(keys).isEmpty());
        Optimizer.Outcome done = optimizer(better, dir).ascent(keys, 1);
        assertEquals(0, done.trials(), "the finished ascent has no trials");
        assertEquals(afterEs, better.played, "the parent comes from results.csv");
        assertEquals(best, Files.readString(dir.resolve("best.json")));
    }

    @Test
    void aNewPoolOrNewCodeStartsThePhasesAgain(@TempDir Path dir) {
        List<String> keys = List.of("weights.aqua");
        Fake fake = new Fake(p -> 20);
        optimizer(fake, dir).screen(keys);
        int before = fake.played;
        Evaluator newCode = new Evaluator(fake, BotGame.Config.standard(0), dir.resolve("results.csv"), "d", LIMIT);
        new Optimizer(newCode, space, dir, SEEDS, List.of(BotParams.defaults()), new PrintStream(new ByteArrayOutputStream())).screen(keys);
        assertTrue(fake.played > before, "the results of another commit are no result");
        before = fake.played;
        List<BotParams> pool = List.of(BotParams.defaults(), space.with(BotParams.defaults(), "weights.turn", 0.3));
        new Optimizer(newCode, space, dir, SEEDS, pool, new PrintStream(new ByteArrayOutputStream())).screen(keys);
        assertTrue(fake.played > before, "a new pool is a new screen");
    }

    @Test
    void ascentAcceptsAnImprovementAndRejectsNoise(@TempDir Path dir) throws Exception {
        // weights.turn: more is better up to its x1.4 step (+2.4 J); weights.aqua: a step costs 1 VP, within the per-game noise
        // (which also changes with the parameters' hash, so a lucky hash must not make a worse step look better)
        Fake fake = new Fake(p -> 20 + 30 * Math.min(p.weights.turn, 0.28) - (Math.abs(p.weights.aqua - 0.08) > 1e-9 ? 1 : 0), true);
        Optimizer.Outcome o = optimizer(fake, dir).ascent(List.of("weights.turn", "weights.aqua"), 1);
        assertEquals(0.28, o.best().weights.turn, 1e-9, "x1.4 accepted");
        assertEquals(0.08, o.best().weights.aqua, 1e-9, "a change within the noise is rejected");
        assertTrue(Files.exists(dir.resolve("best.json")));
        assertEquals(0.28, BotParams.load(dir.resolve("best.json")).weights.turn, 1e-9);
        List<String> log = Files.readAllLines(dir.resolve("generations.log"));
        assertTrue(log.stream().anyMatch(l -> l.contains("weights.turn") && l.contains("ACCEPTED")), String.join("\n", log));
        int before = fake.played;
        optimizer(fake, dir).ascent(List.of("weights.turn", "weights.aqua"), 1);
        assertEquals(before, fake.played, "a finished run replays nothing: the games come from results.csv");
    }

    @Test
    void esImprovesAQuadraticAndStopsOnStall(@TempDir Path dir) {
        // VP peaks at weights.turn = 0.6 and goodRocket.wNet = 0.4
        Fake fake = new Fake(p -> 40 - 100 * Math.pow(p.weights.turn - 0.6, 2) - 200 * Math.pow(p.goodRocket.wNet - 0.4, 2));
        Optimizer opt = optimizer(fake, dir);
        double start = 40 - 100 * Math.pow(0.2 - 0.6, 2) - 200 * Math.pow(0.2 - 0.4, 2);
        Optimizer.Outcome o = opt.es(List.of("weights.turn", "goodRocket.wNet"), 6, 0.3, 60, 4);
        assertTrue(o.stalled(), "stopped by the stall rule after " + o.generations() + " generations");
        assertTrue(o.generations() < 60);
        double end = 40 - 100 * Math.pow(o.best().weights.turn - 0.6, 2) - 200 * Math.pow(o.best().goodRocket.wNet - 0.4, 2);
        assertTrue(end > start + 5, "the objective rose from " + start + " to " + end);
        assertEquals(BotParams.defaults().weights.vp, o.best().weights.vp, "keys outside the search stay");
        TuneState st = TuneState.load(opt.stateFile("es"));
        assertEquals(o.generations(), st.generation());
        int before = fake.played;
        Optimizer.Outcome again = optimizer(fake, dir).es(List.of("weights.turn", "goodRocket.wNet"), 6, 0.3, 60, 4);
        assertEquals(before, fake.played, "the stalled run resumes as finished");
        assertEquals(o.generations(), again.generations());
    }

    @Test
    void theStateRoundTrips(@TempDir Path dir) {
        TuneState s = TuneState.fresh("es", "seeds=[1]", "abc", 1.5, 0.25, 0.3).withStep(3, 1).withGeneration(7, 0.2, 2, 1.25);
        s.save(dir.resolve("state.json"));
        assertEquals(s, TuneState.load(dir.resolve("state.json")));
        assertTrue(s.resumes("es", "seeds=[1]"));
        assertTrue(!s.resumes("ascent", "seeds=[1]") && !s.resumes("es", "seeds=[2]"));
        assertTrue(!s.finished() && s.done().finished());
        s.done().save(dir.resolve("state.json"));
        assertEquals(s.done(), TuneState.load(dir.resolve("state.json")));
    }
}
