package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Engines;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.Routes;
import com.hf4all.game.bot.goals.leaf.AcquireCardLeaf;
import com.hf4all.game.bot.goals.leaf.AnchorLeaf;
import com.hf4all.game.bot.goals.leaf.BoostLeaf;
import com.hf4all.game.bot.goals.leaf.BuildBernalLeaf;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.bot.goals.leaf.TransferLeaf;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Contracts;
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

/**
 * A second Bernal anchored next to our Factories (WNIOSKI 9, 2A5a): the Factories Adjacent to its Space become its Dirtsides and
 * their hydration scores. Active with a Home Bernal anchored, a Factory of ours, a free Bernal figure, a Bernal to be had (one in
 * the Hand or the deck not empty) and at least {@code dirtside.minYearsLeft} years left.
 * <p>
 * <b>The distance</b> (BOT-KONCEPCJA-3, section 2) is coarse: {@code vp(dirtside.stageValue[stage])} summed over the stages not
 * yet done ({@link #stagesLeft}) - {@code card} (a second Bernal card in the Hand), {@code built} (constructed at the Home Bernal,
 * its figure scores, 2D2), {@code aboard} (the Bernal card and the supports that make it Operational loaded into the Rocket, 2B1b),
 * {@code atAnchorage} (unloaded into a free Bernal Figure on the anchorage, ready to anchor), {@code anchored} (its dome, the
 * Dirtsides' hydration and the Representation delegate). The research, the supports, the construction's Aquas and the flight are
 * priced by the leaves and the transport.
 * <p>
 * <b>Cargo only</b> (the user's rule of 2026-11-08): the second Bernal never flies itself. The Rocket carries it, on its engines of
 * at most {@link #CARRIER_FUEL} fuel per Burn (never the Bernal's own triangle). Without such an engine, or without a route on it,
 * the goal asks {@code good-rocket[fuel=2]} for one and the Bernal waits at the Home Bernal.
 * Importance: {@code dirtside.priority x (hydration of the Factories that would become Dirtsides + DOME_VP + COLONIST_VP + PROMOTION_BONUS where the
 * Bernal promotes) / (dirtside.value - stageValue.promoted)} (changes 148, 152, 170), falling to 0 over
 * {@code dirtside.fadeYears} down to {@code minYearsLeft}.
 */
public final class DirtsideBernalGoal implements Goal {

    public static final String ID = "dirtside-bernal";

    /** The fuel per Burn the Rocket carrying the second Bernal flies on at most (the user's rule of 2026-11-08). */
    public static final double CARRIER_FUEL = 2;

    /** An anchorage: the Space, the hydration of the Factories that would become its Dirtsides. */
    /** {@code promotes}: next to a Factory of ours whose Site matches the second Bernal's dome (a Colony there promotes it, 2A3b; change 149). */
    /** Q3 (docs/BOT-FUTURES-PLAN.md): {@code dirtsides} the Sites that would become its Dirtsides; {@code futureVp} the VP of a target Future whose Lab it gives. */
    public record Anchorage(String node, int hydration, boolean promotes, List<String> dirtsides, double futureVp) {
        public Anchorage(String node, int hydration) { this(node, hydration, false); }
        public Anchorage(String node, int hydration, boolean promotes) { this(node, hydration, promotes, List.of(), 0); }
    }

    private final BotParams params;
    private final Currency cur;
    private GoalContext ctx;

    public DirtsideBernalGoal(BotParams params) {
        this.params = params;
        this.cur = new Currency(params);
    }

    @Override public String id() { return ID; }

    /** v2 adapter: layer 1 of the goal DAG (BOT-KONCEPCJA-3, section 8, fragment 1). */
    @Override public int layer() { return STRATEGIC; }

    @Override public void begin(GoalContext ctx) { this.ctx = ctx; }

    private static int yearsLeft(GameState g) { return g.config.cycles * 12 - g.year; }

    private java.util.function.BooleanSupplier mute;

    /** HomeLab: {@code m} true = the goal is inactive while the Home Bernal rides in the Rocket (null: never muted). */
    public void mute(java.util.function.BooleanSupplier m) { this.mute = m; }

    @Override public boolean active(GameState g, int me) {
        if (mute != null && mute.getAsBoolean()) return false;
        Player p = g.players.get(me);
        if (!StateOps.hasModule(g, "m2") || !BernalStack.hasHome(p) || yearsLeft(g) < params.dirtside.minYearsLeft) return false;
        if (anchoredSecond(p) != null && BernalKit.bernalStack(p) == null && !aboard(p)) return !stagesLeft(g, me).isEmpty(); // change 170: its Lab promotion
        if (anchorages(g, me).isEmpty()) return false;
        if (BernalKit.bernalStack(p) != null || aboard(p) || buriedInHome(p)) return true;
        // DP-01 (the user's order of goals, 2026-11-17): a second Bernal not begun yet waits for the first Factories
        if (params.dirtside.pathEnabled && FactoryNetworkGoal.factories(g, me) < params.dirtside.pathMinFactories) return false;
        if (BernalStack.freeFigures(p).isEmpty()) return false;
        boolean card = handIndex(g, me) >= 0 || (g.decks.get("bernal") != null && !g.decks.get("bernal").isEmpty() && (Operations.limitBlock(p, "bernal") == null || uselessHand(g, me) >= 0));
        return card;
    }

    /** The Colony dome on an Anchored Bernal (Token VP, +2 for a Bernal dome location) and the Colonist of the exomigration (2A6), in VP. */
    static final double DOME_VP = 2, COLONIST_VP = 1;

    /** Change 152 (the user's rule of 2026-11-09: "Gdy bernal będzie mógł tam być ulepszony, powiększ ten cel o stałe 6"): an anchorage where the Bernal promotes. */
    static final double PROMOTION_BONUS = 6;

    /**
     * Change 148: {@code dirtside.priority x (hydration + DOME_VP + COLONIST_VP) / dirtside.value} - what the anchoring scores (the Dirtside
     * hydration VP, 2B5; the dome; the Colonist) against the goal's value. Before, {@code priority x hydration / 10}: seed 139 P0 (fix135) at
     * hydration 1 had the goal at 0.003 of the importances from Y49, researched the Bernal only in Y79 and anchored none; no seat of four games
     * got further than "supported".
     */
    @Override public double importance(GameState g, int me) {
        double f = (yearsLeft(g) - params.dirtside.minYearsLeft) / (double) Math.max(1, params.dirtside.fadeYears);
        Player p = g.players.get(me);
        if (anchoredSecond(p) != null && BernalKit.bernalStack(p) == null && !aboard(p)) // change 170: the anchored second Bernal's Lab promotion (its second Colonist)
            return stagesLeft(g, me).isEmpty() ? 0 : params.dirtside.priority * (PROMOTION_BONUS + COLONIST_VP) / params.dirtside.anchoringValue() * Math.max(0, Math.min(1, f));
        List<Anchorage> as = anchorages(g, me);
        if (as.isEmpty()) return 0;
        int hyd = as.get(0).hydration();
        double promo = as.get(0).promotes() ? PROMOTION_BONUS : 0;
        return params.dirtside.priority * (hyd + DOME_VP + COLONIST_VP + promo) / params.dirtside.anchoringValue() * Math.max(0, Math.min(1, f));
    }

    /**
     * The Spaces next to our Factories where a Bernal may anchor (no Site, no lander burn, no Hazard, no Home Orbit, no Anchored
     * Bernal there), with the hydration of the Factories that would become Dirtsides; the richest first.
     */
    public List<Anchorage> anchorages(GameState g, int me) { return anchorages(g, me, secondDomes(g, me)); }

    /** {@link #anchorages(GameState, int)} for a second Bernal of one of {@code domes}. */
    List<Anchorage> anchorages(GameState g, int me, List<com.hf4all.game.data.CardDb.Dome> domes) {
        if (domes.isEmpty()) return List.of();
        GameMap map = GameData.get().map;
        List<String> ours = new ArrayList<>();
        for (String id : StateOps.siteIds(g)) {
            Site s = g.sites.get(id);
            if (s != null && s.factory && s.claim != null && s.claim == me) ours.add(id);
        }
        if (ours.isEmpty()) return List.of();
        List<String> taken = new ArrayList<>();
        for (BernalStack.Dirtside d : BernalStack.dirtsides(g)) taken.add(d.site());
        List<Anchorage> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        List<FuturesGoal.Target> futures = FuturesGoal.candidates(g, me, params); // Q3: empty outside the Futures gates
        for (String f : ours) for (String n : params.dirtside.pathEnabled ? anchorSpaces(f) : map.adj(f)) {
            if (!seen.add(n) || !isLegalAnchorage(g, map, n)) continue;
            int hyd = 0;
            List<String> dirt = new ArrayList<>();
            for (String site : map.adjacentSites(n)) {
                Site st = g.sites.get(site);
                if (st == null || !st.factory || taken.contains(site) || Operations.isLuna(site)) continue;
                hyd += map.node(site).water;
                dirt.add(site);
            }
            boolean nextToOurs = map.adjacentSites(n).stream().anyMatch(x -> ours.contains(x) && !taken.contains(x) && !Operations.isLuna(x));
            boolean promotes = map.adjacentSites(n).stream().anyMatch(x -> ours.contains(x) && !Operations.isLuna(x)
                    && domes.stream().anyMatch(d -> com.hf4all.game.engine.Promotion.colonyKind(d, map.node(x)) != null));
            // Change 149 (the user's rules, 2026-11-09: "anchor it at the Factory matching its promotion condition"; "Dirtside Bernals are
            // anchored only where they can be promoted"): only a Space next to a Factory of ours whose Site matches the second Bernal's dome
            // (a Colony there promotes the Anchored Bernal, 2A3b) is an anchorage.
            if (nextToOurs && promotes) out.add(new Anchorage(n, hyd, true, List.copyOf(dirt), FuturesGoal.anchorageWant(futures, dirt)));
        }
        // Q3: a target Future's Lab pulls its anchorage up the order (futures.anchorageBonus hydration per 10 VP; 0 outside the Futures gates)
        java.util.function.ToDoubleFunction<Anchorage> key = a -> a.hydration() + params.futures.anchorageBonus * a.futureVp() / 10.0;
        out.sort((a, b) -> Double.compare(key.applyAsDouble(b), key.applyAsDouble(a)));
        return out;
    }

    private static boolean isLegalAnchorage(GameState g, GameMap map, String node) {
        GameMap.Node n = map.node(node);
        return n != null && !n.isSite() && n.land <= 0 && n.haz == null
                && !"radhaz".equals(n.t) && !"decorative".equals(n.t)
                && !BernalStack.isHomeOrbit(node) && !anchoredHere(g, node);
    }

    /** Bonus multiplier for {@link FactoryNetworkGoal} site scoring when a player has no promotable Dirtside anchorage yet. */
    public static double siteAnchorageBonus(GameState g, int me, GameMap.Node n) {
        Player p = g.players.get(me);
        if (!StateOps.hasModule(g, "m2") || !BernalStack.hasHome(p) || anchoredSecond(p) != null
                || n == null || !n.isSite() || Operations.isLuna(n.id) || n.water < 2) return 0.0;
        List<CardDb.Dome> domes = new ArrayList<>();
        Stack s = BernalKit.bernalStack(p);
        if (s == null && aboard(p)) s = p.stacks.rocket;
        if (s != null) {
            int bi = BernalStack.indexOfCard(s.cards);
            if (bi >= 0) {
                var d = com.hf4all.game.engine.Cards.sideStats(s.cards.get(bi).id, "w").dome;
                if (d != null) domes.add(d);
            }
        }
        if (domes.isEmpty()) {
            for (String id : p.hand) {
                if (!Contracts.isContract(id) && "bernal".equals(GameData.get().cards.deckOf(id))) {
                    var d = com.hf4all.game.engine.Cards.sideStats(id, "w").dome;
                    if (d != null) domes.add(d);
                }
            }
        }
        if (domes.isEmpty()) {
            List<String> deck = g.decks.get("bernal");
            if (deck != null) for (String id : deck) {
                var d = com.hf4all.game.engine.Cards.sideStats(id, "w").dome;
                if (d != null) domes.add(d);
            }
        }
        if (domes.isEmpty()) return 0.0;
        GameMap map = GameData.get().map;
        for (String siteId : StateOps.siteIds(g)) {
            Site st = g.sites.get(siteId);
            if (st == null || !st.factory || st.claim == null || st.claim != me || Operations.isLuna(siteId)) continue;
            GameMap.Node sn = map.node(siteId);
            if (sn == null || domes.stream().noneMatch(d -> com.hf4all.game.engine.Promotion.colonyKind(d, sn) != null)) continue;
            for (String nb : anchorSpaces(siteId)) if (isLegalAnchorage(g, map, nb)) return 0.0;
        }
        if (domes.stream().noneMatch(d -> com.hf4all.game.engine.Promotion.colonyKind(d, n) != null)) return 0.0;
        for (String nb : anchorSpaces(n.id)) if (isLegalAnchorage(g, map, nb)) return n.water >= 3 ? (2.5 + 1.5 * n.water) : 1.5;
        return 0.0;
    }

