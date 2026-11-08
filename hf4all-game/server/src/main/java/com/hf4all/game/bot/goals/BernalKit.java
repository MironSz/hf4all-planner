package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Engines;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.SimHooks;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The Bernal knowledge shared by the stage-1 {@code HomeBernalProject} and the {@link HomeBernalGoal}: which Hand cards make
 * a boosted Bernal fly (the bundle, found by boosting on copies, no dice), what it still lacks, and which generators and
 * reactors are worth having (WNIOSKI 1).
 */
public final class BernalKit {

    private BernalKit() {}

    /** A set of Hand cards (the Bernal and its supports) whose boosted stack flies: their indices, names, boost cost and best net thrust. */
    public record Bundle(List<Integer> handIdxs, List<String> names, int cost, int net) {}

    /** The cheapest set of Hand cards (the Bernal, a generator, radiators / a reactor as needed) whose boosted stack flies, or null. */
    public static Bundle bestBundle(GameState g, int pi) {
        List<Bundle> all = bundles(g, pi);
        return all.isEmpty() ? null : all.get(0);
    }

    /** Every set of Hand cards whose boosted stack flies (net thrust >= 1 empty), the cheapest first (then the fastest). */
    public static List<Bundle> bundles(GameState g, int pi) {
        Player p = g.players.get(pi);
        List<Bundle> out = new ArrayList<>();
        CardDb db = GameData.get().cards;
        int bi = handIndex(p, "bernal");
        if (bi < 0) return out;
        List<Integer> gens = new ArrayList<>(), rads = new ArrayList<>(), reactors = new ArrayList<>();
        for (int i = 0; i < p.hand.size(); i++) {
            String deck = Contracts.isContract(p.hand.get(i)) ? "contract" : db.deckOf(p.hand.get(i));
            if ("generator".equals(deck)) gens.add(i);
            if ("radiator".equals(deck)) rads.add(i);
            if ("reactor".equals(deck)) reactors.add(i);
        }
        if (BernalStack.freeFigures(p).isEmpty()) return out;
        String fig = BernalStack.freeFigures(p).get(0);
        List<List<Integer>> tries = new ArrayList<>();
        List<Integer> someRads = rads.size() > 4 ? rads.subList(0, 4) : rads;
        for (int gi : gens) {
            List<Integer> xs = new ArrayList<>(reactors);
            xs.add(0, -1); // without a reactor first
            for (int xi : xs) {
                for (int mask = 0; mask < (1 << someRads.size()); mask++) {
                    List<Integer> idxs = new ArrayList<>(List.of(bi, gi));
                    if (xi >= 0) idxs.add(xi);
                    for (int k = 0; k < someRads.size(); k++) if ((mask & (1 << k)) != 0) idxs.add(someRads.get(k));
                    tries.add(idxs);
                }
            }
        }
        for (List<Integer> idxs : tries) {
            Bundle b = tryBundle(g, pi, idxs, fig);
            if (b != null) out.add(b);
        }
        out.sort(java.util.Comparator.comparingInt(Bundle::cost).thenComparing(java.util.Comparator.comparingInt(Bundle::net).reversed()));
        return out;
    }

    /** {@link #bestBundle} memoised by what it depends on (the Hand and the free figures). */
    public static Bundle bestBundle(GameState g, int pi, Map<Object, Object> memo) {
        if (memo == null) return bestBundle(g, pi);
        Player p = g.players.get(pi);
        Object key = List.of("bundle", pi, List.copyOf(p.hand), BernalStack.freeFigures(p));
        if (memo.containsKey(key)) return (Bundle) memo.get(key);
        Bundle b = bestBundle(g, pi);
        memo.put(key, b);
        return b;
    }

