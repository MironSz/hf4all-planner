package com.hf4all.game.bot.goals.leaf;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.bot.goals.FactoryKitGoal;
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
import java.util.List;
import java.util.Map;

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
 * without collectors it does not pay. No boost while a Bernal card waits in the Hand for its Home: the bundle is still being put
 * together and the Home Bernal goal asks its own sales (seed 7 P0 Y24, seed 19 P1 Y3: such a boost broke it up). Pad Explosions (K2c)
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
        return params.handHygiene.boostBonus * Math.min(incoming.size(), params.handHygiene.collectorsCounted) - cur.aquas(quote);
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
        keep.sort(Comparator.comparingInt(id -> quote(g, me, List.of(id), home)));
        int over = Contracts.patentHand(p) - 3;
        // Enough for the limit at once, and the single cheapest: one card frees the research as well, for less.
        if (keep.size() >= over && over > 1) addBoost(out, g, me, keep.subList(0, over), home);
        if (!keep.isEmpty()) addBoost(out, g, me, keep.subList(0, 1), home);
        return out;
    }

    /** The Hand's patents worth keeping and free to leave it: someone values them, or a factory kit can use them; none while a Bernal card waits for its Home. */
    private static List<String> keepers(GameState g, int me, GoalContext ctx) {
        Player p = g.players.get(me);
        List<String> out = new ArrayList<>();
        boolean bernalWaits = false;
        if (!BernalStack.hasHome(p)) for (String id : p.hand) if ("bernal".equals(GameData.get().cards.deckOf(id))) bernalWaits = true;
        for (String id : p.hand) {
            if (AquasLeaf.neverSpare(id)) continue;
            if (bernalWaits && List.of("bernal", "generator", "reactor", "radiator").contains(GameData.get().cards.deckOf(id))) continue;
            if (FactoryKitGoal.kitDeck(GameData.get().cards.deckOf(id)) || (ctx != null && ctx.cardValue(g, me, id) > 0)) out.add(id);
        }
        return out;
    }

    /** The boost of {@code ids}, when the Aquas pay for it and an anchored Home Bernal can still carry it. */
    private void addBoost(List<MacroAction> out, GameState g, int me, List<String> ids, boolean home) {
        Player p = g.players.get(me);
        int quote = quote(g, me, ids, home);
        if (p.aquas < quote) return;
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
        }, Map.of(EV_QUOTE, quote)));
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