    /**
     * DP-01: the Spaces Site {@code site} is Adjacent to where a Bernal may anchor (2A5a: no Site, no lander burn, no Hazard, a Space a move
     * may end on, no Home Orbit) - "Adjacent" as the glossary and {@link BernalStack#dirtsides} read it, through lander burns, crash hazards
     * and decorative points ({@link GameMap#adjacentSites}). Before, the goal read only the Factory's own neighbours: 67 of the 188 Sites had
     * an anchorage (182 have one), none of the 10 Atmospheric Sites and 1 of the 18 Submarine ones - rounds m1 and m2 (24 seats): 22 seats had
     * a Mars Factory (Atmospheric, three Bernals of that dome), the goal was active in 10 and read "cycle the deck" past L1 Climate Control.
     */
    public static List<String> anchorSpaces(String site) {
        GameMap map = GameData.get().map;
        Map<String, List<String>> all = ANCHOR_SPACES;
        if (all == null || ANCHOR_MAP != map) {
            all = new java.util.HashMap<>();
            for (GameMap.Node N : map.nodes().values()) {
                if (N.isSite() || N.land > 0 || N.haz != null || "radhaz".equals(N.t) || "decorative".equals(N.t) || BernalStack.isHomeOrbit(N.id) || !map.canStop(N.id)) continue;
                for (String s : map.adjacentSites(N.id)) all.computeIfAbsent(s, k -> new ArrayList<>()).add(N.id);
            }
            for (List<String> l : all.values()) java.util.Collections.sort(l);
            ANCHOR_MAP = map;
            ANCHOR_SPACES = all;
        }
        return all.getOrDefault(site, List.of());
    }

    private static volatile Map<String, List<String>> ANCHOR_SPACES;
    private static volatile GameMap ANCHOR_MAP;

    /**
     * DP-01: is the Lab promotion (the stage {@code promoted}) pursued in this game? Not under Module 4 with its augmentations (4C7e: Colonists
     * with 3 different ones present - not pursued); under Module 4 played without promotion implants ({@code config.noPromotionImplants}) only
     * with {@code dirtside.pathEnabled} (before, never under Module 4: rounds m1 and m2 could not promote a second Bernal at all).
     */
    public boolean labStage(GameState g) {
        if (!StateOps.hasModule(g, "m4")) return true;
        return params.dirtside.pathEnabled && com.hf4all.game.engine.Augmentations.noPromotionImplants(g);
    }

    /**
     * DP-01: project {@code dirtside} ends with the anchoring in this game - the path on and no Lab stage to pursue ({@link #labStage}), or
     * (DP-03, {@code dirtside.pathBuilt}) always: the Lab promotion is project {@code dirtside-up}'s.
     */
    public boolean endsAnchored(GameState g) { return params.dirtside.pathEnabled && (params.dirtside.pathBuilt || !labStage(g)); }

    /**
     * The domes the second Bernal may have: its own once we hold a second Bernal we can promote ({@link #secondDome}), none for a stack or
     * a Rocket's Bernal that cannot be promoted, else those of the Bernal cards still in the deck (its make-up is known, not its order).
     * A Hand Bernal that no Factory of ours promotes counts for nothing (the user's rule, 2026-11-09: a top Bernal that matches a Factory of
     * ours is bought unless we hold a second Bernal we can promote).
     */
    List<com.hf4all.game.data.CardDb.Dome> secondDomes(GameState g, int me) {
        Player p = g.players.get(me);
        com.hf4all.game.data.CardDb.Dome own = secondDome(g, me);
        if (own != null) return List.of(own);
        if (BernalKit.bernalStack(p) != null || aboard(p)) return List.of();
        List<com.hf4all.game.data.CardDb.Dome> out = new ArrayList<>();
        List<String> deck = g.decks.get("bernal");
        if (deck != null) for (String id : deck) { var d = com.hf4all.game.engine.Cards.sideStats(id, "w").dome; if (d != null) out.add(d); }
        return out;
    }

    /** The dome of the second Bernal of ours: the unanchored Bernal Stack's, else the Rocket's, else a Hand Bernal's we can promote; null without. */
    com.hf4all.game.data.CardDb.Dome secondDome(GameState g, int me) {
        Player p = g.players.get(me);
        Stack s = BernalKit.bernalStack(p);
        if (s == null && aboard(p)) s = p.stacks.rocket;
        if (s != null) {
            int bi = BernalStack.indexOfCard(s.cards);
            return bi < 0 ? null : com.hf4all.game.engine.Cards.sideStats(s.cards.get(bi).id, "w").dome;
        }
        int hi = handIndex(g, me);
        return hi < 0 ? null : com.hf4all.game.engine.Cards.sideStats(p.hand.get(hi), "w").dome;
    }

    /** The Hand index of a Bernal card a Factory of ours would promote at one of its anchorages ({@link #promotable}), or -1. */
    public int handIndex(GameState g, int me) {
        Player p = g.players.get(me);
        for (int i = 0; i < p.hand.size(); i++) {
            String id = p.hand.get(i);
            if (!Contracts.isContract(id) && "bernal".equals(GameData.get().cards.deckOf(id)) && promotable(g, me, id)) return i;
        }
        return -1;
    }

    /** The Hand index of a Bernal card no Factory of ours promotes (it only takes the room of the 2-Bernal limit, 2A7c), or -1. */
    int uselessHand(GameState g, int me) {
        Player p = g.players.get(me);
        for (int i = 0; i < p.hand.size(); i++) {
            String id = p.hand.get(i);
            if (!Contracts.isContract(id) && "bernal".equals(GameData.get().cards.deckOf(id)) && !promotable(g, me, id)) return i;
        }
        return -1;
    }

    /** Could Bernal card {@code id} be promoted at some anchorage of ours (a Factory of ours of its dome's Site kind next to it)? */
    boolean promotable(GameState g, int me, String id) {
        var d = com.hf4all.game.engine.Cards.sideStats(id, "w").dome;
        return d != null && !anchorages(g, me, List.of(d)).isEmpty();
    }


    private static boolean anchoredHere(GameState g, String node) {
        for (Player q : g.players) for (String k : BernalStack.KEYS) {
            Stack t = q.stacks.get(k);
            if (BernalStack.isAnchored(t) && node.equals(t.node)) return true;
        }
        return false;
    }

    /**
     * DP-03: tanks the flight with the second Bernal loads at the Bank on top of the way out's - the carrier's way back. Set by the trip's
     * builder ({@code GoalBot.builtDirtsidePlan}) while it builds, 0 otherwise. Game d1-s94188 P1: anchored Y59 and promoted Y60, the Rocket
     * stood at the anchorage with "no way home" for the 24 years left and the factory kit waited for a ship.
     */
    private int spareTanks;

    public void spareTanks(int n) { spareTanks = Math.max(0, n); }

    /** The coarse stages of the distance, in order ({@code dirtside.stageValue}); {@code promoted} (change 170): the Lab promotion (2A5e, 2A3b). */
    public static final List<String> STAGES = List.of("card", "built", "supported", "aboard", "atAnchorage", "anchored", "promoted");

    /** The stages from {@code stage} on; without {@code promoted} where the Lab promotion is not pursued ({@link #labStage}: Module 4's augmentations, 4C7e). */
    private List<String> from(GameState g, String stage) {
        return STAGES.subList(STAGES.indexOf(stage), STAGES.size() - (labStage(g) ? 0 : 1));
    }

    /**
     * Our Anchored Bernal that is not the Home Bernal (the second Bernal once anchored), or null. Change 170: before, the goal read an anchored second
     * Bernal as none at all ({@link BernalKit#bernalStack} skips anchored stacks) - the distance after the anchoring went back to all stages (5.0),
     * so the anchoring scored a loss and was never chosen (loop g26-s87247 P1 Y76-Y77: unloaded at Hohmann #1028, "left [anchored]", no anchor tried).
     */
    public static Stack anchoredSecond(Player p) {
        String home = BernalStack.homeKey(p);
        for (String k : BernalStack.KEYS) {
            Stack s = p.stacks.get(k);
            if (!k.equals(home) && BernalStack.isAnchored(s) && BernalStack.holdsCard(s)) return s;
        }
        return null;
    }

    /** Our Factories Adjacent to the anchored second Bernal {@code s} whose Site matches its dome (a Colony there promotes it, 2A3b); none once promoted, none with Module 4. */
    List<String> promotionSites(GameState g, int me, Stack s) {
        List<String> out = new ArrayList<>();
        int bi = s == null ? -1 : BernalStack.indexOfCard(s.cards);
        // Module 4 (4C7e: Colonists with 3 augmentations present) is not pursued: no promotion stage there (labStage)
        if (bi < 0 || "p".equals(s.cards.get(bi).side) || !labStage(g)) return out;
        com.hf4all.game.data.CardDb.Dome dome = com.hf4all.game.engine.Cards.stats(s.cards.get(bi)).dome;
        GameMap map = GameData.get().map;
        for (String x : map.adjacentSites(s.node)) {
            Site st = g.sites.get(x);
            if (st != null && st.factory && st.claim != null && st.claim == me && !Operations.isLuna(x) && com.hf4all.game.engine.Promotion.colonyKind(dome, map.node(x)) != null) out.add(x);
        }
        return out;
    }

    /**
     * Change 170: our unanchored second Bernal stands on one of its anchorages - where it is meant to be, never a stuck stack to write off (loop
     * g26-s87247 P1 Y77: unloaded at Hohmann #1028 the Turn before, stuck-ship[stanford] decommissioned it to the Hand).
     */
    public static boolean atAnchorage(GameState g, int me, String key, BotParams params) {
        Player p = g.players.get(me);
        Stack s = p.stacks.get(key);
        if (s == null || s != BernalKit.bernalStack(p) || BernalStack.isHomeOrbit(s.node)) return false;
        for (Anchorage a : new DirtsideBernalGoal(params).anchorages(g, me)) if (a.node().equals(s.node)) return true;
        return false;
    }

    /** The coarse distance: {@code vp(stageValue)} summed over {@link #stagesLeft}. */
    @Override public double distance(GameState g, int me) {
        double d = 0;
        List<String> left = stagesLeft(g, me);
        for (String stage : left) d += cur.vp(params.dirtside.stage(stage));
        Player p = g.players.get(me);
        Stack s = BernalKit.bernalStack(p);
        if (!left.isEmpty() && "supported".equals(left.get(0)) && s != null) {
            int supCnt = 0;
            for (CardInst c : s.cards) if (isSupport(c)) supCnt++;
            d -= Math.min(2, supCnt) * 0.25 * cur.vp(params.dirtside.stage("supported"));
        }
        if (!left.isEmpty() && "aboard".equals(left.get(0))) {
            double aboardVp = cur.vp(params.dirtside.stage("aboard"));
            if (s != null && p.stacks.rocket != null) {
                if (s.node.equals(p.stacks.rocket.node)) {
                    d -= 0.35 * aboardVp;
                    if (carrierReady(g, me, s)) d -= 0.35 * aboardVp;
                } else {
                    double turns = pickupTurns(g, me, s.node);
                    if (Double.isFinite(turns) && turns < 6.0) d -= 0.35 * aboardVp * (1.0 - Math.min(1.0, turns / 6.0));
                }
            }
        }
        if (!left.isEmpty() && "atAnchorage".equals(left.get(0)) && aboard(p)) {
            RoutePlan rp = carry(g, me, carrier(g, me, List.of()), p.stacks.rocket.cards);
            if (rp != null) {
                double atAnchVp = cur.vp(params.dirtside.stage("atAnchorage"));
                d -= 0.50 * atAnchVp * (1.0 - Math.min(1.0, rp.turns / 6.0));
            }
        }
        if (priced(g, me, left)) d += flightPrice(g, me);
        return d;
    }

