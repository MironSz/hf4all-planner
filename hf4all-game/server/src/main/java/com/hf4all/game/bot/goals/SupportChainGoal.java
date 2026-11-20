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
import com.hf4all.game.model.SimHooks;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.HashSet;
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
 * useless top, {@code acquire-card[deck, cycle=yes]} LOW (the "!x" of the spec).
 */
public final class SupportChainGoal extends Capability {

    public static final String NAME = "support-chain";
    static final List<String> SUPPORTS = List.of("generator", "reactor", "radiator");

    public SupportChainGoal(Map<String, String> args, BotParams params) { super(NAME, args, params); }

    public static GoalFactory factory(BotParams params) { return factory(NAME, Set.of(AcquireCardLeaf.NAME), p -> p, p -> new SupportChainGoal(p, params)); }

    private String card() { return arg("card", null); }

    @Override public Set<String> boostsTo() { return Set.of(AcquireCardLeaf.NAME); }

    /** The supports we own as stack cards (Hand cards on their White-Side), less those the Home Bernal has first claim on. */
    static List<CardInst> ownedSupports(GameState g, int me) { return ownedSupports(g, me, null); }

    /** {@link #ownedSupports(GameState, int)} for the chain of {@code subject}: a Bernal card keeps its own supports ({@link BernalKit#reserved}). */
    static List<CardInst> ownedSupports(GameState g, int me, String subject) {
        Player p = g.players.get(me);
        CardDb db = GameData.get().cards;
        List<CardInst> out = new ArrayList<>();
        boolean bernal = subject != null && !Contracts.isContract(subject) && "bernal".equals(db.deckOf(subject));
        Set<String> bernals = bernal ? Set.of() : BernalKit.reserved(g, me); // the Home Bernal's supports are not another card's
        for (int i = 0; i < p.hand.size(); i++) {
            String id = p.hand.get(i);
            if (!Contracts.isContract(id) && !bernals.contains(id) && SUPPORTS.contains(db.deckOf(id))) out.add(CardInst.patent(id, "w", 720000 + i));
        }
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s != null) for (CardInst c : s.cards) if (c.crew == null && SUPPORTS.contains(db.deckOf(c.id))) out.add(c);
        }
        return out;
    }

    /** The support deck the card still lacks with these supports ({@code card} first in the analysis), or null when it is supported. */
    static String missing(CardInst card, List<CardInst> supports, String zone) { return missing(card, supports, zone, true); }

    /**
     * {@link #missing(CardInst, List, String)}; {@code firstUse} false (IP-11, a GW away from the Bank): the stack as it stands, as
     * {@link GwRocketGoal#lack} judges Operational - a heatsink before its first use.
     */
    static String missing(CardInst card, List<CardInst> supports, String zone, boolean firstUse) {
        List<CardInst> cards = new ArrayList<>();
        cards.add(card);
        cards.addAll(supports);
        Cards.Analysis an = Cards.analyze(firstUse ? FactoryKitGoal.afterFirstUse(cards) : cards, zone);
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

    /**
     * Change 258 (gw-tw-09, B043; the user's rule of 2026-11-11: once the bot owns a GW to build it plans working supports, and buys the cards that
     * work on their White-Side, or on their Black-Side when it can make them): a support counts on its Black-Side too when a Factory of ours makes it
     * (ET production, 1A2a; GwRocketGoal.makers). Seed 3327 (loop g37) P1 Y32-Y64: the Amat-catalyzed Fission-fusion stood in the Rocket 32 years
     * without being Operational.
     */
    static boolean makeable(GameState g, int me, String id) { return !GwRocketGoal.makers(g, me, id).isEmpty(); }

    /** How far {@code cards} (the subject first) is from supported: 10 + the reasons while unsupported, else the Therms short. */
    private static int gap(List<CardInst> cards, String zone) {
        Cards.Analysis an = Cards.analyze(FactoryKitGoal.afterFirstUse(cards), zone);
        if (!an.supported[0]) return 10 + an.reasons.get(0).size();
        return Math.max(0, Cards.chainTherms(an, Cards.chain(an, 0, null)) - an.therms);
    }

    private static List<CardInst> with(CardInst subject, List<CardInst> supports) {
        List<CardInst> cards = new ArrayList<>();
        cards.add(subject);
        cards.addAll(supports);
        return cards;
    }

    /** The owned supports with each Hand card a Factory of ours makes on its Black-Side where that side brings the subject closer (change 258). */
    static List<CardInst> fielded(GameState g, int me, CardInst subject, List<CardInst> own, String zone) {
        List<CardInst> out = new ArrayList<>(own);
        Player p = g.players.get(me);
        for (int i = 0; i < out.size(); i++) {
            CardInst c = out.get(i);
            if (!"w".equals(c.side) || c.uid == null || c.uid < 720000 || c.uid >= 720000 + p.hand.size() || GameData.get().cards.def(c.id).b == null || !makeable(g, me, c.id)) continue;
            List<CardInst> flip = new ArrayList<>(out);
            flip.set(i, CardInst.patent(c.id, "b", c.uid));
            if (gap(with(subject, flip), zone) < gap(with(subject, out), zone)) out = flip;
        }
        return out;
    }

    /** {@code own} plus the card {@code id} on the side that helps the subject most: White, or Black when a Factory of ours makes it (change 258). */
    static List<CardInst> plus(GameState g, int me, CardInst subject, List<CardInst> own, String id, int uid, String zone) {
        List<CardInst> w = new ArrayList<>(own);
        w.add(CardInst.patent(id, "w", uid));
        if (GameData.get().cards.def(id).b == null || !makeable(g, me, id)) return w;
        List<CardInst> b = new ArrayList<>(own);
        b.add(CardInst.patent(id, "b", uid));
        return GameData.get().cards.def(id).w == null || gap(with(subject, b), zone) < gap(with(subject, w), zone) ? b : w;
    }

    /** The card as a stack card: ours in a stack, else a White-Side copy (in the Hand or not). */
    private CardInst subject(GameState g, int me) {
        Player p = g.players.get(me);
        String side = arg("side", null); // change 112: a side of the card's own (a GW's Purple-Side, the TW thruster it promotes to)
        if (side != null) return CardInst.patent(card(), side, 729998);
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s != null) for (CardInst c : s.cards) if (card().equals(c.id)) return c;
        }
        // A GW card has no White-Side: it is made on its Black-Side (1A2a, change 105).
        return CardInst.patent(card(), GameData.get().cards.def(card()).w == null ? "b" : "w", 729999);
    }

    /**
     * IP-11 (idle.gwChainReach): the subject is a GW in a stack of ours away from the Bank - its Hand supports come aboard only ET-produced
     * on their Black-Side at a Factory of ours on the stack's own node (a White-Side is boosted at the Bank only; an ET product lands at its
     * Factory). The stack's node, null when not away.
     */
    private String away(GameState g, int me) {
        if (!params.idle.gwChainReach || arg("side", null) != null || card() == null) return null;
        Player p = g.players.get(me);
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s != null) for (CardInst c : s.cards) if (card().equals(c.id))
                return com.hf4all.game.engine.Isotope.isGw(c) && !s.node.equals(StateOps.bankNode(p)) ? s.node : null;
        }
        return null;
    }

    /** IP-11: card {@code id}'s Black-Side is made by a Factory of ours at {@code node}. */
    static boolean madeAt(GameState g, int me, String id, String node) {
        return GameData.get().cards.def(id).b != null && GwRocketGoal.makers(g, me, id).contains(node);
    }

    /** The supports this chain counts ({@link #ownedSupports}); IP-11: away from the Bank, a Hand card only on a Black-Side we make. */
    private List<CardInst> owned(GameState g, int me) {
        List<CardInst> own = ownedSupports(g, me, card());
        String node = away(g, me);
        if (node == null) return own;
        Player p = g.players.get(me);
        Set<CardInst> here = new HashSet<>(); // stack cards come aboard only from stacks on the GW's node
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s != null && node.equals(s.node)) here.addAll(s.cards);
        }
        List<CardInst> out = new ArrayList<>();
        for (CardInst c : own) {
            boolean hand = "w".equals(c.side) && c.uid != null && c.uid >= 720000 && c.uid < 720000 + p.hand.size();
            if (!hand) { if (here.contains(c)) out.add(c); }
            else if (madeAt(g, me, c.id, node)) out.add(CardInst.patent(c.id, "b", c.uid));
        }
        return out;
    }

    /** {@link #plus}; IP-11 away from the Bank (at {@code node}): only the Black-Side made there, null when it is not (a White-Side is boosted at the Bank). */
    static List<CardInst> reach(GameState g, int me, CardInst subject, List<CardInst> own, String id, int uid, String zone, String node) {
        if (node == null) return plus(g, me, subject, own, id, uid, zone);
        if (!madeAt(g, me, id, node)) return null;
        List<CardInst> b = new ArrayList<>(own);
        b.add(CardInst.patent(id, "b", uid));
        return b;
    }

    /**
     * IP-11: the depth of the first card of deck {@code d} that ends {@code d}'s lack ({@link #reach}), -1 with none - the whole order, as
     * {@link RocketCatalog} reads it (the user's rule of 2026-11-06: the bot sees every deck's order; a simulation's visible set holds only the tops).
     */
    private static int helpsAt(GameState g, int me, CardInst subject, List<CardInst> own, String d, String zone, String node) {
        List<String> deck = g.decks.get(d);
        if (deck == null) return -1;
        for (int i = 0; i < deck.size(); i++) {
            String id = deck.get(i);
            List<CardInst> w = reach(g, me, subject, own, id, 726000 + i, zone, node);
            if (w != null && !d.equals(missing(subject, w, zone, false))) return i;
        }
        return -1;
    }

    private static String zone(GameState g, int me) { return GameData.get().map.zoneOf(StateOps.bankNode(g.players.get(me))); }

    /** The zone the chain works in: the Bank's; IP-11 away from the Bank, the GW stack's own. */
    private String zoneOf(GameState g, int me) {
        String node = away(g, me);
        return node == null ? zone(g, me) : GameData.get().map.zoneOf(node);
    }

    @Override public boolean satisfies(GameState g, int me, Map<String, String> p) {
        SupportChainGoal other = p.get("card") == null || p.get("card").equals(card()) ? this : new SupportChainGoal(p, params);
        CardInst subj = other.subject(g, me);
        String zone = other.zoneOf(g, me);
        return missing(subj, fielded(g, me, subj, other.owned(g, me), zone), zone, other.away(g, me) == null) == null;
    }

    @Override public double distance(GameState g, int me) {
        CardInst c = subject(g, me);
        String zone = zoneOf(g, me);
        List<CardInst> h = new ArrayList<>(fielded(g, me, c, owned(g, me), zone));
        String away = away(g, me);
        int n = 0, cycles = 0;
        for (int k = 0; k < 3; k++) {
            String d = missing(c, h, zone, away == null);
            if (d == null) break;
            n++;
            List<String> deck = g.decks.get(d);
            if (deck == null || deck.isEmpty() || away == null && !SimHooks.visible(g, deck.get(0))) break;
            int at = away != null ? helpsAt(g, me, c, h, d, zone, away) : 0; // IP-11: past a useless top to the first card that helps
            if (at < 0) break;
            cycles += at;
            List<CardInst> nh = reach(g, me, c, h, deck.get(at), 728000 + k, zone, away);
            if (nh == null) break;
            h = nh;
        }
        return n * cur.card(1, params.research.assumedCost) + cur.turns(cycles * params.rocketCatalog.cycleTurns);
    }

    @Override public String status(GameState g, int me) {
        CardInst subj = subject(g, me);
        String zone = zoneOf(g, me);
        String d = missing(subj, fielded(g, me, subj, owned(g, me), zone), zone, away(g, me) == null);
        return d == null ? "supported" : "missing a " + d;
    }

    @Override public List<Boost> boosts(GameState g, int me, GoalContext c) {
        List<Boost> out = new ArrayList<>();
        CardInst subject = subject(g, me);
        String zone = zoneOf(g, me);
        List<CardInst> own = fielded(g, me, subject, owned(g, me), zone);
        boolean firstUse = away(g, me) == null;
        String d = missing(subject, own, zone, firstUse);
        if (d == null) return out;
        List<String> deck = g.decks.get(d);
        String top = deck == null || deck.isEmpty() ? null : deck.get(0);
        boolean helps = false;
        if (top != null && (SimHooks.visible(g, top) || away(g, me) != null)) {
            List<CardInst> w = reach(g, me, subject, own, top, 727000, zone, away(g, me));
            helps = w != null && !d.equals(missing(subject, w, zone, firstUse));
        }
        String name = GameData.get().cards.def(card()).front().name;
        if (!helps && top != null && away(g, me) != null) { // IP-11: the deck cycled toward the first card that helps, asked HIGH
            int at = helpsAt(g, me, subject, own, d, zone, away(g, me));
            if (at > 0) {
                out.add(ask(AcquireCardLeaf.NAME, Map.of("deck", d, "cycle", "yes"), Boost.Strength.HIGH, "cycle the " + d + " deck for " + name + ": "
                        + GameData.get().cards.def(deck.get(at)).front().name + " lies at depth " + at));
                return out;
            }
        }
        if (helps) out.add(ask(AcquireCardLeaf.NAME, Map.of("deck", d, "card", top), Boost.Strength.HIGH, "research a " + d + " for " + name));
        else out.add(ask(AcquireCardLeaf.NAME, Map.of("deck", d, "cycle", "yes"), Boost.Strength.LOW, "cycle the " + d + " deck for " + name));
        return out;
    }
}
