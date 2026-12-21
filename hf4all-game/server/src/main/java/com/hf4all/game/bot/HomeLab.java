package com.hf4all.game.bot;

import com.hf4all.game.bot.goals.DirtsideBernalGoal;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.data.Rules;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Colonists;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.Promotion;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The Home Bernal upgraded into a Lab ({@code homeLab.*}, used by {@link HybridBot}): a committed multi-Turn plan run before the
 * {@link GoalBot}'s Turn.
 * <ol>
 *   <li><b>Start</b>: our Home Bernal unpromoted, a Space next to a Colony of ours of its dome type (2A3b) where it may anchor (2A5a) and,
 *       under Module 4, whose Colony becomes its Dirtside (4C7e); the supports that make it Operational there boosted to the Home Bernal
 *       (2B3e); then it unanchors and travels either on its own triangle with a full Fuel Strip of free dirt (2B6c), or as Cargo of the
 *       Rocket (2B1b, {@code homeLab.cargo}: a strong Rocket - a Terawatt thruster - is faster), unloaded into a Bernal Figure on arrival.</li>
 *   <li><b>Out</b>: one leg a Turn along the planner's route; on the Space it anchors (an Operation, or the Industrialist's free action).</li>
 *   <li><b>Promote</b>: the promotion (an Operation, or the Prospector's free action) at the Colony of its dome.</li>
 *   <li><b>Decide</b>: back to a free Home Orbit when that is worth more than staying as a Dirtside Bernal. Anchoring decommissioned its
 *       supports (2A5b; the patents went back to the Hand), so the way back needs a generator again: a spare boosted at the start, one
 *       ET-produced at its Dirtside Factory straight into the Bernal Stack (2A7e, {@code etRepower}), or one delivered by the Rocket
 *       ({@code deliver}): boosted to LEO and picked up there, or ET-produced into the Rocket at another Factory of ours, the nearer pickup. The way back is flown again on its own triangle or as the Rocket's Cargo.</li>
 * </ol>
 * While the Bernal is ours to move the {@link com.hf4all.game.bot.goals.HomeBernalGoal} and the second-Bernal goal are muted, and the Rocket
 * is held ({@link StackHolds}) while it carries the Bernal or its generator; a trip that makes no progress for {@code homeLab.maxStuckTurns}
 * Turns is given back to the goals.
 */
final class HomeLab {

    enum Phase { IDLE, OUT, CARRY, PROMOTE, REPOWER, DELIVER, BACK, CARRY_BACK, DONE }

    /** How the return's generator comes: already aboard (a spare), ET-produced at the Dirtside, or delivered by the Rocket. */
    enum Gen { SPARE, ET, DELIVER }

    private static final String ROCKET = StateOps.ROCKET;

    private final int pi;
    private final BotParams params;
    private final DecisionLog log;

    private Phase phase = Phase.IDLE;
    /** The Bernal Stack's key (while it rides in the Rocket: the key it had, or the Figure it is unloaded into). */
    private String key;
    private String target;
    private boolean wantReturn;
    private boolean cargoOut;
    /** The uids of the cards the Rocket carries for the trip (the Bernal, its supports, its Colonists). */
    private final Set<Integer> carried = new HashSet<>();
    /** DELIVER: the generator's card id and, once boosted, its uid. */
    private String deliverId;
    private int deliverUid = -1;
    /** DELIVER: where the Rocket picks the generator up - null for LEO (boosted), else the Site of our Factory that ET-produces it into the Rocket. */
    private String deliverSite;
    private int stuck;
    /** This Turn's flight waited on purpose: the route's first moving leg belongs to a later Turn ({@link RoutePlan#legNow}), no lack of progress. */
    private boolean waited;
    private String lastNode;
    private String turnKey = "";
    private GameState holdState;

    HomeLab(int pi, BotParams params, DecisionLog log) {
        this.pi = pi;
        this.params = params;
        this.log = log;
    }

    Phase phase() { return phase; }

    /** The Home Bernal goal (and the second-Bernal goal) stay out of the way while the trip runs. */
    boolean muting() { return phase != Phase.IDLE && phase != Phase.DONE; }

    /** Is the Rocket held by the trip: carrying the Bernal or its generator, or waiting at the Bernal to carry it home. */
    private boolean holdsRocket() {
        return switch (phase) {
            case CARRY, CARRY_BACK, DELIVER -> true;
            case PROMOTE, REPOWER -> cargoOut && wantReturn;
            default -> false;
        };
    }

    private static int yearsLeft(GameState g) { return g.config.cycles * 12 - g.year; }

    private static GameMap map() { return GameData.get().map; }

    private void note(GameState g, String s) { if (log != null) log.note(g, pi, "home-lab: " + s); }

    /** Once per Turn, before the goals: start, continue or end the trip. */
    void turn(GameOps ops, RoutePlanner routes) {
        GameState g = ops.state();
        String tk = g.year + ":" + g.turnNo + ":" + g.current;
        if (tk.equals(turnKey)) return;
        turnKey = tk;
        waited = false;
        if (!params.homeLab.enabled || !StateOps.hasModule(g, "m2") || phase == Phase.DONE) { release(g); return; }
        StackHolds.bypass(() -> {
            try {
                switch (phase) {
                    case IDLE -> start(ops, routes);
                    case OUT -> out(ops, routes);
                    case CARRY -> carry(ops, routes);
                    case PROMOTE -> promote(ops, routes);
                    case REPOWER -> repower(ops, routes);
                    case DELIVER -> deliver(ops, routes);
                    case BACK -> back(ops, routes);
                    case CARRY_BACK -> carryBack(ops, routes);
                    default -> { }
                }
            } catch (RuntimeException e) {
                note(ops.state(), "error " + e + " - the trip ends here");
                phase = Phase.DONE;
            }
            return null;
        });
        GameState now = ops.state();
        Set<String> holds = new HashSet<>();
        if (holdsRocket()) holds.add(ROCKET);
        // The Bernal on its own triangle (OUT / BACK), also through a Turn it waits for its leg (RoutePlan.legNow): the goals play the Turn
        // around it (other plans go on), but none moves it, unanchors it or takes its cards.
        if ((phase == Phase.OUT || phase == Phase.BACK) && key != null && now.players.get(pi).stacks.get(key) != null) holds.add(key);
        if (!holds.isEmpty()) { StackHolds.set(now, pi, holds); holdState = now; }
        else release(now);
        if (now.pending != null) turnKey = ""; // a decision opened (an exomigration): the step resumes once it is made
    }

    private void release(GameState g) {
        if (holdState != null || !StackHolds.held(g, pi).isEmpty()) StackHolds.set(g, pi, Set.of());
        holdState = null;
    }

    /* ------------------------------------------------------------------ start */

    /** A Space where the Bernal may anchor next to a Colony of ours of its dome type, with the hydration of the Factories that become its Dirtsides. */
    record Target(String node, int hydration, int dirtsides) {}

    static List<Target> targets(GameState g, int me, CardDb.Dome dome) {
        List<Target> out = new ArrayList<>();
        if (dome == null) return out;
        Set<String> taken = new HashSet<>();
        for (BernalStack.Dirtside d : BernalStack.dirtsides(g)) taken.add(d.site());
        Set<String> seen = new HashSet<>();
        for (String id : StateOps.siteIds(g)) {
            Site st = g.sites.get(id);
            if (st == null || !st.factory || !st.colony || st.claim == null || st.claim != me || taken.contains(id) || Operations.isLuna(id)) continue;
            if (Promotion.colonyKind(dome, map().node(id)) == null) continue;
            for (String n : DirtsideBernalGoal.anchorSpaces(id)) {
                if (!seen.add(n) || !legal(g, n) || !map().adjacentSites(n).contains(id)) continue;
                int hyd = 0, ds = 0;
                for (String s : map().adjacentSites(n)) {
                    Site t = g.sites.get(s);
                    if (t == null || !t.factory || taken.contains(s) || Operations.isLuna(s)) continue;
                    hyd += map().node(s).water;
                    ds++;
                }
                out.add(new Target(n, hyd, ds));
            }
        }
        return out;
    }

    private static boolean legal(GameState g, String node) {
        GameMap.Node n = map().node(node);
        if (n == null || n.isSite() || n.land > 0 || n.haz != null || "radhaz".equals(n.t) || "decorative".equals(n.t) || BernalStack.isHomeOrbit(node)) return false;
        for (Player q : g.players) for (String k : BernalStack.KEYS) {
            Stack t = q.stacks.get(k);
            if (t != null && BernalStack.isAnchored(t) && node.equals(t.node)) return false;
        }
        return true;
    }

    /** The free Home Orbits (no Anchored Bernal there). */
    static List<String> freeHomeOrbits(GameState g) {
        List<String> out = new ArrayList<>();
        for (Rules.HomeOrbit h : GameData.get().rules.homeOrbits) if (legalHome(g, h.node())) out.add(h.node());
        return out;
    }

    private static boolean legalHome(GameState g, String node) {
        for (Player q : g.players) for (String k : BernalStack.KEYS) {
            Stack t = q.stacks.get(k);
            if (t != null && BernalStack.isAnchored(t) && node.equals(t.node)) return false;
        }
        return true;
    }

    private static boolean supportDeck(String id) {
        String d = GameData.get().cards.deckOf(id);
        return "generator".equals(d) || "reactor".equals(d) || "radiator".equals(d);
    }

    private static boolean operational(List<CardInst> cards, String zone, boolean pushed, boolean anchoring) {
        int bi = BernalStack.indexOfCard(cards);
        if (bi < 0) return false;
        Cards.Analysis an = Cards.analyze(cards, zone, pushed, anchoring);
        return Cards.operational(an, bi);
    }

    /** The smallest set of Hand supports (indices) that, with {@code base}, makes the Bernal Operational at home and at {@code zone}; null if none. */
    private static List<Integer> supportSet(Player p, List<CardInst> base, Set<Integer> exclude, String homeZone, String zone, boolean pushed, boolean noRadiators) {
        if (operational(base, homeZone, pushed, true) && operational(base, zone, pushed, true)) return List.of();
        List<Integer> cand = new ArrayList<>();
        for (int i = 0; i < p.hand.size(); i++) {
            String id = p.hand.get(i);
            if (exclude.contains(i) || Contracts.isContract(id) || !supportDeck(id)) continue;
            if (noRadiators && "radiator".equals(GameData.get().cards.deckOf(id))) continue;
            cand.add(i);
        }
        List<Integer> best = null;
        int bestMass = Integer.MAX_VALUE;
        int n = cand.size();
        for (int mask = 1; mask < (1 << Math.min(n, 8)); mask++) {
            if (Integer.bitCount(mask) > 3) continue;
            List<Integer> pick = new ArrayList<>();
            List<CardInst> cards = new ArrayList<>(base);
            int mass = 0;
            for (int b = 0; b < Math.min(n, 8); b++) if ((mask & (1 << b)) != 0) {
                int hi = cand.get(b);
                pick.add(hi);
                CardInst c = CardInst.patent(p.hand.get(hi), "w", -1 - hi);
                cards.add(c);
                mass += Cards.stats(c).massOr0();
            }
            if (mass >= bestMass) continue;
            if (operational(cards, homeZone, pushed, true) && operational(cards, zone, pushed, true)) { best = pick; bestMass = mass; }
        }
        return best;
    }

    /** A way to travel: the route, and for the Rocket the tanks loaded at the Bank first. */
    private record Way(RoutePlan rp, boolean cargo, int tanks, double cost, double pLoss) {}

    /**
     * The chance a Belt Roll on the way takes a card of stack {@code k} (the Bernal, its generator): the worse of the route's planned worst
     * roll and its first leg flown in this year's season (the red penalty; net thrust 0, conservative). 85747 P2 Y43: the Bernal crossed
     * Radiation Belt #93 in the red at net 1, the roll took its H2-O2 Fuel Cell, it reached Lagrange #894 unable to anchor (not Operational).
     */
    private static double beltLoss(GameState g, int pi, String k, RoutePlan rp) {
        Player p = g.players.get(pi);
        Stack s = p.stacks.get(k);
        if (s == null || rp == null) return 0;
        return Math.max(BeltRisk.pFailOfWorst(s.cards, rp.worstBelt), BeltRisk.pFailNow(g, p, s.cards, rp, 0));
    }

    private void start(GameOps ops, RoutePlanner routes) {
        GameState g = ops.state();
        Player p = g.players.get(pi);
        if (g.move != null || g.pending != null || g.turn.op != null) return;
        if (yearsLeft(g) < params.homeLab.minYearsLeft) return;
        String hk = BernalStack.homeKey(p);
        if (hk == null) return;
        Stack hs = p.stacks.get(hk);
        int bi = BernalStack.indexOfCard(hs.cards);
        if (bi < 0 || Promotion.isPromoted(hs.cards.get(bi))) return;
        if (StateOps.hasMoved(g, hk)) return;
        // What travels with it: everything but the Crew (2B6d: the Crew goes to LEO with the Bank); other cards only up to maxExtraMass.
        List<CardInst> base = new ArrayList<>();
        int extra = 0;
        for (CardInst c : hs.cards) {
            if (c.crew != null && c.crew.equals(p.crew)) continue;
            base.add(c);
            if (c == hs.cards.get(bi) || Colonists.isColonist(c) || c.crew != null) continue;
            extra += Cards.stats(c).massOr0();
        }
        if (extra > params.homeLab.maxExtraMass) return;
        CardDb.Dome dome = Cards.stats(hs.cards.get(bi)).dome;
        List<Target> ts = targets(g, pi, dome);
        if (ts.isEmpty()) return;
        boolean pushed = StateOps.hasPowersat(g, p);
        String homeZone = map().zoneOf(hs.node);
        int years = yearsLeft(g);
        BotParams.HomeLab hl = params.homeLab;
        String cardName = Cards.stats(hs.cards.get(bi)).name;
        boolean perDirtside = cardName != null && (cardName.contains("Climate") || cardName.contains("Tourism"));
        boolean rocketHere = rocketFree(g, p, hs.node);

        double bestNet = Double.NEGATIVE_INFINITY;
        Target bestT = null;
        List<Integer> bestOut = null, bestSpare = null;
        boolean bestReturn = false;
        Way bestWay = null;
        String bestGen = null;
        List<String> notes = new ArrayList<>();
        for (Target t : ts) {
            String zone = map().zoneOf(t.node());
            List<Integer> outSet = supportSet(p, base, Set.of(), homeZone, zone, pushed, false);
            if (outSet == null) { notes.add(t.node() + ": no supports"); continue; }
            int cost = boostCost(g, outSet, true);
            if (cost > p.aquas - params.economy.reserveAquas) { notes.add(t.node() + ": boost " + cost + " Aquas"); continue; }
            // The way out: on its own triangle, or as the Rocket's Cargo.
            Way self = selfWay(g, routes, hk, outSet, t.node());
            Way cargo = rocketHere && hl.cargo ? cargoWay(g, routes, hk, outSet, t.node(), cost) : null;
            double maxLoss = params.homeBernal.maxBeltLossP;
            if (self != null && self.pLoss() > maxLoss) { notes.add(String.format(java.util.Locale.ROOT, "%s: own triangle belt loss p=%.2f", t.node(), self.pLoss())); self = null; }
            if (cargo != null && cargo.pLoss() > maxLoss) { notes.add(String.format(java.util.Locale.ROOT, "%s: in the Rocket belt loss p=%.2f", t.node(), cargo.pLoss())); cargo = null; }
            Way way = self == null ? cargo : cargo == null || self.cost() <= cargo.cost() ? self : cargo;
            if (way == null) { notes.add(t.node() + ": no route"); continue; }
            double trip = way.cost() + cost * hl.aquaValue;
            double stay = t.hydration() + (perDirtside ? 2.0 * t.dirtsides() : 0) + hl.stayBias - (6 + hl.homeYearValue * Math.max(0, years - way.rp().turns));
            // The way back: a generator again (a spare now, ET-produced at the Dirtside, delivered by the Rocket), then the same way home.
            List<CardInst> stripped = new ArrayList<>();
            for (CardInst c : base) if (BernalStack.isBernalCard(c) || Colonists.isColonist(c) || c.crew != null) stripped.add(c);
            double genCost = Double.POSITIVE_INFINITY;
            String gen = null;
            List<Integer> spare = supportSet(p, stripped, new HashSet<>(outSet), homeZone, zone, pushed, true);
            if (spare != null) {
                int both = boostCost(g, concat(outSet, spare), true);
                if (both <= p.aquas - params.economy.reserveAquas) { genCost = (both - cost) * hl.aquaValue; gen = "spare"; }
            }
            if (hl.etRepower && etPossible(g, p, stripped, t.node(), homeZone, pushed) && hl.turnCost < genCost) { genCost = hl.turnCost; gen = "ET at the Dirtside"; }
            if (hl.deliver && p.stacks.rocket != null && genCost == Double.POSITIVE_INFINITY && (handGenerator(p, stripped, homeZone, zone, pushed) >= 0 || etAnywhere(g, p, stripped, homeZone, zone, pushed))) {
                genCost = (way.rp().turns + 3) * (hl.turnCost + hl.rocketTurnCost) * 0.5 + 4 * hl.aquaValue;
                gen = "delivered by the Rocket";
            }
            double ret = Double.NEGATIVE_INFINITY;
            if (gen != null) ret = -(way.rp().turns + 1) * (hl.turnCost + (way.cargo() ? hl.rocketTurnCost : 0)) - genCost - (way.rp().worstBelt > 0 ? hl.beltCost : 0);
            boolean back = ret > stay;
            double net = hl.promoValue + hl.colonistValue + Math.max(stay, ret) - trip;
            notes.add(String.format(java.util.Locale.ROOT, "%s: hyd %d, %s %d turns, boost %d, stay %.1f, return %.1f (%s), net %.1f", t.node(), t.hydration(),
                    way.cargo() ? "in the Rocket" : "own triangle", way.rp().turns, cost, stay, ret, gen, net));
            if (net > bestNet) {
                bestNet = net; bestT = t; bestOut = outSet; bestSpare = back && "spare".equals(gen) ? spare : List.of(); bestReturn = back; bestWay = way; bestGen = gen;
            }
        }
        if (bestT == null || bestNet < hl.minGain) {
            if (!notes.isEmpty() && g.sim == null && g.year % 4 == 0) note(g, "no start (" + String.join("; ", notes) + ")");
            return;
        }
        List<Integer> cargo = concat(bestOut, bestSpare);
        note(g, "start: " + cardName + " to " + map().name(bestT.node()) + " (" + bestWay.rp().turns + " Turns " + (bestWay.cargo() ? "in the Rocket" : "on its own triangle") + ", "
                + (bestReturn ? "then home, the generator " + bestGen : "stays as a Dirtside Bernal") + "; " + String.join("; ", notes) + ")");
        if (!cargo.isEmpty()) {
            List<Map<String, Object>> items = new ArrayList<>();
            for (int hi : cargo) items.add(Map.of("handIdx", hi));
            if (!ops.exec(Cmd.of("ops.boost", items, null, true).labeled("home-lab: the Bernal's supports to the Home Bernal"))) {
                note(ops.state(), "the boost was refused: " + ops.lastRefusal());
                return;
            }
        }
        key = hk;
        target = bestT.node();
        wantReturn = bestReturn;
        cargoOut = bestWay.cargo();
        stuck = 0;
        lastNode = null;
        if (cargoOut) {
            if (bestWay.tanks() > 0 && !ops.exec(Cmd.of("actions.loadFuel", "leo", bestWay.tanks(), "water", ROCKET).labeled("home-lab: fuel the Rocket for the Bernal")))
                note(ops.state(), "the fuel was refused: " + ops.lastRefusal());
            if (!ops.exec(Cmd.of("actions.unanchor", hk, 0).labeled("home-lab: unanchor the Home Bernal for the Rocket"))) {
                note(ops.state(), "the unanchoring was refused: " + ops.lastRefusal());
                phase = Phase.DONE;
                return;
            }
            if (!load(ops, hk)) { phase = Phase.DONE; return; }
            phase = Phase.CARRY;
            carry(ops, routes);
            return;
        }
        g = ops.state();
        p = g.players.get(pi);
        int tanks = BernalStack.maxDirtTanks(p, hk);
        if (!ops.exec(Cmd.of("actions.unanchor", hk, tanks).labeled("home-lab: unanchor the Home Bernal with " + tanks + " dirt tanks"))) {
            note(ops.state(), "the unanchoring was refused: " + ops.lastRefusal());
            phase = Phase.DONE;
            return;
        }
        phase = Phase.OUT;
        out(ops, routes);
    }

    /** Our Rocket on {@code node}, not moved this Turn, carrying no Bernal card. */
    private static boolean rocketFree(GameState g, Player p, String node) {
        Stack r = p.stacks.rocket;
        return r != null && node.equals(r.node) && !StateOps.hasMoved(g, ROCKET) && !BernalStack.holdsCard(r);
    }

    /** Every card of the unanchored Bernal Stack {@code k} into the Rocket (the Bernal Stack dissolves, its Figure is free again). */
    private boolean load(GameOps ops, String k) {
        Player p = ops.state().players.get(pi);
        Stack s = p.stacks.get(k);
        if (s == null) return false;
        List<Integer> idxs = new ArrayList<>();
        carried.clear();
        for (int i = 0; i < s.cards.size(); i++) {
            CardInst c = s.cards.get(i);
            if (c.crew != null && c.crew.equals(p.crew)) continue;
            idxs.add(i);
            carried.add(c.uid);
        }
        int fts = s.ftsOr0();
        if (!ops.exec(Cmd.of("actions.transfer", k, ROCKET, idxs, fts, 0).labeled("home-lab: the Bernal into the Rocket as Cargo"))) {
            note(ops.state(), "loading the Bernal into the Rocket was refused: " + ops.lastRefusal());
            return false;
        }
        return true;
    }

    /** The Rocket's carried cards into a free Bernal Figure here (2B1: a new Bernal Stack); the Figure's key, null if refused. */
    private String unload(GameOps ops) {
        GameState g = ops.state();
        Player p = g.players.get(pi);
        Stack r = p.stacks.rocket;
        List<String> free = BernalStack.freeFigures(p);
        if (r == null || free.isEmpty()) { note(g, "no Bernal Figure free to unload the Bernal"); return null; }
        List<Integer> idxs = new ArrayList<>();
        for (int i = 0; i < r.cards.size(); i++) if (carried.contains(r.cards.get(i).uid)) idxs.add(i);
        if (idxs.stream().noneMatch(i -> BernalStack.isBernalCard(r.cards.get(i)))) { note(g, "the Bernal card left the Rocket"); return null; }
        String fig = key != null && free.contains(key) ? key : free.get(0);
        if (!ops.exec(Cmd.of("actions.transfer", ROCKET, fig, idxs, 0, 0).labeled("home-lab: unload the Bernal from the Rocket"))) {
            note(ops.state(), "unloading the Bernal was refused: " + ops.lastRefusal());
            return null;
        }
        carried.clear();
        return fig;
    }

    private static List<Integer> concat(List<Integer> a, List<Integer> b) {
        List<Integer> out = new ArrayList<>(a);
        for (int x : b) if (!out.contains(x)) out.add(x);
        return out;
    }

    private static int boostCost(GameState g, List<Integer> hand, boolean toHome) {
        if (hand.isEmpty()) return 0;
        List<Operations.BoostItem> items = new ArrayList<>();
        for (int hi : hand) items.add(new Operations.BoostItem(hi, null));
        try {
            GameState c = Sim.asCurrent(g, g.current);
            return Operations.boostQuote(c, items, toHome, null);
        } catch (RuntimeException e) {
            return Integer.MAX_VALUE / 4;
        }
    }

    private Simulator boosted(GameState real, List<Integer> supports) {
        Simulator sim = new Simulator(real, pi, params);
        if (!supports.isEmpty()) {
            List<Map<String, Object>> items = new ArrayList<>();
            for (int hi : supports) items.add(Map.of("handIdx", hi));
            if (!sim.exec(Cmd.of("ops.boost", items, null, true))) return null;
        }
        return sim;
    }

    /** The Bernal on its own triangle after the boost of {@code supports} and the unanchoring with a full Fuel Strip of dirt. */
    private Way selfWay(GameState real, RoutePlanner routes, String hk, List<Integer> supports, String node) {
        Simulator sim = boosted(real, supports);
        if (sim == null) return null;
        Player sp = sim.state().players.get(pi);
        if (!sim.exec(Cmd.of("actions.unanchor", hk, BernalStack.maxDirtTanks(sp, hk)))) return null;
        RoutePlan rp = route(sim.state(), routes, hk, List.of(node), null);
        if (rp == null) return null;
        return new Way(rp, false, 0, rp.turns * params.homeLab.turnCost + (rp.worstBelt > 0 ? params.homeLab.beltCost : 0), beltLoss(sim.state(), pi, hk, rp));
    }

    /** The Bernal as the Rocket's Cargo: the boost, the Rocket fuelled at the Bank (fewest tanks that find a route), the unanchoring, the loading. */
    private Way cargoWay(GameState real, RoutePlanner routes, String hk, List<Integer> supports, String node, int boost) {
        BotParams.HomeLab hl = params.homeLab;
        int purse = real.players.get(pi).aquas - params.economy.reserveAquas - boost;
        for (int tanks = 0; tanks <= Math.min(purse, 24); tanks += tanks < 4 ? 2 : 4) {
            Simulator sim = boosted(real, supports);
            if (sim == null) return null;
            if (tanks > 0 && !sim.exec(Cmd.of("actions.loadFuel", "leo", tanks, "water", ROCKET))) break;
            if (!sim.exec(Cmd.of("actions.unanchor", hk, 0))) return null;
            Player sp = sim.state().players.get(pi);
            Stack s = sp.stacks.get(hk);
            if (s == null) return null;
            List<Integer> idxs = new ArrayList<>();
            for (int i = 0; i < s.cards.size(); i++) if (s.cards.get(i).crew == null || !s.cards.get(i).crew.equals(sp.crew)) idxs.add(i);
            if (!sim.exec(Cmd.of("actions.transfer", hk, ROCKET, idxs, s.ftsOr0(), 0))) return null;
            RoutePlan rp = route(sim.state(), routes, ROCKET, List.of(node), null);
            if (rp != null) return new Way(rp, true, tanks, rp.turns * (hl.turnCost + hl.rocketTurnCost) + tanks * hl.aquaValue + (rp.worstBelt > 0 ? hl.beltCost : 0), beltLoss(sim.state(), pi, ROCKET, rp));
        }
        return null;
    }

    /** Could a support of the Hand, ET-produced (Black-Side) at a Factory next to {@code node}, make the stripped Bernal Operational at home? */
    private static boolean etPossible(GameState g, Player p, List<CardInst> stripped, String node, String homeZone, boolean pushed) {
        String zone = map().zoneOf(node);
        for (String site : map().adjacentSites(node)) {
            Site st = g.sites.get(site);
            if (st == null || !st.factory || st.claim == null || st.claim != p.idx) continue;
            for (String id : p.hand) {
                if (!supportDeck(id) || Contracts.isContract(id) || !Operations.etMatches(g, p, site, id)) continue;
                List<CardInst> cards = new ArrayList<>(stripped);
                cards.add(CardInst.patent(id, "b", -7));
                if (operational(cards, homeZone, pushed, true) && operational(cards, zone, pushed, true)) return true;
            }
        }
        return false;
    }

    /** Could one of our Factories ET-produce a Hand support that makes the stripped Bernal Operational at home and at {@code zone}? */
    private static boolean etAnywhere(GameState g, Player p, List<CardInst> stripped, String homeZone, String zone, boolean pushed) {
        for (String site : StateOps.siteIds(g)) {
            Site st = g.sites.get(site);
            if (st == null || !st.factory || st.claim == null || st.claim != p.idx) continue;
            for (String id : p.hand) {
                if (!supportDeck(id) || Contracts.isContract(id) || !Operations.etMatches(g, p, site, id)) continue;
                List<CardInst> with = new ArrayList<>(stripped);
                with.add(CardInst.patent(id, "b", -7));
                if (operational(with, homeZone, pushed, true) && operational(with, zone, pushed, true)) return true;
            }
        }
        return false;
    }

    /** A Hand support that alone makes {@code cards} Operational at home and at {@code zone} (White-Side, boosted); -1 if none. */
    private static int handGenerator(Player p, List<CardInst> cards, String homeZone, String zone, boolean pushed) {
        for (int i = 0; i < p.hand.size(); i++) {
            String id = p.hand.get(i);
            if (!supportDeck(id) || Contracts.isContract(id) || "radiator".equals(GameData.get().cards.deckOf(id))) continue;
            List<CardInst> with = new ArrayList<>(cards);
            with.add(CardInst.patent(id, "w", -7));
            if (operational(with, homeZone, pushed, true) && operational(with, zone, pushed, true)) return i;
        }
        return -1;
    }

    /** The best route of stack {@code k} to one of {@code nodes} within maxTripTurns (fewest Turns, belts priced); its engine uid in {@code eng[0]}. */
    private RoutePlan route(GameState g, RoutePlanner routes, String k, List<String> nodes, Integer[] eng) {
        Player p = g.players.get(pi);
        Stack s = p.stacks.get(k);
        if (s == null) return null;
        GameState c = Sim.asCurrent(g, pi);
        int dry = Math.max(1, StateOps.cargoMass(p, k));
        int fuel = s.fuel == null ? 0 : FuelTrack.fuelSteps(s.fuel);
        RoutePlan best = null;
        double bestScore = Double.POSITIVE_INFINITY;
        for (Engines.Handle h : Engines.of(c, k)) {
            Routes rt = routes.routes(new RoutePlanner.Query(s.node, List.of(h.spec()), dry, fuel, g.cyclePos));
            if (rt == null) continue;
            for (String n : nodes) {
                for (RoutePlan r : rt.all(n)) {
                    if (r.turns > params.homeLab.maxTripTurns) continue;
                    double score = r.turns + r.hazards * 0.5 + (r.worstBelt > 0 ? 2 + r.worstBelt : 0);
                    if (score < bestScore) { bestScore = score; best = r; if (eng != null) eng[0] = h.uid(); }
                }
            }
        }
        return best;
    }

    /* ------------------------------------------------------------------ the flights */

    /** Fly stack {@code k} one leg toward {@code nodes} (the first reachable of them); true when it stands on one of them. */
    private boolean flyToward(GameOps ops, RoutePlanner routes, String k, List<String> nodes) {
        GameState g = ops.state();
        Player p = g.players.get(pi);
        Stack s = p.stacks.get(k);
        if (s == null) return false;
        if (nodes.contains(s.node)) return true;
        if (StateOps.hasMoved(g, k)) return false;
        Integer[] eng = new Integer[1];
        RoutePlan rp = route(g, routes, k, nodes, eng);
        if (rp == null || rp.movingLegs().isEmpty()) { note(g, "no route of the " + k + " from " + s.node + " to " + nodes); return false; }
        RoutePlan.Leg leg = rp.legNow();
        if (leg == null) { // the route waits first (a season gate ahead): fly its leg in its own Turn, not a later Turn's leg in this season
            waited = true;
            note(g, "the " + k + " waits at " + s.node + ": the route flies from Turn " + rp.firstMoveTurn() + " (" + rp.turns + " Turns to " + rp.end + ")");
            return false;
        }
        int finao = leg.hazards() * com.hf4all.game.engine.Actions.finaoCost(g, p);
        if (finao > com.hf4all.game.engine.Actions.finaoPurse(g, p)) { // as FlightLeaf: seed 38097 (hand b05) P1 Y32-33 stepped into a Hazard with FINAO unpaid - two refusals
            // not "waited": with no money coming, homeLab.maxStuckTurns gives the trip back
            note(g, "the " + k + " waits at " + s.node + ": FINAO for the leg " + leg.from() + " -> " + leg.to() + " (" + finao + ") is not in the purse "
                    + com.hf4all.game.engine.Actions.finaoPurse(g, p));
            return false;
        }
        Flight.Outcome o = Flight.fly(ops, log, k, leg, eng[0]);
        GameState now = ops.state();
        Stack ns = now.players.get(pi).stacks.get(k);
        note(now, "flight of the " + k + " " + o + " " + leg.from() + " -> " + (ns == null ? "lost" : ns.node) + " (route " + rp.turns + " Turns to " + rp.end + ")");
        if (o == Flight.Outcome.LOST || ns == null) { phase = Phase.DONE; return false; }
        if (o == Flight.Outcome.FLOWN && rp.end.equals(ns.node)) target = ns.node;
        return nodes.contains(ns.node);
    }

    private void progress(GameState g, String k) {
        Stack s = g.players.get(pi).stacks.get(k);
        String node = s == null ? null : s.node;
        if (waited) { waited = false; lastNode = node; return; }
        if (node != null && !node.equals(lastNode)) { stuck = 0; lastNode = node; }
        else if (++stuck >= params.homeLab.maxStuckTurns) {
            note(g, "no progress for " + stuck + " Turns at " + node + " - the trip is given back to the goals");
            phase = Phase.DONE;
        }
    }

    private boolean anchorHere(GameOps ops, String why) {
        GameState g = ops.state();
        Player p = g.players.get(pi);
        Stack s = p.stacks.get(key);
        if (s == null) return false;
        BernalStack.AnchorOpt o = BernalStack.anchorOpt(g, p, key, false);
        if (!o.ok) { note(g, "cannot anchor at " + s.node + ": " + o.reason); return false; }
        boolean free = Colonists.freeUnused(g, p, s.node, "industrialist") != null;
        if (!free && g.turn.op != null) return false;
        boolean push = StateOps.hasPowersat(g, p);
        return ops.exec(Cmd.of("ops.anchor", key, Map.of("push", push), free, false).labeled("home-lab: anchor the Bernal at " + o.place + " (" + why + ")"));
    }

    /** The anchor Spaces still open for the Bernal of dome {@code dome}, the chosen one first. */
    private List<String> goals(GameState g, CardDb.Dome dome) {
        List<String> goals = new ArrayList<>();
        for (Target t : targets(g, pi, dome)) goals.add(t.node());
        if (target != null && goals.remove(target)) goals.add(0, target);
        return goals;
    }

    private void out(GameOps ops, RoutePlanner routes) {
        GameState g = ops.state();
        if (g.pending != null) return;
        Player p = g.players.get(pi);
        Stack s = p.stacks.get(key);
        if (s == null || BernalStack.indexOfCard(s.cards) < 0) { note(g, "the Bernal is gone"); phase = Phase.DONE; return; }
        if (BernalStack.isAnchored(s)) { phase = Phase.PROMOTE; promote(ops, routes); return; }
        // A target taken meanwhile (another Bernal anchored there, the Colony lost): the nearest other one.
        List<String> goals = goals(g, Cards.stats(s.cards.get(BernalStack.indexOfCard(s.cards))).dome);
        if (goals.isEmpty()) { note(g, "no anchorage left for the Bernal"); phase = Phase.DONE; return; }
        boolean there = flyToward(ops, routes, key, goals);
        if (phase == Phase.DONE) return;
        if (there && anchorHere(ops, "its Lab promotion")) {
            phase = Phase.PROMOTE;
            stuck = 0;
            promote(ops, routes);
            return;
        }
        progress(ops.state(), key);
    }

    /** CARRY: the Rocket flies the Bernal out; on an anchor Space it is unloaded into a Figure and anchored. */
    private void carry(GameOps ops, RoutePlanner routes) {
        GameState g = ops.state();
        if (g.pending != null) return;
        Player p = g.players.get(pi);
        Stack r = p.stacks.rocket;
        int bi = r == null ? -1 : BernalStack.indexOfCard(r.cards);
        if (bi < 0) { note(g, "the Bernal is no longer in the Rocket"); phase = Phase.DONE; return; }
        List<String> goals = goals(g, Cards.stats(r.cards.get(bi)).dome);
        if (goals.isEmpty()) { note(g, "no anchorage left for the Bernal in the Rocket"); stuck(g); return; }
        boolean there = flyToward(ops, routes, ROCKET, goals);
        if (phase == Phase.DONE) return;
        if (there) {
            if (ops.state().turn.op != null && Colonists.freeUnused(ops.state(), ops.state().players.get(pi), ops.state().players.get(pi).stacks.rocket.node, "industrialist") == null) return; // anchor next Turn
            String fig = unload(ops);
            if (fig == null) { phase = Phase.DONE; return; }
            key = fig;
            if (anchorHere(ops, "its Lab promotion, unloaded from the Rocket")) { phase = Phase.PROMOTE; stuck = 0; promote(ops, routes); return; }
            phase = Phase.OUT; // anchors next Turn where it stands
            return;
        }
        progress(ops.state(), ROCKET);
    }

    private void stuck(GameState g) {
        if (++stuck >= params.homeLab.maxStuckTurns) { note(g, "no progress for " + stuck + " Turns - the trip is given back to the goals"); phase = Phase.DONE; }
    }

    private void promote(GameOps ops, RoutePlanner routes) {
        GameState g = ops.state();
        if (g.pending != null) return;
        Player p = g.players.get(pi);
        Stack s = p.stacks.get(key);
        if (s == null || BernalStack.indexOfCard(s.cards) < 0) { phase = Phase.DONE; return; }
        int bi = BernalStack.indexOfCard(s.cards);
        if (!Promotion.isPromoted(s.cards.get(bi))) {
            List<Promotion.Opt> opts = Promotion.options(g);
            int pick = -1;
            for (int i = 0; i < opts.size(); i++) {
                Promotion.Opt o = opts.get(i);
                if (key.equals(o.key) && o.idx == bi && o.owner == null && o.block == null) { pick = i; break; }
            }
            if (pick < 0) { note(g, "no promotion option at " + s.node); progressOrEnd(g); return; }
            boolean free = Colonists.freeUnused(g, p, s.node, "prospector") != null;
            if (!free && g.turn.op != null) return;
            if (!ops.exec(Cmd.of("ops.promote", pick, null, free).labeled("home-lab: promote the Bernal into a Lab"))) { note(ops.state(), "the promotion was refused: " + ops.lastRefusal()); progressOrEnd(ops.state()); return; }
        }
        if (!wantReturn || BernalStack.hasHome(ops.state().players.get(pi))) { note(ops.state(), "the Lab stays a Dirtside Bernal at " + map().name(s.node)); phase = Phase.DONE; return; }
        phase = Phase.REPOWER;
        stuck = 0;
        repower(ops, routes);
    }

    private void progressOrEnd(GameState g) {
        if (++stuck >= params.homeLab.maxStuckTurns) { note(g, "the promotion did not come - the Bernal stays a Dirtside Bernal"); phase = Phase.DONE; }
    }

    /* ------------------------------------------------------------------ the way back */

    /** The zone of the free Home Orbits (the first), null if none is free. */
    private static String homeZone(GameState g) {
        List<String> homes = freeHomeOrbits(g);
        return homes.isEmpty() ? null : map().zoneOf(homes.get(0));
    }

    /** REPOWER: a generator into the anchored Lab's stack - aboard already (a spare), ET-produced at a Dirtside, or delivered by the Rocket. */
    private void repower(GameOps ops, RoutePlanner routes) {
        GameState g = ops.state();
        if (g.pending != null) return;
        Player p = g.players.get(pi);
        Stack s = p.stacks.get(key);
        if (s == null || BernalStack.indexOfCard(s.cards) < 0 || !BernalStack.isAnchored(s)) { phase = Phase.DONE; return; }
        if (BernalStack.hasHome(p)) { note(g, "a Home Bernal stands again - the Lab stays"); phase = Phase.DONE; return; }
        String hz = homeZone(g);
        if (hz == null) { note(g, "no free Home Orbit - the Lab stays"); phase = Phase.DONE; return; }
        boolean pushed = StateOps.hasPowersat(g, p);
        String zone = map().zoneOf(s.node);
        if (operational(s.cards, hz, pushed, true) && operational(s.cards, zone, pushed, true)) { goBack(ops, routes); return; }
        BotParams.HomeLab hl = params.homeLab;
        // ET production at a Dirtside straight into the Bernal Stack (2A7e): one Operation.
        if (hl.etRepower && g.turn.op == null) {
            for (BernalStack.Dirtside d : BernalStack.dirtsidesOf(g, pi, key)) {
                for (int i = 0; i < p.hand.size(); i++) {
                    String id = p.hand.get(i);
                    if (!supportDeck(id) || Contracts.isContract(id) || !Operations.etMatches(g, p, d.site(), id)) continue;
                    List<CardInst> with = new ArrayList<>(s.cards);
                    with.add(CardInst.patent(id, "b", -7));
                    if (!(operational(with, hz, pushed, true) && operational(with, zone, pushed, true))) continue;
                    String orient = "radiator".equals(GameData.get().cards.deckOf(id)) ? "heavy" : null;
                    if (ops.exec(Cmd.of("ops.etProduce", d.site(), i, key, orient, null).labeled("home-lab: ET-produce " + Cards.sideStats(id, "b").name + " into the Lab for its way home"))) {
                        note(ops.state(), "the Lab's generator for the way home is ET-produced at " + map().name(d.site()));
                        goBack(ops, routes);
                        return;
                    }
                    note(ops.state(), "the ET production was refused: " + ops.lastRefusal());
                }
            }
        }
        // Delivered by the Rocket: boosted to LEO and picked up there, or ET-produced at one of our Factories straight into the Rocket
        // (2A7e/I8) - the nearer pickup for the Rocket wins.
        if (hl.deliver && p.stacks.rocket != null) {
            String bestId = null, bestSite = null;
            int bestTurns = Integer.MAX_VALUE;
            int hi = handGenerator(p, s.cards, hz, zone, pushed);
            if (hi >= 0) {
                RoutePlan rp = map().leo.equals(p.stacks.rocket.node) ? null : route(g, routes, ROCKET, List.of(map().leo), null);
                int t = map().leo.equals(p.stacks.rocket.node) ? 0 : rp == null ? Integer.MAX_VALUE : rp.turns;
                if (t < Integer.MAX_VALUE) { bestId = p.hand.get(hi); bestSite = null; bestTurns = t + 1; } // +1: the boost is an Operation of its own
            }
            for (String site : StateOps.siteIds(g)) {
                Site st = g.sites.get(site);
                if (st == null || !st.factory || st.claim == null || st.claim != pi) continue;
                for (String id : p.hand) {
                    if (!supportDeck(id) || Contracts.isContract(id) || !Operations.etMatches(g, p, site, id)) continue;
                    List<CardInst> with = new ArrayList<>(s.cards);
                    with.add(CardInst.patent(id, "b", -7));
                    if (!(operational(with, hz, pushed, true) && operational(with, zone, pushed, true))) continue;
                    int t;
                    if (site.equals(p.stacks.rocket.node)) t = 0;
                    else {
                        RoutePlan rp = route(g, routes, ROCKET, List.of(site), null);
                        t = rp == null ? Integer.MAX_VALUE : rp.turns;
                    }
                    if (t < bestTurns) { bestTurns = t; bestId = id; bestSite = site; }
                    break;
                }
            }
            if (bestId != null) {
                deliverId = bestId;
                deliverUid = -1;
                deliverSite = bestSite;
                note(g, "the Lab's generator " + Cards.sideStats(deliverId, bestSite == null ? "w" : "b").name + " will be delivered by the Rocket, "
                        + (bestSite == null ? "boosted to LEO" : "ET-produced at " + map().name(bestSite)) + " (" + bestTurns + " Turns to the pickup)");
                phase = Phase.DELIVER;
                stuck = 0;
                lastNode = null;
                deliver(ops, routes);
                return;
            }
        }
        stuck(g);
        if (phase == Phase.DONE) note(g, "no generator for the way home - the Lab stays a Dirtside Bernal");
    }

    /** DELIVER: the generator boosted to LEO and taken into the Rocket there (or ET-produced into the Rocket at our Factory), flown to the Lab and moved into its stack. */
    private void deliver(GameOps ops, RoutePlanner routes) {
        GameState g = ops.state();
        if (g.pending != null) return;
        Player p = g.players.get(pi);
        Stack s = p.stacks.get(key), r = p.stacks.rocket;
        if (s == null || r == null || !BernalStack.isAnchored(s)) { note(g, "the delivery ends: no Rocket or no Lab"); phase = Phase.DONE; return; }
        int inRocket = indexOfUid(r.cards, deliverUid);
        if (inRocket < 0 && deliverSite != null) { // ET-produced at our Factory into the Rocket standing there
            if (!deliverSite.equals(r.node)) {
                flyToward(ops, routes, ROCKET, List.of(deliverSite));
                if (phase == Phase.DONE) return;
                r = ops.state().players.get(pi).stacks.rocket;
                if (r == null || !deliverSite.equals(r.node)) { progress(ops.state(), ROCKET); return; }
            }
            g = ops.state();
            p = g.players.get(pi);
            if (g.turn.op != null) return; // the production next Turn
            int hi = p.hand.indexOf(deliverId);
            if (hi < 0) { note(g, "the generator left the Hand - the delivery ends"); phase = Phase.REPOWER; stuck(g); return; }
            String orient = "radiator".equals(GameData.get().cards.deckOf(deliverId)) ? "heavy" : null;
            if (!ops.exec(Cmd.of("ops.etProduce", deliverSite, hi, ROCKET, orient, null).labeled("home-lab: ET-produce the Lab's generator into the Rocket"))) {
                note(ops.state(), "the ET production was refused: " + ops.lastRefusal()); stuck(ops.state()); return;
            }
            Stack nr = ops.state().players.get(pi).stacks.rocket;
            for (int i = nr.cards.size() - 1; i >= 0; i--) if (nr.cards.get(i).id.equals(deliverId)) { deliverUid = nr.cards.get(i).uid; break; }
            g = ops.state();
            p = g.players.get(pi);
            r = p.stacks.rocket;
            s = p.stacks.get(key);
            inRocket = indexOfUid(r.cards, deliverUid);
            if (inRocket < 0) { phase = Phase.DONE; return; }
        }
        if (inRocket < 0) {
            int inLeo = indexOfUid(p.stacks.leo.cards, deliverUid);
            if (inLeo < 0) {
                int hi = p.hand.indexOf(deliverId);
                if (hi < 0) { note(g, "the generator left the Hand - the delivery ends"); phase = Phase.REPOWER; stuck(g); return; }
                if (g.turn.op != null) return;
                if (!ops.exec(Cmd.of("ops.boost", List.of(Map.of("handIdx", hi)), null, false).labeled("home-lab: the Lab's generator to LEO"))) {
                    note(ops.state(), "the generator's boost was refused: " + ops.lastRefusal()); stuck(ops.state()); return;
                }
                Stack leo = ops.state().players.get(pi).stacks.leo;
                for (int i = leo.cards.size() - 1; i >= 0; i--) if (leo.cards.get(i).id.equals(deliverId)) { deliverUid = leo.cards.get(i).uid; break; }
                g = ops.state();
                p = g.players.get(pi);
                r = p.stacks.rocket;
                inLeo = indexOfUid(p.stacks.leo.cards, deliverUid);
                if (inLeo < 0) { phase = Phase.DONE; return; }
            }
            String leoNode = map().leo;
            if (!leoNode.equals(r.node)) {
                flyToward(ops, routes, ROCKET, List.of(leoNode));
                if (phase == Phase.DONE) return;
                r = ops.state().players.get(pi).stacks.rocket;
                if (r == null || !leoNode.equals(r.node)) { progress(ops.state(), ROCKET); return; }
            }
            if (!ops.exec(Cmd.of("actions.transfer", "leo", ROCKET, List.of(indexOfUid(ops.state().players.get(pi).stacks.leo.cards, deliverUid)), 0, 0).labeled("home-lab: the Lab's generator into the Rocket"))) {
                note(ops.state(), "taking the generator aboard was refused: " + ops.lastRefusal()); stuck(ops.state()); return;
            }
            g = ops.state();
            p = g.players.get(pi);
            r = p.stacks.rocket;
            s = p.stacks.get(key);
        }
        boolean there = flyToward(ops, routes, ROCKET, List.of(s.node));
        if (phase == Phase.DONE) return;
        if (!there) { progress(ops.state(), ROCKET); return; }
        Player np = ops.state().players.get(pi);
        int idx = indexOfUid(np.stacks.rocket.cards, deliverUid);
        if (idx < 0 || !ops.exec(Cmd.of("actions.transfer", ROCKET, key, List.of(idx), 0, 0).labeled("home-lab: the generator into the Lab"))) {
            note(ops.state(), "moving the generator into the Lab was refused: " + ops.lastRefusal()); phase = Phase.DONE; return;
        }
        note(ops.state(), "the Lab's generator is delivered");
        phase = Phase.REPOWER;
        stuck = 0;
        cargoOut = true; // the Rocket is here: it may carry the Lab home
        repower(ops, routes);
    }

    private static int indexOfUid(List<CardInst> cards, int uid) {
        if (uid < 0) return -1;
        for (int i = 0; i < cards.size(); i++) if (cards.get(i).uid == uid) return i;
        return -1;
    }

    /** The Lab is Operational for home: home on its own triangle, or as the Rocket's Cargo when the Rocket is here and that is cheaper. */
    private void goBack(GameOps ops, RoutePlanner routes) {
        GameState g = ops.state();
        Player p = g.players.get(pi);
        Stack s = p.stacks.get(key);
        if (StateOps.hasMoved(g, key)) return;
        List<String> homes = freeHomeOrbits(g);
        BotParams.HomeLab hl = params.homeLab;
        RoutePlan self = null, cargo = null;
        Simulator sim = new Simulator(g, pi, params);
        Player sp = sim.state().players.get(pi);
        if (sim.exec(Cmd.of("actions.unanchor", key, BernalStack.maxDirtTanks(sp, key)))) self = route(sim.state(), routes, key, homes, null);
        if (hl.cargo && rocketFree(g, p, s.node)) {
            Simulator c = new Simulator(g, pi, params);
            if (c.exec(Cmd.of("actions.unanchor", key, 0))) {
                Stack cs = c.state().players.get(pi).stacks.get(key);
                List<Integer> idxs = new ArrayList<>();
                for (int i = 0; i < cs.cards.size(); i++) idxs.add(i);
                if (c.exec(Cmd.of("actions.transfer", key, ROCKET, idxs, cs.ftsOr0(), 0))) cargo = route(c.state(), routes, ROCKET, homes, null);
            }
        }
        double selfCost = self == null ? Double.POSITIVE_INFINITY : self.turns * hl.turnCost;
        double cargoCost = cargo == null ? Double.POSITIVE_INFINITY : cargo.turns * (hl.turnCost + hl.rocketTurnCost);
        if (self == null && cargo == null) { note(g, "no way home - the Lab stays a Dirtside Bernal"); phase = Phase.DONE; return; }
        stuck = 0;
        lastNode = null;
        if (cargoCost < selfCost) {
            if (!ops.exec(Cmd.of("actions.unanchor", key, 0).labeled("home-lab: unanchor the Lab for the Rocket"))) { note(ops.state(), "the unanchoring was refused: " + ops.lastRefusal()); phase = Phase.DONE; return; }
            if (!load(ops, key)) { phase = Phase.DONE; return; }
            target = cargo.end;
            phase = Phase.CARRY_BACK;
            carryBack(ops, routes);
            return;
        }
        int tanks = BernalStack.maxDirtTanks(p, key);
        if (!ops.exec(Cmd.of("actions.unanchor", key, tanks).labeled("home-lab: unanchor the Lab for the way home"))) { note(ops.state(), "the unanchoring was refused: " + ops.lastRefusal()); phase = Phase.DONE; return; }
        target = self.end;
        phase = Phase.BACK;
        back(ops, routes);
    }

    private void back(GameOps ops, RoutePlanner routes) {
        GameState g = ops.state();
        if (g.pending != null) return;
        Player p = g.players.get(pi);
        Stack s = p.stacks.get(key);
        if (s == null || BernalStack.indexOfCard(s.cards) < 0) { note(g, "the Bernal is gone"); phase = Phase.DONE; return; }
        if (BernalStack.isAnchored(s)) { phase = Phase.DONE; return; }
        List<String> homes = freeHomeOrbits(g);
        if (homes.isEmpty()) { note(g, "no free Home Orbit"); phase = Phase.DONE; return; }
        if (target != null && homes.remove(target)) homes.add(0, target);
        boolean there = flyToward(ops, routes, key, homes);
        if (phase == Phase.DONE) return;
        if (there && anchorHere(ops, "home again")) { note(ops.state(), "the promoted Home Bernal is anchored at " + map().name(ops.state().players.get(pi).stacks.get(key).node)); phase = Phase.DONE; return; }
        progress(ops.state(), key);
    }

    /** CARRY_BACK: the Rocket flies the Lab to a free Home Orbit, unloads it into a Figure and it anchors as the Home Bernal again. */
    private void carryBack(GameOps ops, RoutePlanner routes) {
        GameState g = ops.state();
        if (g.pending != null) return;
        Player p = g.players.get(pi);
        Stack r = p.stacks.rocket;
        if (r == null || BernalStack.indexOfCard(r.cards) < 0) { note(g, "the Lab is no longer in the Rocket"); phase = Phase.DONE; return; }
        List<String> homes = freeHomeOrbits(g);
        if (homes.isEmpty() || BernalStack.hasHome(p)) { note(g, "no free Home Orbit for the Lab"); stuck(g); return; }
        if (target != null && homes.remove(target)) homes.add(0, target);
        boolean there = flyToward(ops, routes, ROCKET, homes);
        if (phase == Phase.DONE) return;
        if (!there) { progress(ops.state(), ROCKET); return; }
        if (ops.state().turn.op != null) return; // anchors next Turn
        String fig = unload(ops);
        if (fig == null) { phase = Phase.DONE; return; }
        key = fig;
        if (anchorHere(ops, "home again, unloaded from the Rocket")) note(ops.state(), "the promoted Home Bernal is anchored at " + map().name(ops.state().players.get(pi).stacks.get(key).node));
        else note(ops.state(), "the Lab could not anchor at home - left to the goals");
        phase = Phase.DONE;
    }
}