    /** Turns on the Rocket's current fuel from where it stands to {@code targetNode}, or +inf if unreachable or unable to carry the Bernal. */
    private double pickupTurns(GameState g, int me, String targetNode) {
        if (ctx == null || targetNode == null) return Double.POSITIVE_INFINITY;
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        if (r == null) return Double.POSITIVE_INFINITY;
        if (targetNode.equals(r.node)) return 0;
        Stack s = BernalKit.bernalStack(p);
        if (s == null || (carrier(g, me, r.cards, s.cards, false, s.node) == null && leanKeep(g, me, s.cards) == null))
            return Double.POSITIVE_INFINITY;
        Map<Object, Object> m = ctx.memo();
        Object mk = List.of("dirtsidePickupTurns", me, RocketKit.stateKey(g, me), g.cyclePos, targetNode);
        if (m != null && m.get(mk) instanceof Double hit) return hit;
        double out = Double.POSITIVE_INFINITY;
        RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
        if (ship != null) {
            Routes rt = RocketKit.routesTo(ctx, ship, ship.node(), ship.fuelSteps(), g.cyclePos, targetNode);
            RoutePlan rp = rt == null ? null : rt.best(targetNode);
            if (rp != null) out = rp.turns;
        }
        if (m != null) m.put(mk, out);
        return out;
    }

    /** Change 330: is the flight's readiness priced in this position ({@link #flightPrice}: the stage before the flight, a carrier read)? */
    private boolean priced(GameState g, int me, List<String> left) {
        return !left.isEmpty() && ("aboard".equals(left.get(0)) || "atAnchorage".equals(left.get(0))) && flightTanks(g, me) != NA;
    }

    /**
     * Change 330: the flight's price counts only for a position that was priced before the action - reaching the stage (the spare supports back
     * to the Home Bernal, the Rocket at the Bernal) is not charged the money short then, only what is spent or boosted from there on. Loop g105
     * replay P1 Y73: the lean support set scored below 0 (supported 0.4 against the 8 tanks short) and the second Bernal never got Operational.
     */
    @Override public double distanceAfter(GameState before, GameState after, int me, java.util.Set<String> served) {
        double d = distance(after, me);
        List<String> left = stagesLeft(after, me);
        if (priced(after, me, left) && !priced(before, me, stagesLeft(before, me))) d -= flightPrice(after, me);
        return d;
    }

    /**
     * Change 330 (DB-01): the shares of {@code vp(atAnchorage + anchored)} the second Bernal's flight costs while it cannot leave - the tank
     * money short of the purse (pro rata, {@link #PURSE_SHARE}) and, with the Bernal aboard, a Rocket that no longer carries it
     * ({@link #DEAD_CARRIER_SHARE} besides the whole purse share). Loop g103-s57649 replay P0 Y63-Y72 and g105-s98415 P1 Y75-Y76 (9df65b6): the
     * Bernal aboard at the Bank, "the leg needs 6 tanks, the Bank pays for 4" every Turn; the transport priced the tanks the same with or without
     * the money, so the Aquas went into TW boosts (into the Rocket: net 14 -> 0 with the Bernal aboard) and research, and it never flew.
     */
    static final double PURSE_SHARE = 0.5, DEAD_CARRIER_SHARE = 0.5;

    /** Change 330: the share of {@code vp(atAnchorage + anchored)} a Rocket with the Bernal aboard costs that carries it only lean, its other cards parked first. */
    static final double PARK_SHARE = 0.25;

    /** Change 330: what the flight's readiness costs now ({@link #flightTanks}: the money short, or no carrier with the Bernal aboard). */
    double flightPrice(GameState g, int me) {
        int t = flightTanks(g, me);
        if (t == NA) return 0;
        double v = cur.vp(params.dirtside.stage("atAnchorage")) + cur.vp(params.dirtside.stage("anchored"));
        if (t == NO_CARRIER) return (DEAD_CARRIER_SHARE + PURSE_SHARE) * v;
        double park = parkFirst(g, me) ? PARK_SHARE * v : 0;
        if (t == 0) return park;
        int purse = Math.max(0, g.players.get(me).aquas - params.economy.reserveAquas);
        return park + PURSE_SHARE * v * Math.max(0, t - purse) / (double) t;
    }

    /** Change 330: the Bernal is aboard a Rocket that carries it only once its other cards are parked ({@link #flightTanks} read the lean one). */
    boolean parkFirst(GameState g, int me) {
        flightTanks(g, me);
        return ctx != null && ctx.memo() != null && Boolean.TRUE.equals(ctx.memo().get(parkKey(g, me)));
    }

    private static Object parkKey(GameState g, int me) {
        return List.of("dirtsideParkFirst", me, com.hf4all.game.model.StateCopy.fingerprint(g.players.get(me).stacks.rocket), g.cyclePos);
    }

    /** {@link #flightTanks}: not priced here / no carrier for the Bernal aboard. */
    static final int NA = -2, NO_CARRIER = -1;

    /**
     * Change 330: the tanks the second Bernal's flight loads at the Bank - aboard the Rocket (as it stands, or lean once its other cards are
     * parked), or Operational and lean on a Bank's node, carried by the Rocket as it stands (where the Bernal stands); {@link #NO_CARRIER}
     * for the Bernal aboard that no Rocket of its cards carries (at the Bank, or elsewhere with no route on its fuel); {@link #NA} otherwise.
     */
    int flightTanks(GameState g, int me) {
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket, s = BernalKit.bernalStack(p);
        if (r == null) return NA;
        Map<Object, Object> memo = ctx == null ? null : ctx.memo();
        Object mk = List.of("dirtsideFlightTanks", me, com.hf4all.game.model.StateCopy.fingerprint(r), s == null ? "" : com.hf4all.game.model.StateCopy.fingerprint(s), p.aquas, g.cyclePos);
        if (memo != null && memo.get(mk) instanceof Integer i) return i;
        int out = NA;
        if (s == null && aboard(p)) {
            RocketKit.Ship ship = carrier(g, me, List.of());
            RoutePlan rp = carry(g, me, ship, r.cards);
            if (rp != null) out = tanks(ship, rp);
            else if (!RocketKit.sellsFuel(p, r.node)) out = NO_CARRIER;
            else {
                List<CardInst> bern = bernalAboard(g, me, r);
                List<CardInst> own = new ArrayList<>(r.cards);
                own.removeAll(bern);
                List<CardInst> keep = bern.isEmpty() ? null : leanKeep(g, me, own, bern);
                RocketKit.Ship lean = keep == null ? null : carrier(g, me, keep, bern, false);
                List<CardInst> with = keep == null ? null : new ArrayList<>(keep);
                if (with != null) with.addAll(bern);
                RoutePlan lr = lean == null ? null : carry(g, me, lean, with);
                out = lr == null ? NO_CARRIER : tanks(lean, lr);
                if (lr != null && memo != null) memo.put(parkKey(g, me), true);
            }
        } else if (s != null && RocketKit.sellsFuel(p, s.node) && operationalOnAnAnchorage(g, me, s.cards) && lean(g, me, s)) {
            RocketKit.Ship ship = carrier(g, me, r.cards, s.cards, true, s.node);
            List<CardInst> all = new ArrayList<>(r.cards);
            all.addAll(s.cards);
            RoutePlan rp = carry(g, me, ship, all);
            if (rp != null) out = tanks(ship, rp);
            else if (r.node.equals(s.node)) {
                List<CardInst> keep = leanKeep(g, me, s.cards);
                RocketKit.Ship lean = keep == null ? null : carrier(g, me, keep, s.cards, false);
                List<CardInst> with = keep == null ? null : new ArrayList<>(keep);
                if (with != null) with.addAll(s.cards);
                RoutePlan lr = lean == null ? null : carry(g, me, lean, with);
                if (lr != null) out = tanks(lean, lr);
            }
        }
        if (memo != null) memo.put(mk, out);
        return out;
    }

    /** The tanks {@code ship} loads at the Bank for route {@code rp} (as the transport's flight plan asks them). */
    private static int tanks(RocketKit.Ship ship, RoutePlan rp) {
        return ship.atBank() && rp.fuelSpent > ship.fuelSteps() ? RocketKit.tanksFor(ship.dry(), ship.wetMass(), rp.fuelSpent) : 0;
    }

    /** Change 330: the second Bernal's cards aboard the Rocket - the Bernal card and the supports it is unloaded with on its first anchorage. */
    List<CardInst> bernalAboard(GameState g, int me, Stack r) {
        List<CardInst> out = new ArrayList<>();
        List<Anchorage> as = anchorages(g, me);
        List<Integer> uids = as.isEmpty() ? null : unload(g, me, r, as.get(0).node());
        if (uids == null) { int bi = BernalStack.indexOfCard(r.cards); if (bi >= 0) out.add(r.cards.get(bi)); return out; }
        for (CardInst c : r.cards) if (c.uid != null && uids.contains(c.uid)) out.add(c);
        return out;
    }

    /** Whether a second Bernal card was unloaded into the Home Bernal stack. */
    static boolean buriedInHome(Player p) {
        String home = BernalStack.homeKey(p);
        Stack hs = home == null ? null : p.stacks.get(home);
        if (hs == null) return false;
        int n = 0;
        for (CardInst c : hs.cards) if (BernalStack.isBernalCard(c)) n++;
        return n >= 2;
    }

    /** Is a Bernal card aboard the Rocket (the second Bernal as its Cargo, 2B1b)? */
    static boolean aboard(Player p) { return p.stacks.rocket != null && BernalStack.holdsCard(p.stacks.rocket); }

    /** The stages not yet done ({@link #STAGES}). */
    public List<String> stagesLeft(GameState g, int me) {
        Player p = g.players.get(me);
        Stack s = BernalKit.bernalStack(p);
        if (s == null) {
            if (aboard(p)) return from(g, "atAnchorage");
            Stack anchored = anchoredSecond(p);
            if (anchored != null) return promotionSites(g, me, anchored).isEmpty() ? List.of() : from(g, "promoted"); // change 170
            if (buriedInHome(p)) return from(g, "supported");
            return from(g, handIndex(g, me) >= 0 ? "built" : "card");
        }
        String key = BernalKit.keyOf(p, s);
        for (Anchorage a : anchorages(g, me)) if (a.node().equals(s.node) && BernalStack.anchorOpt(g, p, key, false).ok) return from(g, "anchored");
        // "supported": the supports that make it Operational on an anchorage are aboard (change 82: moving them in scored nothing before)
        return operationalOnAnAnchorage(g, me, s.cards) && lean(g, me, s) ? from(g, "aboard") : from(g, "supported");
    }

    @Override public String status(GameState g, int me) {
        Player p = g.players.get(me);
        Stack anchored = anchoredSecond(p);
        if (anchored != null && BernalKit.bernalStack(p) == null && !aboard(p))
            return String.format(java.util.Locale.ROOT, "anchored at %s, promotion Factories %s (distance %.2f, left %s)", anchored.node, promotionSites(g, me, anchored), distance(g, me), stagesLeft(g, me));
        List<Anchorage> as = anchorages(g, me);
        return as.isEmpty() ? null : String.format(java.util.Locale.ROOT, "anchorage %s (hydration %d%s) (distance %.2f, left %s)%s", as.get(0).node(), as.get(0).hydration(), as.get(0).promotes() ? ", promotes it" : "", distance(g, me), stagesLeft(g, me), noCarrier(g, me) + flightNote(g, me));
    }

