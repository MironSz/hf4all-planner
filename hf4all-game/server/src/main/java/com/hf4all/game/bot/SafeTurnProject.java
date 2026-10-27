package com.hf4all.game.bot;

import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.Politics;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;

import java.util.List;

/**
 * The fallback: when no project has a legal step, the Turn is still spent usefully - the income Operation (Fundraise in
 * Module 0, Income otherwise), then the Turn ends. When a Fundraise would pay nothing (the Paleoconservative Directive
 * without glory chits) the Turn sells a spare card instead, or researches one for free to sell later (WNIOSKI 14's
 * research-and-sell, 1.9 Aquas a Turn). Its utility is the floor every other project must beat.
 */
final class SafeTurnProject implements Project {

    /** Patent decks whose cards sell for 3 and are of no use to the stage-1 projects, cheapest Mass first. */
    private static final List<String> SELL_DECKS = List.of("refinery", "robonaut", "thruster", "reactor", "radiator", "generator");

    @Override public String id() { return "safe-turn"; }

    @Override public DecisionLog.Candidate evaluate(Bot.Ctx ctx) {
        return new DecisionLog.Candidate(id(), 0.0, "Fundraise / Income + end the Turn");
    }

    @Override public Step step(Bot.Ctx ctx) {
        GameState g = ctx.g();
        if (g.turn.op != null) return Step.NOTHING;
        Player p = g.players.get(ctx.pi);
        if (g.assembly == null) return ctx.exec(Cmd.of("ops.income").labeled("safe turn")) ? Step.ACTED : Step.NOTHING;
        if (Politics.fundraiseIncome(g, ctx.pi) <= 0 && g.war == null) {
            // Nothing to gain from a Fundraise: sell a spare card, or research one to sell next time.
            int best = -1;
            for (int i = 0; i < p.hand.size(); i++) {
                String id = p.hand.get(i);
                if (Contracts.isContract(id) || Operations.freeMarketBlock(GameData.get().cards.def(id)) != null) continue;
                if (ctx.cardValue(id) <= 0) { best = i; break; }
            }
            if (best >= 0 && ctx.exec(Cmd.of("ops.sellHand", best).labeled("safe turn: sell a spare card (no Fundraise income)"))) return Step.ACTED;
            if (!Operations.solitaire(g) && Operations.canBid(g, ctx.pi) && Contracts.patentHand(p) < 3) {
                for (String deck : SELL_DECKS) {
                    if (!StateOps.patentDecks(g).contains(deck) || g.decks.get(deck) == null || g.decks.get(deck).isEmpty() || Operations.bidBlock(g, ctx.pi, deck) != null) continue;
                    if (ctx.exec(Cmd.of("ops.startAuction", deck).labeled("safe turn: research to sell (no Fundraise income)"))) return Step.WAITING;
                    break;
                }
            }
        }
        return ctx.exec(Cmd.of("ops.fundraise", (Object) null).labeled("safe turn")) ? Step.ACTED : Step.NOTHING;
    }
}
