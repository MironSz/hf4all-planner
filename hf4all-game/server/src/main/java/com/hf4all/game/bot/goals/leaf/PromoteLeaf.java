package com.hf4all.game.bot.goals.leaf;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.goals.ColonistUse;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Promotion;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * A promotion, the leaf {@code promote[card=UID, at=NODE]} (BOT-KONCEPCJA-3, section 3; 1A5): the card of ours with that uid turns
 * to its Purple-Side at a promotion Colony (or Lab) at {@code NODE}, our own (no opponent's permission is asked). A Colocated
 * Prospector with its free action unused promotes for free (2C1b; proposed with the Operation used too).
 * <pre>
 *   distance = 0 promoted, or at the place with the promotion possible; turns(1) while the card waits for its transport
 * </pre>
 */
public final class PromoteLeaf extends Leaf {

    public static final String NAME = "promote";

    public PromoteLeaf(Map<String, String> args, BotParams params) { super(NAME, args, params); }

    public static GoalFactory factory(BotParams params) { return factory(NAME, p -> p, p -> new PromoteLeaf(p, params)); }

    private int uid() { return Integer.parseInt(arg("card", "-1")); }

    /** The card of ours with this uid in a stack, or null. */
    private static CardInst card(Player p, int uid) {
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s != null) for (CardInst c : s.cards) if (c.uid != null && c.uid == uid) return c;
        }
        return null;
    }

    @Override public boolean satisfies(GameState g, int me, Map<String, String> p) {
        CardInst c = card(g.players.get(me), Integer.parseInt(p.getOrDefault("card", "-1")));
        return c != null && "p".equals(c.side);
    }

    /** The engine's promotion option of the card at the place (our own Colony or Lab, nothing blocking), or -1. */
    private int option(GameState g, int me) {
        if (g.current != me) return -1;
        List<Promotion.Opt> opts = Promotion.options(g);
        Player p = g.players.get(me);
        for (int i = 0; i < opts.size(); i++) {
            Promotion.Opt o = opts.get(i);
            CardInst c = p.stacks.get(o.key).cards.get(o.idx);
            if (c.uid != null && c.uid == uid() && o.node.equals(arg("at", null)) && o.block == null && o.owner == null) return i;
        }
        return -1;
    }

    @Override public double distance(GameState g, int me) { return satisfies(g, me, params()) || option(g, me) >= 0 ? 0 : cur.turns(1); }

    @Override public String status(GameState g, int me) { return "promote card " + uid() + " at " + arg("at", "?"); }

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        int i = ourTurn(g, me) ? option(g, me) : -1;
        if (i < 0) return out;
        boolean free = ColonistUse.freeProspector(g, me, arg("at", null));
        if (!free && g.turn.op != null) return out;
        CardInst c = card(g.players.get(me), uid());
        out.add(MacroAction.of(label("promote " + GameData.get().cards.def(c.id).front().name + " at " + GameData.get().map.name(arg("at", null)))
                + (free ? " (the Prospector's free action)" : ""), this, Cmd.of("ops.promote", i, null, free)));
        return tagAll(out);
    }
}
