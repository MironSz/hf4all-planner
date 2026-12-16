package com.hf4all.game.bot;

import com.hf4all.game.bot.goals.FlareShelter;
import com.hf4all.game.bot.goals.GwRocketGoal;
import com.hf4all.game.bot.goals.RocketKit;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.CardStats;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Colonists;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.Elevators;
import com.hf4all.game.engine.Events;
import com.hf4all.game.engine.FreighterStack;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Futures;
import com.hf4all.game.engine.Isotope;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.Promotion;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Score;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Layer-3 heuristic state evaluator {@code Eval(S)}.
 * Strictly avoids {@code Pathfinder.traverse}, {@code RoutePlanner}, and JSON/Gson copying,
 * running in microseconds per simulated state.
 */
public final class StateEvaluator {

    private final BotParams params;

    public StateEvaluator(BotParams params) {
        this.params = params;
    }

    /** Heuristic evaluation of {@code g} from seat {@code me}'s perspective (phase-aware VP + forward-looking engine potentials). */
    public double eval(GameState g, int me) {
        Player p = g.players.get(me);
        Score myScore = Events.score(g, me);
        int politicsVp = myScore.delegates + myScore.politics;
        int coreVp = myScore.total - politicsVp;
        double vpW = PhaseManager.vpWeight(g);
        double engW = PhaseManager.engineWeight(g);

        double vpTerm = (0.35 + 1.65 * vpW) * coreVp
                + (1.20 * Math.max(0.0, vpW - 0.35)) * politicsVp;
        double engineScore = (0.55 + 0.45 * engW) * evalEngine(g, me, p, myScore);
        MilestoneManager.Snapshot ms = MilestoneManager.evaluate(g, me);
        double milestoneShaping = (ms.homeBernal() ? 4.5 : 0.0)
                + (ms.firstFactory() ? 5.0 : 0.0)
                + (ms.stableEconomy() ? 1.5 : 0.0)
                + (ms.lateTech() ? 2.0 : 0.0);

        return vpTerm + engineScore + milestoneShaping;
    }