    /** Change 330 (DB-01, diagnosis): the flight's tanks against the purse, or no carrier for the Bernal aboard; "" when not priced. */
    private String flightNote(GameState g, int me) {
        int t = flightTanks(g, me);
        if (t == NA || t == 0) return "";
        if (t == NO_CARRIER) return "; no carrier for the Bernal aboard";
        return "; flight " + t + " tanks, purse " + Math.max(0, g.players.get(me).aquas - params.economy.reserveAquas);
    }

    /**
     * Change 170 (B030, diagnosis only): while the Operational second Bernal waits for a carrier, the Rocket's engines with it aboard
     * ({@code name fuel/Burn net}), so a loop log shows why no carrier flies it; "" otherwise.
     */
    private String noCarrier(GameState g, int me) {
        Player p = g.players.get(me);
        Stack s = BernalKit.bernalStack(p), r = p.stacks.rocket;
        if (s == null || r == null || !operationalOnAnAnchorage(g, me, s.cards)) return "";
        List<CardInst> all = new ArrayList<>(r.cards);
        all.addAll(s.cards);
        RocketKit.Ship ship = carrier(g, me, s.cards);
        if (ship != null) return carry(g, me, ship, all) != null ? "" : "; carrier " + ship.engine().name() + " has no route to an anchorage";
        StringBuilder b = new StringBuilder();
        for (RocketKit.EngineInfo e : RocketKit.enginesOfExactly(g, me, all, r.node))
            b.append(b.length() == 0 ? "" : ", ").append(String.format(java.util.Locale.ROOT, "%s %.2f/%d", e.engine().name(), e.fuelPerBurn(), e.net()));
        List<CardInst> keep = leanKeep(g, me, s.cards);
        if (keep != null) {
            StringBuilder k = new StringBuilder();
            for (CardInst c : keep) k.append(k.length() == 0 ? "" : ", ").append(c.isCrew() ? "Crew" : GameData.get().cards.def(c.id).front().name);
            b.append("]; lean carrier [").append(k);
        }
        return "; no carrier, Rocket+Bernal engines [" + b + "]";
    }

    /**
     * The Rocket carrying {@code extra} besides its own cards (none: the Rocket as it stands, wherever it is), flying on its engines of at
     * most {@link #CARRIER_FUEL} fuel per Burn and net thrust 1 or more, never on a Bernal card's triangle; null without such an engine.
     */
    RocketKit.Ship carrier(GameState g, int me, List<CardInst> extra) {
        Stack r = g.players.get(me).stacks.rocket;
        return r == null ? null : carrier(g, me, r.cards, extra, true);
    }

    /**
     * {@link #carrier} for a Rocket of only {@code own} of its cards (change 170, the lean carrier: the others parked at the Home Bernal),
     * with the FTs it holds aboard ({@code withFts}, their mass: g24 replay P0 Y77 - 7 water FTs made the lean Plug Nozzle net 0) or parked too.
     */
    RocketKit.Ship carrier(GameState g, int me, List<CardInst> own, List<CardInst> extra, boolean withFts) {
        Stack r = g.players.get(me).stacks.rocket;
        return r == null ? null : carrier(g, me, own, extra, withFts, r.node);
    }

    /** {@link #carrier} standing on {@code node} (change 330: the Rocket priced where the second Bernal waits for it). */
    RocketKit.Ship carrier(GameState g, int me, List<CardInst> own, List<CardInst> extra, boolean withFts, String node) {
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        if (r == null) return null;
        Map<Object, Object> memo = ctx == null ? null : ctx.memo();
        List<Integer> ex = new ArrayList<>(), mine = new ArrayList<>();
        for (CardInst c : extra) ex.add(c.uid);
        for (CardInst c : own) mine.add(c.uid);
        Object mk = List.of("dirtsideCarrier", me, com.hf4all.game.model.StateCopy.fingerprint(r), mine, ex, g.cyclePos, withFts, node);
        if (memo != null && memo.containsKey(mk)) return (RocketKit.Ship) memo.get(mk);
        RocketKit.Ship ship = carrierFor(g, me, own, extra, withFts ? r.ftsOr0() : 0, withFts ? r.isoFtsOr0() : 0, r.fuel, node);
        if (memo != null) memo.put(mk, ship);
        return ship;
    }

    /** Hypothetical carrier formed from {@code own} + {@code extra} at {@code node} without requiring an existing Rocket stack. */
    private RocketKit.Ship carrierHypothetical(GameState g, int me, List<CardInst> own, List<CardInst> extra, String node) {
        return carrierFor(g, me, own, extra, 0, 0, null, node);
    }

    private RocketKit.Ship carrierFor(GameState g, int me, List<CardInst> own, List<CardInst> extra, int fts, int isoFts, com.hf4all.game.model.Fuel fuel, String node) {
        Player p = g.players.get(me);
        List<CardInst> cards = new ArrayList<>(own);
        cards.addAll(extra);
        List<RocketKit.EngineInfo> ok = new ArrayList<>();
        double maxFuel = params.dirtside.value >= 8.0 ? 4.0 : CARRIER_FUEL;
        for (RocketKit.EngineInfo e : RocketKit.enginesOfExactly(g, me, cards, node, fts, isoFts)) {
            int i = e.engine().idx();
            if (e.fuelPerBurn() > maxFuel + 1e-9 || e.net() < 1 || (i >= 0 && i < cards.size() && BernalStack.isBernalCard(cards.get(i)))) continue;
            ok.add(e);
        }
        RocketKit.Ship at = ok.isEmpty() ? null : RocketKit.shipAt(node, ok, fuel);
        return at == null ? null
                : new RocketKit.Ship("rocket", node, at.engine(), at.dry(), at.fuelSteps(), at.wetStep(), RocketKit.sellsFuel(p, node), at.engines());
    }

    /** Fewest thruster/support UIDs at Home Bernal that leave Home operational and can launch a carrier Rocket to an anchorage. */
    private List<Integer> homeCarrierUids(GameState g, int me, Stack hs, List<CardInst> bern) {
        if (hs == null || hs.cards.isEmpty()) return List.of();
        Map<Object, Object> memo = ctx == null ? null : ctx.memo();
        List<Integer> bUids = new ArrayList<>();
        for (CardInst c : bern) bUids.add(c.uid);
        Object mk = List.of("dirtsideHomeCarrier", me, com.hf4all.game.model.StateCopy.fingerprint(hs), bUids, g.cyclePos);
        if (memo != null && memo.containsKey(mk)) {
            @SuppressWarnings("unchecked") List<Integer> hit = (List<Integer>) memo.get(mk);
            return hit;
        }
        CardDb db = GameData.get().cards;
        List<CardInst> pool = new ArrayList<>();
        for (CardInst c : hs.cards) {
            if (c.uid == null || c.crew != null || BernalStack.isBernalCard(c)) continue;
            String d = db.deckOf(c.id);
            if ("thruster".equals(d) || SupportChainGoal.SUPPORTS.contains(d)) pool.add(c);
        }
        int n = Math.min(pool.size(), 12);
        List<Integer> masks = new ArrayList<>();
        for (int m = 1; m < (1 << n); m++) if (Integer.bitCount(m) <= 4) masks.add(m);
        masks.sort(java.util.Comparator.comparingInt(Integer::bitCount));
        boolean homeWorks = worksNow(hs.cards, hs.node);
        List<Integer> found = List.of();
        int tried = 0;
        for (int m : masks) {
            List<CardInst> keep = new ArrayList<>();
            boolean thruster = false;
            for (int i = 0; i < n; i++) if ((m & (1 << i)) != 0) {
                CardInst c = pool.get(i);
                keep.add(c);
                thruster |= "thruster".equals(db.deckOf(c.id));
            }
            if (!thruster) continue;
            if (++tried > LEAN_MAX_SETS) break;
            if (homeWorks) {
                List<CardInst> remaining = new ArrayList<>(hs.cards);
                remaining.removeAll(keep);
                if (!worksNow(remaining, hs.node)) continue;
            }
            RocketKit.Ship ship = carrierHypothetical(g, me, keep, bern, hs.node);
            if (ship == null) continue;
            List<CardInst> all = new ArrayList<>(keep);
            all.addAll(bern);
            if (carry(g, me, ship, all) != null) {
                List<Integer> uids = new ArrayList<>(keep.size());
                for (CardInst c : keep) uids.add(c.uid);
                found = List.copyOf(uids);
                break;
            }
        }
        if (memo != null) memo.put(mk, found);
        return found;
    }

    /**
     * Change 170 (B030, the user's choice of 2026-11-10 "Lean carrier"): the fewest of the Rocket's cards that carry the second Bernal
     * {@code bern} to an anchorage on an engine of at most {@link #CARRIER_FUEL} fuel per Burn, the others to be parked at the Home Bernal for
     * the trip; null when the whole Rocket carries it already, or when no such set does. Loop g24-s92919 replay P0 Y75-Y84: the Rocket (a
     * Plug Nozzle of 1.5 fuel per Burn and a promoted Solem Medusa TW kit, Dry Mass 23) with the second Bernal (9) was at the 32 limit - no
     * engine at all, and good-rocket[fuel=2] read satisfied. Only sets with a thruster card, at most {@code LEAN_MAX_SETS} tried.
     */
    List<CardInst> leanKeep(GameState g, int me, List<CardInst> bern) {
        Stack r = g.players.get(me).stacks.rocket;
        return r == null ? null : leanKeep(g, me, r.cards, bern);
    }

    /** {@link #leanKeep} among {@code own} of the Rocket's cards (change 330: the Rocket's cards but the second Bernal's, with it aboard). */
    List<CardInst> leanKeep(GameState g, int me, List<CardInst> own, List<CardInst> bern) {
        Stack r = g.players.get(me).stacks.rocket;
        if (r == null || own.size() < 1 || own.size() + bern.size() < 2) return null;
        Map<Object, Object> memo = ctx == null ? null : ctx.memo();
        List<Integer> ex = new ArrayList<>(), mine = new ArrayList<>();
        for (CardInst c : bern) ex.add(c.uid);
        for (CardInst c : own) mine.add(c.uid);
        Object mk = List.of("dirtsideLeanKeep", me, com.hf4all.game.model.StateCopy.fingerprint(r), mine, ex, g.cyclePos);
        if (memo != null && memo.containsKey(mk)) return unbox(memo.get(mk));
        List<CardInst> best = null;
        List<CardInst> all = new ArrayList<>(own);
        all.addAll(bern);
        boolean heavy = carry(g, me, carrier(g, me, own, bern, true), all) == null;
        if (heavy) {
            // DP-04: the home carrier's set first, once its cards are all aboard (a Rocket of more than 12 cards leaves the masks short)
            List<CardInst> known = knownCarrier(g, me, own, bern, r.node);
            if (known != null) {
                List<CardInst> with = new ArrayList<>(known);
                with.addAll(bern);
                if (carry(g, me, carrier(g, me, known, bern, false), with) != null) best = known;
            }
        }
        if (best == null && heavy) {
            CardDb db = GameData.get().cards;
            List<CardInst> cs = own;
            int n = Math.min(cs.size(), 12), tried = 0;
            List<Integer> masks = new ArrayList<>();
            for (int m = 1; m < (1 << n) - (r.allFts() > 0 ? 0 : 1); m++) masks.add(m); // the whole Rocket too when only its FTs are parked
            masks.sort(java.util.Comparator.comparingInt(Integer::bitCount));
            // DP-03: first a set that flies on its own once the Bernal is unloaded (its engine's supports its own, not the Bernal's: probe
            // from a5b-s16148 Y58, P0 - the Nuclear Drill kept alone ran on the Bernal's generator and stood dead at the anchorage)
            boolean built = params.dirtside.pathEnabled && params.dirtside.pathBuilt;
            for (int pass = built ? 0 : 1; pass < 2 && best == null; pass++) {
                tried = 0;
                for (int m : masks) {
                    List<CardInst> keep = new ArrayList<>();
                    boolean thruster = false;
                    for (int i = 0; i < n; i++) if ((m & (1 << i)) != 0) {
                        keep.add(cs.get(i));
                        thruster |= "thruster".equals(db.deckOf(cs.get(i).id)) || built && thrusts(cs.get(i));
                    }
                    if (!thruster) continue;
                    if (pass == 0 && RocketKit.enginesOfExactly(g, me, keep, r.node).stream().noneMatch(e -> e.net() >= 1 && e.fuelPerBurn() <= CARRIER_FUEL + 1e-9)) continue;
                    if (++tried > LEAN_MAX_SETS) break;
                    List<CardInst> with = new ArrayList<>(keep);
                    with.addAll(bern);
                    if (carry(g, me, carrier(g, me, keep, bern, false), with) != null) { best = keep; break; }
                }
            }
        }
        if (memo != null) memo.put(mk, best == null ? List.of() : best);
        return best;
    }

