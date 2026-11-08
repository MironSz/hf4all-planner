package com.hf4all.game.bot;

import com.hf4all.game.TestSupport;
import com.hf4all.game.model.GameState;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A game dumped at the start of a year goes on from there, with real bots and real commands. */
class ResumeGameTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    @Test
    void aDumpedGameGoesOnFromItsYear(@TempDir Path dir) throws Exception {
        Path state = dir.resolve("y1.json"), dumpLog = dir.resolve("dump.log"), resumeLog = dir.resolve("resume.log");
        DumpState.main(new String[] {"7", "1", state.toString(), dumpLog.toString()});
        GameState dumped = Json.read(Files.readString(state), GameState.class);
        assertEquals(1, dumped.year);
        assertEquals(2, dumped.players.size());

        ResumeGame.main(new String[] {state.toString(), "2", resumeLog.toString()});
        String log = Files.readString(resumeLog);
        assertTrue(log.contains("== Y1 "), "the bots played year 1");
        assertTrue(!log.contains("== Y0 "), "and not year 0 again");
        assertTrue(log.contains(" 0 refusals"), "no command was refused: " + log.substring(Math.max(0, log.length() - 200)));
    }
}
