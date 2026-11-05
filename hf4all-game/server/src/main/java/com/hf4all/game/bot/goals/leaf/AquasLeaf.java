package com.hf4all.game.bot.goals.leaf;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Money in the Bank, the leaf {@code aquas} (BOT-KONCEPCJA-3, section 3; v2's AquasGoal). One instance, standing in the goal
 * list with a small own importance (the never-wait rule stays in the planner): {@code aquas.priority} while fewer than
 * {@code aquas.comfort} Aquas are held, {@code priority x aquas.aboveFactor} above, 0 above comfort plus the open demands
 * (no hoarding: the boosters' importance alone then asks for money). The boosts carry the demand: {@code amount}
 * (the Aquas a booster needs in the Bank, summed over the boosters) and {@code by} (a deadline year, the nearest one shown).
 * <pre>
 *   distance = aquas(max(0, max(aquas.target, demand) - aquas - spareCardValue x min(spare cards, spareCardsValued)))
 * </pre>
 * A spare card is a sellable Hand card no goal values ({@link GoalContext#cardValue} 0), never a Bernal card; it counts as
 * {@code aquas.spareCardValue} Aquas: 3 at the sale less the Turn it takes and a margin. Proposals: the Fundraise, the research
 * to sell ({@link AcquireCardLeaf#researchToSell}) while below {@code aquas.comfort} or while a booster waits for more Aquas
 * than are held, the sale of a spare card.
 */
public final class AquasLeaf extends Leaf {

    public static final String NAME = "aquas";
    /** The label of the plain Fundraise proposal (a Turn of nothing else counts as frozen, {@code DecisionLog.frozenTurns}). */
    public static final String FUNDRAISE = "fundraise";

    private final int target;

    /** The standing instance with {@code aquas.target}. */
    public AquasLeaf(BotParams params) { this(params.aquas.target, params); }

    /** An instance with its own target (tests). */
    public AquasLeaf(int target, BotParams params) {
        super(NAME, Map.of(), params);
        this.target = target;
    }

    /** One instance whatever the boost's parameters: the amounts are summed. */
    public static GoalFactory factory(BotParams params) { return factory(NAME, p -> Map.of(), p -> new AquasLeaf(params)); }

    /** Every action that spends pays here: the purse below its target and the demands costs what this goal says. */
    @Override public boolean resource() { return true; }

    @Override public double importance(GameState g, int me) {
        int have = g.players.get(me).aquas;
        if (have < params.aquas.comfort) return params.aquas.priority;
        return have < params.aquas.comfort + demand() ? params.aquas.priority * params.aquas.aboveFactor : 0; // no hoarding: above comfort and the open demands
    }

    /** The Aquas the boosters ask for in the Bank, summed. */
    public int demand() {
        int d = 0;
        for (Boost b : incoming) if (b.params().containsKey("amount")) d += Integer.parseInt(b.params().get("amount"));
        return d;
    }

    /** Does a booster wait for more Aquas than are held? */
    boolean waits(GameState g, int me) {
        int have = g.players.get(me).aquas;
        for (Boost b : incoming) if (b.params().containsKey("amount") && Integer.parseInt(b.params().get("amount")) > have) return true;
        return false;
    }

    @Override public double distance(GameState g, int me) {
        int amount = Math.max(target, demand());
        return cur.aquas(Math.max(0, amount - g.players.get(me).aquas - params.aquas.spareCardValue * Math.min(spareCount(g, me, ctx), params.aquas.spareCardsValued)));
    }

    @Override public String status(GameState g, int me) {
        int by = Integer.MAX_VALUE;
        for (Boost b : incoming) if (b.params().containsKey("by")) by = Math.min(by, Integer.parseInt(b.params().get("by")));
        int d = demand();
        return d == 0 ? null : "asked for " + d + " Aquas" + (by == Integer.MAX_VALUE ? "" : " by Y" + by) + ", have " + g.players.get(me).aquas;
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

    /* ---------------------------------------------------------------- proposals */

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        // Built directly (no LegalActions dry runs: the planner refuses what the engine refuses).
        List<MacroAction> out = new ArrayList<>();
        if (!opFree(g, me)) return out;
        out.add(MacroAction.of(FUNDRAISE, this, Cmd.of("ops.fundraise", (Object) null)));
        if (g.players.get(me).aquas < params.aquas.comfort || waits(g, me)) out.addAll(AcquireCardLeaf.researchToSell(this, g, me, params, 2));
        List<String> hand = g.players.get(me).hand;
        for (int i : spareCards(g, me, ctx)) {
            if (out.size() >= ctx.maxProposals()) break;
            out.add(MacroAction.of("sell hand " + i + " (" + GameData.get().cards.def(hand.get(i)).front().name + ", spare)", this, Cmd.of("ops.sellHand", i).withEvidence(com.hf4all.game.bot.GoalPlanner.EV_DISCARDS, List.of(hand.get(i))))); // never a card another goal needs
        }
        return out; // its own proposals: the money serves every goal, none is credited with them
    }
}
