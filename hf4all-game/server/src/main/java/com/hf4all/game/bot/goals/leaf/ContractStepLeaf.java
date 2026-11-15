package com.hf4all.game.bot.goals.leaf;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.model.GameState;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * CT-01: the announcement of the held contract's next destination step (4B4), or its fulfilment back at the Bank, a free action - the leaf
 * {@code contract-step} the contract goal boosts whenever the engine accepts the announcement where the card stands.
 * <pre>
 *   distance = turns(1) while an announcement is open, 0 otherwise
 * </pre>
 */
public final class ContractStepLeaf extends Leaf {

    public static final String NAME = "contract-step";

    public ContractStepLeaf(Map<String, String> args, BotParams params) { super(NAME, args, params); }

    public static GoalFactory factory(BotParams params) { return factory(NAME, p -> Map.of(), p -> new ContractStepLeaf(p, params)); }

    static Contracts.FulfillOpt open(GameState g, int me) {
        if (!ourTurn(g, me) || g.contracts == null) return null;
        for (Contracts.FulfillOpt f : Contracts.fulfillOptions(g, g.players.get(me))) if (f.ok()) return f;
        return null;
    }

    @Override public double distance(GameState g, int me) { return open(g, me) == null ? 0 : cur.turns(1); }

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        Contracts.FulfillOpt f = open(g, me);
        if (f == null) return out;
        String label = label("contract: announce step " + (f.step() + 1) + "/" + f.steps() + (f.reached() ? " (back at the Bank: fulfilled)" : ""));
        out.add(new MacroAction(label, this, ops -> {
            Contracts.FulfillOpt o = open(ops.state(), ops.me());
            return o != null && ops.exec(Cmd.of("contracts.fulfill", o.key(), o.idx()).labeled(label));
        }, (gg, pi) -> open(gg, pi) == null ? "no contract step to announce here" : null, Map.of()));
        return tagAll(out);
    }
}
