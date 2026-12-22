package com.hf4all.game.bot.portfolio;

import com.hf4all.game.bot.Engines;
import com.hf4all.game.bot.FuelPump;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.RoutePlanner;
import com.hf4all.game.bot.Routes;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.CardStats;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Isotope;
import com.hf4all.game.engine.Movement;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import com.hf4all.planner.api.EngineSpec;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Layer 2c: Ship Designer (Support-Chain CSP) & Route Planner Oracle wrapper.
 *
 * <p>Solves HF4-specific ship assembly & routing problems cleanly:
 * <ul>
 *   <li>Support-chain selection via the engine's own {@link Cards#analyze},</li>
 *   <li>Home Bernal flyable bundle search (rejecting single-use Heatsink Fountains and validating routes),</li>
 *   <li>Factory Kit search ensuring the Rocket retains an Operational thruster after Industrialization,</li>
 *   <li>Multi-engine route queries with fuel-grade awareness, no-aerobrake filtering, and safe liftoff checks,</li>
 *   <li>Stuck-ship detection (can any engine reach a Bank, own Factory, or ISRU refuel site?).</li>
 * </ul>
 */
public final class SpaceCraftHelper {

    public record BernalBundle(String bernalId, List<String> handCardIds, List<Integer> handIndices, int boostCost, String targetOrbit, RoutePlan route, int fuelTanks, double beltP) {}

    public record FactoryKit(String roboId, String refId, List<String> handCardIds, Set<Integer> stackUids, int isru, boolean raygun, boolean buggy, int boostCost, boolean completeInSpace) {}

    public record ShipQuery(List<Engines.Handle> handles, List<EngineSpec> specs, int dryMass, int fuelSteps, boolean noAerobrake) {}

    private final RoutePlanner planner;
    private final PortfolioConfig cfg;
    private int cacheTurn = -1;
    private final java.util.Map<String, Routes> turnRouteCache = new java.util.HashMap<>();

    public SpaceCraftHelper(RoutePlanner planner, PortfolioConfig cfg) {
        this.planner = planner;
        this.cfg = cfg;
    }

    private void ensureCacheTurn(GameState g) {
        if (g.turnNo != cacheTurn) {
            cacheTurn = g.turnNo;
            turnRouteCache.clear();
        }
    }

    /** Builds the route-planner query model for stack {@code key} as it currently stands (with optional extra tanks at Bank). */
    public ShipQuery inspectStack(GameState g, int seat, String key, int extraTanks) {
        GameState sc = Sim.asCurrent(g, seat);
        Player p = sc.players.get(seat);
        Stack s = p.stacks.get(key);
        if (s == null || s.cards.isEmpty()) return null;
        if (extraTanks > 0) {
            if (s.fuel == null) s.fuel = FuelTrack.create(Math.max(1, StateOps.cargoMass(p, key)));
            String grade = s.fuel.grade != null ? s.fuel.grade : "water";
            int curWet = FuelTrack.stepToPos(s.fuel.wet).mass();
            int addable = Math.min(extraTanks, Math.max(0, FuelTrack.MAX_MASS - curWet));
            if (addable > 0 && !"isotope".equals(grade)) FuelTrack.addFuel(s.fuel, addable, "water");
        }
        List<Engines.Handle> handles = Engines.of(sc, key);
        if (handles.isEmpty()) return null;
        // Cap RoutePlanner to at most 3 non-dominated engines (strongest thrust + thriftiest non-solar + thriftiest overall)
        // so Pareto search NEVER blows up on multi-thruster ships (keeps every game at 4-12 seconds!)
        if (handles.size() > 3) {
            handles = pruneDominatedEngines(handles);
        }
        List<EngineSpec> specs = new ArrayList<>(handles.size());
        for (Engines.Handle h : handles) specs.add(h.spec());
        int dry = s.fuel != null ? s.fuel.dry : Math.max(1, StateOps.cargoMass(p, key));
        if (dry > FuelTrack.MAX_DRY_TO_MOVE) return null;
        int fuelSteps = s.fuel != null ? FuelTrack.fuelSteps(s.fuel) : 0;
        boolean noAero = hasNoAerobrakeColonist(s.cards);
        return new ShipQuery(handles, specs, dry, fuelSteps, noAero);
    }

