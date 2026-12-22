package com.hf4all.game.bot.portfolio;

import com.hf4all.game.bot.Features;
import com.hf4all.game.bot.goals.FlareShelter;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Augmentations;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Colonists;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.FreighterStack;
import com.hf4all.game.engine.Futures;
import com.hf4all.game.engine.Isobank;
import com.hf4all.game.engine.Isotope;
import com.hf4all.game.engine.MobileFactory;
import com.hf4all.game.engine.Politics;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Layer 2a: Macro Regime snapshot for one seat.
 * Captures game phase, infrastructure milestones, cube/token counts, calendar hazards,
 * and persistent strategic choices (colonist queue track, preferred next factory type).
 */
public final class Regime {

    public enum Phase { OPENING, EXPANSION, SCALE_UP, ENDGAME }

    public final int year;
    public final int totalYears;
    public final int yearsLeft;
    public final double progress;       // [0, 1]
    public final Phase phase;

    public final boolean m0, m1, m2, m4, futuresEnabled, isobankEnabled, promotionImplants;
    public final boolean hasHomeBernal;
    public final String homeBernalKey;
    public final String bankNode;
    public final boolean hasSecondBernal;
    public final boolean hasLab;        // promoted & anchored Bernal

    public final int claimCount;
    public final int factoryCount;
    public final int colonyCount;
    public final int beoColonyCount;
    public final int freeCubes;
    public final Set<String> factorySpecs;
    public final Map<String, Integer> factoryBySpec;

    public final boolean hasGwCard;
    public final boolean hasGwInSpace;
    public final boolean hasOperationalGw;
    public final boolean hasTw;
    public final String isoStandard;
    public final boolean hasFreighter;
    public final boolean hasPromotedFreighter;
    public final boolean hasActiveContract;
    public final boolean isobankOn;

    public final boolean flareNextYear;
    public final boolean budgetCutsNextYear;
    public final boolean inAnarchy;
    public final boolean inWar;

    public final Set<String> portfolioIcons;
    public final Set<String> implantedShapes;
    public final int colonistCount;
    public final int colonistLimit;
    public final String colonistTrack;  // "earth" or "space"

    private Regime(
            int year, int totalYears, int yearsLeft, double progress, Phase phase,
            boolean m0, boolean m1, boolean m2, boolean m4, boolean futuresEnabled, boolean isobankEnabled, boolean promotionImplants,
            boolean hasHomeBernal, String homeBernalKey, String bankNode, boolean hasSecondBernal, boolean hasLab,
            int claimCount, int factoryCount, int colonyCount, int beoColonyCount, int freeCubes,
            Set<String> factorySpecs, Map<String, Integer> factoryBySpec,
            boolean hasGwCard, boolean hasGwInSpace, boolean hasOperationalGw, boolean hasTw, String isoStandard,
            boolean hasFreighter, boolean hasPromotedFreighter, boolean hasActiveContract, boolean isobankOn,
            boolean flareNextYear, boolean budgetCutsNextYear, boolean inAnarchy, boolean inWar,
            Set<String> portfolioIcons, Set<String> implantedShapes, int colonistCount, int colonistLimit, String colonistTrack) {
        this.year = year;
        this.totalYears = totalYears;
        this.yearsLeft = yearsLeft;
        this.progress = progress;
        this.phase = phase;
        this.m0 = m0;
        this.m1 = m1;
        this.m2 = m2;
        this.m4 = m4;
        this.futuresEnabled = futuresEnabled;
        this.isobankEnabled = isobankEnabled;
        this.promotionImplants = promotionImplants;
        this.hasHomeBernal = hasHomeBernal;
        this.homeBernalKey = homeBernalKey;
        this.bankNode = bankNode;
        this.hasSecondBernal = hasSecondBernal;
        this.hasLab = hasLab;
        this.claimCount = claimCount;
        this.factoryCount = factoryCount;
        this.colonyCount = colonyCount;
        this.beoColonyCount = beoColonyCount;
        this.freeCubes = freeCubes;
        this.factorySpecs = Collections.unmodifiableSet(factorySpecs);
        this.factoryBySpec = Collections.unmodifiableMap(factoryBySpec);
        this.hasGwCard = hasGwCard;
        this.hasGwInSpace = hasGwInSpace;
        this.hasOperationalGw = hasOperationalGw;
        this.hasTw = hasTw;
        this.isoStandard = isoStandard;
        this.hasFreighter = hasFreighter;
        this.hasPromotedFreighter = hasPromotedFreighter;
        this.hasActiveContract = hasActiveContract;
        this.isobankOn = isobankOn;
        this.flareNextYear = flareNextYear;
        this.budgetCutsNextYear = budgetCutsNextYear;
        this.inAnarchy = inAnarchy;
        this.inWar = inWar;
        this.portfolioIcons = Collections.unmodifiableSet(portfolioIcons);
        this.implantedShapes = Collections.unmodifiableSet(implantedShapes);
        this.colonistCount = colonistCount;
        this.colonistLimit = colonistLimit;
        this.colonistTrack = colonistTrack;
    }

