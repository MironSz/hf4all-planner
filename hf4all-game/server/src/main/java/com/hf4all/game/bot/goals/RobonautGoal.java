package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.goals.leaf.AcquireCardLeaf;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Contracts;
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
 * A robonaut that works, the goal {@code robonaut[isru=Y]} (BOT-KONCEPCJA-3, section 3, layer 2): a robonaut of ours (Hand or a
 * stack) with an ISRU reading of {@code Y} or better, supported by the supports we own ({@link SupportChainGoal}). Satisfied while
 * one works; a booster asking for [isru 4] is satisfied by a working ISRU 3.
 * <pre>
 *   distance = card(1 Turn, research.assumedCost) without such a robonaut; 0 with one (its supports are the support chain's to
 *              price: one owner per deck)
 * </pre>
 * Boosts: the research of a robonaut with the reading ({@code acquire-card[deck=robonaut, feature=isru<=Y]} HIGH), the support
 * chain of the one we own ({@code support-chain} HIGH).
 */
public final class RobonautGoal extends Capability {

    public static final String NAME = "robonaut";

    public RobonautGoal(Map<String, String> args, BotParams params) { super(NAME, args, params); }

    private static final Set<String> EDGES = Set.of(AcquireCardLeaf.NAME, SupportChainGoal.NAME);

    public static GoalFactory factory(BotParams params) { return factory(NAME, EDGES, p -> p, p -> new RobonautGoal(p, params)); }

    @Override public Set<String> boostsTo() { return EDGES; }

    private int isru(Map<String, String> p) { return Integer.parseInt(p.getOrDefault("isru", "99")); }

    /** The readings asked for are alternatives: one researched robonaut serves every reading it meets. */
    @Override public String alternatives() { return NAME; }

    /**
     * Our robonauts with a reading of {@code isru} or better, the best first (as stack cards: Hand cards on their White-Side, and on their Black-Side
     * too when a Factory of ours makes it, change 100).
     */
    static List<CardInst> robonauts(GameState g, int me, int isru) {
        Player p = g.players.get(me);
        CardDb db = GameData.get().cards;
        List<CardInst> out = new ArrayList<>();
        for (int i = 0; i < p.hand.size(); i++) {
            String id = p.hand.get(i);
            if (Contracts.isContract(id) || !"robonaut".equals(db.deckOf(id))) continue;
            out.add(CardInst.patent(id, "w", 730000 + i));
            if (FactoryKitGoal.makeable(g, me, id)) out.add(CardInst.patent(id, "b", 731000 + i));
        }
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s != null) for (CardInst c : s.cards) if (c.crew == null && "robonaut".equals(db.deckOf(c.id))) out.add(c);
        }
        out.removeIf(c -> reading(c) > isru);
        out.sort(java.util.Comparator.comparingInt(RobonautGoal::reading));
        return out;
    }

    private static int reading(CardInst c) { return Cards.stats(c).isru == null ? 99 : Cards.stats(c).isru.r; }

    /** A robonaut of ours with the reading that is supported, or null. */
    private CardInst working(GameState g, int me, int isru) {
        String zone = GameData.get().map.zoneOf(StateOps.bankNode(g.players.get(me)));
        List<CardInst> sup = SupportChainGoal.ownedSupports(g, me);
        for (CardInst c : robonauts(g, me, isru)) if (SupportChainGoal.missing(c, sup, zone) == null) return c;
        return null;
    }

    @Override public boolean satisfies(GameState g, int me, Map<String, String> p) { return working(g, me, isru(p)) != null; }

    @Override public double distance(GameState g, int me) {
        if (satisfies(g, me, params())) return 0;
        return robonauts(g, me, isru(params())).isEmpty() ? cur.card(1, params.research.assumedCost) : 0;
    }

    @Override public String status(GameState g, int me) {
        CardInst w = working(g, me, isru(params()));
        return w != null ? "works: " + Cards.stats(w).name : "none with ISRU " + isru(params()) + " or better";
    }

    @Override public List<Boost> boosts(GameState g, int me, GoalContext c) {
        List<Boost> out = new ArrayList<>();
        if (!ourTurn(g, me) || satisfies(g, me, params())) return out;
        List<CardInst> own = robonauts(g, me, isru(params()));
        if (own.isEmpty()) out.add(ask(AcquireCardLeaf.NAME, Map.of("deck", "robonaut", "feature", "isru<=" + isru(params())), Boost.Strength.HIGH, "research a robonaut"));
        else out.add(ask(SupportChainGoal.NAME, Map.of("card", own.get(0).id), Boost.Strength.HIGH, "the robonaut's supports"));
        return out;
    }
}