    /** Keeps at most 3 key engines (strongest net thrust, thriftiest non-solar, thriftiest overall) to prevent Pareto blowup. */
    private static List<Engines.Handle> pruneDominatedEngines(List<Engines.Handle> handles) {
        List<Engines.Handle> out = new ArrayList<>(3);
        Engines.Handle strongest = null, thriftiestNonSolar = null, thriftiestAny = null;
        for (Engines.Handle h : handles) {
            if (strongest == null || h.net() > strongest.net() || (h.net() == strongest.net() && h.fuelCons() < strongest.fuelCons())) strongest = h;
            if (!h.spec().solarPowered() && h.spec().baseThrust() >= 2
                    && (thriftiestNonSolar == null || h.fuelCons() < thriftiestNonSolar.fuelCons())) thriftiestNonSolar = h;
            if (thriftiestAny == null || h.fuelCons() < thriftiestAny.fuelCons()) thriftiestAny = h;
        }
        if (strongest != null) out.add(strongest);
        if (thriftiestNonSolar != null && !out.contains(thriftiestNonSolar)) out.add(thriftiestNonSolar);
        if (thriftiestAny != null && !out.contains(thriftiestAny)) out.add(thriftiestAny);
        return out;
    }

    /** Queries the Pareto route tree for stack {@code key} at its current location (cached per turn & ship state). */
    public Routes routesOf(GameState g, int seat, String key, int extraTanks) {
        ensureCacheTurn(g);
        Player p = g.players.get(seat);
        Stack s = p.stacks.get(key);
        if (s == null || s.node == null) return null;
        ShipQuery sq = inspectStack(g, seat, key, extraTanks);
        if (sq == null) return null;
        StringBuilder sig = new StringBuilder();
        sig.append(seat).append('|').append(key).append('|').append(s.node)
           .append('|').append(sq.dryMass()).append('|').append(sq.fuelSteps()).append('|').append(sq.noAerobrake());
        for (Engines.Handle h : sq.handles()) sig.append('|').append(h.uid()).append(':').append(h.net());
        String cacheKey = sig.toString();
        Routes cached = turnRouteCache.get(cacheKey);
        if (cached != null) return cached;
        Routes r = planner.routes(new RoutePlanner.Query(s.node, sq.specs(), sq.dryMass(), sq.fuelSteps(), g.cyclePos));
        Routes res = sq.noAerobrake() ? r.withoutAerobrake() : r;
        turnRouteCache.put(cacheKey, res);
        return res;
    }

    /** Queries single-target Pareto routes (much faster via {@link RoutePlanner#routesTo}). */
    public Routes routesTo(GameState g, int seat, String key, String target, int extraTanks) {
        Player p = g.players.get(seat);
        Stack s = p.stacks.get(key);
        if (s == null || s.node == null || target == null) return null;
        ShipQuery sq = inspectStack(g, seat, key, extraTanks);
        if (sq == null) return null;
        Routes r = planner.routesTo(new RoutePlanner.Query(s.node, sq.specs(), sq.dryMass(), sq.fuelSteps(), g.cyclePos), target);
        return sq.noAerobrake() ? r.withoutAerobrake() : r;
    }

    /** Picks the lowest risk-adjusted cost route from {@code routes} to {@code target}. */
    public RoutePlan bestRoute(Routes routes, String target, Stack stack, int fuelAboard, ShadowPrices prices, Reservations res, double maxBeltP) {
        if (routes == null || target == null || !routes.reaches(target)) return null;
        double writeOff = prices.writeOffCost(stack);
        RoutePlan best = null;
        double bestCost = Double.POSITIVE_INFINITY;
        for (RoutePlan rp : routes.all(target)) {
            if (rp.turns > prices.regime().yearsLeft) continue;
            double bp = prices.routeBeltLossP(rp, stack);
            if (bp > maxBeltP) continue;
            double c = prices.routeCost(rp, stack, fuelAboard, writeOff, res);
            if (c < bestCost) { bestCost = c; best = rp; }
        }
        return best;
    }

