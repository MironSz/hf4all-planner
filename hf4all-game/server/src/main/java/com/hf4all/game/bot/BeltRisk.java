package com.hf4all.game.bot;

import com.hf4all.game.engine.CardStats;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.model.CardInst;

import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.IntUnaryOperator;

/**
 * The Belt Roll's risk to a stack (H10), shared by the {@link Simulator}'s risk record and the route choice: the share of the
 * six rolls whose severity exceeds the rad-hardness of at least one card (cards with the {@code beltImmune} ability excluded).
 */
public final class BeltRisk {

    private BeltRisk() {}

    /** The probability (0..1) that at least one card is lost, the severity of each roll given by {@code severityOfRoll}; the cards at risk go to {@code atRisk} (may be null). */
    public static double pFail(List<CardInst> cards, IntUnaryOperator severityOfRoll, Set<String> atRisk) {
        int failing = 0;
        for (int roll = 1; roll <= 6; roll++) {
            int sev = severityOfRoll.applyAsInt(roll);
            boolean any = false;
            for (CardInst c : cards) {
                CardStats st = Cards.stats(c);
                if (st.ab("beltImmune")) continue;
                if (st.radOr0() < sev) { any = true; if (atRisk != null) atRisk.add(st.name != null ? st.name : c.id); }
            }
            if (any) failing++;
        }
        return failing / 6.0;
    }

    /** The probability of a loss for a route whose worst Belt Roll severity (the planner's {@code worstRadRoll}, on a roll of 6) is {@code worst}. */
    public static double pFailOfWorst(List<CardInst> cards, int worst) {
        if (worst <= 0) return 0;
        return pFail(cards, roll -> worst - (6 - roll), null);
    }

    /**
     * Routes by their expected cost in {@code params.weights}: {@code turns x turn + P(belt loss) x risk + hazards x risk / 6}
     * (a Hazard is flown with FINAO, its cost is the purse, counted lightly), the cards of the stack deciding the belt risk.
     */
    public static Comparator<RoutePlan> riskAware(List<CardInst> cards, BotParams params) {
        BotParams.Weights w = params.weights;
        return Comparator.comparingDouble(r -> r.turns * w.turn + pFailOfWorst(cards, r.worstBelt) * w.risk + r.hazards * w.risk / 6);
    }

    /** The names of the cards a belt of this severity can take (for the logs). */
    public static Set<String> atRisk(List<CardInst> cards, IntUnaryOperator severityOfRoll) {
        Set<String> out = new TreeSet<>();
        pFail(cards, severityOfRoll, out);
        return out;
    }
}
