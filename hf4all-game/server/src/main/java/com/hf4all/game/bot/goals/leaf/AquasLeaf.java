package com.hf4all.game.bot.goals.leaf;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.Politics;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Money in the Bank, the leaf {@code aquas} (BOT-KONCEPCJA-3, section 3; v2's AquasGoal). One instance, standing in the goal
 * list with the constant own importance {@code aquas.priority} (the never-wait rule stays in the planner): what a full purse
 * does not care about comes from the distance's curve ({@link Currency#worth}), which is flat there. The boosts carry the demand:
 * {@code amount} (the Aquas a booster needs in the Bank, summed over the boosters) and {@code by} (a deadline year, the nearest one shown).
 * <pre>
 *   free     = aquas - demand + spareCardValue x min(spare cards, spareCardsValued)
 *   distance = max(0, worth(aquas.target) - worth(free))
 * </pre>
 * Spending on what a served goal asked for pays that ask ({@link #distanceAfter}), spending on anything else eats into the free purse.
 * A spare card is a sellable Hand card no goal values ({@link GoalContext#cardValue} 0), never a Bernal card; it counts as
 * {@code aquas.spareCardValue} Aquas: 3 at the sale less the Turn it takes and a margin. Proposals: the Fundraise, the research
 * to sell ({@link AcquireCardLeaf#researchToSell}) while below {@code aquas.high} or while a booster waits for more Aquas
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

    @Override public double importance(GameState g, int me) { return params.aquas.priority; }

    /** The Aquas the boosters ask for in the Bank, summed. */
    public int demand() {
        int d = 0;
        for (Boost b : incoming) if (b.params().containsKey("amount")) d += Integer.parseInt(b.params().get("amount"));
        return d;
    }

    /**
     * The Aquas in the Bank no goal but {@code except} asked for ({@link #demand}), at least 0: what a boost for room in the Hand or for a rocket kit may
     * spend (changes 69-71: seed 41 P1 Y25-Y48, 2026-11-07, the Bernal in LEO waited 23 years for 7 Aquas of fuel while they went to such boosts).
     */
    public static int free(GameState g, int me, GoalContext ctx, com.hf4all.game.bot.Goal except) {
        int asked = 0;
        if (ctx != null) for (com.hf4all.game.bot.Goal goal : ctx.goals())
            if (goal instanceof AquasLeaf a) {
                int d = 0;
                for (Boost b : a.incoming) if (b.params().containsKey("amount") && (except == null || !b.from().toString().equals(except.id()))) d += Integer.parseInt(b.params().get("amount"));
                asked = Math.max(asked, d);
            }
        return Math.max(0, g.players.get(me).aquas - asked);
    }

    /** Does a booster wait for more Aquas than are held? */
    boolean waits(GameState g, int me) {
        int have = g.players.get(me).aquas;
        for (Boost b : incoming) if (b.params().containsKey("amount") && Integer.parseInt(b.params().get("amount")) > have) return true;
        return false;
    }

    @Override public double distance(GameState g, int me) {
        return distance(g, me, demand());
    }

    private double distance(GameState g, int me, int demand) {
        double free = g.players.get(me).aquas - demand + params.aquas.spareCardValue * Math.min(spareCount(g, me, ctx), params.aquas.spareCardsValued);
        boolean home = BernalStack.hasHome(g.players.get(me));
        return Math.max(0, cur.worth(target, home) - cur.worth(free, home));
    }

    /** Aquas spent on what the served goals asked for pay their ask: they were never free, so they cost nothing here. */
    @Override public double distanceAfter(GameState before, GameState after, int me, Set<String> served) {
        int asked = 0;
        for (Boost b : incoming) if (b.params().containsKey("amount") && served.contains(b.from().toString())) asked += Integer.parseInt(b.params().get("amount"));
        int spent = Math.max(0, before.players.get(me).aquas - after.players.get(me).aquas);
        return distance(after, me, demand() - Math.min(asked, spent));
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
        // A Fundraise that pays nothing (the Paleoconservative Directive without glory chits, O5b) is no income: the Turn goes to a sale or
        // a research to sell instead (seed 23, 2026-11-05: 43 such Fundraises in the game).
        boolean pays = Politics.fundraiseIncome(g, me) > 0 || g.war != null;
        if (pays) out.add(MacroAction.of(FUNDRAISE, this, Cmd.of("ops.fundraise", (Object) null)));
        if (!pays || g.players.get(me).aquas < params.aquas.high(BernalStack.hasHome(g.players.get(me))) || waits(g, me)) out.addAll(AcquireCardLeaf.researchToSell(this, g, me, params, 2));
        List<String> hand = g.players.get(me).hand;
        List<Integer> spare = spareCards(g, me, ctx);
        for (int i : spare) {
            if (out.size() >= ctx.maxProposals()) break;
            out.add(MacroAction.of("sell hand " + i + " (" + GameData.get().cards.def(hand.get(i)).front().name + ", spare)", this, Cmd.of("ops.sellHand", i).withEvidence(com.hf4all.game.bot.GoalPlanner.EV_DISCARDS, List.of(hand.get(i))))); // never a card another goal needs
        }
        // No research to sell either: the engine's bid limit, or our own Hand budget before the budget cuts (change 83, seed 67 P1 Y22-Y50:
        // Paleoconservative, no glory, 0 Aquas, a research allowed by the engine but over the Hand budget - 28 years of "nothing").
        int least = poorIncome(g, me) && spare.isEmpty() && (!Operations.canBid(g, me) || AcquireCardLeaf.saleResearches(g, me, params).isEmpty()) && waits(g, me) ? leastValued(g, me, ctx) : -1;
        if (least >= 0) out.add(MacroAction.of("sell hand " + least + " (" + GameData.get().cards.def(hand.get(least)).front().name + ", least valued: no income)", this,
                Cmd.of("ops.sellHand", least).withEvidence(com.hf4all.game.bot.GoalPlanner.EV_DISCARDS, List.of(hand.get(least)))));
        return out; // its own proposals: the money serves every goal, none is credited with them
    }

    /**
     * Change 93: a Fundraise of at most 1 Aqua (the usual one; 0 under the Paleoconservative Directive) is no income beside a 3-Aqua sale
     * (seed 89 P1 Y8-Y13, 2026-11-08: six Fundraises of +1 for the 6 Aquas of a reactor's boost, the Home Bernal anchored only in Y29).
     * Before it only a Fundraise of 0 opened the least valued card's sale; the planner still weighs the card's loss.
     */
    public static boolean poorIncome(GameState g, int me) { return g.war == null && Politics.fundraiseIncome(g, me) <= 1; }

    /**
     * No income at all - a Fundraise that pays nothing, research barred by the academia limit, no spare card - while a booster waits for
     * Aquas: the sellable card the goals value least goes, and the planner weighs its loss against the money (seed 29 P0 Y37-Y71,
     * 2026-11-06: a Bernal at LEO 6 Aquas short of a one-Turn flight home for 35 years, four valued cards in the Hand, "nothing" the only
     * proposal). The Hand index, or -1.
     */
    static int leastValued(GameState g, int me, GoalContext ctx) {
        List<String> hand = g.players.get(me).hand;
        int best = -1;
        double bestValue = Double.MAX_VALUE;
        for (int i = 0; i < hand.size(); i++) {
            String id = hand.get(i);
            if (neverSpare(id) || Operations.freeMarketBlock(GameData.get().cards.def(id)) != null) continue;
            double v = ctx == null ? 0 : ctx.cardValue(g, me, id);
            if (v < bestValue) { best = i; bestValue = v; }
        }
        return best;
    }
}
