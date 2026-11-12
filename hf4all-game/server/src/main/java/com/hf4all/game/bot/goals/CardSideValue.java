package com.hf4all.game.bot.goals;

import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.GameState;

/**
 * Change 313 (expansion-19, the user's rule of 2026-11-12): what a card is worth to us on each of its sides, so the next Factory is chosen by how
 * much making our cards on their Black-Sides betters them - a little for some cards, a lot for others (a light robonaut with ISRU 0 on its
 * Black-Side is worth very much). {@link TypePlan} sums {@link #upgradeGain} over our cards a Factory type makes.
 * <p>
 * A placeholder for now (the user's word): the valuation of a side is hard to get right, so {@link #value} returns the same for both sides and
 * every {@link #upgradeGain} is 0 - the place for the real function, its signature and its readers, is here.
 */
public final class CardSideValue {

    private CardSideValue() {}

    /** The card's worth to player {@code me} on {@code side} ("w" White, "b" Black) in VP-equivalents. Placeholder: 1 for any side the card has. */
    public static double value(GameState g, int me, String cardId, String side) {
        CardDb.CardDef def = GameData.get().cards.def(cardId);
        if (def == null || def.side(side) == null) return 0;
        return 1.0;
    }

    /** What making the card on its Black-Side gains over its White-Side: {@code value(b) - value(w)}, never below 0; 0 for a card with no Black-Side. */
    public static double upgradeGain(GameState g, int me, String cardId) {
        CardDb.CardDef def = GameData.get().cards.def(cardId);
        if (def == null || def.b == null || def.w == null) return 0;
        return Math.max(0, value(g, me, cardId, "b") - value(g, me, cardId, "w"));
    }
}
