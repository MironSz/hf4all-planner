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
        int played;
        Fake(ToDoubleFunction<BotParams> vp) { this(vp, false); }
        Fake(ToDoubleFunction<BotParams> vp, boolean paramNoise) { this.vp = vp; this.paramNoise = paramNoise; }

        @Override public List<GameMetrics> run(List<Evaluator.Job> jobs) {
            List<GameMetrics> out = new ArrayList<>();
            for (Evaluator.Job j : jobs) {
                int noise = new Random(j.seed() * 7 + j.candidateSeat() + (paramNoise ? ParamSpace.hash(j.candidate()).hashCode() : 0)).nextInt(3) - 1;
                out.add(TuneTest.game(j.seed(), j.candidateSeat(), (int) Math.round(vp.applyAsDouble(j.candidate())) + noise, 20, ParamSpace.hash(j.candidate())));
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
    void ascentAcceptsAnImprovementAndRejectsNoise(@TempDir Path dir) throws Exception {
        // weights.turn: more is better up to its x1.4 step (+2.4 J); weights.aqua: no effect, only the per-game noise changes
        Fake fake = new Fake(p -> 20 + 30 * Math.min(p.weights.turn, 0.28), true);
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
        // VP peaks at weights.turn = 0.6 and rocket.wNet = 0.4
        Fake fake = new Fake(p -> 40 - 100 * Math.pow(p.weights.turn - 0.6, 2) - 200 * Math.pow(p.rocket.wNet - 0.4, 2));
        Optimizer opt = optimizer(fake, dir);
        double start = 40 - 100 * Math.pow(0.2 - 0.6, 2) - 200 * Math.pow(0.2 - 0.4, 2);
        Optimizer.Outcome o = opt.es(List.of("weights.turn", "rocket.wNet"), 6, 0.3, 60, 4);
        assertTrue(o.stalled(), "stopped by the stall rule after " + o.generations() + " generations");
        assertTrue(o.generations() < 60);
        double end = 40 - 100 * Math.pow(o.best().weights.turn - 0.6, 2) - 200 * Math.pow(o.best().rocket.wNet - 0.4, 2);
        assertTrue(end > start + 5, "the objective rose from " + start + " to " + end);
        assertEquals(BotParams.defaults().weights.vp, o.best().weights.vp, "keys outside the search stay");
        TuneState st = TuneState.load(opt.stateFile());
        assertEquals(o.generations(), st.generation());
        int before = fake.played;
        Optimizer.Outcome again = optimizer(fake, dir).es(List.of("weights.turn", "rocket.wNet"), 6, 0.3, 60, 4);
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
    }
}