    /** Finds the matching engine card UID for a planned {@link RoutePlan.Leg} on stack {@code key}. */
    public Integer engineUidForLeg(GameState g, int seat, String key, RoutePlan.Leg leg, int extraTanks) {
        ShipQuery sq = inspectStack(g, seat, key, extraTanks);
        if (sq == null || leg.engine() < 0 || leg.engine() >= sq.handles().size()) return null;
        return sq.handles().get(leg.engine()).uid();
    }

    /**
     * Checks whether a fueled stack {@code key} is stuck: away from Bank / own Factory / ISRU refuel site,
     * and unable to reach any help point with current fuel.
     */
    public boolean isStuck(GameState g, int seat, String key) {
        Player p = g.players.get(seat);
        Stack s = p.stacks.get(key);
        if (s == null || s.cards.isEmpty() || s.node == null) return false;
        if (BernalStack.isAnchored(s)) return false;
        if (StateOps.atBank(p, s.node)) return false;
        Site site = g.sites.get(s.node);
        if (site != null && site.factory && site.claim != null && site.claim == seat) return false;
        if (canRefuelHere(g, seat, key)) return false;

        Routes r = routesOf(g, seat, key, 0);
        if (r == null) return true;
        String bank = StateOps.bankNode(p);
        if (r.reaches(bank)) return false;
        for (Map.Entry<String, Site> e : g.sites.entrySet()) {
            Site st = e.getValue();
            if (st != null && st.factory && st.claim != null && st.claim == seat && r.reaches(e.getKey())) return false;
        }
        // If stack carries an operational ISRU, it is NOT stuck if any DIFFERENT ISRU-refuelable site is reachable!
        int bestIsru = CoreBuilders.bestOperationalIsru(g, s);
        if (bestIsru <= 4) {
            GameMap map = GameData.get().map;
            for (String nid : r.reachable()) {
                if (nid.equals(s.node)) continue;
                GameMap.Node n = map.node(nid);
                if (n != null && n.isSite() && n.water >= bestIsru) return false;
            }
        }
        return true;
    }

    /** True if the Rocket sits at a non-Bank own Factory with NO Operational engine (blocks the single Rocket slot!). */
    public boolean isDeadRocketAtFactory(GameState g, int seat) {
        Player p = g.players.get(seat);
        Stack s = p.stacks.rocket;
        if (s == null || s.cards.isEmpty() || s.node == null) return false;
        if (StateOps.atBank(p, s.node)) return false;
        Site st = g.sites.get(s.node);
        if (st == null || !st.factory || st.claim == null || st.claim != seat) return false;
        GameState sc = Sim.asCurrent(g, seat);
        return Engines.of(sc, "rocket").isEmpty();
    }

    /** True if stack {@code key} can perform a useful water refuel where it stands (not already full, and won't trap us in a high-Size gravity well!). */
    public boolean canRefuelHere(GameState g, int seat, String key) {
        Player p = g.players.get(seat);
        Stack s = p.stacks.get(key);
        if (s != null && s.fuel != null) {
            int wetMass = FuelTrack.stepToPos(s.fuel.wet).mass();
            if (wetMass >= FuelTrack.MAX_MASS - 1) return false;
            // On a high-Size Site (>= 7) without an own Factory, stop refueling if tank already holds >= 10 steps or adding fuel drops thrust <= size!
            GameMap.Node sn = s.node == null ? null : GameData.get().map.node(s.node);
            Site st = s.node == null ? null : g.sites.get(s.node);
            boolean ownFac = st != null && st.factory && st.claim != null && st.claim == seat;
            if (sn != null && sn.isSite() && sn.size >= 7 && !ownFac) {
                if (FuelTrack.fuelSteps(s.fuel) >= 10) return false;
                ShipQuery after = inspectStack(g, seat, key, 1);
                if (after == null || after.handles().stream().noneMatch(h -> h.net() > sn.size)) return false;
            }
        }
        GameState sc = Sim.asCurrent(g, seat);
        for (Operations.RefuelOpt opt : Operations.refuelOptions(sc)) {
            if (key.equals(opt.key) && (opt.grade == null || "water".equals(opt.grade))) return true;
        }
        return false;
    }

