package com.hf4all.game.bot;

import com.hf4all.game.api.Rpc;
import com.hf4all.game.engine.RuleError;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Turn;
import com.hf4all.game.util.Json;

/**
 * Read-only helpers on copies of the game. A copy is used to ask the engine's validators and views for a player who is
 * not the current one, and to dry-run a command for its legality. Never for a command that rolls dice (a hazard, a belt,
 * a prospect, an anchoring with an Epic Hazard): the bot must not learn the RNG's answer before the real command.
 */
public final class Sim {

    private Sim() {}

    public static GameState copy(GameState g) { return Json.read(Json.write(g), GameState.class); }

    /** A copy in which {@code pi} is the current player with a fresh Turn, no move and no decision: the views then read for them. */
    public static GameState asCurrent(GameState g, int pi) {
        GameState c = copy(g);
        c.current = pi;
        c.turn = Turn.fresh();
        c.move = null;
        c.pending = null;
        return c;
    }

    /** Why the engine refuses the command on a copy of the game, or null when it accepts it. */
    public static String refusal(GameState g, Cmd c) {
        GameState cp = copy(g);
        try {
            Rpc.call(cp, c.cmd(), c.args());
            return null;
        } catch (RuleError e) {
            return e.getMessage();
        } catch (RuntimeException e) {
            return e.getClass().getSimpleName() + ": " + e.getMessage();
        }
    }

    /** The game after the command, on a copy (throws like the engine). */
    static GameState apply(GameState g, Cmd c) {
        GameState cp = copy(g);
        Rpc.call(cp, c.cmd(), c.args());
        return cp;
    }
}
