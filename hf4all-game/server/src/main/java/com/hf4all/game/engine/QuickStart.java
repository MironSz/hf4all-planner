package com.hf4all.game.engine;

import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;

import java.util.ArrayList;
import java.util.List;

import static com.hf4all.game.engine.RuleError.check;

/**
 * The Quick Start variant (Appendix V1). The first Solar Cycle is a draft: for 12 years each player's
 * Turn is only taking the top card of a patent deck into the Hand (no bonus supports, no academia hand
 * limit; the Module card limits stay); no Operations, actions or events, the sunspot cube does not
 * trigger thresholds. Then a bonus round in player order: sell any Hand cards for 1 Aqua each to the
 * bottom of their decks. Then the first Seniority Disk is discarded and the core game starts with the
 * sunspot cube on the start slot (year 13). Players start with 0 Aquas.
 *
 * <p>{@code GameState.quickStart} holds the phase ("draft", "bonus") and is null otherwise, so a game
 * without the variant never carries it.
 */
public final class QuickStart {

    private QuickStart() {}

    public static final String DRAFT = "draft";
    public static final String BONUS = "bonus";
    /** Years of the draft: the first Solar Cycle. */
    public static final int DRAFT_YEARS = 12;
    /** The fewest Seniority Disks for the variant: the draft discards one, at least two cycles of play remain. */
    public static final int MIN_CYCLES = 3;

    private static CardDb cards() { return GameData.get().cards; }

    public static boolean active(GameState g) { return g.quickStart != null; }

    /** Set up a new game for the variant (V1b): the draft phase, 0 Aquas each. */
    static void setup(GameState g) {
        check(g.players.size() >= 2, "Quick Start is a competitive variant for 2 or more players (V1a).");
        check(g.config.cycles >= MIN_CYCLES, "Quick Start needs a game of at least " + MIN_CYCLES + " cycles: its draft takes the first one.");
        g.config.quickStart = true;
        g.quickStart = DRAFT;
        for (Player p : g.players) p.aquas = 0;
    }

    /** Why player {@code pi} may not take the top card of {@code deck} in the draft, or null when they may. */
    public static String draftBlock(GameState g, int pi, String deck) {
        if (!StateOps.patentDecks(g).contains(deck)) return "No such patent deck";
        List<String> d = g.decks.get(deck);
        if (d == null || d.isEmpty()) return "The deck is empty";
        return Operations.limitBlock(g.players.get(pi), deck);
    }

    /** The decks the current player may draft from. */
    public static List<String> draftable(GameState g) {
        List<String> out = new ArrayList<>();
        for (String d : StateOps.patentDecks(g)) if (draftBlock(g, g.current, d) == null) out.add(d);
        return out;
    }

    /** The draft Turn (V1c): take the top card of {@code deck} into the Hand; the Turn then ends. */
    public static void draft(GameState g, String deck) {
        check(DRAFT.equals(g.quickStart), "The Quick Start draft is over.");
        String why = draftBlock(g, g.current, deck);
        check(why == null, why);
        Player p = g.me();
        String id = g.decks.get(deck).remove(0);
        p.hand.add(id);
        Dice.log(g, p.name + " takes " + cards().def(id).front().name + " into the Hand (Quick Start draft).", p.idx, null);
        nextDraftTurn(g);
    }

    /** A draft Turn without a card: only when no deck can be drafted from. */
    public static void pass(GameState g) {
        check(DRAFT.equals(g.quickStart), "The Quick Start draft is over.");
        check(draftable(g).isEmpty(), "Take a card: a patent deck is still open to you.");
        Dice.log(g, g.me().name + " cannot take any card and passes (Quick Start draft).", g.current, null);
        nextDraftTurn(g);
    }

    private static void nextDraftTurn(GameState g) {
        g.rolls = new ArrayList<>();
        Integer next = StateOps.nextPlayer(g);
        if (next != null) { StateOps.beginTurn(g, next); return; }
        if (g.year < DRAFT_YEARS) {
            // The cube advances through the draft without triggering any threshold (no events, V1c).
            g.cyclePos = (g.cyclePos + 1) % 12;
            g.year++;
            Dice.log(g, "Year " + g.year + " begins (Quick Start draft).", null, "system");
        } else {
            // The last draft year: the cube is not moved (V1c); every player now has 12 cards.
            g.quickStart = BONUS;
            Dice.log(g, "The Quick Start draft ends. Bonus round: in player order, each player may sell Hand cards for 1 Aqua each.", null, "system");
        }
        StateOps.beginTurn(g, g.firstPlayer);
    }

    /** Why Hand card {@code handIdx} of the current player cannot be sold in the bonus round, or null. */
    public static String sellBlock(GameState g, int handIdx) {
        Player p = g.me();
        if (handIdx < 0 || handIdx >= p.hand.size()) return "No such card";
        return Operations.freeMarketBlock(cards().def(p.hand.get(handIdx)));
    }

    /** The bonus round (V1c): sell a Hand card for 1 Aqua, to the bottom of its deck. */
    public static void sell(GameState g, int handIdx) {
        check(BONUS.equals(g.quickStart), "Cards are sold for 1 Aqua only in the Quick Start bonus round.");
        String why = sellBlock(g, handIdx);
        check(why == null, why);
        Player p = g.me();
        String id = p.hand.remove(handIdx);
        StateOps.returnToDeck(g, id);
        p.aquas += 1;
        Dice.log(g, p.name + " sells " + cards().def(id).front().name + " for 1 Aqua (Quick Start bonus round).", p.idx, null);
    }

    /** The current player is done selling; after the last player the core game starts (V1c). */
    public static void done(GameState g) {
        check(BONUS.equals(g.quickStart), "There is no Quick Start bonus round now.");
        Dice.log(g, g.me().name + " ends the bonus round.", null, "system");
        g.rolls = new ArrayList<>();
        Integer next = StateOps.nextPlayer(g);
        if (next != null) { StateOps.beginTurn(g, next); return; }
        g.quickStart = null;
        g.seniority--;   // the first Seniority Disk is discarded (no assembly, no baton pass)
        g.cyclePos = 0;  // the sunspot cube is on the start slot
        g.year++;
        Dice.log(g, "Quick Start complete: the first Seniority Disk is discarded (" + g.seniority + " left). Year " + g.year + " begins.", null, "system");
        StateOps.beginTurn(g, g.firstPlayer);
    }
}