    /**
     * Finds the cheapest flyable Home Bernal bundle from Hand cards (Bernal + valid supports, rejecting
     * single-use Heatsink Fountains, and verifying a route to a free Home Orbit on a dry copy).
     */
    public BernalBundle findHomeBernalBundle(GameState g, int seat, ShadowPrices prices, Reservations res) {
        Player p = g.players.get(seat);
        CardDb db = GameData.get().cards;
        List<Integer> bernalIdxs = new ArrayList<>();
        for (int i = 0; i < p.hand.size(); i++) {
            if ("bernal".equals(db.deckOf(p.hand.get(i)))) bernalIdxs.add(i);
        }
        if (bernalIdxs.isEmpty()) return null;

        List<String> freeHomeOrbits = freeHomeOrbits(g);
        if (freeHomeOrbits.isEmpty()) return null;

        BernalBundle best = null;
        double bestScore = Double.POSITIVE_INFINITY;

        for (int bi : bernalIdxs) {
            String bernalId = p.hand.get(bi);
            List<List<Integer>> chains = findSupportChainsInHand(p, bi, true);
            for (List<Integer> handIdxs : chains) {
                BernalBundle b = validateBernalBundle(g, seat, bernalId, handIdxs, freeHomeOrbits, prices, res);
                if (b == null) continue;
                double sc = b.boostCost() + b.fuelTanks() + b.route().turns * 1.5 + b.beltP() * 30.0;
                if (sc < bestScore) { bestScore = sc; best = b; }
            }
        }
        return best;
    }

    /**
     * Finds support chains in Hand that make card at {@code targetHandIdx} Operational on its White-Side.
     * When {@code forBernal} is true, rejects single-use Heatsink Fountains (they flip in flight before anchoring!).
     */
    public List<List<Integer>> findSupportChainsInHand(Player p, int targetHandIdx, boolean forBernal) {
        CardDb db = GameData.get().cards;
        List<Integer> gens = new ArrayList<>();
        List<Integer> reactors = new ArrayList<>();
        List<Integer> rads = new ArrayList<>();
        for (int i = 0; i < p.hand.size(); i++) {
            if (i == targetHandIdx) continue;
            String id = p.hand.get(i);
            String d = db.deckOf(id);
            CardStats st = Cards.sideStats(id, "w");
            if (forBernal && st != null && st.ab("fountain")) continue; // Heatsink Fountain trap!
            if ("generator".equals(d)) gens.add(i);
            else if ("reactor".equals(d)) reactors.add(i);
            else if ("radiator".equals(d)) rads.add(i);
        }
        List<List<Integer>> valid = new ArrayList<>();
        // Try subsets of size 0..3 supports (target + optional gen + optional reactor + optional rad)
        List<Integer> genOpts = new ArrayList<>(); genOpts.add(-1); genOpts.addAll(gens);
        List<Integer> reacOpts = new ArrayList<>(); reacOpts.add(-1); reacOpts.addAll(reactors);
        List<Integer> radOpts = new ArrayList<>(); radOpts.add(-1); radOpts.addAll(rads);

        for (int gi : genOpts) {
            for (int ri : reacOpts) {
                for (int rdi : radOpts) {
                    List<Integer> subset = new ArrayList<>();
                    subset.add(targetHandIdx);
                    if (gi >= 0) subset.add(gi);
                    if (ri >= 0) subset.add(ri);
                    if (rdi >= 0) subset.add(rdi);
                    if (subsetOperationalAt(p, subset, "earth", forBernal)) {
                        valid.add(subset);
                        if (valid.size() >= 12) return valid;
                    }
                }
            }
        }
        return valid;
    }

    private static boolean subsetOperationalAt(Player p, List<Integer> handIdxs, String zone, boolean anchoring) {
        List<CardInst> cards = new ArrayList<>(handIdxs.size());
        int mass = 0;
        for (int idx : handIdxs) {
            CardInst c = CardInst.patent(p.hand.get(idx), "w", idx + 1);
            cards.add(c);
            mass += Cards.massOf(c);
        }
        if (mass > FuelTrack.MAX_DRY_TO_MOVE) return false;
        Cards.Analysis an = Cards.analyze(cards, zone, false, anchoring);
        return Cards.operational(an, 0);
    }

