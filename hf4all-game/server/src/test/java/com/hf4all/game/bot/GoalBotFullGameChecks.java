package com.hf4all.game.bot;

import com.hf4all.game.TestSupport;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The standard game with the standard goals to its end, about a quarter of an hour: deliberately outside {@code mvn test} by its name,
 * run before a commit that changes the bot: {@code mvn test -Dtest=GoalBotFullGameChecks}.
 */
class GoalBotFullGameChecks {

    @BeforeAll
    static void data() { TestSupport.data(); }

    @Test
    void standardGoalsPlayToTheEnd() {
        GoalBotTest.Standard s = GoalBotTest.standardGame(Integer.MAX_VALUE);
        assertNotNull(s.result().state().gameOver, "the game ended");
        List<String> vp = GoalBotTest.vpEvents(s.log());
        assertTrue(vp.stream().anyMatch(x -> x.contains("glory chit") || x.contains(" claims ")), "a glory chit or a Claim was taken: " + vp);
    }
}
