package com.hf4all.game.bot;

import com.hf4all.game.util.Json;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * The bots' 2-seat test game replayed from its seed to the start of a year, its {@link com.hf4all.game.model.GameState} written as JSON for {@link ResumeGame}.
 * A replay gives the same game only with the code and parameters that played it. Args: seed, year, state.json, log file, optional params file.
 */
public final class DumpState {

    private DumpState() {}

    public static void main(String[] args) throws IOException {
        long seed = Long.parseLong(args[0]);
        int year = Integer.parseInt(args[1]);
        Path out = Path.of(args[2]);
        BotParams params = args.length > 4 ? BotParams.load(Path.of(args[4])) : BotParams.defaults();
        DecisionLog log = new DecisionLog(false);
        BotGame.Result r;
        try {
            r = BotGame.play(BotGame.Config.twoSeats(seed), List.of(params), log, 400_000, Long.MAX_VALUE, year, GoalBot::new);
        } finally {
            log.writeTo(Path.of(args[3]));
        }
        Files.writeString(out, Json.write(r.state()));
        System.out.println("stopped at year " + r.state().year + " (current seat " + r.state().current + "); state " + out.toAbsolutePath());
    }
}
