package com.hf4all.game.bot;

import com.hf4all.game.TestSupport;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Score;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * One full game of three bots in process (7 cycles, Modules 0, 1, 2, 4 and Futures): it must end with scores, no bot command may be
 * refused by the engine (every command passed the bot's own legality checks first), no hard invariant may be hit, and the decision
 * log must be readable. The log is written to target/ for inspection.
 */
class BotGameTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    @Test
    void threeBotsPlayAFullGame() {
        DecisionLog log = new DecisionLog();
        BotGame.Result r;
        try {
            r = BotGame.play(BotGame.Config.standard(7), java.util.List.of(BotParams.defaults()), log, 200_000);
        } finally {
            log.writeTo(Path.of("target", "bot-game-7.log"));
        }
        GameState g = r.state();
        assertNotNull(g.gameOver, "the game ended");
        assertEquals(3, r.scores().size());
        for (Score s : r.scores()) assertTrue(s.total > -50, "a plausible score for P" + s.player + ": " + s.total);
        assertEquals(0, log.hardViolations(), "no hard invariant was hit");
        assertEquals(0, log.refusals(), "no command was refused by the engine (see target/bot-game-7.log)");
        assertTrue(log.text().contains("project:"), "the log shows the project choices with their scores");
        assertTrue(log.text().contains("decision "), "the log shows the out-of-turn decisions");
        assertTrue(g.year >= 84, "7 cycles were played: year " + g.year);
    }
}
