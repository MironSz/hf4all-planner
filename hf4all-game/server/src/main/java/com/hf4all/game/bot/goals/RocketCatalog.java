package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.bot.goals.leaf.AcquireCardLeaf;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.CardStats;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.SimHooks;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * The ships the bot could theoretically build (the user's rule of 2026-11-06: the bot sees the composition and the order of every deck, looks
 * through its own cards and every stack and finds very strong or thrifty rockets). Three parts:
 * <ul>
 *   <li>{@link #cards}: every card of a thruster or support deck the bot can reach, with where it is and what getting it costs: on the map at
 *   hand (the Hand, the Rocket, LEO, an anchored Bernal - {@link GoodRocketGoal#owned}) 0; on top of its deck a research,
 *   {@code turns(1) + aquas(research.assumedCost)}; at depth k {@code turns(rocketCatalog.cycleTurns)} more per card above it (each researched
 *   to be sold: the deck cycled); its Black-Side at a Factory of ours of the card's spectral type {@code turns(etTurns)} more, at a Claim of ours
 *   of that type {@code turns(industrializeTurns)} more on top. A GW card counts only by its Black-Side (it enters the map only by ET
 *   production, 1A2a). The cards in our other stacks (outposts, a Freighter, the factory kit) and in a stack away from the Bank (the Rocket
 *   out on a flight, LEO while the Home Bernal anchors elsewhere) are listed as {@link Where#AWAY}, not built from: the ships are assembled at
 *   the Bank.</li>
 *   <li>{@link #ships} (kept across plans, searched again only when the Hand or our stacks gain a thruster or support card or lose one a ship
 *   uses): each reachable thruster (the top {@code maxDepth} cards of each deck - the whole decks -, the owned ones, their Black-Sides)
 *   with the cheapest supports its requirements name ({@link Cards#analyze}: generator, reactor, radiator; a beam of {@code beam} chains, each
 *   missing support tried with its {@code options} cheapest providers), then the engines of the {@code exact} most promising ships read on the
 *   real rules ({@link RocketKit#enginesOn}, one copy of the game for all; the factory kit aboard as cargo, as the rocket goals judge a ship).</li>
 *   <li>{@link #targets}: the ships priced on a position (the cards move), as a rocket goal counts them -
 *   {@code its quality (GoodRocketGoal#shipQuality) + the cost of the cards + turns(1) + aquas(Mass) of the boost} - the best
 *   {@code keep} of them, its targets.</li>
 * </ul>
 * Many ships sharing a card make it worth more ({@link #soft}, {@link #cardValue}): a rocket goal's distance takes the best ship's gain over the
 * current ship plus a soft bonus for the other ships that gain too (at most the best gain again), so a card that brings several good ships closer
 * lowers it more than one that completes a single one - the bot buys a card that is not strong yet when the cards that would complete it are
 * likely to come. Ships no better than the current one add nothing.
 */
public final class RocketCatalog {

    private RocketCatalog() {}

    /** Where a card is: on the map at hand, in the Hand, on top of its deck, under the top, in another stack of ours. */
    public enum Where { STACK, HAND, TOP, DECK, AWAY }

    /**
     * A card the bot can reach: its id, the side the ship would carry ({@code w}, or {@code b} for a Black-Side ET-produced at a Factory of
     * ours), its deck, where it is ({@code place}: the stack, the deck or the Factory), its depth in the deck (0 on top) and the cost of
     * getting it into a ship (the boost aside). {@code card}: the instance on the map or in the Hand, null for a deck card.
     */
    public record Reach(String cardId, String side, String deck, Where where, String place, int depth, double cost, CardInst card) {
        public boolean owned() { return where == Where.STACK || where == Where.HAND; }

        /** Does the ship need it boosted: a White-Side not yet on the map (a Black-Side is made where it flies). */
        boolean toBoost() { return "w".equals(side) && where != Where.STACK; }

        String key() { return cardId + "/" + side; }

        /**
         * The chance of having it in the ship (change 206, the user's rule of 2026-11-10: a card not held is never planned as certain): 1 held (in
         * the Hand or a stack at hand - its Black-Side made at our Factory too: the card is ours), {@code pTop} on top of its deck, {@code pDeep}
         * less per card above it, 0 away.
         */
        public double chance(BotParams.Catalog rc) {
            return switch (where) {
                case STACK, HAND -> 1;
                case TOP -> rc.pTop;
                case DECK -> rc.pTop * Math.pow(rc.pDeep, depth);
                case AWAY -> 0;
            };
        }

        CardInst inst(int uid) {
            if (card != null && side.equals(card.side)) return card;
            return CardInst.patent(cardId, side, uid);
        }

        public String text() {
            String name = Cards.sideStats(cardId, side).name;
            String at = switch (where) {
                case STACK -> "in the " + place;
                case HAND -> "in the Hand";
                case TOP -> "on top of the " + deck + " deck";
                case DECK -> "at depth " + depth + " of the " + deck + " deck";
                case AWAY -> "in the " + place + " (away)";
            };
            String black = !"b".equals(side) ? "" : place.startsWith("site:") ? " (Black-Side at " + GameData.get().map.name(place.substring(5)) + ")" : " (Black-Side)";
            return name + black + " " + at;
        }
    }

    /** A ship of reachable cards: the thruster first, then its supports; its thrust options (the Crew's too) and the Mass a boost of its cards would quote. */
    public record Ship(List<Reach> cards, List<RocketKit.EngineInfo> options, int quote) {
        public String thrusterId() { return cards.get(0).cardId(); }
    }

    /** A ship priced on a position: its cards where they are now, the cost of getting them and of the boost. */
    public record Priced(Ship ship, List<Reach> cards, double cost, double p) {
        boolean uses(String cardId) { return reach(cardId) != null; }

        /** The ship's card {@code cardId}, or null. */
        Reach reach(String cardId) {
            for (Reach r : cards) if (r.cardId().equals(cardId)) return r;
            return null;
        }

        public String text() {
            List<String> parts = new ArrayList<>();
            for (Reach r : cards) parts.add(r.text());
            return String.join(" + ", parts);
        }
    }

    /* ---------------------------------------------------------------- the cards */

    /** Every reachable card of the thruster and support decks: owned ones, the whole of each deck in order, their Black-Sides where a Factory or Claim of ours makes them. */
    public static List<Reach> cards(GoodRocketGoal goal, GameState g, int me, BotParams params) {
        return cards(goal.withoutFactoryKit(g, me, GoodRocketGoal.owned(g, me)), g, me, params);
    }

    /**
     * {@link #cards(GoodRocketGoal, GameState, int, BotParams)} of these owned cards ({@code own}: the Hand's and the stacks' a ship may take); the
     * rest of our cards are {@code AWAY}. FactoryKitGoal prices the rebuild of a ship with it (change 263): no goal is read, no cycle through the kit.
     */
    static List<Reach> cards(List<GoodRocketGoal.Owned> own, GameState g, int me, BotParams params) {
        BotParams.Catalog rc = params.rocketCatalog;
        Currency cur = new Currency(params);
        CardDb db = GameData.get().cards;
        Player p = g.players.get(me);
        Map<String, String> making = makers(g, me);
        Map<String, Double> makeCost = new HashMap<>();
        for (Map.Entry<String, String> e : making.entrySet()) makeCost.put(e.getKey(), cur.turns(rc.etTurns + (e.getValue().startsWith("claim:") ? rc.industrializeTurns : 0)));
        List<Reach> out = new ArrayList<>();
        Set<CardInst> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        String bank = StateOps.bankNode(p);
        for (GoodRocketGoal.Owned o : own) {
            String id = o.card().id;
            if (o.handIdx() >= 0) {
                if (!"gw".equals(o.deck())) out.add(new Reach(id, "w", o.deck(), Where.HAND, "Hand", 0, 0, o.card()));
                String spec = blackSpec(id);
                if (spec != null && making.containsKey(spec)) out.add(new Reach(id, "b", o.deck(), Where.HAND, site(making.get(spec)), 0, makeCost.get(spec), null));
            } else {
                seen.add(o.card());
                String k = stackOf(p, o.card());
                // A card is at hand only in a stack at the Bank, where the catalog's ships are assembled (seed 61, P1: the Rocket at Ceres with its
                // Black-Side and a parachute in LEO were a ship of 0 steps, and nothing asked for a real engine for 36 years).
                boolean here = bank.equals(StateOps.stackNode(p, k));
                out.add(new Reach(id, o.card().side == null ? "w" : o.card().side, o.deck(), here ? Where.STACK : Where.AWAY, k, 0, here ? 0 : Double.POSITIVE_INFINITY, o.card()));
            }
        }
        for (String k : StateOps.STACKS) { // the rest of our cards, out of reach of a ship at the Bank
            Stack s = p.stacks.get(k);
            if (s == null) continue;
            for (CardInst c : s.cards) {
                if (c.crew != null || seen.contains(c) || c.id == null) continue;
                String deck = db.deckOf(c.id);
                if (deck != null && (GoodRocketGoal.THRUSTERS.contains(deck) || GoodRocketGoal.SUPPORTS.contains(deck)))
                    out.add(new Reach(c.id, c.side == null ? "w" : c.side, deck, Where.AWAY, k, 0, Double.POSITIVE_INFINITY, c));
            }
        }
        double research = cur.turns(1) + cur.aquas(params.research.assumedCost);
        for (String deck : decks()) {
            List<String> d = g.decks.get(deck);
            if (d == null || d.isEmpty() || !AcquireCardLeaf.available(g, me, deck)) continue;
            for (int k = 0; k < d.size(); k++) {
                String id = d.get(k);
                double cost = research + k * cur.turns(rc.cycleTurns);
                Where w = k == 0 ? Where.TOP : Where.DECK;
                if (!"gw".equals(deck)) out.add(new Reach(id, "w", deck, w, deck, k, cost, null));
                String spec = blackSpec(id);
                if (spec != null && making.containsKey(spec)) out.add(new Reach(id, "b", deck, w, site(making.get(spec)), k, cost + makeCost.get(spec), null));
            }
        }
        return out;
    }

    /** The decks a ship is built of. */
    static List<String> decks() {
        List<String> out = new ArrayList<>(GoodRocketGoal.THRUSTERS);
        out.addAll(GoodRocketGoal.SUPPORTS);
        return out;
    }

    /** The spectral type of a card's Black-Side (the Factory type that makes it), or null. */
    private static String blackSpec(String id) {
        CardDb.CardDef def = GameData.get().cards.def(id);
        return def.b == null ? null : def.b.spec;
    }

    /** The node of a maker ({@code site:N} / {@code claim:N}) as a {@code site:N} place. */
    private static String site(String maker) { return "site:" + maker.substring(maker.indexOf(':') + 1); }

    /** For each spectral type, the Factory of ours that makes its Black-Sides ({@code site:N}), else a Claim of ours of the type ({@code claim:N}). */
    private static Map<String, String> makers(GameState g, int me) {
        Map<String, String> out = new HashMap<>();
        for (String id : StateOps.siteIds(g)) {
            Site s = g.sites.get(id);
            if (s == null || s.claim == null || s.claim != me) continue;
            String spec = GameData.get().map.node(id).spec;
            if (spec == null) continue;
            if (s.factory) out.put(spec, "site:" + id);
            else out.putIfAbsent(spec, "claim:" + id);
        }
        return out;
    }

    private static String stackOf(Player p, CardInst c) {
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s != null && s.cards.contains(c)) return k;
        }
        return "map";
    }

    /** The cards indexed by {@code id/side} (the cheapest copy of each). */
    static Map<String, Reach> index(List<Reach> cards) {
        Map<String, Reach> out = new HashMap<>();
        for (Reach r : cards) out.merge(r.key(), r, (a, b) -> b.cost() < a.cost() ? b : a);
        return out;
    }

    /* ---------------------------------------------------------------- the search */

    /** At most this many supports in a chain. */
    private static final int MAX_SUPPORTS = 5;

    /**
     * A search's result kept across plans: its ships, the owned cards ({@code id/side}, in the Hand or on the map at hand) it was built from, the
     * owned cards its ships use, and what else it read (the Crew, the Bank's zone, the Black-Side makers).
     */
    private record Built(List<Ship> ships, Set<String> owned, Set<String> used, Object fixed) {}

    /** A bot's searches: per cargo the last one, and how many ran. */
    private static final class Searches {
        final Map<Object, Built> last = new java.util.concurrent.ConcurrentHashMap<>();
        final java.util.concurrent.atomic.AtomicInteger runs = new java.util.concurrent.atomic.AtomicInteger();
    }

    /** Per bot (its context, kept across its plans), its searches ({@link #ships}). */
    private static final Map<com.hf4all.game.bot.GoalContext, Searches> SEARCHES = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /** How many searches a bot's catalog ran (the tests). */
    static int searches(com.hf4all.game.bot.GoalContext ctx) {
        Searches s = SEARCHES.get(ctx);
        return s == null ? 0 : s.runs.get();
    }

    /**
     * The ships of the reachable cards, their cards where they are now ({@link #at}). The search runs again only when the cards in the Hand or
     * on the map at hand change in a way that matters (the user's rule of 2026-11-08): a thruster or support card we did not hold at the last
     * search, or one a ship of it uses gone; a card no ship uses gone, a card moved between the Hand and a stack, the decks moving (the search
     * covers the whole decks, {@code maxDepth}) do not. Within a plan the search runs once per cargo, whatever the trials do.
     */
    static List<Ship> ships(GoodRocketGoal goal, GameState g, int me, BotParams params) {
        List<CardInst> cargo = goal.cargo(g, me);
        List<String> cargoIds = new ArrayList<>();
        for (CardInst c : cargo) cargoIds.add(c.id);
        com.hf4all.game.bot.GoalContext ctx = goal.context();
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        Object pk = m == null ? null : List.of("rocketCatalogAt", me, cargoIds, position(g, me));
        if (pk != null && m.containsKey(pk)) {
            @SuppressWarnings("unchecked") List<Ship> hit = (List<Ship>) m.get(pk);
            return hit;
        }
        List<Reach> cards = cardsAt(goal, g, me, params);
        Map<String, Reach> now = index(cards);
        Object mk = List.of("rocketCatalog", me, cargoIds);
        if (m != null && m.containsKey(mk)) {
            @SuppressWarnings("unchecked") List<Ship> hit = (List<Ship>) m.get(mk);
            List<Ship> out = at(hit, now);
            m.put(pk, out);
            return out;
        }
        Set<String> owned = new TreeSet<>();
        for (Reach r : cards) if (r.owned()) owned.add(r.key());
        Object fixed = fixed(g, me);
        Searches per = ctx == null ? null : SEARCHES.computeIfAbsent(ctx, k -> new Searches());
        Built b = per == null ? null : per.last.get(mk);
        List<Ship> out;
        if (b != null && b.fixed().equals(fixed) && b.owned().containsAll(owned) && owned.containsAll(b.used())) out = b.ships();
        else {
            out = build(g, me, cards, cargo, params);
            Set<String> used = new TreeSet<>();
            for (Ship s : out) for (Reach r : s.cards()) if (r.owned()) used.add(r.key());
            if (per != null) {
                per.runs.incrementAndGet();
                per.last.put(mk, new Built(out, owned, used, fixed));
            }
        }
        List<Ship> here = at(out, now);
        if (m != null) {
            m.put(mk, out);
            m.put(pk, here);
        }
        return here;
    }

    /**
     * What the listing of the cards reads of a position: our Hand and stacks, the decks a ship is built of and whether we may research them,
     * the Factories and Claims of ours (a key for the memo: the cards are listed once per position, not on each of the goals' many calls).
     */
    private static Object position(GameState g, int me) {
        Player p = g.players.get(me);
        List<Object> decks = new ArrayList<>();
        for (String d : decks()) {
            List<String> cs = g.decks.get(d);
            decks.add(cs == null ? List.of() : List.copyOf(cs));
            decks.add(AcquireCardLeaf.available(g, me, d));
        }
        return List.of(List.copyOf(p.hand), com.hf4all.game.model.StateCopy.fingerprint(p.stacks), decks, makers(g, me));
    }

    /** {@link #cards} memoised per position ({@link #position}). */
    private static List<Reach> cardsAt(GoodRocketGoal goal, GameState g, int me, BotParams params) {
        Map<Object, Object> m = goal.context() == null ? null : goal.context().memo();
        if (m == null) return cards(goal, g, me, params);
        List<String> cargoIds = new ArrayList<>();
        for (CardInst c : goal.cargo(g, me)) cargoIds.add(c.id);
        Object k = List.of("rocketCatalogCards", me, cargoIds, position(g, me));
        @SuppressWarnings("unchecked") List<Reach> hit = (List<Reach>) m.get(k);
        if (hit != null) return hit;
        List<Reach> out = cards(goal, g, me, params);
        m.put(k, out);
        return out;
    }

    /** What a search reads besides the cards: the Crew, the Bank's zone and the Factories and Claims of ours that make Black-Sides. */
    private static Object fixed(GameState g, int me) {
        Player p = g.players.get(me);
        CardInst crew = RocketKit.crewCard(p);
        return List.of(crew == null ? "-" : crew.id, String.valueOf(GameData.get().map.zoneOf(StateOps.bankNode(p))), new java.util.TreeMap<>(makers(g, me)));
    }

    /** The ships with their cards where they are now (the boost's Mass too); a ship one of whose cards is gone or away is left out. */
    private static List<Ship> at(List<Ship> ships, Map<String, Reach> now) {
        List<Ship> out = new ArrayList<>(ships.size());
        next:
        for (Ship s : ships) {
            List<Reach> cards = new ArrayList<>(s.cards().size());
            int quote = 0;
            for (Reach r0 : s.cards()) {
                Reach r = now.get(r0.key());
                if (r == null || r.where() == Where.AWAY) continue next;
                cards.add(r);
                if (r.toBoost()) quote += Cards.sideStats(r.cardId(), r.side()).massOr0();
            }
            out.add(cards.equals(s.cards()) && quote == s.quote() ? s : new Ship(List.copyOf(cards), s.options(), quote));
        }
        return out;
    }

    /** The search over {@code cards}: each thruster's cheapest support chains, the engines of the most promising ships. */
    static List<Ship> build(GameState g, int me, List<Reach> cards, List<CardInst> cargo, BotParams params) {
        BotParams.Catalog rc = params.rocketCatalog;
        Player p = g.players.get(me);
        CardInst crew = RocketKit.crewCard(p);
        if (crew == null) return List.of();
        String zone = GameData.get().map.zoneOf(StateOps.bankNode(p));
        List<Reach> thrusters = new ArrayList<>(), pool = new ArrayList<>();
        for (Reach r : index(cards).values()) {
            if (r.where() == Where.AWAY || r.depth() > rc.maxDepth) continue;
            (GoodRocketGoal.THRUSTERS.contains(r.deck()) ? thrusters : pool).add(r);
        }
        thrusters.sort(Comparator.comparing(Reach::key));
        pool.sort(Comparator.comparingDouble(Reach::cost).thenComparing(Reach::key));
        List<List<Reach>> chains = new ArrayList<>();
        Map<List<Reach>, double[]> est = new HashMap<>();
        // The shortlist: each thruster's strongest and thriftiest chain by its counted modifiers (one thruster's many strong chains do not
        // crowd out the others: GW thrust is far above the rest), then the cheapest chains.
        Set<List<Reach>> pick = new java.util.LinkedHashSet<>();
        for (Reach t : thrusters) {
            List<List<Reach>> cs = chains(t, pool, crew, zone, rc, est);
            if (cs.isEmpty()) continue;
            chains.addAll(cs);
            pick.add(cs.stream().min(Comparator.comparingDouble((List<Reach> c) -> -est.get(c)[0]).thenComparingDouble(c -> est.get(c)[1]).thenComparingDouble(RocketCatalog::costOf)).orElseThrow());
            pick.add(cs.stream().min(Comparator.comparingDouble((List<Reach> c) -> est.get(c)[1]).thenComparingDouble(c -> -est.get(c)[0]).thenComparingDouble(RocketCatalog::costOf)).orElseThrow());
        }
        for (List<Reach> c : chains.stream().sorted(Comparator.comparingDouble(RocketCatalog::costOf)).toList()) {
            if (pick.size() >= rc.exact) break;
            pick.add(c);
        }
        GameState copy = Sim.asCurrent(g, me);
        List<Ship> out = new ArrayList<>();
        for (List<Reach> c : pick) {
            List<CardInst> insts = new ArrayList<>();
            Set<String> ids = new HashSet<>();
            int quote = 0;
            for (int i = 0; i < c.size(); i++) {
                Reach r = c.get(i);
                insts.add(r.inst(840000 + i));
                ids.add(r.cardId());
                if (r.toBoost()) quote += Cards.sideStats(r.cardId(), r.side()).massOr0();
            }
            for (CardInst x : cargo) if (!ids.contains(x.id)) insts.add(x);
            List<RocketKit.EngineInfo> options = new ArrayList<>();
            for (RocketKit.EngineInfo e : RocketKit.enginesOn(copy, me, insts, true)) if (e.net() >= 1) options.add(e);
            if (options.stream().noneMatch(e -> e.engine().idx() == 1)) continue; // the thruster does not fly
            out.add(new Ship(List.copyOf(c), List.copyOf(options), quote));
        }
        return out;
    }

    /**
     * The support chains of thruster {@code t} that make it Operational: the cheapest, the strongest and the thriftiest ({@code beam} each).
     * Each step keeps the {@code beam} cheapest kits and the {@code beam} strongest and thriftiest by all their modifiers (an optimistic
     * guess: a deep modifier chain, such as a reactor that needs a reactor, costs more cards before it pays). {@code est} gets each chain's
     * net and fuel per Burn by the modifiers the game counts on it.
     */
    static List<List<Reach>> chains(Reach t, List<Reach> pool, CardInst crew, String zone, BotParams.Catalog rc, Map<List<Reach>, double[]> est) {
        List<List<Reach>> done = new ArrayList<>();
        List<List<Reach>> beam = List.of(List.of(t));
        Set<String> tried = new HashSet<>();
        for (int step = 0; step <= MAX_SUPPORTS && !beam.isEmpty(); step++) {
            List<List<Reach>> next = new ArrayList<>();
            for (List<Reach> kit : beam) {
                Cards.Analysis an = analysis(crew, kit, zone);
                if (Cards.operational(an, 1)) { done.add(kit); est.put(kit, counted(an, "gw".equals(t.deck()))); continue; }
                if (step == MAX_SUPPORTS) continue;
                for (Reach s : missing(an, kit, pool, rc.options)) {
                    List<Reach> k2 = new ArrayList<>(kit);
                    k2.add(s);
                    if (tried.add(signature(k2))) next.add(k2);
                }
            }
            beam = best(next, rc.beam, RocketCatalog::estNet, RocketCatalog::estFuel);
        }
        return best(done, rc.beam, c -> est.get(c)[0], c -> est.get(c)[1]);
    }

    /** The {@code n} cheapest of {@code kits}, then the {@code n} with the most {@code net}, then the {@code n} with the least {@code fuel}. */
    private static List<List<Reach>> best(List<List<Reach>> kits, int n, java.util.function.ToDoubleFunction<List<Reach>> net, java.util.function.ToDoubleFunction<List<Reach>> fuel) {
        Set<List<Reach>> out = new java.util.LinkedHashSet<>();
        out.addAll(kits.stream().sorted(Comparator.comparingDouble(RocketCatalog::costOf)).limit(n).toList());
        out.addAll(kits.stream().sorted(Comparator.comparingDouble((List<Reach> c) -> -net.applyAsDouble(c)).thenComparingDouble(RocketCatalog::costOf)).limit(n).toList());
        out.addAll(kits.stream().sorted(Comparator.comparingDouble(fuel).thenComparingDouble(RocketCatalog::costOf)).limit(n).toList());
        return new ArrayList<>(out);
    }

    /**
     * The net (base + thrust modifiers) and fuel per Burn of the thruster (index 1) by the modifiers the game counts: the default support chain
     * ({@link Cards#chainSlots}), without supports picked only for a reactor or a radiator (J5d, as {@code Movement.modifierMembers}); none for
     * a GW thruster (1C-a).
     */
    private static double[] counted(Cards.Analysis an, boolean gw) {
        CardStats t = an.st.get(1);
        if (t.thrust == null) return new double[] {0, GoodRocketGoal.NO_ENGINE_FUEL};
        if (gw) return new double[] {t.thrust.t, t.thrust.f};
        List<Cards.Slot> slots = Cards.chainSlots(an, 1, null, null).slots;
        Set<Integer> modded = new HashSet<>(List.of(1));
        for (boolean grew = true; grew; ) {
            grew = false;
            for (Cards.Slot sl : slots) {
                if (sl.pick < 0 || !modded.contains(sl.k)) continue;
                String deck = an.st.get(sl.k).deck;
                if ("reactor".equals(deck) || "radiator".equals(deck)) continue;
                grew |= modded.add(sl.pick);
            }
        }
        double net = t.thrust.t, fuel = t.thrust.f;
        for (int j : modded) {
            CardDb.Mod m = j == 1 ? null : an.st.get(j).mod;
            if (m == null) continue;
            if (m.thrust != null) net += m.thrust;
            if (m.fuelMul != null && m.fuelMul > 0) fuel *= m.fuelMul;
        }
        return new double[] {net, fuel};
    }

    private static String signature(List<Reach> kit) {
        TreeSet<String> s = new TreeSet<>();
        for (int i = 1; i < kit.size(); i++) s.add(kit.get(i).key());
        return kit.get(0).key() + s;
    }

    /** The support analysis of the Crew, the thruster and its supports (a fountain at its 1 Therm), at the Bank's zone. */
    private static Cards.Analysis analysis(CardInst crew, List<Reach> kit, String zone) {
        List<CardInst> cards = new ArrayList<>(List.of(crew));
        for (int i = 0; i < kit.size(); i++) cards.add(kit.get(i).inst(850000 + i));
        return Cards.analyze(FactoryKitGoal.afterFirstUse(cards), zone);
    }

    /**
     * The providers of the first missing support: a generator or reactor a card of the kit requires and no card of the kit provides (a provider
     * that is there but unsupported needs its own support first), else a radiator when the Therms fall short; the {@code n} cheapest, then the
     * {@code n} with the most thrust and the {@code n} with the least fuel multiplier (a far or costly provider can make the engine). Empty when
     * nothing helps.
     */
    private static List<Reach> missing(Cards.Analysis an, List<Reach> kit, List<Reach> pool, int n) {
        Set<String> used = new HashSet<>();
        for (Reach r : kit) used.add(r.cardId());
        int size = an.st.size();
        boolean allSupported = true;
        for (int i = 1; i < size; i++) {
            if (an.supported[i]) continue;
            allSupported = false;
            CardStats st = an.st.get(i);
            for (String type : List.of("gen", "reactor")) {
                List<String> want = st.reqList(type);
                if (want.isEmpty()) continue;
                int need = "reactor".equals(type) ? st.reqReactors() : 1;
                int present = 0;
                for (int j = 0; j < size; j++) if (j != i && Cards.provides(an.st.get(j), type, want)) present++;
                if (present >= need) continue;
                String deck = "gen".equals(type) ? "generator" : "reactor";
                List<Reach> can = new ArrayList<>();
                for (Reach r : pool) if (deck.equals(r.deck()) && !used.contains(r.cardId()) && Cards.provides(stats(r), type, want)) can.add(r);
                return choice(can, n);
            }
        }
        if (!allSupported) return List.of(); // unsupported for another reason (solar power, declared non-operational)
        List<Reach> can = new ArrayList<>();
        for (Reach r : pool) {
            CardStats s = stats(r);
            if ("radiator".equals(r.deck()) && !used.contains(r.cardId()) && s.therms != null && s.therms > 0) can.add(r);
        }
        return choice(can, n);
    }

    /** Of the providers {@code can} (the cheapest first): the {@code n} cheapest, the {@code n} with the most thrust, the {@code n} with the least fuel multiplier. */
    private static List<Reach> choice(List<Reach> can, int n) {
        Set<Reach> out = new java.util.LinkedHashSet<>(can.subList(0, Math.min(n, can.size())));
        can.stream().filter(r -> modThrust(r) > 0).sorted(Comparator.comparingDouble(r -> -modThrust(r))).limit(n).forEach(out::add);
        can.stream().filter(r -> modFuel(r) < 1).sorted(Comparator.comparingDouble(RocketCatalog::modFuel)).limit(n).forEach(out::add);
        return new ArrayList<>(out);
    }

    private static double modThrust(Reach r) {
        CardDb.Mod m = stats(r).mod;
        return m == null || m.thrust == null ? 0 : m.thrust;
    }

    private static double modFuel(Reach r) {
        CardDb.Mod m = stats(r).mod;
        return m == null || m.fuelMul == null || m.fuelMul <= 0 ? 1 : m.fuelMul;
    }

    private static CardStats stats(Reach r) { return Cards.stats(FactoryKitGoal.afterFirstUse(r.inst(860000))); }

    private static double costOf(List<Reach> c) {
        double s = 0;
        for (Reach r : c) s += r.cost();
        return s;
    }

    /** The thrust of a kit by its cards: the thruster's and all the supports' thrust modifiers (counted or not: a guess for an unfinished kit). */
    private static double estNet(List<Reach> c) {
        CardStats t = stats(c.get(0));
        double n = t.thrust == null ? 0 : t.thrust.t;
        for (int i = 1; i < c.size(); i++) {
            CardStats s = stats(c.get(i));
            if (s.mod != null && s.mod.thrust != null) n += s.mod.thrust;
        }
        return n;
    }

    /** The fuel per Burn of a kit by its cards: the thruster's, times all the supports' fuel multipliers (a guess for an unfinished kit). */
    private static double estFuel(List<Reach> c) {
        CardStats t = stats(c.get(0));
        double f = t.thrust == null ? GoodRocketGoal.NO_ENGINE_FUEL : t.thrust.f;
        for (int i = 1; i < c.size(); i++) {
            CardStats s = stats(c.get(i));
            if (s.mod != null && s.mod.fuelMul != null && s.mod.fuelMul > 0) f *= s.mod.fuelMul;
        }
        return f;
    }

    /* ---------------------------------------------------------------- the ships on a position */

    /**
     * The ship priced on this position: each card where it is now (null when one is gone - taken by a rival, or no longer reachable), a top
     * support that comes with a top thruster's research as its bonus (I2g) for no research of its own, and the boost of what is not on the map.
     */
    static Priced price(Ship ship, Map<String, Reach> now, BotParams params, Currency cur) {
        List<Reach> cards = new ArrayList<>();
        for (Reach r0 : ship.cards()) {
            Reach r = now.get(r0.key());
            if (r == null || r.where() == Where.AWAY) return null;
            cards.add(r);
        }
        Reach t = cards.get(0);
        CardDb.CardSide front = GameData.get().cards.def(t.cardId()).front();
        double research = cur.turns(1) + cur.aquas(params.research.assumedCost);
        double cost = 0;
        boolean boost = false;
        for (Reach r : cards) {
            double c = r.cost();
            if (r != t && t.where() == Where.TOP && r.where() == Where.TOP && front.req != null
                    && (("generator".equals(r.deck()) && front.req.gen != null && !front.req.gen.isEmpty()) || ("reactor".equals(r.deck()) && front.req.reactor != null && !front.req.reactor.isEmpty())))
                c -= research;
            cost += c;
            boost |= r.toBoost();
        }
        if (boost) cost += cur.turns(1) + cur.aquas(ship.quote()) + params.goodRocket.handStep; // change 86: a Hand card does not fly yet
        double p = 1;
        for (Reach r : cards) p *= r.chance(params.rocketCatalog); // change 206: every card it lacks may not come
        return new Priced(ship, cards, cost, p);
    }

    /**
     * Change 263 (HUB-07, option 3 of FactoryKitGoal.engineLoss): the price of a new ship at the Bank of these owned cards (without the factory
     * kit's and the written-off Rocket's): the cheapest catalog ship's research, Black-Side making and boost ({@link #price}) over its chance (a
     * deck card that may not come costs more tries); +infinity when no ship flies.
     */
    static double rebuildPrice(List<GoodRocketGoal.Owned> own, GameState g, int me, BotParams params, Currency cur) {
        List<Reach> cards = cards(own, g, me, params);
        Map<String, Reach> now = index(cards);
        double best = Double.POSITIVE_INFINITY;
        for (Ship s : build(g, me, cards, List.of(), params)) {
            Priced pr = price(s, now, params, cur);
            if (pr != null && pr.p() > 0) best = Math.min(best, pr.cost() / pr.p());
        }
        return best;
    }

    /** The goal's targets of the catalog on this position: the best {@code keep} ships by its quality + their cost. */
    static List<GoodRocketGoal.Target> targets(GoodRocketGoal goal, GameState g, int me, BotParams params) {
        if (RocketKit.crew(g, me) == null || !buys(g, me)) return List.of();
        List<Ship> ships = ships(goal, g, me, params);
        if (ships.isEmpty()) return List.of();
        Currency cur = new Currency(params);
        Map<String, Reach> now = index(cardsAt(goal, g, me, params));
        double net = goal.targetNet(g, me), here = goal.nowView(g, me);
        Map<String, GoodRocketGoal.Target> best = new LinkedHashMap<>(); // one per card set
        for (Ship s : ships) {
            Priced pr = price(s, now, params, cur);
            if (pr == null) continue;
            double q = goal.shipQuality(s.options(), net);
            List<String> chain = new ArrayList<>();
            for (int i = 1; i < pr.cards().size(); i++) chain.add(pr.cards().get(i).cardId());
            Reach t = pr.cards().get(0);
            GoodRocketGoal.Target tg = new GoodRocketGoal.Target(t.cardId(), t.owned(), false, chain, q, pr.cost(), q + pr.cost(), "catalog: " + pr.text(), pr, pr.p());
            best.merge(signature(pr.cards()), tg, (a, b) -> b.gain(here) > a.gain(here) ? b : a);
        }
        // The best by their expected gain (change 206): a ship of held cards ahead of a slightly better one of cards that may never come.
        return best.values().stream().sorted(Comparator.comparingDouble((GoodRocketGoal.Target x) -> -x.gain(here)).thenComparingDouble(GoodRocketGoal.Target::distance)).limit(params.rocketCatalog.keep).toList();
    }

    /* ---------------------------------------------------------------- the soft distance and the card values */

    /**
     * The distance of a goal whose current ship is at {@code now} and whose candidate ships are at {@code ships} (each held for certain): {@link
     * #softExpected} with every chance 1.
     */
    static double softDistance(double now, List<Double> ships, double tau) {
        List<double[]> v = new ArrayList<>();
        for (double d : ships) v.add(new double[] {d, 1});
        return softExpected(now, v, tau);
    }

    /**
     * The distance of a goal whose current ship is at {@code now} and whose candidate ships are {@code {distance, chance}} (change 206, the user's
     * rule of 2026-11-10): each ship's expected gain {@code w = chance x max(0, now - distance)}; {@code now - best - bonus}, never below 0, with
     * {@code best} the largest {@code w} and {@code bonus = min(best, tau x ln sum exp((w - best) / tau))} over the ships that gain, 0 at {@code tau}
     * 0. A ship of held cards (chance 1) counts in full; one that waits for cards counts only as likely as they are, so no deck card is planned
     * as certain, and many good ships sharing a card make it worth more. Ships no better than {@code now} add nothing: a soft minimum over them
     * all made a crowd of ships that were barely better (or worse) worth up to {@code tau x ln n} (game of 2026-11-06, seed 31: P1 cycled the
     * thruster deck in Y23 for a ship 0.09 better and its factory kit waited 16 years).
     */
    static double softExpected(double now, List<double[]> ships, double tau) {
        double best = 0;
        for (double[] v : ships) best = Math.max(best, v[1] * (now - v[0]));
        if (best <= 0) return now;
        double bonus = 0;
        if (tau > 0) {
            double sum = 0;
            for (double[] v : ships) {
                double w = v[1] * (now - v[0]);
                if (w > 0) sum += Math.exp((w - best) / tau);
            }
            bonus = Math.min(best, tau * Math.log(sum));
        }
        return Math.max(0, now - best - bonus);
    }

    /** A rocket goal's distance (change 206): the current ship at {@code now}, every target with its chance ({@link #softExpected}). */
    static double expected(double now, List<GoodRocketGoal.Target> targets, double tau) {
        List<double[]> v = new ArrayList<>();
        for (GoodRocketGoal.Target t : targets) v.add(new double[] {t.distance(), t.p()});
        return Math.min(now, softExpected(now, v, tau));
    }

    /**
     * Does the catalog take part (its targets, asks and card values): only once the Home Bernal is anchored. Before it the money goes into the Bernal
     * (GoalBotTest, 2026-11-06: with the catalog buying from the start, P2 bid for and boosted rocket cards from Y13 and had no Home Bernal by Y30).
     */
    static boolean buys(GameState g, int me) { return com.hf4all.game.engine.BernalStack.hasHome(g.players.get(me)); }

    /**
     * What the catalog's ships make of a card (change 206): {@code 10 x} how much holding it lowers the goal's distance ({@link #expected}) - for a
     * card not held, each ship that uses it with the card's chance 1 and its research cost gone; for one held, the rise without the ships that use
     * it - 0 below {@code minDrop}. A card many good ships need is worth more than one that completes a single ship, and a strong modifier, in
     * many ships, most.
     */
    static double cardValue(GoodRocketGoal goal, GameState g, int me, String cardId, double now, BotParams params) {
        if (!buys(g, me)) return 0;
        return cardValue(goal.targets(g, me), cardId, now, params);
    }

    /** {@link #cardValue(GoodRocketGoal, GameState, int, String, double, BotParams)} over these targets (the catalog's are those with a plan). */
    static double cardValue(List<GoodRocketGoal.Target> all, String cardId, double now, BotParams params) {
        double tau = params.rocketCatalog.softness;
        List<double[]> base = new ArrayList<>(), other = new ArrayList<>();
        boolean any = false, held = false;
        for (GoodRocketGoal.Target t : all) {
            base.add(new double[] {t.distance(), t.p()});
            Reach r = t.plan() == null ? null : t.plan().reach(cardId);
            if (r == null) { other.add(new double[] {t.distance(), t.p()}); continue; }
            any = true;
            double c = r.chance(params.rocketCatalog);
            if (c >= 1) { held = true; continue; } // held: the ship goes with the card
            other.add(new double[] {t.distance() - r.cost(), c <= 0 ? 0 : t.p() / c});
        }
        if (!any) return 0;
        double drop = held ? softExpected(now, other, tau) - softExpected(now, base, tau) : softExpected(now, base, tau) - softExpected(now, other, tau);
        return drop >= params.rocketCatalog.minDrop ? 10 * drop : 0;
    }

    /* ---------------------------------------------------------------- the asks */

    /**
     * The asks (change 206: the cards, not one ship): the research of each deck top whose card value ({@link #cardValue}) is above 0 - worth
     * discarding useless Hand cards for when holding it lowers the distance by {@code goodRocket.significantDrop} -, then the next cards of the
     * {@code askShips} ships of the most expected gain: the research of a card on top of its deck, the cycling of a deck for a card under its top;
     * one ask per deck, none for a deck {@code taken} already asks for. A GW card's research only when a Factory of ours makes it ({@link
     * GoodRocketGoal#gwUsable}).
     */
    static List<Boost> asks(GoodRocketGoal goal, GameState g, int me, double now, Set<String> taken, BotParams params) {
        List<Boost> out = new ArrayList<>();
        if (!buys(g, me)) return out;
        Set<String> asked = new HashSet<>(taken);
        List<GoodRocketGoal.Target> all = goal.targets(g, me);
        for (String deck : decks()) {
            List<String> d = g.decks.get(deck);
            if (d == null || d.isEmpty() || asked.contains(deck) || !AcquireCardLeaf.available(g, me, deck) || !SimHooks.visible(g, d.get(0))) continue;
            if ("gw".equals(deck) && !GoodRocketGoal.gwUsable(g, me)) continue;
            double v = cardValue(all, d.get(0), now, params);
            if (v <= 0 || v / 10 < params.rocketCatalog.askDrop) continue; // change 209: no research for a card worth less than askDrop over the ships
            asked.add(deck);
            String why = "research " + Cards.sideStats(d.get(0), "w").name + " for the rocket (worth " + String.format(java.util.Locale.ROOT, "%.2f", v / 10) + " over the ships)";
            out.add(v / 10 >= params.goodRocket.significantDrop ? Asks.researchClearing(goal, params, deck, why) : Asks.research(goal, params, deck, false, why));
        }
        int ships = 0;
        for (GoodRocketGoal.Target t : all.stream().sorted(Comparator.comparingDouble((GoodRocketGoal.Target x) -> -x.gain(now))).toList()) {
            if (t.plan() == null || ships >= params.rocketCatalog.askShips) continue;
            double gain = t.gain(now);
            if (gain <= 1e-9 || gain < params.rocketCatalog.askDrop) continue; // change 209
            ships++;
            List<Reach> next = new ArrayList<>(t.plan().cards());
            next.sort(Comparator.comparingDouble(Reach::cost));
            for (Reach r : next) {
                if (r.owned() || asked.contains(r.deck()) || !AcquireCardLeaf.available(g, me, r.deck())) continue;
                if ("gw".equals(r.deck()) && r.where() == Where.TOP && !GoodRocketGoal.gwUsable(g, me)) continue;
                asked.add(r.deck());
                String toward = " toward the ship " + t.text();
                if (r.where() == Where.TOP) {
                    String why = "research " + Cards.sideStats(r.cardId(), "w").name + toward;
                    out.add(gain >= params.goodRocket.significantDrop ? Asks.researchClearing(goal, params, r.deck(), why) : Asks.research(goal, params, r.deck(), false, why));
                } else {
                    out.add(Asks.research(goal, params, r.deck(), true, "cycle the " + r.deck() + " deck: " + Cards.sideStats(r.cardId(), "w").name + " lies at depth " + r.depth() + toward));
                }
            }
        }
        return out;
    }
}