    public static Regime analyze(GameState g, int seat, PortfolioConfig cfg) {
        Player p = g.players.get(seat);
        int total = Math.max(12, g.config.cycles * 12);
        int left = Math.max(1, total - g.year + 1);
        double prog = Math.max(0.0, Math.min(1.0, (double) Math.max(0, g.year - 1) / total));

        boolean m0 = StateOps.hasModule(g, "m0");
        boolean m1 = StateOps.hasModule(g, "m1");
        boolean m2 = StateOps.hasModule(g, "m2");
        boolean m4 = Contracts.active(g);
        boolean fut = Futures.enabled(g);
        boolean isoEnabled = Isobank.enabled(g) && !Isobank.noIsobank(g);
        boolean promoImplants = Augmentations.on(g) && !Augmentations.noPromotionImplants(g);

        String homeKey = m2 ? BernalStack.homeKey(p) : null;
        boolean hasHome = homeKey != null;
        String bank = StateOps.bankNode(p);
        boolean secondBernal = false;
        boolean hasLab = false;
        if (m2) {
            int anchoredCount = 0;
            for (String bk : BernalStack.KEYS) {
                Stack bs = p.stacks.get(bk);
                if (BernalStack.isAnchored(bs)) {
                    anchoredCount++;
                    int bi = BernalStack.indexOfCard(bs.cards);
                    if (bi >= 0 && "p".equals(bs.cards.get(bi).side)) hasLab = true;
                }
            }
            secondBernal = anchoredCount >= 2;
        }

        int claims = 0, factories = 0, colonies = 0, beoColonies = 0;
        Set<String> specs = new HashSet<>();
        Map<String, Integer> bySpec = new HashMap<>();
        var map = GameData.get().map;
        for (Map.Entry<String, Site> e : g.sites.entrySet()) {
            Site s = e.getValue();
            if (s == null || s.claim == null || s.claim != seat) continue;
            claims++;
            if (s.factory) {
                factories++;
                var node = map.node(e.getKey());
                if (node != null && node.spec != null) {
                    specs.add(node.spec);
                    bySpec.merge(node.spec, 1, Integer::sum);
                }
            }
            if (s.colony) {
                colonies++;
                beoColonies++;
            }
        }
        int freeCubes = m0 ? Politics.cubesFree(g, seat) : Math.max(0, 7 - factories);

        boolean hasGwHand = false;
        for (String id : p.hand) {
            if ("gw".equals(GameData.get().cards.deckOf(id))) { hasGwHand = true; break; }
        }
        CardInst gwSpace = Isotope.gwInSpace(p);
        boolean hasGwSpace = gwSpace != null;
        boolean hasTw = gwSpace != null && "p".equals(gwSpace.side);
        boolean hasOpGw = false;
        if (hasGwSpace) {
            for (String k : StateOps.STACKS) {
                Stack s = p.stacks.get(k);
                if (s == null) continue;
                String node = StateOps.stackNode(p, k);
                String zone = node != null ? map.zoneOf(node) : null;
                boolean pushed = StateOps.hasPowersat(g, p);
                Cards.Analysis an = Cards.analyze(s.cards, zone, pushed);
                for (int i = 0; i < s.cards.size(); i++) {
                    if (Isotope.isGw(s.cards.get(i)) && Cards.operational(an, i)) {
                        hasOpGw = true;
                        break;
                    }
                }
                if (hasOpGw) break;
            }
        }

        boolean hasFreighter = p.stacks.freighter != null && FreighterStack.holdsCard(p.stacks.freighter);
        boolean hasPromFreighter = MobileFactory.active(g, p);
        boolean activeContract = p.contract != null;
        boolean isobankOn = Isobank.on(g);

        boolean flareNext = FlareShelter.flareComing(g, seat);
        int nextPos = (g.cyclePos + 1) % 12;
        var rules = GameData.get().rules;
        boolean budgetNext = rules.cycle.get(nextPos).event() && "yellow".equals(rules.seasonAt(nextPos));
        boolean anarchy = g.anarchy;
        boolean war = g.war != null;

        Set<String> portfolio = new HashSet<>();
        if (m4) portfolio.addAll(Contracts.portfolio(g, p));
        Set<String> implanted = Augmentations.on(g) ? new HashSet<>(Augmentations.used(p)) : Set.of();

        int colCount = m2 ? Colonists.count(p) : 0;
        int colLimit = m2 ? Colonists.limit(g, p) : 0;
        String track = "earth";
        if (m4 && Colonists.twoQueues(g)) {
            if (Colonists.holdsSpaceborn(g, p)) track = "space";
            else if (beoColonies > 0 && portfolio.contains("heart") && left >= 12) track = "earth";
            else track = "earth"; // default stable track unless already in spaceborn union
        }

        Phase phase;
        if (left <= cfg.endgameYears) phase = Phase.ENDGAME;
        else if (m2 && !hasHome && g.year <= cfg.homeBernalMaxYear && factories == 0) phase = Phase.OPENING;
        else if (factories < 2) phase = Phase.EXPANSION;
        else phase = Phase.SCALE_UP;

        return new Regime(
                g.year, total, left, prog, phase,
                m0, m1, m2, m4, fut, isoEnabled, promoImplants,
                hasHome, homeKey, bank, secondBernal, hasLab,
                claims, factories, colonies, beoColonies, freeCubes,
                specs, bySpec,
                hasGwHand || hasGwSpace, hasGwSpace, hasOpGw, hasTw, p.isoStd,
                hasFreighter, hasPromFreighter, activeContract, isobankOn,
                flareNext, budgetNext, anarchy, war,
                portfolio, implanted, colCount, colLimit, track);
    }

    public boolean homeComesFirst(PortfolioConfig cfg) {
        return m2 && !hasHomeBernal && year <= cfg.homeBernalMaxYear;
    }

    public boolean futuresActive(PortfolioConfig cfg) {
        return futuresEnabled && year >= cfg.futuresFromYear && (!cfg.futuresNeedGw || hasOperationalGw || hasTw);
    }

    public String summary() {
        return "Y" + year + "/" + totalYears + " " + phase
                + " home=" + hasHomeBernal + " fac=" + factoryCount + factorySpecs
                + " gw=" + (hasTw ? "TW" : hasOperationalGw ? "OP" : hasGwInSpace ? "SPACE" : hasGwCard ? "HAND" : "-")
                + " cubes=" + freeCubes + (flareNextYear ? " FLARE!" : "") + (budgetCutsNextYear ? " CUTS!" : "");
    }
}
