package com.hf4all.game.bot;

import com.hf4all.game.Main;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Events;
import com.hf4all.game.history.GameRecorder;
import com.hf4all.game.history.HistoryStore;
import com.hf4all.game.model.GameState;
import com.hf4all.game.util.Json;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * The current {@link GoalBot}s, with real commands, from a state written by {@link DumpState} or kept by the history store, to the start of a year.
 * They start with no memory of the game (stored plans and routes, stuck counters), so the first Turns may differ from the game that was dumped.
 * Args: state (a state.json file, or a history state id {@code GAME:TURN[.CMD]} / {@code GAME:final} under {@code -Dhistory.root}, default the
 * working directory), until year, log file, optional rng ({@code -} keeps the dumped one; another value rolls other dice from the same position),
 * optional params file, optional file for the state where it stopped.
 * {@code -Dhistory.dir=DIR} records the replay's history there ({@code -Dhistory.id}, default the directory's name, is its gameId).
 */
public final class ResumeGame {

    private ResumeGame() {}

    public static void main(String[] args) throws IOException {
        GameData.load(Main.gameRoot());
        GameState g;
        String from = args[0];
        if (!from.endsWith(".json") && from.contains(":")) {
            g = new HistoryStore(Path.of(System.getProperty("history.root", "."))).state(from);
        } else {
            g = Json.read(Files.readString(Path.of(from)), GameState.class);
        }
        int until = Integer.parseInt(args[1]);
        Path out = Path.of(args[2]);
        if (args.length > 3 && !"-".equals(args[3])) g.rng = Long.parseLong(args[3]);
        String paramsFile = args.length > 4 ? args[4] : null;
        BotParams params = paramsFile != null ? BotParams.load(Path.of(paramsFile)) : BotParams.defaults();
        DecisionLog log = new DecisionLog(false);
        GameRecorder rec = null;
        if (System.getProperty("history.dir") != null) {
            Path dir = Path.of(System.getProperty("history.dir"));
            rec = GameRecorder.of(dir, System.getProperty("history.id", dir.toAbsolutePath().getFileName().toString()), null, "goal", params, paramsFile, from);
        }
        BotGame.Result r;
        try {
            r = BotGame.resume(g, List.of(params), log, 400_000, Long.MAX_VALUE, until, GoalBot::new, rec);
        } finally {
            log.writeTo(out);
        }
        if (args.length > 5) Files.writeString(Path.of(args[5]), Json.write(r.state())); // FW: the state where it stopped, for a probe
        System.out.println("stopped at year " + r.state().year + ": " + r.commands() + " commands in " + r.millis() + " ms; log " + out.toAbsolutePath());
        for (int i = 0; i < r.state().players.size(); i++)
            System.out.println("  P" + i + " " + r.state().players.get(i).name + ": " + Events.score(r.state(), i).total + " VP");
    }
}
