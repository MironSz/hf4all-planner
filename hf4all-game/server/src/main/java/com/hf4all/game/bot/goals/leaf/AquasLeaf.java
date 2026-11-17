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
import com.hf4all.game.engine.Promotion;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.bot.GoalPlanner;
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
 * than are held, the sale of a spare card, and (change 178) the sale of a Black-Side card in a stack of ours at the Bank at its stock price
 * (I3b, {@link #blackSales}): the card returns to the Hand on its White-Side, so the action carries {@link GoalPlanner#EV_LOSES} and every
 * goal counting on the Black-Side weighs it against the money.
 */
public final class AquasLeaf extends Leaf {

    public static final String NAME = "aquas";
    /** The label of the plain Fundraise proposal (a Turn of nothing else counts as frozen, {@code DecisionLog.frozenTurns}). */
    public static final String FUNDRAISE = "fundraise";
    /**
     * Change 288 (economy-03, EXP-09): {@code hold=soft} on an ask - the Aquas are counted in the {@link #demand} (a spend is priced against them)
     * but not in {@link #free}: no boost is blocked by an amount the booster only expects to need (the boosted kit waiting for the Rocket, its leg
     * to a Site not chosen yet - the ship's own engine boost must still pass).
     */
    public static final String SOFT = "soft";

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
                for (Boost b : a.incoming) if (b.params().containsKey("amount") && !SOFT.equals(b.params().get("hold")) && (except == null || !b.from().toString().equals(except.id()))) d += Integer.parseInt(b.params().get("amount"));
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
            java.util.Set<String> held = ctx == null ? java.util.Set.of() : ctx.reservedCards(g, me); // change 260: a hard block
            for (int i = 0; i < p.hand.size(); i++) {
                String id = p.hand.get(i);
                if (neverSpare(id) || held.contains(id) || Operations.freeMarketBlock(GameData.get().cards.def(id)) != null) continue;
                if (ctx == null || ctx.cardValue(g, me, id) <= 0) out.add(i);
            }
        } finally {
            COUNTING.set(false);
        }
        if (m != null) m.put(mk, out);
        return out;
    }

    public static int spareCount(GameState g, int me, GoalContext ctx) { return spareCards(g, me, ctx).size(); }

    /**
     * Change 233 (opening-04, OPN-03): on our Turn right before a yellow-season Event Roll, Budget Cuts (K2f) take one Hand card of our choice:
     * the least valued. A sale of Hand card {@code idx} that leaves patent cards in the Hand but no spare one ({@code spare}: the Hand indices
     * of the cards no goal values) waits a Turn: Budget Cuts would take a card we keep instead of the one sold. Seed 91215 P0 Y27-Y30 (g39):
     * the factory kit waited in the Hand for its 14 boost Aquas, three sales raised them, the last of them (Solar Stirling, least valued)
     * in Y29, and Y30's Budget Cuts took the kit's radiator from a Hand of kit cards; the kit was rebuilt Y30-Y34, the first Factory came
     * in Y41. A sale that empties the Hand of patents, or leaves a spare card, is free; so is any while the Hand is immune (the Cancer
     * Hospital, a Bailout contract).
     */
    public static boolean budgetCutsShield(GameState g, int me, List<Integer> spare, int idx) {
        if (AcquireCardLeaf.turnsBeforeBudgetCuts(g) != 0) return false;
        Player p = g.players.get(me);
        if (com.hf4all.game.engine.BernalAbilities.has(g, p, "budgetImmune") || Contracts.budgetImmune(g, p)) return false;
        int left = Contracts.patentHand(p) - (Contracts.isContract(p.hand.get(idx)) ? 0 : 1);
        if (left <= 0) return false;
        for (int s : spare) if (s != idx) return false;
        return true;
    }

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
            if (budgetCutsShield(g, me, spare, i)) continue; // change 233: the last spare stays through the yellow Event Roll as the Budget Cuts discard
            out.add(MacroAction.of("sell hand " + i + " (" + GameData.get().cards.def(hand.get(i)).front().name + ", spare)", this, Cmd.of("ops.sellHand", i).withEvidence(com.hf4all.game.bot.GoalPlanner.EV_DISCARDS, List.of(hand.get(i))))); // never a card another goal needs
        }
        // Change 178 (economy-01, gap 7 of bot-blind-spots-01): the Black-Side sale at the stock price (I3b, 4-10 Aquas) was never generated
        // (0 in 26 loop games) beside 882 Hand sales for 3. The dearest first; the planner weighs what each goal loses with the Black-Side.
        java.util.Set<Integer> heldUids = params.economy.blackSaleKeepsHeld ? ctx.reservedUids(g, me) : java.util.Set.of(); // GT-09
        for (BlackSale b : blackSales(g, me)) {
            if (out.size() >= ctx.maxProposals() + 2) break;
            Integer uid = g.players.get(me).stacks.get(b.key()).cards.get(b.idx()).uid;
            if (uid != null && heldUids.contains(uid)) continue; // a card a goal holds is not for sale
            out.add(MacroAction.of("sell the Black-Side " + b.name() + " (" + b.key() + ") for " + b.price() + " (stock price)", this,
                    Cmd.of("ops.sellBlack", b.key(), b.idx()).withEvidence(GoalPlanner.EV_DISCARDS, List.of(b.cardId())).withEvidence(GoalPlanner.EV_LOSES, true)));
        }
        // No research to sell either: the engine's bid limit, or our own Hand budget before the budget cuts (change 83, seed 67 P1 Y22-Y50:
        // Paleoconservative, no glory, 0 Aquas, a research allowed by the engine but over the Hand budget - 28 years of "nothing").
        int least = poorIncome(g, me) && spare.isEmpty() && (!Operations.canBid(g, me) || AcquireCardLeaf.saleResearches(g, me, params).isEmpty()) && waits(g, me) ? leastValued(g, me, ctx, true) : -1;
        if (least >= 0 && !budgetCutsShield(g, me, spare, least)) out.add(MacroAction.of("sell hand " + least + " (" + GameData.get().cards.def(hand.get(least)).front().name + ", least valued: no income)", this,
                Cmd.of("ops.sellHand", least).withEvidence(com.hf4all.game.bot.GoalPlanner.EV_DISCARDS, List.of(hand.get(least)))));
        return out; // its own proposals: the money serves every goal, none is credited with them
    }

    /** A Black-Side card in a stack of ours at the Bank that sells at its stock price (I3b): the stack, its index there, the card, its name and price. */
    public record BlackSale(String key, int idx, String cardId, String name, int price) {}

    /**
     * Change 178: the Black-Side cards of our stacks standing at the Bank (LEO or the Home Bernal's Space) that the Free Market buys at their stock
     * price ({@link Operations#blackSalePrice}: not a Crew, not type ANY, not promoted), the dearest first. Empty while the Free Market is barred
     * (War on Earth) or the Operation is used.
     */
    public static List<BlackSale> blackSales(GameState g, int me) {
        List<BlackSale> out = new ArrayList<>();
        if (g.war != null) return out;
        Player p = g.players.get(me);
        for (String key : StateOps.STACKS) {
            com.hf4all.game.model.Stack s = p.stacks.get(key);
            if (s == null || !StateOps.atBank(p, StateOps.stackNode(p, key))) continue;
            for (int i = 0; i < s.cards.size(); i++) {
                com.hf4all.game.model.CardInst c = s.cards.get(i);
                if (c.crew != null || Promotion.isPromoted(c)) continue;
                Integer price = Operations.blackSalePrice(g, c);
                if (price == null || price <= 0) continue;
                out.add(new BlackSale(key, i, c.id, com.hf4all.game.engine.Cards.stats(c).name, price));
            }
        }
        out.sort((a, b) -> b.price() - a.price());
        return out;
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
     * <p>
     * Change 281 (exp-06, EXP-06): a card some goal holds ({@link GoalContext#reservedCards}, change 260's hard block) is not the least
     * valued one - the hold kept it only from the spare sales. With {@code heldToo} (no income at all: nothing else ever pays) a held card
     * goes when every sellable card is held; the research-barred sale ({@code HandHygieneLeaf}) never takes one.
     */
    static int leastValued(GameState g, int me, GoalContext ctx, boolean heldToo) {
        java.util.Set<String> held = ctx == null ? java.util.Set.of() : ctx.reservedCards(g, me);
        int best = leastValued(g, me, ctx, held);
        return best < 0 && heldToo && !held.isEmpty() ? leastValued(g, me, ctx, java.util.Set.of()) : best;
    }

    private static int leastValued(GameState g, int me, GoalContext ctx, java.util.Set<String> held) {
        List<String> hand = g.players.get(me).hand;
        int best = -1;
        double bestValue = Double.MAX_VALUE;
        for (int i = 0; i < hand.size(); i++) {
            String id = hand.get(i);
            if (neverSpare(id) || held.contains(id) || Operations.freeMarketBlock(GameData.get().cards.def(id)) != null) continue;
            double v = ctx == null ? 0 : ctx.cardValue(g, me, id);
            if (v < bestValue) { best = i; bestValue = v; }
        }
        return best;
    }
}
