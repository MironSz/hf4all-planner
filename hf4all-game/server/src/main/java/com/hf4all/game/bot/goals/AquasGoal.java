package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.model.GameState;

import java.util.ArrayList;
import java.util.List;

/**
 * Money in the Bank: {@code aquas(max(0, target - aquas))} with {@code aquas.target} (30). The importance is {@code aquas.priority}
 * while fewer than {@code aquas.comfort} (15) Aquas are held, and drops drastically to {@code priority x aquas.aboveFactor}
 * above it: money is a means, the other goals spend it. Proposals: the Fundraise, the sale of a Hand card no goal values.
 */
public final class AquasGoal implements Goal {

    public static final String ID = "aquas";

    private final BotParams params;
    private final int target;
    private final Currency cur;

    /** The standard goal with {@code aquas.target}. */
    public AquasGoal(BotParams params) { this(params.aquas.target, params); }

    /** A goal with its own target (tests). */
    public AquasGoal(int target, BotParams params) {
        this.params = params;
        this.target = target;
        this.cur = new Currency(params);
    }

    @Override public String id() { return ID; }

    @Override public boolean active(GameState g, int me) { return true; }

    @Override public double importance(GameState g, int me) {
        return g.players.get(me).aquas < params.aquas.comfort ? params.aquas.priority : params.aquas.priority * params.aquas.aboveFactor;
    }

    @Override public double distance(GameState g, int me) { return cur.aquas(Math.max(0, target - g.players.get(me).aquas)); }

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        // Built directly (no LegalActions dry runs: the planner refuses what the engine refuses).
        List<MacroAction> out = new ArrayList<>();
        if (g.current != me || g.move != null || g.pending != null || g.turn.op != null) return out;
        out.add(MacroAction.of("fundraise", this, Cmd.of("ops.fundraise", (Object) null)));
        List<String> hand = g.players.get(me).hand;
        for (int i = 0; i < hand.size() && out.size() < ctx.maxProposals(); i++) {
            String id = hand.get(i);
            if (Contracts.isContract(id) || Operations.freeMarketBlock(GameData.get().cards.def(id)) != null) continue;
            if (ctx.cardValue(g, me, id) <= 0) out.add(MacroAction.of("sell hand " + i, this, Cmd.of("ops.sellHand", i))); // never a card another goal needs
        }
        return out;
    }
}