    /**
     * DP-06 ({@code dirtside.pathFundraise}): the Aquas the second Bernal's cheapest paid step now (its construction, a support's boost
     * into it) lacks; 0 when no such step is asked or one is paid for. Game d7-s64369 P0 Y54-Y60: "boost a generator into the second
     * Bernal" asked with 5 Aquas held, its leaf proposed nothing, the way read "no step" for 7 Turns.
     */
    public int aquasShort(GameState g, int me) {
        int need = Integer.MAX_VALUE;
        for (Boost b : asks(g, me)) {
            if (BuildBernalLeaf.NAME.equals(b.to())) need = Math.min(need, BernalStack.BUILD_COST);
            else if (BoostLeaf.NAME.equals(b.to())) need = Math.min(need, BoostLeaf.need(g, me, b.params()));
        }
        if (need == Integer.MAX_VALUE || need >= Integer.MAX_VALUE / 2) return 0;
        return Math.max(0, need - g.players.get(me).aquas);
    }

    /**
     * DP-03: could the Rocket as it is carry the second Bernal - with {@code cargo} (the second Bernal's stack, else a Bernal card of the
     * Hand or the deck's top) aboard on the Home Bernal's Space, whole or as some lean set of its cards, does an engine of its own of at
     * most {@link #CARRIER_FUEL} fuel per Burn have a net thrust of 1 or more? No route is searched: the Rocket may be anywhere now. The
     * supports are boosted (their Aquas, their Operations) only with such a carrier in sight - replay a8-s16148-y58: both seats supported
     * the second Bernal (Y65, Y74) and no Rocket of theirs could lift it (Ponderomotive VASIMR net -1; the Crew's engine alone).
     */
    public boolean carrierInSight(GameState g, int me) {
        Player p = g.players.get(me);
        if (aboard(p)) return true;
        Stack r = p.stacks.rocket, s = BernalKit.bernalStack(p);
        String node = s != null ? s.node : BernalStack.homeNode(p);
        if (r == null || node == null) return false;
        List<CardInst> cargo;
        if (s != null) cargo = s.cards;
        else {
            int hi = handIndex(g, me);
            List<String> deck = g.decks.get("bernal");
            String id = hi >= 0 ? p.hand.get(hi) : deck == null || deck.isEmpty() ? null : deck.get(0);
            if (id == null) return false;
            cargo = List.of(CardInst.patent(id, "w", 726002));
        }
        Map<Object, Object> memo = ctx == null ? null : ctx.memo();
        String hk = BernalStack.homeKey(p);
        Object mk = List.of("dirtsideCarrierInSight", me, com.hf4all.game.util.Json.write(r), cargo.stream().map(c -> c.id + c.side).toList(), node, g.cyclePos,
                params.dirtside.pathHomeCarrier && hk != null ? com.hf4all.game.util.Json.write(p.stacks.get(hk)) : ""); // DP-04: the Home Bernal's cards count too
        if (memo != null && memo.get(mk) instanceof Boolean b) return b;
        boolean ok = thrifty(g, me, r.cards, cargo, node, r.ftsOr0(), r.isoFtsOr0());
        if (!ok) {
            CardDb db = GameData.get().cards;
            int n = Math.min(r.cards.size(), 12), tried = 0;
            List<Integer> masks = new ArrayList<>();
            for (int m = 1; m < (1 << n); m++) masks.add(m);
            masks.sort(java.util.Comparator.comparingInt(Integer::bitCount));
            for (int m : masks) {
                List<CardInst> keep = new ArrayList<>();
                boolean thruster = false;
                for (int i = 0; i < n; i++) if ((m & (1 << i)) != 0) {
                    keep.add(r.cards.get(i));
                    thruster |= "thruster".equals(db.deckOf(r.cards.get(i).id)) || thrusts(r.cards.get(i));
                }
                if (!thruster) continue;
                if (++tried > LEAN_MAX_SETS) break;
                if (thrifty(g, me, keep, cargo, node, 0, 0)) { ok = true; break; }
            }
        }
        if (!ok && homeCarrier(g, me, cargo, node) != null) ok = true; // DP-04: with the Home Bernal's cards
        if (memo != null) memo.put(mk, ok);
        return ok;
    }

    /** {@link #carrierInSight}: {@code own} with {@code cargo} aboard on {@code node} flies on an engine of its own of at most {@link #CARRIER_FUEL} fuel per Burn. */
    private static boolean thrifty(GameState g, int me, List<CardInst> own, List<CardInst> cargo, String node, int fts, int isoFts) {
        List<CardInst> cards = new ArrayList<>(own);
        cards.addAll(cargo);
        for (RocketKit.EngineInfo e : RocketKit.enginesOfExactly(g, me, cards, node, fts, isoFts)) {
            int i = e.engine().idx();
            if (e.fuelPerBurn() <= CARRIER_FUEL + 1e-9 && e.net() >= 1 && !(i >= 0 && i < cards.size() && BernalStack.isBernalCard(cards.get(i)))) return true;
        }
        return false;
    }

    /**
     * DP-03: a card of another deck with a thrust triangle of its own (a robonaut: the Nuclear Drill, 2 fuel per Burn) - a lean carrier's
     * engine too. Replay a5b-s16148 P0 (probe from Y58): the Rocket with the second Bernal and its three supports was past the 32 limit,
     * the lean sets were tried only around a card of the thruster deck (the Calypso sail, net 0) and none carried it.
     */
    private static boolean thrusts(CardInst c) {
        return c.crew == null && !BernalStack.isBernalCard(c) && com.hf4all.game.engine.Cards.stats(c).thrust != null;
    }

    /** DP-04: the supports {@link #homeCarrier} adds to a thruster at most, and the engine sets it tries at most. */
    static final int HOME_CARRIER_SUPPORTS = 3, HOME_CARRIER_MAX_SETS = 800;

    /**
     * DP-04 ({@code dirtside.pathHomeCarrier}): the fewest cards of the Rocket and of the Home Bernal standing on {@code node} - the Crew,
     * one thruster (or a card with a thrust triangle of its own) and at most {@link #HOME_CARRIER_SUPPORTS} supports - whose engine of at
     * most {@link #CARRIER_FUEL} fuel per Burn lifts {@code cargo} with a net thrust of 1 or more; null without the Crew aboard, without the
     * Home Bernal there, or without such a set. No route is searched, as {@link #carrierInSight}. Round d4 / d5: nine seats read "no
     * carrier in sight" for up to 29 Turns with such an engine parked at their Home Bernal (probe on d4-s99457 Y66 P0: De Laval Nozzle with
     * Bubble Membrane and D-T Fusion Tokamak at the Home Bernal, 2 fuel per Burn, net 6; d4-s79951 Y54 P0: Ponderomotive VASIMR with
     * H2-O2 Fuel Cell and Marx Capacitor Bank, 1 fuel per Burn, net 1) - the carrier was looked for in the Rocket's cards alone.
     */
    List<CardInst> homeCarrier(GameState g, int me, List<CardInst> cargo, String node) {
        if (!params.dirtside.pathHomeCarrier || !params.dirtside.pathEnabled || !params.dirtside.pathBuilt) return null;
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        String home = BernalStack.homeKey(p);
        Stack hs = home == null ? null : p.stacks.get(home);
        if (r == null || hs == null || node == null || !node.equals(hs.node)) return null;
        CardInst crew = null;
        for (CardInst c : r.cards) if (c.crew != null) crew = c;
        if (crew == null) return null;
        Map<Object, Object> memo = ctx == null ? null : ctx.memo();
        Object mk = List.of("dirtsideHomeCarrier", me, com.hf4all.game.util.Json.write(r), com.hf4all.game.util.Json.write(hs), cargo.stream().map(c -> c.id + c.side).toList(), node, g.cyclePos);
        if (memo != null && memo.containsKey(mk)) return unbox(memo.get(mk));
        CardDb db = GameData.get().cards;
        List<CardInst> thr = new ArrayList<>(), sup = new ArrayList<>();
        List<CardInst> pool = new ArrayList<>();
        for (CardInst c : r.cards) if (c.crew == null) pool.add(c);
        for (CardInst c : hs.cards) if (c.crew == null && c.uid != null && !BernalStack.isBernalCard(c)) pool.add(c);
        for (CardInst c : pool) {
            if ("thruster".equals(db.deckOf(c.id)) || thrusts(c)) thr.add(c);
            else if (SupportChainGoal.SUPPORTS.contains(db.deckOf(c.id))) sup.add(c);
        }
        List<CardInst> best = null;
        int tried = 0;
        for (int k = 0; k <= HOME_CARRIER_SUPPORTS && best == null && tried < HOME_CARRIER_MAX_SETS; k++) {
            for (CardInst t : thr) {
                for (List<CardInst> s : subsets(sup, k)) {
                    if (++tried > HOME_CARRIER_MAX_SETS) break;
                    List<CardInst> set = new ArrayList<>();
                    set.add(crew);
                    set.add(t);
                    set.addAll(s);
                    if (thrifty(g, me, set, cargo, node, 0, 0) && (best == null || fromHome(set, hs) < fromHome(best, hs))) best = set;
                }
            }
        }
        if (memo != null) memo.put(mk, best == null ? List.of() : best);
        return best;
    }

    /** DP-04: {@link #homeCarrier}'s set as {@code own}'s own cards when all of them are among {@code own}; null otherwise. */
    private List<CardInst> knownCarrier(GameState g, int me, List<CardInst> own, List<CardInst> cargo, String node) {
        List<CardInst> set = homeCarrier(g, me, cargo, node);
        if (set == null) return null;
        List<CardInst> out = new ArrayList<>();
        for (CardInst c : set) {
            CardInst m = null;
            for (CardInst o : own) if (c.crew != null ? o.crew != null : c.uid != null && c.uid.equals(o.uid)) m = o;
            if (m == null) return null;
            out.add(m);
        }
        return out;
    }

    /** DP-04: the uids of {@link #homeCarrier}'s cards that stand in the Home Bernal (to go into the Rocket); null when none. */
    List<Integer> homeFetch(GameState g, int me, List<CardInst> cargo, String node) {
        List<CardInst> set = homeCarrier(g, me, cargo, node);
        Player p = g.players.get(me);
        String home = BernalStack.homeKey(p);
        if (set == null || home == null) return null;
        java.util.Set<Integer> there = uids(p.stacks.get(home).cards);
        List<Integer> out = new ArrayList<>();
        for (CardInst c : set) if (c.uid != null && there.contains(c.uid)) out.add(c.uid);
        return out.isEmpty() ? null : out;
    }

    /** The uids of {@code cs} (a memoised set may hold the cards of another copy of the state: compared by uid, never by instance). */
    private static java.util.Set<Integer> uids(List<CardInst> cs) {
        java.util.Set<Integer> out = new java.util.HashSet<>();
        for (CardInst c : cs) if (c.uid != null) out.add(c.uid);
        return out;
    }

    private static int fromHome(List<CardInst> set, Stack hs) {
        java.util.Set<Integer> there = uids(hs.cards);
        int n = 0;
        for (CardInst c : set) if (c.uid != null && there.contains(c.uid)) n++;
        return n;
    }


    private static List<CardInst> unbox(Object o) {
        @SuppressWarnings("unchecked") List<CardInst> l = (List<CardInst>) o;
        return l.isEmpty() ? null : l;
    }

    /** The subsets of the Rocket's cards {@link #leanKeep} tries at most. */
    static final int LEAN_MAX_SETS = 64;