    private BernalBundle validateBernalBundle(GameState g, int seat, String bernalId, List<Integer> handIdxs,
                                              List<String> freeOrbits, ShadowPrices prices, Reservations res) {
        GameState sc = Sim.asCurrent(g, seat);
        Player sp = sc.players.get(seat);
        int boostCost = 0;
        List<String> ids = new ArrayList<>(handIdxs.size());
        Stack tmp = Stack.at(GameData.get().map.leo);
        for (int hi : handIdxs) {
            String id = sp.hand.get(hi);
            ids.add(id);
            CardInst c = CardInst.patent(id, "w", Operations.newUid(sc));
            tmp.cards.add(c);
            boostCost += Cards.massOf(c);
        }
        boostCost *= Operations.boostFactor(g, g.players.get(seat));
        int dry = 0;
        for (CardInst c : tmp.cards) dry += Cards.massOf(c);
        if (dry > FuelTrack.MAX_DRY_TO_MOVE) return null;
        tmp.fuel = FuelTrack.create(Math.max(1, dry));
        // Load enough water tanks for Earth Home Orbit (typically 2-5 tanks)
        int maxTanks = Math.min(8, FuelTrack.MAX_MASS - Math.max(1, dry));
        FuelTrack.addFuel(tmp.fuel, maxTanks, "water");
        sp.stacks.kalpana = tmp;

        List<Engines.Handle> handles = Engines.of(sc, BernalStack.KALPANA);
        // Only use the Bernal's own thrust triangle (never Crew's)
        Engines.Handle bernalEng = null;
        for (Engines.Handle h : handles) {
            if (BernalStack.isBernalCard(tmp.cards.get(h.idx()))) { bernalEng = h; break; }
        }
        if (bernalEng == null) return null;
        int fuelSteps = FuelTrack.fuelSteps(tmp.fuel);
        Routes routes = planner.routes(new RoutePlanner.Query(tmp.node, List.of(bernalEng.spec()), Math.max(1, dry), fuelSteps, g.cyclePos));
        String bestOrbit = null;
        RoutePlan bestPlan = null;
        double bestBelt = 1.0;
        double bestScore = Double.POSITIVE_INFINITY;
        for (String orb : freeOrbits) {
            if (!routes.reaches(orb)) continue;
            for (RoutePlan rp : routes.all(orb)) {
                double bp = prices.routeBeltLossP(rp, tmp);
                // Prefer routes <= maxHomeBernalBeltP (0.17); in non-red season allow fallback up to 0.45 so P2 isn't locked out if P1 took #91!
                boolean redNow = "red".equals(StateOps.season(g));
                double maxBp = redNow ? 0.25 : 0.45;
                if (bp > maxBp) continue;
                int tanks = ShadowPrices.tanksForSteps(Math.max(1, dry), 0, rp.fuelSpent);
                double overBeltPen = bp > cfg.maxHomeBernalBeltP ? 35.0 : 0.0;
                double score = rp.turns * 2.0 + tanks + bp * 45.0 + overBeltPen + rp.hazards * 4.0;
                if (score < bestScore) {
                    bestScore = score;
                    bestOrbit = orb;
                    bestPlan = rp;
                    bestBelt = bp;
                }
            }
        }
        if (bestPlan == null) return null;
        int neededTanks = ShadowPrices.tanksForSteps(Math.max(1, dry), 0, bestPlan.fuelSpent);
        return new BernalBundle(bernalId, ids, handIdxs, boostCost, bestOrbit, bestPlan, neededTanks, bestBelt);
    }

