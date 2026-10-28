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
        List<MacroAction> out = new ArrayList<>();
        for (LegalActions.Action a : LegalActions.list(g)) {
            Cmd c = a.cmd();
            boolean fundraise = c.cmd().equals("ops.fundraise") && c.str(0) == null;
            boolean sell = c.cmd().equals("ops.sellHand") && ctx.cardValue(g, me, g.players.get(me).hand.get(Integer.parseInt(c.str(0)))) <= 0; // never a card another goal needs
            if ((fundraise || sell) && out.size() < ctx.maxProposals()) out.add(MacroAction.of(fundraise ? "fundraise" : "sell hand " + c.str(0), this, c));
        }
        return out;
    }
}
