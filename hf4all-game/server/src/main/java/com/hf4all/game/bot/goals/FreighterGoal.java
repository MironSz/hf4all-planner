package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.goals.leaf.AcquireCardLeaf;
import com.hf4all.game.bot.goals.leaf.EtProduceLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A Freighter working for our Factories (BOT-KONCEPCJA-3, section 8.6, layer 1; Module 1, 1B2): active with a Factory of ours and
 * a freighter card in the Hand, the deck or the Freighter Stack. A freighter card enters the map only by ET production (1A2a), so
 * the "boost" of the spec is the ET production at our Factory.
 * <pre>
 *   importance = freighter.priority
 *   distance   = vp(freighter.stageValue) over the stages not done: card (a freighter card owned), boosted (the Freighter Stack
 *                on the map), working (the Freighter Stack at a Factory of ours)
 * </pre>
 * Boosts: the research of a freighter ({@code acquire-card[deck=freighter]} MID) and its ET production at our Factory
 * ({@code et-produce[site, deck=freighter]} MID).
 */
public final class FreighterGoal implements Goal {

    public static final String ID = "freighter";
    public static final List<String> STAGES = List.of("card", "boosted", "working");

    private final BotParams params;
    private final Currency cur;

    public FreighterGoal(BotParams params) {
        this.params = params;
        this.cur = new Currency(params);
    }

    @Override public String id() { return ID; }
    @Override public int layer() { return STRATEGIC; }
    @Override public Set<String> boostsTo() { return Set.of(AcquireCardLeaf.NAME, EtProduceLeaf.NAME); }

    private static boolean cardInHand(Player p) {
        for (String id : p.hand) if ("freighter".equals(GameData.get().cards.deckOf(id))) return true;
        return false;
    }

    /** Our Factories (Site ids). */
    static List<String> factories(GameState g, int me) {
        List<String> out = new ArrayList<>();
        for (String id : StateOps.siteIds(g)) {
            Site s = g.sites.get(id);
            if (s != null && s.factory && s.claim != null && s.claim == me) out.add(id);
        }
        return out;
    }

    @Override public boolean active(GameState g, int me) {
        Player p = g.players.get(me);
        if (!StateOps.hasModule(g, "m1") || factories(g, me).isEmpty()) return false;
        if (params.freighter.minYearsLeft > 0 && g.config.cycles * 12 - g.year < params.freighter.minYearsLeft) return false; // SU-05
        List<String> deck = g.decks.get("freighter");
        return p.stacks.freighter != null || cardInHand(p) || (deck != null && !deck.isEmpty());
    }

    @Override public double importance(GameState g, int me) { return params.freighter.priority; }

    /** The stages not done ({@link #STAGES}). */
    public List<String> stagesLeft(GameState g, int me) {
        Player p = g.players.get(me);
        if (p.stacks.freighter == null) return cardInHand(p) ? STAGES.subList(1, 3) : STAGES;
        return factories(g, me).contains(p.stacks.freighter.node) ? List.of() : List.of("working");
    }

    @Override public double distance(GameState g, int me) {
        double d = 0;
        for (String s : stagesLeft(g, me)) d += cur.vp(params.freighter.stage(s));
        return d;
    }

    @Override public String status(GameState g, int me) { return "left " + stagesLeft(g, me); }

    @Override public List<Boost> boosts(GameState g, int me, GoalContext c) {
        List<Boost> out = new ArrayList<>();
        if (g.current != me || g.move != null || g.pending != null) return out;
        Player p = g.players.get(me);
        if (p.stacks.freighter != null) return out;
        if (!cardInHand(p) && AcquireCardLeaf.available(g, me, "freighter")) out.add(Asks.research(this, params, "freighter", false, "research a freighter"));
        if (cardInHand(p)) for (String site : factories(g, me))
            out.add(Asks.to(this, params, EtProduceLeaf.NAME, Map.of("site", site, "deck", "freighter"), "produce the Freighter at " + GameData.get().map.name(site)));
        return out;
    }
}
