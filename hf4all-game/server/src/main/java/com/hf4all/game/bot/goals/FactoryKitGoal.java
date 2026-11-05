package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.bot.goals.leaf.AcquireCardLeaf;
import com.hf4all.game.bot.goals.leaf.BoostLeaf;
import com.hf4all.game.bot.goals.leaf.DiscardCardLeaf;
import com.hf4all.game.bot.goals.leaf.TransferLeaf;
import com.hf4all.game.bot.goals.leaf.WriteOffLeaf;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.Actions;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.SimHooks;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A factory kit, the goal {@code factory-kit[type=S|M|C|V|D|H|any]} (BOT-KONCEPCJA-3, section 3, layer 2; v2's FactoryNetworkGoal stages
 * 1-2): an Operational robonaut + refinery pair with its supports, checked on a hypothetical stack in the Bank's zone (no Human is needed:
 * I6, I7), the lowest ISRU first ({@link #kit}); the Hand's kit boosted only when a ship can fly it at once ({@link FactoryNetworkGoal#kitFlies}),
 * not while the Home Bernal goal is active (a kit in LEO has no fuel once a Home Bernal is anchored, 2B3a; the research goes on), and
 * when a dry-run industrialization works ({@link #industrializes}). Satisfied once the kit is on the map. The type names the instance (the Factory network's wanted
 * type); the kit itself is of any type, as in v2.
 * <pre>
 *   distance = (missing decks but the robonaut) x card(1 Turn, research.assumedCost) + turns(1) to cycle a useless top
 *              (the robonaut deck is the robonaut goal's to price: one owner per deck)
 *              + turns(1) + aquas(quote of the kit with the deck tops it assumes taken; with no pair in sight the Hand's kit cards + CARD_COST x missing decks) for the boost
 *              turns(1) + aquas(quote) with the kit complete in the Hand; 0 on the map
 *              + aquas(the recall's quote) + turns(RECALL_TURNS) while the kit's cards lie in LEO with the Bank elsewhere
 *                (the recall gains the fraction, the boost after it the rest; the fetch gains all of it when the cards come aboard)
 * </pre>
 * The quote is the boost's cost, not the Aquas short of it: the money in hand is the Aquas leaf's to price (one owner per cost).
 * The boost is priced before the kit is complete too, so the last card does not add it to the distance, nor does the anchoring
 * of a Bernal in flight ({@link #plannedQuote}: its supports count as Hand cards, the boost as one to the Home Bernal).
 * Boosts: a robonaut ({@code robonaut[isru<=99]} HIGH), the refinery or the support deck the pair lacks ({@code acquire-card}
 * HIGH, a cycle of a useless top), the kit's boost
 * ({@code boost} MID) or a sale for its money ({@code discard} MID); the way to its cards lying in LEO that the Factory network chose
 * ({@link FactoryNetworkGoal.LeoCards}): their recall ({@code write-off} of these cards) or, with the Rocket there, their transfer aboard.
 */
public final class FactoryKitGoal extends Capability {

    public static final String NAME = "factory-kit";

    public FactoryKitGoal(Map<String, String> args, BotParams params) { super(NAME, args, params); }

    private static final Set<String> EDGES = Set.of(RobonautGoal.NAME, AcquireCardLeaf.NAME, BoostLeaf.NAME, DiscardCardLeaf.NAME, WriteOffLeaf.NAME, TransferLeaf.NAME);

    public static GoalFactory factory(BotParams params) { return factory(NAME, EDGES, p -> p, p -> new FactoryKitGoal(p, params)); }

    @Override public Set<String> boostsTo() { return EDGES; }

    @Override public boolean satisfies(GameState g, int me, Map<String, String> p) {
        Kit kit = kit(g, me, ctx);
        return kit.onMap() && FactoryNetworkGoal.leoCards(g, me, kit).isEmpty();
    }

    @Override public double distance(GameState g, int me) {
        Kit kit = kit(g, me, ctx);
        List<Integer> lying = FactoryNetworkGoal.leoCards(g, me, kit);
        if (!lying.isEmpty()) {
            Integer recall = recallQuote(g, me, kit, lying, ctx);
            return cur.turns(1) + cur.aquas(plannedQuote(g, me, kit) + (recall == null ? CARD_COST * lying.size() : recall)) + cur.turns(RECALL_TURNS);
        }
        if (kit.onMap()) return 0;
        if (kit.complete()) return cur.turns(1) + cur.aquas(plannedQuote(g, me, kit));
        long decks = kit.missing().stream().filter(d -> !"robonaut".equals(d)).count();
        return decks * cur.card(1, params.research.assumedCost) + (kit.cycle() ? cur.turns(1) : 0) + cur.turns(1) + cur.aquas(plannedQuote(g, me, kit));
    }

    @Override public String status(GameState g, int me) {
        Kit kit = kit(g, me, ctx);
        return kit.onMap() ? "on the map" : kit.complete() ? "in the Hand: " + names(kit) : "missing " + kit.missing();
    }

    @Override public List<Boost> boosts(GameState g, int me, GoalContext c) {
        List<Boost> out = new ArrayList<>();
        if (!ourTurn(g, me)) return out;
        Player p = g.players.get(me);
        Kit kit = kit(g, me, ctx);
        out.addAll(leoAsks(g, me));
        if (kit.onMap()) return out;
        if (!kit.complete()) {
            String d = kit.missing().isEmpty() ? null : kit.missing().get(0);
            if (d == null || !AcquireCardLeaf.available(g, me, d)) return out;
            if ("robonaut".equals(d)) {
                out.add(ask(RobonautGoal.NAME, Map.of("isru", "99"), Boost.Strength.HIGH, "a robonaut for the factory kit"));
                return out;
            }
            String top = BernalKit.topName(g, d);
            Map<String, String> a = kit.cycle() ? Map.of("deck", d, "cycle", "yes") : Map.of("deck", d);
            out.add(ask(AcquireCardLeaf.NAME, a, Boost.Strength.HIGH, (kit.cycle() ? "cycle the " + d + " deck (research " : "research ") + top + (kit.cycle() ? " to sell)" : " for the factory kit")));
            return out;
        }
        List<String> ids = new ArrayList<>();
        for (GoodRocketGoal.Owned o : kit.cards()) if (o.handIdx() >= 0) {
            if (o.handIdx() >= p.hand.size()) { // the flying Bernal's supports reach the Hand at its anchoring
                if (ctx != null && ctx.log() != null && g.sim == null) ctx.log().note(g, me, FactoryNetworkGoal.ID + ": the kit counts a card not in the Hand yet (index " + o.handIdx() + " of " + p.hand.size() + "): no boost asked");
                return out;
            }
            ids.add(p.hand.get(o.handIdx()));
        }
        int quote = quote(g, me, kit, 0, ctx);
        boolean toHome = BernalStack.hasHome(p);
        if (FactoryNetworkGoal.homeFirst(g, me, ctx)) { // the research goes on, the boost waits for the Home Bernal
            if (ctx != null && ctx.log() != null && g.sim == null) ctx.log().note(g, me, FactoryNetworkGoal.ID + ": the Home Bernal first: the kit waits in the Hand");
        } else if (!FactoryNetworkGoal.kitFlies(g, me, kit, ctx)) { // the kit stays in the Hand until a ship can fly it (the transport's rendezvous)
            if (ctx != null && ctx.log() != null && g.sim == null) ctx.log().note(g, me, FactoryNetworkGoal.ID + ": no ship for the kit at the Bank: the kit waits in the Hand");
        } else if (!industrializes(g, me, kit)) {
            if (ctx != null && ctx.log() != null && g.sim == null) ctx.log().note(g, me, FactoryNetworkGoal.ID + ": the kit " + names(kit) + " would not industrialize (dry run): not boosted");
        } else if (p.aquas >= quote) {
            out.add(ask(BoostLeaf.NAME, BoostLeaf.args(ids, toHome ? "home" : "leo", null), Boost.Strength.MID, "boost the factory kit " + names(kit) + (toHome ? " to the Home Bernal" : " to LEO") + " for " + quote));
        } else {
            out.add(ask(DiscardCardLeaf.NAME, Map.of("card", DiscardCardLeaf.SPARE), Boost.Strength.MID, "money for the factory kit"));
        }
        return out;
    }

    /** The way to the kit's cards in LEO the Factory network chose: the free action that takes them (the planner counts its gain on this goal, the one that prices them). */
    private List<Boost> leoAsks(GameState g, int me) {
        if (ctx == null) return List.of();
        for (com.hf4all.game.bot.Goal goal : ctx.goals()) {
            if (!(goal instanceof FactoryNetworkGoal fn)) continue;
            FactoryNetworkGoal.Assessment a = fn.assess(g, me);
            FactoryNetworkGoal.LeoCards leo = a.site() == null ? null : a.site().leo();
            if (leo == null) return List.of();
            if (leo.recall())
                return g.players.get(me).aquas - params.economy.reserveAquas < leo.aquas() ? List.of()
                        : List.of(ask(WriteOffLeaf.NAME, Map.of("stack", "leo", "cards", "only", "uids", joined(leo.uids())), Boost.Strength.MID, "the kit's cards from LEO to the Hand"));
            return leo.toLeo() != null ? List.of() : List.of(ask(TransferLeaf.NAME, TransferLeaf.args("leo", "rocket", leo.uids()), Boost.Strength.MID, "the kit's cards aboard in LEO"));
        }
        return List.of();
    }

    private static String joined(List<Integer> uids) {
        List<String> out = new ArrayList<>();
        for (Integer u : uids) out.add(String.valueOf(u));
        return String.join(",", out);
    }

    /* ---------------------------------------------------------------- the kit (v2 FactoryNetworkGoal) */

    public static final List<String> SUPPORTS = List.of("generator", "reactor", "radiator");
    /** Aquas a missing kit card is assumed to add to the boost. */
    public static final int CARD_COST = 3;
    /** What the recall of the kit's cards from LEO gains on its own (a free action; the boost after it keeps the price). */
    static final double RECALL_TURNS = 0.25;

    /** The kit: its cards (as owned or imagined), whether it is complete, the decks still missing, a cycle needed, the robonaut's ISRU. */
    public record Kit(List<GoodRocketGoal.Owned> cards, boolean complete, List<String> missing, boolean cycle, int isru) {
        boolean inHand() { return cards.stream().anyMatch(o -> o.handIdx() >= 0); }
        boolean onMap() { return complete && cards.stream().noneMatch(o -> o.handIdx() >= 0); }
    }


    /** The robonauts, refineries and supports the player owns (Hand, the Rocket, LEO, an anchored Bernal's stack). */
    public static List<GoodRocketGoal.Owned> owned(GameState g, int me) { return owned(g, me, true); }

    /**
     * Do the supports riding in a Bernal Stack not anchored yet count as the kit's (Hand cards to be, at the anchoring)? Only while the Home
     * Bernal still comes first ({@link HomeBernalGoal#comesFirst}): game 1 of 2026-11-04, P2 - the Bernal never flew, its two supports were
     * "the Hand's" for 27 years and the kit's boost was never asked (the Hand index beyond the Hand ends {@link #boosts}).
     */
    public static boolean bernalSupports(GameState g, int me, GoalContext ctx) {
        if (ctx == null) return true;
        for (com.hf4all.game.bot.Goal goal : ctx.goals()) if (goal instanceof HomeBernalGoal hb) return hb.active(g, me) && hb.comesFirst(g);
        return true;
    }

    /** {@code bernalSupports}: count the supports of a Bernal Stack not anchored yet as Hand cards to be. */
    public static List<GoodRocketGoal.Owned> owned(GameState g, int me, boolean bernalSupports) {
        Player p = g.players.get(me);
        CardDb db = GameData.get().cards;
        List<GoodRocketGoal.Owned> out = new ArrayList<>();
        java.util.Set<String> bernals = BernalKit.reserved(g, me); // the Home Bernal's supports are not the kit's
        for (int i = 0; i < p.hand.size(); i++) {
            String id = p.hand.get(i);
            if (Contracts.isContract(id) || bernals.contains(id)) continue;
            String deck = db.deckOf(id);
            if (kitDeck(deck)) out.add(new GoodRocketGoal.Owned(CardInst.patent(id, "w", 700000 + i), i, deck));
        }
        int virtual = p.hand.size(); // the flying Bernal's supports: Hand cards to be (anchoring decommissions them to the Hand)
        for (String k : List.of(BernalStack.KALPANA, BernalStack.STANFORD)) {
            Stack s = p.stacks.get(k);
            if (s == null || BernalStack.isAnchored(s) || !bernalSupports) continue;
            for (CardInst c : s.cards) {
                if (c.crew != null || BernalStack.isBernalCard(c) || Contracts.isContractCard(c)) continue;
                String deck = db.deckOf(c.id);
                if (kitDeck(deck)) out.add(new GoodRocketGoal.Owned(CardInst.patent(c.id, "w", 700000 + virtual), virtual++, deck));
            }
        }
        for (String k : List.of("rocket", "leo", BernalStack.KALPANA, BernalStack.STANFORD)) {
            Stack s = p.stacks.get(k);
            if (s == null || (BernalStack.isKey(k) && !BernalStack.isAnchored(s))) continue;
            for (CardInst c : s.cards) {
                if (c.crew != null || BernalStack.isBernalCard(c) || Contracts.isContractCard(c)) continue;
                String deck = db.deckOf(c.id);
                if (kitDeck(deck)) out.add(new GoodRocketGoal.Owned(c, -1, deck));
            }
        }
        return out;
    }

    public static boolean kitDeck(String deck) { return "robonaut".equals(deck) || "refinery".equals(deck) || SUPPORTS.contains(deck); }

    /** The kit from the owned cards (the visible deck tops assumed taken when the kit is incomplete); memoised per plan. */
    public static Kit kit(GameState g, int me, GoalContext ctx) {
        boolean bernal = bernalSupports(g, me, ctx);
        List<GoodRocketGoal.Owned> own = owned(g, me, bernal);
        List<String> sig = new ArrayList<>();
        sig.add(bernal ? "+bernal" : "-bernal");
        for (GoodRocketGoal.Owned o : own) sig.add(o.card().id + (o.handIdx() >= 0 ? "@h" + o.handIdx() : "@s" + o.card().uid));
        List<String> tops = new ArrayList<>();
        for (String d : List.of("robonaut", "refinery", "generator", "reactor", "radiator")) {
            List<String> deck = g.decks.get(d);
            tops.add(deck == null || deck.isEmpty() || !SimHooks.visible(g, deck.get(0)) ? "-" : deck.get(0));
        }
        Object mk = List.of("factoryKit", me, sig, tops);
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        if (m != null && m.containsKey(mk)) return (Kit) m.get(mk);
        Kit k = planKit(g, me, own);
        if (m != null) m.put(mk, k);
        return k;
    }

    private static Kit planKit(GameState g, int me, List<GoodRocketGoal.Owned> own) {
        String zone = GameData.get().map.zoneOf(StateOps.bankNode(g.players.get(me)));
        Kit best = pair(g, me, own, zone);
        if (best != null) return best;
        List<GoodRocketGoal.Owned> h = new ArrayList<>(own);
        List<String> missing = new ArrayList<>();
        boolean cycle = false;
        for (int k = 0; k < 4; k++) {
            String d = missingDeck(h, zone);
            if (!missing.isEmpty() && missing.get(missing.size() - 1).equals(d)) { // the top taken was not enough
                Integer therms = Cards.stats(h.get(h.size() - 1).card()).therms;
                if ("radiator".equals(d) && therms != null && therms > 0) missing.add(d); // its Therms count: one more radiator, not a useless top
                else cycle = missing.size() == 1;
                break;
            }
            missing.add(d);
            List<String> deck = g.decks.get(d);
            if (deck == null || deck.isEmpty() || !SimHooks.visible(g, deck.get(0))) break;
            String top = deck.get(0);
            if (h.stream().anyMatch(o -> o.card().id.equals(top))) break;
            h.add(new GoodRocketGoal.Owned(CardInst.patent(top, "w", 710000 + k), 1000 + k, d));
            Kit kit = pair(g, me, h, zone);
            if (kit != null) return new Kit(kit.cards(), false, missing, cycle, kit.isru());
        }
        return new Kit(List.of(), false, missing, cycle, 99);
    }

    /** The best Operational robonaut + refinery pair (lowest ISRU as the engine reads it, then fewest cards), with the supports it needs; null when none. */
    private static Kit pair(GameState g, int me, List<GoodRocketGoal.Owned> own, String zone) {
        List<GoodRocketGoal.Owned> robos = own.stream().filter(o -> "robonaut".equals(o.deck())).toList();
        List<GoodRocketGoal.Owned> refs = own.stream().filter(o -> "refinery".equals(o.deck())).toList();
        List<GoodRocketGoal.Owned> sups = own.stream().filter(o -> SUPPORTS.contains(o.deck())).toList();
        Kit best = null;
        for (GoodRocketGoal.Owned r : robos) for (GoodRocketGoal.Owned f : refs) {
            List<GoodRocketGoal.Owned> kit = new ArrayList<>(List.of(r, f));
            kit.addAll(sups);
            if (!works(kit, zone)) continue;
            for (GoodRocketGoal.Owned s : sups) {
                List<GoodRocketGoal.Owned> less = new ArrayList<>(kit);
                less.remove(s);
                if (works(less, zone)) kit = less;
            }
            List<CardInst> cards = new ArrayList<>();
            for (GoodRocketGoal.Owned o : kit) cards.add(o.card());
            int isru = Operations.isruOnStack(g, g.players.get(me), cards, zone, 0);
            Kit k = new Kit(kit, true, List.of(), false, isru);
            if (best == null || isru < best.isru() || (isru == best.isru() && kit.size() < best.cards().size())) best = k;
        }
        return best;
    }

    /**
     * The robonaut (index 0) Operational and the refinery (index 1) supported, on a stack of the kit alone. A heatsink fountain radiator
     * counts as its light side: it flips after its first use (Actions.useCooling), and a kit's first use is the prospect itself (seed 19 P0
     * Y48-Y60, 2026-11-04: the kit on Mars with a Li Heatsink Fountain of 5 Therms, 1 once used, was Operational to prospect and dead right
     * after, so the simulation saw the stranded kit behind every prospect and the Rocket stood on the Site for the rest of the game).
     */
    private static boolean works(List<GoodRocketGoal.Owned> kit, String zone) {
        List<CardInst> cards = new ArrayList<>();
        for (GoodRocketGoal.Owned o : kit) cards.add(afterFirstUse(o.card()));
        Cards.Analysis an = Cards.analyze(cards, zone);
        if (!Cards.operational(an, 0) || !an.supported[1]) return false;
        // Industrialization as the engine sees it (Operations.forIndustrialization): a card with ab:noIndustrialize supports nothing then.
        List<CardInst> ind = new ArrayList<>();
        for (CardInst c : cards) {
            if (!Cards.stats(c).ab("noIndustrialize")) { ind.add(c); continue; }
            CardInst x = com.hf4all.game.util.Json.read(com.hf4all.game.util.Json.write(c), CardInst.class);
            x.nonOp = true;
            ind.add(x);
        }
        Cards.Analysis ai = Cards.analyze(ind, zone);
        return ai.supported[0] && ai.supported[1];
    }

    /** The card as it is after its first use: a heavy heatsink fountain radiator on its light side (a copy), any other card itself. */
    static CardInst afterFirstUse(CardInst c) {
        if (c.crew != null || c.isLight() || !Cards.stats(c).ab("fountain")) return c;
        CardInst x = com.hf4all.game.util.Json.read(com.hf4all.game.util.Json.write(c), CardInst.class);
        x.orient = "light";
        return x;
    }

    /**
     * The dry run before the boost: the kit in a Rocket on a Site of ours (the Claim synthesized on a simulation copy); true when
     * {@code Operations.industrializeOptions} offers the industrialization there.
     */
    public static boolean industrializes(GameState g, int me, Kit kit) {
        try {
            GameState c = com.hf4all.game.bot.Sim.asCurrent(g, me);
            Player p = c.players.get(me);
            String site = null;
            for (GameMap.Node n : GameData.get().map.sites()) { Site st = c.sites.get(n.id); if (st == null || (st.claim == null && !st.factory)) { site = n.id; break; } }
            if (site == null) return true;
            Site st = StateOps.site(c, site);
            st.claim = me;
            st.factory = false;
            Stack r = Stack.at(site);
            for (GoodRocketGoal.Owned o : kit.cards()) r.cards.add(com.hf4all.game.util.Json.read(com.hf4all.game.util.Json.write(o.card()), CardInst.class));
            p.stacks.rocket = r;
            for (Operations.IndustrializeOpt o : Operations.industrializeOptions(c)) if (o.node.equals(site) && !o.robos.isEmpty() && !o.refs.isEmpty()) return true;
            return false;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * Does the plan count on this owned card? A card of the kit; with no pair in sight what {@link #missingDeck} works from: the
     * first robonaut, the first refinery, every support.
     */
    public static boolean countsOn(Kit kit, GameState g, int me, String cardId) {
        if (!kit.cards().isEmpty()) return kit.cards().stream().anyMatch(o -> o.card().id.equals(cardId));
        List<GoodRocketGoal.Owned> own = owned(g, me);
        for (String d : List.of("robonaut", "refinery")) {
            GoodRocketGoal.Owned first = own.stream().filter(o -> d.equals(o.deck())).findFirst().orElse(null);
            if (first != null && first.card().id.equals(cardId)) return true;
        }
        return own.stream().anyMatch(o -> SUPPORTS.contains(o.deck()) && o.card().id.equals(cardId));
    }

    /** The deck the kit needs next: a robonaut, a refinery, or the support its pair lacks. */
    static String missingDeck(List<GoodRocketGoal.Owned> own, String zone) {
        GoodRocketGoal.Owned r = own.stream().filter(o -> "robonaut".equals(o.deck())).findFirst().orElse(null);
        if (r == null) return "robonaut";
        GoodRocketGoal.Owned f = own.stream().filter(o -> "refinery".equals(o.deck())).findFirst().orElse(null);
        if (f == null) return "refinery";
        List<CardInst> cards = new ArrayList<>(List.of(r.card(), f.card()));
        for (GoodRocketGoal.Owned o : own) if (SUPPORTS.contains(o.deck())) cards.add(o.card());
        Cards.Analysis an = Cards.analyze(cards, zone);
        String why = (an.supported[0] ? "" : String.join(" ", an.reasons.get(0))) + " " + (an.supported[1] ? "" : String.join(" ", an.reasons.get(1)));
        if (why.contains("reactor")) return "reactor";
        if (why.contains("generator")) {
            for (int j = 2; j < cards.size(); j++) // a generator of ours that lacks a reactor: the reactor is what is missing (as SupportChainGoal.missing)
                if ("generator".equals(GameData.get().cards.deckOf(cards.get(j).id)) && !an.supported[j] && String.join(" ", an.reasons.get(j)).contains("reactor")) return "reactor";
            return "generator";
        }
        if (an.supported[0] && an.supported[1]) return "radiator"; // supported but short of Therms
        return "generator";
    }

    public static String names(Kit kit) {
        List<String> out = new ArrayList<>();
        for (GoodRocketGoal.Owned o : kit.cards()) out.add(GameData.get().cards.def(o.card().id).front().name);
        return out.toString();
    }

    /** The kit's pair Operational in this stack, or null. */
    public static Kit kitIn(GameState g, int me, Stack s, String zone) {
        if (s == null) return null;
        CardDb db = GameData.get().cards;
        List<GoodRocketGoal.Owned> own = new ArrayList<>();
        for (CardInst c : s.cards) {
            if (c.crew != null) continue;
            String deck = db.deckOf(c.id);
            if (kitDeck(deck)) own.add(new GoodRocketGoal.Owned(c, -1, deck));
        }
        return pair(g, me, own, zone);
    }

    /**
     * The boost of the kit as it will be, for the distance: the quote (on a copy) with the Hand cards to be in the Hand - the deck
     * tops it assumes taken, the flying Bernal's supports - and doubled for a Bernal in flight, the Home Bernal the kit will go to,
     * so neither the last card nor the anchoring moves it. When no top completes a pair: every kit card of the Hand and
     * {@link #CARD_COST} per missing deck.
     */
    private int plannedQuote(GameState g, int me, Kit kit) {
        Player p = g.players.get(me);
        boolean noPair = kit.cards().isEmpty() && !kit.complete();
        List<GoodRocketGoal.Owned> held = noPair ? owned(g, me, bernalSupports(g, me, ctx)) : kit.cards();
        boolean inFlight = !BernalStack.hasHome(p) && BernalKit.bernalStack(p) != null;
        List<String> sig = new ArrayList<>();
        for (GoodRocketGoal.Owned o : held) if (o.handIdx() >= 0) sig.add(o.card().id);
        Object mk = List.of("plannedQuote", me, sig, List.copyOf(p.hand), noPair ? kit.missing().size() : 0, inFlight, BernalStack.hasHome(p));
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        if (m != null && m.containsKey(mk)) return (Integer) m.get(mk);
        GameState c = Sim.asCurrent(g, me);
        List<String> hand = c.players.get(me).hand;
        List<GoodRocketGoal.Owned> cards = new ArrayList<>();
        for (GoodRocketGoal.Owned o : held) {
            if (o.handIdx() < 0) continue; // on the map: nothing to boost
            if (o.handIdx() < p.hand.size()) { cards.add(o); continue; }
            hand.add(o.card().id);
            cards.add(new GoodRocketGoal.Owned(o.card(), hand.size() - 1, o.deck()));
        }
        int q = quote(c, me, new Kit(cards, true, List.of(), false, kit.isru()), 0, ctx) * (inFlight ? BernalStack.HOME_BOOST_FACTOR : 1) + (noPair ? CARD_COST * kit.missing().size() : 0);
        if (m != null) m.put(mk, q);
        return q;
    }

    /** What boosting the kit's Hand cards costs (to the Home Bernal when there is one), plus {@code extra}. */
    /**
     * The Aquas the kit's boost costs more with its cards {@code uids} recalled from LEO to the Hand (G6, read on a copy), null when they
     * cannot go or the kit is not whole in the Hand.
     */
    static Integer recallQuote(GameState g, int me, Kit kit, List<Integer> uids, GoalContext ctx) {
        try {
            GameState c = Sim.asCurrent(g, me);
            Stack leo = c.players.get(me).stacks.leo;
            for (int i = leo.cards.size() - 1; i >= 0; i--)
                if (leo.cards.get(i).uid != null && uids.contains(leo.cards.get(i).uid)) Actions.voluntaryDecommission(c, "leo", i);
            Kit after = kit(c, me, ctx);
            return after.complete() ? Math.max(0, quote(c, me, after, 0, ctx) - quote(g, me, kit, 0, ctx)) : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    public static int quote(GameState g, int me, Kit kit, int extra, GoalContext ctx) {
        List<Integer> idxs = new ArrayList<>();
        for (GoodRocketGoal.Owned o : kit.cards()) if (o.handIdx() >= 0 && o.handIdx() < g.players.get(me).hand.size()) idxs.add(o.handIdx());
        if (idxs.isEmpty()) return extra;
        boolean toHome = BernalStack.hasHome(g.players.get(me));
        Object mk = List.of("factoryQuote", me, idxs, List.copyOf(g.players.get(me).hand), toHome);
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        if (m != null && m.containsKey(mk)) return (Integer) m.get(mk) + extra;
        int cost;
        try {
            GameState c = Sim.asCurrent(g, me);
            List<Operations.BoostItem> items = new ArrayList<>();
            for (int i : idxs) items.add(new Operations.BoostItem(i, null));
            cost = Operations.boostQuote(c, items, toHome, null);
        } catch (RuntimeException e) {
            cost = CARD_COST * idxs.size();
        }
        if (m != null) m.put(mk, cost);
        return cost + extra;
    }
}
