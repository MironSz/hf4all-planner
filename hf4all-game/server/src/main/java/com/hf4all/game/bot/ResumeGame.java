package com.hf4all.game.bot;

import com.hf4all.game.Main;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Events;
import com.hf4all.game.model.GameState;
import com.hf4all.game.util.Json;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * The current {@link GoalBot}s, with real commands, from a state written by {@link DumpState}, to the start of a year. They start with no memory of the game (stored plans and
 * routes, stuck counters), so the first Turns may differ from the game that was dumped. Args: state.json, until year, log file, optional rng ({@code -} keeps the
 * dumped one; another value rolls other dice from the same position), optional params file.
 */
public final class ResumeGame {

    private ResumeGame() {}

    public static void main(String[] args) throws IOException {
        GameData.load(Main.gameRoot());
        GameState g = Json.read(Files.readString(Path.of(args[0])), GameState.class);
        int until = Integer.parseInt(args[1]);
        Path out = Path.of(args[2]);
        if (args.length > 3 && !"-".equals(args[3])) g.rng = Long.parseLong(args[3]);
        BotParams params = args.length > 4 ? BotParams.load(Path.of(args[4])) : BotParams.defaults();
        DecisionLog log = new DecisionLog(false);
        BotGame.Result r;
        try {
            r = BotGame.resume(g, List.of(params), log, 400_000, Long.MAX_VALUE, until, GoalBot::new);
        } finally {
            log.writeTo(out);
        }
        if (args.length > 5) Files.writeString(Path.of(args[5]), Json.write(r.state())); // FW: the state where it stopped, for a probe
        System.out.println("stopped at year " + r.state().year + ": " + r.commands() + " commands in " + r.millis() + " ms; log " + out.toAbsolutePath());
        for (int i = 0; i < r.state().players.size(); i++)
            System.out.println("  P" + i + " " + r.state().players.get(i).name + ": " + Events.score(r.state(), i).total + " VP");
    }
}