    /** Why each candidate bundle fails (for the decision log). */
    public static List<String> bundleFailures(GameState g, int pi) {
        List<String> out = new ArrayList<>();
        Player p = g.players.get(pi);
        CardDb db = GameData.get().cards;
        int bi = handIndex(p, "bernal");
        if (bi < 0) return out;
        if (BernalStack.freeFigures(p).isEmpty()) { out.add("both Bernal figures are on the map"); return out; }
        String fig = BernalStack.freeFigures(p).get(0);
        List<Integer> supports = new ArrayList<>();
        for (int i = 0; i < p.hand.size(); i++) {
            String deck = Contracts.isContract(p.hand.get(i)) ? "contract" : db.deckOf(p.hand.get(i));
            if ("generator".equals(deck) || "radiator".equals(deck) || "reactor".equals(deck)) supports.add(i);
        }
        List<Integer> all = new ArrayList<>(List.of(bi));
        all.addAll(supports);
        List<String> names = new ArrayList<>();
        for (int i : all) names.add(db.def(p.hand.get(i)).front().name);
        GameState sc = Sim.asCurrent(g, pi);
        Player sp = sc.players.get(pi);
        sp.aquas = 999;
        try {
            List<Operations.BoostItem> bis = new ArrayList<>();
            for (int i : all) bis.add(new Operations.BoostItem(i, null));
            Operations.boost(sc, bis, fig, false, null);
        } catch (RuntimeException e) {
            out.add(names + ": boost refused: " + e.getMessage());
            return out;
        }
        sc.turn = com.hf4all.game.model.Turn.fresh();
        for (var pl : com.hf4all.game.engine.Movement.thrustOptions(sc, null, fig)) out.add(names + ": " + pl.name + " -> " + (pl.ok ? "net " + pl.net : pl.reason));
        if (out.isEmpty()) out.add(names + ": no thrust triangle in the Bernal Stack");
        return out;
    }

    /** Boost the cards on a copy (no dice) and read the Bernal Stack's engines there. */
    static Bundle tryBundle(GameState g, int pi, List<Integer> idxs, String fig) {
        long t0 = System.nanoTime();
        try {
            return tryBundleNow(g, pi, idxs, fig);
        } finally {
            com.hf4all.game.bot.Profile.add(com.hf4all.game.bot.Profile.BUNDLES, System.nanoTime() - t0);
            com.hf4all.game.bot.Profile.add(com.hf4all.game.bot.Profile.BUNDLE_N, 1);
        }
    }

    private static Bundle tryBundleNow(GameState g, int pi, List<Integer> idxs, String fig) {
        GameState sc = Sim.asCurrent(g, pi);
        Player sp = sc.players.get(pi);
        sp.aquas = 999;
        List<String> names = new ArrayList<>();
        for (int i : idxs) names.add(GameData.get().cards.def(sp.hand.get(i)).front().name);
        int cost;
        try {
            List<Operations.BoostItem> bis = new ArrayList<>();
            for (int i : idxs) bis.add(new Operations.BoostItem(i, null));
            cost = Operations.boostQuote(sc, bis, false, null);
            Operations.boost(sc, bis, fig, false, null);
        } catch (RuntimeException e) {
            return null;
        }
        sc.turn = com.hf4all.game.model.Turn.fresh();
        int net = 0;
        for (Engines.Handle h : Engines.of(sc, fig)) net = Math.max(net, h.net());
        if (net < 1 || !HomeBernalGoal.holdsAfterFlight(sp.stacks.get(fig))) return null;
        return new Bundle(idxs, names, cost, net);
    }

