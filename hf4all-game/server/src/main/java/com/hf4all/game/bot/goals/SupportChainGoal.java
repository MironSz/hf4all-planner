package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.goals.leaf.AcquireCardLeaf;
import com.hf4all.game.bot.goals.leaf.AquasLeaf;
import com.hf4all.game.bot.goals.leaf.DiscardCardLeaf;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.SimHooks;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The supports a card needs, the goal {@code support-chain[card=ID]} (BOT-KONCEPCJA-3, section 3, layer 2): the card with every
 * support we own (Hand and stacks, as White-Side cards in the Bank's zone) analysed by the engine ({@code Cards.analyze}); what is
 * still unmet - a generator, a reactor for a generator, a radiator for the Therms - is the deck to research. What owned cards
 * already satisfy is ignored.
 * <pre>
 *   distance = card(1 Turn, research.assumedCost) per support deck still missing (each deck's visible top assumed taken)
 * </pre>
 * Boosts: the missing deck's visible top when it makes progress, {@code acquire-card[deck, card=top]} HIGH; else the deck past its
 * useless top, {@code acquire-card[deck, cycle=yes]} LOW (the "!x" of the spec); a spare card sold first while the Hand stops that
 * cycle, {@code discard}.
 */
public final class SupportChainGoal extends Capability {

    public static final String NAME = "support-chain";
    static final List<String> SUPPORTS = List.of("generator", "reactor", "radiator");

    public SupportChainGoal(Map<String, String> args, BotParams params) { super(NAME, args, params); }

    private static final Set<String> EDGES = Set.of(AcquireCardLeaf.NAME, DiscardCardLeaf.NAME);

    public static GoalFactory factory(BotParams params) { return factory(NAME, EDGES, p -> p, p -> new SupportChainGoal(p, params)); }

    private String card() { return arg("card", null); }

    @Override public Set<String> boostsTo() { return EDGES; }

    /** The supports we own as stack cards (Hand cards on their White-Side). */
    static List<CardInst> ownedSupports(GameState g, int me) {
        Player p = g.players.get(me);
        CardDb db = GameData.get().cards;
        List<CardInst> out = new ArrayList<>();
        for (int i = 0; i < p.hand.size(); i++) {
            String id = p.hand.get(i);
            if (!Contracts.isContract(id) && SUPPORTS.contains(db.deckOf(id))) out.add(CardInst.patent(id, "w", 720000 + i));
        }
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s != null) for (CardInst c : s.cards) if (c.crew == null && SUPPORTS.contains(db.deckOf(c.id))) out.add(c);
        }
        return out;
    }

    /** The support deck the card still lacks with these supports ({@code card} first in the analysis), or null when it is supported. */
    static String missing(CardInst card, List<CardInst> supports, String zone) {
        List<CardInst> cards = new ArrayList<>();
        cards.add(card);
        cards.addAll(supports);
        Cards.Analysis an = Cards.analyze(cards, zone);
        if (an.supported[0]) return Cards.chainTherms(an, Cards.chain(an, 0, null)) > an.therms ? "radiator" : null;
        String why = String.join(" ", an.reasons.get(0));
        CardDb db = GameData.get().cards;
        if (why.contains("generator")) {
            for (int j = 1; j < cards.size(); j++)
                if ("generator".equals(db.deckOf(cards.get(j).id)) && !an.supported[j] && String.join(" ", an.reasons.get(j)).contains("reactor")) return "reactor";
            return "generator";
        }
        if (why.contains("reactor")) return "reactor";
        if (why.contains("radiator") || why.contains("therm")) return "radiator";
        return "generator";
    }

    /** The card as a stack card: ours in a stack, else a White-Side copy (in the Hand or not). */
    private CardInst subject(GameState g, int me) {
        Player p = g.players.get(me);
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s != null) for (CardInst c : s.cards) if (card().equals(c.id)) return c;
        }
        return CardInst.patent(card(), "w", 729999);
    }

    private static String zone(GameState g, int me) { return GameData.get().map.zoneOf(StateOps.bankNode(g.players.get(me))); }

    @Override public boolean satisfies(GameState g, int me, Map<String, String> p) {
        SupportChainGoal other = p.get("card") == null || p.get("card").equals(card()) ? this : new SupportChainGoal(p, params);
        return missing(other.subject(g, me), ownedSupports(g, me), zone(g, me)) == null;
    }

    @Override public double distance(GameState g, int me) {
        CardInst c = subject(g, me);
        List<CardInst> h = new ArrayList<>(ownedSupports(g, me));
        String zone = zone(g, me);
        int n = 0;
        for (int k = 0; k < 3; k++) {
            String d = missing(c, h, zone);
            if (d == null) break;
            n++;
            List<String> deck = g.decks.get(d);
            if (deck == null || deck.isEmpty() || !SimHooks.visible(g, deck.get(0))) break;
            h.add(CardInst.patent(deck.get(0), "w", 728000 + k));
        }
        return n * cur.card(1, params.research.assumedCost);
    }

    @Override public String status(GameState g, int me) {
        String d = missing(subject(g, me), ownedSupports(g, me), zone(g, me));
        return d == null ? "supported" : "missing a " + d;
    }

    @Override public List<Boost> boosts(GameState g, int me, GoalContext c) {
        List<Boost> out = new ArrayList<>();
        CardInst subject = subject(g, me);
        List<CardInst> own = ownedSupports(g, me);
        String zone = zone(g, me);
        String d = missing(subject, own, zone);
        if (d == null) return out;
        List<String> deck = g.decks.get(d);
        String top = deck == null || deck.isEmpty() ? null : deck.get(0);
        boolean helps = false;
        if (top != null && SimHooks.visible(g, top)) {
            List<CardInst> with = new ArrayList<>(own);
            with.add(CardInst.patent(top, "w", 727000));
            helps = !d.equals(missing(subject, with, zone));
        }
        String name = GameData.get().cards.def(card()).front().name;
        if (helps) out.add(ask(AcquireCardLeaf.NAME, Map.of("deck", d, "card", top), Boost.Strength.HIGH, "research a " + d + " for " + name));
        else if (AcquireCardLeaf.handBlocksCycle(g, me, params, d)) {
            if (AquasLeaf.spareCount(g, me, ctx) > 0) out.add(Asks.sale(this, params, "room in the Hand to cycle the " + d + " deck for " + name));
        } else out.add(ask(AcquireCardLeaf.NAME, Map.of("deck", d, "cycle", "yes"), Boost.Strength.LOW, "cycle the " + d + " deck for " + name));
        return out;
    }

    /** The sale this goal asked for to make room for a cycle: a Turn of the wait saved (its leaf is this goal's executor, and the distance does not see the Hand). */
    @Override public double manualScore(GameState before, GameState after, MacroAction a, int me) {
        if (!a.servedIds().contains(id()) || Contracts.patentHand(after.players.get(me)) >= Contracts.patentHand(before.players.get(me))) return 0;
        String d = missing(subject(before, me), ownedSupports(before, me), zone(before, me));
        return d != null && AcquireCardLeaf.handBlocksCycle(before, me, params, d) ? cur.turns(1) : 0;
    }
}
