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
 * Boosts: the promotion where the engine offers it ({@code promote[card=uid, at]} HIGH), else the Rocket's flight with the card to a
 * Colony of the dome's type that stands on the map ({@code transport[cargo=promote, stack=rocket, to=SITE]}), else a Factory of the
 * card's dome type ({@code factory-network[type=X]} MID).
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
    @Override public Set<String> boostsTo() { return Set.of(PromoteLeaf.NAME, FactoryNetworkGoal.ID, TransportGoal.NAME); }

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
            // A Colony of the dome's type stands somewhere and the card rides in the Rocket: fly there (GwScenarioChecks, 2026-11-04: a VISTA in the
            // Rocket at the Bank and an H Colony on Luna - ten years without a flight, the goal only asking for a Factory of the type).
            String place = card.uid != null && inRocket(p, card.uid) ? promotionPlace(g, me, dome) : null;
            if (place != null) out.add(Asks.transport(this, params, TransportGoal.args("promote", "rocket", place, null), null,
                    "fly the Rocket with " + com.hf4all.game.engine.Cards.stats(card).name + " to " + com.hf4all.game.data.GameData.get().map.name(place) + " to promote it"));
            else if (dome != null && dome.spec != null) out.add(Asks.to(this, params, FactoryNetworkGoal.ID, Map.of("type", dome.spec), "a Factory of the type to promote at"));
        }
        return out;
    }

    /** Is the card with this uid in the Rocket? */
    private static boolean inRocket(Player p, int uid) {
        Stack r = p.stacks.rocket;
        if (r == null) return false;
        for (CardInst c : r.cards) if (c.uid != null && c.uid == uid) return true;
        return false;
    }

    /** A Site with a Colony where a card with this dome promotes (1A5a): our own Colony first, else anyone's; null when none stands. */
    static String promotionPlace(GameState g, int me, CardDb.Dome dome) {
        if (dome == null) return null;
        String other = null;
        for (String id : StateOps.siteIds(g)) {
            com.hf4all.game.model.Site s = g.sites.get(id);
            if (s == null || !s.colony || s.claim == null || Promotion.colonyKind(dome, com.hf4all.game.data.GameData.get().map.node(id)) == null) continue;
            if (s.claim == me) return id;
            if (other == null) other = id;
        }
        return other;
    }
}