    /**
     * Change 170: the share of the {@code aboard} stage won once the Rocket standing with the Operational, lean second Bernal can carry it
     * (as it stands, or lean after its other cards were parked at the Home Bernal) - so the parking scores, not only the loading.
     */
    static final double CARRIER_READY_SHARE = 0.5;

    /** Does the Rocket standing with the second Bernal {@code s} carry it to an anchorage as it stands (whole, or lean after the parking)? */
    boolean carrierReady(GameState g, int me, Stack s) {
        Stack r = g.players.get(me).stacks.rocket;
        if (r == null || s == null || !r.node.equals(s.node)) return false;
        List<CardInst> all = new ArrayList<>(r.cards);
        all.addAll(s.cards);
        return carry(g, me, carrier(g, me, r.cards, s.cards, true), all) != null;
    }

    /**
     * Change 170: the flight of the second Bernal on the Rocket as it stands - nothing assembled at the Bank and the Crew left where it is
     * unless it is aboard. Without it FlightLeaf priced the Rocket at the Bank as the Crew's best ship ({@code RocketKit.crewKit}: the TW kit
     * parked at the Home Bernal for the lean carrier), the transport read 0.1 before and after the real flight, which scored 0 and never flew
     * (loop g24-s92919 replay P0 Y77-Y84); and the assembly put the parked cards back into the Rocket (Y79).
     */
    static FlightLeaf.Plan asItStands(GameState g, int me, RoutePlan rp, int tanks) {
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        boolean crewAboard = loc != null && "rocket".equals(loc.key());
        return new FlightLeaf.Plan(rp, null, tanks, c -> false, 0, false, !crewAboard);
    }

    /** The route of the carrier {@code ship} with {@code cargo} aboard to the richest anchorage it reaches (tanks loaded at the Bank), or null. */
    RoutePlan carry(GameState g, int me, RocketKit.Ship ship, List<CardInst> cargo) {
        if (ship == null) return null;
        List<Anchorage> ancs = anchorages(g, me);
        if (ancs.isEmpty()) return null;
        if (ctx != null) for (Anchorage a : ancs) { // the flight in progress continues on its route
            RoutePlan m = ctx.remembered("rocket", ship.node(), ship.fuelSteps(), g.cyclePos, a.node());
            if (m != null) return m;
        }
        int maxTanks = params.dirtside.value >= 8.0 ? 16 : 2 * params.homeBernal.maxFuelTanks;
        int fuel = ship.atBank() ? RocketKit.stepsAfter(ship.fuelSteps(), ship.wetStep(), maxTanks) : ship.fuelSteps();
        var order = com.hf4all.game.bot.BeltRisk.riskAware(cargo, params);
        if (ancs.size() <= 3) {
            for (Anchorage a : ancs) {
                Routes rt = RocketKit.routesTo(ctx, ship, ship.node(), fuel, g.cyclePos, a.node());
                RoutePlan r = rt == null ? null : rt.best(a.node(), order);
                if (r != null) return r;
            }
            return null;
        }
        Routes rt = RocketKit.routes(ctx, ship, ship.node(), fuel, g.cyclePos);
        if (rt == null) return null;
        for (Anchorage a : ancs) {
            RoutePlan r = rt.best(a.node(), order);
            if (r != null) return r;
        }
        return null;
    }

    /** Is the Bernal card among {@code cards} Operational on {@code node} (its zone; the fountains after their first use)? */
    static boolean operationalAt(List<CardInst> cards, String node) {
        Stack t = Stack.at(node);
        t.cards.addAll(cards);
        return HomeBernalGoal.bernalSupported(t);
    }

    /** Is the Bernal card among {@code cards} Operational on {@code node} as the cards stand (an anchored Bernal's fountains are not flipped again)? */
    static boolean worksNow(List<CardInst> cards, String node) {
        int bi = BernalStack.indexOfCard(cards);
        if (bi < 0) return false;
        com.hf4all.game.engine.Cards.Analysis an = com.hf4all.game.engine.Cards.analyze(cards, GameData.get().map.zoneOf(node));
        return an.supported[bi] && com.hf4all.game.engine.Cards.operational(an, bi);
    }

    /** Is the second Bernal's stack Operational on some anchorage (the supports it needs are aboard)? */
    private boolean operationalOnAnAnchorage(GameState g, int me, List<CardInst> cards) {
        for (Anchorage a : anchorages(g, me)) if (operationalAt(cards, a.node())) return true;
        return false;
    }

    /**
     * The uids of the Rocket's cards to unload on {@code node}: the Bernal card and the fewest supports that make it Operational there,
     * the Rocket kit's own cards last; null when no set of up to 4 supports does (as {@link #minimalSet}).
     */
    List<Integer> unload(GameState g, int me, Stack r, String node) {
        CardDb db = GameData.get().cards;
        int bi = BernalStack.indexOfCard(r.cards);
        if (bi < 0 || r.cards.get(bi).uid == null) return null;
        java.util.Set<String> kit = new java.util.HashSet<>();
        if (ctx != null) for (Goal goal : ctx.goals()) if (goal instanceof GoodRocketGoal rg) kit.addAll(rg.kitIds(g, me));
        List<CardInst> sup = new ArrayList<>();
        for (CardInst c : r.cards) {
            String d = db.deckOf(c.id);
            if (c.crew == null && c.uid != null && !BernalStack.isBernalCard(c) && ("generator".equals(d) || "reactor".equals(d) || "radiator".equals(d))) sup.add(c);
        }
        CardInst bern = r.cards.get(bi);
        List<CardInst> best = null;
        int bestKit = Integer.MAX_VALUE;
        // DP-03: a set that leaves the Rocket an engine first (of any size up to 4) - the fewest supports took the Rocket's own reactor and
        // left it the Bernal's (probe from a5b-s16148 Y58, P0: Nuclear Drill + Project Orion at the anchorage, no engine, the Crew at home)
        boolean keepFlying = params.dirtside.pathEnabled && params.dirtside.pathBuilt;
        boolean bestFlies = false;
        for (int n = 0; n <= Math.min(4, sup.size()) && (best == null || keepFlying && !bestFlies); n++) {
            for (List<CardInst> set : subsets(sup, n)) {
                List<CardInst> with = new ArrayList<>(set);
                with.add(0, bern);
                if (!operationalAt(with, node)) continue;
                int k = 0;
                for (CardInst c : set) if (kit.contains(c.id)) k++;
                boolean flies = keepFlying && fliesWithout(g, me, r, with, node);
                if (best == null || (flies && !bestFlies) || (flies == bestFlies && with.size() == best.size() && k < bestKit)) { best = with; bestKit = k; bestFlies = flies; }
            }
        }
        if (best == null) return null;
        List<Integer> out = new ArrayList<>();
        for (CardInst c : best) out.add(c.uid);
        return out;
    }

    /** DP-03: does the Rocket {@code r} keep a carrier's engine (net thrust 1 or more, at most {@link #CARRIER_FUEL} fuel per Burn) on {@code node} once {@code gone} of its cards are unloaded? */
    private static boolean fliesWithout(GameState g, int me, Stack r, List<CardInst> gone, String node) {
        List<CardInst> rest = new ArrayList<>(r.cards);
        rest.removeAll(gone);
        if (rest.stream().allMatch(c -> c.crew != null)) return true; // nothing of the Rocket's left to strand
        // the carrier's own engine (at most CARRIER_FUEL fuel per Burn), not the Crew's 8 fuel per Burn
        for (RocketKit.EngineInfo e : RocketKit.enginesOfExactly(g, me, rest, node, r.ftsOr0(), r.isoFtsOr0())) if (e.net() >= 1 && e.fuelPerBurn() <= CARRIER_FUEL + 1e-9) return true;
        return false;
    }

    private static List<List<CardInst>> subsets(List<CardInst> from, int n) {
        List<List<CardInst>> out = new ArrayList<>();
        if (n == 0) { out.add(List.of()); return out; }
        for (int i = 0; i < from.size(); i++)
            for (List<CardInst> rest : subsets(from.subList(i + 1, from.size()), n - 1)) {
                List<CardInst> l = new ArrayList<>();
                l.add(from.get(i));
                l.addAll(rest);
                out.add(l);
            }
        return out;
    }

    /* ---------------------------------------------------------------- the asks to the leaves and the proposals */

    @Override public java.util.Set<String> boostsTo() {
        return java.util.Set.of(BoostLeaf.NAME, TransportGoal.NAME, AcquireCardLeaf.NAME, AnchorLeaf.NAME, TransferLeaf.NAME, BuildBernalLeaf.NAME, GlitchRepairGoal.ID, GoodRocketGoal.NAME, com.hf4all.game.bot.goals.leaf.DiscardCardLeaf.NAME,
                com.hf4all.game.bot.goals.leaf.PromoteLeaf.NAME, com.hf4all.game.bot.goals.leaf.ColonyLeaf.NAME, SupportChainGoal.NAME, com.hf4all.game.bot.goals.leaf.AquasLeaf.NAME);
    }

