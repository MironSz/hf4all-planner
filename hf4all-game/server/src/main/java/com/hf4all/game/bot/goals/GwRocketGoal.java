package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.Routes;
import com.hf4all.game.bot.goals.leaf.BoostLeaf;
import com.hf4all.game.bot.goals.leaf.EtProduceLeaf;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.bot.goals.leaf.RefuelLeaf;
import com.hf4all.game.bot.goals.leaf.TransferLeaf;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Isotope;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A GW rocket (BOT-KONCEPCJA-3, section 8.6, layer 1; Module 1). Rebuilt 2026-11-08 (change 105, the user's push for ET production and the
 * GW thruster): in 71 test-game logs a GW card was researched 29 times, always to be sold, and never made - the goal waited for an isotope
 * source, and before a GW is in space there is none (1C-b). Now active with Module 1 while we own a GW card, or the GW deck's visible top is
 * one a Factory of ours makes ({@link GoodRocketGoal#gwUsable}).
 * <pre>
 *   importance = gwRocket.priority
 *   distance   = vp(card) without a GW card of ours
 *              + min(vp(made), Turns to our Factory that makes it + 1) until it is in space (ET produced into the Rocket, 1A2a)
 *              + min(vp(operational), Turns to the next support aboard + 1) until it is Operational in its stack (change 111)
 *              + min(vp(isotopes), Turns to our Factory of the iso-standard + 1) until the GW's stack holds isotope Fuel or FTs, once
 *                it is Operational (vp(isotopes) before: change 168)
 *              + min(vp(isotopes), Turns x isotope FTs short of MIN_ISOTOPE_FTS) once the isotopes stage is done (changes 151, 154: the refuels)
 *   (vp(s) = vp(gwRocket.stageValue[s]))
 * </pre>
 * Boosts: {@code good-rocket[gw=yes]} (its research), the GW's support chain ({@code support-chain[card=ID]}, its Black-Side), the flight of
 * the Rocket to our Factory that makes it and the ET production there into the Rocket, then the flight to our Factory of the iso-standard
 * (the same type) and the isotope refuel there ({@link RefuelLeaf}: never into a tank of water, F4d). Change 111 (the user's rule of 2026-11-08: the GW
 * goal asks for its supports, boosted or ET-produced, and the Rocket takes them): each support of ours that brings the GW closer to Operational
 * ({@link #fixes}) - a Hand card ET-produced into the Rocket at our Factory that makes it on its Black-Side, a Hand card boosted into the Rocket
 * at the Bank, a card of our stack where the GW stands transferred to it - else the Rocket's flight to such a Factory or to the Bank. Change 164:
 * supports that help only together (a pulsed generator and the reactor it needs) come as one transfer of the chain ({@link #chainFix}), from
 * the GW's own place or from a Bernal of ours the Rocket flies to.
 */
public final class GwRocketGoal implements Goal {

    public static final String ID = "gw-rocket";
    public static final List<String> STAGES = List.of("card", "made", "operational", "isotopes");

    private final BotParams params;
    private final Currency cur;
    private GoalContext ctx;
    /** Inside {@link #plannedTypes}: the factory network's assessment is under way. */
    private boolean planning;

    public GwRocketGoal(BotParams params) {
        this.params = params;
        this.cur = new Currency(params);
    }

    @Override public String id() { return ID; }
    @Override public int layer() { return STRATEGIC; }
    @Override public void begin(GoalContext ctx) { this.ctx = ctx; }
    @Override public Set<String> boostsTo() { return Set.of(FactoryNetworkGoal.ID, GoodRocketGoal.NAME, SupportChainGoal.NAME, EtProduceLeaf.NAME, FlightLeaf.NAME, RefuelLeaf.NAME, BoostLeaf.NAME, TransferLeaf.NAME, com.hf4all.game.bot.goals.leaf.AcquireCardLeaf.NAME, com.hf4all.game.bot.goals.leaf.ShipSwapLeaf.NAME,
            com.hf4all.game.bot.goals.leaf.DiscardCardLeaf.NAME); } // GT-20: the sale of a Hand GW that holds the one GW slot

    /* ---------------------------------------------------------------- the card */

    /** The id of our GW card in the Hand (the first), or null. */
    static String gwInHand(GameState g, int me) {
        for (String id : g.players.get(me).hand) if (!Contracts.isContract(id) && Isotope.DECK.equals(GameData.get().cards.deckOf(id))) return id;
        return null;
    }

    /** The key of our stack with a GW/TW thruster in space, or null. */
    public static String gwStack(GameState g, int me) {
        Player p = g.players.get(me);
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s != null) for (CardInst c : s.cards) if (Isotope.isGw(c)) return k;
        }
        return null;
    }

    /** Our Factories that make GW card {@code id} (its Black-Side type, I8). */
    static List<String> makers(GameState g, int me, String id) {
        List<String> out = new ArrayList<>();
        Player p = g.players.get(me);
        for (String site : StateOps.siteIds(g)) {
            Site s = g.sites.get(site);
            if (s != null && s.factory && s.claim != null && s.claim == me && Operations.etMatches(g, p, site, id)) out.add(site);
        }
        return out;
    }

    /** Our Factories of the iso-standard, where a factory refuel gives isotope FTs (1C1a). */
    static List<String> isoFactories(GameState g, int me) {
        Player p = g.players.get(me);
        List<String> out = new ArrayList<>();
        if (p.isoStd == null) return out;
        for (String site : StateOps.siteIds(g)) {
            Site s = g.sites.get(site);
            if (s != null && s.factory && s.claim != null && s.claim == me && p.isoStd.equals(GameData.get().map.node(site).spec)) out.add(site);
        }
        return out;
    }

    /** The GW's stack holds isotopes: isotope Fuel in its tank, or isotope FTs as cargo. */
    public static boolean fuelled(GameState g, int me) {
        String k = gwStack(g, me);
        if (k == null) return false;
        Stack s = g.players.get(me).stacks.get(k);
        // Change 147: the tank's isotope grade counts, empty or not - the grade stays until water is mixed in (F4d). Seed 131 P0 (fix135):
        // the GW Operational with isotopes from Y73, yet every flight burnt them and read as the stage lost (gw-rocket -0.16 to -0.26 against
        // the flight's +0.09 to +0.11): the Rocket never flew again. The fuel a flight burns is the flight's cost, as for a ship on water.
        // Change 161 (gw-tw-02): a GW that burns nothing per Burn flies on any tank - its isotopes serve only the afterburn (FuelPump.freeGw).
        return s.isoFtsOr0() > 0 || s.fuel != null && "isotope".equals(s.fuel.grade) || com.hf4all.game.bot.FuelPump.freeGw(s);
    }

    /** The GW's stack holds isotopes to burn now: isotope FTs or isotope Fuel in the tank. */
    static boolean hasIsotopes(GameState g, int me) {
        String k = gwStack(g, me);
        if (k == null) return false;
        Stack s = g.players.get(me).stacks.get(k);
        return s.isoFtsOr0() > 0 || s.fuel != null && "isotope".equals(s.fuel.grade) && FuelTrack.fuelSteps(s.fuel) > 0 || com.hf4all.game.bot.FuelPump.freeGw(s);
    }

    /** GT-01: {@code projects.gw.twContract} - Module 4's bar on the TW (4C7e) is read. */
    boolean twContract() { return params.projects.gw.twContract; }

    /** GT-23: {@code projects.gw.twParade} - a Crew with a glory chit founds no Colony (ColonyLeaf): its parade at the Bank first. */
    boolean twParade() { return params.projects.gw.twParade; }

    /** GT-02: {@code projects.gw.tripFuel} - the isotopes are the trip's fuel, not a state to keep. */
    boolean tripFuel() { return params.projects.gw.tripFuel; }

    /**
     * GT-02: our GW's stack is away from every iso Factory of ours with isotopes to burn - it flies on what it has; the next refuel is due when
     * they are burnt out, or when it stands on the iso Factory again (there up to {@link #isotopeTarget}).
     */
    static boolean flying(GameState g, int me) {
        String k = gwStack(g, me);
        if (k == null) return false;
        Stack s = g.players.get(me).stacks.get(k);
        return com.hf4all.game.bot.FuelPump.isotopes(s) > 1e-9 && !isoFactories(g, me).contains(s.node);
    }

    @Override public boolean active(GameState g, int me) {
        if (!StateOps.hasModule(g, "m1")) return false;
        if (gwStack(g, me) != null) return true;
        if (g.players.get(me).stacks.rocket == null) return false;
        String hand = gwInHand(g, me);
        if (hand != null && !toSell(g, me, hand)) return !makers(g, me, hand).isEmpty() || plannedFor(g, me, hand) || factoryType(g, me) != null
                || (params.projects.gw.enabled && planTypes(g, me).contains(blackSpec(hand))); // FW-16
        return (GoodRocketGoal.gwUsable(g, me) || gwReachable(g, me) || plannedTop(g, me) || reachableFor(g, plannedTypes(g, me)) || factoryType(g, me) != null)
                && (com.hf4all.game.bot.goals.leaf.AcquireCardLeaf.available(g, me, Isotope.DECK) || sellBlocks(g, me, hand));
    }

    /**
     * GT-20 ({@code projects.gw.ownMakerFirst}): the Hand GW {@code hand} is the cycle's card to sell and it holds the one GW/TW card a player
     * may own (1A4), so the GW deck is closed to us until it is sold - the goal asks its sale (as change 149 does for a Bernal). om1-s84234-y60
     * P0: Spheromak read to sell, the deck blocked, the goal inactive Y60-Y69 and the sale a "spare" one at 0.000; Levitated Dipole went to P1.
     */
    boolean sellBlocks(GameState g, int me, String hand) {
        return params.projects.gw.ownMakerFirst && hand != null && toSell(g, me, hand) && Operations.limitBlock(g.players.get(me), Isotope.DECK) != null;
    }

    /**
     * FW-16: the Black-Side type of GW card {@code id} (its maker's type), or null. With the projects on, a Hand GW of the type plan's type keeps
     * the goal active (its card held, its supports asked): g84 P1 (FW-15 round) held Salt-water Zubrin (S) Y48-Y66 while the type plan aimed at S
     * from Y53; the goal slept (no Factory on the way yet), the card read "spare" and was sold in Y66.
     */
    static String blackSpec(String id) {
        com.hf4all.game.data.CardDb.CardDef def = id == null ? null : GameData.get().cards.def(id);
        return def == null || def.b == null ? null : def.b.spec;
    }

    /** The order a GW Factory type is chosen in among equally many GW cards of the deck: the belt's common types first (S 46 Sites, V 24, ...). */
    private static final List<String> TYPE_ORDER = List.of("S", "V", "H", "M", "D");

    /**
     * Change 160 (gw-tw-01, the GW -> TW path): the spectral type of the Factory the GW waits for, which the goal asks of the factory network
     * ({@code factory-network[type=X, gw=yes]}); null when no Factory is missing. The GW goal used to wake only with a Factory of ours of a GW's
     * Black-Side type, and nothing asked for one: seed 131 (loop g01) P1 held Amat-catalyzed Fission-fusion (S) Y43-Y64 while the network built
     * V and C Factories, the S Factory came by chance in Y64; seed 139 (g02) P1 built three C Factories (no GW is made on C) and never had a GW.
     * <ul>
     *   <li>a GW card in the Hand that no Factory of ours makes: its Black-Side type, while {@code gwRocket.holdYears} years are left;</li>
     *   <li>no GW card, a Factory of ours already (the first one is the kit's), none of a type a GW card of the deck is made on: the visible
     *       top's Black-Side type, else the type most GW cards of the deck have ({@link #TYPE_ORDER} on a tie), while {@code holdYears} + 12
     *       years are left (the card, the Factory and the flights still fit).</li>
     * </ul>
     */
    public static String factoryType(GameState g, int me, BotParams params) {
        if (!StateOps.hasModule(g, "m1") || gwStack(g, me) != null) return null;
        int left = g.config.cycles * 12 - g.year;
        String hand = gwInHand(g, me);
        if (hand != null && !(makers(g, me, hand).isEmpty() && gwReachable(g, me))) { // change 317: a GW researched to sell asks no Factory of its type
            if (!makers(g, me, hand).isEmpty() || left < params.gwRocket.holdYears) return null;
            com.hf4all.game.data.CardDb.CardDef def = GameData.get().cards.def(hand);
            return def == null || def.b == null ? null : def.b.spec;
        }
        if (left < params.gwRocket.holdYears + 12 || FactoryNetworkGoal.ownsFactory(g, me, null) == null || gwReachable(g, me)) return null;
        List<String> d = g.decks.get(Isotope.DECK);
        if (d == null || d.isEmpty()) return null;
        if (com.hf4all.game.model.SimHooks.visible(g, d.get(0))) {
            com.hf4all.game.data.CardDb.CardDef top = GameData.get().cards.def(d.get(0));
            if (top != null && top.b != null && top.b.spec != null) return top.b.spec;
        }
        Map<String, Integer> count = new java.util.HashMap<>();
        for (String id : d) {
            com.hf4all.game.data.CardDb.CardDef def = GameData.get().cards.def(id);
            if (def != null && def.b != null && def.b.spec != null) count.merge(def.b.spec, 1, Integer::sum);
        }
        String best = null;
        for (String t : TYPE_ORDER) if (count.getOrDefault(t, 0) > 0 && (best == null || count.get(t) > count.get(best))) best = t;
        return best;
    }

    private String factoryType(GameState g, int me) { return toSell(g, me, gwInHand(g, me)) ? null : factoryType(g, me, params); }

    /**
     * Change 317 (gw-tw-16, B049: the late GW path): a Hand GW no Factory of ours makes, and none we are on the way to, while the GW deck still
     * holds a card a Factory of ours makes (or one we are on the way to, {@link #gwReachable}, {@link #reachableFor}) - the card the cycle
     * researched to sell ({@code acquire-card[deck=gw, cycle=yes]}, change 116). It is worth nothing and the goal goes on cycling the deck.
     * Before, the card the cycle drew became "the GW" (its card stage held it, change 123; its type asked of the network, change 160) and the
     * cycle stopped: in loop rounds 20-21, 7 of 12 seats drew their GW so (g64 P1, g65 P0, g66 P0, g68 P0, g68 P1, g69 P0, g69 P1), and those
     * waited 17-32 years for a Factory of its type, or to the end; g67 P0, whose drawn GW its Factory made, flew it Operational in Y42.
     */
    boolean toSell(GameState g, int me, String id) {
        if (id != null && domePref(g, me, params, ctx) && !madeAndDome(g, me, ctx, id)) return true; // GT-16
        if (id == null || !makers(g, me, id).isEmpty()) return false;
        com.hf4all.game.data.CardDb.CardDef def = GameData.get().cards.def(id);
        Set<String> plan = planTypes(g, me);
        // the plan makes it - GT-20: unless a Factory of ours already makes a card of the deck (GwProject's way sells this one then)
        if (def != null && def.b != null && def.b.spec != null && plan.contains(def.b.spec) && !(params.projects.gw.ownMakerFirst && gwReachable(g, me))) return false;
        return gwReachable(g, me) || reachableFor(g, plan);
    }

    /**
     * The Factory types the plan heads for, for the GW choice (change 317): the Factories we are on the way to ({@link #plannedTypes}) and,
     * with {@code factoryNetwork.typePlan} on, the shared type plan's type ({@link TypePlan#target}, change 313; change 319).
     */
    Set<String> planTypes(GameState g, int me) {
        Set<String> out = new java.util.HashSet<>(plannedTypes(g, me));
        String t = params.factoryNetwork.typePlan && ctx != null ? TypePlan.target(g, me, ctx) : null; // change 319: the shared type plan (313)
        if (t != null) out.add(t);
        return out;
    }

    /**
     * Change 146 (the user's rule, 2026-11-09: the GW is bought once the bot set out to build its Factory): the spectral types of the Factories
     * we are on the way to - a Claim of ours without a Factory yet, and the Site the Rocket with the kit flies to or stands on when its
     * prospect is sure ({@link #certainTarget}). Seed 131 P0 (fix132): the kit flew to Titan: Kraken Mare (V) and the Factory
     * stood in Y57; the goal woke only in Y58 and the GW came in Y66, while the Rocket waited at the new Factory until Y61, where the ET
     * production would have made it at once. Memoised per position.
     */
    Set<String> plannedTypes(GameState g, int me) {
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        Object mk = List.of("gwPlannedTypes", RocketKit.stateKey(g, me), g.cyclePos, FactoryNetworkGoal.claimsSignature(g));
        if (m != null && m.containsKey(mk)) { @SuppressWarnings("unchecked") Set<String> hit = (Set<String>) m.get(mk); return hit; }
        Set<String> out = new java.util.TreeSet<>();
        if (planning) return out; // the factory network's assessment may come back here through card values
        for (String id : StateOps.siteIds(g)) {
            Site s = g.sites.get(id);
            if (s == null || s.factory || s.claim == null || s.claim != me) continue;
            String spec = GameData.get().map.node(id).spec;
            if (spec != null) out.add(spec);
        }
        String target = certainTarget(g, me);
        if (target != null && GameData.get().map.node(target).spec != null) out.add(GameData.get().map.node(target).spec);
        if (m != null) m.put(mk, out);
        return out;
    }

    /**
     * The Site the Rocket with the factory kit flies to (or stands on) when its prospect is sure (the user's rule, 2026-11-09: the GW goal wakes
     * with our Claim of the type, or on the way to prospect a Site of the type with a 100% chance): the Rocket away from the Bank with a kit
     * aboard; the target is the Site it stands on, else the factory network's Site at stage 3 (not a refuel stop); sure = one Site rolled for
     * and a Claim certain ({@link ProspectOdds.Reading#pAny}). Null otherwise.
     */
    private String certainTarget(GameState g, int me) {
        Player p = g.players.get(me);
        Stack rocket = p.stacks.rocket;
        if (rocket == null || StateOps.atBank(p, rocket.node)) return null;
        com.hf4all.game.data.GameMap map = GameData.get().map;
        FactoryKitGoal.Kit kit = FactoryKitGoal.kitIn(g, me, rocket, map.zoneOf(rocket.node));
        if (kit == null) return null;
        String target = map.isSite(rocket.node) ? rocket.node : null;
        if (target == null && ctx != null) {
            planning = true;
            try {
                for (Goal goal : ctx.goals()) {
                    if (!(goal instanceof FactoryNetworkGoal fn)) continue;
                    FactoryNetworkGoal.Assessment a = fn.assess(g, me);
                    if (a != null && a.stage() == 3 && a.site() != null && !a.detail().startsWith("no Site on this fuel")) target = a.site().node();
                }
            } finally { planning = false; }
        }
        if (target == null) return null;
        Site site = g.sites.get(target);
        if (site != null && (site.factory || site.claim != null)) return null; // built, or someone's Claim (ours counts on its own)
        ProspectOdds.Reading r = ProspectOdds.now(g, me, rocket, kit).read(target, t -> true);
        return r.targets().size() == 1 && r.targets().contains(target) && r.pAny() >= 1 - 1e-9 ? target : null;
    }

    /** Is GW card {@code id}'s Black-Side the type of a Factory we are on the way to ({@link #plannedTypes})? */
    boolean plannedFor(GameState g, int me, String id) {
        com.hf4all.game.data.CardDb.CardDef def = GameData.get().cards.def(id);
        return def != null && def.b != null && def.b.spec != null && plannedTypes(g, me).contains(def.b.spec);
    }

    /** The visible top of the GW deck is made by a Factory we are on the way to. */
    boolean plannedTop(GameState g, int me) {
        List<String> d = g.decks.get(Isotope.DECK);
        return d != null && !d.isEmpty() && com.hf4all.game.model.SimHooks.visible(g, d.get(0)) && plannedFor(g, me, d.get(0));
    }

    /** A GW card still in the deck whose Black-Side is one of {@code types}. */
    static boolean reachableFor(GameState g, Set<String> types) {
        List<String> d = g.decks.get(Isotope.DECK);
        if (d == null || types.isEmpty()) return false;
        for (String id : d) {
            com.hf4all.game.data.CardDb.CardDef def = GameData.get().cards.def(id);
            if (def != null && def.b != null && def.b.spec != null && types.contains(def.b.spec)) return true;
        }
        return false;
    }

    /**
     * Change 116: a GW card still in the deck (the deck's cards are known, not their order) whose Black-Side a Factory of ours makes. Seed 109
     * fix113: the goal waited for such a card to show on top - P0 from Y60 (card Y69), P1 from Y68 - with Factories of the right types since Y48
     * and Y58; now it cycles the deck to it ({@code acquire-card[deck=gw, cycle=yes]}).
     */
    /**
     * GT-16 (gw-to-tw): a Factory of ours stands on a Site where GW card {@code id}'s Purple-Side would be promoted (its dome,
     * {@link com.hf4all.game.engine.Promotion#colonyKind}) - the Colony comes on it.
     */
    static boolean domeOurs(GameState g, int me, String id) {
        com.hf4all.game.data.CardDb.Dome dome = com.hf4all.game.engine.Promotion.domeOf(CardInst.patent(id, "b", 728530));
        if (dome == null) return false;
        for (var e : g.sites.entrySet()) {
            Site s = e.getValue();
            if (s == null || !s.factory || s.claim == null || s.claim != me) continue;
            if (com.hf4all.game.engine.Promotion.colonyKind(dome, GameData.get().map.node(e.getKey())) != null) return true;
        }
        return false;
    }

    /** GT-16: GW card {@code id} is made by us (a Factory of ours, or the kit on its way to its type) and promoted at a Factory of ours. */
    static boolean madeAndDome(GameState g, int me, GoalContext ctx, String id) {
        return (!makers(g, me, id).isEmpty() || GwProject.kitOnItsWay(g, me, ctx, id)) && domeOurs(g, me, id);
    }

    /**
     * GT-16 ({@code projects.gw.domeFirst}): the GW card choice prefers one we make and promote - on, {@code domeFirstYears} or more years
     * left, and such a card still in the GW deck ({@link #madeAndDome}). A card we make but cannot promote is then one the cycle sells.
     * k1-s72261 P0 Y54: Factories C and S, the kit on its way to Kollaa (V) - Amat-catalyzed Fission-fusion (made S, dome D) researched off
     * the top, Levitated Dipole (made V, dome S) still in the deck; GW Operational Y57, no D Factory ever, no TW.
     */
    static boolean domePref(GameState g, int me, BotParams params, GoalContext ctx) {
        if (!params.projects.gw.domeFirst || Currency.yearsLeft(g) < params.projects.gw.domeFirstYears) return false;
        List<String> d = g.decks.get(Isotope.DECK);
        if (d == null) return false;
        for (String id : d) if (madeAndDome(g, me, ctx, id)) return true;
        return false;
    }

    /** GT-16: the visible top of the GW deck is one the dome preference passes over ({@link #domePref}, not {@link #madeAndDome}). */
    static boolean domeSkipsTop(GameState g, int me, BotParams params, GoalContext ctx) {
        List<String> d = g.decks.get(Isotope.DECK);
        return d != null && !d.isEmpty() && com.hf4all.game.model.SimHooks.visible(g, d.get(0)) && domePref(g, me, params, ctx) && !madeAndDome(g, me, ctx, d.get(0));
    }

    static boolean gwReachable(GameState g, int me) {
        List<String> d = g.decks.get(Isotope.DECK);
        if (d == null) return false;
        for (String id : d) {
            com.hf4all.game.data.CardDb.CardDef def = GameData.get().cards.def(id);
            if (def != null && def.b != null && def.b.spec != null && FactoryNetworkGoal.ownsFactory(g, me, def.b.spec) != null) return true;
        }
        return false;
    }

    @Override public double importance(GameState g, int me) { return params.gwRocket.priority; }

    /* ---------------------------------------------------------------- the trip */

    /** The Rocket's way to one of {@code sites}: the Turn to set out and the safest route there (the route null when it stands on one); null when none. */
    record Trip(String site, double turns, RoutePlan route, int tanks, int refuels) {
        Trip(String site, double turns, RoutePlan route) { this(site, turns, route, 0, 0); }
        Trip(String site, double turns, RoutePlan route, int tanks) { this(site, turns, route, tanks, 0); }
    }

    /**
     * The ask of a trip's first step: the refuels where the Rocket stands while they are due (change 272), else the flight. Null when the Rocket
     * has flown this Turn.
     */
    private Boost tripAsk(GameState g, Trip t, String label) {
        if (t.refuels() > 0) return Asks.refuel(this, params, "rocket", Map.of(), "fuel here (" + t.refuels() + " refuel" + (t.refuels() > 1 ? "s" : "") + ") for " + label);
        if (StateOps.hasMoved(g, "rocket")) return null;
        return Asks.flight(this, params, "rocket", t.site(), null, planOf(t), label);
    }

    /** The flight ask's plan of a trip: its route, with the water tanks it loads at the Bank first (change 161). */
    static FlightLeaf.Plan planOf(Trip t) { return t.tanks() > 0 ? FlightLeaf.Plan.of(t.route(), t.tanks(), null) : FlightLeaf.Plan.of(t.route(), 0, null); }

    /**
     * Change 256 (gw-tw-09, PRG-01): the Rocket stands on the maker {@code t} with our Crew away from the Bank, and the GW made into it there
     * would leave only the Crew a way home ({@link CrewHomeGoal#onlyCrewGetsHome}, as EtProduceLeaf.strandsTheCrew reads it, change 167): that production is never proposed, so the
     * "made" stage is not one Turn away here. Seed 28137 (loop g56/g59) P0 Y64-Y84: the Crew-only Rocket on our Factory Telesto, the
     * Amat-catalyzed Fission-fusion in the Hand; the stage read 1 Turn, every flight away scored gw-rocket -0.09 (GoalPlanner.leavesFactory),
     * and the Crew stood there 20 years. Priced from the Bank instead, the way home gains. Memoised per position.
     */
    private boolean strandsAtMaker(GameState g, int me, Trip t) {
        String hand = gwInHand(g, me);
        if (t == null || t.route() != null || hand == null || ctx == null) return false;
        Map<Object, Object> m = ctx.memo();
        Object mk = List.of("gwStrands", RocketKit.stateKey(g, me), t.site(), hand);
        if (m != null && m.get(mk) instanceof Boolean b) return b;
        // The card put aboard on its Black-Side by hand, not by the Operation: a position whose Operation is spent reads the same.
        GameState c = com.hf4all.game.bot.Sim.copy(g);
        Player cp = c.players.get(me);
        cp.hand.remove(hand);
        cp.stacks.rocket.cards.add(CardInst.patent(hand, "b", 728503));
        boolean out;
        try {
            StateOps.syncRocketDry(cp); // its mass aboard
            out = CrewHomeGoal.onlyCrewGetsHome(c, me, ctx, params);
        } catch (com.hf4all.game.engine.RuleError e) {
            // Change 266: the card's mass would push the Wet Mass past 32 (F3a) - the engine refuses the ET production into this Rocket as fuelled,
            // so it is not made there now. Seed 1451 (loop g69 replay r69a) P1 Y56: the copy threw out of the planner and ended the game.
            out = true;
        }
        if (m != null) m.put(mk, out);
        return out;
    }

    private Trip trip(GameState g, int me, List<String> sites) { return trip(g, me, sites, 0); }

    /**
     * {@link #trip(GameState, int, List)}; {@code spare} (GT-04): the share of the route's fuel loaded on top of it at the Bank (1: twice the
     * route's fuel, the way back) - the tanks are bought for the way out alone otherwise, and a contract's Rocket stood dry at its destination
     * (r5-s73047 P0 Y59-Y62 at Icarus).
     */
    private Trip trip(GameState g, int me, List<String> sites, double spare) {
        Stack r = g.players.get(me).stacks.rocket;
        if (r == null || sites.isEmpty()) return null;
        if (sites.contains(r.node)) return new Trip(r.node, 0, null);
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        Object mk = List.of("gwTrip", RocketKit.stateKey(g, me), g.cyclePos, sites, spare);
        if (m != null && m.containsKey(mk)) { Object v = m.get(mk); return v instanceof Trip t ? t : null; }
        Trip best = null;
        RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
        if (ship != null) {
            RoutePrice price = RoutePrice.of(g, me, ctx, ship, params);
            for (String site : sites) {
                Routes rt = RocketKit.routesTo(ctx, ship, ship.node(), ship.fuelSteps(), g.cyclePos, site);
                RoutePlan route = rt == null ? null : safest(g, me, ship, price, rt, site);
                if (route == null) continue;
                double t = cur.turns(1 + price.turns(route));
                if (best == null || t < best.turns()) best = new Trip(site, t, route);
            }
            // Change 161 (gw-tw-02): at the Bank, the water tanks bought there. Seed 131 (loop g04) P1 Y50-Y84: the Operational Amat-catalyzed
            // Fission-fusion at the Bank on a water tank, the Crew its only engine (9 per Burn) with 5 steps aboard - no trip to Unitas, its iso
            // Factory, was ever found, though about 20 tanks (P1 held 80 Aquas) take it there in 2 Turns; the GW never got an isotope.
            if (best == null && ship.atBank() && RocketKit.takesFuel(ship)) {
                int purse = g.players.get(me).aquas - params.economy.reserveAquas;
                for (int tanks = params.factoryNetwork.maxFuelTanks; best == null && tanks <= Math.max(params.factoryNetwork.maxFuelTanks, purse); tanks += params.factoryNetwork.maxFuelTanks) {
                    int n = Math.min(tanks, purse);
                    if (n <= 0) break;
                    int steps = RocketKit.stepsAfter(ship.fuelSteps(), ship.wetStep(), n);
                    for (String site : sites) {
                        Routes rt = RocketKit.routesTo(ctx, ship, ship.node(), steps, g.cyclePos, site);
                        RoutePlan route = rt == null ? null : safest(g, me, ship, price, rt, site);
                        if (route == null) continue;
                        int load = n; // the fewest tanks whose steps hold the route's fuel (GT-04: and its spare share)
                        int need = (int) Math.ceil(route.fuelSpent * (1 + spare) - 1e-9);
                        for (int k = 1; k < n; k++) if (RocketKit.stepsAfter(ship.fuelSteps(), ship.wetStep(), k) >= need) { load = k; break; }
                        double t = cur.turns(1 + price.turns(route));
                        if (best == null || t < best.turns()) best = new Trip(site, t, route, load);
                    }
                    if (n >= purse) break;
                }
            }
            // Change 272 (gw-tw-11): on a Site that refuels it (a Factory of ours), the refuels there that open the way (RocketKit.afterRefuels, the
            // factory network's reading). Seed 13156 (loop g75) P0 Y44-Y73: the Salt-water Zubrin made on our Factory at #1214, 2 Therms short, a
            // radiator our Factory at #429 makes; the Rocket (net 7, 5 fuel steps) saw no trip there on its fuel, no refuel was asked, it stood 30 years.
            Player pl = g.players.get(me);
            if (best == null && ctx != null && GameData.get().map.isSite(r.node) && Operations.refuelsOn(g, pl, r, r.node)) {
                RocketKit.Refuelled rf = afterSiteRefuels(g, r, me, ship, sites);
                if (rf != null) best = new Trip(rf.route().end, cur.turns(rf.refuels() + 1 + price.turns(rf.route())), rf.route(), 0, rf.refuels());
            }
        }
        if (m != null) m.put(mk, best == null ? "none" : best);
        return best;
    }

    /** Evaluates site refuels using water engines when a non-free GW/TW has an empty tank on a water-refuel Site. */
    private RocketKit.Refuelled afterSiteRefuels(GameState g, Stack r, int me, RocketKit.Ship ship, List<String> sites) {
        GameState curG = g.current == me ? g : com.hf4all.game.bot.Sim.asCurrent(g, me);
        Player curP = curG.players.get(me);
        if (ship.fuelSteps() == 0 && r.isoFtsOr0() == 0 && !Operations.isotopeRefuelOn(curG, curP, r.node)
                && r.cards.stream().anyMatch(Isotope::isGw)) {
            GameState wg = com.hf4all.game.bot.Sim.copy(curG);
            Player wp = wg.players.get(me);
            Stack wr = wp.stacks.rocket;
            com.hf4all.game.model.Fuel origFuel = wr.fuel;
            wr.fuel = FuelTrack.preview(Math.max(1, StateOps.cargoMass(wp, "rocket")));
            if (FuelTrack.stepToPos(wr.fuel.wet).mass() < FuelTrack.MAX_MASS) FuelTrack.addFuel(wr.fuel, 1, "water");
            RocketKit.Ship ws = RocketKit.shipOf(wg, me, "rocket", ctx);
            if (ws == null) return null;
            wr.fuel = origFuel != null ? origFuel : FuelTrack.preview(ws.dry());
            wr.fuel.grade = "water";
            RocketKit.Ship s0 = new RocketKit.Ship(ship.key(), ship.node(), ws.engine(), ws.dry(),
                    ship.fuelSteps(), ship.wetStep(), ship.atBank(), ws.engines(), ws.noAero());
            return RocketKit.afterRefuels(wg, me, ctx, s0, sites);
        }
        return RocketKit.afterRefuels(curG, me, ctx, ship, sites);
    }

    /**
     * The cheapest route to {@code site} the invariant fuel-for-return lets fly ({@code RocketKit.landsSafely}: no landing on the way or at
     * the end below the liftoff reserve, WNIOSKI 5) and with no leg over a season gate it shuts ({@code GoalContext.legsOpen}); null if none.
     * Change 192 (gw-tw-06, seed 95254 loop g22 P0 Y59-Y69): the Rocket with the GW, 2 fuel steps on Hohmann #1129, had its trip to the iso
     * Factory Titan: Ontario Lacus over a stop on Titan Aerostat (Size 8, reserve 8): the invariant refused it ten years running, while the
     * route by the aerobrakes straight to the Factory (FINAO) was flown at Y70.
     */
    private RoutePlan safest(GameState g, int me, RocketKit.Ship ship, RoutePrice price, Routes rt, String site) {
        RoutePlan best = null;
        for (RoutePlan r : rt.all(site)) {
            if (!RocketKit.landsSafely(g, me, ship, r, params) || !GoalContext.legsOpen(r, g.cyclePos)) continue;
            if (best == null || price.order().compare(r, best) < 0) best = r;
        }
        return best;
    }

    /* ---------------------------------------------------------------- the stages */

    /** The stages not done ({@link #STAGES}). */
    public List<String> stagesLeft(GameState g, int me) {
        List<String> out = new ArrayList<>();
        boolean space = gwStack(g, me) != null;
        if (!space && (gwInHand(g, me) == null || toSell(g, me, gwInHand(g, me)))) out.add("card"); // change 317
        if (!space) out.add("made");
        if (!space || !operational(g, me) || isOutpost(gwStack(g, me))) out.add("operational"); // change 318: in an Outpost it flies nothing
        if (!fuelled(g, me)) out.add("isotopes");
        return out;
    }

    @Override public double distance(GameState g, int me) {
        double d = 0;
        List<String> left = stagesLeft(g, me);
        for (String s : left) {
            double v = cur.vp(params.gwRocket.stage(s));
            if ("made".equals(s) && gwInHand(g, me) != null && !toSell(g, me, gwInHand(g, me))) {
                Trip t = trip(g, me, makers(g, me, gwInHand(g, me)));
                double made = t == null || strandsAtMaker(g, me, t) ? v : Math.min(v, t.turns() + cur.turns(1));
                // change 318: made into a new Outpost at its maker, no ship there - one Operation; its fetch is then priced like the trip it saves
                if (outpostMaker(g, me, gwInHand(g, me), t) != null) made = Math.min(made, cur.turns(1));
                d += made;
            } else if ("operational".equals(s) && !left.contains("made")) {
                // Change 257: a promoted TW's supports are PromotionsGoal's (promotions.twValue, at least 10 VP, the user's rule of 2026-11-11)
                double share = opShare(g, me); // change 259
                String gk = gwStack(g, me);
                if (isOutpost(gk)) {
                    Stack os = g.players.get(me).stacks.get(gk);
                    boolean canSelfSwap = operational(g, me) || (os != null && os.cards.stream().anyMatch(c -> c.crew != null));
                    double takeOver = g.players.get(me).stacks.rocket == null
                            ? (canSelfSwap ? cur.turns(1) : Double.POSITIVE_INFINITY)
                            : fetchTurns(g, me, gk);
                    if (operational(g, me)) {
                        d += Math.min(v, takeOver); // change 318: its take-over
                    } else {
                        d += promotedTw(g, me) ? 0 : Math.min(v * share, fixTurns(g, me) + v * share * OP_NEXT_SHARE);
                        d += Math.min(cur.vp(0.5), takeOver);
                    }
                } else {
                    d += promotedTw(g, me) ? 0 : Math.min(v * share, fixTurns(g, me) + v * share * OP_NEXT_SHARE);
                }
            } else if ("isotopes".equals(s) && !left.contains("made") && !left.contains("operational")) {
                // Change 168 (expansion-01, seed 95254 loop g22 P0 Y51-Y80): a GW not yet Operational has no use for isotopes, so the iso
                // Factory pulls only after the supports - before, the trip back to it outweighed every flight away: the Dense Plasma GW,
                // made on our D Factory Titan: Ontario Lacus (iso-standard D), its supports at Mars, "fly the Rocket to the Bank" and "the
                // Rocket to Mars: north pole for the supports" both scored gw-rocket -0.057..-0.078; the Crew's Rocket stood there 30 years.
                Trip t = "rocket".equals(gwStack(g, me)) ? trip(g, me, isoFactories(g, me)) : null;
                d += t == null ? v : Math.min(v, t.turns() + cur.turns(1));
            } else d += v;
        }
        // Change 151 (seed 131 fix136 P0 Y78-Y81): an empty isotope tank kept the stage (147), yet the Rocket stood at its iso Factory three
        // years without the refuel - it gained the goal nothing. Change 154 (the user's rule: at least MIN_ISOTOPE_FTS isotope FTs once the GW
        // is Operational): each isotope FT short of them costs what restores it, one Turn (the refuel Operation gives one).
        // Change 165 (gw-tw-05): a GW Rocket marooned on a Site (no Crew aboard, no way home even after refuels, StuckShipGoal.marooned) flies
        // no more - its made, operational and isotopes stages are lost. Seed 92919 (loop g21) P0 Y58: the Colony on Titan sent the Crew (net 12,
        // the only engine that lifted the Rocket off Size 9) home; the Mini-Mag Orion, promoted there in Y59, stood on Titan to the end.
        if (ctx != null && "rocket".equals(gwStack(g, me)) && StuckShipGoal.marooned(g, me, ctx, g.players.get(me).stacks.rocket))
            return Math.max(d, cur.vp(params.gwRocket.stage("made") + params.gwRocket.stage("operational") + params.gwRocket.stage("isotopes")));
        // Change 295 (gw-tw-13, ECO-07): only once the GW is Operational (the user's rule of change 154 says so) - before, the isotope FTs short
        // priced every flight away from the iso Factory as a loss, the trip to the GW's supports too. Seed 36509 (loop g87) P0 Y45-Y72: the
        // Levitated Dipole made at #345, 1 Therm short, its radiator on the Home Bernal; the leg to #952 read gw-rocket 2.1 -> 3.5 (the trip back
        // to the iso Factory), the Rocket with the Crew stood at #345 / #209 for 28 years while the factory kit waited for it.
        // Change 318: an Operational GW in an Outpost counts the isotopes it will burn in the Rocket too - read the same on both sides of the take-over
        // (o71: without it the swap gained nothing, the term appearing only after it).
        String gk = gwStack(g, me);
        boolean outGw = isOutpost(gk) && operational(g, me);
        if (!left.contains("isotopes") && (outGw || !left.contains("operational") && "rocket".equals(gk))) {
            Stack rk = g.players.get(me).stacks.get(gk);
            double shortFts = Math.max(0, isotopeTarget(g, rk) - com.hf4all.game.bot.FuelPump.isotopes(rk));
            // Change 161 (gw-tw-02): plus the trip to our iso Factory where they are refuelled - without it a flight there only burnt isotopes and
            // scored a loss (seed 131 loop g04 P1 Y64-Y78: 2 isotope steps at the Bank, "the Rocket to Unitas for isotopes" -0.010 every Turn).
            if (shortFts > 1e-9 && !(params.projects.gw.tripFuel && flying(g, me))) { // GT-02: flying on its isotopes, nothing is short
                Trip t = trip(g, me, isoFactories(g, me));
                double cap = cur.vp(params.gwRocket.stage("isotopes"));
                d += Math.min(cap, shortFts * cur.turns(1) + (t == null ? cap : t.turns()));
            }
        }
        return d;
    }

    /* ---------------------------------------------------------------- the supports aboard (change 111) */

    /** The GW/TW card in its stack, or null. */
    public static CardInst gwCard(GameState g, int me) {
        String k = gwStack(g, me);
        if (k == null) return null;
        for (CardInst c : g.players.get(me).stacks.get(k).cards) if (Isotope.isGw(c)) return c;
        return null;
    }

    /** What the GW lacks in these cards: 0 when Operational; an unsupported GW 10 + its reasons; else the Therms its chain is short. */
    public static int lack(List<CardInst> cards, String zone) {
        int i = -1;
        for (int j = 0; j < cards.size(); j++) if (Isotope.isGw(cards.get(j))) i = j;
        if (i < 0) return Integer.MAX_VALUE;
        Cards.Analysis an = Cards.analyze(cards, zone);
        if (!an.supported[i]) return 10 + an.reasons.get(i).size();
        return Math.max(0, Cards.chainTherms(an, Cards.chain(an, i, null)) - an.therms);
    }

    /** The user's rule of 2026-11-09: after the GW is Operational the Rocket refuels at least this many isotope FTs (a mandatory step). */
    public static final int MIN_ISOTOPE_FTS = 3;

    /** The years of flying the refuelled isotopes should still have before the game ends (change 156). */
    public static final int USE_YEARS = 4;

    /**
     * The isotope FTs the Rocket of an Operational GW is refuelled up to: {@link #MIN_ISOTOPE_FTS} (change 154), or 1 - the tank not left empty,
     * change 151 - once the refuels short of them and {@link #USE_YEARS} of flying no longer fit before the end (change 156, the user's answer
     * of 2026-11-09 "Tak, pomijaj": seed 131 fix139 P0 made its GW in Y78 and spent Y79-Y81 on the 3 refuels, then stood to the end, 4 VP below
     * the game where it flew home and to a Colony instead). One refuel a Turn, one isotope FT each.
     */
    public static int isotopeTarget(GameState g, Stack r) {
        if (com.hf4all.game.bot.FuelPump.freeGw(r)) return afterburns(r) ? 1 : 0; // change 161: it burns nothing; change 165: its afterburn does
        double have = com.hf4all.game.bot.FuelPump.isotopes(r);
        int refuels = (int) Math.ceil(Math.max(0, MIN_ISOTOPE_FTS - have) - 1e-9);
        int left = g.config.cycles * 12 - g.year;
        return left < refuels + USE_YEARS ? 1 : MIN_ISOTOPE_FTS;
    }

    /**
     * The grade the Rocket flies on (change 153, the user's rule of 2026-11-09: "bot decyduje się, że ma sprawny GW thruster i nie będzie
     * zużywał wody tak długo jak może tylko latał na IF"): "isotope" with an Operational GW aboard and isotopes to burn - the Rocket is
     * committed to the GW, its water stays FTs; "water" with a GW aboard that cannot fly yet and water to burn - the isotopes stay FTs for
     * it; null otherwise (the tank as it is). {@link com.hf4all.game.bot.FuelPump} moves the fuel accordingly.
     */
    public static String flyGrade(GameState g, int me) {
        Stack s = g.players.get(me).stacks.rocket;
        if (s == null || !com.hf4all.game.bot.FuelPump.hasGw(s)) return null;
        if (operational(g, me) && com.hf4all.game.bot.FuelPump.isotopes(s) > 1e-9 && gwLiftsOff(g, me, s)) return "isotope";
        boolean water = com.hf4all.game.bot.FuelPump.hasWater(s) || RocketKit.sellsFuel(g.players.get(me), s.node); // water aboard, or bought here
        if (water && com.hf4all.game.bot.FuelPump.isotopes(s) > 1e-9) return "water";
        return null;
    }

    /**
     * Change 161 (gw-tw-02): can the Rocket's GW lift off where the Rocket stands (H6a: net thrust, with its afterburn, above the Site's Size; any
     * Space but a Site)? The commitment to the GW ({@link #flyGrade} "isotope": only the GW and the engines that burn nothing fly) stranded a ship it
     * cannot lift: seed 131 (loop g04) P0, the Levitated Dipole 6Li-H Fusion (net 1) on Dione (Size 6) at its own Factory Y52-Y84, the De Laval
     * Nozzle (net 8) and the Crew (net 13) beside it never priced, "no engine of the leg can lift off 644", the next kit waiting in the Hand.
     */
    static boolean gwLiftsOff(GameState g, int me, Stack s) {
        com.hf4all.game.data.GameMap.Node n = GameData.get().map.node(s.node);
        if (n == null || !n.isSite() || n.size <= 0) return true;
        // Change 166: the stack as it flies on isotopes (the pump sheds the water FTs above the F2a Dry Mass limit, FuelPump.overweightFts)
        GameState c = com.hf4all.game.bot.FuelPump.pumped(g, me, "rocket", "isotope");
        if (c.current != me) c = com.hf4all.game.bot.Sim.asCurrent(c, me);
        s = c.players.get(me).stacks.rocket;
        for (com.hf4all.game.engine.Movement.Plan pl : com.hf4all.game.engine.Movement.thrustOptions(c, null, "rocket")) {
            if (!pl.ok || pl.idx < 0 || pl.idx >= s.cards.size() || !Isotope.isGw(s.cards.get(pl.idx))) continue;
            int net = pl.net + (pl.canAfterburn && pl.afterburnGain != null ? pl.afterburnGain : pl.canAfterburn ? 1 : 0);
            if (net > n.size) return true;
        }
        return false;
    }

    /**
     * Change 165 (gw-tw-05): a GW/TW of the stack with an afterburn (1C1, F4c: on isotope Fuel only). A free TW still needs an isotope for it:
     * seed 92919 (loop g21) P0's Solem Medusa Tugged Orion (thrust 9 at 0 per Burn, +3 afterburn) stood on Titan (Size 9) on water Y59-Y84 -
     * net 7 without the afterburn, 10 with it - while its isotope stage read done.
     */
    static boolean afterburns(Stack s) {
        for (CardInst c : s.cards) {
            if (c.crew != null || !Isotope.isGw(c)) continue;
            com.hf4all.game.data.CardDb.Thrust t = Cards.stats(c).thrust;
            if (t != null && t.ab != null && t.ab > 0) return true;
        }
        return false;
    }

    /** Is the GW Operational in its stack (its supports and Therms, in the stack's zone)? */
    /**
     * Change 259 (gw-tw-09, B043): the "operational" stage is priced by what the GW still lacks ({@link #opShare}), the next support aboard
     * ({@link #fixTurns}) taking at most half of it off. Before, only the next support counted: seed 3327 (loop g37) P1 Y42-Y64, the
     * Amat-catalyzed Fission-fusion needs an exotic reactor and a radiator; the Lyman Alpha Trap (exotic) stood on the Home Bernal beside it,
     * but with it aboard no next support was left to bring (the radiator still to research), the stage read 3.5 instead of 1.7, every
     * transfer scored gw-rocket -0.10..-0.12, and the GW stood Non-operational 32 years.
     */
    static final double OP_NEXT_SHARE = 0.5;

    /** What our GW lacks where its stack stands over what it lacks alone ({@link #lack}): 1 with nothing aboard, 0 Operational. */
    double opShare(GameState g, int me) {
        String k = gwStack(g, me);
        if (k == null) return 1;
        Stack s = g.players.get(me).stacks.get(k);
        String zone = GameData.get().map.zoneOf(s.node);
        int now = lack(s.cards, zone);
        if (now == 0) return 0;
        CardInst gw = null;
        for (CardInst c : s.cards) if (Isotope.isGw(c)) gw = c;
        int alone = gw == null ? Integer.MAX_VALUE : lack(List.of(gw), zone);
        if (now == Integer.MAX_VALUE || alone <= 0 || alone == Integer.MAX_VALUE) return 1;
        return Math.min(1, (double) now / alone);
    }

    /** Our GW in space is promoted: its Purple-Side TW (change 257). */
    public static boolean promotedTw(GameState g, int me) {
        String k = gwStack(g, me);
        if (k == null) return false;
        for (CardInst c : g.players.get(me).stacks.get(k).cards) if (Isotope.isGw(c) && "p".equals(c.side)) return true;
        return false;
    }

    public static boolean operational(GameState g, int me) {
        String k = gwStack(g, me);
        if (k == null) return false;
        Stack s = g.players.get(me).stacks.get(k);
        return lack(s.cards, GameData.get().map.zoneOf(s.node)) == 0;
    }

    /**
     * GT-13 / GT-15 (gw-to-tw): the first Belt Roll of {@code risks} (from index {@code from} on) that may take a card our Operational GW / TW
     * needs in {@code g} - the GW itself or a card without which it lacks more ({@link #lack}) - with at least {@code limit} probability, as
     * "label p=..: card"; null when none, or when our GW is not Operational in {@code g}.
     */
    public static String beltTakes(GameState g, int me, List<com.hf4all.game.model.SimHooks.RiskEntry> risks, int from, double limit) {
        if (risks == null || limit <= 0) return null;
        Set<String> needed = neededNames(g, me);
        if (needed.isEmpty()) return null;
        for (int i = Math.max(0, from); i < risks.size(); i++) {
            com.hf4all.game.model.SimHooks.RiskEntry r = risks.get(i);
            if (r.label() == null || !r.label().startsWith("Belt Roll") || r.pFail() < limit || r.what() == null) continue;
            for (String name : r.what().split(", ")) if (needed.contains(name)) return String.format(java.util.Locale.ROOT, "%s p=%.2f: %s", r.label(), r.pFail(), name);
        }
        return null;
    }

    /** The names of the cards our Operational GW / TW needs in {@code g}: the GW and every card without which it lacks more; empty when not Operational. */
    public static Set<String> neededNames(GameState g, int me) {
        String key = gwStack(g, me);
        if (key == null || !operational(g, me)) return Set.of();
        Stack s = g.players.get(me).stacks.get(key);
        String zone = GameData.get().map.zoneOf(s.node);
        Set<String> needed = new java.util.HashSet<>();
        for (CardInst c : s.cards) {
            if (c.crew != null) continue;
            if (Isotope.isGw(c)) { needed.add(Cards.stats(c).name); continue; }
            List<CardInst> rest = new ArrayList<>(s.cards);
            rest.remove(c);
            if (lack(rest, zone) > 0) needed.add(Cards.stats(c).name);
        }
        return needed;
    }

    /**
     * One way to bring a support aboard the GW's stack: {@code et} a Hand card made at our Factory {@code site} on its Black-Side, {@code boost} a
     * Hand card boosted into the Rocket at the Bank, {@code transfer} a card ({@code uid}) of our stack {@code from} standing with the GW.
     */
    record Fix(String kind, String card, String site, String from, List<Integer> uids) {}

    /** The supports of ours that lower what the GW lacks ({@link #lack}), one card at a time, each with every way it can come aboard. */
    List<Fix> fixes(GameState g, int me, String key) {
        Player p = g.players.get(me);
        Stack s = p.stacks.get(key);
        List<Fix> out = new ArrayList<>();
        if (s == null) return out;
        String zone = GameData.get().map.zoneOf(s.node);
        int now = lack(s.cards, zone);
        if (now == 0) return out;
        Set<String> bernal = BernalKit.reserved(g, me);
        for (String id : p.hand) {
            if (Contracts.isContract(id) || !SupportChainGoal.SUPPORTS.contains(GameData.get().cards.deckOf(id)) || bernal.contains(id)) continue;
            List<String> makers = new ArrayList<>();
            if (GameData.get().cards.def(id).b != null) for (String site : FreighterGoal.factories(g, me)) if (Operations.etMatches(g, p, site, id)) makers.add(site);
            if (!makers.isEmpty() && helps(s.cards, CardInst.patent(id, "b", 728500), zone, now)) for (String site : makers) out.add(new Fix("et", id, site, null, List.of()));
            if ("rocket".equals(key) && helps(s.cards, CardInst.patent(id, "w", 728501), zone, now)) out.add(new Fix("boost", id, null, null, List.of()));
        }
        for (String k : StateOps.STACKS) {
            Stack o = p.stacks.get(k);
            if (k.equals(key) || o == null) continue;
            boolean with = s.node.equals(o.node);
            // FW-11: an Outpost of ours elsewhere too - a support ET-produced into it at a Factory the Rocket was not on (the user's scenario 2); out1 also pulls Rocket carrying supports
            boolean far = ("rocket".equals(key) && (BernalStack.isKey(k) || (params.projects.gw.enabled && isOutpost(k))))
                    || (isOutpost(key) && "rocket".equals(k));
            if (!with && !far) continue; // change 164: the Rocket flies to a Bernal of ours for its supports
            String at = with ? zone : GameData.get().map.zoneOf(o.node);
            int base = lack(s.cards, at);
            if (base == 0) continue;
            Set<Integer> kept = with ? Set.of() : bernalChain(o);
            boolean single = false;
            for (CardInst c : o.cards)
                if (transferable(c) && !kept.contains(c.uid) && helps(s.cards, c, at, base)) { out.add(new Fix("transfer", c.id, null, k, List.of(c.uid))); single = true; }
            if (!single) { Fix set = chainFix(s.cards, o, k, at, base, bernalChain(o)); if (set != null) out.add(set); }
        }
        return out;
    }

    private static boolean transferable(CardInst c) {
        return c.crew == null && c.uid != null && SupportChainGoal.SUPPORTS.contains(GameData.get().cards.deckOf(c.id)) && !Contracts.isContractCard(c);
    }

    /**
     * Change 164 (gw-tw-04): the supports of stack {@code o} that make the GW Operational only together - the cards of its support chain
     * among all of {@code o}'s supports, plus {@code o}'s radiators until the chain's Therms are met. Seed 95254 (loop g14) P1: the Dense Plasma
     * H-B Focus Fusion needs a pulsed generator; the In-core Thermionic on the Home Bernal gives one but needs a burst reactor, the D-T Gun
     * Fusion beside it gives one but needs a pulsed generator (J1e) - no single card lowered what the GW lacks, the pair was never sought, and
     * the GW stood Non-operational Y58-Y84 (promoted to a Non-operational TW in Y80).
     */
    static Fix chainFix(List<CardInst> cards, Stack o, String k, String zone, int now, Set<Integer> kept) {
        List<CardInst> pool = new ArrayList<>();
        for (CardInst c : o.cards) if (transferable(c) && !kept.contains(c.uid)) pool.add(c);
        if (pool.isEmpty()) return null;
        List<CardInst> all = new ArrayList<>(cards);
        all.addAll(pool);
        int gi = -1;
        for (int j = 0; j < cards.size(); j++) if (Isotope.isGw(cards.get(j))) gi = j;
        if (gi < 0) return null;
        Cards.Analysis an = Cards.analyze(all, zone);
        if (!an.supported[gi]) return null;
        List<CardInst> take = new ArrayList<>();
        for (int j : Cards.chain(an, gi, null)) if (j >= cards.size()) take.add(all.get(j));
        List<CardInst> rads = new ArrayList<>();
        for (CardInst c : pool) if ("radiator".equals(Cards.stats(c).deck) && !take.contains(c)) rads.add(c);
        rads.sort((a, b) -> Integer.compare(therms(b), therms(a)));
        List<CardInst> with = new ArrayList<>(cards);
        with.addAll(take);
        int best = lack(all, zone);
        for (CardInst r : rads) {
            if (lack(with, zone) <= best) break;
            take.add(r);
            with.add(r);
        }
        if (take.isEmpty() || lack(with, zone) >= now) return null;
        List<Integer> uids = new ArrayList<>();
        for (CardInst c : take) uids.add(c.uid);
        return new Fix("transfer", take.get(0).id, null, k, uids);
    }

    /** The cards of an Operational Bernal's own support chain in its stack: they stay with it (the Bernal's goals own them). */
    static Set<Integer> bernalChain(Stack o) {
        Set<Integer> out = new java.util.HashSet<>();
        Cards.Analysis an = Cards.analyze(o.cards, GameData.get().map.zoneOf(o.node));
        for (int i = 0; i < o.cards.size(); i++) {
            if (!"bernal".equals(an.st.get(i).deck) || !an.supported[i]) continue;
            for (int j : Cards.chain(an, i, null)) if (o.cards.get(j).uid != null) out.add(o.cards.get(j).uid);
        }
        return out;
    }

    /**
     * The cards of the Operational GW/TW chains in stack {@code o} (the thruster and its supports): they fly the GW path (this goal and the
     * promotions own them). Change 195 (gw-tw-06, seed 95254 loop g25 P0 Y66): the factory kit waiting for a ship wrote off its D-T Gun Fusion
     * and Rankine Multiphase from the Rocket - the supports of the TW Crossfire H-B Focus Fusion promoted the year before; the TW was
     * non-Operational from Y67 and the Rocket never moved again.
     */
    public static Set<Integer> gwChain(Stack o) {
        Set<Integer> out = new java.util.HashSet<>();
        if (o == null || o.cards.stream().noneMatch(Isotope::isGw)) return out;
        Cards.Analysis an = Cards.analyze(o.cards, GameData.get().map.zoneOf(o.node));
        for (int i = 0; i < o.cards.size(); i++) {
            if (!Isotope.isGw(o.cards.get(i)) || !an.supported[i]) continue;
            for (int j : Cards.chain(an, i, null)) if (o.cards.get(j).uid != null) out.add(o.cards.get(j).uid);
        }
        return out;
    }

    /**
     * The Hand's supports to boost into the Rocket at the Bank for {@code gw}'s TW Purple-Side (the chain it needs once promoted), each one that
     * shortens what the TW would lack in the Rocket in {@code zone}; empty when the Rocket is away from the Bank or the TW would lack nothing.
     * Change 228 (gw-tw-08, seed 3327 loop g37 P1 Y60-Y84, B025): the Rocket left the Bank with the Amat-catalyzed GW (exotic reactor, never
     * found) for its promotion at Friederike, the Flywheel Compulsator - the pulsed generator its TW Amat-initiated needs - stayed in the Hand;
     * promoted in Y64 the TW (thrust 8 at 0 per Burn) stood there non-Operational to the end, nothing could bring the generator out.
     */
    public static List<String> twAlong(GameState g, int me, CardInst gw, String zone) {
        List<String> out = new ArrayList<>();
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        if (r == null || gw == null || gw.uid == null || !StateOps.bankNode(p).equals(r.node)) return out;
        List<CardInst> asTw = new ArrayList<>();
        for (CardInst c : r.cards) asTw.add(gw.uid.equals(c.uid) ? CardInst.patent(c.id, "p", c.uid) : c);
        int now = lack(asTw, zone);
        if (now == 0 || now == Integer.MAX_VALUE) return out;
        Set<String> bernal = BernalKit.reserved(g, me);
        for (String id : p.hand) {
            if (Contracts.isContract(id) || !SupportChainGoal.SUPPORTS.contains(GameData.get().cards.deckOf(id)) || bernal.contains(id)) continue;
            if (helps(asTw, CardInst.patent(id, "w", 728502), zone, now)) out.add(id);
        }
        return out;
    }

    private static int therms(CardInst c) { Integer t = Cards.stats(c).therms; return t == null ? 0 : t; }

    private static boolean helps(List<CardInst> cards, CardInst add, String zone, int now) {
        List<CardInst> with = new ArrayList<>(cards);
        with.add(add);
        return lack(with, zone) < now;
    }

    /** Can this fix be done where the GW's stack stands now: at the Factory (ET), at the Bank (boost), with the stack (transfer)? */
    private static boolean here(GameState g, int me, String key, Fix f) {
        Player p = g.players.get(me);
        Stack s = p.stacks.get(key);
        return switch (f.kind()) {
            case "et" -> s.node.equals(f.site());
            case "boost" -> StateOps.atBank(p, s.node);
            default -> p.stacks.get(f.from()) != null && s.node.equals(p.stacks.get(f.from()).node);
        };
    }

    /** The Turns to the next support aboard: 1 with a fix where the stack stands, else the Rocket's trip to a Factory that makes one or to the Bank + 1. */
    private double fixTurns(GameState g, int me) {
        String key = gwStack(g, me);
        if (key == null) return Double.POSITIVE_INFINITY;
        List<Fix> fx = fixes(g, me, key);
        if (fx.isEmpty()) return Double.POSITIVE_INFINITY;
        for (Fix f : fx) if (here(g, me, key, f)) return cur.turns(1);
        if (isOutpost(key)) {
            double ft = fetchTurns(g, me, key);
            return Double.isFinite(ft) ? ft + cur.turns(1) : Double.POSITIVE_INFINITY; // change 318: the Rocket takes it over first, then its supports
        }
        if (!"rocket".equals(key)) return Double.POSITIVE_INFINITY;
        Trip t = trip(g, me, fixPlaces(g, me, fx));
        return t == null ? Double.POSITIVE_INFINITY : t.turns() + cur.turns(1);
    }

    /** Where the Rocket takes a support aboard: the Factories that make one, and the Bank for one boosted. */
    static List<String> fixPlaces(GameState g, int me, List<Fix> fx) {
        List<String> out = new ArrayList<>();
        for (Fix f : fx) {
            Stack from = f.from() == null ? null : g.players.get(me).stacks.get(f.from());
            String at = "et".equals(f.kind()) ? f.site() : "boost".equals(f.kind()) ? StateOps.bankNode(g.players.get(me)) : from != null ? from.node : null;
            if (at != null && !out.contains(at)) out.add(at);
        }
        return out;
    }

    /** The asks that bring the GW's supports aboard ({@link #fixes}): the fix where its stack stands, else the Rocket's flight to one. */
    private List<Boost> supportAsks(GameState g, int me, String key, String name) {
        List<Boost> out = new ArrayList<>();
        List<Fix> fx = fixes(g, me, key);
        boolean any = false;
        Player p = g.players.get(me);
        for (Fix f : fx) {
            if (!here(g, me, key, f)) continue;
            any = true;
            String sname = GameData.get().cards.def(f.card()).front().name;
            switch (f.kind()) {
                case "et" -> out.add(Asks.to(this, params, EtProduceLeaf.NAME, Map.of("site", f.site(), "card", f.card(), "into", key), "ET-produce " + Cards.sideStats(f.card(), "b").name + " into the " + key + " for " + name));
                case "boost" -> out.add(Asks.to(this, params, BoostLeaf.NAME, BoostLeaf.args(List.of(f.card()), BernalStack.hasHome(p) ? "home" : "leo", key), "boost " + sname + " into the " + key + " for " + name));
                default -> out.add(Asks.transfer(this, params, f.from(), key, f.uids(), (f.uids().size() > 1 ? f.uids().size() + " supports (" + sname + ", ...)" : sname) + " aboard the " + key + " for " + name));
            }
        }
        // FW-11 (the user's scenario 2, 2026-11-14): a support made only at a Factory where the GW's stack is not is ET-produced there into a new
        // Outpost at once - no ship needed (1A2a), the card safe on the map - and fetched by the Rocket then (the Outpost above). scn2: the
        // reactor's Black-Side only at Io: Gish Bar Mons, the Rocket at Ganymede; the flight there lost to the next Factory every Turn, 12 years.
        if (!any && params.projects.gw.enabled && com.hf4all.game.engine.FreighterStack.freeOutpostKey(p) != null && g.turn.op == null) {
            Stack gs = p.stacks.get(key);
            for (Fix f : fx) {
                if (!"et".equals(f.kind()) || gs == null || f.site().equals(gs.node)) continue;
                out.add(Asks.to(this, params, EtProduceLeaf.NAME, Map.of("site", f.site(), "card", f.card()), "ET-produce " + Cards.sideStats(f.card(), "b").name
                        + " into an Outpost at " + GameData.get().map.name(f.site()) + " for " + name));
                break;
            }
        }
        if (any || !"rocket".equals(key) || fx.isEmpty() || StateOps.hasMoved(g, "rocket")) return out;
        Trip t = trip(g, me, fixPlaces(g, me, fx));
        Boost a = t == null || t.route() == null ? null : tripAsk(g, t, "the Rocket to " + GameData.get().map.name(t.site()) + " for the supports of " + name);
        if (a != null) out.add(a);
        return out;
    }

    /* ---------------------------------------------------------------- change 318: the GW made into an Outpost, taken over by the Rocket */

    public static boolean isOutpost(String key) { return key != null && key.startsWith("out"); }

    /**
     * Change 318 (gw-tw-17; the Factory -> made-GW gap, median 4.5 years in rounds 20-31): the maker at which to ET-produce the Hand GW into a new
     * Outpost - an ET production needs no ship at the Factory (1A2a) - while the Rocket does not stand on a maker (there it takes it aboard)
     * and an Outpost chit is free; null otherwise. Seed 80012 (loop g71) P1 Y46-Y76: the maker #365 stood from Y46, the only Rocket flew the
     * kit with 4-10 fuel steps, no trip to #365 was found, so nothing was asked and the GW came in Y76. The idea is the framework session's
     * FW-03 (claude/framework-ab), here without its project layer.
     */
    String outpostMaker(GameState g, int me, String hand, Trip t) {
        if (hand == null || (t != null && t.route() == null)) return null;
        if (com.hf4all.game.engine.FreighterStack.freeOutpostKey(g.players.get(me)) == null) return null;
        List<String> m = makers(g, me, hand);
        return m.isEmpty() ? null : m.get(0);
    }

    /** Change 318: the Rocket to the Outpost with the GW; there the Outpost takes over the Rocket ({@code ship-swap}). */
    private List<Boost> fetchAsks(GameState g, int me, String key, CardInst gw) {
        List<Boost> out = new ArrayList<>();
        Player p = g.players.get(me);
        Stack o = p.stacks.get(key), r = p.stacks.rocket;
        if (o == null) return out;
        String name = Cards.stats(gw).name;
        if (r == null) {
            if (operational(g, me) || o.cards.stream().anyMatch(c -> c.crew != null))
                out.add(Asks.to(this, params, com.hf4all.game.bot.goals.leaf.ShipSwapLeaf.NAME, Map.of("out", key), "the GW in the " + key + " takes over the Rocket"));
            return out;
        }
        if (r.node.equals(o.node)) {
            out.add(Asks.to(this, params, com.hf4all.game.bot.goals.leaf.ShipSwapLeaf.NAME, Map.of("out", key), "the GW in the " + key + " takes over the Rocket"));
            return out;
        }
        Trip t = trip(g, me, List.of(o.node));
        Boost a = t == null || t.route() == null ? null : tripAsk(g, t, "the Rocket to " + GameData.get().map.name(t.site()) + " to take over " + name);
        if (a != null) out.add(a);
        else if (t == null && params.projects.gw.enabled) out.add(Asks.refuel(this, params, "rocket", Map.of(), "fuel for the way to take over " + name)); // FW-07: no way there on this fuel
        return out;
    }

    /** Change 318: the Turns until the Rocket takes over the Outpost with the GW (its trip there and the swap), infinite with no trip. */
    private double fetchTurns(GameState g, int me, String key) {
        Stack o = g.players.get(me).stacks.get(key);
        if (o == null) return Double.POSITIVE_INFINITY;
        Trip t = trip(g, me, List.of(o.node));
        return t == null ? Double.POSITIVE_INFINITY : t.turns() + cur.turns(1);
    }

    /**
     * FW-07: the Hand GW's supports the Rocket can take aboard where it stands now (a card of a stack beside it, a Hand card boosted at the
     * Bank), read with the GW put into the Rocket on its Black-Side - so the Rocket passing the Bank brings them along before the maker.
     * g82 P1 Y48 (the project plan of the GW): the Rocket at the Bank in Y50, the GW's support in the Home Bernal there, fetched only
     * after the GW, 14 Turns later.
     */
    private List<Boost> preSupportAsks(GameState g, int me, String hand, String name) {
        List<Boost> out = new ArrayList<>();
        Player p = g.players.get(me);
        if (p.stacks.rocket == null) return out;
        GameState c = com.hf4all.game.bot.Sim.copy(g);
        Player cp = c.players.get(me);
        cp.hand.remove(hand);
        cp.stacks.rocket.cards.add(CardInst.patent(hand, "b", 728513));
        RocketKit.syncDryJettison(cp); // FW-17
        List<Fix> fx = fixes(c, me, "rocket");
        boolean any = false;
        for (Fix f : fx) if (here(c, me, "rocket", f) && !"et".equals(f.kind())) any = true;
        if (!any && !fx.isEmpty() && !StateOps.hasMoved(g, "rocket")) { // none where it stands: the flight to the nearest, before the maker
            List<String> places = new ArrayList<>(fixPlaces(c, me, fx));
            places.removeAll(makers(g, me, hand)); // an ET production of a support at the maker comes with the GW's own
            Trip t = places.isEmpty() ? null : trip(c, me, places);
            if (t != null && t.route() != null)
                out.add(Asks.flight(this, params, "rocket", t.site(), null, planOf(t), "the Rocket to " + GameData.get().map.name(t.site()) + " for the supports of " + name + " (before it is made)"));
        }
        for (Fix f : fx) {
            if (!here(c, me, "rocket", f)) continue;
            String sname = GameData.get().cards.def(f.card()).front().name;
            if ("boost".equals(f.kind()))
                out.add(Asks.to(this, params, BoostLeaf.NAME, BoostLeaf.args(List.of(f.card()), BernalStack.hasHome(p) ? "home" : "leo", "rocket"), "boost " + sname + " into the Rocket for " + name));
            else if ("transfer".equals(f.kind()))
                out.add(Asks.transfer(this, params, f.from(), "rocket", f.uids(), sname + " aboard the Rocket for " + name));
        }
        return out;
    }

    /* ---------------------------------------------------------------- FW-02: the GW project (GwProject) */

    Trip tripTo(GameState g, int me, List<String> sites) { return trip(g, me, sites); }
    /** GT-04: {@link #tripTo} with {@code spare} of the route's fuel loaded on top at the Bank. */
    Trip tripTo(GameState g, int me, List<String> sites, double spare) { return trip(g, me, sites, spare); }
    boolean strandsAt(GameState g, int me, Trip t) { return strandsAtMaker(g, me, t); }
    boolean isHere(GameState g, int me, String key, Fix f) { return here(g, me, key, f); }
    /** A Hand support that brings the GW nearer to Operational. */
    boolean supportInHand(GameState g, int me) {
        for (String id : g.players.get(me).hand) if (supportHelps(g, me, id)) return true;
        return false;
    }
    /** The GW project's ETA (FW-02). */
    public GwProject.Eta eta(GameState g, int me) { return GwProject.eta(this, g, me, params, ctx); }

    @Override public String status(GameState g, int me) {
        String h = gwInHand(g, me), k = gwStack(g, me);
        return (params.projects.enabled && params.projects.gw.enabled ? eta(g, me).line() + "; " : "") + "left " + stagesLeft(g, me) + (h != null ? ", " + GameData.get().cards.def(h).front().name + " in the Hand, made at " + makers(g, me, h) : "")
                + (k != null ? ", GW in the " + k + ", iso-standard " + g.players.get(me).isoStd : "");
    }

    /**
     * A GW card of ours in the Hand that a Factory of ours makes is worth its two stages ({@code 10 x} the distance it saves). Change 123: with
     * no such Factory yet, the first GW card of the Hand is still worth its card stage while {@code gwRocket.holdYears} or more years are left -
     * a Factory of its type may still come (seed 75 fix117, P1 Y55: Amat-catalyzed Fission-fusion, an S-type GW, sold as spare for 3 Aquas with
     * only a V Factory; the S Factory at Flora came in Y59, the next GW card in Y72, made only in Y75).
     */
    @Override public double cardValue(GameState g, int me, String cardId) {
        if (!Contracts.isContract(cardId) && StateOps.hasModule(g, "m1") && SupportChainGoal.SUPPORTS.contains(GameData.get().cards.deckOf(cardId)))
            return supportHelps(g, me, cardId) ? cur.vp(params.gwRocket.stage("operational")) : 0;
        if (Contracts.isContract(cardId) || !Isotope.DECK.equals(GameData.get().cards.deckOf(cardId)) || !StateOps.hasModule(g, "m1")) return 0;
        if (gwStack(g, me) != null) return 0;
        if (makers(g, me, cardId).isEmpty())
            return cardId.equals(gwInHand(g, me)) && !toSell(g, me, cardId) && (g.config.cycles * 12 - g.year >= params.gwRocket.holdYears || plannedFor(g, me, cardId)) ? cur.vp(params.gwRocket.stage("card")) : 0;
        return 10 * cur.vp(params.gwRocket.stage("made") + params.gwRocket.stage("operational") + params.gwRocket.stage("isotopes"));
    }

    /** The ask of a Factory of {@code type} for the GW (change 160): {@code gw=yes} makes the type the network's first wish ({@link FactoryNetworkGoal#wantedType}). */
    private Boost factoryAsk(String type, String label) {
        return Asks.to(this, params, FactoryNetworkGoal.ID, Map.of("type", type, FactoryNetworkGoal.GW_ASK, "yes"), label);
    }

    /**
     * Change 160: a Hand support that lowers what our GW lacks ({@link #lack}) - the GW in its stack (on the stack's cards, in its zone), or the
     * Hand GW on its own Black-Side (in the Bank's zone) - on its White-Side or Black-Side. Seed 131 (loop g01) P1 sold the Mini-Mag RF Paul Trap,
     * the exotic reactor its Amat-catalyzed Fission-fusion needs, in Y48 and Y62 as a spare card; the GW then stood Non-operational Y64-Y74.
     */
    /**
     * Change 260 (gw-tw-09; the user's rule of 2026-11-11, an advanced goal hard-blocks the sale of what it needs): once our GW is made (in
     * space, a TW too), the Hand supports without which the Hand's whole set brings it less far ({@link #lack}, each on its White-Side or on its
     * Black-Side where a Factory of ours makes it) are held - one card alone may lower nothing (a radiator before the generator it cools).
     * Seed 3327 (loop g37 replay r37d) P1 Y66-Y71: the TW Amat-initiated H-B Magnetic-inertial non-Operational on Friederike, the radiators
     * Bubble Membrane and Microtube Array sold from the Hand as spare.
     */
    @Override public Set<String> reservedCards(GameState g, int me) {
        String key = gwStack(g, me);
        if (!StateOps.hasModule(g, "m1")) return Set.of();
        if (key == null) return handGwHeld(g, me);
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        Object mk = List.of("gwHeld", RocketKit.stateKey(g, me), List.copyOf(g.players.get(me).hand));
        if (m != null && m.get(mk) instanceof Set<?> v) { @SuppressWarnings("unchecked") Set<String> sv = (Set<String>) v; return sv; }
        Player p = g.players.get(me);
        Stack s = p.stacks.get(key);
        String zone = GameData.get().map.zoneOf(s.node);
        Set<String> out = new java.util.HashSet<>();
        if (lack(s.cards, zone) > 0) {
            Set<String> bernal = BernalKit.reserved(g, me);
            List<CardInst> hand = new ArrayList<>();
            for (int i = 0; i < p.hand.size(); i++) {
                String id = p.hand.get(i);
                if (Contracts.isContract(id) || !SupportChainGoal.SUPPORTS.contains(GameData.get().cards.deckOf(id)) || bernal.contains(id)) continue;
                hand.add(CardInst.patent(id, "w", 720000 + i)); // the Hand uids SupportChainGoal.fielded reads
            }
            CardInst gw = null;
            for (CardInst c : s.cards) if (Isotope.isGw(c)) gw = c;
            hand = SupportChainGoal.fielded(g, me, gw, hand, zone);
            List<CardInst> all = new ArrayList<>(s.cards);
            all.addAll(hand);
            int full = lack(all, zone);
            for (CardInst h : hand) {
                List<CardInst> less = new ArrayList<>(all);
                less.remove(h);
                if (lack(less, zone) > full) out.add(h.id);
            }
        }
        if (m != null) m.put(mk, out);
        return out;
    }

    /**
     * FW-29 (the user's rule of 2026-11-11, an advanced goal hard-blocks the sale of what it needs): our GW card in the Hand, before it is made,
     * is held once the project is far along - a Factory of ours makes it already, or the kit of the Factory that makes it is on its way
     * ({@link GwProject#kitOnItsWay}). Seed g108 (fw27c, from Y30) P0 Y48: the V kit for the Levitated Dipole 6Li-H Fusion 18 Turns out, 8
     * Aquas short of its boost; the no-income sale took the Dipole (gw-rocket -0.045 against eta:next-factory +0.053), the V Factory stood
     * at Vesta from Y58 and the GW, cycled up again, was made only in Y69.
     */
    Set<String> handGwHeld(GameState g, int me) {
        String h = gwInHand(g, me);
        if (h == null) return Set.of();
        if (!makers(g, me, h).isEmpty() || GwProject.kitOnItsWay(g, me, ctx, h)) return Set.of(h);
        return Set.of();
    }

    /**
     * Change 265 (gw-tw-10; the user's rule of 2026-11-11, an advanced goal hard-blocks what it needs): the stack supports (uids) at the place of
     * our GW - where it stands, or, still in the Hand, at each Factory of ours that makes it - without which those cards bring it less far
     * ({@link #lack}), on its own side and, still to be promoted, as its Purple-Side TW. A Bernal's own support chain stays the Bernal's. No
     * write-off takes them ({@code WriteOffLeaf}). Seed 1451 (loop g69) P1 Y56: the Factory built at Phoebe was to make the Dense Plasma H-B
     * Focus Fusion; the dead Rocket written off there the same Turn sent its Penning Trap and Cermet NERVA Fission to the Hand, and the TW
     * Crossfire H-B Focus Fusion promoted Y58 stood without a reactor to the end (only a Hand pulsed generator, made there on its Black-Side,
     * with one of those reactors, works it).
     */
    @Override public Set<Integer> reservedUids(GameState g, int me) {
        if (!StateOps.hasModule(g, "m1")) return Set.of();
        Player p = g.players.get(me);
        String key = gwStack(g, me);
        String hand = key == null ? gwInHand(g, me) : null;
        if (key == null && hand == null) return Set.of();
        // GT-24: the marooned GW Rocket waits for nothing - its stages are lost already (change 165), its cards are stuck-ship's write-off
        if ("rocket".equals(key) && StuckShipGoal.gwMarooned(g, me, ctx, p.stacks.rocket, params)) return Set.of();
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        Object mk = List.of("gwHeldUids", RocketKit.stateKey(g, me), List.copyOf(p.hand));
        if (m != null && m.get(mk) instanceof Set<?> v) { @SuppressWarnings("unchecked") Set<Integer> sv = (Set<Integer>) v; return sv; }
        Set<Integer> out = new java.util.HashSet<>();
        List<String> nodes = key != null ? List.of(p.stacks.get(key).node) : makers(g, me, hand);
        for (String node : nodes) {
            String zone = GameData.get().map.zoneOf(node);
            List<CardInst> base = new ArrayList<>(key != null ? p.stacks.get(key).cards : List.of(CardInst.patent(hand, "b", 728520)));
            List<CardInst> pool = new ArrayList<>();
            for (String k : StateOps.STACKS) {
                Stack o = p.stacks.get(k);
                if (o == null || k.equals(key) || !node.equals(o.node)) continue;
                Set<Integer> kept = bernalChain(o);
                for (CardInst c : o.cards) if (transferable(c) && !kept.contains(c.uid)) pool.add(c);
            }
            List<List<CardInst>> sides = new ArrayList<>();
            sides.add(base);
            for (int i = 0; i < base.size(); i++) {
                CardInst c = base.get(i);
                if (Isotope.isGw(c) && c.uid != null && "b".equals(c.side) && com.hf4all.game.engine.Promotion.domeOf(c) != null) {
                    List<CardInst> tw = new ArrayList<>(base);
                    tw.set(i, CardInst.patent(c.id, "p", c.uid));
                    sides.add(tw);
                }
            }
            Set<String> bernal = BernalKit.reserved(g, me);
            List<CardInst> handSup = new ArrayList<>();
            // Change 298 (B053): only the Hand supports a Factory of ours at this node makes there (its Black-Side, ET production) - a White-Side
            // Hand card comes aboard only by a boost at the Bank. Before, the Hand's Lyman Alpha Trap and Solar Stirling read as able to replace the
            // stack's reactor and generator, nothing was held, and stuck-ship's write-off took the Operational Levitated Dipole's whole Rocket
            // (seed 36509 g87 replay z87-E1 Y64, at #94).
            for (int i = 0; i < p.hand.size(); i++) {
                String id = p.hand.get(i);
                if (!Contracts.isContract(id) && SupportChainGoal.SUPPORTS.contains(GameData.get().cards.deckOf(id)) && !bernal.contains(id)
                        && GameData.get().cards.def(id).b != null && g.sites.get(node) != null && g.sites.get(node).factory
                        && g.sites.get(node).claim != null && g.sites.get(node).claim == me && Operations.etMatches(g, p, node, id))
                    handSup.add(CardInst.patent(id, "b", 720000 + i));
            }
            for (List<CardInst> side : sides) {
                CardInst gw = null;
                for (CardInst c : side) if (Isotope.isGw(c)) gw = c;
                // the Hand's supports as the Factory there makes them (Black-Side) - they come aboard later, the stack's must stay
                List<CardInst> own = new ArrayList<>(pool);
                for (CardInst c : side) if (transferable(c)) own.add(c);
                own.addAll(handSup); // on the Black-Side the Factory here makes (change 298)
                List<CardInst> all = new ArrayList<>();
                for (CardInst c : side) if (!transferable(c)) all.add(c);
                all.addAll(own);
                int full = lack(all, zone);
                List<CardInst> bare = new ArrayList<>();
                for (CardInst c : all) if (!transferable(c) || c.uid != null && c.uid >= 720000 && c.uid < 730000) bare.add(c);
                if (full >= lack(bare, zone)) continue; // the stack supports here bring it no closer
                // a minimal set: each stack support dropped while the rest bring it as far (alternatives: one of them stays)
                for (CardInst c : new ArrayList<>(all)) {
                    if (!transferable(c) || c.uid == null || c.uid >= 720000 && c.uid < 730000) continue;
                    List<CardInst> less = new ArrayList<>(all);
                    less.remove(c);
                    if (lack(less, zone) <= full) all = less;
                }
                for (CardInst c : all) if (transferable(c) && c.uid != null && !(c.uid >= 720000 && c.uid < 730000)) out.add(c.uid);
            }
        }
        // Change 298 (B053): the made GW (or TW) card itself - a write-off of its stack sent it back to the Hand
        if (key != null) for (CardInst c : p.stacks.get(key).cards) if (Isotope.isGw(c) && c.uid != null) out.add(c.uid);
        if (m != null) m.put(mk, out);
        return out;
    }

    private static boolean supportHelps(GameState g, int me, String cardId) {
        List<CardInst> cards;
        String zone;
        String key = gwStack(g, me);
        if (key != null) {
            Stack s = g.players.get(me).stacks.get(key);
            cards = s.cards;
            zone = GameData.get().map.zoneOf(s.node);
        } else {
            String hand = gwInHand(g, me);
            if (hand == null || makers(g, me, hand).isEmpty() && gwReachable(g, me)) return false; // change 317: a GW researched to sell needs no supports
            cards = List.of(CardInst.patent(hand, "b", 728510));
            zone = GameData.get().map.zoneOf(StateOps.bankNode(g.players.get(me)));
        }
        int now = lack(cards, zone);
        if (now == 0 || now == Integer.MAX_VALUE) return false;
        if (helps(cards, CardInst.patent(cardId, "w", 728511), zone, now)) return true;
        return GameData.get().cards.def(cardId).b != null && helps(cards, CardInst.patent(cardId, "b", 728512), zone, now);
    }

    /** GT-25b: the Hand card of least value to our goals that no goal holds (not a contract, not a Bernal card), or null. */
    private String leastValued(GameState g, int me) {
        Set<String> held = ctx.reservedCards(g, me);
        String best = null;
        double bv = Double.POSITIVE_INFINITY;
        for (String id : g.players.get(me).hand) {
            if (com.hf4all.game.bot.goals.leaf.AquasLeaf.neverSpare(id) || held.contains(id) || Isotope.DECK.equals(GameData.get().cards.deckOf(id))) continue;
            double v = ctx.cardValue(g, me, id);
            if (v < bv) { bv = v; best = id; }
        }
        return best;
    }

    /** GT-25: the academia limit (I2a: no research with 4+ patents in the Hand) bars a research now. */
    static boolean academiaBars(GameState g, int me) {
        Player p = g.players.get(me);
        return !StateOps.academiaExempt(g, p) && com.hf4all.game.engine.Contracts.patentHand(p) >= 4;
    }

    @Override public List<Boost> boosts(GameState g, int me, GoalContext c) {
        List<Boost> out = new ArrayList<>();
        if (g.current != me || g.move != null || g.pending != null) return out;
        Player p = g.players.get(me);
        String hand = gwInHand(g, me), key = gwStack(g, me);
        if (key == null && (hand == null || toSell(g, me, hand))) { // change 317: a GW researched to sell - the cycle goes on
            if (sellBlocks(g, me, hand)) { // GT-20: the card to sell holds the one GW slot (1A4) - room for one a Factory of ours makes
                String name = GameData.get().cards.def(hand).front().name;
                if (params.projects.gw.freeDiscard || params.projects.gw.cycleRoom) // GT-21: to the bottom of the GW deck as a free action (G6), the research in the same Turn
                    out.add(Asks.to(this, params, com.hf4all.game.bot.goals.leaf.DiscardCardLeaf.NAME, Map.of("card", hand, "free", "yes"),
                            "no Factory of ours makes " + name + ", room for a GW one does"));
                else out.add(Asks.sale(this, params, hand, "sell " + name + ": no Factory of ours makes it, room for a GW one does"));
                return out;
            }
            boolean skipTop = domeSkipsTop(g, me, params, ctx); // GT-16: a top we make but cannot promote, a card further down we can
            if (!skipTop && GoodRocketGoal.gwUsable(g, me)) out.add(Asks.to(this, params, GoodRocketGoal.NAME, Map.of("gw", "yes"), "a GW thruster"));
            else if (skipTop) {
                String top = g.decks.get(Isotope.DECK).get(0);
                out.add(Asks.to(this, params, com.hf4all.game.bot.goals.leaf.AcquireCardLeaf.NAME, Map.of("deck", Isotope.DECK, "cycle", "yes"),
                        "cycle the GW deck (research " + GameData.get().cards.def(top).front().name + " to sell) toward a GW we make and promote"));
            } else if (plannedTop(g, me)) { // change 146: the top is made by the Factory we are on the way to
                String top = g.decks.get(Isotope.DECK).get(0);
                out.add(Asks.to(this, params, com.hf4all.game.bot.goals.leaf.AcquireCardLeaf.NAME, Map.of("deck", Isotope.DECK, "card", top),
                        "research " + GameData.get().cards.def(top).front().name + " for the Factory on the way"));
            } else if (gwReachable(g, me) || reachableFor(g, plannedTypes(g, me))) { // change 116: the top is made by no Factory of ours, a card further down is
                String top = g.decks.get(Isotope.DECK).get(0);
                out.add(Asks.to(this, params, com.hf4all.game.bot.goals.leaf.AcquireCardLeaf.NAME, Map.of("deck", Isotope.DECK, "cycle", "yes"),
                        "cycle the GW deck (research " + GameData.get().cards.def(top).front().name + " to sell) toward a GW our Factory makes"));
            }
            // GT-25: the academia limit (I2a) bars the GW deck's research - a spare card (a miss's bonus support) to the bottom of its deck for free (G6)
            // GT-25b: with no spare card (every Hand card valued by some goal) the least valued one no goal holds, as many as the limit needs -
            // the planner weighs its value against the cycle. k8-s65808 P0 Y56-Y76: 5 patents, none spare, "3 researches blocked", one GW research.
            if (params.projects.gw.cycleRoom && !out.isEmpty() && academiaBars(g, me)) {
                int n = com.hf4all.game.engine.Contracts.patentHand(p) - 3;
                String card = ctx == null || !com.hf4all.game.bot.goals.leaf.AquasLeaf.spareCards(g, me, ctx).isEmpty()
                        ? com.hf4all.game.bot.goals.leaf.DiscardCardLeaf.SPARE : leastValued(g, me);
                if (card != null)
                    out.add(Asks.to(this, params, com.hf4all.game.bot.goals.leaf.DiscardCardLeaf.NAME,
                            Map.of("card", card, "free", "yes", "n", String.valueOf(Math.max(1, n))), "room in the Hand for the GW deck's research (I2a)"));
            }
            String type = factoryType(g, me); // change 160: no Factory of ours of a GW type yet - ask the network for one
            if (type != null) out.add(factoryAsk(type, "a Factory of type " + type + " where a GW thruster is made"));
            return out;
        }
        if (key == null) {
            String name = GameData.get().cards.def(hand).front().name;
            out.add(Asks.supportChain(this, params, hand, "the supports of " + name));
            String type = factoryType(g, me); // change 160: the Factory that makes it
            if (type != null) out.add(factoryAsk(type, "a Factory of type " + type + " to make " + name));
            Trip t = trip(g, me, makers(g, me, hand));
            if (t != null && t.route() == null && !strandsAtMaker(g, me, t))
                out.add(Asks.to(this, params, EtProduceLeaf.NAME, Map.of("site", t.site(), "card", hand, "into", "rocket"), "ET-produce " + name + " into the Rocket"));
            else if (t != null && t.route() != null) { // change 256: standing there with the Crew stranded by it asks no flight
                Boost a = tripAsk(g, t, "the Rocket to " + GameData.get().map.name(t.site()) + " to make " + name);
                if (a != null) out.add(a);
            } else if (t == null && params.projects.gw.enabled) // FW-07: no way to the maker on this fuel - its refuel where it stands
                out.add(Asks.refuel(this, params, "rocket", Map.of(), "fuel for the way to " + name + "'s maker"));
            if (params.projects.gw.enabled) out.addAll(preSupportAsks(g, me, hand, name)); // FW-07
            String maker = outpostMaker(g, me, hand, t); // change 318: made into a new Outpost while the Rocket is elsewhere
            if (maker != null)
                out.add(Asks.to(this, params, EtProduceLeaf.NAME, Map.of("site", maker, "card", hand), "ET-produce " + name + " into an Outpost at " + GameData.get().map.name(maker)));
            return out;
        }
        CardInst gw = null;
        for (CardInst x : p.stacks.get(key).cards) if (Isotope.isGw(x)) gw = x;
        if (gw != null) out.add(Asks.supportChain(this, params, gw.id, "the supports of " + com.hf4all.game.engine.Cards.stats(gw).name));
        if (gw != null && !operational(g, me)) out.addAll(supportAsks(g, me, key, Cards.stats(gw).name));
        if (gw != null && isOutpost(key)) out.addAll(fetchAsks(g, me, key, gw)); // change 318
        // change 147: an empty isotope tank still asks for its refuel; change 154: so does one below MIN_ISOTOPE_FTS with the GW Operational
        boolean full = hasIsotopes(g, me) && (!operational(g, me) || !"rocket".equals(key) || com.hf4all.game.bot.FuelPump.isotopes(p.stacks.get(key)) >= isotopeTarget(g, p.stacks.get(key)) - 1e-9
                || (params.projects.gw.tripFuel && flying(g, me))); // GT-02
        if (full || !"rocket".equals(key)) return out;
        Trip t = trip(g, me, isoFactories(g, me));
        if (t != null && t.route() == null) out.add(Asks.refuel(this, params, "rocket", Map.of(), "isotopes for the GW at " + GameData.get().map.name(t.site())));
        else if (t != null) { Boost a = tripAsk(g, t, "the Rocket to " + GameData.get().map.name(t.site()) + " for isotopes"); if (a != null) out.add(a); }
        return out;
    }
}
