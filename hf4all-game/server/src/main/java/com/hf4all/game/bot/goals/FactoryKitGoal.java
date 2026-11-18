package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.Routes;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.bot.goals.leaf.AcquireCardLeaf;
import com.hf4all.game.bot.goals.leaf.BoostLeaf;
import com.hf4all.game.bot.goals.leaf.DiscardCardLeaf;
import com.hf4all.game.bot.goals.leaf.EtProduceLeaf;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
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
import java.util.Comparator;
import java.util.HashSet;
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
 * The kit made at a Factory of ours ({@link #etKits}, the user's rule of 2026-11-06): the distance is at most the Turns to it, and at the
 * Factory each card is asked of {@code et-produce[into=rocket]}, from elsewhere the Rocket's flight there.
 */
public final class FactoryKitGoal extends Capability {

    public static final String NAME = "factory-kit";

    public FactoryKitGoal(Map<String, String> args, BotParams params) { super(NAME, args, params); }

    private static final Set<String> EDGES = Set.of(RobonautGoal.NAME, AcquireCardLeaf.NAME, BoostLeaf.NAME, DiscardCardLeaf.NAME, WriteOffLeaf.NAME, TransferLeaf.NAME, EtProduceLeaf.NAME, FlightLeaf.NAME);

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
        // Change 161: a made card's quality counts on the map too, and no clamp at 0 - with the credit larger than the Turns left the kit read 0 in the
        // Hand already, and its last ET production gained nothing (seed 139 P0 Y45-Y52: Sandworm made at Hyperion, Femtochemistry never).
        if (kit.onMap()) return madeQuality(g, me, kit);
        double made = cur.turns(etTurns(g, me, bestEt(g, me)));
        // Change 160: a kit card made on its Black-Side keeps what it gained (quality against the kit on its White-Sides), so the ET production
        // that betters the kit gains its whole worth; the upgrade not made yet is no credit (no pull to stay at the Factory, no loss to leave).
        if (kit.complete()) return Math.min(made, cur.turns(1) + cur.aquas(plannedQuote(g, me, kit))) + madeQuality(g, me, kit);
        long decks = kit.missing().stream().filter(d -> !"robonaut".equals(d)).count();
        return Math.min(made, decks * cur.card(1, params.research.assumedCost) + (kit.cycle() ? cur.turns(1) : 0) + cur.turns(1) + cur.aquas(plannedQuote(g, me, kit)));
    }

    @Override public String status(GameState g, int me) {
        Kit kit = kit(g, me, ctx);
        EtKit et = kit.onMap() ? null : bestEt(g, me);
        String made = et == null ? "" : "; made at " + GameData.get().map.name(et.node()) + ": " + names(et.kit());
        EtUpgrade up = kit.onMap() ? null : etUpgrade(g, me);
        String better = up == null ? "" : String.format("; bettered here by ET production: %s, ISRU %d (gap %.2f)", names(up.kit()), up.kit().isru(), up.gap());
        Set<Integer> engine = engineSupports(g, me);
        String apart = engine.isEmpty() ? ""
                : takes(kit, engine) ? sharing(engineLoss(g, me, kit, ctx != null && ctx.currency() != null ? ctx.currency() : new com.hf4all.game.bot.Currency(params), params, ctx))
                : takes(planKitFrom(g, me, owned(g, me, bernalSupports(g, me, ctx))), engine) ? " (supports of its own: the Rocket keeps its engine, change 261)" : "";
        return (kit.onMap() ? "on the map" : kit.complete() ? "in the Hand: " + names(kit) : "missing " + kit.missing()) + apart + made + better;
    }

    /** The status's word on a kit that shares the Rocket's engine (change 263): what follows the industrialization. */
    private static String sharing(EngineLoss l) {
        return switch (l.option()) {
            case "refit" -> String.format(" (shares the Rocket's engine: the Factory on %s makes %s into it, %.2f, change 263)", GameData.get().map.name(l.refitAt()), Cards.sideStats(l.refitCard(), "b").name, l.price());
            case "rebuild" -> String.format(" (shares the Rocket's engine: written off and a new ship built, %.2f, change 263)", l.price());
            case "flat" -> String.format(" (shares the Rocket's engine: no refit or rebuild in sight, %.2f)", l.price());
            default -> "";
        };
    }

    @Override public List<Boost> boosts(GameState g, int me, GoalContext c) {
        List<Boost> out = new ArrayList<>();
        if (!ourTurn(g, me)) return out;
        Player p = g.players.get(me);
        Kit kit = kit(g, me, ctx);
        out.addAll(leoAsks(g, me));
        if (kit.onMap()) return out;
        out.addAll(etAsks(g, me));
        out.addAll(blackAsks(g, me));
        EtUpgrade up = etUpgrade(g, me);
        if (up != null) for (GoodRocketGoal.Owned o : up.flips())
            out.add(Asks.to(this, params, EtProduceLeaf.NAME, Map.of("site", up.node(), "card", o.card().id, "into", "rocket"),
                    "ET-produce " + Cards.sideStats(o.card().id, "b").name + " into the Rocket: a better factory kit " + names(up.kit())));
        if (!kit.complete()) {
            String d = kit.missing().isEmpty() ? null : kit.missing().get(0);
            if (d == null || !AcquireCardLeaf.available(g, me, d)) return out;
            // OT-12: the robonaut on top of its deck planned beside one we own is asked as a card (the robonaut goal is met by the owned one)
            boolean otherTop = kit.cards().stream().anyMatch(o -> o.card().uid != null && o.card().uid >= 720000 && o.card().uid < 730000);
            if ("robonaut".equals(d) && !otherTop) {
                out.add(ask(RobonautGoal.NAME, Map.of("isru", "99"), Boost.Strength.HIGH, "a robonaut for the factory kit"));
                return out;
            }
            String top = BernalKit.topName(g, d);
            boolean cycle = kit.cycle() && kit.missing().size() == 1; // change 225: the useless top is the last missing deck's
            Map<String, String> a = cycle ? Map.of("deck", d, "cycle", "yes") : Map.of("deck", d);
            out.add(ask(AcquireCardLeaf.NAME, a, Boost.Strength.HIGH, (cycle ? "cycle the " + d + " deck (research " : "research ") + top + (cycle ? " to sell)" : " for the factory kit")));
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

    /* ---------------------------------------------------------------- the kit made at a Factory of ours (the user's rule of 2026-11-06) */

    /**
     * A kit the Rocket carries with no boost from home: the kit's Hand cards {@code flips} made on their Black-Side at our Factory on {@code node}
     * into the Rocket (I8), the rest of {@code kit} aboard already; {@code ops}: the ET productions it takes (one Operation each, an Engineer of
     * ours there makes one more, 2C1d).
     */
    public record EtKit(String node, Kit kit, List<GoodRocketGoal.Owned> flips, int ops) {}

    /** Every Factory of ours where the Hand's kit cards made on their Black-Side complete a kit in the Rocket that industrializes; memoised per plan. */
    public static List<EtKit> etKits(GameState g, int me, GoalContext ctx) {
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        if (r == null) return List.of();
        String zone = GameData.get().map.zoneOf(StateOps.bankNode(p));
        List<String> sig = new ArrayList<>();
        for (CardInst c : r.cards) sig.add(c.id + ":" + c.side + ":" + c.orient);
        Object mk = List.of("etKits", me, List.copyOf(p.hand), r.node, sig, FactoryNetworkGoal.claimsSignature(g), BernalKit.reserved(g, me));
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        if (m != null && m.containsKey(mk)) {
            @SuppressWarnings("unchecked") List<EtKit> hit = (List<EtKit>) m.get(mk);
            return hit;
        }
        List<EtKit> out = new ArrayList<>();
        Kit flying = kitIn(g, me, r, zone);
        {
            List<GoodRocketGoal.Owned> aboard = new ArrayList<>(), hand = new ArrayList<>();
            for (CardInst c : r.cards) {
                String deck = GameData.get().cards.deckOf(c.id);
                if (c.crew == null && kitDeck(deck)) aboard.add(new GoodRocketGoal.Owned(c, -1, deck));
            }
            for (GoodRocketGoal.Owned o : owned(g, me, false)) if (o.handIdx() >= 0 && o.handIdx() < p.hand.size()) hand.add(o);
            for (String site : StateOps.siteIds(g)) {
                Site s = g.sites.get(site);
                if (s == null || !s.factory || s.claim == null || s.claim != me) continue;
                List<GoodRocketGoal.Owned> pool = new ArrayList<>(aboard);
                Map<Integer, GoodRocketGoal.Owned> made = new java.util.HashMap<>();
                for (GoodRocketGoal.Owned o : hand) {
                    if (!Operations.etMatches(g, p, site, o.card().id)) continue;
                    int uid = 840000 + made.size();
                    made.put(uid, o);
                    pool.add(new GoodRocketGoal.Owned(CardInst.patent(o.card().id, "b", uid), -1, o.deck()));
                }
                if (made.isEmpty()) continue;
                int taken = 0;
                for (Kit kit : pairs(g, me, pool, zone)) {
                    if (taken >= MAX_ET_PAIRS) break;
                    List<GoodRocketGoal.Owned> flips = new ArrayList<>();
                    int abilities = 0;
                    for (GoodRocketGoal.Owned o : kit.cards()) if (o.card().uid != null && made.containsKey(o.card().uid)) {
                        flips.add(made.get(o.card().uid));
                        abilities += blackOnlyAbilities(o.card().id);
                    }
                    if (flips.isEmpty()) continue;
                    // A kit aboard already (change 100): only a made kit with a lower ISRU, or as low with an ability of its own, replaces it.
                    if (flying != null && !(kit.isru() < flying.isru() || kit.isru() == flying.isru() && abilities > 0)) continue;
                    if (!industrializes(g, me, kit)) continue;
                    int per = 1 + ColonistUse.engineersAt(g, me, site);
                    out.add(new EtKit(site, kit, flips, (flips.size() + per - 1) / per));
                    taken++;
                }
            }
        }
        if (m != null) m.put(mk, out);
        return out;
    }

    /** The robonaut + refinery pairs priced at each Factory for a made kit ({@link #etKits}, change 100): the best few by ISRU, mass and cards. */
    static final int MAX_ET_PAIRS = 3;

    /**
     * The made kit the Factory network chose ({@link FactoryNetworkGoal#madeStep}: the one its price ranks first, change 100), else the one the
     * fewest Turns away ({@link #etTurns}), or null.
     */
    private EtKit bestEt(GameState g, int me) {
        if (ctx != null) for (com.hf4all.game.bot.Goal goal : ctx.goals()) {
            if (!(goal instanceof FactoryNetworkGoal fn)) continue;
            FactoryNetworkGoal.MadeStep st = fn.madeStep(g, me);
            if (st == null || st.own()) break;
            for (EtKit e : etKits(g, me, ctx)) {
                List<String> ids = new ArrayList<>();
                for (GoodRocketGoal.Owned o : e.flips()) ids.add(o.card().id);
                if (e.node().equals(st.node()) && ids.equals(st.cards())) return e;
            }
            break;
        }
        EtKit best = null;
        double top = Double.POSITIVE_INFINITY;
        for (EtKit e : etKits(g, me, ctx)) {
            double t = etTurns(g, me, e);
            if (t < top) { top = t; best = e; }
        }
        return best;
    }

    /** The Turns to a made kit: its ET productions, and with the Rocket elsewhere the Turn to set out plus the safest route there; infinity for none. */
    private double etTurns(GameState g, int me, EtKit e) {
        if (e == null) return Double.POSITIVE_INFINITY;
        Stack r = g.players.get(me).stacks.rocket;
        if (r.node.equals(e.node())) return e.ops();
        RocketKit.Ship rocket = RocketKit.shipOf(g, me, "rocket", ctx);
        RoutePlan route = rocket == null ? null : etRoute(g, me, rocket, e.node());
        if (route != null) return e.ops() + 1 + RoutePrice.of(g, me, ctx, rocket, params).turns(route);
        // Change 107: the Rocket on a Site that refuels it, no way on the fuel aboard - its refuels first, one Operation each.
        if (rocket == null || !GameData.get().map.isSite(r.node) || !Operations.refuelsOn(g, g.players.get(me), r, r.node)) return Double.POSITIVE_INFINITY;
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        Object mk = List.of("etRefuels", me, RocketKit.stateKey(g, me), g.cyclePos, e.node());
        RocketKit.Refuelled rf;
        if (m != null && m.containsKey(mk)) rf = m.get(mk) instanceof RocketKit.Refuelled x ? x : null;
        else {
            rf = RocketKit.afterRefuels(g.current == me ? g : Sim.asCurrent(g, me), me, ctx, rocket, List.of(e.node()));
            if (m != null) m.put(mk, rf == null ? "none" : rf);
        }
        return rf == null ? Double.POSITIVE_INFINITY : e.ops() + rf.refuels() + 1 + RoutePrice.of(g, me, ctx, rocket, params).turns(rf.route());
    }

    /** The safest route of the Rocket to our Factory on {@code node} (the search for that one target), memoised per plan; null when none. */
    private RoutePlan etRoute(GameState g, int me, RocketKit.Ship rocket, String node) {
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        Object mk = List.of("etRoute", me, RocketKit.stateKey(g, me), g.cyclePos, node);
        if (m != null && m.containsKey(mk)) return (RoutePlan) m.get(mk);
        Routes rt = RocketKit.routesTo(ctx, rocket, rocket.node(), rocket.fuelSteps(), g.cyclePos, node);
        RoutePlan out = rt == null ? null : RoutePrice.of(g, me, ctx, rocket, params).best(rt, node);
        if (m != null) m.put(mk, out);
        return out;
    }

    /**
     * The way to the made kit: at its Factory, one ET production into the Rocket per card it flips; elsewhere the flight there (the user's rule of
     * 2026-11-06: the next Site is industrialized with no trip home for boosted cards).
     */
    private List<Boost> etAsks(GameState g, int me) {
        EtKit e = bestEt(g, me);
        if (e == null) return List.of();
        List<Boost> out = new ArrayList<>();
        Stack r = g.players.get(me).stacks.rocket;
        String at = GameData.get().map.name(e.node());
        if (r.node.equals(e.node())) {
            for (GoodRocketGoal.Owned o : e.flips())
                out.add(Asks.to(this, params, EtProduceLeaf.NAME, Map.of("site", e.node(), "card", o.card().id, "into", "rocket"), "ET-produce " + Cards.sideStats(o.card().id, "b").name + " into the Rocket for the factory kit"));
            return out;
        }
        if (StateOps.hasMoved(g, "rocket")) return out;
        RocketKit.Ship rocket = RocketKit.shipOf(g, me, "rocket", ctx);
        RoutePlan route = rocket == null ? null : etRoute(g, me, rocket, e.node());
        if (route != null) out.add(Asks.flight(this, params, "rocket", e.node(), null, FlightLeaf.Plan.of(route, CrewHomeGoal.tanks(g, me, rocket, route), null), "fly the Rocket to the Factory at " + at + " to make the factory kit"));
        return out;
    }

    /**
     * The research of a robonaut or refinery on top of its deck whose Black-Side a Factory of ours makes and works with no supports (change 208,
     * the user's ideal of 2026-11-10: the robonaut and the refinery made near each other on their Black-Sides, needing no supports, the Rocket
     * takes both and founds the next Factory), when holding it lowers this goal's distance - read on a copy with the card in the Hand, so the made
     * kit ({@link #etKits}, one Factory or two, FactoryNetworkGoal's chain) prices it. Only the top: a card under it is never planned as had.
     */
    private List<Boost> blackAsks(GameState g, int me) {
        List<Boost> out = new ArrayList<>();
        Player p = g.players.get(me);
        if (p.stacks.rocket == null || FreighterGoal.factories(g, me).isEmpty()) return out;
        String zone = GameData.get().map.zoneOf(StateOps.bankNode(p));
        double now = -1;
        for (String deck : List.of("robonaut", "refinery")) {
            List<String> d = g.decks.get(deck);
            if (d == null || d.isEmpty() || !SimHooks.visible(g, d.get(0)) || !AcquireCardLeaf.available(g, me, deck)) continue;
            String top = d.get(0);
            if (!makeable(g, me, top) || !aloneOnBlack(top, deck, zone)) continue;
            if (now < 0) now = withNetwork(g, me);
            GameState c = Sim.asCurrent(g, me);
            c.decks.get(deck).remove(0);
            c.players.get(me).hand.add(top);
            double held = withNetwork(c, me);
            if (held >= now - 1e-9) continue;
            String why = "research " + Cards.sideStats(top, "w").name + ": made at our Factory as " + Cards.sideStats(top, "b").name + ", no supports, for the factory kit";
            out.add(now - held >= params.goodRocket.significantDrop ? Asks.researchClearing(this, params, deck, why) : ask(AcquireCardLeaf.NAME, Map.of("deck", deck), Boost.Strength.HIGH, why));
        }
        return out;
    }

    /** This goal's distance plus the factory network's (the made kit's price is the network's: its Site, the trip, the ET productions). */
    private double withNetwork(GameState g, int me) {
        double d = distance(g, me);
        if (ctx != null) for (com.hf4all.game.bot.Goal goal : ctx.goals()) if (goal instanceof FactoryNetworkGoal fn && fn.active(g, me)) d += fn.distance(g, me);
        return d;
    }

    /* ---------------------------------------------------------------- the kit bettered at the Factory where the Rocket stands (change 160) */

    /**
     * The kit bettered by ET production where the Rocket stands (change 160, the user's ideal game of 2026-11-09: the first Factory upgrades
     * the kit): {@code flips}, Hand cards of the kit's decks, made there on their Black-Side into the Rocket, give {@code kit} - the rest from
     * the Hand or aboard, as the kit is boosted and flown anyway - and {@code gap}, the quality it gains ({@link #quality}).
     */
    public record EtUpgrade(String node, Kit kit, List<GoodRocketGoal.Owned> flips, double gap) {}

    /** The Hand cards tried together, as {@link GoodRocketGoal}'s Black-Side sets. */
    private static final int MAX_UPGRADE_CARDS = 6, MAX_UPGRADE_FLIPS = 3;

    /**
     * The best upgrade of the kit at the Factory of ours where the Rocket stands, or null: a set of the Hand's kit cards made there on their
     * Black-Side whose kit (every card of the set in it, a dry-run industrialization) has an ISRU no worse than today's and is better by
     * {@code quality} plus the Aquas of its boost, net of the extra Operations; a kit missing a card is bettered by one the set completes.
     * Memoised per plan.
     * <pre>
     *   gap = max(0, quality(today's kit) - quality(the made kit))      0 for a kit not complete today (its distance falls on its own)
     *   quality(kit) = vp(kitIsruValue x ISRU + kitMassValue x Mass - etAbilityBonus x Black-only abilities)
     *   chosen by gap + aquas(boost quote saved) - turns(flips) > 0       worth its Operations
     * </pre>
     * The distance counts the made kit's quality against the kit on its White-Sides ({@link #whiteKit}): the ET production gains the whole
     * upgrade. The upgrade still to make is no credit: as a target (min(today, bettered + turns(flips)), the rocket goals' form) the ET gained only
     * its Turn and leaving the Factory lost the rest (GoalPlanner.leavesFactory), so seed 131 P1 stood at Peking for years with the ET outbid
     * every Turn by a Hand boost or a research.
     * Seed 131, 2026-11-09: in 84 years no kit card was ever made on its Black-Side - the made kit ({@link #etKits}) needs every missing card of
     * the Factory's type, and nothing else asked for one; P1's V Factory at Peking could make the kit's Magma Electrolysis as Ionosphere Lasing (no
     * generator needed, Powersat on industrializing), P0's C Factory on Mars its Cascade Photovoltaic as Buckyball C60 (lighter).
     */
    EtUpgrade etUpgrade(GameState g, int me) {
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        if (r == null || r.node == null) return null;
        Site s = g.sites.get(r.node);
        if (s == null || !s.factory || s.claim == null || s.claim != me) return null;
        Kit now = kit(g, me, ctx);
        if (now.onMap()) return null;
        boolean bernal = bernalSupports(g, me, ctx);
        List<GoodRocketGoal.Owned> own = owned(g, me, bernal);
        List<GoodRocketGoal.Owned> makeable = new ArrayList<>();
        for (GoodRocketGoal.Owned o : own)
            if (o.handIdx() >= 0 && o.handIdx() < p.hand.size() && makeable.size() < MAX_UPGRADE_CARDS && Operations.etMatches(g, p, r.node, o.card().id)) makeable.add(o);
        if (makeable.isEmpty()) return null;
        List<String> sig = new ArrayList<>();
        for (CardInst c : r.cards) sig.add(c.id + ":" + c.side + ":" + c.orient);
        Object mk = List.of("etUpgrade", me, r.node, sig, List.copyOf(p.hand), FactoryNetworkGoal.claimsSignature(g), bernal, BernalKit.reserved(g, me));
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        if (m != null && m.containsKey(mk)) return m.get(mk) instanceof EtUpgrade e ? e : null;
        String zone = GameData.get().map.zoneOf(StateOps.bankNode(p));
        double qNow = now.complete() ? quality(now) : 0;
        int quoteNow = now.complete() ? quote(g, me, now, 0, ctx) : 0;
        EtUpgrade best = null;
        double top = 1e-9;
        for (int mask = 1; mask < 1 << makeable.size(); mask++) {
            if (Integer.bitCount(mask) > MAX_UPGRADE_FLIPS) continue;
            List<GoodRocketGoal.Owned> pool = new ArrayList<>(own), flips = new ArrayList<>();
            Set<Integer> uids = new HashSet<>();
            for (int i = 0; i < makeable.size(); i++) {
                if ((mask & 1 << i) == 0) continue;
                GoodRocketGoal.Owned o = makeable.get(i);
                flips.add(o);
                pool.remove(o);
                uids.add(860000 + i);
                pool.add(new GoodRocketGoal.Owned(CardInst.patent(o.card().id, "b", 860000 + i), -1, o.deck()));
            }
            Kit k = pair(g, me, pool, zone);
            if (k == null) continue;
            Set<Integer> used = new HashSet<>();
            for (GoodRocketGoal.Owned o : k.cards()) if (o.card().uid != null) used.add(o.card().uid);
            if (!used.containsAll(uids) || (now.complete() && k.isru() > now.isru()) || !industrializes(g, me, k)) continue;
            double gap = now.complete() ? Math.max(0, qNow - quality(k)) : 0;
            double gain = now.complete() ? gap + cur.aquas(quoteNow - quote(g, me, k, 0, ctx)) : cur.turns(1);
            double net = gain - cur.turns(flips.size());
            if (net > top) { top = net; best = new EtUpgrade(r.node, k, flips, gap); }
        }
        if (m != null) m.put(mk, best == null ? "none" : best);
        return best;
    }

    /** What the kit's cards made on their Black-Side gained in quality (0 or less): {@link #quality} against {@link #whiteKit}. */
    private double madeQuality(GameState g, int me, Kit kit) { return quality(kit) - quality(whiteKit(g, me, kit)); }

    /** The kit with every card on its White-Side (the reference of {@link #quality}: what an ET production bettered), its ISRU read on them. */
    private Kit whiteKit(GameState g, int me, Kit kit) {
        if (kit.cards().stream().noneMatch(o -> "b".equals(o.card().side))) return kit;
        List<GoodRocketGoal.Owned> cards = new ArrayList<>();
        List<CardInst> insts = new ArrayList<>();
        for (GoodRocketGoal.Owned o : kit.cards()) {
            CardInst c = "b".equals(o.card().side) ? CardInst.patent(o.card().id, "w", o.card().uid == null ? 0 : o.card().uid) : o.card();
            cards.add(new GoodRocketGoal.Owned(c, o.handIdx(), o.deck()));
            insts.add(c);
        }
        String zone = GameData.get().map.zoneOf(StateOps.bankNode(g.players.get(me)));
        return new Kit(cards, true, List.of(), false, Operations.isruOnStack(g, g.players.get(me), insts, zone, 0));
    }

    /** The kit's quality in VP-equivalents, lower is better ({@link #etUpgrade}): its ISRU, its Mass and its Black-only abilities. */
    private double quality(Kit kit) { return quality(kit, cur, params); }

    private static double quality(Kit kit, com.hf4all.game.bot.Currency cur, BotParams params) {
        int abilities = 0;
        for (GoodRocketGoal.Owned o : kit.cards()) if ("b".equals(o.card().side)) abilities += blackOnlyAbilities(o.card().id);
        return cur.vp(params.factoryNetwork.kitIsruValue * kit.isru() + params.factoryNetwork.kitMassValue * mass(kit) - params.factoryNetwork.etAbilityBonus * abilities);
    }

    /**
     * The site map's pull to the types of Factories we lack that make the kit's robonaut or refinery on its Black-Side (the user's rule of 2026-11-06):
     * per type, {@code bonus} for each such card (the best of its deck), doubled for a Black-Side that needs no supports. The kit's pair, else every
     * robonaut and refinery we own. A type with a Factory of ours pulls nothing more: the kit is made there; nor does a card already on its Black-Side
 * (RaygunClusterTest: the laser of the kit pulled the type V it no longer needs).
     */
    public static Map<String, Double> blackTypePull(GameState g, int me, GoalContext ctx, double bonus) {
        Map<String, Double> out = new java.util.HashMap<>();
        if (bonus <= 0) return out;
        Kit kit = kit(g, me, ctx);
        List<GoodRocketGoal.Owned> cards = kit.cards().isEmpty() ? owned(g, me, false) : kit.cards();
        String zone = GameData.get().map.zoneOf(StateOps.bankNode(g.players.get(me)));
        for (String deck : List.of("robonaut", "refinery")) {
            Map<String, Double> best = new java.util.HashMap<>();
            for (GoodRocketGoal.Owned o : cards) {
                if (!deck.equals(o.deck()) || GameData.get().cards.def(o.card().id).b == null || "b".equals(o.card().side)) continue; // already on its Black-Side: no Factory needed
                String spec = Cards.sideStats(o.card().id, "b").spec;
                if (spec == null || "ANY".equals(spec) || FactoryNetworkGoal.ownsFactory(g, me, spec) != null) continue;
                best.merge(spec, bonus * (aloneOnBlack(o.card().id, deck, zone) ? 2 : 1), Math::max);
            }
            best.forEach((t, v) -> out.merge(t, v, Double::sum));
        }
        return out;
    }

    /**
     * The special abilities of factory-kit cards (change 99, the user's rule of 2026-11-08): the Size Roll modifier, reroll, Powersat on
     * industrializing, scavenging, assay, arcology, mine revival, jellybots and the MagBeam push (its {@code pushIsru} is the same ability).
     */
    public static final Set<String> ET_ABILITIES = Set.of("sizeRoll", "reroll", "powersatOnIndustrialize", "scavenging", "assay", "arcology", "mineRevival", "jellybots", "pushThrust");

    /** The special abilities ({@link #ET_ABILITIES}) the card's Black-Side has and its White-Side lacks: what its ET production gains over a boost. */
    public static int blackOnlyAbilities(String cardId) {
        com.hf4all.game.data.CardDb.CardDef def = GameData.get().cards.def(cardId);
        if (def == null || def.b == null || def.b.ab == null) return 0;
        int n = 0;
        for (String k : ET_ABILITIES) if (def.b.ab.has(k) && (def.w == null || def.w.ab == null || !def.w.ab.has(k))) n++;
        return n;
    }

    /** Does a Factory of ours make this card on its Black-Side (ET production, change 100)? */
    public static boolean makeable(GameState g, int me, String cardId) {
        CardDb.CardDef def = GameData.get().cards.def(cardId);
        if (def == null || def.b == null) return false;
        Player p = g.players.get(me);
        for (String site : FreighterGoal.factories(g, me)) if (Operations.etMatches(g, p, site, cardId)) return true;
        return false;
    }

    /** Does the card's Black-Side work alone: a robonaut Operational, a refinery supported, with no other card in the stack? */
    static boolean aloneOnBlack(String cardId, String deck, String zone) { return alone(cardId, "b", deck, zone); }

    /** Does the card's {@code side} work alone (as {@link #aloneOnBlack}, on either side; change 314, {@link CardSideValue})? */
    static boolean alone(String cardId, String side, String deck, String zone) {
        Cards.Analysis an = Cards.analyze(List.of(afterFirstUse(CardInst.patent(cardId, side, 850000))), zone);
        return "robonaut".equals(deck) ? Cards.operational(an, 0) : an.supported[0];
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
    /**
     * Change 126: the Hand cards of a complete kit not on the map whose boost this goal asks now - a ship flies it from the Bank, the purse
     * pays its quote, no Home Bernal first (the Hand hygiene leaves them to that boost).
     */
    public static Set<String> boostAskedCards(GameState g, int me, GoalContext ctx) {
        Set<String> out = new HashSet<>();
        Kit kit = kit(g, me, ctx);
        if (kit == null || kit.onMap() || !kit.complete() || FactoryNetworkGoal.homeFirst(g, me, ctx)) return out;
        if (g.players.get(me).aquas < quote(g, me, kit, 0, ctx) || !FactoryNetworkGoal.kitFlies(g, me, kit, ctx)) return out;
        List<String> hand = g.players.get(me).hand;
        for (GoodRocketGoal.Owned o : kit.cards()) if (o.handIdx() >= 0 && o.handIdx() < hand.size()) out.add(hand.get(o.handIdx()));
        return out;
    }

    /**
     * Change 282 (exp-06, EXP-06): the Hand cards of a complete kit not on the map (stage 2: only its boost is left) without which the
     * owned cards make no complete kit - a sale of one breaks the kit the purse is saving for. A card the rest replaces at once is free
     * (seed 5969 g68 P1 Y38: the Penning Trap sold, the kit took the Rubbia Thin Film Fission Hohlraum and the AMTEC already owned and
     * went up the next year for 4). Memoised per Hand and stacks.
     */
    public static Set<String> kitHeld(GameState g, int me, GoalContext ctx) {
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        List<String> hand = g.players.get(me).hand;
        Object mk = List.of("kitHeld", me, List.copyOf(hand), RocketKit.stateKey(g, me));
        if (m != null && m.get(mk) instanceof Set<?> v) { @SuppressWarnings("unchecked") Set<String> sv = (Set<String>) v; return sv; }
        Set<String> out = new HashSet<>();
        Kit kit = kit(g, me, ctx);
        if (kit != null && kit.complete() && !kit.onMap())
            for (GoodRocketGoal.Owned o : kit.cards()) {
                if (o.handIdx() < 0 || o.handIdx() >= hand.size()) continue;
                GameState c = Sim.copy(g);
                c.players.get(me).hand.remove(o.handIdx());
                if (!kit(c, me, ctx).complete()) out.add(hand.get(o.handIdx()));
            }
        if (m != null) m.put(mk, out);
        return out;
    }

    /** Change 318: the uids of the planned kit's cards on the map (ShipSwapLeaf carries them along). */
    public static Set<Integer> kitUidsOnMap(GameState g, int me, GoalContext ctx) {
        Set<Integer> out = new HashSet<>();
        Kit k = kit(g, me, ctx);
        if (k != null) for (GoodRocketGoal.Owned o : k.cards()) if (o.handIdx() < 0 && o.card().uid != null) out.add(o.card().uid);
        return out;
    }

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
        Set<Integer> engine = engineSupports(g, me);
        // GT-03: the working GW/TW's generators and reactors are no kit cards (the kit's own support is researched instead)
        Set<Integer> gwKept = params(ctx).factoryNetwork.kitKeepsGw ? gwKept(g, me) : Set.of();
        if (!gwKept.isEmpty()) {
            List<GoodRocketGoal.Owned> rest = new ArrayList<>();
            for (GoodRocketGoal.Owned o : own) if (o.handIdx() >= 0 || o.card().uid == null || !gwKept.contains(o.card().uid)) rest.add(o);
            own = rest;
        }
        Object mk = List.of("factoryKit", me, sig, tops, new java.util.TreeSet<>(engine), new java.util.TreeSet<>(gwKept));
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        if (m != null && m.containsKey(mk)) return (Kit) m.get(mk);
        boolean was = SUBSETS.get(), other = OTHER_TOP.get();
        SUBSETS.set(params(ctx).opening.kitSubset);
        OTHER_TOP.set(params(ctx).opening.kitOtherTop && FactoryNetworkGoal.factories(g, me) == 0);
        Kit k;
        try {
            k = planKit(g, me, own, engine, ctx);
        } finally {
            SUBSETS.set(was);
            OTHER_TOP.set(other);
        }
        if (m != null) m.put(mk, k);
        return k;
    }

    /**
     * The Rocket's engine (uids of generators and reactors): what the support chains of the supported thrusters take (J1c, the automatic
     * providers, in the Bank's zone) - in the Rocket's stack where it flies, and among the rocket cards on the map at the Bank (the ship to be
     * assembled, still in a Bernal's stack: seed 28137 g62 P0 Y19-Y27, the Pulsed Inductive's In-core Thermionic and Pebble Bed Fission lay in
     * the Home Bernal's stack, the kit boosted at Y23 took the Pebble Bed, the Factory on Eichsfeldia at Y27 both, the Rocket stood stuck
     * Y29-Y42). A radiator is not one - industrialization keeps it (I7). Read on the cards, not on the rocket goals: those count the kit out of
     * their ships ({@link GoodRocketGoal#withoutFactoryKit}), a cycle.
     */
    static Set<Integer> engineSupports(GameState g, int me) {
        Set<Integer> out = new HashSet<>();
        for (EngineChain c : engineChains(g, me)) out.addAll(c.supports());
        return out;
    }

    /**
     * A supported thruster of the Rocket's engine ({@link #engineSupports}): the cards it is analysed with (the Rocket's stack, or the rocket
     * cards at the Bank), the thruster's uid, the uids of its whole chain, the generators and reactors of it, and whether it flies in the Rocket.
     */
    record EngineChain(List<CardInst> cards, int thruster, Set<Integer> chain, Set<Integer> supports, boolean rocket) {}

    /** {@link #engineSupports}'s thrusters, each with its chain. */
    static List<EngineChain> engineChains(GameState g, int me) {
        Player p = g.players.get(me);
        List<EngineChain> out = new ArrayList<>();
        String bank = StateOps.bankNode(p);
        String zone = GameData.get().map.zoneOf(bank);
        CardDb db = GameData.get().cards;
        List<CardInst> atBank = new ArrayList<>();
        boolean rocketHere = false;
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null || s.cards.isEmpty()) continue;
            boolean here = bank.equals(StateOps.stackNode(p, k));
            if ("rocket".equals(k) && !here) { chains(s.cards, zone, true, out); continue; }
            if (!here) continue;
            rocketHere |= "rocket".equals(k);
            for (CardInst c : s.cards)
                if (c.crew == null && !BernalStack.isBernalCard(c) && !Contracts.isContractCard(c) && ROCKET_DECKS.contains(db.deckOf(c.id))) atBank.add(c);
        }
        chains(atBank, zone, rocketHere, out);
        return out;
    }

    private static final Set<String> ROCKET_DECKS = Set.of("thruster", "gw", "generator", "reactor", "radiator");

    /** Adds the supported thrusters of {@code cards} with the generators and reactors (uids) their chains take. */
    private static void chains(List<CardInst> cards, String zone, boolean rocket, List<EngineChain> out) {
        if (cards.isEmpty()) return;
        Cards.Analysis an = Cards.analyze(afterFirstUse(cards), zone);
        for (int i = 0; i < an.st.size(); i++) {
            String d = an.st.get(i).deck;
            if (!an.supported[i] || cards.get(i).crew != null || cards.get(i).uid == null || !("thruster".equals(d) || "gw".equals(d))) continue;
            Set<Integer> chain = new HashSet<>(), sups = new HashSet<>();
            chain.add(cards.get(i).uid);
            for (int j : Cards.chain(an, i, null)) {
                if (j == i || cards.get(j).uid == null) continue;
                chain.add(cards.get(j).uid);
                String dj = an.st.get(j).deck;
                if ("generator".equals(dj) || "reactor".equals(dj)) sups.add(cards.get(j).uid);
            }
            if (!sups.isEmpty()) out.add(new EngineChain(List.copyOf(cards), cards.get(i).uid, chain, sups, rocket));
        }
    }

    /** Does the kit take one of these cards (uids)? */
    private static boolean takes(Kit kit, Set<Integer> uids) {
        for (GoodRocketGoal.Owned o : kit.cards()) if (o.handIdx() < 0 && o.card().uid != null && uids.contains(o.card().uid)) return true;
        return false;
    }

    private static BotParams defaultParams;

    private static BotParams params(GoalContext ctx) {
        if (ctx != null) return ctx.params();
        if (defaultParams == null) defaultParams = BotParams.defaults();
        return defaultParams;
    }

    /**
     * Change 261 (HUB-06, the user's rule of 2026-11-11: a Rocket that flies off to found a Factory carries a kit with supports of its own):
     * the kit the owned cards make ({@link #planKitFrom}), but when its pair takes a generator or reactor of the Rocket's engine
     * ({@link #engineSupports}) - industrializing decommissions it (I7) and the Rocket stands at the Site with a dead thruster - the kit from the
     * other cards, its missing support researched from a visible deck top, is planned instead when it costs less: each kit priced as its research
     * (a card per missing deck, a Turn for a cycle), its boost (the quote, {@link #CARD_COST} per card not in the Hand yet) and its quality
     * ({@link #quality}); the shared kit plus the engine it takes ({@link #engineLoss}, change 263: a refit made at the new Factory, or the
     * Rocket written off and a new ship built, whichever is cheaper). Expansion's g-Himalia report (Y54): the kit flew without the Crew, the industrialization took the Rocket's
     * Rubbia Thin Film Fission Hohlraum, the Rocket stood there with no engine. A kit already on the map (aboard, in LEO) changes only to one on the
     * map: the support boosted with it, not one of the Rocket's (the trim of a pair may keep either); else its supports are IndustrializeLeaf's (change 262). No separate kit in sight, or its deck not researchable: the shared kit, as before.
     */
    private static Kit planKit(GameState g, int me, List<GoodRocketGoal.Owned> own, Set<Integer> engine, GoalContext ctx) {
        Kit shared = planKitFrom(g, me, own);
        if (engine.isEmpty() || !takes(shared, engine)) return shared;
        List<GoodRocketGoal.Owned> rest = new ArrayList<>();
        for (GoodRocketGoal.Owned o : own) if (o.handIdx() >= 0 || o.card().uid == null || !engine.contains(o.card().uid)) rest.add(o);
        Kit apart = planKitFrom(g, me, rest);
        if (apart.cards().isEmpty() || (shared.onMap() && !apart.onMap())) return shared; // a kit on the map changes only to one on the map (its own support boosted with it)
        for (String d : apart.missing()) if (!AcquireCardLeaf.available(g, me, d)) return shared;
        BotParams params = params(ctx);
        com.hf4all.game.bot.Currency cur = ctx != null && ctx.currency() != null ? ctx.currency() : new com.hf4all.game.bot.Currency(params);
        double engineLoss = engineLoss(g, me, shared, cur, params, ctx).price();
        // Change 312 (gw-tw-15, HUB-16; the user's rule: a working TW is worth at least 10 VP): a shared kit that takes a support of a working GW/TW
        // costs at least what PromotionsGoal prices the TW's supports (TW_SUPPORT_SHARE of promotions.twValue). Seed 75837 (loop g98) P0 Y73: the
        // kit [Flywheel Tractor, Impact Mold Sinter, Superconducting Adductor] took the TW Solem Medusa Tugged Orion's only generator at Enceladus.
        if (takes(shared, gwChain(g, me))) engineLoss = Math.max(engineLoss, cur.vp(params.promotions.twValue * PromotionsGoal.TW_SUPPORT_SHARE));
        return kitCost(g, me, apart, cur, params, ctx) < kitCost(g, me, shared, cur, params, ctx) + engineLoss ? apart : shared;
    }

    /** Change 312: the generators and reactors (uids) the support chain of our working GW/TW takes in its stack. */
    static Set<Integer> gwChain(GameState g, int me) {
        Set<Integer> out = new HashSet<>();
        Player p = g.players.get(me);
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null) continue;
            Cards.Analysis an = Cards.analyze(s.cards, GameData.get().map.zoneOf(s.node));
            for (int i = 0; i < an.st.size() && i < s.cards.size(); i++) {
                if (!"gw".equals(an.st.get(i).deck) || !an.supported[i] || s.cards.get(i).crew != null) continue;
                for (int j : Cards.chain(an, i, null)) {
                    String dj = an.st.get(j).deck;
                    if (j != i && ("generator".equals(dj) || "reactor".equals(dj)) && s.cards.get(j).uid != null) out.add(s.cards.get(j).uid);
                }
            }
        }
        return out;
    }

    /**
     * GT-03: the generators and reactors (uids) our GW/TW's stack cannot lose without the GW being further from Operational
     * ({@link GwRocketGoal#lack}) - its own chain ({@link #gwChain}) and what its radiators run on. r3-s73047 P1 Y54-Y69: the
     * Amat-catalyzed Fission-fusion works on the Penning Trap and 2 Therms of the Magnetocaloric Refrigerator, a radiator that needs an
     * electric generator; the kit took that generator (Cascade Photovoltaic, no card of the GW's own chain) and FW-21 refused its plan six times.
     */
    public static Set<Integer> gwKept(GameState g, int me) {
        Set<Integer> out = new HashSet<>(gwChain(g, me));
        Player p = g.players.get(me);
        CardDb db = GameData.get().cards;
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null || s.cards.stream().noneMatch(com.hf4all.game.engine.Isotope::isGw)) continue;
            String zone = GameData.get().map.zoneOf(s.node);
            int base = GwRocketGoal.lack(s.cards, zone);
            if (base == Integer.MAX_VALUE) continue;
            for (CardInst c : s.cards) {
                if (c.crew != null || c.uid == null) continue;
                String d = db.deckOf(c.id);
                if (!"generator".equals(d) && !"reactor".equals(d)) continue;
                List<CardInst> rest = new ArrayList<>(s.cards);
                rest.remove(c);
                if (GwRocketGoal.lack(rest, zone) > base) out.add(c.uid);
            }
        }
        return out;
    }

    /** What the shared kit's taking the Rocket's engine costs ({@link #engineLoss}): the option, its price, the Hand card a refit makes. */
    record EngineLoss(String option, double price, String refitCard, String refitAt) {}

    /**
     * Change 263 (HUB-07, the user's rule of 2026-11-11: the kit gets supports of its own, or there is a plan to give the Rocket new ones after
     * the Factory, or the Rocket is cheap to write off and rebuild at LEO - the bot weighs the three and picks): the price of a shared kit that
     * takes the Rocket's engine, for {@link #planKit} to weigh against the kit of its own (option 1) - the cheaper of
     * <ul>
     * <li>option 2, the refit ({@link #refit}): a Hand generator or reactor whose Black-Side the new Factory makes into the Rocket and that works
     * a thruster again - priced as the Turn the ET production holds the Rocket at the Site and the card spent; only at a Claim of ours (the
     * network flies to our Claims first), the one concrete target before the flight. GoodRocketGoal's Black-Side asks make it when the
     * Factory stands; the kit holds the card till then (change 264);</li>
     * <li>option 3, the rebuild ({@link RocketCatalog#rebuildPrice}): the Rocket's engine chains written off (the whole Rocket when the chain is
     * in it), the cheapest ship of the cards the kit does not take, at its real research, Black-Side making and boost, over its chance.</li>
     * </ul>
     * Neither in sight: change 261's flat price, per support taken a card to research and {@link #CARD_COST} to boost, and a Turn to refit.
     */
    static EngineLoss engineLoss(GameState g, int me, Kit shared, com.hf4all.game.bot.Currency cur, BotParams params, GoalContext ctx) {
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        Object mk = List.of("engineLoss", me, shared);
        if (m != null && m.containsKey(mk)) return (EngineLoss) m.get(mk);
        EngineLoss out = engineLoss(g, me, shared, cur, params);
        if (m != null) m.put(mk, out);
        return out;
    }

    static EngineLoss engineLoss(GameState g, int me, Kit shared, com.hf4all.game.bot.Currency cur, BotParams params) {
        List<EngineChain> hit = new ArrayList<>();
        Set<Integer> taken = new HashSet<>();
        for (GoodRocketGoal.Owned o : shared.cards()) if (o.handIdx() < 0 && o.card().uid != null) taken.add(o.card().uid);
        int n = 0;
        for (EngineChain c : engineChains(g, me)) {
            Set<Integer> t = new HashSet<>(c.supports());
            t.retainAll(taken);
            if (!t.isEmpty()) { hit.add(c); n = Math.max(n, t.size()); }
        }
        EngineLoss flat = new EngineLoss("flat", n * cur.card(1, params.research.assumedCost + CARD_COST) + cur.turns(1), null, null);
        if (hit.isEmpty()) return new EngineLoss("none", 0, null, null);
        EngineLoss best = null;
        String[] r = refit(g, me, shared, hit, taken);
        if (r != null) best = new EngineLoss("refit", cur.turns(1) + cur.card(1, params.research.assumedCost), r[0], r[1]);
        double rebuild = rebuild(g, me, shared, hit, params, cur);
        if (rebuild < Double.POSITIVE_INFINITY && (best == null || rebuild < best.price())) best = new EngineLoss("rebuild", rebuild, null, null);
        return best == null ? flat : best;
    }

    /**
     * Option 2 of {@link #engineLoss}: {Hand card, Site} - a generator or reactor in the Hand (not the kit's) that a Factory on a Claim of ours
     * would make (I8a) and whose Black-Side, put into the cards left after the kit's are decommissioned, makes a hit thruster supported in the
     * Site's zone and the ship fly from the Site ({@link #refitCard}); null when none.
     */
    static String[] refit(GameState g, int me, Kit shared, List<EngineChain> hit, Set<Integer> taken) {
        Set<Integer> kitHand = new HashSet<>();
        for (GoodRocketGoal.Owned o : shared.cards()) if (o.handIdx() >= 0) kitHand.add(o.handIdx());
        for (var n : GameData.get().map.sites()) {
            Site st = g.sites.get(n.id);
            if (st == null || st.claim == null || st.claim != me || st.factory) continue;
            for (EngineChain c : hit) {
                List<CardInst> left = new ArrayList<>();
                for (CardInst x : c.cards()) if (x.uid == null || !taken.contains(x.uid)) left.add(x);
                String id = refitCard(g, me, left, c.thruster(), n.id, kitHand);
                if (id != null) return new String[] {id, n.id};
            }
        }
        return null;
    }

    /**
     * The Hand generator or reactor (not at {@code skip}) a Factory on {@code site} makes (I8a) whose Black-Side, put into {@code cards} (the
     * Crew left out), makes the thruster {@code thruster} (uid) supported in the Site's zone and the ship fly from there ({@link #flies}); null when none.
     */
    private static String refitCard(GameState g, int me, List<CardInst> cards, int thruster, String site, Set<Integer> skip) {
        Player p = g.players.get(me);
        CardDb db = GameData.get().cards;
        String zone = GameData.get().map.zoneOf(site);
        for (int i = 0; i < p.hand.size(); i++) {
            String id = p.hand.get(i);
            String deck = db.deckOf(id);
            if (skip.contains(i) || !("generator".equals(deck) || "reactor".equals(deck)) || !Operations.etMatches(g, p, site, id)) continue;
            List<CardInst> with = new ArrayList<>();
            for (CardInst x : cards) if (x.crew == null) with.add(x);
            with.add(CardInst.patent(id, "b", 720000 + i));
            Cards.Analysis an = Cards.analyze(afterFirstUse(with), zone);
            boolean supported = false;
            for (int k = 0; k < with.size(); k++) if (with.get(k).uid != null && with.get(k).uid == thruster && an.supported[k]) supported = true;
            if (supported && flies(g, me, with, site)) return id;
        }
        return null;
    }

    /**
     * Do these cards (no Crew) fly from {@code node}: an engine of net thrust 1 or more there - a supported thruster on a solar generator may
     * have none in the belt (seed 28137 g62 P0 Y34, SS-02: the Dual-Stage 4-Grid remade on Eichsfeldia with a Rankine Solar Dynamic, net 0).
     */
    private static boolean flies(GameState g, int me, List<CardInst> cards, String node) {
        for (RocketKit.EngineInfo e : RocketKit.enginesOfExactly(g, me, cards, node)) if (e.net() >= 1) return true;
        return false;
    }

    /**
     * Change 264 (HUB-07, option 2 held to its end): the Hand card a refit makes into the Rocket - held (never sold, {@link com.hf4all.game.bot.Goal#reservedCards})
     * while the planned kit shares the Rocket's engine and a Claim of ours makes the refit ({@link #refit}), and after the industrialization
     * while the Rocket stands on our Factory with no thruster working and the card would work one again there: GoodRocketGoal's Black-Side asks
     * make it into the Rocket where it stands. Held even when a rebuild prices lower: one card kept is the cheaper error.
     */
    public static Set<String> refitHeld(GameState g, int me, GoalContext ctx) {
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        if (m == null) return refitHeldNow(g, me, ctx);
        List<String> ours = new ArrayList<>(); // our Claims and Factories: what the refit is made at
        for (Map.Entry<String, Site> e : g.sites.entrySet()) if (e.getValue().claim != null && e.getValue().claim == me) ours.add(e.getKey() + (e.getValue().factory ? "f" : "c"));
        Object mk = List.of("refitHeld", RocketKit.stateKey(g, me), List.copyOf(g.players.get(me).hand), ours);
        if (m.get(mk) instanceof Set<?> v) { @SuppressWarnings("unchecked") Set<String> sv = (Set<String>) v; return sv; }
        Set<String> out = refitHeldNow(g, me, ctx);
        m.put(mk, out);
        return out;
    }

    private static Set<String> refitHeldNow(GameState g, int me, GoalContext ctx) {
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        if (r != null && !r.cards.isEmpty() && !r.node.equals(StateOps.bankNode(p))) { // the Rocket dead on our Factory
            Site st = g.sites.get(r.node);
            if (st != null && st.factory && st.claim != null && st.claim == me) {
                List<CardInst> ship = new ArrayList<>();
                for (CardInst x : r.cards) if (x.crew == null) ship.add(x);
                Cards.Analysis an = Cards.analyze(afterFirstUse(ship), GameData.get().map.zoneOf(r.node));
                Integer thruster = null;
                for (int i = 0; i < an.st.size() && thruster == null; i++) {
                    String d = an.st.get(i).deck;
                    if (("thruster".equals(d) || "gw".equals(d)) && ship.get(i).uid != null) thruster = ship.get(i).uid;
                }
                if (thruster != null && !flies(g, me, ship, r.node)) {
                    String id = refitCard(g, me, ship, thruster, r.node, Set.of());
                    if (id != null) return Set.of(id);
                }
            }
        }
        Kit kit = kit(g, me, ctx);
        if (kit == null || kit.cards().isEmpty()) return Set.of();
        Set<Integer> taken = new HashSet<>();
        for (GoodRocketGoal.Owned o : kit.cards()) if (o.handIdx() < 0 && o.card().uid != null) taken.add(o.card().uid);
        List<EngineChain> hit = new ArrayList<>();
        for (EngineChain c : engineChains(g, me)) if (c.supports().stream().anyMatch(taken::contains)) hit.add(c);
        if (hit.isEmpty()) return Set.of();
        String[] refit = refit(g, me, kit, hit, taken);
        return refit == null ? Set.of() : Set.of(refit[0]);
    }

    /**
     * Option 3 of {@link #engineLoss}: a new ship at the Bank ({@link RocketCatalog#rebuildPrice}) of the owned rocket cards less the kit's and
     * the hit chains' (all of the Rocket's when a chain is in it: the Rocket is written off at the Site).
     */
    private static double rebuild(GameState g, int me, Kit shared, List<EngineChain> hit, BotParams params, com.hf4all.game.bot.Currency cur) {
        Set<Integer> gone = new HashSet<>(), hand = new HashSet<>();
        for (GoodRocketGoal.Owned o : shared.cards()) {
            if (o.handIdx() >= 0) hand.add(o.handIdx());
            else if (o.card().uid != null) gone.add(o.card().uid);
        }
        Stack rocket = g.players.get(me).stacks.rocket;
        for (EngineChain c : hit) {
            gone.addAll(c.chain());
            if (c.rocket() && rocket != null) for (CardInst x : rocket.cards) if (x.uid != null) gone.add(x.uid);
        }
        List<GoodRocketGoal.Owned> left = new ArrayList<>();
        for (GoodRocketGoal.Owned o : GoodRocketGoal.owned(g, me)) {
            if (o.handIdx() >= 0 ? hand.contains(o.handIdx()) : o.card().uid != null && gone.contains(o.card().uid)) continue;
            left.add(o);
        }
        return RocketCatalog.rebuildPrice(left, g, me, params, cur);
    }

    /** {@link #planKit}'s price of a kit: its research, its boost and its quality, in VP-equivalents. */
    private static double kitCost(GameState g, int me, Kit kit, com.hf4all.game.bot.Currency cur, BotParams params, GoalContext ctx) {
        int hand = g.players.get(me).hand.size(), later = 0;
        for (GoodRocketGoal.Owned o : kit.cards()) if (o.handIdx() >= hand) later++;
        return kit.missing().size() * cur.card(1, params.research.assumedCost) + (kit.cycle() ? cur.turns(1) : 0)
                + cur.aquas(quote(g, me, kit, CARD_COST * later, ctx)) + quality(kit, cur, params);
    }

    /** OT-12: set while the planned kit is read with {@code opening.kitOtherTop} on ({@link #kit}). */
    private static final ThreadLocal<Boolean> OTHER_TOP = ThreadLocal.withInitial(() -> false);

    /** The researches a planned kit still takes (a cycle one more); no kit in sight: beyond any. */
    private static int researches(Kit k) { return k.missing().size() + (k.cycle() ? 1 : 0) + (k.cards().isEmpty() ? 100 : 0); }

    private static Kit planKitFrom(GameState g, int me, List<GoodRocketGoal.Owned> own) {
        String zone = GameData.get().map.zoneOf(StateOps.bankNode(g.players.get(me)));
        Kit best = pair(g, me, own, zone);
        if (best != null) return best;
        Kit plan = fromTops(g, me, new ArrayList<>(own), new ArrayList<>(), zone);
        if (!OTHER_TOP.get()) return plan;
        // OT-12 (opening-tempo, opening.kitOtherTop): the kit of the owned robonaut (refinery) was the only one planned - its missing supports
        // read from the deck tops, a useless top cycled - while the robonaut (refinery) on top of its own deck made a kit with fewer researches.
        // k1-s32352 P0 Y19-Y38: Free Electron Laser, "missing [generator, reactor] (cycle a useless top)" for twenty years, the reactor and
        // generator decks cycled seven times with 20-48 Aquas in the Bank; the game j1 of the same seed researched Tungsten Resistojet "to
        // sell" in Y20, its kit read "missing [refinery]" at once and the first Factory stood in Y25. P1 of that replay: Nuclear Drill,
        // "missing [refinery, reactor] (cycle a useless top)" Y15-Y45. The other deck's top is planned when its kit takes fewer researches.
        int cost = researches(plan);
        int k = 0;
        for (String d : List.of("robonaut", "refinery")) {
            k++;
            if (cost < 2) break;
            if (own.stream().noneMatch(o -> d.equals(o.deck()))) continue; // none owned: the plan above took that top
            List<String> deck = g.decks.get(d);
            if (deck == null || deck.isEmpty() || !SimHooks.visible(g, deck.get(0))) continue;
            String top = deck.get(0);
            if (own.stream().anyMatch(o -> o.card().id.equals(top))) continue;
            List<GoodRocketGoal.Owned> h = new ArrayList<>();
            h.add(new GoodRocketGoal.Owned(CardInst.patent(top, "w", 720000 + k), 1100 + k, d)); // first: missingDeck reads the first card of a deck
            h.addAll(own);
            Kit kit = pair(g, me, h, zone);
            Kit alt = kit != null ? new Kit(kit.cards(), false, List.of(d), false, kit.isru()) : fromTops(g, me, h, new ArrayList<>(List.of(d)), zone);
            if (alt.cards().stream().noneMatch(o -> o.card().id.equals(top))) continue; // a kit without that top: the plan above
            if (researches(alt) < cost) { plan = alt; cost = researches(alt); }
        }
        return plan;
    }

    /** The kit of the cards {@code h} with the visible deck tops its missing decks take, one after another ({@code missing}: the tops taken already). */
    private static Kit fromTops(GameState g, int me, List<GoodRocketGoal.Owned> h, List<String> missing, String zone) {
        boolean cycle = false;
        for (int k = 0; k < 4; k++) {
            String d = missingDeck(h, zone);
            if (!missing.isEmpty() && missing.get(missing.size() - 1).equals(d)) { // the top taken was not enough
                Integer therms = Cards.stats(afterFirstUse(h.get(h.size() - 1).card())).therms;
                if ("radiator".equals(d) && therms != null && therms > 0) missing.add(d); // its Therms count: one more radiator, not a useless top
                else cycle = true; // change 225: the last missing deck's top is useless, whichever deck that is (the ask cycles only a lone missing deck)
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

    /** The best Operational robonaut + refinery pair (lowest ISRU as the engine reads it, then the lightest, then fewest cards), with the supports it needs; null when none. */
    private static Kit pair(GameState g, int me, List<GoodRocketGoal.Owned> own, String zone) {
        List<Kit> all = pairs(g, me, own, zone);
        return all.isEmpty() ? null : all.get(0);
    }

    /** Every Operational robonaut + refinery pair with the supports it needs, best first ({@link #pair}'s order). */
    /** OT-08: set while the planned kit is read with {@code opening.kitSubset} on ({@link #kit}). */
    private static final ThreadLocal<Boolean> SUBSETS = ThreadLocal.withInitial(() -> false);

    /**
     * OT-08 (opening-tempo, {@code opening.kitSubset}): the pair with the largest part of the owned supports it works with, when it does not
     * work with all of them - the kit's boost takes only the kit's cards, so a support that is itself unsupported (a generator short of a
     * radiator) is left in the Hand. Without it one such card unmade a whole kit: the a1 probe of seed 60918 P1, Y21-Y29, "missing
     * [refinery]" with Foamglass Sintering on the deck - with it the kit [Flywheel Tractor, Foamglass Sintering, Photon Tether Rectenna] is
     * complete, with its bonus generator Catalyzed Fission Scintillator beside it the kit read "missing [radiator]", so the research of the
     * kit's last card cost the next Factory three Turns (eta:next-factory -0.254 against a Fundraise's -0.085) and was not made until an
     * Inspiration moved the decks (Y30). Null when no part of at most three supports left out works.
     */
    private static List<GoodRocketGoal.Owned> workingSubset(GoodRocketGoal.Owned r, GoodRocketGoal.Owned f, List<GoodRocketGoal.Owned> sups, String zone) {
        int n = sups.size();
        if (n == 0 || n > 10) return null;
        for (int out = 1; out <= Math.min(3, n); out++)
            for (int mask = 0; mask < (1 << n); mask++) {
                if (Integer.bitCount(mask) != out) continue;
                List<GoodRocketGoal.Owned> kit = new ArrayList<>(List.of(r, f));
                for (int i = 0; i < n; i++) if ((mask & (1 << i)) == 0) kit.add(sups.get(i));
                if (works(kit, zone)) return kit;
            }
        return null;
    }

    private static List<Kit> pairs(GameState g, int me, List<GoodRocketGoal.Owned> own, String zone) {
        List<GoodRocketGoal.Owned> robos = own.stream().filter(o -> "robonaut".equals(o.deck())).toList();
        List<GoodRocketGoal.Owned> refs = own.stream().filter(o -> "refinery".equals(o.deck())).toList();
        List<GoodRocketGoal.Owned> sups = own.stream().filter(o -> SUPPORTS.contains(o.deck())).toList();
        List<Kit> out = new ArrayList<>();
        for (GoodRocketGoal.Owned r : robos) for (GoodRocketGoal.Owned f : refs) {
            List<GoodRocketGoal.Owned> kit = new ArrayList<>(List.of(r, f));
            kit.addAll(sups);
            if (!works(kit, zone)) {
                kit = SUBSETS.get() ? workingSubset(r, f, sups, zone) : null; // OT-08
                if (kit == null) continue;
            }
            for (GoodRocketGoal.Owned s : trimOrder(g, me, sups)) {
                List<GoodRocketGoal.Owned> less = new ArrayList<>(kit);
                less.remove(s);
                if (works(less, zone)) kit = less;
            }
            List<CardInst> cards = new ArrayList<>();
            for (GoodRocketGoal.Owned o : kit) cards.add(o.card());
            int isru = Operations.isruOnStack(g, g.players.get(me), cards, zone, 0);
            out.add(new Kit(kit, true, List.of(), false, isru));
        }
        out.sort(Comparator.comparingInt(Kit::isru).thenComparingInt(FactoryKitGoal::mass).thenComparingInt(k -> k.cards().size()));
        return out;
    }

    private static int mass(Kit k) {
        int m = 0;
        for (GoodRocketGoal.Owned o : k.cards()) m += Cards.massOf(o.card());
        return m;
    }

    /** Would robonaut {@code cardId} make a better kit than today's: a lower ISRU, or as low and lighter? */
    static boolean betterRobonaut(GameState g, int me, String cardId, GoalContext ctx) {
        Kit now = kit(g, me, ctx);
        if (!now.complete()) return false;
        List<GoodRocketGoal.Owned> own = new ArrayList<>(owned(g, me, bernalSupports(g, me, ctx)));
        own.add(new GoodRocketGoal.Owned(CardInst.patent(cardId, makeable(g, me, cardId) ? "b" : "w", 715000), 1100, "robonaut")); // change 100: made on its Black-Side at a Factory of ours
        Kit with = pair(g, me, own, GameData.get().map.zoneOf(StateOps.bankNode(g.players.get(me))));
        return with != null && (with.isru() < now.isru() || (with.isru() == now.isru() && mass(with) < mass(now)));
    }

    /**
     * The order a pair's spare supports are dropped in: those lying in LEO with the Bank elsewhere first, as they load nowhere without a
     * recall or a fetch. Seed 7 P0 Y44-Y72 of 2026-11-05: two like reactors in LEO; the one recalled went to the Hand, the first to be
     * dropped, the kit took the other one in LEO, so the recall left a card lying and scored below nothing, for 29 years.
     */
    private static List<GoodRocketGoal.Owned> trimOrder(GameState g, int me, List<GoodRocketGoal.Owned> sups) {
        Player p = g.players.get(me);
        Stack leo = p.stacks.leo;
        if (leo == null || leo.cards.isEmpty() || GameData.get().map.leo.equals(StateOps.bankNode(p))) return sups;
        List<GoodRocketGoal.Owned> lying = new ArrayList<>();
        List<GoodRocketGoal.Owned> rest = new ArrayList<>();
        for (GoodRocketGoal.Owned s : sups) {
            boolean there = s.handIdx() < 0 && leo.cards.stream().anyMatch(c -> c.uid != null && c.uid.equals(s.card().uid));
            (there ? lying : rest).add(s);
        }
        lying.addAll(rest);
        return lying;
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

    /**
     * The card as it is after its first use: a heavy heatsink fountain radiator on its light side (a copy), any other card itself. The bot always
     * counts a fountain this way, 1 Therm (the user's rule, 2026-11-06): its 5 Therms last one burn, and a kit or a Bernal built on them dies after it.
     */
    public static CardInst afterFirstUse(CardInst c) {
        if (c.crew != null || c.isLight() || !Cards.stats(c).ab("fountain")) return c;
        CardInst x = com.hf4all.game.util.Json.read(com.hf4all.game.util.Json.write(c), CardInst.class);
        x.orient = "light";
        return x;
    }

    /** {@link #afterFirstUse(CardInst)} of every card, in the same order (the indices of an analysis stay the stack's). */
    public static List<CardInst> afterFirstUse(List<CardInst> cards) {
        List<CardInst> out = new ArrayList<>(cards.size());
        for (CardInst c : cards) out.add(afterFirstUse(c));
        return out;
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
        Cards.Analysis an = Cards.analyze(afterFirstUse(cards), zone);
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
     * so neither the last card nor the anchoring moves it. When no top completes a pair: every kit card of the Hand, the visible
     * top of each missing deck (the one {@link #planKit} took) and {@link #CARD_COST} per missing deck without one or with a useless one
     * (the cycle's next card). Change 225 (B013): with {@code CARD_COST} for every missing deck, the research of a refinery heavier than 3
     * Aquas of boost raised the quote by more than its deck gained, so the kit's research scored below 0 (seed 3327 g27 P1 Y24-Y33: Basalt
     * Fiber Spinning -0.04..-0.13 on factory-kit, the kit's cards waited 12 years while the Hand's cards were boosted).
     */
    private int plannedQuote(GameState g, int me, Kit kit) {
        Player p = g.players.get(me);
        boolean noPair = kit.cards().isEmpty() && !kit.complete();
        List<GoodRocketGoal.Owned> held = noPair ? new ArrayList<>(owned(g, me, bernalSupports(g, me, ctx))) : kit.cards();
        int unknown = 0;
        if (noPair) {
            List<String> decks = new ArrayList<>(new java.util.LinkedHashSet<>(kit.missing()));
            for (int i = 0; i < decks.size(); i++) {
                String d = decks.get(i);
                List<String> deck = g.decks.get(d);
                String top = deck == null || deck.isEmpty() || !SimHooks.visible(g, deck.get(0)) ? null : deck.get(0);
                boolean cycled = kit.cycle() && i == decks.size() - 1;
                if (top == null || cycled || held.stream().anyMatch(o -> o.card().id.equals(top))) { unknown++; continue; }
                held.add(new GoodRocketGoal.Owned(CardInst.patent(top, "w", 720000 + i), 2000 + i, d));
            }
            unknown += kit.missing().size() - decks.size(); // a deck missing twice (a radiator's Therms): its second card unseen
        }
        boolean inFlight = !BernalStack.hasHome(p) && BernalKit.bernalStack(p) != null;
        List<String> sig = new ArrayList<>();
        for (GoodRocketGoal.Owned o : held) if (o.handIdx() >= 0) sig.add(o.card().id);
        Object mk = List.of("plannedQuote", me, sig, List.copyOf(p.hand), noPair ? unknown : 0, inFlight, BernalStack.hasHome(p));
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
        int q = quote(c, me, new Kit(cards, true, List.of(), false, kit.isru()), 0, ctx) * (inFlight ? BernalStack.HOME_BOOST_FACTOR : 1) + (noPair ? CARD_COST * unknown : 0);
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