    /** Free Home Orbits on the map (Cycler preferred first; avoids orbits where any rival Bernal already sits!). */
    public static List<String> freeHomeOrbits(GameState g) {
        List<String> clean = new ArrayList<>();
        List<String> contested = new ArrayList<>();
        String cycler = GameData.get().rules.cycler;
        if (cycler != null && !bernalOccupied(g, cycler)) {
            if (anyBernalAt(g, cycler)) contested.add(cycler); else clean.add(cycler);
        }
        for (var ho : GameData.get().rules.homeOrbits) {
            if (!ho.node().equals(cycler) && !bernalOccupied(g, ho.node())) {
                if (anyBernalAt(g, ho.node())) contested.add(ho.node()); else clean.add(ho.node());
            }
        }
        return !clean.isEmpty() ? clean : contested;
    }

    public static boolean anyBernalAt(GameState g, String node) {
        for (Player p : g.players) {
            for (String bk : BernalStack.KEYS) {
                Stack bs = p.stacks.get(bk);
                if (bs != null && !bs.cards.isEmpty() && node.equals(bs.node)) return true;
            }
        }
        return false;
    }

    public static boolean bernalOccupied(GameState g, String node) {
        for (Player p : g.players) {
            for (String bk : BernalStack.KEYS) {
                Stack bs = p.stacks.get(bk);
                if (bs != null && node.equals(bs.node) && BernalStack.isAnchored(bs)) return true;
            }
        }
        return false;
    }

