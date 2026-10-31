package com.hf4all.game.bot.goals.leaf;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.goals.RocketKit;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The Rocket figure on the map, the leaf {@code rocket-figure} (BOT-KONCEPCJA-3, section 3; the final scoring's Rocket VP): with no
 * Rocket of ours, the Crew standing in the Bank stack goes into a new Rocket there. Satisfied with a Rocket on the map; distance
 * 0 (the booster, the endgame, prices the VP).
 */
public final class RocketFigureLeaf extends Leaf {

    public static final String NAME = "rocket-figure";

    public RocketFigureLeaf(BotParams params) { super(NAME, Map.of(), params); }

    public static GoalFactory factory(BotParams params) { return factory(NAME, p -> Map.of(), p -> new RocketFigureLeaf(params)); }

    @Override public boolean satisfies(GameState g, int me, Map<String, String> p) { return g.players.get(me).stacks.rocket != null; }

    @Override public double distance(GameState g, int me) { return 0; }

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        Player p = g.players.get(me);
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        if (!ourTurn(g, me) || p.stacks.rocket != null || loc == null || !StateOps.bankNode(p).equals(loc.node())) return out;
        String bankKey = BernalStack.homeKey(p) != null ? BernalStack.homeKey(p) : "leo";
        if (bankKey.equals(loc.key())) out.add(MacroAction.of(label("the Rocket figure on the map (the Crew into a Rocket at the Bank)"), this,
                Cmd.of("actions.transfer", bankKey, "rocket", List.of(loc.idx()), 0, 0)));
        return tagAll(out);
    }
}
