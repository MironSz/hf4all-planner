package com.hf4all.game.bot;

import com.hf4all.game.TestSupport;
import com.hf4all.game.model.GameState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Three goal bots with one trivial goal (hold 30 Aquas) play the standard game to the end through the factory overload. */
class GoalBotTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    @Test
    void threeGoalBotsPlayAFullGame() {
        DecisionLog log = new DecisionLog();
        BotGame.Result r;
        try {
            r = BotGame.play(BotGame.Config.standard(7), List.of(BotParams.defaults()), log, 200_000,
                    (seat, params, routes, l) -> new GoalBot(seat, params, routes, l, List.of(new AquasGoal(30, params))));
        } finally {
            log.writeTo(Path.of("target", "goal-bot-game-7.log"));
        }
        GameState g = r.state();
        assertNotNull(g.gameOver, "the game ended");
        assertEquals(3, r.scores().size());
        assertEquals(0, log.refusals(), "no command was refused by the engine (see target/goal-bot-game-7.log)");
        assertEquals(0, log.hardViolations(), "no hard invariant was hit");
        String text = log.text();
        assertTrue(text.contains(" plan: "), "the plans are logged");
        assertTrue(text.contains("      ~ "), "the engine's log lines follow the commands");
        assertTrue(text.contains("plan memory"), "a stored plan is reused");
        assertTrue(g.year >= 84, "7 cycles were played: year " + g.year);
    }
}
