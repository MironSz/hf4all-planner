package com.hf4all.game.bot.goals.leaf;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.goals.WriteOff;
import com.hf4all.game.model.GameState;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Giving a stack up, the leaf {@code write-off[stack=KEY, cards=only, uids=U,U]} (BOT-KONCEPCJA-3, section 3; {@link WriteOff}):
 * every card of stack {@code KEY} voluntarily decommissioned to the Hand (the Bernal card last), then the Suicide of our Crew
 * aboard when a Felony is possible (not with {@code cards=only}); {@code uids}: only these cards of the stack (a kit that waited
 * too long). The boosters decide when; only the stuck-ship goal asks a write-off that takes the Crew along (fragment 9: a write-off
 * is no ride home). Its distance is 0, so the boosters' distances and hand scores price it.
 */
public final class WriteOffLeaf extends Leaf {

    public static final String NAME = "write-off";

    public WriteOffLeaf(Map<String, String> args, BotParams params) { super(NAME, args, params); }

    public static GoalFactory factory(BotParams params) { return factory(NAME, p -> p, p -> new WriteOffLeaf(p, params)); }

    @Override public double distance(GameState g, int me) { return 0; }

    /** The {@code uids} parameter as a set, or null (every card of the stack). */
    private java.util.Set<Integer> uids() {
        String u = arg("uids", null);
        if (u == null) return null;
        java.util.Set<Integer> out = new java.util.HashSet<>();
        for (String x : u.split(",")) if (!x.isEmpty()) out.add(Integer.parseInt(x));
        return out;
    }

    @Override public String status(GameState g, int me) { return "write off " + params(); }

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        if (!ourTurn(g, me)) return out;
        String why = label("asked");
        MacroAction a = WriteOff.action(g, me, arg("stack", "rocket"), this, why, !"only".equals(arg("cards", null)), uids(),
                ctx == null ? java.util.Set.of() : ctx.reservedUids(g, me)); // change 265: never the cards a goal holds
        if (a != null) out.add(a);
        return tagAll(out);
    }
}
