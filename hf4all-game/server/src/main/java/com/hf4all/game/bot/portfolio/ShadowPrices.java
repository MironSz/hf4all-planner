package com.hf4all.game.bot.portfolio;

import com.hf4all.game.bot.BeltRisk;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.goals.FlareShelter;
import com.hf4all.game.bot.goals.Sungrazer;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.Actions;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.CardStats;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.Elevators;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Isotope;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import com.hf4all.planner.model.Season;
import com.hf4all.planner.rules.MoveRules;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Layer 2b: Unified Shadow Prices & Demand Aggregation (in VP-equivalents).
 *
 * <p>All strategic decisions (projects, piggyback bundles, auctions, free-op filler) share this single
 * valuation table. Importantly, {@link #demandForSpec} and {@link #cardUtility} aggregate demand across
 * multiple compatible goals/cards (Synergy Type 1: shared resource/tech synergy).
 */
public final class ShadowPrices {

    private static final List<String> SPECS = List.of("C", "S", "M", "V", "D", "H");

    private final PortfolioConfig cfg;
    private final GameState g;
    private final int seat;
    private final Regime regime;
    private final double vpTurn;
    private final double aquaFade;
    private final Map<String, Double> specValues = new HashMap<>();
    private final Map<String, Double> cardDemand = new HashMap<>();

    public ShadowPrices(GameState g, int seat, Regime regime, PortfolioConfig cfg) {
        this.g = g;
        this.seat = seat;
        this.regime = regime;
        this.cfg = cfg;
        this.vpTurn = computeVpPerTurn(regime, cfg);
        this.aquaFade = computeAquaFade(regime, cfg);
        computeSpecValues();
        computeCardDemand();
    }

    public Regime regime() { return regime; }
    public PortfolioConfig cfg() { return cfg; }
    public double vpPerTurn() { return vpTurn; }

    /** Cost of {@code turns} turns in VP-equivalents. */
    public double turns(double turns) { return turns * vpTurn; }

    /** Marginal VP value of 1 Aqua at a given free-purse level {@code freePurse}. */
    public double marginalAqua(int freePurse) {
        int lo = regime.hasHomeBernal ? cfg.aquaHomeLowThreshold : cfg.aquaLowThreshold;
        int hi = regime.hasHomeBernal ? cfg.aquaHomeHighThreshold : cfg.aquaHighThreshold;
        double m;
        if (freePurse <= lo) m = cfg.aquaVpLow;
        else if (freePurse >= hi) m = cfg.aquaVpFloor;
        else m = cfg.aquaVpLow - (cfg.aquaVpLow - cfg.aquaVpFloor) * (freePurse - lo) / (double) Math.max(1, hi - lo);
        return freePurse <= 0 ? cfg.aquaVpLow : m * aquaFade;
    }

    /** Integral VP cost of spending {@code amount} Aquas starting from {@code freePurse}. */
    public double aquas(int amount, int freePurse) {
        if (amount <= 0) return 0.0;
        double sum = 0.0;
        for (int i = 0; i < amount; i++) sum += marginalAqua(freePurse - i);
        return sum;
    }

    /** Shortcut using the player's current unreserved purse. */
    public double aquas(int amount, Reservations res) {
        Player p = g.players.get(seat);
        return aquas(amount, res == null ? p.aquas : res.freeAquas(p.aquas));
    }

    /** Shadow value of a new cybernetic icon shape (M4). */
    public double cyberIconValue(String shape) {
        if (!regime.m4 || shape == null) return 0.0;
        if (regime.portfolioIcons.contains(shape)) return 0.15;
        double v = cfg.implantNewKindVp;
        if (regime.promotionImplants) {
            int have = regime.portfolioIcons.size();
            if (have < 4) v += 2.0; // needed to unlock Freighter/Bernal/GW->TW promotions
        }
        if ("heart".equals(shape)) {
            if ("earth".equals(regime.colonistTrack) && regime.yearsLeft >= 11) v += 2.5;
            else v *= 0.4;
        }
        return v;
    }

    /** Total value of building a Factory of spectral type {@code spec} (stock + ET unlock + GW + diversity). */
    public double specValue(String spec) {
        return spec == null ? 0.0 : specValues.getOrDefault(spec, 4.0);
    }

    /** Preferred spectral type for the next Factory (with hysteresis toward {@code previousSpec}). */
    public String preferredSpec(String previousSpec) {
        String best = null;
        double bestScore = -1e9;
        for (String sp : SPECS) {
            double sc = specValue(sp) + (sp.equals(previousSpec) ? 1.0 : 0.0);
            if (sc > bestScore) { bestScore = sc; best = sp; }
        }
        return best;
    }

    /**
     * Full value of a Site for building our next Factory: stock VP + spectral demand + elevator +
     * promotion/colony bonuses + powersat + hydration - duplicate penalty - Kreutz melt penalty.
     */
    public double siteFactoryValue(String siteId, boolean alreadyClaimed) {
        GameMap map = GameData.get().map;
        GameMap.Node n = map.node(siteId);
        if (n == null || !n.isSite()) return -100.0;
        double v = specValue(n.spec);
        if (alreadyClaimed) v += 2.5; // saves prospect op + zero bust risk
        if (n.water > 0) v += Math.min(4, n.water) * 0.45; // better ISRU / dirtside hydration potential
        if (n.sub) v += 2.0;  // Submarine colony +2 VP
        if (n.astro) v += 1.0; // Astrobiology colony +1 VP
        if (n.push) v += 1.5; // Powersat ability
        if (n.size <= 5) v += 1.0; // Factory-assist without Lander Burn!
        for (var el : Elevators.all()) {
            if (siteId.equals(el.a()) || siteId.equals(el.b())) {
                v += StateOps.stockPrice(g, n.spec) * 0.45; // potential 2x stock price
                break;
            }
        }
        // Duplicate type penalty if we already own a Factory of this spec in nearby zones
        if (regime.factorySpecs.contains(n.spec)) {
            v -= cfg.duplicateTypePenalty;
        }
        // Kreutz Sungrazer melt hazard
        v -= Sungrazer.penalty(g, siteId);
        return v;
    }

    /**
     * Aggregate utility of owning/acquiring patent card {@code cardId} across all compatible needs
     * (Synergy Type 1: a card serving multiple needs gets combined utility).
     */
    public double cardUtility(String cardId) {
        if (cardId == null || Contracts.isContract(cardId)) return 0.0;
        Double cached = cardDemand.get(cardId);
        if (cached != null) return cached;
        return computeSingleCardUtility(cardId);
    }

    /**
     * Risk-adjusted VP cost of flying {@code route} with {@code stack}:
     * flight turns + ONLY missing water cost (sunk fuel in tank = 0!) + FINAO + Belt risk + Flare risk.
     */
    public double routeCost(RoutePlan route, Stack stack, int fuelAboardSteps, double stackWriteOffVp, Reservations res) {
        if (route == null) return stackWriteOffVp;
        int dry = stack != null && stack.fuel != null ? stack.fuel.dry : Math.max(1, stack == null ? 1 : StateOps.cargoMass(g.players.get(seat), "rocket"));
        int missingSteps = Math.max(0, route.fuelSpent - fuelAboardSteps);
        int missingTanks = tanksForSteps(dry, fuelAboardSteps, missingSteps);
        Player p = g.players.get(seat);
        int finaoEach = Actions.finaoCost(g, p);
        int finaoAquas = route.hazards * finaoEach;

        double beltP = routeBeltLossP(route, stack);
        double flareP = routeFlareLossP(route, stack);
        double cost = turns(route.turns) * 0.85
                + aquas(missingTanks + finaoAquas, res)
                + cfg.riskWeight * (beltP + flareP) * stackWriteOffVp;
        if (Sungrazer.node() != null && Sungrazer.node().equals(route.end)) {
            cost += Sungrazer.penalty(g, route.end);
        }
        return cost;
    }

    /** Probability that at least one card in {@code stack} is lost to a Belt Roll along {@code route}. */
    public double routeBeltLossP(RoutePlan route, Stack stack) {
        if (route == null || stack == null || stack.cards.isEmpty() || route.worstBelt <= 0) return 0.0;
        Player p = g.players.get(seat);
        int shield = Contracts.shieldedBy(g, p);
        GameMap map = GameData.get().map;
        double surviveAll = 1.0;
        int dryMass = stack.fuel != null ? stack.fuel.dry : Math.max(1, StateOps.cargoMass(p, "rocket"));
        int dryStep = FuelTrack.massToStep(dryMass);
        int curWetStep = stack.fuel != null ? stack.fuel.wet : dryStep;
        curWetStep = Math.max(curWetStep, Math.min(FuelTrack.MAX_STEP, dryStep + route.fuelSpent));
        for (RoutePlan.Leg leg : route.legs) {
            int legPos = (g.cyclePos + Math.max(0, leg.turn() - 1)) % 12;
            Season season = Season.valueOf(GameData.get().rules.seasonAt(legPos).toUpperCase(Locale.ROOT));
            var spec = route.engineOf(leg);
            // CRITICAL: Belt Roll subtracts ACTUAL NET THRUST (baseThrust + weight-class mod + solar mod + afterburn), NOT raw baseThrust!
            int legWetStep = (spec != null && leg.afterburn()) ? Math.max(dryStep, curWetStep - spec.afterburnFuelCost()) : curWetStep;
            int wcMod = FuelTrack.weightClass(Math.min(FuelTrack.MAX_STEP, legWetStep)).mod();
            int solarMod = 0;
            if (spec != null && spec.solarPowered()) {
                GameMap.Node fn = map.node(leg.from());
                if (fn != null && fn.z != null) {
                    var z = GameData.get().rules.zone(fn.z);
                    if (z != null && z.solar() != null) solarMod = z.solar();
                }
            }
            int abGain = (spec != null && leg.afterburn()) ? spec.afterburnThrustGain() : 0;
            int netEst = spec != null ? Math.max(0, MoveRules.netThrust(spec.baseThrust(), wcMod, solarMod) + abGain) : 1;
            for (String nodeId : leg.steps()) {
                GameMap.Node n = map.node(nodeId);
                if (n == null || !"radhaz".equals(n.t)) continue;
                double pf = BeltRisk.pFail(stack.cards, roll -> {
                    int sev = MoveRules.beltSeverity(roll, netEst, season);
                    return shield > 0 ? Math.max(0, sev - shield) : sev;
                }, null);
                surviveAll *= (1.0 - pf);
            }
            curWetStep = Math.min(FuelTrack.MAX_STEP, dryStep + Math.max(0, leg.fuelAfter()));
        }
        return 1.0 - surviveAll;
    }

    /** Probability that at least one card in {@code stack} is lost to a Red Solar Flare at leg stops. */
    public double routeFlareLossP(RoutePlan route, Stack stack) {
        if (route == null || stack == null || stack.cards.isEmpty()) return 0.0;
        Player p = g.players.get(seat);
        if (com.hf4all.game.engine.Futures.has(g, p, "ignoreFlares")) return 0.0;
        var rules = GameData.get().rules;
        GameMap map = GameData.get().map;
        int shield = Contracts.shieldedBy(g, p);
        double surviveAll = 1.0;
        for (RoutePlan.Leg leg : route.legs) {
            int endPos = (g.cyclePos + Math.max(1, leg.turn())) % 12;
            if (!rules.cycle.get(endPos).event() || !"red".equals(rules.seasonAt(endPos))) continue;
            if (FlareShelter.sheltered(p, leg.to())) continue;
            String zone = map.zoneOf(leg.to());
            int zMod = zone != null ? rules.zone(zone).flare() : 0;
            int minRad = minVulnerableRad(stack.cards, zone);
            if (minRad >= 99) continue;
            int failRolls = 0;
            for (int r = 1; r <= 6; r++) {
                if (r + zMod - shield > minRad) failRolls++;
            }
            double pFlareHit = (2.0 / 6.0) * (failRolls / 6.0);
            surviveAll *= (1.0 - pFlareHit);
        }
        return 1.0 - surviveAll;
    }

    /** Bounded write-off VP cost of losing or scrapping {@code stack} (replaces infinity). */
    public double writeOffCost(Stack stack) {
        if (stack == null || stack.cards.isEmpty()) return 1.0;
        int mass = 0;
        boolean hasCrew = false;
        boolean hasGlory = false;
        int rareCards = 0;
        for (CardInst c : stack.cards) {
            if (c.crew != null) {
                hasCrew = true;
                if (c.glory != null) hasGlory = true;
            } else {
                mass += Cards.massOf(c);
                if ("b".equals(c.side) || "p".equals(c.side)) rareCards++;
            }
        }
        int fuelTanks = stack.allFts() + (stack.fuel == null ? 0 : tanksForSteps(stack.fuel.dry, 0, FuelTrack.fuelSteps(stack.fuel)));
        double cost = turns(2) + (mass + fuelTanks) * cfg.aquaVpLow + rareCards * 3.0;
        if (hasGlory) cost += cfg.gloryBonusVp;
        if (hasCrew) cost += 2.5;
        return Math.max(2.0, cost);
    }

    /** Number of whole water tanks required to add {@code extraSteps} starting from {@code currentSteps} at {@code dry}. */
    public static int tanksForSteps(int dry, int currentSteps, int extraSteps) {
        if (extraSteps <= 0) return 0;
        int d = Math.max(1, Math.min(FuelTrack.MAX_DRY_TO_MOVE, dry));
        int baseStep = FuelTrack.massToStep(d);
        int curWet = Math.min(FuelTrack.massToStep(FuelTrack.MAX_MASS), baseStep + currentSteps);
        int needWet = curWet + extraSteps;
        int tanks = 0;
        int step = curWet;
        while (step < needWet && tanks < 32) {
            int next = FuelTrack.redShift(step, 1);
            if (next <= step) return 32;
            step = next;
            tanks++;
        }
        return tanks;
    }

    private static int minVulnerableRad(List<CardInst> cards, String zone) {
        Cards.Analysis an = Cards.analyze(cards, zone);
        int min = 99;
        for (int i = 0; i < cards.size(); i++) {
            CardInst c = cards.get(i);
            if (c.crew != null && c.glory == null) continue;
            CardStats st = Cards.stats(c);
            if (st.ab("flareImmune") && Cards.operational(an, i)) continue;
            min = Math.min(min, st.radOr0());
        }
        return min;
    }

    private static double computeVpPerTurn(Regime r, PortfolioConfig cfg) {
        if (r.phase == Regime.Phase.ENDGAME) return cfg.vpPerTurnLate;
        if (r.progress < 0.35) return cfg.vpPerTurnEarly;
        if (r.progress < 0.75) return cfg.vpPerTurnMid;
        return cfg.vpPerTurnLate;
    }

    private static double computeAquaFade(Regime r, PortfolioConfig cfg) {
        if (r.yearsLeft >= cfg.aquaFadeYears) return 1.0;
        double t = Math.max(0.0, Math.min(1.0, (double) r.yearsLeft / Math.max(1, cfg.aquaFadeYears)));
        return cfg.aquaFadeEndShare + (1.0 - cfg.aquaFadeEndShare) * t;
    }

    private void computeSpecValues() {
        Player p = g.players.get(seat);
        CardDb db = GameData.get().cards;
        for (String sp : SPECS) {
            int stock = StateOps.stockPrice(g, sp);
            double v = stock + (regime.factorySpecs.contains(sp) ? 0.5 : cfg.factoryBaseCapValue * (1.0 - 0.5 * regime.progress));
            // Synergy 1: aggregate Black-Side upgrade value of owned cards (Hand + White-Sides on map)
            int matchingCards = 0;
            for (String id : p.hand) {
                if (sp.equals(blackSpec(db, id))) {
                    matchingCards++;
                    if ("gw".equals(db.deckOf(id))) v += 6.0;
                    else if ("freighter".equals(db.deckOf(id))) v += 3.0;
                }
            }
            for (String k : StateOps.STACKS) {
                Stack s = p.stacks.get(k);
                if (s == null) continue;
                for (CardInst c : s.cards) {
                    if (c.crew != null) continue;
                    if ("w".equals(c.side) && sp.equals(blackSpec(db, c.id))) matchingCards++;
                    if (Isotope.isGw(c) && sp.equals(Isotope.specOf(c))) v += 5.0; // isotope refueling source!
                }
            }
            if (!regime.factorySpecs.contains(sp)) {
                v += Math.min(4, matchingCards) * 1.6;
            }
            // Also check visible GW top card
            if (regime.m1 && !regime.hasGwCard) {
                List<String> gwDeck = g.decks.get("gw");
                if (gwDeck != null && !gwDeck.isEmpty() && sp.equals(blackSpec(db, gwDeck.get(0)))) {
                    v += 2.0;
                }
            }
            specValues.put(sp, v);
        }
    }

    private void computeCardDemand() {
        Player p = g.players.get(seat);
        for (String id : p.hand) cardDemand.put(id, computeSingleCardUtility(id));
        for (List<String> deck : g.decks.values()) {
            if (deck != null && !deck.isEmpty()) {
                String top = deck.get(0);
                cardDemand.putIfAbsent(top, computeSingleCardUtility(top));
            }
        }
    }

    private double computeSingleCardUtility(String cardId) {
        CardDb db = GameData.get().cards;
        String deck = db.deckOf(cardId);
        if (deck == null) return 0.0;
        Player p = g.players.get(seat);
        CardDb.CardDef def = db.def(cardId);
        if (def == null) return 0.0;
        CardStats front = def.front() != null ? Cards.sideStats(cardId, def.frontKey()) : null;
        CardStats back = def.b != null ? Cards.sideStats(cardId, "b") : null;
        double v = 0.0;

        switch (deck) {
            case "bernal" -> {
                if (!regime.m2) return 0.0;
                int owned = Operations.ownedCount(p, "bernal");
                if (!regime.hasHomeBernal && owned == 0) v += 14.0;
                else if (regime.hasHomeBernal && owned < 2 && regime.factoryCount >= 1 && regime.yearsLeft >= 14) v += 6.5;
                if (front != null && front.ab("homeNoDouble")) v += 2.5; // Lofstrom / GEO Elevator
            }
            case "gw" -> {
                if (!regime.m1 || Operations.ownedCount(p, "gw") > 0) return 0.0;
                String sp = blackSpec(db, cardId);
                if (regime.factorySpecs.contains(sp)) v += 10.0;
                else if (regime.factoryCount >= 1 && regime.yearsLeft >= 24) v += 3.5;
                else v += 0.5;
            }
            case "freighter" -> {
                if (!regime.m1 || Operations.ownedCount(p, "freighter") > 0) return 0.0;
                String sp = blackSpec(db, cardId);
                if (regime.factoryCount >= 1 && ("ANY".equals(sp) || regime.factorySpecs.contains(sp))) v += 5.5;
                else if (regime.factoryCount >= 1) v += 1.5;
            }
            case "robonaut" -> {
                boolean hasRobo = hasOwnedDeck(p, db, "robonaut");
                int isru = front != null && front.isru != null ? front.isru.r : 4;
                boolean ray = front != null && front.isru != null && Cards.platforms(front.isru).contains("raygun");
                boolean buggy = front != null && front.isru != null && Cards.platforms(front.isru).contains("buggy");
                if (!hasRobo) v += 6.0 + (4 - isru) * 1.0 + (ray ? 1.5 : buggy ? 0.8 : 0.0);
                else v += Math.max(0, 3 - isru) * 1.2 + (ray ? 1.2 : 0.0);
                if (back != null && regime.factorySpecs.contains(back.spec)) v += 1.5;
            }
            case "refinery" -> {
                boolean hasRef = hasOwnedDeck(p, db, "refinery");
                int mass = front != null && front.mass != null ? front.mass : 3;
                boolean noSupp = front != null && (front.req == null || (empty(front.req.gen) && empty(front.req.reactor)));
                if (!hasRef) v += 5.5 + (noSupp ? 1.8 : 0.0) - mass * 0.25;
                else if (noSupp) v += 2.0;
                if (back != null && regime.factorySpecs.contains(back.spec)) v += 1.2;
            }
            case "thruster" -> {
                v += scoreThrusterCard(front, back);
            }
            case "generator", "reactor", "radiator" -> {
                // Synergy 1: check how many owned cards (Hand + stacks) need this support!
                int helps = countSupportedOwnedCards(p, cardId, deck);
                if (helps > 0) v += 3.5 + (helps - 1) * 2.2;
                else if ("generator".equals(deck) && !hasOwnedDeck(p, db, "generator")) v += 2.5;
                else if ("reactor".equals(deck) && !hasOwnedDeck(p, db, "reactor")) v += 1.8;
                else if ("radiator".equals(deck) && !hasOwnedDeck(p, db, "radiator")) v += 1.2;
                // Penalty for heatsink fountain as only Bernal radiator
                if (front != null && front.ab("fountain")) v -= 0.8;
            }
            default -> { }
        }
        // Bonus supports arbitrage value (I2g): acquiring a card with required supports yields free extra cards!
        if (front != null && front.req != null && !p.hand.contains(cardId)) {
            int bonusCards = (!empty(front.req.gen) ? 1 : 0) + (!empty(front.req.reactor) ? 1 : 0);
            v += bonusCards * 0.6;
        }
        return Math.max(0.0, v);
    }

    private double scoreThrusterCard(CardStats front, CardStats back) {
        double v = 0.0;
        if (front != null && front.thrust != null) {
            double f = front.thrust.f;
            int base = front.thrust.t;
            if (Boolean.TRUE.equals(front.sail) || f <= 0.001) v += 3.8; // zero-fuel cruise / claim tour
            else if (f <= 1.0 && base >= 2) v += 4.5 + Math.min(4, base) * 0.4;
            else if (f <= 2.0 && base >= 4) v += 4.2 + Math.min(6, base) * 0.3;
            else if (base >= 8 && f <= 4.0) v += 3.5; // strong lander
            else v += 1.2;
            if (front.mass != null) v -= front.mass * 0.2;
        }
        if (back != null && back.thrust != null && regime.factorySpecs.contains(back.spec)) {
            if (back.thrust.f <= 2.0 && back.thrust.t >= 6) v += 3.0;
            else if (back.thrust.f <= 1.0) v += 2.0;
        }
        return Math.max(0.0, v);
    }

    private static CardStats safeStats(String cardId, String side) {
        if (cardId == null || Contracts.isContract(cardId)) return null;
        CardDb.CardDef def = GameData.get().cards.def(cardId);
        if (def == null) return null;
        if ("b".equals(side) && def.b == null) return null;
        if ("p".equals(side) && def.p == null) return null;
        if ("w".equals(side) && def.w == null) return def.b != null ? Cards.sideStats(cardId, "b") : null;
        return def.side(side) != null ? Cards.sideStats(cardId, side) : null;
    }

    private int countSupportedOwnedCards(Player p, String candidateId, String deck) {
        CardStats candW = safeStats(candidateId, "w");
        CardStats candB = safeStats(candidateId, "b");
        int count = 0;
        for (String id : p.hand) {
            if (id.equals(candidateId)) continue;
            if (cardNeeds(id, "w", candW, deck) || cardNeeds(id, "b", candB, deck)) count++;
        }
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null) continue;
            for (CardInst c : s.cards) {
                if (c.crew != null) continue;
                if (cardNeeds(c.id, c.side, candW, deck) || cardNeeds(c.id, c.side, candB, deck)) count++;
            }
        }
        return count;
    }

    private static boolean cardNeeds(String targetId, String targetSide, CardStats provider, String deck) {
        if (provider == null) return false;
        CardStats ts = safeStats(targetId, targetSide);
        if (ts == null || ts.req == null) return false;
        if ("generator".equals(deck) && !empty(ts.req.gen)) return Cards.provides(provider, "gen", ts.req.gen);
        if ("reactor".equals(deck) && !empty(ts.req.reactor)) return Cards.provides(provider, "reactor", ts.req.reactor);
        if ("radiator".equals(deck) && ts.req.therms != null && ts.req.therms > 0) return provider.therms != null && provider.therms > 0;
        return false;
    }

    public static String blackSpec(CardDb db, String cardId) {
        CardStats bs = safeStats(cardId, "b");
        return bs != null ? bs.spec : null;
    }

    private static boolean hasOwnedDeck(Player p, CardDb db, String deck) {
        for (String id : p.hand) if (deck.equals(db.deckOf(id))) return true;
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null) continue;
            for (CardInst c : s.cards) if (c.crew == null && deck.equals(db.deckOf(c.id))) return true;
        }
        return false;
    }

    private static boolean empty(List<?> l) { return l == null || l.isEmpty(); }
}