    private double evalEngine(GameState g, int me, Player p, Score myScore) {
        double score = 0.0;
        boolean hasHome = BernalStack.hasHome(p);
        GameMap map = GameData.get().map;

        // Pillar 3: Home Bernal progression
        if (hasHome) {
            score += 10.0;
        } else {
            for (String bk : BernalStack.KEYS) {
                Stack bs = p.stacks.get(bk);
                if (bs == null) continue;
                if (BernalStack.isHomeOrbit(bs.node)) score += 6.0;
                else if (!"90".equals(bs.node)) score += 3.5;
                else score += 2.5;
            }
            for (String id : p.hand) {
                if ("bernal".equals(GameData.get().cards.deckOf(id))) {
                    score += 1.5;
                    break;
                }
            }
        }

        // Pillar 4: Diverse factories, claims, Space Elevators & Dirtside-promotable Factory readiness
        Set<String> uniqueSpecs = new HashSet<>();
        int connectedElevators = 0;
        int unbuiltElevatorEnds = 0;
        boolean hasPromotableDirtsideSite = false;
        boolean needSecondBernal = hasHome && com.hf4all.game.bot.goals.DirtsideBernalGoal.anchoredSecond(p) == null;
        List<CardDb.Dome> deckBernalDomes = null;
        if (needSecondBernal && StateOps.hasModule(g, "m2")) {
            deckBernalDomes = new ArrayList<>();
            List<String> bDeck = g.decks.get("bernal");
            if (bDeck != null) {
                for (String bid : bDeck) {
                    var ws = Cards.sideStats(bid, "w");
                    if (ws != null && ws.dome != null) deckBernalDomes.add(ws.dome);
                }
            }
        }
        for (String id : StateOps.siteIds(g)) {
            Site s = g.sites.get(id);
            if (s == null || s.claim == null || s.claim != me || !s.factory) continue;
            GameMap.Node n = map.node(id);
            if (n != null && n.spec != null) uniqueSpecs.add(n.spec);
            if (Elevators.connected(g, id)) {
                connectedElevators++;
            } else if (StateOps.hasModule(g, "m1")) {
                for (var e : Elevators.all()) {
                    if (e.module() == null && !Elevators.built(g, e.id()) && (id.equals(e.a()) || id.equals(e.b()))) {
                        unbuiltElevatorEnds++;
                        break;
                    }
                }
            }
            if (needSecondBernal && !hasPromotableDirtsideSite && n != null && !Operations.isLuna(id)
                    && deckBernalDomes != null && !com.hf4all.game.bot.goals.DirtsideBernalGoal.anchorSpaces(id).isEmpty()) {
                for (CardDb.Dome d : deckBernalDomes) {
                    if (Promotion.colonyKind(d, n) != null) { hasPromotableDirtsideSite = true; break; }
                }
            }
        }
        score += 7.0 * myScore.factories
                + 5.5 * uniqueSpecs.size()
                + 2.2 * myScore.claims
                + 7.0 * connectedElevators
                + 2.8 * unbuiltElevatorEnds
                + (hasPromotableDirtsideSite ? 4.0 : 0.0);

        MilestoneManager.Snapshot ms = MilestoneManager.evaluate(g, me);
        if (hasHome && ms.firstFactory()) {
            CardDb.Dome handBernalDome = null;
            for (String id : p.hand) {
                if ("bernal".equals(GameData.get().cards.deckOf(id))) {
                    var wStats = Cards.sideStats(id, "w");
                    handBernalDome = wStats == null ? null : wStats.dome;
                    if (handBernalDome != null && hasDirtsideAnchorageForDome(g, me, p, handBernalDome)) {
                        score += 2.0;
                    } else {
                        score += 0.4;
                    }
                    break;
                }
            }
            CardDb.Dome secondDome = secondBernalDome(p, handBernalDome);
            if (secondDome != null && hasOwnFactoryMatchingDome(g, me, secondDome)) {
                score += 3.5;
            }
        }

        // Pillar 2: GW card in hand (keep hand bonus smaller than ET-produced in space so ET-produce never drops score!)
        String neededGwSpec = null;
        CardDb.Dome neededTwDome = null;
        for (String id : p.hand) {
            if ("gw".equals(GameData.get().cards.deckOf(id))) {
                score += ms.endgame() ? 0.3 : 1.5;
                var bStats = Cards.sideStats(id, "b");
                if (bStats != null) {
                    if (bStats.spec != null && !"ANY".equals(bStats.spec)) neededGwSpec = bStats.spec;
                    if (bStats.dome != null) neededTwDome = bStats.dome;
                }
                for (String siteId : StateOps.siteIds(g)) {
                    Site st = g.sites.get(siteId);
                    if (st != null && st.factory && st.claim != null && st.claim == me && Operations.etMatches(g, p, siteId, id)) {
                        score += 2.0;
                        break;
                    }
                }
                break;
            }
        }
        // Check space GW dome too so ET-producing GW from hand to space preserves factory/colony shaping
        if (neededTwDome == null) {
            for (String key : StateOps.STACKS) {
                Stack st = p.stacks.get(key);
                if (st == null || "leo".equals(key)) continue;
                for (CardInst ci : st.cards) {
                    if (Isotope.isGw(ci) && "b".equals(ci.side)) {
                        neededTwDome = Promotion.domeOf(ci);
                        break;
                    }
                }
                if (neededTwDome != null) break;
            }
        }
        if (neededGwSpec != null) {
            for (String siteId : StateOps.siteIds(g)) {
                Site st = g.sites.get(siteId);
                if (st != null && st.claim != null && st.claim == me) {
                    GameMap.Node n = map.node(siteId);
                    if (n != null && neededGwSpec.equals(n.spec)) {
                        score += st.factory ? 3.5 : 3.0;
                        break;
                    }
                }
            }
        }
        if (neededTwDome != null && !ms.endgame()) {
            if (hasOwnFactoryMatchingDome(g, me, neededTwDome)) score += 3.5;
            if (hasOwnColonyOrLabMatchingDome(g, me, p, neededTwDome)) score += 5.0;
        }

        // Guard against stranding two Bernals at LEO before anchoring Home Bernal
        if (!hasHome && p.stacks.kalpana != null && p.stacks.stanford != null) score -= 5.0;

        // Active space stacks, lightweight efficient ships, GW/TW, Black/Purple cards in play
        boolean pushed = StateOps.hasPowersat(g, p);
        boolean flareComing = FlareShelter.flareComing(g, me);
        Set<String> seenBlackIds = new HashSet<>();
        for (String key : StateOps.STACKS) {
            Stack s = p.stacks.get(key);
            if (s == null) continue;
            String node = StateOps.stackNode(p, key);
            if (Boolean.TRUE.equals(s.glitch)) score -= 2.0;
            if (flareComing && !"leo".equals(key)) {
                int exp = FlareShelter.exposed(p, s.cards, node, params.flare.safeRad);
                if (exp > 0) score -= 1.5 * exp;
            }
            if (FreighterStack.KEY.equals(key)) {
                score += 6.0;
                int fi = FreighterStack.indexOfCard(s.cards);
                if (fi >= 0 && Promotion.isPromoted(s.cards.get(fi))) score += 3.0;
                if (s.cards.size() > 1) score += StateOps.atBank(p, node) ? 3.5 : 2.0;
            }
            if ("leo".equals(key)) {
                int leoStaged = 0;
                for (CardInst ci : s.cards) {
                    if (ci.crew != null) continue;
                    String deck = GameData.get().cards.deckOf(ci.id);
                    if ("bernal".equals(deck)) {
                        score += 1.5;
                    } else if (!hasHome && leoStaged < 3) {
                        leoStaged++;
                        score += 0.45;
                    }
                }
                continue;
            }

            String zone = map.zoneOf(node);
            Cards.Analysis an = Cards.analyze(s.cards, zone, pushed);
            int dryMass = Math.max(1, StateOps.cargoMass(p, key));
            int wMod = FuelTrack.weightClass(FuelTrack.massToStep(dryMass)).mod();
            double bestThrust = 0.0;
            int bestEffNet = 0;
            boolean hasAnyThruster = false;
            boolean hasRobo = false;
            boolean hasRef = false;
            boolean hasCrew = false;
            boolean hasGw = false;
            int activeColCount = 0;
            Site nodeSite = g.sites.get(node);
            boolean ownFactoryHere = nodeSite != null && nodeSite.factory && nodeSite.claim != null && nodeSite.claim == me;
            boolean bernalDirtsideHere = BernalStack.isAnchored(s) && BernalStack.hasDirtsideAt(g, p, node);
            for (int i = 0; i < s.cards.size(); i++) {
                CardInst ci = s.cards.get(i);
                if (ci.crew != null) {
                    hasCrew = true;
                    if (ci.glory != null) score += 2.0;
                    continue;
                }
                CardStats st = an.st.get(i);
                if (Colonists.isColonist(ci)) {
                    if (Colonists.isPromoted(ci)) score += 14.0;
                    if ("rocket".equals(key) && activeColCount < 2) {
                        score += 3.0;
                        activeColCount++;
                    } else if ((ownFactoryHere || BernalStack.isAnchored(s)) && activeColCount < 2) {
                        score += 1.8;
                        activeColCount++;
                    }
                    if ("engineer".equals(st.profession) && (ownFactoryHere || bernalDirtsideHere)) score += 4.5;
                    if ("miner".equals(st.profession) && (ownFactoryHere || bernalDirtsideHere)) score += 3.0;
                    if ("prospector".equals(st.profession) && ("rocket".equals(key) || ownFactoryHere)) score += 2.0;
                    continue;
                }
                boolean op = Cards.operational(an, i);
                if (st.thrust != null) hasAnyThruster = true;
                if ("w".equals(ci.side) && op && "rocket".equals(key)
                        && ("robonaut".equals(st.deck) || "refinery".equals(st.deck)
                        || "generator".equals(st.deck) || "reactor".equals(st.deck) || "radiator".equals(st.deck))) {
                    score += 0.8;
                }
                if ("b".equals(ci.side)) {
                    if (seenBlackIds.add(ci.id)) {
                        boolean activeMobile = "rocket".equals(key) || FreighterStack.KEY.equals(key) || BernalStack.isKey(key);
                        score += activeMobile ? 3.5 : 1.0;
                        if ("rocket".equals(key) && op) score += 1.8;
                    }
                }
                if ("p".equals(ci.side)) score += 5.5;
                if (Isotope.isGw(ci)) {
                    hasGw = true;
                    if (op && Promotion.isPromoted(ci)) {
                        score += 36.0;
                        if (FuelPump.isotopes(s) > 0 || FuelPump.freeGw(s)) score += 4.0;
                    } else if (Promotion.isPromoted(ci)) {
                        score += 18.0;
                    } else if (op) {
                        score += 16.0;
                        CardDb.Dome dome = Promotion.domeOf(ci);
                        if (dome != null) {
                            boolean facMatch = hasOwnFactoryMatchingDome(g, me, dome);
                            boolean colMatch = hasOwnColonyOrLabMatchingDome(g, me, p, dome);
                            if (facMatch) score += 4.0;
                            if (colMatch) score += 6.5;
                            boolean atPromo = Promotion.promotionPlace(g, p, node, dome)
                                    || (ownFactoryHere && hasCrew && Promotion.colonyKind(dome, map.node(node)) != null);
                            if (atPromo) score += 5.0;
                        }
                        List<CardInst> twCards = new ArrayList<>(s.cards);
                        twCards.set(i, CardInst.patent(ci.id, "p", ci.uid));
                        int twLack = GwRocketGoal.lack(twCards, zone);
                        if (twLack == 0) score += 6.5;
                        else if (twLack < 10) score += 2.5;
                    } else {
                        score += 9.5;
                        if (an.supported[i]) score += 2.5;
                    }
                }
                if (op && st.thrust != null) {
                    int effNet = st.thrust.t + wMod;
                    if (effNet > bestEffNet) bestEffNet = effNet;
                    double effFuel = 1.0 / Math.max(0.25, st.thrust.f);
                    double tv = 2.0 + 0.75 * Math.max(0, effNet) + 1.2 * Math.min(4.0, effFuel);
                    if (tv > bestThrust) bestThrust = tv;
                }
                if (op && "robonaut".equals(st.deck)) hasRobo = true;
                if (op && "refinery".equals(st.deck)) hasRef = true;
                if ("p".equals(ci.side) && Futures.enabled(g) && Futures.defOf(ci) != null) score += 1.5;
            }
            score += bestThrust;
            if (hasGw) {
                score += (s.fuel != null && "isotope".equals(s.fuel.grade) ? 4.5 : 0.0)
                        + 1.5 * Math.min(3.5, FuelPump.isotopes(s));
            } else if (s.isoFtsOr0() > 0) {
                score += 1.0 * Math.min(4, s.isoFtsOr0());
            }
            if (hasRobo) score += 2.2;
            if (hasRef) score += 2.2;
            if (hasRobo && hasRef) score += 3.0;

            if ("rocket".equals(key)) {
                score -= 0.25 * Math.max(0, dryMass - 8);
                if (hasAnyThruster && bestEffNet <= 0) score -= 5.0;
                if (bestThrust > 0 && hasRobo && hasRef && dryMass <= 12) score += 4.0;
                if (hasHome && ms.firstFactory()) {
                    int bi = BernalStack.indexOfCard(s.cards);
                    if (bi >= 0) {
                        score += 11.0;
                        if (an.supported[bi]) score += 3.0;
                        CardDb.Dome bDome = Cards.stats(s.cards.get(bi)).dome;
                        if (isNodeValidDirtsideAnchorage(g, me, p, node, bDome)) score += 5.0;
                    }
                }
            }

            // Unanchored 2nd Bernal progressing toward a Dirtside Factory (penalize abandoning it at LEO #90)
            if (BernalStack.isKey(key) && hasHome && ms.firstFactory() && !BernalStack.isAnchored(s)) {
                int bi = BernalStack.indexOfCard(s.cards);
                boolean opBernal = bi >= 0 && Cards.operational(an, bi);
                if ("90".equals(node)) {
                    score -= 6.0;
                } else if (node.equals(BernalStack.homeNode(p))) {
                    score += 6.5;
                } else {
                    score += 8.0;
                    if (opBernal) score += 3.0;
                    if (bestThrust > 0) score += 2.0;
                }
                CardDb.Dome bDome = bi >= 0 ? Cards.stats(s.cards.get(bi)).dome : null;
                for (String adj : map.adjacentSites(node)) {
                    Site adjSite = g.sites.get(adj);
                    if (adjSite != null && adjSite.factory && BernalStack.bernalsServing(g, me, adj).isEmpty()
                            && (bDome == null || Promotion.colonyKind(bDome, map.node(adj)) != null)) {
                        score += 8.0;
                        break;
                    }
                }
            }

            boolean awayFromBank = !StateOps.atBank(p, node);
            if (s.fuel != null) {
                int steps = FuelTrack.fuelSteps(s.fuel);
                score += 0.025 * Math.min(10, steps);
            }
            if (awayFromBank) {
                if ("rocket".equals(key)) score += 2.2;
                if (hasCrew) score += 2.2;
                GameMap.Node atNode = map.node(node);
                if (atNode != null && atNode.isSite()) {
                    Site site = g.sites.get(node);
                    boolean unclaimed = site == null || (site.claim == null && !Boolean.TRUE.equals(site.busted));
                    if (unclaimed && hasRobo) score += 4.5;
                    boolean ownClaimNoFactory = site != null && site.claim != null && site.claim == me && !site.factory;
                    if (ownClaimNoFactory && hasRobo && hasRef) score += 7.0;
                }
            }
        }

        // Futures ready to attempt (without Sim.asCurrent)
        if (Futures.enabled(g) && g.current == me && g.move == null && g.pending == null) {
            var views = Futures.views(g);
            if (views != null) {
                for (Futures.View v : views) {
                    if (!v.done && v.ok) score += 6.0 + 1.2 * v.vp;
                }
            }
        }

        // Economy: modest Aqua utility so money converts into development; penalize endgame hoarding
        int yearsLeft = Currency.yearsLeft(g);
        Currency.Purse purse = Currency.purse(params, Math.max(0, p.aquas), hasHome, yearsLeft);
        double aquaUtil = p.aquas <= 0 ? 0.0 : purse.cost(p.aquas);
        score += Math.min(2.0, 0.14 * aquaUtil);
        if (yearsLeft <= 12 && p.aquas > 15) {
            score -= 0.08 * Math.min(40, p.aquas - 15);
        }

        // Hand patent cards (keep light reserve)
        int patents = Contracts.patentHand(p);
        score += 0.20 * Math.min(4, patents);
        if (!StateOps.academiaExempt(g, p) && patents > 4) {
            score -= 0.2 * (patents - 4);
        }

        // Pillar 3: Colonists & Anchored Dirtside Bernals (hydration + Lab promotion)
        if (StateOps.hasModule(g, "m2")) {
            score += 2.2 * Colonists.count(p);
            for (String bk : BernalStack.KEYS) {
                Stack bs = p.stacks.get(bk);
                if (BernalStack.isAnchored(bs) && !BernalStack.isHomeOrbit(bs.node)) {
                    var ds = BernalStack.dirtsidesOf(g, me, bk);
                    if (!ds.isEmpty()) {
                        int hyd = 0;
                        for (BernalStack.Dirtside d : ds) hyd += map.node(d.site()).water;
                        score += 22.0 + 2.5 * hyd;
                        int bi = BernalStack.indexOfCard(bs.cards);
                        if (bi >= 0) {
                            CardInst bCard = bs.cards.get(bi);
                            if (Promotion.isPromoted(bCard)) {
                                score += 14.0;
                            } else {
                                CardDb.Dome dome = Cards.stats(bCard).dome;
                                for (BernalStack.Dirtside d : ds) {
                                    Site dSite = g.sites.get(d.site());
                                    if (dSite != null && dSite.colony && dSite.claim != null && dSite.claim == me
                                            && Promotion.colonyKind(dome, map.node(d.site())) != null) {
                                        score += 4.0;
                                        break;
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        return score;
    }

    private static CardDb.Dome secondBernalDome(Player p, CardDb.Dome handDome) {
        String home = BernalStack.homeKey(p);
        for (String bk : BernalStack.KEYS) {
            if (bk.equals(home)) continue;
            Stack bs = p.stacks.get(bk);
            if (bs != null && !BernalStack.isAnchored(bs)) {
                int bi = BernalStack.indexOfCard(bs.cards);
                if (bi >= 0) return Cards.stats(bs.cards.get(bi)).dome;
            }
        }
        if (p.stacks.rocket != null) {
            int bi = BernalStack.indexOfCard(p.stacks.rocket.cards);
            if (bi >= 0) return Cards.stats(p.stacks.rocket.cards.get(bi)).dome;
        }
        return handDome;
    }

    private static boolean hasOwnFactoryMatchingDome(GameState g, int me, CardDb.Dome dome) {
        if (dome == null) return false;
        GameMap map = GameData.get().map;
        for (String sid : StateOps.siteIds(g)) {
            Site s = g.sites.get(sid);
            if (s != null && s.factory && s.claim != null && s.claim == me && Promotion.colonyKind(dome, map.node(sid)) != null) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasOwnColonyOrLabMatchingDome(GameState g, int me, Player p, CardDb.Dome dome) {
        if (dome == null) return false;
        GameMap map = GameData.get().map;
        for (String sid : StateOps.siteIds(g)) {
            Site s = g.sites.get(sid);
            if (s != null && s.colony && s.claim != null && s.claim == me && Promotion.colonyKind(dome, map.node(sid)) != null) {
                return true;
            }
        }
        for (String bk : BernalStack.KEYS) {
            Stack bs = p.stacks.get(bk);
            if (BernalStack.isAnchored(bs) && Promotion.labAt(p, bs.node)) return true;
        }
        return false;
    }

    private static boolean hasDirtsideAnchorageForDome(GameState g, int me, Player p, CardDb.Dome dome) {
        if (dome == null) return false;
        GameMap map = GameData.get().map;
        for (String sid : StateOps.siteIds(g)) {
            Site s = g.sites.get(sid);
            if (s == null || !s.factory || s.claim == null || s.claim != me) continue;
            if (!BernalStack.bernalsServing(g, me, sid).isEmpty()) continue;
            if (Promotion.colonyKind(dome, map.node(sid)) == null) continue;
            for (String n : com.hf4all.game.bot.goals.DirtsideBernalGoal.anchorSpaces(sid)) {
                if (isNodeValidDirtsideAnchorage(g, me, p, n, dome)) return true;
            }
        }
        return false;
    }

    private static boolean isNodeValidDirtsideAnchorage(GameState g, int me, Player p, String node, CardDb.Dome dome) {
        if (node == null || BernalStack.isHomeOrbit(node)) return false;
        GameMap map = GameData.get().map;
        GameMap.Node N = map.node(node);
        if (N == null || N.isSite() || N.land > 0 || N.haz != null || "radhaz".equals(N.t) || "decorative".equals(N.t)) return false;
        for (Player q : g.players) {
            for (String k : BernalStack.KEYS) {
                Stack t = q.stacks.get(k);
                if (BernalStack.isAnchored(t) && node.equals(t.node)) return false;
            }
        }
        for (String sid : map.adjacentSites(node)) {
            Site s = g.sites.get(sid);
            if (s == null || !s.factory || s.claim == null || s.claim != me) continue;
            if (!BernalStack.bernalsServing(g, me, sid).isEmpty()) continue;
            if (dome == null || Promotion.colonyKind(dome, map.node(sid)) != null) return true;
        }
        return false;
    }
}
