package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.goals.leaf.PromoteLeaf;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.engine.Promotion;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Promotions (BOT-KONCEPCJA-3, section 8.6, layer 1; Module 1 1A5, Module 2 2A3): the cards of ours on the map that have a dome to
 * promote with ({@link Promotion#domeOf}: a Black-Side Module 1 card, a Colonist).
 * <pre>
 *   importance = promotions.priority x the number of such cards
 *   distance   = vp(promotions.value) per such card not promoted yet       (the one stage: promoted)
 * </pre>
 * Boosts: the promotion where the engine offers it ({@code promote[card=uid, at]} HIGH), else a Factory of the card's dome type
 * ({@code factory-network[type=X]} MID).
 */
public final class PromotionsGoal implements Goal {

    public static final String ID = "promotions";

    private final BotParams params;
    private final Currency cur;

    public PromotionsGoal(BotParams params) {
        this.params = params;
        this.cur = new Currency(params);
    }

    @Override public String id() { return ID; }
    @Override public int layer() { return STRATEGIC; }
    @Override public Set<String> boostsTo() { return Set.of(PromoteLeaf.NAME, FactoryNetworkGoal.ID); }

    /** Our cards on the map with a dome to promote with. */
    static List<CardInst> promotable(GameState g, int me) {
        Player p = g.players.get(me);
        List<CardInst> out = new ArrayList<>();
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s != null) for (CardInst c : s.cards) if (c.uid != null && Promotion.domeOf(c) != null) out.add(c);
        }
        return out;
    }

    @Override public boolean active(GameState g, int me) { return (StateOps.hasModule(g, "m1") || StateOps.hasModule(g, "m2")) && !promotable(g, me).isEmpty(); }

    @Override public double importance(GameState g, int me) { return params.promotions.priority * promotable(g, me).size(); }

    @Override public double distance(GameState g, int me) { return cur.vp(params.promotions.value * promotable(g, me).size()); }

    @Override public String status(GameState g, int me) { return promotable(g, me).size() + " card(s) to promote"; }

    @Override public List<Boost> boosts(GameState g, int me, GoalContext c) {
        List<Boost> out = new ArrayList<>();
        if (g.current != me || g.move != null || g.pending != null) return out;
        Player p = g.players.get(me);
        List<Integer> offered = new ArrayList<>();
        for (Promotion.Opt o : Promotion.options(g)) {
            if (o.owner != null || o.block != null) continue;
            CardInst card = p.stacks.get(o.key).cards.get(o.idx);
            if (card.uid == null) continue;
            offered.add(card.uid);
            out.add(Asks.to(this, params, PromoteLeaf.NAME, Map.of("card", String.valueOf(card.uid), "at", o.node), "promote " + o.why));
        }
        for (CardInst card : promotable(g, me)) {
            if (offered.contains(card.uid)) continue;
            CardDb.Dome dome = Promotion.domeOf(card);
            if (dome != null && dome.spec != null) out.add(Asks.to(this, params, FactoryNetworkGoal.ID, Map.of("type", dome.spec), "a Factory of the type to promote at"));
        }
        return out;
    }
}