    /**
     * The asks. The second Bernal's stack: its anchoring at an anchorage it stands on; the supports and an Industrialist from the Home
     * Bernal into it, and a Hand support boosted to the Home Bernal and moved into it, while it is not Operational on any anchorage;
     * once it is, its cards loaded into the Rocket standing with it (the Rocket's flight to it when away) when the carrier
     * ({@link #carrier}) has a route to an anchorage, else {@code good-rocket[fuel=2]}. The Bernal aboard the Rocket: unloaded into a
     * free Bernal Figure on an anchorage the Rocket stands on, else the Rocket's transport toward the richest anchorage it reaches on the
     * carrier's engines. With a Bernal card its construction at the Home Bernal, else the research of one. The goal proposes nothing itself.
     */
    private List<Boost> asks(GameState g, int me) {
        List<Boost> out = new ArrayList<>();
        if (g.current != me || g.move != null || g.pending != null) return out;
        Player p = g.players.get(me);
        Stack s = BernalKit.bernalStack(p);
        Stack r = p.stacks.rocket;
        String home = BernalStack.homeKey(p);
        CardDb db = GameData.get().cards;
        GameMap map = GameData.get().map;
        Stack anchored = anchoredSecond(p);
        if (s == null && !aboard(p) && anchored != null) { out.addAll(labAsks(g, me, anchored)); return out; }
        if (s == null && aboard(p)) {
            List<String> free = BernalStack.freeFigures(p);
            for (Anchorage a : anchorages(g, me)) if (a.node().equals(r.node)) {
                List<Integer> uids = unload(g, me, r, a.node());
                if (uids != null && !free.isEmpty()) out.add(Asks.transfer(this, params, "rocket", free.get(0), uids, "unload the second Bernal at " + map.name(a.node())));
                return out;
            }
            if (!StateOps.hasMoved(g, "rocket")) {
                RocketKit.Ship ship = carrier(g, me, List.of());
                RoutePlan rp = carry(g, me, ship, r.cards);
                if (rp != null) {
                    int tanks = ship.atBank() && rp.fuelSpent > ship.fuelSteps() ? RocketKit.tanksFor(ship.dry(), ship.wetMass(), rp.fuelSpent) : 0;
                    if (ship.atBank()) tanks += spareTanks; // DP-03: the way back's fuel
                    out.add(Asks.transport(this, params, TransportGoal.args("bernal", "rocket", rp.end, null), TransportGoal.Plan.flight(asItStands(g, me, rp, tanks)),
                            "fly the second Bernal in the Rocket toward " + map.name(rp.end)));
                } else {
                    // Change 330 (DB-01): the Rocket with the Bernal aboard got too heavy to carry it (loop g103 replay P0 Y65-Y70: TW supports boosted
                    // into it, net 14 -> 0) - its other cards and FTs parked at the Home Bernal standing with it, as before the loading (change 170).
                    Stack hs = home == null ? null : p.stacks.get(home);
                    List<CardInst> bern = bernalAboard(g, me, r);
                    List<CardInst> own = new ArrayList<>(r.cards);
                    own.removeAll(bern);
                    List<CardInst> keep = hs != null && hs.node.equals(r.node) && !bern.isEmpty() ? leanKeep(g, me, own, bern) : null;
                    List<Integer> park = new ArrayList<>();
                    if (keep != null) for (CardInst c : own) if (!keep.contains(c) && c.uid != null) park.add(c.uid);
                    List<Integer> fetch = keep == null && hs != null && hs.node.equals(r.node) && !bern.isEmpty() ? homeFetch(g, me, bern, r.node) : null;
                    if (keep != null && (!park.isEmpty() || r.allFts() > 0))
                        out.add(Asks.transferWithAllFts(this, params, "rocket", home, park,
                                "park the Rocket's other cards and its FTs at the Home Bernal: a lean carrier for the second Bernal aboard"));
                    else if (fetch != null) // DP-04: the carrier's engine from the Home Bernal
                        out.add(Asks.transfer(this, params, home, "rocket", fetch, "take the carrier's cards from the Home Bernal into the Rocket for the second Bernal aboard"));
                    else out.add(thrifty());
                }
            }
            return out;
        }
        if (s != null) {
            String key = BernalKit.keyOf(p, s);
            for (Anchorage a : anchorages(g, me)) if (a.node().equals(s.node)) out.add(Asks.anchor(this, params, key, s.node, "anchor the second Bernal at " + map.name(s.node)));
            boolean supports = !operationalOnAnAnchorage(g, me, s.cards);
            Stack hs = home == null ? null : p.stacks.get(home);
            boolean atHome = hs != null && hs.node.equals(s.node);
            if (atHome) out.addAll(fromHome(g, me, hs, home, key, supports));
            if (!supports && atHome && !lean(g, me, s)) { // change 170: the spare supports back to the Home Bernal, the Rocket's Cargo light
                List<CardInst> keep = minimalSet(g, me, s.cards, List.of());
                List<Integer> back = new ArrayList<>();
                if (keep != null) for (CardInst c : s.cards) if (isSupport(c) && !keep.contains(c)) back.add(c.uid);
                if (!back.isEmpty()) out.add(Asks.transfer(this, params, key, home, back, "the second Bernal's spare supports back to the Home Bernal"));
                return out;
            }
            if (supports) {
                // Change 170: a Hand support boosted only where it lowers what the second Bernal lacks on its anchorage, else the chain researched
                // (loop g21-s92919 P0 Y54-Y80: "needs electric generator", the goal boosted radiators and asked the Home Bernal's reactors in).
                List<CardInst> with = new ArrayList<>(s.cards);
                if (atHome) with.addAll(homeSpares(g, me, hs));
                Anchorage best = anchorages(g, me).isEmpty() ? null : anchorages(g, me).get(0);
                String zone = best == null ? null : map.zoneOf(best.node());
                CardInst bern = s.cards.get(BernalStack.indexOfCard(s.cards));
                List<CardInst> sup = new ArrayList<>();
                for (CardInst c : with) if (c != bern) sup.add(c);
                String lack = zone == null ? null : SupportChainGoal.missing(bern, sup, zone);
                List<CardInst> withCard = new ArrayList<>();
                withCard.add(bern);
                withCard.addAll(sup);
                int gapBefore = zone == null ? 0 : SupportChainGoal.gap(withCard, zone);
                boolean boosted = false;
                if (atHome && lack != null) for (String id : p.hand) {
                    if (Contracts.isContract(id)) continue;
                    String d = db.deckOf(id);
                    if (!SupportChainGoal.SUPPORTS.contains(d)) continue;
                    List<CardInst> plus = new ArrayList<>(sup);
                    plus.add(CardInst.patent(id, "w", 726000));
                    List<CardInst> withPlus = new ArrayList<>();
                    withPlus.add(bern);
                    withPlus.addAll(plus);
                    boolean gapHelps = "radiator".equals(lack) && SupportChainGoal.gap(withPlus, zone) < gapBefore;
                    if (lack.equals(SupportChainGoal.missing(bern, plus, zone)) && !gapHelps) continue;
                    out.add(Asks.boost(this, params, List.of(id), "home", key, 0, "boost a " + d + " into the second Bernal"));
                    int handIdx = p.hand.indexOf(id);
                    if (handIdx >= 0) {
                        int cost = Operations.boostQuote(com.hf4all.game.bot.Sim.asCurrent(g, me),
                                List.of(new Operations.BoostItem(handIdx, null)), BernalStack.hasHome(p), null);
                        if (cost + params.economy.reserveAquas > p.aquas)
                            out.add(Asks.aquas(this, params, cost + params.economy.reserveAquas, g.year,
                                    "Aquas to boost a " + d + " into the second Bernal"));
                    }
                    boosted = true;
                }
                if (!boosted && lack != null) {
                    if (params.dirtside.pathEnabled && params.dirtside.pathBuilt) {
                        out.add(Asks.supportChain(this, params, bern.id, "the second Bernal's " + lack));
                        Boost own = supportResearch(g, me, bern, sup, zone, lack);
                        if (own != null) out.add(own);
                    } else {
                        List<String> deck = g.decks.get(lack);
                        String top = (deck != null && !deck.isEmpty()) ? deck.get(0) : null;
                        boolean helps = false;
                        if (top != null && com.hf4all.game.model.SimHooks.visible(g, top)) {
                            List<CardInst> plus = new ArrayList<>(sup);
                            plus.add(CardInst.patent(top, "w", 727000));
                            List<CardInst> withPlus = new ArrayList<>();
                            withPlus.add(bern);
                            withPlus.addAll(plus);
                            boolean gapHelps = "radiator".equals(lack) && SupportChainGoal.gap(withPlus, zone) < gapBefore;
                            helps = !lack.equals(SupportChainGoal.missing(bern, plus, zone)) || gapHelps;
                        }
                        if (helps) out.add(Asks.to(this, params, AcquireCardLeaf.NAME, Map.of("deck", lack, "card", top), "research a " + lack + " for the second Bernal"));
                        else out.add(Asks.to(this, params, AcquireCardLeaf.NAME, Map.of("deck", lack, "cycle", "yes"), "cycle the " + lack + " deck for the second Bernal"));
                    }
                }
            } else if (r != null && r.node.equals(s.node)) {
                RocketKit.Ship ship = carrier(g, me, s.cards);
                List<CardInst> all = new ArrayList<>(r.cards);
                all.addAll(s.cards);
                List<CardInst> keep;
                List<Integer> fetch;
                if (carry(g, me, ship, all) != null) {
                    List<Integer> uids = new ArrayList<>();
                    for (CardInst c : s.cards) if (c.uid != null) uids.add(c.uid);
                    out.add(Asks.transfer(this, params, key, "rocket", uids, "load the second Bernal into the Rocket"));
                } else if (atHome && (keep = leanKeep(g, me, s.cards)) != null) { // change 170 (B030): the lean carrier
                    List<Integer> park = new ArrayList<>();
                    for (CardInst c : r.cards) if (!keep.contains(c) && c.uid != null) park.add(c.uid);
                    if (!park.isEmpty() || r.allFts() > 0)
                        out.add(Asks.transferWithAllFts(this, params, "rocket", home, park,
                                "park the Rocket's other cards and its FTs at the Home Bernal: a lean carrier for the second Bernal"));
                } else if (atHome && (fetch = homeFetch(g, me, s.cards, s.node)) != null) // DP-04: the carrier's engine from the Home Bernal
                    out.add(Asks.transfer(this, params, home, "rocket", fetch, "take the carrier's cards from the Home Bernal into the Rocket for the second Bernal"));
                else out.add(thrifty());
            } else if (r != null && !StateOps.hasMoved(g, "rocket")) {
                out.add(Asks.transport(this, params, TransportGoal.args("bernal-pickup", "rocket", s.node, null), TransportGoal.Plan.flight(null),
                        "the Rocket to the second Bernal at " + map.name(s.node)));
            } else if (r == null) {
                List<Integer> launch = atHome ? homeCarrierUids(g, me, hs, s.cards) : List.of();
                if (!launch.isEmpty()) out.add(Asks.transfer(this, params, home, "rocket", launch, "launch a carrier Rocket from the Home Bernal for the second Bernal"));
                else out.add(thrifty());
            }
            return out;
        }
        int bi = handIndex(g, me);
        if (bi >= 0) {
            out.add(Asks.to(this, params, BuildBernalLeaf.NAME, Map.of("card", p.hand.get(bi)), "construct the second Bernal at the Home Bernal"));
            if (BernalStack.BUILD_COST + params.economy.reserveAquas > p.aquas)
                out.add(Asks.aquas(this, params, BernalStack.BUILD_COST + params.economy.reserveAquas, g.year, "Aquas to construct the second Bernal"));
        }
        else if (Operations.limitBlock(p, "bernal") != null && uselessHand(g, me) >= 0) { // change 149: the useless Hand Bernal goes to make room
            String id = p.hand.get(uselessHand(g, me));
            out.add(Asks.sale(this, params, id, "sell " + GameData.get().cards.def(id).front().name + ": no Factory of ours promotes it, room for one that does"));
        } else if (AcquireCardLeaf.available(g, me, "bernal")) {
            String top = g.decks.get("bernal").get(0);
            // change 149: a top that could not be promoted at any anchorage is cycled past, not bought
            if (!com.hf4all.game.model.SimHooks.visible(g, top) || promotable(g, me, top)) out.add(Asks.research(this, params, "bernal", false, "research a second Bernal"));
            else out.add(Asks.research(this, params, "bernal", true,
                    "cycle the bernal deck (research " + GameData.get().cards.def(top).front().name + " to sell) toward a Bernal promoted at our Factory"));
        }
        return out;
    }

    /**
     * Change 170: the anchored second Bernal's Lab promotion (2A5e, 2A3b) - the promotion where the engine offers it ({@code promote[card, at]}),
     * else a Colony on our Factory Adjacent to it whose Site matches its dome, and the Crew's flight there to found it.
     */
    private List<Boost> labAsks(GameState g, int me, Stack s) {
        List<Boost> out = new ArrayList<>();
        List<String> sites = promotionSites(g, me, s);
        if (sites.isEmpty()) return out;
        Player p = g.players.get(me);
        GameMap map = GameData.get().map;
        CardInst bern = s.cards.get(BernalStack.indexOfCard(s.cards));
        for (com.hf4all.game.engine.Promotion.Opt o : com.hf4all.game.engine.Promotion.options(g)) {
            if (o.owner != null || o.block != null) continue;
            CardInst c = p.stacks.get(o.key).cards.get(o.idx);
            if (c.uid != null && c.uid.equals(bern.uid)) {
                out.add(Asks.to(this, params, com.hf4all.game.bot.goals.leaf.PromoteLeaf.NAME, Map.of("card", String.valueOf(c.uid), "at", o.node), "promote the second Bernal into a Lab (" + o.why + ")"));
                return out;
            }
        }
        for (String site : sites) if (g.sites.get(site).colony) return out; // a Colony stands: the promotion waits for a free Operation
        String site = sites.get(0);
        out.add(Asks.colony(this, params, site, "a Colony at " + map.name(site) + " to promote the second Bernal into a Lab"));
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        if (loc != null && !site.equals(loc.node()) && p.stacks.rocket != null && !StateOps.hasMoved(g, "rocket"))
            out.add(Asks.transport(this, params, TransportGoal.args("crew", "rocket", site, null), null, "fly the Crew to " + map.name(site) + " for the Colony that promotes the second Bernal"));
        return out;
    }

    /**
     * The Hand support boosted next into the second Bernal: one that lowers what it lacks on its anchorage ({@code lack}; a generator only a
     * good one) - the first such card, or (DP-03, {@code dirtside.pathBuilt}) the lightest: the stack is the carrier's Cargo (replay
     * a7-s16148-y58 P0: Project Orion boosted as the reactor, the Rocket with the second Bernal aboard was past the 32 limit). Null with none.
     */
    private String handSupport(GameState g, Player p, CardInst bern, List<CardInst> sup, String zone, String lack) {
        CardDb db = GameData.get().cards;
        boolean lightest = params.dirtside.pathEnabled && params.dirtside.pathBuilt;
        String best = null;
        for (String id : p.hand) {
            if (Contracts.isContract(id)) continue;
            String d = db.deckOf(id);
            if (!SupportChainGoal.SUPPORTS.contains(d) || ("generator".equals(d) && !BernalKit.goodGenerator(g, p, id))) continue;
            List<CardInst> plus = new ArrayList<>(sup);
            plus.add(CardInst.patent(id, "w", 726000));
            if (lack.equals(SupportChainGoal.missing(bern, plus, zone))) continue;
            if (!lightest) return id;
            if (best == null || com.hf4all.game.engine.Cards.sideStats(id, "w").massOr0() < com.hf4all.game.engine.Cards.sideStats(best, "w").massOr0()) best = id;
        }
        return best;
    }

