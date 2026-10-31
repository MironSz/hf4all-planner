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
 * Giving a stack up, the leaf {@code write-off[stack=KEY | crew=yes, cards=only, uids=U,U]} (BOT-KONCEPCJA-3, section 3; v2's
 * {@link WriteOff} actions): every card of stack {@code KEY} voluntarily decommissioned to the Hand (the Bernal card last),
 * then the Suicide of our Crew aboard when a Felony is possible (not with {@code cards=only}); {@code crew=yes}: the Crew alone
 * (Murder/Suicide where it stands, E7c: it returns to the Bank); {@code uids}: only these cards of the stack (a kit that waited too long). The boosters decide when (no route, stuck); its distance is
 * 0, so the boosters' distances and the planner's stuck bonus score it.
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
        MacroAction a = "yes".equals(arg("crew", null)) ? WriteOff.crewAction(g, me, this, why)
                : WriteOff.action(g, me, arg("stack", "rocket"), this, why, !"only".equals(arg("cards", null)), uids());
        if (a != null) out.add(a);
        return tagAll(out);
    }
}
