package com.hf4all.game.bot.goals.leaf;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * A Bernal constructed at the Home Bernal, the leaf {@code build-bernal[card=ID]} (BOT-KONCEPCJA-3, section 3; 2B1b): the Bernal
 * card {@code ID} from the Hand onto a free figure, for {@code BernalStack.BUILD_COST} Aquas. Its distance is 0: the booster's
 * distance scores it. Satisfied once the card has left the Hand.
 */
public final class BuildBernalLeaf extends Leaf {

    public static final String NAME = "build-bernal";

    public BuildBernalLeaf(Map<String, String> args, BotParams params) { super(NAME, args, params); }

    public static GoalFactory factory(BotParams params) { return factory(NAME, p -> p, p -> new BuildBernalLeaf(p, params)); }

    @Override public boolean satisfies(GameState g, int me, Map<String, String> p) { return p.get("card") != null && !g.players.get(me).hand.contains(p.get("card")); }

    @Override public double distance(GameState g, int me) { return 0; }

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        Player p = g.players.get(me);
        int bi = p.hand.indexOf(arg("card", ""));
        if (!ourTurn(g, me) || bi < 0 || p.aquas < BernalStack.BUILD_COST || BernalStack.freeFigures(p).isEmpty()) return out;
        out.add(MacroAction.of(label("construct the Bernal at the Home Bernal"), this, Cmd.of("actions.buildBernal", bi, BernalStack.freeFigures(p).get(0))));
        return tagAll(out);
    }
}