    /**
     * DP-03: the Hand support the second Bernal takes next ({@link #handSupport}) is held - never a spare card to sell. Replay a8-s16148-y58
     * P0: Project Orion, the reactor in the Hand at Y58, was gone by Y67 and a reactor was researched anew (supported Y74).
     */
    @Override public java.util.Set<String> reservedCards(GameState g, int me) {
        if (!params.dirtside.pathEnabled || !params.dirtside.pathBuilt) return java.util.Set.of();
        Player p = g.players.get(me);
        Stack s = BernalKit.bernalStack(p);
        String home = BernalStack.homeKey(p);
        Stack hs = home == null ? null : p.stacks.get(home);
        if (s == null || hs == null || !hs.node.equals(s.node) || p.hand.isEmpty()) return java.util.Set.of(); // the cheap part first: asked at every decision
        Map<Object, Object> memo = ctx == null ? null : ctx.memo();
        Object mk = List.of("dirtsideReserved", me, List.copyOf(p.hand), com.hf4all.game.util.Json.write(s), com.hf4all.game.util.Json.write(hs), FactoryNetworkGoal.claimsSignature(g));
        if (memo != null && memo.get(mk) instanceof java.util.Set<?> hit) { @SuppressWarnings("unchecked") java.util.Set<String> h = (java.util.Set<String>) hit; return h; }
        java.util.Set<String> out = reserved(g, me, p, s, hs);
        if (memo != null) memo.put(mk, out);
        return out;
    }

    private java.util.Set<String> reserved(GameState g, int me, Player p, Stack s, Stack hs) {
        List<Anchorage> as = active(g, me) ? anchorages(g, me) : List.of();
        if (as.isEmpty() || operationalOnAnAnchorage(g, me, s.cards)) return java.util.Set.of();
        List<CardInst> with = new ArrayList<>(s.cards);
        with.addAll(homeSpares(g, me, hs));
        String zone = GameData.get().map.zoneOf(as.get(0).node());
        CardInst bern = s.cards.get(BernalStack.indexOfCard(s.cards));
        List<CardInst> sup = new ArrayList<>();
        for (CardInst c : with) if (c != bern) sup.add(c);
        String lack = SupportChainGoal.missing(bern, sup, zone);
        String hand = lack == null ? null : handSupport(g, p, bern, sup, zone, lack);
        return hand == null ? java.util.Set.of() : java.util.Set.of(hand);
    }

    /**
     * DP-03: the research of the support deck the second Bernal lacks on its anchorage by its own count ({@code sup}: its stack, the Home
     * Bernal's spares) - the deck's top when it lowers what is lacking (or is not visible), else the deck cycled; the useless Hand cards
     * discarded with it where the academia limit bars the research. {@code support-chain} counts every support we own in the Bank's zone
     * (the Home Bernal's own, the Rocket's): it read "supported" and asked for nothing (contracts a1-on-s66680 P1 Y66: the Bernal card
     * alone in its stack, the only ask "the second Bernal's generator", no research among the candidates for 19 Turns).
     */
    private Boost supportResearch(GameState g, int me, CardInst bern, List<CardInst> sup, String zone, String lack) {
        List<String> deck = g.decks.get(lack);
        if (deck == null || deck.isEmpty()) return null;
        String top = deck.get(0);
        boolean helps = !com.hf4all.game.model.SimHooks.visible(g, top);
        if (!helps && (!"generator".equals(lack) || BernalKit.goodGenerator(g, g.players.get(me), top))) {
            List<CardInst> plus = new ArrayList<>(sup);
            plus.add(CardInst.patent(top, "w", 726001));
            helps = !lack.equals(SupportChainGoal.missing(bern, plus, zone));
        }
        Map<String, String> m = new java.util.LinkedHashMap<>();
        m.put("deck", lack);
        if (!helps) m.put("cycle", "yes");
        m.put(AcquireCardLeaf.CLEAR, "yes");
        String name = GameData.get().cards.def(top).front().name;
        return Asks.to(this, params, AcquireCardLeaf.NAME, m, helps ? "research " + name + ": the second Bernal's " + lack : "cycle the " + lack + " deck past " + name + ": the second Bernal's " + lack);
    }

    /** The ask for a Rocket engine of at most {@link #CARRIER_FUEL} fuel per Burn to carry the second Bernal. */
    private Boost thrifty() {
        return Asks.to(this, params, GoodRocketGoal.NAME, Map.of("fuel", String.valueOf((int) CARRIER_FUEL)), "a Rocket engine of at most 2 fuel per Burn to carry the second Bernal");
    }

    /** A support card of a Bernal stack (a generator, reactor or radiator with a uid; never the Crew, a Colonist or a Bernal card). */
    private static boolean isSupport(CardInst c) {
        return c.crew == null && c.uid != null && !BernalStack.isBernalCard(c) && SupportChainGoal.SUPPORTS.contains(GameData.get().cards.deckOf(c.id));
    }

    /** The Rocket kit's card ids (never taken from the Home Bernal). */
    private java.util.Set<String> kitIds(GameState g, int me) {
        java.util.Set<String> kit = new java.util.HashSet<>();
        if (ctx != null) for (Goal goal : ctx.goals()) if (goal instanceof GoodRocketGoal rg) kit.addAll(rg.kitIds(g, me));
        return kit;
    }

    /**
     * The Home Bernal's supports it can spare (it stays Operational without them; never the Rocket kit's), the last boosted first (change 82, seed
     * 59 P0 Y61-Y84: the ask took the Home Bernal's own reactor and generator along, and the second Bernal waited at home for 23 years).
     */
    private List<CardInst> homeSpares(GameState g, int me, Stack hs) {
        java.util.Set<String> kit = kitIds(g, me);
        List<CardInst> out = new ArrayList<>();
        List<CardInst> left = new ArrayList<>(hs.cards);
        boolean homeWorks = worksNow(left, hs.node);
        for (CardInst c : hs.cards.reversed()) {
            if (!isSupport(c) || kit.contains(c.id)) continue;
            List<CardInst> less = new ArrayList<>(left);
            less.remove(c);
            if (!homeWorks || worksNow(less, hs.node)) { left = less; out.add(c); }
        }
        return out;
    }

    /**
     * Change 170: the fewest supports - of the second Bernal's stack {@code own} first, then of {@code extra} - with which its Bernal card is
     * Operational on an anchorage, the Bernal card first; null when no set of up to 4 does. Memoised per position.
     */
    List<CardInst> minimalSet(GameState g, int me, List<CardInst> own, List<CardInst> extra) {
        int bi = BernalStack.indexOfCard(own);
        if (bi < 0) return null;
        List<Anchorage> as = anchorages(g, me);
        Map<Object, Object> memo = ctx == null ? null : ctx.memo();
        Object mk = List.of("dirtsideMinimal", me, own.stream().map(c -> String.valueOf(c.uid) + c.side).toList(), extra.stream().map(c -> String.valueOf(c.uid) + c.side).toList(), as);
        if (memo != null && memo.containsKey(mk)) { @SuppressWarnings("unchecked") List<CardInst> m = (List<CardInst>) memo.get(mk); return m; }
        CardInst bern = own.get(bi);
        List<CardInst> sup = new ArrayList<>();
        for (CardInst c : own) if (isSupport(c)) sup.add(c);
        int ownN = sup.size();
        for (CardInst c : extra) if (isSupport(c) && !sup.contains(c)) sup.add(c);
        List<CardInst> best = null;
        int bestForeign = Integer.MAX_VALUE;
        for (int n = 0; n <= Math.min(4, sup.size()) && best == null; n++) {
            for (List<CardInst> set : subsets(sup, n)) {
                List<CardInst> with = new ArrayList<>(set);
                with.add(0, bern);
                boolean ok = false;
                for (Anchorage a : as) if (operationalAt(with, a.node())) { ok = true; break; }
                if (!ok) continue;
                int foreign = 0;
                for (CardInst c : set) if (sup.indexOf(c) >= ownN) foreign++;
                if (foreign < bestForeign) { best = with; bestForeign = foreign; }
            }
        }
        if (memo != null) memo.put(mk, best);
        return best;
    }

    /**
     * Change 170: the second Bernal's stack carries no support it does not need on an anchorage - none can be dropped with the Bernal still
     * Operational there; away from the Home Bernal (no place to leave a spare) it counts as lean. Loop g19-s95254 P1 Y62-Y84: the Home Bernal's
     * ten spare supports moved into it (Dry Mass 22), no Rocket engine of at most 2 fuel per Burn lifted it, and it never left GEO.
     */
    boolean lean(GameState g, int me, Stack s) {
        Player p = g.players.get(me);
        String home = BernalStack.homeKey(p);
        Stack hs = home == null ? null : p.stacks.get(home);
        if (hs == null || !hs.node.equals(s.node)) return true;
        for (CardInst c : s.cards) {
            if (!isSupport(c)) continue;
            List<CardInst> less = new ArrayList<>(s.cards);
            less.remove(c);
            if (operationalOnAnAnchorage(g, me, less)) return false;
        }
        return true;
    }

    /**
     * From the Home Bernal into the second Bernal standing with it: while it is not Operational on an anchorage, the fewest of the Home Bernal's
     * spare supports that make it so ({@link #minimalSet}; none while no set of them does - change 170), and an Industrialist of ours (its free
     * anchoring at the anchorage, spec section 5.2).
     */
    private List<Boost> fromHome(GameState g, int me, Stack hs, String home, String key, boolean supports) {
        List<Boost> out = new ArrayList<>();
        Stack s = g.players.get(me).stacks.get(key);
        List<Integer> uids = new ArrayList<>(), colonists = new ArrayList<>();
        if (supports) {
            List<CardInst> spares = homeSpares(g, me, hs);
            List<CardInst> set = minimalSet(g, me, s.cards, spares);
            if (set != null) for (CardInst c : set) if (spares.contains(c)) uids.add(c.uid);
        }
        for (CardInst c : hs.cards.reversed())
            if (c.uid != null && com.hf4all.game.engine.Colonists.isColonist(c) && "industrialist".equals(com.hf4all.game.engine.Cards.stats(c).profession)) colonists.add(c.uid);
        if (!uids.isEmpty()) out.add(Asks.transfer(this, params, home, key, uids, "supports from the Home Bernal into the second Bernal"));
        if (!colonists.isEmpty()) out.add(Asks.transfer(this, params, home, key, colonists, "the Industrialist into the second Bernal"));
        return out;
    }


    /** A Bernal card is worth keeping for this goal while it is pursued. */
    @Override public double cardValue(GameState g, int me, String cardId) {
        if (Contracts.isContract(cardId) || !active(g, me) || !"bernal".equals(GameData.get().cards.deckOf(cardId))) return 0;
        // change 149: only a Bernal we could promote at an anchorage of ours, and none while another such second Bernal is ours already
        if (!promotable(g, me, cardId)) return 0;
        int hi = handIndex(g, me);
        boolean other = BernalKit.bernalStack(g.players.get(me)) != null || aboard(g.players.get(me)) || anchoredSecond(g.players.get(me)) != null
                || hi >= 0 && !g.players.get(me).hand.get(hi).equals(cardId);
        return other ? 0 : 50;
    }

    /** Glitch dependency of the second Bernal's stack ({@link Glitches#boost}) and the asks ({@link #asks}). */
    @Override public List<Boost> boosts(GameState g, int me, GoalContext ctx) {
        Player p = g.players.get(me);
        Stack s = BernalKit.bernalStack(p);
        List<Boost> out = new ArrayList<>(s == null ? List.of() : Glitches.boost(g, me, this, params, BernalKit.keyOf(p, s)));
        out.addAll(asks(g, me));
        return out;
    }
}
