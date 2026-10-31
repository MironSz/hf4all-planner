package com.hf4all.game.bot.goals.leaf;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.engine.Politics;
import com.hf4all.game.model.GameState;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Delegates in the Assembly (Module 0), the leaf {@code cubes} (BOT-KONCEPCJA-3, section 3): a Fundraise that elects a delegate
 * (our faction's ideology when it is electable, else the first electable one) while fewer than {@code n} of our delegates sit
 * - {@code n} is a boost parameter, the largest asked for. One instance. The politics decisions outside the Turn stay with the
 * decision tables ({@code OutOfTurn}).
 * <pre>
 *   distance = turns(1) x max(0, n - our delegates)
 * </pre>
 */
public final class CubesLeaf extends Leaf {

    public static final String NAME = "cubes";

    public CubesLeaf(BotParams params) { super(NAME, Map.of(), params); }

    public static GoalFactory factory(BotParams params) { return factory(NAME, p -> Map.of(), p -> new CubesLeaf(params)); }

    /** The delegates the boosters ask for: the largest {@code n}. */
    private int wanted() {
        int n = 0;
        for (Boost b : incoming) if (b.params().containsKey("n")) n = Math.max(n, Integer.parseInt(b.params().get("n")));
        return n;
    }

    @Override public boolean active(GameState g, int me) { return Politics.active(g); }

    @Override public double distance(GameState g, int me) { return cur.turns(1) * Math.max(0, wanted() - Politics.delegates(g, me)); }

    @Override public String status(GameState g, int me) { return Politics.delegates(g, me) + " of " + wanted() + " delegates"; }

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        if (!opFree(g, me) || Politics.delegates(g, me) >= wanted()) return out;
        List<String> el = Politics.electable(g, me);
        if (el.isEmpty()) return out;
        String own = Politics.factionIdeology(g.players.get(me));
        String pick = el.contains(own) ? own : el.get(0);
        out.add(MacroAction.of(label("Fundraise with a delegate into " + pick), this, Cmd.of("ops.fundraise", pick)));
        return tagAll(out);
    }
}
