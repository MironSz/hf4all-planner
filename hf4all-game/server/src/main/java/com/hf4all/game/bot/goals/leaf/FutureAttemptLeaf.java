package com.hf4all.game.bot.goals.leaf;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.goals.FuturesGoal;
import com.hf4all.game.engine.Futures;
import com.hf4all.game.engine.Isobank;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The attempt of a Future, the leaf {@code future-attempt[future=KEY:IDX]} (BOT-KONCEPCJA-3, section 3; 1D): the Epic Hazard
 * Operation with FINAO for the Future card in stack KEY at IDX, while the engine reports its requirements met and the purse pays
 * the FINAO (an Uplift: 20 Aquas more). Satisfied once done; distance 0 (the Futures goal prices the VP).
 */
public final class FutureAttemptLeaf extends Leaf {

    public static final String NAME = "future-attempt";

    public FutureAttemptLeaf(Map<String, String> args, BotParams params) { super(NAME, args, params); }

    public static GoalFactory factory(BotParams params) { return factory(NAME, p -> p, p -> new FutureAttemptLeaf(p, params)); }

    /** The view of this Future, or null. */
    private Futures.View view(GameState g, int me) {
        for (Futures.View v : FuturesGoal.views(g, me)) if ((v.key + ":" + v.idx).equals(arg("future", ""))) return v;
        return null;
    }

    @Override public boolean satisfies(GameState g, int me, Map<String, String> p) {
        Futures.View v = new FutureAttemptLeaf(p, params).view(g, me);
        return v != null && v.done;
    }

    @Override public double distance(GameState g, int me) { return 0; }

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        if (!ourTurn(g, me) || g.turn.op != null) return out;
        Futures.View v = view(g, me);
        if (v == null || v.done || !v.ok || v.units == null || v.units.isEmpty()) return out;
        Player p = g.players.get(me);
        boolean uplift = "uplift".equals(v.name);
        // Change 202 (opening-03): FINAO always (EpicHazards); a roll only during War or at the end of the game when its money cannot be raised.
        if (uplift && p.aquas < 20) return out;
        com.hf4all.game.bot.EpicHazards.Choice choice = com.hf4all.game.bot.EpicHazards.choose(g, me, uplift && !Isobank.finaoInIsotopes(g) ? 20 : 0);
        if (choice == com.hf4all.game.bot.EpicHazards.Choice.WAIT) return out;
        boolean finao = choice == com.hf4all.game.bot.EpicHazards.Choice.PAY;
        Futures.Unit u = v.units.get(0);
        out.add(MacroAction.of(label("attempt the " + v.title + " (Epic Hazard" + (finao ? ", FINAO" : ", rolled") + ")"), this, Cmd.of("ops.epicFuture", v.key, v.idx, u.key(), u.idx(), finao)));
        return tagAll(out);
    }
}