    /**
     * The Hand cards the Home Bernal has first claim on while no Home is anchored: the rocket, the factory kit and a support chain
     * do not count them as theirs (the Bernal comes first; a support it needs is not also the engine's). With a Bernal card in the
     * Hand: its support chain (the generator and the reactor it uses) when it is supported, with every radiator in the Hand when its
     * Therms are short; else the first good generator and the reactor it needs. With an unanchored Bernal Stack on the map that
     * is not Operational: every Hand card of the support deck it lacks. Empty once a Home is anchored.
     */
    public static java.util.Set<String> reserved(GameState g, int me) {
        Player p = g.players.get(me);
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        if (BernalStack.hasHome(p)) return out;
        CardDb db = GameData.get().cards;
        int bi = handIndex(p, "bernal");
        if (bi >= 0) {
            List<CardInst> cards = new ArrayList<>();
            for (int i = 0; i < p.hand.size(); i++) {
                String id = p.hand.get(i);
                if (Contracts.isContract(id)) continue;
                String deck = db.deckOf(id);
                if (i == bi || "generator".equals(deck) || "reactor".equals(deck) || "radiator".equals(deck)) cards.add(CardInst.patent(id, "w", 9000 + i));
            }
            Cards.Analysis an = Cards.analyze(FactoryKitGoal.afterFirstUse(cards), "earth");
            int ci = -1;
            for (int i = 0; i < cards.size(); i++) if (cards.get(i).uid == 9000 + bi) ci = i;
            if (ci >= 0 && an.supported[ci]) {
                List<Integer> chain = Cards.chain(an, ci, null);
                for (int j : chain) if (j != ci) out.add(cards.get(j).id);
                if (Cards.chainTherms(an, chain) > an.therms) for (String id : p.hand) if (!Contracts.isContract(id) && "radiator".equals(db.deckOf(id))) out.add(id);
            } else {
                String gen = null;
                for (String id : p.hand) if (!Contracts.isContract(id) && "generator".equals(db.deckOf(id)) && goodGenerator(g, p, id)) { gen = id; break; }
                if (gen != null) {
                    out.add(gen);
                    CardDb.CardSide w = db.def(gen).w != null ? db.def(gen).w : db.def(gen).front();
                    List<String> need = w.req != null && w.req.reactor != null ? w.req.reactor : List.of();
                    if (!need.isEmpty()) for (String id : p.hand) if (reactorProvides(id, need)) { out.add(id); break; }
                }
            }
        }
        Stack s = bernalStack(p);
        if (s != null) {
            Cards.Analysis an = Cards.analyze(FactoryKitGoal.afterFirstUse(s.cards), GameData.get().map.zoneOf(s.node));
            int si = BernalStack.indexOfCard(s.cards);
            if (si >= 0 && !Cards.operational(an, si)) {
                String d = HomeBernalGoal.missingInStack(g, p, s);
                for (String id : p.hand) if (!Contracts.isContract(id) && d.equals(db.deckOf(id))) out.add(id);
            } else if (si >= 0 && !HomeBernalGoal.holdsAfterFlight(s)) {
                for (String id : p.hand) if (!Contracts.isContract(id) && "radiator".equals(db.deckOf(id))) out.add(id);
            }
        }
        return out;
    }

    /** What the Bernal still lacks to be Operational with every support in the Hand: "generator", "reactor" or "radiator"; null when it is something else. */
    public static String missingDeck(GameState g, Player p, int bernalIdx) { return missingDeck(p.hand, bernalIdx); }

    /** {@link #missingDeck(GameState, Player, int)} for a Hand given as card ids (a hypothetical Hand with cards added). */
    public static String missingDeck(List<String> hand, int bernalIdx) {
        CardDb db = GameData.get().cards;
        List<CardInst> cards = new ArrayList<>();
        for (int i = 0; i < hand.size(); i++) {
            String id = hand.get(i);
            if (Contracts.isContract(id)) continue;
            String deck = db.deckOf(id);
            if (i == bernalIdx || "generator".equals(deck) || "reactor".equals(deck) || "radiator".equals(deck)) cards.add(FactoryKitGoal.afterFirstUse(CardInst.patent(id, "w", 9000 + i)));
        }
        Cards.Analysis an = Cards.analyze(cards, "earth");
        for (int i = 0; i < cards.size(); i++) {
            if (!cards.get(i).id.equals(hand.get(bernalIdx))) continue;
            if (an.supported[i]) {
                int therms = Cards.chainTherms(an, Cards.chain(an, i, null));
                return therms > an.therms ? "radiator" : null;
            }
            String why = String.join(" ", an.reasons.get(i));
            if (why.contains("generator")) {
                // The generator itself may be unsupported: it needs a reactor.
                for (int j = 0; j < cards.size(); j++) if ("generator".equals(db.deckOf(cards.get(j).id)) && !an.supported[j] && String.join(" ", an.reasons.get(j)).contains("reactor")) return "reactor";
                return "generator";
            }
            if (why.contains("reactor")) return "reactor";
        }
        return null;
    }

    /** Is the generator on top of its deck one that makes a Bernal fly ({@link #goodGenerator})? False for an empty deck. */
    public static boolean goodGeneratorOnTop(GameState g, Player p) {
        List<String> d = g.decks.get("generator");
        if (d == null || d.isEmpty()) return false;
        return goodGenerator(g, p, d.get(0));
    }