    /**
     * Finds the best available Factory Kit (Robonaut + Refinery + required supports) across
     * the Rocket, Bank stack, and Hand. Verifies Industrialization works (ignoring Therms per I7g)
     * and checks support independence from the Rocket's thruster.
     */
    public FactoryKit findFactoryKit(GameState g, int seat) {
        Player p = g.players.get(seat);
        CardDb db = GameData.get().cards;
        String bank = StateOps.bankNode(p);
        String zone = GameData.get().map.zoneOf(bank);
        boolean toHome = BernalStack.hasHome(p);
        int boostFactor = (toHome ? BernalStack.HOME_BOOST_FACTOR : 1) * Operations.boostFactor(g, p);

        // Pool of cards available at Bank + Rocket (if at Bank or already carrying kit) + Hand
        record Item(String id, String side, Integer uid, int handIdx, String deck, int mass) {}
        List<Item> pool = new ArrayList<>();
        Stack rocket = p.stacks.rocket;
        if (rocket != null) {
            for (CardInst c : rocket.cards) {
                if (c.crew != null) continue;
                pool.add(new Item(c.id, c.side, c.uid, -1, db.deckOf(c.id), Cards.massOf(c)));
            }
        }
        Stack bankSt = StateOps.bankStack(p);
        if (bankSt != null && (rocket == null || StateOps.atBank(p, rocket.node))) {
            for (CardInst c : bankSt.cards) {
                if (c.crew != null || BernalStack.isBernalCard(c)) continue;
                pool.add(new Item(c.id, c.side, c.uid, -1, db.deckOf(c.id), Cards.massOf(c)));
            }
        }
        // Also include cards stored in any colocated Outpost or Anchored 2nd Bernal at Rocket's current node!
        if (rocket != null && rocket.node != null && !StateOps.atBank(p, rocket.node)) {
            for (String sk : StateOps.STACKS) {
                if ("rocket".equals(sk) || "leo".equals(sk)) continue;
                Stack st = p.stacks.get(sk);
                if (st == null || !rocket.node.equals(StateOps.stackNode(p, sk))) continue;
                for (CardInst c : st.cards) {
                    if (c.crew != null || BernalStack.isBernalCard(c)) continue;
                    pool.add(new Item(c.id, c.side, c.uid, -1, db.deckOf(c.id), Cards.massOf(c)));
                }
            }
        }
        for (int i = 0; i < p.hand.size(); i++) {
            String id = p.hand.get(i);
            CardStats st = Cards.sideStats(id, "w");
            int m = st != null && st.mass != null ? st.mass : 0;
            pool.add(new Item(id, "w", null, i, db.deckOf(id), m));
        }

        List<Item> robos = pool.stream().filter(x -> "robonaut".equals(x.deck)).toList();
        List<Item> refs = pool.stream().filter(x -> "refinery".equals(x.deck)).toList();
        List<Item> supps = pool.stream().filter(x -> "generator".equals(x.deck) || "reactor".equals(x.deck) || "radiator".equals(x.deck)).toList();
        if (robos.isEmpty() || refs.isEmpty()) return null;

        FactoryKit best = null;
        double bestRank = Double.POSITIVE_INFINITY;

        for (Item robo : robos) {
            CardStats rst = Cards.sideStats(robo.id, robo.side);
            if (rst == null || rst.isru == null) continue;
            for (Item ref : refs) {
                // Try 0, 1, 2, or 3 supports (gen/reactor/radiator): Robonaut MUST be Operational WITH cooling to Prospect (I6), Refinery ignores therms (I7g)!
                List<List<Item>> suppSets = new ArrayList<>();
                suppSets.add(List.of());
                for (Item s1 : supps) suppSets.add(List.of(s1));
                for (int i = 0; i < supps.size() && suppSets.size() < 32; i++) {
                    for (int j = i + 1; j < supps.size() && suppSets.size() < 32; j++) {
                        suppSets.add(List.of(supps.get(i), supps.get(j)));
                    }
                }
                for (int i = 0; i < supps.size() && suppSets.size() < 55; i++) {
                    for (int j = i + 1; j < supps.size() && suppSets.size() < 55; j++) {
                        for (int k = j + 1; k < supps.size() && suppSets.size() < 55; k++) {
                            suppSets.add(List.of(supps.get(i), supps.get(j), supps.get(k)));
                        }
                    }
                }
                for (List<Item> ss : suppSets) {
                    List<CardInst> test = new ArrayList<>();
                    test.add(CardInst.patent(robo.id, robo.side, 1));
                    test.add(CardInst.patent(ref.id, ref.side, 2));
                    int uidCounter = 3;
                    for (Item si : ss) test.add(CardInst.patent(si.id, si.side, uidCounter++));
                    // For Factory #1 (no factories yet), accept Earth OR Mars operational kits so Factory #1 is NEVER delayed;
                    // for Factory #2+, require Mars operational and strongly reward Jupiter (non-solar) operational kits!
                    String checkZone = (g.sites.values().stream().noneMatch(st -> st != null && st.factory && st.claim != null && st.claim == seat))
                            ? zone : "mars";
                    Cards.Analysis an = Cards.analyze(test, checkZone, StateOps.hasPowersat(g, p), true);
                    // CRITICAL: Robonaut (idx 0) MUST satisfy full cooling (ignoreTherms=false) for Prospecting; Refinery (idx 1) ignores therms (I7g)!
                    if (!Cards.operational(an, 0) || !Cards.operational(an, 1, true, 0)) continue;
                    // Huge preference for kits that ALSO work in Jupiter+ (non-solar supports!)
                    Cards.Analysis anOuter = Cards.analyze(test, "jupiter", StateOps.hasPowersat(g, p), true);
                    boolean worksInOuter = Cards.operational(anOuter, 0) && Cards.operational(anOuter, 1, true, 0);

                    List<String> handIds = new ArrayList<>();
                    Set<Integer> uids = new HashSet<>();
                    int boost = 0;
                    int totalMass = 0;
                    for (Item x : concat(robo, ref, ss)) {
                        totalMass += x.mass;
                        if (x.handIdx >= 0) {
                            handIds.add(x.id);
                            boost += x.mass * boostFactor;
                        } else if (x.uid != null) {
                            uids.add(x.uid);
                        }
                    }
                    if (totalMass > FuelTrack.MAX_DRY_TO_MOVE - 2) continue;
                    boolean ray = Cards.platforms(rst.isru).contains("raygun");
                    boolean buggy = Cards.platforms(rst.isru).contains("buggy");
                    boolean inSpace = handIds.isEmpty();
                    double boostWeight = boost > 10 ? 1.5 : (p.stacks.rocket == null ? 1.2 : 0.85);
                    double rank = rst.isru.r * 3.5 + totalMass * 1.4 + boost * boostWeight + (inSpace ? -10.0 : 0.0)
                            - (ray ? 2.0 : buggy ? 1.0 : 0.0) - (worksInOuter ? 14.0 : 0.0);
                    if (rank < bestRank) {
                        bestRank = rank;
                        best = new FactoryKit(robo.id, ref.id, handIds, uids, rst.isru.r, ray, buggy, boost, inSpace);
                    }
                    break; // smallest valid support set for this (robo, ref) pair
                }
            }
        }
        return best;
    }

