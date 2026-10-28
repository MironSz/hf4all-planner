package com.hf4all.game.bot;

import com.hf4all.game.model.GameState;

import java.util.ArrayList;
import java.util.List;

/** A trivial test goal: hold {@code target} Aquas. Proposes the Fundraise and the sale of any sellable Hand card no other goal values. */
final class AquasGoal implements Goal {

    private final int target;
    private final Currency currency;

    AquasGoal(int target, BotParams params) {
        this.target = target;
        this.currency = new Currency(params);
    }

    @Override public String id() { return "aquas-" + target; }

    @Override public boolean active(GameState g, int me) { return true; }

    @Override public double importance(GameState g, int me) { return 1; }

    @Override public double distance(GameState g, int me) { return currency.aquas(Math.max(0, target - g.players.get(me).aquas)); }

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        // Built directly (no LegalActions dry runs: the planner refuses what the engine refuses).
        List<MacroAction> out = new ArrayList<>();
        if (g.current != me || g.move != null || g.pending != null || g.turn.op != null) return out;
        out.add(MacroAction.of("fundraise", this, Cmd.of("ops.fundraise", (Object) null)));
        List<String> hand = g.players.get(me).hand;
        for (int i = 0; i < hand.size() && out.size() < ctx.maxProposals(); i++) {
            String id = hand.get(i);
            if (com.hf4all.game.engine.Contracts.isContract(id) || com.hf4all.game.engine.Operations.freeMarketBlock(com.hf4all.game.data.GameData.get().cards.def(id)) != null) continue;
            if (ctx.cardValue(g, me, id) <= 0) out.add(MacroAction.of("sell hand " + i, this, Cmd.of("ops.sellHand", i))); // never a card another goal needs
        }
        return out;
    }
}
