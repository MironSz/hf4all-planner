package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Isotope;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Framework A, FW-02 (the user's order of 2026-11-12): our GW thruster as a project with an ETA in Turns, priced like the next Factory
 * ({@link NextFactory}) but only once it can be done.
 *
 * <p><b>The gate.</b> The term counts once a GW card is ours (in the Hand or in space; the deck's GW is GwRocketGoal's alone, the user's rule
 * "a GW is bought when the plan supports it" stays there), with Module 1, the Rocket not marooned, a finite way through every stage left and
 * {@code projects.gw.useTurns} Turns of use still before the end. A step that closes an open gate (the card sold, the Rocket lost, the way
 * gone) reads the ETA as {@code capTurns}: a loss, the ledger of framework B. A step that only opens it is not rewarded.
 *
 * <p><b>The ETA.</b> The Rocket's itinerary, a stop per stage left, each stop its leg and its Operations there (the first one in the Turn
 * the Rocket arrives in): made (the maker Factory, one ET production; with no maker of ours yet the network's next Factory of its type +1),
 * operational (the place of the nearest support, an Operation per support short), isotopes (our iso Factory, a refuel per isotope FT short).
 * An Operation or a move already used in this Turn shifts the first stop by a Turn.
 *
 * <p><b>The cost of delay.</b> A working GW pays a flow while it flies ({@code flowVpPerTurn}) and an end prize ({@code promotions.twValue}
 * when the TW path is open, else {@code gwRocket.value}) whose loss grows as the slack to the end shrinks:
 * {@code weight x imp(gw-rocket) x [flowVpPerTurn + endValue / max(minSlack, turnsLeft - ETA - useTurns)]}.
 */
public final class GwProject {
    private GwProject() {}

    /** The ETA, or a closed gate ({@code open} false) with the reason. {@code turnsLeft}: the Turns of ours to the game's end. */
    /** {@code card}: the Turns of {@code turns} spent getting the GW card (its research or the deck's cycle) - no Rocket needed (FW-23). */
    public record Eta(boolean open, double turns, int turnsLeft, boolean full, boolean tw, String release, String why, double card, double lead) {
        public Eta(boolean open, double turns, int turnsLeft, boolean full, boolean tw, String release, String why) {
            this(open, turns, turnsLeft, full, tw, release, why, 0, 0);
        }
        public Eta(boolean open, double turns, int turnsLeft, boolean full, boolean tw, String release, String why, double card) {
            this(open, turns, turnsLeft, full, tw, release, why, card, 0);
        }

        public String line() {
            return open ? String.format(Locale.ROOT, "GW project ETA %.1f Turns to an Operational %s (of %d left%s) %s", turns, tw ? "TW" : "GW", turnsLeft, full ? ", full path: priority" : "", why) : "GW project closed: " + why;
        }
    }

    static Eta eta(GwRocketGoal gw, GameState g, int me, BotParams params, GoalContext ctx) {
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        Object mk = m == null ? null : List.of("gwProjectEta", RocketKit.stateKey(g, me), List.copyOf(g.players.get(me).hand), g.players.get(me).aquas,
                g.year, g.cyclePos, String.valueOf(g.turn.op), g.turn.moved, g.current, g.players.get(me).enterprises == null ? 0 : g.players.get(me).enterprises.size()); // GT-01: a contract fulfilled lifts the TW's bar
        if (m != null && m.get(mk) instanceof Eta e) return e;
        Eta out;
        try {
            out = compute(gw, g, me, params, ctx);
        } catch (RuntimeException e) { // FW-17: a hypothetical reading the engine refuses closes the project for this position, never the game
            out = closed("the model's reading failed (" + e.getMessage() + ")");
        }
        if (m != null) m.put(mk, out);
        return out;
    }

    private static Eta closed(String why) { return new Eta(false, Double.POSITIVE_INFINITY, 0, false, false, null, why); }

    /** The Turns of a stop: its leg, then its Operations, the first in the Turn of arrival. */
    private static double stop(double leg, int ops) { return leg + Math.max(0, ops - (leg > 0 ? 1 : 0)); }

    /**
     * FW-15 (the user's order of 2026-11-14: the sooner an Operational GW, the sooner the rest grows): no GW card of ours yet, the visible top
     * of the GW deck one a Factory of ours makes (GoodRocketGoal.gwUsable) or the Factory we are on the way to ({@link GwRocketGoal#plannedTop}):
     * the ETA is its research (this Turn's Operation) and then the way with it in the Hand, so a research that is put off costs the GW's delay.
     * An auction a rival may win: never the full path (no priority). Before, the project was closed until the card was ours - g84 P1 (FW-14
     * round): five Factories, the research asked at +0.07..0.1 and outbid by every other goal, no GW in 36 years.
     */
    private static Eta researchFirst(GwRocketGoal gw, GameState g, int me, BotParams params, GoalContext ctx) {
        List<String> d = g.decks.get(Isotope.DECK);
        if (d == null || d.isEmpty()) return closed("no GW card of ours");
        // FW-20b: a top the simulation hides (the card under one just researched) is a card of the deck's make-up - the cycle's reading, not
        // a closed project. g113 P0 (FW-21 round, Y64): each cycle step read eta:gw -4.67 (the way closed after it), a freighter's research won.
        if (!com.hf4all.game.model.SimHooks.visible(g, d.get(0))) return cycleFirst(gw, g, me, params, ctx, d);
        if (GwRocketGoal.domeSkipsTop(g, me, params, ctx)) return cycleFirst(gw, g, me, params, ctx, d); // GT-16: a top we cannot promote
        // FW-25: the top researched is one compute keeps - our Factory's, or the one the kit flies to (FW-20c); plannedTop's other reading
        // (a type the plan heads for) is a card compute sells, the way then a research of it and a cycle after.
        if (!GoodRocketGoal.gwUsable(g, me) && !kitOnItsWay(g, me, ctx, d.get(0))) return cycleFirst(gw, g, me, params, ctx, d);
        String top = d.get(0);
        GameState c = viewCopy(g, params);
        c.decks.get(Isotope.DECK).remove(0);
        c.players.get(me).hand.add(top);
        boolean opNow = g.current == me && g.turn.op == null;
        if (c.turn != null && opNow) c.turn.op = "research"; // the research takes this Turn's Operation
        int room = handRoom(g, me, 1, params, ctx); // FW-24: with a full Hand this Turn's Operation is a sale, the research later
        Eta rest = compute(gw, c, me, params, ctx);
        if (!rest.open()) return rest;
        double card = (opNow ? 0 : 1) + room;
        double t = rest.turns() + card - overlap(params, card, rest);
        return new Eta(true, t, rest.turnsLeft(), false, rest.tw(), rest.release(), "[research " + GameData.get().cards.def(top).front().name + " first"
                + (room > 0 ? ", " + room + " Hand card(s) sold before it" : "") + "] " + rest.why(), card);
    }

    /**
     * GT-22 ({@code projects.gw.cardOverlap}; IP-B01 from idle-plan): the Turns the way after the card needs no card for (its lead: a new
     * Rocket's assembly, the Rocket's flight to the maker) run while the card is researched or the deck cycled - the larger of the two
     * counts, not their sum. j2-s63980 P0 Y55-Y66: a dead crewless Rocket parked on the maker at Lutetia, "write off the rocket" eta:gw
     * -0.19..-0.49 every Turn (after it "a new Rocket at the Bank 1" + the trip, added to the deck cycle's 3.5 researches). Off: 0.
     */
    static double overlap(BotParams params, double card, Eta rest) {
        return params.projects.gw.cardOverlap ? Math.min(Math.max(0, card), Math.max(0, rest.lead())) : 0;
    }

    /**
     * FW-15b: the top no Factory of ours makes, cards further down that one makes (ours, or the type plan's): the deck cycled toward one
     * (GwRocketGoal's acquire-card cycle, change 116) - a research a Turn, {@code (n + 1) / (m + 1)} of them expected for {@code m} such cards
     * among the deck's {@code n} (its make-up, not its order), the last one the GW itself, then the way with it. g24 P1 (FW-14 round): our S
     * Factory from Y52, the deck cycled at +0.07 a step in Y50, Y59, ..., the S Salt-water Zubrin drawn in Y79.
     */
    private static Eta cycleFirst(GwRocketGoal gw, GameState g, int me, BotParams params, GoalContext ctx, List<String> d) {
        String first = null;
        int m = 0;
        boolean dome = GwRocketGoal.domePref(g, me, params, ctx); // GT-16: only the cards we make and promote
        for (String id : d) {
            if (dome && !GwRocketGoal.madeAndDome(g, me, ctx, id)) continue;
            // FW-25: a card the cycle aims at is one {@link #compute} keeps in the Hand - made by a Factory of ours, or by the one the kit flies
            // to (FW-20c). The type plan's types counted as well, but compute sells such a card: the way read a cycle to it, then a second
            // cycle (and the Hand's sales twice) to the next. g112 P0 (FW-24 round, Y60): our D Factory at Icarion, an M card of the type plan
            // before the D one - "[cycle 3.0 researches, 2 of 6, 3 sold] [cycle 3.5, 1 of 5, 4 sold]", ETA 23.5 of 24 left, the GW made Y76.
            if (GwRocketGoal.makers(g, me, id).isEmpty() && !kitOnItsWay(g, me, ctx, id)) continue;
            m++;
            if (first == null) first = id;
        }
        if (first == null) return closed("no GW card of ours (none in the deck a Factory of ours makes)");
        // FW-20: a face-up top is known - ours, it is the one research; not ours, it is a research spent before the hidden rest's
        // (H + 1) / (m + 1) (H = the cards under it). The make-up formula over the whole deck read a known miss as a random card: each cycle
        // step then looked only 1 / (m + 1) of a Turn better than any other use of the Operation (g113 P0 Y59-66: our S Factory, ETA 5.8,
        // the free Operations of the factory plan went to a freighter's research and boosts; no GW card till Y83).
        boolean topKnown = com.hf4all.game.model.SimHooks.visible(g, d.get(0));
        double cycles = !topKnown ? (d.size() + 1.0) / (m + 1.0) : d.get(0).equals(first) ? 1.0 : 1.0 + d.size() / (m + 1.0);
        GameState c = viewCopy(g, params);
        c.decks.get(Isotope.DECK).remove(first);
        c.players.get(me).hand.add(first);
        boolean opNow = g.current == me && g.turn.op == null;
        if (c.turn != null && opNow) c.turn.op = "research";
        Eta rest = compute(gw, c, me, params, ctx);
        if (!rest.open()) return rest;
        double room = handRoom(g, me, cycles, params, ctx);
        double card = (opNow ? 0 : 1) + Math.max(0, cycles - 1) + room;
        double t = rest.turns() + card - overlap(params, card, rest); // GT-22
        return new Eta(true, t, rest.turnsLeft(), false, rest.tw(), rest.release(),
                String.format(Locale.ROOT, "[cycle the GW deck: %.1f researches expected, %d of %d cards made by us%s] ", cycles, m, d.size(),
                        room > 0 ? String.format(Locale.ROOT, ", %.1f Hand card(s) sold on the way", room) : "") + rest.why(), card);
    }

    /**
     * FW-24: the academia hand limit (I2a) - no research with 4+ patents in the Hand. Before the last of {@code researches} researches
     * {@code hand + researches - 4} cards must leave the Hand (a sale is an Operation, I3; a boost of the card costs Aquas), each researched
     * miss among them. Read as Operations: one a Turn. Without it the deck's way read the same with a full Hand as with room - a sale or a
     * boost of a spare card was no step of it. g114 P1 (FW-20c round, Y53-Y61): "cycle the GW deck" ETA 11.5 for nine years with 4-7 Hand
     * cards, 2-3 researches blocked each Turn, the GW card made Y83.
     */
    static int handRoom(GameState g, int me, double researches) { return handRoom(g, me, researches, null, null); }

    /**
     * GT-25 ({@code projects.gw.cycleRoom}): the room by the free Discard (G6) - the misses, their bonus supports (I2g) and the spare cards go
     * at no Operation, only a Hand card a goal holds ({@code GoalContext.reservedCards}) must leave by a sale or a boost before the last research.
     */
    static int handRoom(GameState g, int me, double researches, BotParams params, GoalContext ctx) {
        com.hf4all.game.model.Player p = g.players.get(me);
        if (com.hf4all.game.engine.StateOps.academiaExempt(g, p)) return 0;
        if (params != null && params.projects.gw.cycleRoom) {
            java.util.Set<String> held = ctx == null ? java.util.Set.of() : ctx.reservedCards(g, me);
            int n = 0;
            for (String id : p.hand) if (!com.hf4all.game.engine.Contracts.isContract(id) && held.contains(id)) n++;
            return Math.max(0, n + 1 - 4);
        }
        return (int) Math.ceil(Math.max(0, com.hf4all.game.engine.Contracts.patentHand(p) + researches - 4) - 1e-9);
    }

    /** GT-25: a copy that keeps the simulation's view ({@code g.sim}: the tops seen at its start) - Sim.copy drops it, every card face up. */
    static GameState viewCopy(GameState g, BotParams params) {
        GameState c = com.hf4all.game.bot.Sim.copy(g);
        if (params != null && params.projects.gw.cycleRoom) c.sim = g.sim; // only priced, never played
        return c;
    }

    /**
     * FW-20c: the factory kit is on its way to a Site of GW card {@code id}'s Black-Side type (the made stage's test for a GW no Factory of
     * ours makes). FW-27: or the network's next Site is a Claim of ours of that type, its kit not yet built - the Claim is ours on the map,
     * not the type plan's reading of the card. g108 P0 (FW-24 round, Y46): the kit Rocket ran dry on the way to our Vesta Claim (V), the
     * network back to stage 2 (a new V kit for Vesta), and Levitated Dipole (V) in the Hand read as a card to sell - sold Y46, the deck
     * cycled for it again till Y62, the GW Operational Y73 (base: Y57).
     */
    static boolean kitOnItsWay(GameState g, int me, GoalContext ctx, String id) {
        FactoryNetworkGoal net = network(ctx);
        if (net == null || !net.active(g, me)) return false;
        FactoryNetworkGoal.Assessment as = net.assess(g, me);
        String type = GwRocketGoal.blackSpec(id);
        if (type == null) return false;
        return kitSite(g, me, net, as, type) != null;
    }

    /**
     * FW-27b: the network builds its kit (stage 1-2: such an Assessment names no Site) for the card's type, and a Claim of ours of that type
     * waits for a Factory - the Claim anchors it (the type plan alone turns to the type of a GW card drawn, FW-20c). g108 P0 (FW-27 round,
     * Y46): stage 2 "boost the kit ... (type V)", our Claim on Vesta, Levitated Dipole (V) still read as a card to sell and sold.
     * FW-29b: whatever type the kit is built for - the kit flies to our waiting Claim. g108 fw29 P0 Y50: the type plan S -> M, the kit
     * "(type M)", the Dipole no longer held and sold by Y52 - and the kit flew to our Vesta Claim (V) in Y60.
     */
    static boolean claimWaits(GameState g, int me, int stage, String wanted, String type) { return waitingClaim(g, me, stage, wanted, type) != null; }

    /** The Claim of ours {@link #claimWaits} reads, or null. */
    static String waitingClaim(GameState g, int me, int stage, String wanted, String type) {
        if (stage < 1 || stage >= 3) return null;
        for (var e : g.sites.entrySet()) {
            com.hf4all.game.model.Site s = e.getValue();
            if (s == null || s.factory || s.busted || s.claim == null || s.claim != me) continue;
            var node = GameData.get().map.node(e.getKey());
            if (node != null && type.equals(node.spec)) return e.getKey();
        }
        return null;
    }

    /** The Site the network's kit heads for that makes a {@code type} card: its own Site ({@link #towardType}) or our waiting Claim (FW-27b). */
    static String kitSite(GameState g, int me, FactoryNetworkGoal net, FactoryNetworkGoal.Assessment as, String type) {
        if (as == null) return null;
        if (towardType(g, me, as, type)) return as.site().node();
        return net == null ? null : waitingClaim(g, me, as.stage(), net.wantedType(g, me), type);
    }

    /** The network's Site is of {@code type} and its kit is on the way (stage 3+), or the Site is a Claim of ours (FW-27). */
    static boolean towardType(GameState g, int me, FactoryNetworkGoal.Assessment as, String type) {
        if (as == null || as.site() == null || as.site().node() == null) return false;
        String node = as.site().node();
        if (!type.equals(GameData.get().map.node(node).spec)) return false;
        if (as.stage() >= 3) return true;
        com.hf4all.game.model.Site site = g.sites.get(node);
        return as.stage() >= 1 && site != null && !site.factory && site.claim != null && site.claim == me;
    }

    private static Eta compute(GwRocketGoal gw, GameState g, int me, BotParams params, GoalContext ctx) {
        if (!StateOps.hasModule(g, "m1")) return closed("no Module 1");
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        String hand = GwRocketGoal.gwInHand(g, me), key = GwRocketGoal.gwStack(g, me);
        if (hand == null && key == null) return researchFirst(gw, g, me, params, ctx);
        // FW-20b: a GW card in the Hand no Factory of ours makes, not of the type plan's types, is a card to sell (the deck cycle's draw):
        // the way is the deck's, read without it. g113 P0 (FW-21 round, Y64): the cycle's research of Mini-Mag Orion read the way closed
        // ("no maker Factory of ours") on the copy, eta:gw -4.67 - a freighter's research won, no GW card all game.
        // FW-20c: "made by us later" only when the kit is on its way to a Site of the card's type (the made stage's own test) - the type plan
        // turns to the type of a GW card drawn into the Hand (g113 P0 Y64: Mini-Mag Orion, M), so its types kept the drawn card and closed the way.
        // GT-16: with the dome preference, a Hand GW we make but cannot promote is the cycle's card to sell too.
        boolean dome = key == null && GwRocketGoal.domePref(g, me, params, ctx);
        if (key == null && (GwRocketGoal.makers(g, me, hand).isEmpty() && !kitOnItsWay(g, me, ctx, hand) || dome && !GwRocketGoal.madeAndDome(g, me, ctx, hand))) {
            GameState c = viewCopy(g, params);
            c.players.get(me).hand.removeIf(id -> Isotope.DECK.equals(GameData.get().cards.deckOf(id)) && (GwRocketGoal.makers(c, me, id).isEmpty()
                    && !kitOnItsWay(c, me, ctx, id) || dome && !GwRocketGoal.madeAndDome(c, me, ctx, id)));
            // GT-20: a card that holds the one GW slot (1A4) bars the research until it is sold - the sale takes this Turn's Operation, or a
            // Turn of its own once this Turn's is spent. om2-s84234-y60 P0: read as sold for free, the sale itself scored eta:gw -0.13..-0.33;
            // om5: with the Operation counted only while free, another use of it read the same as the sale, which came in Y68 (P1 took
            // the Dipole in Y66).
            double saleTurn = 0;
            // GT-21: with the free discard (G6) the card goes at no Operation, the research in the same Turn
            if (params.projects.gw.ownMakerFirst && !params.projects.gw.freeDiscard && !params.projects.gw.cycleRoom
                    && com.hf4all.game.engine.Operations.limitBlock(g.players.get(me), Isotope.DECK) != null) {
                if (c.turn != null && g.current == me && g.turn.op == null) c.turn.op = "sell";
                else saleTurn = 1;
            }
            // GT-20: the card sold is read as gone, not back in its deck: a GW sold goes to the bottom, which the cycle's make-up formula
            // would count as one more random card - fd1-s89581-y60 P1 Y61-Y66: with it every cycle step (the researched card back in the
            // deck) read eta:gw -0.30..-0.55 and the deck was never cycled. The sale's own urgency comes from the Turn counted above.
            Eta e = GwRocketGoal.gwInHand(c, me) == null ? researchFirst(gw, c, me, params, ctx) : compute(gw, c, me, params, ctx);
            if (saleTurn <= 0 || !e.open()) return e;
            return new Eta(true, e.turns() + saleTurn, e.turnsLeft(), e.full(), e.tw(), e.release(), "[the GW slot's card sold first, a Turn] " + e.why(), e.card() + saleTurn);
        }
        if (ctx == null) return closed("no Rocket");
        int turnsLeft = Currency.yearsLeft(g); // a Turn of ours a year
        if (GwRocketGoal.isOutpost(key)) {
            // FW-03: the GW made into an Outpost - the Rocket's trip there, then the rest as with the GW aboard there (its move of this Turn spent).
            // FW-30: no Rocket, or one stuck away (stuck-ship): a new Rocket from the Bank fetches it - its assembly Turn and a flight's estimate,
            // the same before and after the stuck one's write-off. g113 (fw27c, from Y30) P1 Y69-Y84: the GW made into the out1 at Lutetia, the
            // Rocket stuck since Y62 - "fetch from the out1 4 (estimate)" with it, "no Rocket" after its write-off (eta:gw -1.8): never written
            // off, the GW never fetched.
            Stack o = p.stacks.get(key);
            boolean fresh = r == null || r.cards.isEmpty() || StuckShipGoal.stuck(g, me, ctx, "rocket", params);
            GwRocketGoal.Trip trip = fresh ? null : o.node.equals(r.node) ? new GwRocketGoal.Trip(o.node, 0, null) : gw.tripTo(g, me, List.of(o.node));
            double fetch = fresh ? FactoryNetworkGoal.FLIGHT_TURNS + 1 : trip == null ? FactoryNetworkGoal.FLIGHT_TURNS : trip.route() == null ? 0 : trip.route().turns;
            GameState c = com.hf4all.game.bot.Sim.copy(g);
            Player cp = c.players.get(me);
            if (fresh) {
                Stack nr = Stack.at(o.node);
                nr.fuel = cp.stacks.get(key).fuel;
                cp.stacks.rocket = nr;
            }
            cp.stacks.rocket.cards.addAll(cp.stacks.get(key).cards);
            cp.stacks.rocket.node = o.node;
            cp.stacks.set(key, null);
            RocketKit.syncDryJettison(cp);
            // The fetch's leg ends in Turn {@code fetch}; the rest's first leg starts the Turn after, as a stop's next leg does (no extra shift).
            Eta rest = compute(gw, c, me, params, ctx);
            if (!rest.open()) return rest;
            double shift = fetch > 0 && g.current == me && g.turn.moved ? 1 : 0;
            return new Eta(true, fetch + shift + rest.turns(), turnsLeft, rest.full() && trip != null, rest.tw(), rest.release(),
                    String.format(Locale.ROOT, "[fetch from the %s %.0f%s] ", key, fetch, fresh ? " (a new Rocket from the Bank, estimate)" : trip == null ? " (estimate)" : "") + rest.why());
        }
        if (r == null) {
            // FW-32: no Rocket in its slot (a write-off, a stuck one parked as an Outpost) - a new one is assembled at the Bank: its Turn, then
            // the way as with that Rocket. g108 fw29c P0 Y46-Y64: the dead kit Rocket at Lagrange Burn #147, its write-off and its parking
            // each eta:gw -0.41 ("no Rocket": the way closed) - neither taken in 18 years, the V kit never flew, the Levitated Dipole never made.
            GameState c = com.hf4all.game.bot.Sim.copy(g);
            Player cp = c.players.get(me);
            cp.stacks.rocket = Stack.at(StateOps.bankNode(cp));
            Eta rest = compute(gw, c, me, params, ctx);
            if (!rest.open()) return rest;
            return new Eta(true, 1 + rest.turns(), turnsLeft, false, rest.tw(), rest.release(), "[a new Rocket at the Bank 1] " + rest.why(), rest.card(),
                    1 + rest.lead()); // GT-22: the assembly needs no card either
        }
        if (("rocket".equals(key) || hand != null) && StuckShipGoal.marooned(g, me, ctx, r)) return closed("the Rocket is marooned");
        // GT-24b: an Operational GW in a Rocket no engine flies on its tank (water: the GW burns isotopes, F4) away from the Bank and our iso
        // Factories is marooned too - marooned() reads only a ship that flies. r24-s50028 P0 Y56: the water refuel on Ganymede took the GW's
        // last engine, the model read the way open again ("ETA 6.0 ... full path"), the refuel scored +0.2 and the Rocket stood 16 years more.
        if ("rocket".equals(key) && StuckShipGoal.gwEngineless(g, me, ctx, r, params)) return closed("the Rocket is marooned (no engine flies it)");
        // GT-24c (IP-B04 from idle-plan): the Crew's Rocket no fuel takes home (StuckShipGoal.crewMarooned, the Crew alone too) away from our iso
        // Factories flies its GW nowhere either - marooned() reads only a crewless one. j3-s87426 P0 Y60-Y72: the Crew, the Operational Mini-Mag
        // Orion and water FTs on our Factory at Mercury: North pole, "ETA 6.0 ... full path: priority [isotopes: leg 4 + 3 refuel(s)]" 12 years,
        // FW-13 kept the Rocket from stuck-ship, the kit waited 11 years.
        if ("rocket".equals(key) && params.projects.gw.maroonedFree && !GwRocketGoal.isoFactories(g, me).contains(r.node)
                && StuckShipGoal.crewMarooned(g, me, ctx, r, params) && !twHere(gw, g, me, key, ctx, r.node)) return closed("the Crew's Rocket is marooned");
        boolean mine = g.current == me;
        int opShift = mine && g.turn.op == null ? 0 : 1;
        int moveShift = mine && !g.turn.moved ? 0 : 1;
        List<String> left = gw.stagesLeft(g, me);
        double t = 0;
        boolean first = true;
        double madeLeg = -1; // the made stage's leg to the maker (-1: none planned)
        String at = r.node; // where the Rocket is released (the last stop of the itinerary)
        boolean full = true; // the whole way to Operational seen: no estimate in it (the user's rule of 2026-11-12: then the GW has priority)
        StringBuilder why = new StringBuilder("[");
        // made
        if (left.contains("made")) {
            List<String> makers = GwRocketGoal.makers(g, me, hand);
            if (!makers.isEmpty()) {
                GwRocketGoal.Trip trip = gw.tripTo(g, me, makers);
                // No route now (a season, the fuel) is not the project lost: the leg is estimated, not the gate closed. Where the Crew would be
                // left without its way home is no concern of the ETA (LOOP-RULES rule 10: the Crew is a card like any other).
                boolean est = trip == null;
                double leg = est ? FactoryNetworkGoal.FLIGHT_TURNS : trip.route() == null ? 0 : trip.route().turns;
                madeLeg = leg;
                if (est) { trip = new GwRocketGoal.Trip(makers.get(0), 0, null); full = false; }
                at = trip.site();
                t += stop(leg, 1) + (leg > 0 ? moveShift : opShift);
                why.append(String.format(Locale.ROOT, "made: to %s %.0f%s + ET 1", GameData.get().map.name(trip.site()), leg, est ? " (estimate)" : ""));
            } else {
                // No maker of ours: the GW is not doable yet (the user's rule of 2026-11-12: priced once it can be done) - unless the kit
                // is on its way to a Site of the GW's Black-Side type, whose Factory makes it: then the network's ETA + the ET production
                // there (the kit's Rocket stands on it), so building that Factory is no jump. g82 Y50 P0: with "the Factory after next" the
                // industrialization of a Factory of another type read the GW 26 Turns further (eta:gw -1.29).
                FactoryNetworkGoal net = network(ctx);
                if (net == null || !net.active(g, me)) return closed("no maker Factory of ours");
                FactoryNetworkGoal.Assessment as = net.assess(g, me);
                com.hf4all.game.data.CardDb.CardDef def = GameData.get().cards.def(hand);
                String type = def == null || def.b == null ? null : def.b.spec;
                String toward = type == null ? null : kitSite(g, me, net, as, type);
                if (toward == null) return closed("no maker Factory of ours (the kit not on its way to a " + type + " Site)");
                NextFactory.Eta nf = net.eta(g, me);
                if (!Double.isFinite(nf.turns())) return closed("no maker Factory, the next Factory has no ETA");
                t += nf.turns() + 1;
                full = false;
                at = toward;
                why.append(String.format(Locale.ROOT, "made: the %s Factory in %.1f + ET 1", type, nf.turns()));
            }
            first = false;
        }
        // The TW (the user's rule of 2026-11-12: the whole way to an Operational TW seen has priority as well): an unpromoted GW with a place
        // to promote at is aimed at the TW - the Rocket's leg there from the maker, the promotion, the Purple-Side's supports - instead of the
        // GW's own supports (GwRocketGoal's operational stage stops at the promotion).
        boolean twTarget = false;
        String twBarNote = null; // GT-01
        if (!(key != null && GwRocketGoal.promotedTw(g, me))) {
            Tw tw = twPlan(gw, g, me, hand, key, ctx);
            if (tw != null && tw.bar() != null) { twBarNote = tw.bar(); tw = null; }
            if (tw != null) {
                twTarget = true;
                t += tw.turns() + (first ? (tw.leg() > 0 ? moveShift : opShift) : 0);
                if (!tw.full()) full = false;
                at = tw.place();
                why.append(first ? "" : "; ").append(tw.why());
                first = false;
            }
        }
        // operational (the GW's own supports; a promoted TW's too - its stack read on the Purple-Side)
        if (!twTarget && left.contains("operational")) {
            String chainNote = null; // GT-28
            int short_;
            double leg;
            if (key == null) {
                // Not made yet: the GW put into the Rocket by hand (as GwRocketGoal.strandsAtMaker does) - what it lacks there and the supports
                // of ours that bring it nearer (the Hand, our stacks, a Bernal's chain: GwRocketGoal.fixes). A support at the maker needs no leg.
                List<String> makers = GwRocketGoal.makers(g, me, hand);
                GameState c = com.hf4all.game.bot.Sim.copy(g);
                Player cp = c.players.get(me);
                cp.hand.remove(hand);
                cp.stacks.rocket.cards.add(CardInst.patent(hand, "b", 728510));
                RocketKit.syncDryJettison(cp);
                String mk = makers.isEmpty() ? StateOps.bankNode(p) : makers.get(0);
                short_ = supports(GwRocketGoal.lack(cp.stacks.rocket.cards, GameData.get().map.zoneOf(mk)));
                leg = 0;
                if (short_ > 0) {
                    List<GwRocketGoal.Fix> fx = gw.fixes(c, me, "rocket");
                    List<String> places = GwRocketGoal.fixPlaces(c, me, fx);
                    if (fx.isEmpty()) { leg = FactoryNetworkGoal.FLIGHT_TURNS; full = false; }
                    else if (!places.contains(mk)) {
                        // FW-07: from the maker (the GW made first) - or, when shorter, the supports first: the Rocket to them now, then to the
                        // maker, where the GW is made into it already supported (the made stage's leg is replaced by the two).
                        GameState atMaker = com.hf4all.game.bot.Sim.copy(c);
                        atMaker.players.get(me).stacks.rocket.node = mk;
                        GwRocketGoal.Trip after = gw.tripTo(atMaker, me, places);
                        double a = after == null ? FactoryNetworkGoal.FLIGHT_TURNS : after.route() == null ? 0 : after.route().turns;
                        GwRocketGoal.Trip sup = gw.tripTo(c, me, places);
                        double b = Double.POSITIVE_INFINITY;
                        if (sup != null && madeLeg >= 0) {
                            double l1 = sup.route() == null ? 0 : sup.route().turns;
                            GameState atPlace = com.hf4all.game.bot.Sim.copy(c);
                            atPlace.players.get(me).stacks.rocket.node = sup.site();
                            GwRocketGoal.Trip toMaker = gw.tripTo(atPlace, me, GwRocketGoal.makers(g, me, hand));
                            if (toMaker != null) b = l1 + (toMaker.route() == null ? 0 : toMaker.route().turns) - madeLeg; // replaces the made leg
                        }
                        leg = Math.min(a, b < 0 ? 0 : b);
                        if (after == null && sup == null) full = false;
                    }
                }
            } else {
                Stack s = p.stacks.get(key);
                short_ = supports(GwRocketGoal.lack(s.cards, GameData.get().map.zoneOf(s.node)));
                List<GwRocketGoal.Fix> fx = gw.fixes(g, me, key);
                // No support of ours yet is an estimate, as for the GW in the Hand - closing the gate here read the GW's production as the
                // project lost (g82 Y54 probe: "ET-produce into an Outpost at Hertha" eta:gw -0.5..-1.2).
                if (short_ > 0 && fx.isEmpty()) { leg = FactoryNetworkGoal.FLIGHT_TURNS; full = false; }
                else if (short_ > 0 && fx.stream().noneMatch(f -> gw.isHere(g, me, key, f))) {
                    if (!"rocket".equals(key)) { leg = FactoryNetworkGoal.FLIGHT_TURNS; full = false; } else {
                    GwRocketGoal.Trip trip = gw.tripTo(g, me, GwRocketGoal.fixPlaces(g, me, fx));
                    leg = trip == null ? FactoryNetworkGoal.FLIGHT_TURNS : trip.route() == null ? 0 : trip.route().turns; // no route now: an estimate
                    if (trip == null) full = false; else at = trip.site();
                    }
                } else leg = 0;
                // GT-28 (projects.gw.chainSupports): the support made here may need one of its own (a reactor that needs a radiator) - the
                // rest of the chain after it, from where its fixes are. j4-s73278 P0 Y56-Y78: Amat-catalyzed on our S Factory at Europa, the
                // Hand's Lyman Alpha Trap made there (Free Radical Hydrogen Trap, 1 Therm) read "1 support, leg 0, ETA 3, full path"; made, it
                // read "1 support, leg 4, ETA 6" - the production scored eta:gw below a fundraise for 22 years, the GW Operational Y81.
                if (params.projects.gw.chainSupports && short_ > 0 && leg == 0 && !fx.isEmpty()) {
                    GwRocketGoal.Fix here = null;
                    for (GwRocketGoal.Fix f : fx) if (("et".equals(f.kind()) || "transfer".equals(f.kind())) && gw.isHere(g, me, key, f)) { here = f; break; }
                    if (here != null) {
                        GameState c = com.hf4all.game.bot.Sim.copy(g);
                        Stack cs = c.players.get(me).stacks.get(key);
                        if ("et".equals(here.kind())) { c.players.get(me).hand.remove(here.card()); cs.cards.add(CardInst.patent(here.card(), "b", 728530)); }
                        else {
                            Stack from = c.players.get(me).stacks.get(here.from());
                            for (int i = from.cards.size() - 1; i >= 0; i--) if (here.uids().contains(from.cards.get(i).uid)) cs.cards.add(from.cards.remove(i));
                        }
                        int rest = supports(GwRocketGoal.lack(cs.cards, GameData.get().map.zoneOf(cs.node)));
                        if (rest > 0) {
                            List<GwRocketGoal.Fix> fx2 = gw.fixes(c, me, key);
                            double leg2;
                            if (fx2.isEmpty()) { leg2 = FactoryNetworkGoal.FLIGHT_TURNS; full = false; }
                            else if (fx2.stream().anyMatch(f -> gw.isHere(c, me, key, f))) leg2 = 0;
                            else if (!"rocket".equals(key)) { leg2 = FactoryNetworkGoal.FLIGHT_TURNS; full = false; }
                            else {
                                GwRocketGoal.Trip trip = gw.tripTo(c, me, GwRocketGoal.fixPlaces(c, me, fx2));
                                leg2 = trip == null ? FactoryNetworkGoal.FLIGHT_TURNS : trip.route() == null ? 0 : trip.route().turns;
                                if (trip == null) full = false; else at = trip.site();
                            }
                            t += stop(leg2, rest);
                            chainNote = String.format(Locale.ROOT, "; the support's own: %d support(s), leg %.0f", rest, leg2);
                        }
                    }
                }
            }
            if (short_ > 0) {
                t += stop(leg, short_) + (first ? (leg > 0 ? moveShift : opShift) : 0);
                why.append(String.format(Locale.ROOT, "%soperational: %d support(s), leg %.0f", first ? "" : "; ", short_, leg));
                if (chainNote != null) why.append(chainNote);
                first = false;
            }
        }
        // isotopes
        Stack gs = key == null ? null : p.stacks.get(key);
        boolean free = gs != null && com.hf4all.game.bot.FuelPump.freeGw(gs);
        // Once fuelled (GwRocketGoal's isotopes stage done) the project is done: what a flight burns is the flight's cost, not the project
        // reopened (g82 Y62 probe: the GW Rocket's flight with the kit read eta:gw -0.56, the refuel back at Hertha in its ETA).
        // FW-06: at our iso Factory it is done only with the isotope FTs it is refuelled to (the user's rule of change 154: at least
        // MIN_ISOTOPE_FTS) - g82 FW-05 P1 left Hertha on its last isotopes and stood empty on Hygiea to the end.
        if (gs != null && !left.contains("isotopes")) {
            boolean atIso = GwRocketGoal.isoFactories(g, me).contains(gs.node);
            if (!atIso || com.hf4all.game.bot.FuelPump.isotopes(gs) >= GwRocketGoal.isotopeTarget(g, gs) - 1e-9) free = true;
            // GT-02: burnt out away from the iso Factory - the refuel is due (ProjectDefs.gwDone reads the same)
            if (params.projects.gw.tripFuel && "rocket".equals(key) && !atIso && !com.hf4all.game.bot.FuelPump.freeGw(gs) && com.hf4all.game.bot.FuelPump.isotopes(gs) <= 1e-9) free = false;
        }
        if (!free) {
            // Before the GW is made there is no iso-standard yet: it becomes the GW's own Spectral Type (M1 1C2b), so its maker is the iso
            // Factory, where the Rocket stands after the ET production.
            boolean preMade = gs == null;
            List<String> iso = preMade && hand != null ? GwRocketGoal.makers(g, me, hand) : GwRocketGoal.isoFactories(g, me);
            int fts = gs == null ? params.gwRocket.isotopes : (int) Math.ceil(Math.max(0, GwRocketGoal.isotopeTarget(g, gs) - com.hf4all.game.bot.FuelPump.isotopes(gs)));
            if (fts > 0 && !iso.isEmpty()) {
                double leg = preMade || iso.contains(at) ? 0 : FactoryNetworkGoal.FLIGHT_TURNS; // at the iso Factory already (the maker): no leg
                // GT-24c (IP-B04): also with no stage left - GT-02's burnt-out GW away from its iso Factory (the stage reads done, the refuel is due)
                if ("rocket".equals(key) && (left.size() == 1 || params.projects.gw.maroonedFree && left.isEmpty())) { // only the isotopes left: the real trip
                    GwRocketGoal.Trip trip = gw.tripTo(g, me, iso);
                    leg = trip == null ? FactoryNetworkGoal.FLIGHT_TURNS : trip.route() == null ? 0 : trip.route().turns;
                    if (trip != null) at = trip.site();
                    else if (params.projects.gw.maroonedFree) full = false; // GT-24b: no route seen - an estimate, not the whole way (FW-13's wait)
                }
                t += stop(leg, fts) + (first ? (leg > 0 ? moveShift : opShift) : 0);
                why.append(String.format(Locale.ROOT, "%sisotopes: leg %.0f + %d refuel(s)", first ? "" : "; ", leg, fts));
            } else if (fts > 0) { why.append(first ? "" : "; ").append("isotopes: no iso Factory (not counted)"); full = false; }
        }
        if (twBarNote != null) why.append(why.length() > 1 ? "; " : "").append("no TW yet: ").append(twBarNote);
        why.append("]");
        if (turnsLeft - t < params.projects.gw.useTurns) return closed(String.format(Locale.ROOT, "ETA %.1f + %d use Turns past the end (%d left) %s", t, params.projects.gw.useTurns, turnsLeft, why));
        // GT-22: the flight to the maker needs no card - the lead the card's research or the deck's cycle may run alongside
        return new Eta(true, t, turnsLeft, full, twTarget, at, why.toString(), 0, Math.max(0, madeLeg));
    }

    /** GT-24c: the GW's TW is promoted where the Rocket stands (its place is here, no contract bar) - a marooned Rocket's GW still has that way. */
    private static boolean twHere(GwRocketGoal gw, GameState g, int me, String key, GoalContext ctx, String node) {
        if (GwRocketGoal.promotedTw(g, me)) return false;
        Tw tw = twPlan(gw, g, me, null, key, ctx);
        return tw != null && tw.bar() == null && node.equals(tw.place());
    }

    /** The way from the made GW to an Operational TW: the leg to the promotion place, the promotion, the Purple-Side's supports. {@code bar}: GT-01, why there is none now. */
    record Tw(double turns, double leg, boolean full, String place, String why, String bar) {
        Tw(double turns, double leg, boolean full, String place, String why) { this(turns, leg, full, place, why, null); }
    }

    /**
     * GT-01: why the engine refuses the promotion of GW card {@code gw} at {@code place} under Module 4 (4C7e: a completed gold-side or
     * Exodus contract, and without the option "Promotions without implants" Colonists with 4 different augmentations there), or null.
     */
    public static String twBar(GameState g, int me, CardInst gw, String place) {
        if (gw == null || place == null || !com.hf4all.game.engine.Augmentations.on(g)) return null;
        com.hf4all.game.engine.Augmentations.PromoReq req = com.hf4all.game.engine.Augmentations.promotionReq(g, g.players.get(me), gw, place);
        return req == null ? null : req.block();
    }

    /**
     * GT-08: our GW in space has its promotion place - a Colony of ours on a Site of its dome, or at least our Factory there (the Colony is
     * the Crew's free action on arrival): the contract is then what the TW still waits for.
     */
    public static boolean twPlaceReady(GameState g, int me) {
        CardInst c = GwRocketGoal.gwCard(g, me);
        if (c == null || !"b".equals(c.side)) return false;
        com.hf4all.game.data.CardDb.Dome dome = com.hf4all.game.engine.Promotion.domeOf(c);
        return dome != null && (PromotionsGoal.ownPlace(g, me, dome) != null || PromotionsGoal.promotionPlace(g, me, dome) != null || !PromotionsGoal.domeFactories(g, me, dome).isEmpty());
    }

    /** GT-01: {@link #twBar} of our GW in space at the place it would be promoted at (our Colony of its dome, else our Factory of it); null without one. */
    public static String twBar(GameState g, int me) {
        CardInst c = GwRocketGoal.gwCard(g, me);
        if (c == null || !"b".equals(c.side)) return null;
        com.hf4all.game.data.CardDb.Dome dome = com.hf4all.game.engine.Promotion.domeOf(c);
        if (dome == null) return null;
        String place = PromotionsGoal.ownPlace(g, me, dome);
        if (place == null) place = PromotionsGoal.promotionPlace(g, me, dome);
        if (place == null) { List<String> df = PromotionsGoal.domeFactories(g, me, dome); place = df.isEmpty() ? g.players.get(me).stacks.get(GwRocketGoal.gwStack(g, me)).node : df.get(0); }
        return twBar(g, me, c, place);
    }

    /**
     * Null when the GW has no place to promote at: our Colony of its dome ({@link PromotionsGoal#ownPlace}, {@link PromotionsGoal#promotionPlace}),
     * else our Factory of the dome with the Crew aboard the Rocket to found the Colony on arrival (change 162). The Rocket is read standing on the
     * maker (where the GW comes aboard) or where the GW's stack stands.
     */
    static Tw twPlan(GwRocketGoal gw, GameState g, int me, String hand, String key, GoalContext ctx) {
        Player p = g.players.get(me);
        CardInst card = null;
        if (key != null) { for (CardInst c : p.stacks.get(key).cards) if (com.hf4all.game.engine.Isotope.isGw(c)) card = c; }
        else card = CardInst.patent(hand, "b", 728511);
        if (card == null || !"b".equals(card.side)) return null;
        com.hf4all.game.data.CardDb.Dome dome = com.hf4all.game.engine.Promotion.domeOf(card);
        if (dome == null) return null;
        String place = PromotionsGoal.ownPlace(g, me, dome);
        if (place == null) place = PromotionsGoal.promotionPlace(g, me, dome);
        boolean found = false, parade = false;
        if (place == null) {
            List<String> df = PromotionsGoal.domeFactories(g, me, dome);
            boolean crew = p.stacks.rocket != null && p.stacks.rocket.cards.stream().anyMatch(c -> c.crew != null);
            if (df.isEmpty() || !crew) return null;
            place = df.get(0);
            found = true;
            // GT-23: a Crew with a glory chit founds no Colony (ColonyLeaf: a Tragedy) - its parade at the Bank comes first, there and back.
            // g2-s18973 P0 Y55-Y81 (idle-plan): the Crew with the Jupiter chit aboard on our Hyperion Factory, "ETA 1.0 Turns to an
            // Operational TW (found the Colony)" 20+ years, every tw plan "no concrete plan".
            parade = gw.twParade() && p.stacks.rocket.cards.stream().anyMatch(c -> c.crew != null && c.glory != null);
        }
        if (gw.twContract()) { // GT-01: Module 4 bars the promotion (no gold-side / Exodus contract of ours yet) - no TW path now
            String bar = twBar(g, me, card, place);
            if (bar != null) return new Tw(0, 0, false, place, null, bar);
        }
        // The Rocket with the GW aboard, where it takes it: on the maker (made later), or where the GW's stack stands.
        GameState c = com.hf4all.game.bot.Sim.copy(g);
        Player cp = c.players.get(me);
        if (key == null) {
            List<String> makers = GwRocketGoal.makers(g, me, hand);
            if (makers.isEmpty()) return null;
            cp.hand.remove(hand);
            cp.stacks.rocket.cards.add(CardInst.patent(hand, "b", 728511));
            cp.stacks.rocket.node = makers.get(0);
        } else if (!"rocket".equals(key)) {
            cp.stacks.rocket.node = p.stacks.get(key).node; // the Rocket fetches it there (a transfer)
        }
        RocketKit.syncDryJettison(cp);
        boolean full = true;
        double leg = 0;
        if (!place.equals(cp.stacks.rocket.node)) {
            GwRocketGoal.Trip trip = gw.tripTo(c, me, List.of(place));
            if (trip == null) { leg = FactoryNetworkGoal.FLIGHT_TURNS; full = false; }
            else leg = trip.route() == null ? 0 : trip.route().turns;
        }
        if (parade) { leg += 2 * FactoryNetworkGoal.FLIGHT_TURNS; full = false; } // GT-23: to the Bank and back, an estimate
        // The promotion (an Operation), then what the Purple-Side lacks there and the supports of ours that bring it.
        Stack rk = cp.stacks.rocket;
        for (int i = 0; i < rk.cards.size(); i++) if (com.hf4all.game.engine.Isotope.isGw(rk.cards.get(i))) rk.cards.set(i, CardInst.patent(rk.cards.get(i).id, "p", 728512));
        rk.node = place;
        int short_ = supports(GwRocketGoal.lack(rk.cards, GameData.get().map.zoneOf(place)));
        double supLeg = 0;
        if (short_ > 0) {
            List<GwRocketGoal.Fix> fx = gw.fixes(c, me, "rocket");
            List<String> places = GwRocketGoal.fixPlaces(c, me, fx);
            if (fx.isEmpty()) { supLeg = FactoryNetworkGoal.FLIGHT_TURNS; full = false; }
            else if (!places.contains(place)) {
                GwRocketGoal.Trip trip = gw.tripTo(c, me, places);
                supLeg = trip == null ? FactoryNetworkGoal.FLIGHT_TURNS : trip.route() == null ? 0 : trip.route().turns;
            }
        }
        double turns = stop(leg, 1) + (short_ > 0 ? stop(supLeg, short_) : 0);
        return new Tw(turns, leg, full, place, String.format(Locale.ROOT, "TW: to %s %.0f%s%s + promote 1; %d Purple-Side support(s)%s, leg %.0f",
                GameData.get().map.name(place), leg, found ? (parade ? " (found the Colony after the Crew's parade at the Bank)" : " (found the Colony)") : "", full ? "" : " (estimate)", short_, short_ > 0 && supLeg == FactoryNetworkGoal.FLIGHT_TURNS && !full ? " none of ours" : "", supLeg));
    }

    /** The supports a lack reads as: an unsupported GW lacks {@code lack - 10} reasons, a supported one only therms (a radiator: one). */
    static int supports(int lack) {
        if (lack == Integer.MAX_VALUE) return 0;
        if (lack >= 10) return Math.max(1, lack - 10);
        return lack > 0 ? 1 : 0;
    }

    private static FactoryNetworkGoal network(GoalContext ctx) {
        if (ctx == null || ctx.goals() == null) return null;
        for (var x : ctx.allGoals()) if (x instanceof FactoryNetworkGoal n) return n; // FW-29c: also in a plan of a few goals
        return null;
    }

    /** The price of a Turn of the GW project at ETA {@code e} (in the planner's units). */
    public static double costOfDelay(Eta e, double importance, BotParams params, Currency cur, GameState g, int me) {
        BotParams.Projects.Gw q = params.projects.gw;
        double end = q.endValue > 0 ? q.endValue : e.tw() ? params.promotions.twValue : params.gwRocket.value; // a working TW: at least 10 VP (the user's rule)
        double slack = Math.max(q.minSlack, e.turnsLeft() - e.turns() - q.useTurns);
        return q.weight * importance * cur.vp(q.flowVpPerTurn + end / slack);
    }

    /**
     * FW-05: the position with the GW project done - the GW's Outpost merged into the Rocket where it stands (the swap or the transfer), its
     * stack holding the isotope FTs it is refuelled to. The next Factory behind the GW is read from here: from the old ship it read the swap
     * as a loss (g82 Y61 probe: the kit's ship the GW ship with no isotopes yet, eta:next-factory -0.49 every Turn, the Rocket idle at Hertha).
     */
    public static GameState completed(GameState g, int me) {
        GameState c = com.hf4all.game.bot.Sim.copy(g);
        Player p = c.players.get(me);
        String key = GwRocketGoal.gwStack(c, me);
        Stack r = p.stacks.rocket;
        if (r == null || key == null) return c;
        if (GwRocketGoal.isOutpost(key)) {
            Stack o = p.stacks.get(key);
            r.cards.addAll(o.cards);
            r.isoFts = r.isoFtsOr0() + o.isoFtsOr0();
            r.node = o.node;
            p.stacks.set(key, null);
            RocketKit.syncDryJettison(p);
            key = "rocket";
        }
        Stack s = p.stacks.get(key);
        int target = (int) Math.ceil(GwRocketGoal.isotopeTarget(c, s));
        if (s.isoFtsOr0() < target && !com.hf4all.game.bot.FuelPump.freeGw(s)) s.isoFts = target;
        return c;
    }

    /**
     * Framework B, first step (FW-04): the position as the Rocket's other project finds it once this one releases the Rocket - the Rocket at
     * {@code node} with its cards, this Turn's Operation and move spent (the same shift before and after a step).
     */
    public static GameState releasedAt(GameState g, int me, String node) {
        GameState c = com.hf4all.game.bot.Sim.copy(g);
        Stack rk = c.players.get(me).stacks.rocket;
        if (rk != null && node != null) rk.node = node;
        if (c.turn.op == null) c.turn.op = "released";
        c.turn.moved = true;
        return c;
    }

    /**
     * Post-Factory release state for {@code behindNet}: places the Rocket at {@code node} and marks {@code node}
     * as our completed Factory so the GW ETA sees the refuel and ET-production capability that finishing the Factory unlocks.
     */
    public static GameState releasedAtFactory(GameState g, int me, String node) {
        GameState c = releasedAt(g, me, node);
        if (node != null && GameData.get().map.node(node) != null && GameData.get().map.node(node).isSite()) {
            com.hf4all.game.model.Site st = StateOps.site(c, node);
            st.claim = me;
            st.factory = true;
            st.busted = false;
        }
        return c;
    }

    /** The potential the planner compares: the ETA capped at {@code capTurns}; a closed gate reads as the cap. */
    public static double potential(Eta e, BotParams params) {
        return e.open() ? Math.min(e.turns(), params.projects.gw.capTurns) : params.projects.gw.capTurns;
    }
}
