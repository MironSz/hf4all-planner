package com.hf4all.game.bot.goals.leaf;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.goals.ColonistUse;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Anchoring a Bernal Stack, the leaf {@code anchor[stack=KEY, at=NODE]} (BOT-KONCEPCJA-3, section 3; 2B5): {@code ops.anchor}
 * without a push, as v2 anchored. A Colocated Industrialist with its free action unused anchors for free (2C1c): the
 * Operation stays free, and the anchoring is proposed with the Operation used too.
 * <pre>
 *   distance = 0 anchored there, or standing there with the anchoring possible; turns(1) while it waits for its transport
 * </pre>
 */
public final class AnchorLeaf extends Leaf {

    public static final String NAME = "anchor";

    public AnchorLeaf(Map<String, String> args, BotParams params) { super(NAME, args, params); }

    public static GoalFactory factory(BotParams params) { return factory(NAME, p -> p, p -> new AnchorLeaf(p, params)); }

    /** The anchor parameters. */
    public static Map<String, String> args(String stack, String at) { return Map.of("stack", stack, "at", at); }

    private String key() { return arg("stack", BernalStack.KALPANA); }

    @Override public boolean satisfies(GameState g, int me, Map<String, String> p) {
        Stack s = g.players.get(me).stacks.get(p.getOrDefault("stack", BernalStack.KALPANA));
        return BernalStack.isAnchored(s) && s.node.equals(p.get("at"));
    }

    /** The stack stands at the place and the engine would anchor it. */
    boolean ready(GameState g, int me) {
        Player p = g.players.get(me);
        Stack s = p.stacks.get(key());
        return s != null && s.node.equals(arg("at", null)) && BernalStack.anchorOpt(g, p, key(), false).ok;
    }

    @Override public double distance(GameState g, int me) { return satisfies(g, me, params()) || ready(g, me) ? 0 : cur.turns(1); }

    @Override public String status(GameState g, int me) { return "anchor the " + key() + " at " + arg("at", "?") + (ready(g, me) ? ": ready" : ": not there yet"); }

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        if (!ourTurn(g, me) || !ready(g, me)) return out;
        boolean free = ColonistUse.freeIndustrialist(g, me, arg("at", null));
        if (!free && g.turn.op != null) return out;
        String label = label("anchor the " + key() + " at " + GameData.get().map.name(arg("at", null))) + (free ? " (the Industrialist's free action)" : "");
        out.add(MacroAction.of(label, this, Cmd.of("ops.anchor", key(), Map.of(), free, false)));
        return tagAll(out);
    }
}