    /**
     * Does this generator make a Bernal fly: electric, with at most a -1 thrust penalty (the Bernal's 3 minus the Transport class
     * leaves 2), and needing no reactor unless one that fits is in the Hand or on top of the reactor deck?
     */
    public static boolean goodGenerator(GameState g, Player p, String cardId) {
        CardDb.CardDef def = GameData.get().cards.def(cardId);
        CardDb.CardSide w = def.w != null ? def.w : def.front();
        boolean electric = w.prov != null && w.prov.gen != null && w.prov.gen.contains("electric");
        boolean penalty = w.mod != null && w.mod.thrust != null && w.mod.thrust < -1;
        if (!electric || penalty) return false;
        List<String> need = w.req != null && w.req.reactor != null ? w.req.reactor : List.of();
        if (need.isEmpty()) return true;
        for (String id : p.hand) if (reactorProvides(id, need)) return true;
        List<String> rd = g.decks.get("reactor");
        return rd != null && !rd.isEmpty() && reactorProvides(rd.get(0), need);
    }

    /** Does the top reactor card fit a generator in the Hand that needs one? */
    public static boolean goodReactorOnTop(GameState g, Player p) {
        List<String> rd = g.decks.get("reactor");
        if (rd == null || rd.isEmpty()) return false;
        CardDb db = GameData.get().cards;
        for (String id : p.hand) {
            if (!"generator".equals(db.deckOf(id))) continue;
            CardDb.CardSide w = db.def(id).w != null ? db.def(id).w : db.def(id).front();
            List<String> need = w.req != null && w.req.reactor != null ? w.req.reactor : List.of();
            if (!need.isEmpty() && reactorProvides(rd.get(0), need)) return true;
        }
        return false;
    }

    /** A generator in the Hand that needs a reactor none in the Hand provides. */
    public static boolean generatorNeedsReactor(Player p) {
        CardDb db = GameData.get().cards;
        for (String id : p.hand) {
            if (Contracts.isContract(id) || !"generator".equals(db.deckOf(id))) continue;
            CardDb.CardSide w = db.def(id).w != null ? db.def(id).w : db.def(id).front();
            List<String> need = w.req != null && w.req.reactor != null ? w.req.reactor : List.of();
            if (need.isEmpty()) continue;
            boolean have = false;
            for (String r : p.hand) if (reactorProvides(r, need)) have = true;
            if (!have) return true;
        }
        return false;
    }

    public static boolean reactorProvides(String cardId, List<String> kinds) {
        CardDb db = GameData.get().cards;
        if (Contracts.isContract(cardId) || !"reactor".equals(db.deckOf(cardId))) return false;
        CardDb.CardSide w = db.def(cardId).w != null ? db.def(cardId).w : db.def(cardId).front();
        if (w.prov == null || w.prov.reactor == null) return false;
        for (String k : w.prov.reactor) if (kinds.contains(k)) return true;
        return false;
    }

    /**
     * Is the top card of {@code deck} known to be useless for the missing support (a generator that would not make the Bernal
     * fly, a reactor no generator in the Hand needs)? In a simulation a top card the player could not see is not judged (false).
     */
    public static boolean uselessTop(GameState g, Player p, String deck) {
        List<String> d = g.decks.get(deck);
        if (d == null || d.isEmpty()) return false;
        if (!SimHooks.visible(g, d.get(0))) return false;
        if ("generator".equals(deck)) return !goodGeneratorOnTop(g, p);
        if ("reactor".equals(deck)) return !goodReactorOnTop(g, p);
        return false;
    }

    public static String topName(GameState g, String deck) {
        List<String> d = g.decks.get(deck);
        return d == null || d.isEmpty() ? "(empty deck)" : GameData.get().cards.def(d.get(0)).front().name;
    }

    /* ---------------------------------------------------------------- helpers */

    /** The Hand index of the first patent card of {@code deck}, or -1. */
    public static int handIndex(Player p, String deck) {
        for (int i = 0; i < p.hand.size(); i++) if (!Contracts.isContract(p.hand.get(i)) && deck.equals(GameData.get().cards.deckOf(p.hand.get(i)))) return i;
        return -1;
    }

    /** The player's unanchored Bernal Stack, or null. */
    public static Stack bernalStack(Player p) {
        for (String k : BernalStack.KEYS) {
            Stack s = p.stacks.get(k);
            if (s != null && BernalStack.holdsCard(s) && !BernalStack.isAnchored(s)) return s;
        }
        return null;
    }

    /** The key of the player's Bernal Stack {@code s}. */
    public static String keyOf(Player p, Stack s) {
        for (String k : BernalStack.KEYS) if (p.stacks.get(k) == s) return k;
        return BernalStack.KALPANA;
    }

    public static boolean ownsBernal(Player p) { return Operations.ownsFrom(p, "bernal"); }
}