    private static <T> List<T> concat(T a, T b, List<T> rest) {
        List<T> out = new ArrayList<>(2 + rest.size());
        out.add(a);
        out.add(b);
        out.addAll(rest);
        return out;
    }

    /** True if any card in {@code cards} is a Colonist with the {@code noAerobrake} restriction. */
    public static boolean hasNoAerobrakeColonist(List<CardInst> cards) {
        for (CardInst c : cards) {
            CardStats st = Cards.stats(c);
            if (st != null && st.ab("noAerobrake")) return true;
        }
        return false;
    }

    /** Finds indices of Hand cards that are in {@code wantedIds} (1-to-1 matching for duplicates). */
    public static List<Integer> matchHandIndices(Player p, List<String> wantedIds) {
        List<Integer> out = new ArrayList<>();
        Set<Integer> used = new HashSet<>();
        for (String id : wantedIds) {
            for (int i = 0; i < p.hand.size(); i++) {
                if (!used.contains(i) && id.equals(p.hand.get(i))) {
                    used.add(i);
                    out.add(i);
                    break;
                }
            }
        }
        return out;
    }

    /** Best free Outpost key ("out1" or "out2") or null if both are occupied. */
    public static String freeOutpostKey(Player p) {
        if (p.stacks.out1 == null || p.stacks.out1.cards.isEmpty() && p.stacks.out1.allFts() == 0) return "out1";
        if (p.stacks.out2 == null || p.stacks.out2.cards.isEmpty() && p.stacks.out2.allFts() == 0) return "out2";
        return null;
    }

    /** Checks whether a Rocket at {@code siteId} can safely lift off (own factory on Size <= 5, or powered thrust > Size with fuel/ISRU). */
    public static boolean canLiftOffAfter(GameState g, int seat, Stack stack, String siteId, int fuelLeftSteps) {
        GameMap.Node n = GameData.get().map.node(siteId);
        if (n == null || !n.isSite() || n.size <= 0) return true;
        Site st = g.sites.get(siteId);
        if (st != null && st.factory && st.claim != null && st.claim == seat && n.size <= 5) return true;
        if (stack == null || stack.cards.isEmpty()) return false;
        GameState sc = Sim.asCurrent(g, seat);
        Player sp = sc.players.get(seat);
        Stack copy = com.hf4all.game.model.StateCopy.copy(stack);
        copy.node = siteId;
        sp.stacks.rocket = copy;
        boolean noFuelReserveNeeded = n.size < 8 && com.hf4all.game.bot.goals.RocketKit.needsNoReserve(sc, sp, copy, siteId);
        for (Engines.Handle h : Engines.of(sc, "rocket")) {
            if (h.net() > n.size) {
                if (noFuelReserveNeeded || h.fuelCons() <= 0 || fuelLeftSteps >= (int) Math.ceil(h.fuelCons() - 1e-9)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Minimum fuel steps needed for 1 burn of the thriftiest engine that can lift off from {@code siteId}, or 0 if ISRU/factory refuel applies. */
    public static int minLiftoffFuelSteps(GameState g, int seat, Stack stack, String siteId) {
        GameMap.Node n = GameData.get().map.node(siteId);
        if (n == null || !n.isSite() || n.size <= 0 || stack == null || stack.cards.isEmpty()) return 0;
        GameState sc = Sim.asCurrent(g, seat);
        Player sp = sc.players.get(seat);
        Stack copy = com.hf4all.game.model.StateCopy.copy(stack);
        copy.node = siteId;
        sp.stacks.rocket = copy;
        if (n.size < 8 && com.hf4all.game.bot.goals.RocketKit.needsNoReserve(sc, sp, copy, siteId)) return 0;
        int best = Integer.MAX_VALUE;
        for (Engines.Handle h : Engines.of(sc, "rocket")) {
            if (h.net() > n.size) best = Math.min(best, (int) Math.ceil(h.fuelCons() - 1e-9));
        }
        return best == Integer.MAX_VALUE ? 999 : best;
    }
}
