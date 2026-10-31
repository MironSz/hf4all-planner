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
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;

import java.util.ArrayList;
import java.util.List;

/**
 * Keeps the Hand out of trouble: at most {@code hand.maxCardsYellowEven} patent cards before an Event Roll in the yellow
 * season (Budget Cuts, WNIOSKI 12) and fewer than 4 patents (the academia limit blocks research, I2a). Distance:
 * {@code aquas(3) x max(0, patents - maxCardsYellowEven)} when next year's Event Roll is a yellow one, plus {@code turns(1)}
 * with 4+ patents. It sells the card the goals value least (never a Bernal card, never a discard); a card some goal values
 * only at the academia limit. An action that makes the player academia-exempt (a Skunkworks source gained) scores the maximum
 * {@code +10}; an exempt player has no use for the goal (Budget Cuts still hit, the design accepts that).
 */
public final class HandHygieneGoal implements Goal {

    public static final String ID = "hand-hygiene";

    private final BotParams params;
    private final Currency cur;

    public HandHygieneGoal(BotParams params) {
        this.params = params;
        this.cur = new Currency(params);
    }

    @Override public String id() { return ID; }

    /** v2 adapter: layer 3 of the goal DAG (BOT-KONCEPCJA-3, section 8, fragment 1). */
    @Override public int layer() { return LEAF; }

    @Override public boolean active(GameState g, int me) { return !StateOps.academiaExempt(g, g.players.get(me)); }

    @Override public double importance(GameState g, int me) { return params.hand.priority; }

    /**
     * Our Turns after this one before the next yellow-season Event Roll (Budget Cuts), one a year: 0 when next year's space
     * has it, -1 when none comes within the cycle.
     */
    static int turnsBeforeBudgetCuts(GameState g) {
        var rules = GameData.get().rules;
        for (int d = 1; d <= 12; d++) {
            int pos = (g.cyclePos + d) % 12;
            if (rules.cycle.get(pos).event() && "yellow".equals(rules.seasonAt(pos))) return d - 1;
        }
        return -1;
    }

    /** Next year's Sunspot space has an Event Roll in the yellow season: Budget Cuts are possible. */
    static boolean budgetCutsNextYear(GameState g) {
        var rules = GameData.get().rules;
        int next = (g.cyclePos + 1) % 12;
        return rules.cycle.get(next).event() && "yellow".equals(rules.seasonAt(next));
    }

    @Override public double distance(GameState g, int me) {
        int patents = Contracts.patentHand(g.players.get(me));
        double d = 0;
        if (budgetCutsNextYear(g)) d += cur.aquas(3) * Math.max(0, patents - params.hand.maxCardsYellowEven);
        if (patents >= 4) d += cur.turns(1);
        return d;
    }

    @Override public double manualScore(GameState before, GameState after, MacroAction a, int me) {
        boolean was = StateOps.academiaExempt(before, before.players.get(me));
        boolean now = StateOps.academiaExempt(after, after.players.get(me));
        return !was && now ? 10 : 0;
    }

    @Override public String status(GameState g, int me) {
        double d = distance(g, me);
        return d > 0 ? Contracts.patentHand(g.players.get(me)) + " patents" + (budgetCutsNextYear(g) ? " before a yellow Event Roll" : "") + String.format(java.util.Locale.ROOT, " (distance %.2f)", d) : null;
    }

    /**
     * Sell the Hand card the goals value least (a spare one first); a valued card only when nothing else is left; never a Bernal
     * card, never a discard for nothing (Budget Cuts take one card of our choice anyway: a discard only loses it earlier).
     */
    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        if (g.current != me || g.move != null || g.pending != null || g.turn.op != null || distance(g, me) <= 0) return out;
        Player p = g.players.get(me);
        boolean opFree = g.turn.op == null;
        int best = -1;
        double bestValue = Double.MAX_VALUE;
        for (int i = 0; i < p.hand.size(); i++) {
            String id = p.hand.get(i);
            if (AquasGoal.neverSpare(id) || Operations.freeMarketBlock(GameData.get().cards.def(id)) != null) continue;
            double v = ctx == null ? 0 : ctx.cardValue(g, me, id);
            if (v < bestValue) { bestValue = v; best = i; }
        }
        if (best < 0) return out;
        // A card a goal needs goes only when nothing else is left and the academia limit blocks research (a Budget Cut takes one
        // card of our choice, and the goal that needs the card would pay more to get it back than a sale brings).
        if (bestValue > 0 && Contracts.patentHand(p) < 4) return out;
        String name = GameData.get().cards.def(p.hand.get(best)).front().name;
        if (opFree) out.add(MacroAction.of("sell " + name + " (hand hygiene)", this, Cmd.of("ops.sellHand", best)));
        return out;
    }
}
