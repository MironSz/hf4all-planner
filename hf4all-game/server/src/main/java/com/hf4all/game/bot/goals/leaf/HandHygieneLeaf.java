package com.hf4all.game.bot.goals.leaf;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.bot.goals.FactoryKitGoal;
import com.hf4all.game.bot.goals.GoodRocketGoal;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Room in the Hand, the leaf {@code hand-hygiene}, standing in the goal list: active only while the academia limit (I2a, 4 patents
 * in the Hand) bars research, with the own importance {@code handHygiene.priority} and whatever the collectors add: every
 * {@code acquire-card} the limit blocks boosts it ({@link AcquireCardLeaf#boosts}).
 * <pre>
 *   distance = turns(patents in the Hand - 3): the research Turns the Hand costs
 * </pre>
 * A sale of a spare card ({@link AquasLeaf}) gets that gain on its own. This leaf proposes the other way out: the cards someone
 * needs go up, to the Home Bernal once one is anchored (double cost, 2B3e), else to LEO, the cheapest first. Such a boost also
 * scores {@code handHygiene.boostBonus} per blocked collector (at most {@code handHygiene.collectorsCounted}) less its cost:
 * without collectors it does not pay. Before a Home is anchored only the cards of a chosen kit go up (the rocket's, the factory
 * kit's): a thruster merely valued toward a target ship stayed parked in LEO for years while the Bernal waited for the Aquas
 * (seed 7 Y3-Y15). No card of the Bernal's decks while a Bernal card waits in the Hand for its Home: the bundle is still being put
 * together and the Home Bernal goal asks its own sales (seed 7 P0 Y24, seed 19 P1 Y3: such a boost broke it up). The boost takes as many of the
 * planned cards as the purse pays for at once (2026-11-04); the purse is the Aquas no other goal asked for ({@link #purse}). Pad Explosions (K2c)
 * are not priced yet.
 */
public final class HandHygieneLeaf extends Leaf {

    public static final String NAME = "hand-hygiene";
    /** The evidence of this leaf's boost: its quote in Aquas. */
    static final String EV_QUOTE = "handHygieneQuote";

    public HandHygieneLeaf(BotParams params) { super(NAME, Map.of(), params); }

    @Override public boolean active(GameState g, int me) { return !Operations.canBid(g, me); }

    /** Whatever takes a card from the Hand makes this room (a sale, a boost) and whatever adds one uses it up, whoever it serves. */
    @Override public boolean resource() { return true; }

    @Override public double importance(GameState g, int me) { return params.handHygiene.priority; }

    @Override public double distance(GameState g, int me) {
        return Operations.canBid(g, me) ? 0 : cur.turns(Math.max(0, Contracts.patentHand(g.players.get(me)) - 3));
    }

    @Override public double manualScore(GameState before, GameState after, MacroAction a, int me) {
        if (a.evidence() == null || !(a.evidence().get(EV_QUOTE) instanceof Integer quote)) return 0;
        double bonus = params.handHygiene.boostBonus * (params.projects.enabled ? params.projects.hygieneShare : 1); // FW-01
        return bonus * Math.min(incoming.size(), params.handHygiene.collectorsCounted) - cur.aquas(quote);
    }

    @Override public String status(GameState g, int me) {
        return Contracts.patentHand(g.players.get(me)) + " patents in the Hand, " + incoming.size() + " researches blocked";
    }

    /* ---------------------------------------------------------------- proposals */

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        Player p = g.players.get(me);
        if (!opFree(g, me) || !active(g, me)) return out;
        boolean home = BernalStack.hasHome(p);
        List<String> keep = new ArrayList<>(keepers(g, me, ctx));
        boolean sellFirst = ctx != null && ctx.params() != null && ctx.params().opening.sellForRoom; // OT-03: nothing goes up to LEO for room before the Home Bernal
        if (keep.isEmpty() && !home && !sellFirst && AquasLeaf.spareCards(g, me, ctx).isEmpty()) keep.addAll(valued(g, me, ctx));
        keep.sort(Comparator.comparingInt(id -> quote(g, me, List.of(id), home)));
        // As many of the planned cards as the purse pays for, at once (the user's rule, 2026-11-04: a boost is room for the researches to come,
        // not one card at a time); the cheapest first, so the largest affordable set is a prefix.
        int purse = purse(g, me, ctx);
        int n = keep.size();
        while (n > 0 && quote(g, me, keep.subList(0, n), home) > purse) n--;
        List<String> ids = new ArrayList<>(keep.subList(0, n));
        Set<String> made = home ? union(etMade(g, me), kitBoostAsked(g, me, ctx)) : etMade(g, me);
        // OT-03: no free rider to LEO before the Home Bernal either (m1-s60918 P0: Rock Splitter, Mass 0, in LEO from Y7), nor while the first
        // kit waits at home and a spare card's sale makes the room (the boost of a Mass 0 card is an Operation that raises no Aquas)
        boolean spareFirst = sellFirst && home && com.hf4all.game.bot.goals.FactoryNetworkGoal.firstKitWaits(g, me, ctx) && !AquasLeaf.spareCards(g, me, ctx).isEmpty();
        if ((home || !sellFirst) && !spareFirst)
        for (String id : freeRiders(g, me, home)) if (!ids.contains(id) && !made.contains(id)) ids.add(id); // every card of Mass 0 goes up with them: it costs nothing (the user's rule, 2026-11-04)
        if (!ids.isEmpty()) addBoost(out, g, me, ids, home, purse);
        // Change 94: no boost the purse pays for, no spare card, and a research the Home or a goal needs waits behind the limit: the least valued
        // card is sold (seed 91 P0 Y10-Y18, 2026-11-08: 4 valued patents, 0 Aquas, "research a reactor for the Bernal" barred for 8 years while
        // Fundraise paid 1 Aqua a Turn; the Home Bernal anchored in Y48). The planner weighs the card's loss against the room and the money.
        // OT-03: while the first factory kit waits at home that sale is offered beside the boost too - the planner weighs the card's loss and
        // its 3 Aquas against the boost's double cost. f1-s82717 P0 Y19-Y30: "missing [robonaut, refinery]" with four supports in the Hand, each
        // counted on by a kit that had no robonaut yet (so none spare); the boost for room read eta:next-factory -0.466 (its Aquas are the
        // kit's), a Fundraise 0.000 won eleven Turns and the robonaut was researched in Y30 with 29 Aquas in the Bank.
        boolean saleToo = sellFirst && home && !out.isEmpty() && com.hf4all.game.bot.goals.FactoryNetworkGoal.firstKitWaits(g, me, ctx);
        if ((out.isEmpty() || saleToo) && !incoming.isEmpty() && AquasLeaf.spareCards(g, me, ctx).isEmpty()) {
            int least = AquasLeaf.leastValued(g, me, ctx, false); // change 281: never a held card
            if (least >= 0 && !AquasLeaf.budgetCutsShield(g, me, List.of(), least)) // change 233: Budget Cuts take it instead of a kept card
                out.add(MacroAction.of("sell hand " + least + " (" + GameData.get().cards.def(p.hand.get(least)).front().name + ", least valued: research barred)", this,
                    Cmd.of("ops.sellHand", least).withEvidence(com.hf4all.game.bot.GoalPlanner.EV_DISCARDS, List.of(p.hand.get(least)))));
        }
        return out;
    }

    /**
     * The Hand's patents worth keeping and free to leave it. Before a Home is anchored every Aqua delays the Bernal, so only the
     * cards of a chosen kit go up ({@link #plannedKits}: the rocket's, the factory kit's); never a card of the Bernal's decks while a
     * Bernal card waits for its Home. With a Home: a chosen kit's cards and those some goal values (opening-01: not every card of a kit deck).
     */
    private static List<String> keepers(GameState g, int me, GoalContext ctx) {
        Player p = g.players.get(me);
        List<String> out = new ArrayList<>();
        boolean home = BernalStack.hasHome(p);
        boolean bernalWaits = false;
        if (!home) for (String id : p.hand) if ("bernal".equals(GameData.get().cards.deckOf(id))) bernalWaits = true;
        Set<String> planned = plannedKits(g, me, ctx);
        Set<String> made = etMade(g, me);
        if (home) made = union(made, kitBoostAsked(g, me, ctx));
        made = union(made, shipUpgrade(g, me, ctx)); // SQ-06: the ship's Black-Side set at our Factory stays in the Hand
        // OT-03 (opening-tempo; opening-05's change 293, never merged): while the first factory kit waits at home no card goes up for room when a
        // spare card's sale makes it (the free riders of Mass 0 still do): the boost to the Home Bernal costs double (2B3e) and takes the purse
        // the kit's boost and tanks wait for, the sale feeds it. m1 + m2, 23 seats: 2.1 such boosts a seat between the anchoring and the first
        // Factory. With every Hand card valued the boost stays (no sale is wanted and the research would stay barred, I2a).
        boolean sellFirst = ctx != null && ctx.params() != null && ctx.params().opening.sellForRoom;
        boolean firstKit = home && sellFirst && com.hf4all.game.bot.goals.FactoryNetworkGoal.firstKitWaits(g, me, ctx) && !AquasLeaf.spareCards(g, me, ctx).isEmpty();
        for (String id : p.hand) {
            if (AquasLeaf.neverSpare(id) || made.contains(id)) continue;
            if (bernalWaits && List.of("bernal", "generator", "reactor", "radiator").contains(GameData.get().cards.deckOf(id))) continue;
            // OT-03: before the Home Bernal no card goes up for room either - it lands in LEO, where the Bank no longer is once the Bernal anchors
            // elsewhere (m1-s60918 P0: Rock Splitter boosted to LEO in Y7 "for room", the Home anchored at 80 in Y18; from Y25 the kit read
            // "recall the kit's cards from LEO and boost them", its recall came in Y32 and the first Factory in Y41).
            if (!home) { if (planned.contains(id) && !sellFirst) out.add(id); continue; }
            if (firstKit) continue;
            // Opening-01: with a Home only a card some goal values or a chosen kit counts goes up. Every card of a factory-kit deck went (a spare
            // generator too), at double the Mass to the Home, instead of its sale for 3: seed 139 P0 Y31 of the replay from Y12 boosted a spare Rankine
            // MHD for room (0.138 against its sale 0.055) while the factory kit waited for its 12 Aquas.
            if (planned.contains(id) || (ctx != null && ctx.cardValue(g, me, id) > 0)) out.add(id);
        }
        return out;
    }

    /** SQ-06 (ship-upgrade-review-01, p. 5): the Hand cards of the ship's best Black-Side set at a Factory of ours ({@code RocketPickupGoal#upgradeHandCards}). */
    static Set<String> shipUpgrade(GameState g, int me, GoalContext ctx) {
        if (ctx == null) return Set.of();
        for (com.hf4all.game.bot.Goal x : ctx.goals())
            if (x instanceof com.hf4all.game.bot.goals.RocketPickupGoal rp && rp.active(g, me)) return rp.upgradeHandCards(g, me);
        return Set.of();
    }

    private static Set<String> union(Set<String> a, Set<String> b) {
        if (b.isEmpty()) return a;
        Set<String> out = new HashSet<>(a);
        out.addAll(b);
        return out;
    }

    /**
     * Change 126: the Hand cards of a complete factory kit whose own boost the factory kit asks (a ship flies it from the Bank, the purse pays
     * its quote, no Home Bernal first): that boost takes them all at once, the Hand's room with them. Before, the cheapest of them went up as
     * "room in the Hand" with this leaf's bonus (0.164 against the kit's boost 0.090, GoalPromotionChecks.boostingTheFactoryKitIsPromotedByTheFactoryKit),
     * and the rest of the kit waited for another boost.
     */
    static Set<String> kitBoostAsked(GameState g, int me, GoalContext ctx) {
        if (ctx == null || !BernalStack.hasHome(g.players.get(me))) return Set.of();
        return com.hf4all.game.bot.goals.FactoryKitGoal.boostAskedCards(g, me, ctx);
    }

    /**
     * Change 109: the Hand cards a Factory of ours makes on their Black-Side for a made kit (ET production, {@link FactoryKitGoal#makeable}): each
     * robonaut and refinery, and, with one of them, the supports (a made robonaut's generator or Therms, change 106). Boosted on their White-Side
     * for room they are lost to the made kit. Seed 109 fix108 P0 Y55: the made laser + Vesta refinery kit priced at 2.91 against 4.4, the laser
     * boosted to the Home Bernal for room in the Hand (+0.127) instead of its ET production (+0.020).
     */
    public static Set<String> etMade(GameState g, int me) {
        Set<String> out = new HashSet<>();
        Player p = g.players.get(me);
        boolean kitCard = false;
        for (String id : p.hand) {
            String deck = GameData.get().cards.deckOf(id);
            if (("robonaut".equals(deck) || "refinery".equals(deck)) && FactoryKitGoal.makeable(g, me, id)) { out.add(id); kitCard = true; }
        }
        if (kitCard) for (String id : p.hand)
            if (FactoryKitGoal.SUPPORTS.contains(GameData.get().cards.deckOf(id)) && FactoryKitGoal.makeable(g, me, id)) out.add(id);
        return out;
    }

    /**
     * The way out of a locked Hand before a Home: research barred, no kit chosen, no spare card to sell (each one valued toward a ship not chosen yet): the
     * valued cards go up after all, or the Hand stays locked and Fundraise is all that is left. Seed 23 P1 Y25-Y53, 2026-11-05: four such cards, 6 Aquas,
     * research barred for 28 years, ended by a Budget Cut. Never a card of the Bernal's decks while a Bernal card waits for its Home.
     */
    private static List<String> valued(GameState g, int me, GoalContext ctx) {
        List<String> out = new ArrayList<>();
        List<String> hand = g.players.get(me).hand;
        boolean bernalWaits = hand.stream().anyMatch(id -> "bernal".equals(GameData.get().cards.deckOf(id)));
        for (String id : hand) {
            if (AquasLeaf.neverSpare(id)) continue;
            if (bernalWaits && List.of("generator", "reactor", "radiator").contains(GameData.get().cards.deckOf(id))) continue;
            out.add(id);
        }
        return out;
    }

    /**
     * The Hand's patents of Mass 0, free to boost along: never the Bernal card, nor (before a Home, while a Bernal card waits in the Hand) a
     * support of its decks ({@link #keepers} keeps those for the bundle).
     */
    private static List<String> freeRiders(GameState g, int me, boolean home) {
        Player p = g.players.get(me);
        List<String> out = new ArrayList<>();
        boolean bernalWaits = false;
        if (!home) for (String id : p.hand) if ("bernal".equals(GameData.get().cards.deckOf(id))) bernalWaits = true;
        for (String id : p.hand) {
            if (Contracts.isContract(id) || "bernal".equals(GameData.get().cards.deckOf(id))) continue;
            if (bernalWaits && List.of("generator", "reactor", "radiator").contains(GameData.get().cards.deckOf(id))) continue;
            if (Cards.massOf(CardInst.patent(id, "w", 0)) == 0) out.add(id);
        }
        return out;
    }

    /** The Hand cards of a kit some goal has chosen: the rocket goals' kit ({@link GoodRocketGoal#kitIds}) and the factory kit's cards. */
    public static Set<String> plannedKits(GameState g, int me, GoalContext ctx) {
        Set<String> out = new HashSet<>();
        if (ctx == null) return out;
        for (Goal goal : ctx.goals()) if (goal instanceof GoodRocketGoal rg && rg.active(g, me)) out.addAll(rg.kitIds(g, me));
        FactoryKitGoal.Kit kit = FactoryKitGoal.kit(g, me, ctx);
        for (String id : g.players.get(me).hand) if (FactoryKitGoal.countsOn(kit, g, me, id)) out.add(id);
        return out;
    }

    /**
     * The Aquas this leaf may spend: those in the Bank less what the other goals asked for ({@link AquasLeaf#demand}). Room in the Hand never
     * takes money another goal waits for (seed 41 P0 Y24-Y30, 2026-11-06: the crewless ferry asked for 2 Aquas while the Hand's cards went to
     * LEO with them; game 1 of 2026-11-04: the Bernal's generator money, Bernals 10-17 years late).
     */
    static int purse(GameState g, int me, GoalContext ctx) {
        // A Fundraise that pays nothing (O5b) leaves the research to sell as the only income, and this room is its way: the whole purse (seed 47 P0 Y27-Y40,
        // 2026-11-07: 12 Aquas, a ferry asking 17, the Hand locked; nothing for 13 Turns, then the write-off of the Bernal).
        boolean pays = com.hf4all.game.engine.Politics.fundraiseIncome(g, me) > 0 || g.war != null;
        return pays ? AquasLeaf.free(g, me, ctx, null) : g.players.get(me).aquas;
    }

    /** The boost of {@code ids}, when the free purse pays for it and an anchored Home Bernal can still carry it. */
    private void addBoost(List<MacroAction> out, GameState g, int me, List<String> ids, boolean home, int purse) {
        Player p = g.players.get(me);
        int quote = quote(g, me, ids, home);
        if (purse < quote) return;
        if (home) {
            int mass = StateOps.cargoMass(p, BernalStack.homeKey(p));
            for (String id : ids) mass += Cards.massOf(CardInst.patent(id, "w", 727000));
            if (mass > FuelTrack.MAX_MASS) return;
        }
        List<String> names = new ArrayList<>();
        for (String id : ids) names.add(GameData.get().cards.def(id).front().name);
        String label = "boost " + names + (home ? " to the Home Bernal" : " to LEO") + " (room in the Hand)";
        List<String> cards = List.copyOf(ids);
        out.add(new MacroAction(label, this, ops -> {
            List<Integer> idxs = BoostLeaf.handIdxs(ops.state().players.get(ops.me()), cards);
            if (idxs == null) return false;
            List<Map<String, Integer>> items = new ArrayList<>();
            for (int i : idxs) items.add(Map.of("handIdx", i));
            return ops.exec((home ? Cmd.of("ops.boost", items, null, true) : Cmd.of("ops.boost", items)).labeled(label));
        }, (gg, pi) -> {
            if (gg.turn.op != null) return "the Operation is used";
            if (BoostLeaf.handIdxs(gg.players.get(pi), cards) == null) return "the cards left the Hand";
            return gg.players.get(pi).aquas < quote(gg, pi, cards, home) ? "the boost costs more than the Aquas held" : null;
        }, Map.of(EV_QUOTE, quote, com.hf4all.game.bot.GoalPlanner.EV_BOOSTS, cards)));
    }

    /** What boosting the Hand cards costs now. */
    private static int quote(GameState g, int me, List<String> ids, boolean home) {
        try {
            GameState c = Sim.asCurrent(g, me);
            List<Operations.BoostItem> items = new ArrayList<>();
            for (int i : BoostLeaf.handIdxs(c.players.get(me), ids)) items.add(new Operations.BoostItem(i, null));
            return Operations.boostQuote(c, items, home, null);
        } catch (RuntimeException e) {
            return Integer.MAX_VALUE / 2;
        }
    }
}
