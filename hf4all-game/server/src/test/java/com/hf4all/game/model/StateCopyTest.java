package com.hf4all.game.model;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.Bot;
import com.hf4all.game.bot.BotGame;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.DecisionLog;
import com.hf4all.game.engine.DemoFactory;
import com.hf4all.game.engine.Scenarios;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;

class StateCopyTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    @Test
    void exactJsonParityAcrossCoreModulesAndScenarios() {
        GameState core = StateOps.newGame(7, 4, List.of(
                new StateOps.PlayerConfig("A", "CW", 0),
                new StateOps.PlayerConfig("B", "CY", 1)),
                null, false, false, null, false);
        assertExactCopy(core);

        GameState full = StateOps.newGame(17, 7, List.of(
                new StateOps.PlayerConfig("A", "CW", 0),
                new StateOps.PlayerConfig("B", "CY", 1),
                new StateOps.PlayerConfig("C", "CP", 0)),
                List.of("m0", "m1", "m2", "m4"), false, true, null, true);
        assertExactCopy(full);

        assertExactCopy(DemoFactory.build());
        for (Scenarios.Info sc : Scenarios.list()) {
            assertExactCopy(Scenarios.build(sc.id()));
        }

        BotGame.Result r = BotGame.play(BotGame.Config.standard(7), List.of(BotParams.defaults()),
                new DecisionLog(false), 30, Long.MAX_VALUE, 12, Bot::new);
        assertExactCopy(r.state());
    }

    @Test
    void mutatingCopyDoesNotAffectOriginal() {
        GameState g = StateOps.newGame(19, 7, List.of(
                new StateOps.PlayerConfig("A", "CW", 0),
                new StateOps.PlayerConfig("B", "CY", 1)),
                List.of("m0", "m1", "m2", "m4"), false, true, null, true);
        String originalJson = Json.write(g);

        GameState c = StateCopy.copy(g);
        assertNotSame(g, c);
        c.year += 5;
        c.players.get(0).aquas += 99;
        c.players.get(0).hand.add("CT044");
        c.players.get(0).stacks.leo.cards.get(0).glory = "M";
        c.decks.get("thruster").clear();
        c.assembly.delegates.get("freedom")[0] = 7;
        c.sites.put("90", new Site());
        if (c.contracts != null && !c.contracts.decks.isEmpty()) {
            c.contracts.decks.values().iterator().next().clear();
        }
        assertEquals(originalJson, Json.write(g));
    }

    private static void assertExactCopy(GameState g) {
        String expected = Json.write(g);
        GameState copied = StateCopy.copy(g);
        assertEquals(expected, Json.write(copied));
        if (g.players != null && !g.players.isEmpty()) {
            assertEquals(StateCopy.fingerprint(g.players.get(0).stacks), StateCopy.fingerprint(copied.players.get(0).stacks));
        }
    }
}
