package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Money in the Bank: {@code aquas(max(0, target - aquas - spareCardValue x min(spare cards, spareCardsValued)))} with
 * {@code aquas.target} (30). A spare card is a sellable Hand card no goal values ({@link GoalContext#cardValue} 0), never a
 * Bernal card; it counts as {@code aquas.spareCardValue} (1.5) Aquas: 3 at the sale ({@code economy.sellPrice}) less the Turn
 * the sale takes (a Fundraise forgone) and a margin - for at most {@code aquas.spareCardsValued} cards (one sale per Operation:
 * no hoarding).
 * So the cards a research brings are income (WNIOSKI: research and sell the bonus supports, about 2 Aquas a Turn against
 * the Fundraise's 1), and their sale beats a Fundraise too. The importance is {@code aquas.priority} while fewer than
 * {@code aquas.comfort} (15) Aquas are held, and drops drastically to {@code priority x aquas.aboveFactor} above it: money
 * is a means, the other goals spend it. Proposals: the Fundraise, the research to sell ({@link #researchToSell}) while below
 * {@code aquas.comfort} or while a goal waits for Aquas ({@link Goal#aquasShort}), the sale of a spare card.
 */
public final class AquasGoal implements Goal {

    public static final String ID = "aquas";
    /** The label of the plain Fundraise proposal (a Turn of nothing else counts as frozen, {@code DecisionLog.frozenTurns}). */
    public static final String FUNDRAISE = "fundraise";

    private final BotParams params;
    private final int target;
    private final Currency cur;
    private GoalContext ctx;

    /** The standard goal with {@code aquas.target}. */
    public AquasGoal(BotParams params) { this(params.aquas.target, params); }

    /** A goal with its own target (tests). */
    public AquasGoal(int target, BotParams params) {
        this.params = params;
        this.target = target;
        this.cur = new Currency(params);
    }

    @Override public String id() { return ID; }

    @Override public void begin(GoalContext ctx) { this.ctx = ctx; }

    @Override public boolean active(GameState g, int me) { return true; }

    @Override public double importance(GameState g, int me) {
        return g.players.get(me).aquas < params.aquas.comfort ? params.aquas.priority : params.aquas.priority * params.aquas.aboveFactor;
    }

    @Override public double distance(GameState g, int me) {
        return cur.aquas(Math.max(0, target - g.players.get(me).aquas - params.aquas.spareCardValue * Math.min(spareCount(g, me, ctx), params.aquas.spareCardsValued)));
    }

    /* ---------------------------------------------------------------- spare cards */

    /** A guard: a goal's card value that asks for the spare cards again (through a distance) sees none. */
    private static final ThreadLocal<Boolean> COUNTING = ThreadLocal.withInitial(() -> false);

    /** The Hand indices of the sellable cards no goal values (memoised per plan by the Hand). */
    @SuppressWarnings("unchecked")
    public static List<Integer> spareCards(GameState g, int me, GoalContext ctx) {
        if (COUNTING.get()) return List.of();
        Player p = g.players.get(me);
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        Object mk = List.of("spare", me, List.copyOf(p.hand), g.year, g.cyclePos);
        if (m != null && m.containsKey(mk)) return (List<Integer>) m.get(mk);
        List<Integer> out = new ArrayList<>();
        COUNTING.set(true);
        try {
            for (int i = 0; i < p.hand.size(); i++) {
                String id = p.hand.get(i);
                if (neverSpare(id) || Operations.freeMarketBlock(GameData.get().cards.def(id)) != null) continue;
                if (ctx == null || ctx.cardValue(g, me, id) <= 0) out.add(i);
            }
        } finally {
            COUNTING.set(false);
        }
        if (m != null) m.put(mk, out);
        return out;
    }

    public static int spareCount(GameState g, int me, GoalContext ctx) { return spareCards(g, me, ctx).size(); }

    /** A contract, or a Bernal card (a second Bernal is always worth more than its sale): never spare. */
    public static boolean neverSpare(String cardId) {
        return Contracts.isContract(cardId) || "bernal".equals(GameData.get().cards.deckOf(cardId));
    }

    /** Does some goal wait for Aquas ({@link Goal#aquasShort})? */
    static boolean someGoalWaits(GameState g, int me, GoalContext ctx) {
        if (ctx == null) return false;
        for (Goal goal : ctx.goals()) if (goal.active(g, me) && goal.aquasShort(g, me) > 0) return true;
        return false;
    }

    /* ---------------------------------------------------------------- proposals */

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        // Built directly (no LegalActions dry runs: the planner refuses what the engine refuses).
        List<MacroAction> out = new ArrayList<>();
        if (g.current != me || g.move != null || g.pending != null || g.turn.op != null) return out;
        out.add(MacroAction.of(FUNDRAISE, this, Cmd.of("ops.fundraise", (Object) null)));
        if (g.players.get(me).aquas < params.aquas.comfort || someGoalWaits(g, me, ctx)) out.addAll(researchToSell(this, g, me, ctx, params, 2));
        List<String> hand = g.players.get(me).hand;
        for (int i : spareCards(g, me, ctx)) {
            if (out.size() >= ctx.maxProposals()) break;
            out.add(MacroAction.of("sell hand " + i + " (" + GameData.get().cards.def(hand.get(i)).front().name + ", spare)", this, Cmd.of("ops.sellHand", i))); // never a card another goal needs
        }
        return out;
    }

    /** A deck whose top a research to sell may take: its top card and the bonus supports it brings (I2g). */
    public record SaleResearch(String deck, String top, int cards) {}

    /**
     * The decks whose research brings cards to sell, the most cards first: the top card must be sellable on the Free Market and
     * the research allowed (the academia limit, the Module card limits). Before a yellow-season Event Roll (Budget Cuts) the
     * Hand must be down to {@code hand.maxCardsYellowEven} by our last Turn before it: none whose cards could not all be sold
     * in the Turns left (one sale a Turn).
     */
    public static List<SaleResearch> saleResearches(GameState g, int me, BotParams params) {
        List<SaleResearch> out = new ArrayList<>();
        Player p = g.players.get(me);
        CardDb db = GameData.get().cards;
        for (String d : StateOps.patentDecks(g)) {
            List<String> deck = g.decks.get(d);
            if (deck == null || deck.isEmpty() || Operations.bidBlock(g, me, d) != null) continue;
            String top = deck.get(0);
            if (Operations.freeMarketBlock(db.def(top)) != null) continue;
            int cards = 1 + bonusCards(g, top);
            int turns = HandHygieneGoal.turnsBeforeBudgetCuts(g); // our Turns after this one before the roll
            if (turns >= 0 && Contracts.patentHand(p) + cards - turns > params.hand.maxCardsYellowEven) continue;
            out.add(new SaleResearch(d, top, cards));
        }
        out.sort(Comparator.comparingInt(SaleResearch::cards).reversed());
        return out;
    }

    /** The bonus supports a researched card brings (I2g): one from each support deck its requirements name, while it has cards. */
    static int bonusCards(GameState g, String cardId) {
        CardDb.CardSide f = GameData.get().cards.def(cardId).front();
        int n = 0;
        if (f.req != null && f.req.gen != null && !f.req.gen.isEmpty() && g.decks.get("generator") != null && !g.decks.get("generator").isEmpty()) n++;
        if (f.req != null && f.req.reactor != null && !f.req.reactor.isEmpty() && g.decks.get("reactor") != null && !g.decks.get("reactor").isEmpty()) n++;
        return n;
    }

    /**
     * "Research to sell": open a research auction for the top of a deck (opening bid 0) to sell the card and its bonus supports
     * on later Turns (a sale is an Operation too, D1b). A card some goal wants is kept: the goals' own values decide. Marked
     * as a research ({@link GoalPlanner#EV_RESEARCH}) for the planner's never-wait rule. At most {@code max}, the most cards first.
     */
    public static List<MacroAction> researchToSell(Goal source, GameState g, int me, GoalContext ctx, BotParams params, int max) {
        List<MacroAction> out = new ArrayList<>();
        if (g.current != me || g.move != null || g.pending != null || g.turn.op != null) return out;
        for (SaleResearch r : saleResearches(g, me, params)) {
            if (out.size() >= max) break;
            String name = GameData.get().cards.def(r.top()).front().name;
            String label = "research " + name + " to sell (" + r.cards() + (r.cards() == 1 ? " card" : " cards") + ")";
            out.add(MacroAction.of(label, source, Cmd.of("ops.startAuction", r.deck()).labeled(label).withEvidence(GoalPlanner.EV_RESEARCH, true)));
        }
        return out;
    }
}
