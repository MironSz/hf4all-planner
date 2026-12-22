package com.hf4all.game.bot.portfolio;

import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.Engines;
import com.hf4all.game.bot.Flight;
import com.hf4all.game.bot.GameOps;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.Routes;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.bot.goals.ColonistUse;
import com.hf4all.game.bot.goals.Sungrazer;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.Actions;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.CardStats;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Colonists;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Factory Network Project Builder — drives the 5+ Factories / 3+ Spectral Types / Outer Cluster Dirtsides objective!
 *
 * <p>Key far-ahead planning features:
 * <ul>
 *   <li>Pulls Factories #2+ toward our chosen {@link OuterClusterPlanner.Cluster} (Jupiter+ with 3+ Sites, avg Hydration >= 3)
 *       whenever the Rocket can reach the cluster, while ensuring at least 3 distinct Spectral Types!</li>
 *   <li>Automatically boards a Prospector and/or Industrialist Colonist at the Bank onto the Factory Rocket so Prospecting
 *       and Industrializing execute as FREE ACTIONS (saving full Operations!).</li>
 *   <li>Selects Industrialization support chains that preserve an Operational Rocket engine (no self-stranding!).</li>
 *   <li>Supports Raygun multi-site cluster prospecting from hubs, existing Claims priority, and multi-leg refuel stops.</li>
 * </ul>
 */
public final class FactoryBuilders {

    private FactoryBuilders() {}

    public static List<MpcProject> buildFactoryProjects(
            GameState g, int seat, Regime regime, ShadowPrices prices, SpaceCraftHelper craft,
            OuterClusterPlanner.Cluster outerCluster, String preferredSpec) {
        List<MpcProject> out = new ArrayList<>();
        if (regime.freeCubes <= 0 || regime.yearsLeft < 3) return out;
        Player p = g.players.get(seat);

        // Step 1: If Rocket is already on an unindustrialized Claim of ours AND can industrialize RIGHT NOW -> highest ROI!
        MpcProject indNow = checkImmediateIndustrialize(g, seat, regime, prices);
        if (indNow != null) {
            out.add(indNow);
            return out;
        }

        // Step 2: Check if Rocket is standing at a Site/Hub where it can Prospect RIGHT NOW!
        MpcProject prosNow = checkImmediateProspect(g, seat, regime, prices, outerCluster);
        if (prosNow != null) {
            out.add(prosNow);
        }

        // Step 3: ZERO-AQUA IN-SPACE FACTORY CHAINING!
        // If Rocket is currently carrying a 2nd Bernal card, let it deliver & anchor the 2nd Bernal FIRST (don't overload it with a Factory Kit!)
        Stack curRocket = p.stacks.rocket;
        if (curRocket != null && BernalStack.indexOfCard(curRocket.cards) >= 0) {
            return out;
        }
        // If ANY own Factory can ET-produce Factory Kit parts (or a non-solar thrifty thruster!) from Hand for 0 Aquas -> DO IT FIRST!
        MpcProject etKit = tryEtProduceKitAtAnyFactory(g, seat, curRocket, prices);
        if (etKit != null) out.add(etKit);

        // Step 3a: If Rocket is sitting ON an own Factory and lacks a Robonaut or Refinery, check if the PUBLIC TOP CARD of
        // robonaut/refinery has a Black-Side matching this Factory's spectral type! Researching (0-1 Aq) + ET-producing next turn (0 Aq)
        // saves a 14-turn Earth round-trip and 18 Aquas!
        MpcProject localEtResearch = tryResearchForLocalFactoryEt(g, seat, curRocket, prices);
        if (localEtResearch != null) out.add(localEtResearch);

        // Step 3b: Find best Factory Kit across Rocket + Bank + Hand (and colocated Bernal/Outpost!)
        SpaceCraftHelper.FactoryKit kit = craft.findFactoryKit(g, seat);
        if (kit == null) {
            // Acquire missing robonaut, refinery, or support using 1-step public-top-card lookahead!
            KitResearchPlan krp = planMissingKitDeck(g, seat, p, regime, craft);
            if (krp != null && krp.deck() != null) {
                double val = (regime.factoryCount == 0 ? 12.0 : 10.5) * (regime.homeComesFirst(prices.cfg()) ? 0.35 : 1.0);
                out.add(CoreBuilders.researchDeckProject(
                        "factory:acquire:" + krp.deck(), MpcProject.Kind.FACTORY, MpcProject.PriorityClass.PRIMARY,
                        "Research " + krp.deck() + " for Factory Kit", krp.deck(), val, 4, krp.keepCards(), prices));
            }
            // In PARALLEL with researching, bring an idle empty Rocket home from deep space ONLY IF it's NOT actively ET-chaining at an own Factory!
            if (curRocket != null && !StateOps.atBank(p, curRocket.node) && etKit == null && localEtResearch == null) {
                MpcProject ret = buildReturnToBank(g, seat, prices, craft, "factory:return-empty",
                        "Return empty Rocket to Bank in parallel with Research", 7.5, Set.of());
                if (ret != null) out.add(ret);
            }
            return out;
        }

        // Do not boost a Factory Kit to LEO before Home Bernal anchors (2B3a would leave it in LEO without Bank!)
        if (!kit.completeInSpace() && regime.homeComesFirst(prices.cfg())) {
            return out;
        }

        Set<String> kitCards = new HashSet<>(kit.handCardIds());
        kitCards.add(kit.roboId());
        kitCards.add(kit.refId());

        // Step 4: If kit needs boosting from Hand -> boost & load onto Rocket (OR ET-produce at current Factory for 0 Aquas!)
        if (!kit.completeInSpace()) {
            // If Rocket is at an own Factory and we ALREADY emitted an in-space ET-produce/research project -> stay and ET-produce instead of flying home!
            if (etKit != null || localEtResearch != null) {
                return out;
            }
            if (p.aquas >= kit.boostCost() + 2) {
                boolean rocketAtBank = p.stacks.rocket == null || StateOps.atBank(p, p.stacks.rocket.node);
                if (!rocketAtBank) {
                    // Bring Rocket home to pick up the kit!
                    MpcProject bringHome = buildReturnToBank(g, seat, prices, craft, "factory:return-for-kit",
                            "Return Rocket to Bank to pick up Factory Kit", 10.0, kitCards);
                    if (bringHome != null) out.add(bringHome);
                    return out;
                }
                double val = 10.0 + prices.specValue(preferredSpec) * 0.5;
                out.add(new MpcProject(
                        "factory:boost-kit", MpcProject.Kind.FACTORY, MpcProject.PriorityClass.PRIMARY,
                        "Boost Factory Kit (" + kit.roboId() + "+" + kit.refId() + ", " + kit.boostCost() + " Aq)", regime.bankNode,
                        Set.of("rocket"), kitCards, kit.stackUids(), kit.boostCost() + 4, 1,
                        val, 5.0, 0.0, 3, 2, true,
                        ops -> {
                            Player mp = ops.state().players.get(ops.me());
                            List<Integer> idxs = SpaceCraftHelper.matchHandIndices(mp, kit.handCardIds());
                            if (idxs.size() != kit.handCardIds().size()) return false;
                            List<Map<String, Object>> items = new ArrayList<>();
                            for (int hi : idxs) items.add(Map.of("handIdx", hi));
                            boolean toHome = BernalStack.hasHome(mp);
                            if (!ops.exec(Cmd.of("ops.boost", items, null, toHome).labeled("boost Factory Kit"))) return false;
                            CoreBuilders.transferCardsFromBankToRocket(ops, kit.handCardIds());
                            assembleFactoryRocketAtBank(ops, kit);
                            boardHelpfulColonistsAtBank(ops, regime.factoryCount >= 1
                                    ? Set.of("prospector", "industrialist", "miner", "engineer")
                                    : Set.of("prospector", "industrialist"));
                            return true;
                        },
                        s -> "kit-in-space:" + kit.roboId()));
                return out;
            } else {
                // Before spending 8 turns fundraising 22-26 Aq for a heavy Kit, check if 1 turn of researching a visible light robonaut/refinery cuts boostCost by >= 6 Aq!
                if (kit.boostCost() >= 14 && Operations.canBid(g, seat)) {
                    String cheaperDeck = null;
                    int bestBoost = kit.boostCost() - 6;
                    for (String d : List.of("robonaut", "refinery")) {
                        if (!deckTopNonEmpty(g, d) || Operations.bidBlock(g, seat, d) != null) continue;
                        Operations.ResearchOffer offer = Operations.researchOffer(g, d);
                        if (offer == null || offer.cards.isEmpty()) continue;
                        GameState sim = Sim.copy(g);
                        sim.players.get(seat).hand.addAll(offer.cards);
                        SpaceCraftHelper.FactoryKit k2 = craft.findFactoryKit(sim, seat);
                        if (k2 != null && k2.boostCost() <= bestBoost) {
                            bestBoost = k2.boostCost();
                            cheaperDeck = d;
                        }
                    }
                    if (cheaperDeck != null) {
                        out.add(CoreBuilders.researchDeckProject("factory:lighter:" + cheaperDeck, MpcProject.Kind.FACTORY,
                                MpcProject.PriorityClass.PRIMARY,
                                "Research lighter " + cheaperDeck + " (cuts kit boost " + kit.boostCost() + " -> " + bestBoost + " Aq!)",
                                cheaperDeck, 14.0, 2, Set.of(), prices));
                        return out;
                    }
                }
                out.add(CoreBuilders.fundraiseFor("factory:money-kit", MpcProject.Kind.FACTORY,
                        "Raise Aquas for Factory Kit boost (" + kit.boostCost() + " Aq)",
                        kit.boostCost() + 4, 11.0, Math.max(2, (kit.boostCost() + 4 - p.aquas) / 2 + 2), Set.of(), kitCards));
                // Also return Rocket to Bank in PARALLEL while fundraising!
                if (p.stacks.rocket != null && !StateOps.atBank(p, p.stacks.rocket.node)) {
                    MpcProject ret = buildReturnToBank(g, seat, prices, craft, "factory:return-while-fundraising",
                            "Return Rocket to Bank while fundraising for Kit", 9.0, kitCards);
                    if (ret != null) out.add(ret);
                }
                return out;
            }
        }

        // Step 5: Kit is in space! If Rocket is null or at Bank without kit -> assemble FREE!
        Stack rocket = p.stacks.rocket;
        if (rocket == null || (StateOps.atBank(p, rocket.node) && !stackHasKit(rocket, kit))) {
            out.add(new MpcProject(
                    "factory:assemble", MpcProject.Kind.FACTORY, MpcProject.PriorityClass.PRIMARY,
                    "Assemble Factory Rocket with Kit & Colonists at Bank", regime.bankNode,
                    Set.of("rocket"), kitCards, kit.stackUids(), 4, 1,
                    11.0, 5.0, 0.0, 1, 0, false,
                    ops -> {
                        assembleFactoryRocketAtBank(ops, kit);
                        return ops.state().players.get(ops.me()).stacks.rocket != null;
                    },
                    s -> "assembled:" + (s.players.get(seat).stacks.rocket != null ? s.players.get(seat).stacks.rocket.cards.size() : 0)));
            return out;
        }
        // Step 5b (DOUBLE-KIT LOADOUT): Before departing Bank for Expansion/Outer Cluster, if Rocket only holds 1 Kit
        // and Hand has a cheap (<= 6 Aq) spare Robonaut/Refinery (keeping dry <= 15), pack it too so 1 trip builds 2 Factories!
        if (StateOps.atBank(p, rocket.node) && regime.factoryCount >= 1 && p.aquas >= 8) {
            int curDry = rocket.fuel != null ? rocket.fuel.dry : StateOps.cargoMass(p, "rocket");
            if (curDry <= 14) {
                CardDb db = GameData.get().cards;
                long rRobos = rocket.cards.stream().filter(c -> c.crew == null && "robonaut".equals(db.deckOf(c.id))).count();
                long rRefs = rocket.cards.stream().filter(c -> c.crew == null && "refinery".equals(db.deckOf(c.id))).count();
                if (rRobos < 2 || rRefs < 2) {
                    boolean toHome = BernalStack.hasHome(p);
                    int factor = (toHome ? BernalStack.HOME_BOOST_FACTOR : 1) * Operations.boostFactor(g, p);
                    List<Integer> extraIdxs = new ArrayList<>();
                    List<String> extraIds = new ArrayList<>();
                    int extraCost = 0, extraMass = 0;
                    for (int hi = 0; hi < p.hand.size(); hi++) {
                        String cid = p.hand.get(hi);
                        String d = db.deckOf(cid);
                        boolean wantR = rRobos < 2 && "robonaut".equals(d);
                        boolean wantF = rRefs < 2 && "refinery".equals(d);
                        if (!wantR && !wantF) continue;
                        CardStats st = Cards.sideStats(cid, "w");
                        if (st == null || Boolean.TRUE.equals(st.solar)) continue;
                        int m = st.mass != null ? st.mass : 1;
                        if (m > 3 || curDry + extraMass + m > 16) continue;
                        // Check if operational with Rocket's existing cards in Jupiter zone!
                        List<CardInst> test = new ArrayList<>(rocket.cards);
                        test.add(CardInst.patent(cid, "w", 99400 + hi));
                        Cards.Analysis tan = Cards.analyze(test, "jupiter", StateOps.hasPowersat(g, p), false);
                        boolean ok = wantR ? Cards.operational(tan, test.size() - 1) : tan.supported[test.size() - 1];
                        if (!ok) continue;
                        int cCost = m * factor;
                        if (extraCost + cCost <= 6 && p.aquas - (extraCost + cCost) >= 5) {
                            extraIdxs.add(hi);
                            extraIds.add(cid);
                            extraCost += cCost;
                            extraMass += m;
                            if (wantR) rRobos++; else rRefs++;
                        }
                    }
                    if (!extraIds.isEmpty()) {
                        int cCost = extraCost;
                        out.add(new MpcProject(
                                "factory:double-kit:" + extraIds.get(0), MpcProject.Kind.FACTORY, MpcProject.PriorityClass.PRIMARY,
                                "Pack 2nd Factory Kit part (" + String.join("+", extraIds) + ", " + cCost + " Aq)", regime.bankNode,
                                Set.of("rocket"), new HashSet<>(extraIds), Set.of(), cCost, 0,
                                14.0, 6.0, 0.0, 1, 1, true,
                                ops -> {
                                    Player mp = ops.state().players.get(ops.me());
                                    List<Integer> idxs = SpaceCraftHelper.matchHandIndices(mp, extraIds);
                                    if (idxs.size() != extraIds.size()) return false;
                                    List<Map<String, Object>> items = new ArrayList<>();
                                    for (int hi : idxs) items.add(Map.of("handIdx", hi));
                                    if (!ops.exec(Cmd.of("ops.boost", items, null, BernalStack.hasHome(mp)).labeled("boost 2nd Kit part"))) return false;
                                    return CoreBuilders.transferCardsFromBankToRocket(ops, extraIds);
                                },
                                s -> "double-kit:" + extraIds.get(0)));
                    }
                }
            }
        }

        // If Rocket is away from Bank and doesn't carry the kit -> return home to fetch it!
        if (!stackHasKit(rocket, kit)) {
            MpcProject bringHome = buildReturnToBank(g, seat, prices, craft, "factory:return-for-kit",
                    "Return Rocket to Bank to collect Factory Kit", 10.0, kitCards);
            if (bringHome != null) out.add(bringHome);
            return out;
        }

        // Step 6: Kit is aboard Rocket! Rank top reachable target Sites (existing Claims + Outer Cluster + diverse new types!)
        // Keep full-map routesOf FAST (only tanks we can pay right now!); check full-tank Outer Cluster separately via fast single-target routesTo!
        boolean canCheckOuterFuel = StateOps.atBank(p, rocket.node) && outerCluster != null
                && regime.factoryCount >= 1 && outerCluster.ownFactoriesHere() < 3
                && CoreBuilders.bestNonSolarRocketFuel(g, seat) <= 3.0;
        int maxStripTanks = Math.max(0, FuelTrack.MAX_MASS - (rocket.fuel == null ? 1 : rocket.fuel.dry));
        int atBankExtraTanks = StateOps.atBank(p, rocket.node)
                ? Math.min(prices.cfg().maxFuelTanksAtBank, Math.min(p.aquas, maxStripTanks))
                : 0;
        Routes routes = craft.routesOf(g, seat, "rocket", atBankExtraTanks);
        if (routes == null) {
            // CRITICAL: If Rocket is AT BANK with ZERO operational engines (e.g. Crew stranded in out1 or still in Bank!),
            // attach Crew/thruster from Bank or boost/research a thruster so Rocket NEVER stalls with P=none for 46 years!
            if (StateOps.atBank(p, rocket.node)) {
                MpcProject engFix = buildBankEngineRecovery(g, seat, p, rocket, prices, craft);
                if (engFix != null) out.add(engFix);
                return out;
            }
            // Try refueling right here if at own Factory or ISRU site!
            if (craft.canRefuelHere(g, seat, "rocket")) {
                out.add(buildLocalRefuelProject(g, seat, "factory:refuel", MpcProject.Kind.FACTORY, "Refuel Factory Rocket", 10.0, kitCards, kit.stackUids()));
            }
            return out;
        }

        GameMap map = GameData.get().map;
        Set<String> clusterSites = outerCluster != null ? new HashSet<>(outerCluster.targetSites()) : Set.of();
        boolean pushOuter = outerCluster != null && regime.factoryCount >= 1;
        int curSteps = rocket.fuel == null ? 0 : FuelTrack.fuelSteps(rocket.fuel);
        int dry = rocket.fuel == null ? Math.max(1, StateOps.cargoMass(p, "rocket")) : rocket.fuel.dry;

        record Target(String flyNode, String siteId, RoutePlan route, double score, double vp, double risk, int needTanks, boolean isClaim) {}
        List<Target> candidates = new ArrayList<>();
        Map<Integer, SpaceCraftHelper.ShipQuery> postLoadCache = new HashMap<>();

        for (String nid : routes.reachable()) {
            if (nid.equals(rocket.node)) continue; // Step 1 (industrialize) and Step 2 (prospect) already handle our current node!
            GameMap.Node n = map.node(nid);
            if (n == null) continue;
            // Check direct landing Site
            if (n.isSite() && !Operations.isLuna(nid)) {
                Site st = g.sites.get(nid);
                if (st != null && (st.busted || st.factory)) continue;
                boolean ownClaim = st != null && st.claim != null && st.claim == seat;
                if (st != null && st.claim != null && !ownClaim) continue;
                if (!ownClaim && n.water < kit.isru()) continue;

                RoutePlan rp = craft.bestRoute(routes, nid, rocket, curSteps, prices, null, prices.cfg().maxBeltLossP);
                if (rp == null || rp.legNow() == null) continue;
                int reserveSteps = SpaceCraftHelper.minLiftoffFuelSteps(g, seat, rocket, nid);
                if (reserveSteps >= 900) continue; // no engine has net thrust > site.size!
                int needStepsTotal = rp.fuelSpent + reserveSteps;
                int needTanks = StateOps.atBank(p, rocket.node) ? ShadowPrices.tanksForSteps(dry, curSteps, Math.max(0, needStepsTotal - curSteps)) : 0;
                int finaoAquas = rp.hazards * Actions.finaoCost(g, p);
                if (needTanks + finaoAquas > p.aquas) continue;
                if (rp.hazards > 0 && Actions.finaoPurse(g, p, false) - needTanks < finaoAquas) continue;
                // Verify the Factory Kit can ACTUALLY prospect (with cooling!) AND industrialize in this site's solar zone!
                if (!kitOperationalInZone(g, p, rocket, n.z, !ownClaim, n.water)) continue;
                int stepsAfterLoad = curSteps;
                if (needTanks > 0) {
                    var f = FuelTrack.create(dry);
                    if (rocket.fuel != null) f.wet = rocket.fuel.wet;
                    int curWet = FuelTrack.stepToPos(f.wet).mass();
                    if (curWet + needTanks > FuelTrack.MAX_MASS) continue; // exceeds Fuel Strip capacity!
                    FuelTrack.addFuel(f, needTanks, "water");
                    stepsAfterLoad = FuelTrack.fuelSteps(f);
                }
                // Verify the landing engine (LAST leg!) has sufficient thrust margin (cached by needTanks!)
                SpaceCraftHelper.ShipQuery postLoadSq = postLoadCache.computeIfAbsent(needTanks, t -> craft.inspectStack(g, seat, "rocket", t));
                if (postLoadSq == null) continue;
                int landingEng = rp.legs.get(rp.legs.size() - 1).engine();
                int reqNet = n.size >= 8 ? n.size + 2 : n.size + 1;
                if (n.size > 0) {
                    boolean canLand;
                    if (rp.turns == 1 && landingEng >= 0 && landingEng < postLoadSq.handles().size()) {
                        canLand = postLoadSq.handles().get(landingEng).net() >= reqNet;
                    } else {
                        canLand = false;
                        for (Engines.Handle h : postLoadSq.handles()) {
                            if (h.net() >= reqNet) { canLand = true; break; }
                        }
                    }
                    if (!canLand) continue;
                }
                if (!SpaceCraftHelper.canLiftOffAfter(g, seat, rocket, nid, Math.max(0, stepsAfterLoad - rp.fuelSpent))) continue;

                double pHit = ownClaim ? 1.0 : prospectProb(n.size, kit.buggy(), Colonists.sizeRollMod(g, p, nid, nid));
                double siteVal = prices.siteFactoryValue(nid, ownClaim);
                // STRONG FAR-AHEAD PULL: prioritize Outer Cluster (3+ high-hyd sites!), UNMET Bernal Promotion Domes (LABS!),
                // SELF-REPLICATING ET-LOOP (n.spec matches our Kit's Black-Side spec -> 0-Aq instant re-ET on next turn!), & distinct Spectral Types!
                boolean finishingOuter3 = outerCluster != null && outerCluster.ownFactoriesHere() >= 1 && outerCluster.ownFactoriesHere() < 3;
                boolean fastOuterEng = CoreBuilders.bestNonSolarRocketFuel(g, seat) <= 3.0;
                if (pushOuter && clusterSites.contains(nid)) siteVal += (finishingOuter3 ? 88.0 : fastOuterEng ? 65.0 : 48.0) + n.water * 3.0;
                else if (pushOuter && OuterClusterPlanner.OUTER_ZONES.contains(n.z)) siteVal += 2.0;
                if (regime.factorySpecs.size() < 3 && !regime.factorySpecs.contains(n.spec)) siteVal += 10.0;
                boolean unmetDome = matchesUnmetBernalDome(g, seat, nid);
                if (unmetDome) siteVal += 28.0;
                else if (matchesAnyUnpromotedBernalDome(g, seat, nid)) siteVal += 10.0;
                // Avoid slow 12-year Mercury/Venus deep-well round-trips unless they unlock an unmet Bernal Dome!
                if (!unmetDome && ("mercury".equals(n.z) || "venus".equals(n.z))) siteVal -= 5.0;
                // SELF-REPLICATING ET-LOOP BONUS: when we industrialize n, robo & ref return to Hand; if their Black-Side matches n.spec,
                // we immediately ET-produce them right back onto Rocket for 0 Aquas next turn and chain 3-5 Factories in deep space!
                if (n.spec != null) {
                    CardStats rbs = GameData.get().cards.def(kit.roboId()) != null && GameData.get().cards.def(kit.roboId()).b != null
                            ? Cards.sideStats(kit.roboId(), "b") : null;
                    CardStats fbs = GameData.get().cards.def(kit.refId()) != null && GameData.get().cards.def(kit.refId()).b != null
                            ? Cards.sideStats(kit.refId(), "b") : null;
                    boolean roboMatch = rbs != null && n.spec.equals(rbs.spec);
                    boolean refMatch = fbs != null && n.spec.equals(fbs.spec);
                    if (roboMatch && refMatch) siteVal += 30.0;
                    else if (roboMatch || refMatch) siteVal += 12.0;
                }
                if (n.spec != null && n.spec.equals(preferredSpec)) siteVal += 2.0;

                double routeCost = prices.routeCost(rp, rocket, curSteps, prices.writeOffCost(rocket), null);
                // Real bust penalty: busting a Site on an 8-9/burn Crew engine wastes ~8-10 turns sipping ISRU water!
                boolean thriftyHere = CoreBuilders.bestNonSolarRocketFuel(g, seat) <= 3.0;
                double bustPen = ownClaim ? 0.0 : (1.0 - pHit) * (thriftyHere ? 5.0 : 12.0);
                double expectedVal = siteVal * pHit - routeCost - bustPen;
                double beltRisk = prices.routeBeltLossP(rp, rocket) * prices.writeOffCost(rocket);
                candidates.add(new Target(nid, nid, rp, expectedVal, siteVal * pHit, beltRisk, needTanks, ownClaim));
            }
            // Check Raygun cluster hubs if kit has a Raygun that is ACTUALLY operational in that solar zone!
            if (kit.raygun() && !nid.equals(rocket.node) && map.raygunHubs().containsKey(nid)
                    && isRaygunOperationalInZone(g, p, rocket, n.z)) {
                List<String> hubSites = map.raygunHubs().get(nid);
                double pAnyFail = 1.0;
                double bestSiteVal = 0.0;
                String bestTargetSite = null;
                for (String sid : hubSites) {
                    GameMap.Node sn = map.node(sid);
                    if (sn == null || Operations.isLuna(sid) || sn.water < kit.isru()) continue;
                    Site st = g.sites.get(sid);
                    if (st != null && (st.busted || st.claim != null)) continue;
                    double pHit = prospectProb(sn.size, false, 0);
                    pAnyFail *= (1.0 - pHit);
                    double sv = prices.siteFactoryValue(sid, false)
                            + (pushOuter && clusterSites.contains(sid) ? 14.0 + sn.water * 1.5 : 0.0)
                            + (regime.factorySpecs.size() < 3 && !regime.factorySpecs.contains(sn.spec) ? 8.5 : 0.0);
                    if (sv > bestSiteVal) { bestSiteVal = sv; bestTargetSite = sid; }
                }
                double pAny = 1.0 - pAnyFail;
                if (bestTargetSite != null && pAny >= 0.45) {
                    RoutePlan rp = craft.bestRoute(routes, nid, rocket, curSteps, prices, null, prices.cfg().maxBeltLossP);
                    if (rp != null && rp.legNow() != null) {
                        // CRITICAL: Reserve fuel beyond arriving at the Raygun Hub (+6 steps!) so Rocket NEVER strands at an empty Lagrange hub!
                        int hubReserve = 6;
                        int needTanks = StateOps.atBank(p, rocket.node)
                                ? ShadowPrices.tanksForSteps(dry, curSteps, Math.max(0, rp.fuelSpent + hubReserve - curSteps))
                                : 0;
                        int finaoAquas = rp.hazards * Actions.finaoCost(g, p);
                        int stepsAfterHub = curSteps - rp.fuelSpent;
                        if (StateOps.atBank(p, rocket.node)) {
                            var f = FuelTrack.create(dry);
                            if (rocket.fuel != null) f.wet = rocket.fuel.wet;
                            if (FuelTrack.stepToPos(f.wet).mass() + needTanks <= FuelTrack.MAX_MASS) {
                                if (needTanks > 0) FuelTrack.addFuel(f, needTanks, "water");
                                stepsAfterHub = FuelTrack.fuelSteps(f) - rp.fuelSpent;
                            } else {
                                stepsAfterHub = -1;
                            }
                        }
                        if (stepsAfterHub >= hubReserve && needTanks + finaoAquas <= p.aquas
                                && (rp.hazards == 0 || Actions.finaoPurse(g, p, false) - needTanks >= finaoAquas)) {
                            double routeCost = prices.routeCost(rp, rocket, curSteps, prices.writeOffCost(rocket), null);
                            double expectedVal = bestSiteVal * pAny - routeCost - 1.5;
                            double beltRisk = prices.routeBeltLossP(rp, rocket) * prices.writeOffCost(rocket);
                            candidates.add(new Target(nid, bestTargetSite, rp, expectedVal, bestSiteVal * pAny, beltRisk, needTanks, false));
                        }
                    }
                }
            }
        }

        candidates.sort(Comparator.comparingDouble(Target::score).reversed());
        int limit = Math.min(8, candidates.size());
        for (int i = 0; i < limit; i++) {
            Target t = candidates.get(i);
            if (t.score <= 0.0 && i > 0) break;
            RoutePlan.Leg leg = t.route.legNow();
            Integer engUid = craft.engineUidForLeg(g, seat, "rocket", leg, t.needTanks);
            if (engUid == null) continue;
            int needAquas = t.needTanks + t.route.hazards * Actions.finaoCost(g, p);
            boolean hasFreePros = ColonistUse.freeProspector(g, seat, rocket.node) || hasColonistProfession(rocket, "prospector");
            boolean hasFreeInd = ColonistUse.freeIndustrialist(g, seat, rocket.node) || hasColonistProfession(rocket, "industrialist");
            int opsNeeded = (t.isClaim ? 0 : (hasFreePros ? 0 : 1)) + (hasFreeInd ? 0 : 1);

            out.add(new MpcProject(
                    "factory:" + t.siteId, MpcProject.Kind.FACTORY, MpcProject.PriorityClass.PRIMARY,
                    "Fly Factory Kit to " + map.name(t.flyNode) + " -> " + map.name(t.siteId) + (clusterSites.contains(t.siteId) ? " [OUTER CLUSTER]" : ""),
                    t.flyNode,
                    Set.of("rocket"), kitCards, kit.stackUids(), needAquas, 1,
                    t.vp, 3.0, t.risk, t.route.turns + Math.max(1, opsNeeded), opsNeeded, false,
                    ops -> {
                        Player mp = ops.state().players.get(ops.me());
                        Stack mr = mp.stacks.rocket;
                        // CRITICAL: Do NOT board Colonists here after routesOf computed needTanks & leg (changing dryMass invalidates the route!).
                        // Colonists are already boarded at start-of-turn in TurnComposer before route planning!
                        if (mr != null && StateOps.atBank(mp, mr.node) && t.needTanks > 0) {
                            CoreBuilders.loadBankFuel(ops, "rocket", t.needTanks);
                        }
                        Flight.Outcome res = Flight.fly(ops, null, "rocket", leg, engUid);
                        if (res == Flight.Outcome.FLOWN) {
                            // If we landed/arrived on our target, immediately try free Prospect / free Industrialize or op!
                            tryOnSiteProspectAndIndustrialize(ops, t.siteId);
                        }
                        return res != Flight.Outcome.NOT_STARTED;
                    },
                    s -> {
                        Site st = s.sites.get(t.siteId);
                        if (st != null && st.factory && st.claim != null && st.claim == seat) return "built";
                        return CoreBuilders.stackLoc(s, seat, "rocket") + ":" + (st != null && st.claim != null && st.claim == seat ? "claimed" : "open");
                    }));
        }

        // FAST single-target full-tank check for top 2 Outer Cluster sites when at Bank with non-solar thrifty engine & low Aquas!
        boolean reachedOuter = false;
        for (Target t : candidates) if (clusterSites.contains(t.siteId)) { reachedOuter = true; break; }
        if (!reachedOuter && canCheckOuterFuel && p.aquas < prices.cfg().maxFuelTanksAtBank) {
            int fullTanks = Math.min(prices.cfg().maxFuelTanksAtBank, maxStripTanks);
            int checked = 0;
            for (String osid : outerCluster.targetSites()) {
                if (checked >= 2) break;
                Site ost = g.sites.get(osid);
                if (ost != null && (ost.busted || ost.factory || (ost.claim != null && ost.claim != seat))) continue;
                GameMap.Node on = map.node(osid);
                if (on == null || !kitOperationalInZone(g, p, rocket, on.z, ost == null || ost.claim == null, on.water)) continue;
                checked++;
                Routes ort = craft.routesTo(g, seat, "rocket", osid, fullTanks);
                RoutePlan orp = craft.bestRoute(ort, osid, rocket, curSteps, prices, null, prices.cfg().maxBeltLossP);
                if (orp == null || orp.legNow() == null) continue;
                int resS = SpaceCraftHelper.minLiftoffFuelSteps(g, seat, rocket, osid);
                if (resS >= 900) continue;
                int nt = ShadowPrices.tanksForSteps(dry, curSteps, Math.max(0, orp.fuelSpent + resS - curSteps));
                int fa = orp.hazards * Actions.finaoCost(g, p);
                if (nt <= fullTanks && nt + fa > p.aquas && nt + fa <= p.aquas + 10) {
                    int gap = nt + fa - p.aquas;
                    out.add(CoreBuilders.fundraiseFor("factory:fuel-outer:" + osid, MpcProject.Kind.FACTORY,
                            "Raise " + (nt + fa) + " Aq fuel for Outer Cluster " + on.name + " (have " + p.aquas + ")",
                            nt + fa, 32.0, Math.max(2, gap / 2 + 2), Set.of("rocket"), kitCards));
                    break;
                }
            }
        }
        // Refuel at own Factory to reach Outer Cluster (with a <= 3.0/burn non-solar thruster, 1-2 free 7-14 FT refuels at Mars/Ceres bridge straight to Saturn/Jupiter!)
        boolean atOwnFac = g.sites.get(rocket.node) != null && g.sites.get(rocket.node).factory
                && g.sites.get(rocket.node).claim != null && g.sites.get(rocket.node).claim == seat;
        int curWetMass = rocket.fuel == null ? dry : FuelTrack.stepToPos(rocket.fuel.wet).mass();
        boolean hasOuterEngine = CoreBuilders.bestNonSolarRocketFuel(g, seat) <= 3.0;
        boolean needOuterRefuel = atOwnFac && pushOuter && !reachedOuter && outerCluster != null
                && outerCluster.ownFactoriesHere() < 3 && curSteps < 16 && curWetMass <= FuelTrack.MAX_MASS - 4;
        if ((out.isEmpty() || (atOwnFac && curSteps < 6 && !reachedOuter) || needOuterRefuel) && craft.canRefuelHere(g, seat, "rocket")) {
            double refVal = out.isEmpty() ? 9.0 : (needOuterRefuel && hasOuterEngine ? 36.0 : (needOuterRefuel ? 8.5 : 5.0));
            out.add(buildLocalRefuelProject(g, seat, "factory:refuel-for-range", MpcProject.Kind.FACTORY,
                    "Refuel Factory Rocket to reach Outer Cluster / Sites", refVal, kitCards, kit.stackUids()));
        }
        // Multi-leg Outer-Cluster staging: ONLY stage to an own Factory STRICTLY FURTHER OUT toward the Outer Cluster (zero ping-pong!)
        if (pushOuter && !reachedOuter && outerCluster != null && outerCluster.ownFactoriesHere() < 3) {
            MpcProject stage = buildOuterStagingProject(g, seat, rocket, routes, curSteps, dry, kitCards, kit, outerCluster, prices, craft);
            if (stage != null) out.add(stage);
        }
        // Fallback so Rocket carrying a Kit NEVER stalls with P=none (neither in deep space NOR at Bank!)
        if (out.isEmpty()) {
            if (!StateOps.atBank(p, rocket.node)) {
                // Only sip 1-FT/turn ISRU water if we actually lack fuel to return/leave (< 8 steps or at own Factory!)
                if (craft.canRefuelHere(g, seat, "rocket") && (atOwnFac || curSteps < 8)) {
                    out.add(buildLocalRefuelProject(g, seat, "factory:refuel-for-range", MpcProject.Kind.FACTORY,
                            "Refuel Factory Rocket to reach Sites", 9.0, kitCards, kit.stackUids()));
                } else {
                    MpcProject ret = buildReturnToBank(g, seat, prices, craft, "factory:return-replan",
                            "Return Factory Rocket to Bank to re-kit / refuel", 8.0, kitCards);
                    if (ret != null) out.add(ret);
                }
            } else {
                // Rocket is AT BANK with a Kit but no Site passed filters -> raise fuel Aquas if low, else research non-solar robonaut/refinery!
                if (p.aquas < 10) {
                    out.add(CoreBuilders.fundraiseFor("factory:fuel-at-bank", MpcProject.Kind.FACTORY,
                            "Raise Aquas for Factory Rocket fuel at Bank", 10, 9.5, 2, Set.of("rocket"), kitCards));
                } else {
                    String deck = !kitOperationalInZone(g, p, rocket, "jupiter", true, 3) ? "robonaut" : "refinery";
                    out.add(CoreBuilders.researchDeckProject("factory:rekit:" + deck, MpcProject.Kind.FACTORY,
                            MpcProject.PriorityClass.PRIMARY, "Research non-solar " + deck + " to unblock Bank Rocket",
                            deck, 8.5, 3, Set.of(), prices));
                }
            }
        }

        return out;
    }

    /** Checks whether Rocket can Prospect (if {@code needProspect}, WITH full cooling per I6!) and Industrialize (matching Operations.industrializeOptions!) in {@code zone}. */
    private static boolean kitOperationalInZone(GameState g, Player p, Stack rocket, String zone, boolean needProspect, int siteWater) {
        if (rocket == null || zone == null) return false;
        boolean push = StateOps.hasPowersat(g, p);
        // Use exact engine Cards.analyze(cards, zone, push, false) matching Operations.prospectOptions & industrializeOptions!
        Cards.Analysis an = Cards.analyze(rocket.cards, zone, push, false);
        boolean hasRobo = false, hasRef = false;
        for (int i = 0; i < rocket.cards.size(); i++) {
            CardStats st = an.st.get(i);
            if ("robonaut".equals(st.deck)) {
                boolean roboOp = needProspect ? Cards.operational(an, i) : an.supported[i];
                if (roboOp && (!needProspect || (st.isru != null && st.isru.r <= siteWater))) hasRobo = true;
            }
            if ("refinery".equals(st.deck) && an.supported[i]) hasRef = true;
        }
        return hasRobo && hasRef;
    }

    /** Checks whether a Rocket's Raygun Robonaut is actually Operational in solar zone {@code zone}. */
    private static boolean isRaygunOperationalInZone(GameState g, Player p, Stack rocket, String zone) {
        if (rocket == null || zone == null) return false;
        boolean push = StateOps.hasPowersat(g, p);
        Cards.Analysis an = Cards.analyze(rocket.cards, zone, push, true);
        for (int i = 0; i < rocket.cards.size(); i++) {
            if (!Cards.operational(an, i)) continue;
            var st = an.st.get(i);
            if ("robonaut".equals(st.deck) && st.isru != null && Cards.platforms(st.isru).contains("raygun")) {
                return true;
            }
        }
        return false;
    }

    private static int countOperationalKitOrThruster(List<CardInst> cards, String zone, boolean push) {
        if (cards == null || cards.isEmpty() || zone == null) return 0;
        Cards.Analysis an = Cards.analyze(cards, zone, push, true);
        int count = 0;
        for (int i = 0; i < cards.size(); i++) {
            String d = an.st.get(i).deck;
            if ("robonaut".equals(d) && Cards.operational(an, i)) count++;
            else if ("refinery".equals(d) && Cards.operational(an, i, true, 0)) count++;
            else if ("thruster".equals(d) && Cards.operational(an, i)) count++;
        }
        return count;
    }

    /**
     * ET-produces Black-Side Robonaut/Refinery/Support for 0 Aquas at an own Factory:
     * directly into Rocket if Rocket is there, or into a serving Dirtside Bernal (2A7e)!
     */
    private static MpcProject tryEtProduceKitAtAnyFactory(GameState g, int seat, Stack rocket, ShadowPrices prices) {
        GameState sc = Sim.asCurrent(g, seat);
        Player p = g.players.get(seat);
        CardDb db = GameData.get().cards;
        for (Operations.EtOpt opt : Operations.etOptions(sc)) {
            if (opt.owner != null) continue; // never ET-produce at rival Factory without permission (N6)
            boolean rocketHere = rocket != null && opt.node.equals(rocket.node);
            List<String> bernals = BernalStack.bernalsServing(g, seat, opt.node);
            String targetKey = rocketHere ? "rocket" : (!bernals.isEmpty() ? bernals.get(0) : null);
            if (targetKey == null) continue;
            Stack targetStack = p.stacks.get(targetKey);
            if (targetStack == null) continue;
            int curDry = targetStack.fuel != null ? targetStack.fuel.dry : StateOps.cargoMass(p, targetKey);
            long roboCount = targetStack.cards.stream().filter(c -> c.crew == null && "robonaut".equals(db.deckOf(c.id))).count();
            long refCount = targetStack.cards.stream().filter(c -> c.crew == null && "refinery".equals(db.deckOf(c.id))).count();
            // Allow DOUBLE-KIT ET-production (up to 2 Robonauts + 2 Refineries on Rocket when dry <= 15!) so Rocket chains 2-3 Factories in a row without returning to Earth!
            int maxKits = (rocketHere && curDry <= 14) ? 2 : 1;
            boolean wantRobo = roboCount < maxKits;
            boolean wantRef = refCount < maxKits;
            boolean hasPush = StateOps.hasPowersat(g, p);
            double bestNonSolarFuel = rocketHere ? CoreBuilders.bestNonSolarRocketFuel(g, seat) : 0.0;
            String curZone = GameData.get().map.zoneOf(opt.node);
            int opBefore = countOperationalKitOrThruster(targetStack.cards, curZone, hasPush);
            int opBeforeOuter = countOperationalKitOrThruster(targetStack.cards, "jupiter", hasPush);

            List<Integer> wanted = new ArrayList<>();
            boolean addedTh = false;
            for (var hc : opt.cards) {
                String d = db.deckOf(hc.cid);
                CardStats bs = Cards.sideStats(hc.cid, "b");
                int bm = bs != null && bs.mass != null ? bs.mass : 1;
                if (rocketHere && curDry + bm > 18) continue; // keep Rocket light & agile!
                boolean thriftyTh = false;
                if (rocketHere && !addedTh && "thruster".equals(d) && bestNonSolarFuel > 3.0) {
                    thriftyTh = bs != null && bs.thrust != null && bs.thrust.f <= 3.0 && bs.thrust.t >= 2
                            && (!Boolean.TRUE.equals(bs.solar) || hasPush);
                }
                boolean helpsSupport = false;
                if (("generator".equals(d) || "reactor".equals(d) || "radiator".equals(d)) && bs != null && !bs.ab("fountain")) {
                    // ONLY ET-produce a support card if it ACTUALLY makes an existing inoperational Robonaut/Refinery/Thruster Operational!
                    List<CardInst> test = new ArrayList<>(targetStack.cards);
                    test.add(CardInst.patent(hc.cid, "b", 99600));
                    if (countOperationalKitOrThruster(test, curZone, hasPush) > opBefore
                            || countOperationalKitOrThruster(test, "jupiter", hasPush) > opBeforeOuter) {
                        helpsSupport = true;
                    }
                }
                if ((wantRobo && "robonaut".equals(d)) || (wantRef && "refinery".equals(d)) || thriftyTh || helpsSupport) {
                    wanted.add(hc.i);
                    curDry += bm;
                    if ("robonaut".equals(d)) { roboCount++; wantRobo = roboCount < maxKits; }
                    if ("refinery".equals(d)) { refCount++; wantRef = refCount < maxKits; }
                    if (thriftyTh) addedTh = true;
                }
            }
            if (wanted.isEmpty()) continue;
            int firstIdx = wanted.get(0);
            String firstId = p.hand.get(firstIdx);
            List<Integer> extras = new ArrayList<>();
            for (int k = 1; k < wanted.size() && extras.size() < opt.engineers; k++) extras.add(wanted.get(k));
            String tk = targetKey;
            return new MpcProject(
                    "factory:et-kit:" + opt.node + ":" + firstId, MpcProject.Kind.FACTORY,
                    rocketHere ? MpcProject.PriorityClass.PRIMARY : MpcProject.PriorityClass.BACKGROUND,
                    "ET produce Factory Kit " + firstId + (extras.isEmpty() ? "" : " (+" + extras.size() + " Engineer!)")
                            + " at " + GameData.get().map.name(opt.node) + " -> " + tk,
                    opt.node,
                    Set.of(), Set.of(firstId), Set.of(), 0, 0,
                    (rocketHere ? 16.0 : 8.0) + extras.size() * 6.0, 6.0, 0.0, 1, 1, true,
                    ops -> ops.exec(Cmd.of("ops.etProduce", opt.node, firstIdx, tk, null, null, extras.isEmpty() ? null : extras)
                            .labeled("ET produce Factory Kit card (0 Aq!)")),
                    s -> "et-kit:" + s.players.get(seat).hand.size());
        }
        return null;
    }

    /**
     * When Rocket sits ON an own Factory and lacks a Robonaut or Refinery, checks if the public top card of
     * {@code robonaut} or {@code refinery} has a Black-Side matching this Factory's spectral type!
     * Researching it (0-1 Aq) -> ET-producing it next turn (0 Aq!) enables 4-5 turn Factory Chaining in deep space!
     */
    private static MpcProject tryResearchForLocalFactoryEt(GameState g, int seat, Stack rocket, ShadowPrices prices) {
        if (rocket == null || rocket.node == null) return null;
        Player p = g.players.get(seat);
        if (StateOps.atBank(p, rocket.node)) return null;
        Site st = g.sites.get(rocket.node);
        if (st == null || !st.factory || st.claim == null || st.claim != seat) return null;
        GameMap.Node fn = GameData.get().map.node(rocket.node);
        if (fn == null || fn.spec == null) return null;
        CardDb db = GameData.get().cards;
        boolean hasRobo = rocket.cards.stream().anyMatch(c -> c.crew == null && "robonaut".equals(db.deckOf(c.id)));
        boolean hasRef = rocket.cards.stream().anyMatch(c -> c.crew == null && "refinery".equals(db.deckOf(c.id)));
        List<String> wantDecks = new ArrayList<>();
        if (!hasRobo) wantDecks.add("robonaut");
        if (!hasRef) wantDecks.add("refinery");
        // ALSO check for a 0-Aqua BLACK-SIDE SUPER-THRUSTER (<= 3.0/burn, non-solar) matching this Factory's spectral type!
        if (CoreBuilders.bestNonSolarRocketFuel(g, seat) > 3.0) wantDecks.add("thruster");
        // If Rocket already has Robonaut + Refinery at our Factory (e.g. Saturn!), check if either is INOPERATIONAL -> research matching Black-Side support!
        if (hasRobo && hasRef && !kitOperationalInZone(g, p, rocket, fn.z, true, Math.max(1, fn.water))) {
            wantDecks.add("generator");
            wantDecks.add("reactor");
            wantDecks.add("radiator");
        }
        if (wantDecks.isEmpty()) return null;
        for (String deck : wantDecks) {
            List<String> dc = g.decks.get(deck);
            if (dc == null || dc.isEmpty()) continue;
            String topId = dc.get(0);
            var def = db.def(topId);
            if (def == null || def.b == null) continue;
            CardStats bs = Cards.sideStats(topId, "b");
            if (bs == null || !fn.spec.equals(bs.spec)) continue;
            if ("thruster".equals(deck)) {
                if (bs.thrust == null || bs.thrust.f > 3.0 || bs.thrust.t < 2 || Boolean.TRUE.equals(bs.solar)) continue;
            }
            return CoreBuilders.researchDeckProject("factory:et-res:" + deck + ":" + topId, MpcProject.Kind.FACTORY,
                    MpcProject.PriorityClass.PRIMARY,
                    "Research " + fn.spec + "-type " + deck + " (" + bs.name + ") for 0-Aq local ET-produce!",
                    deck, "thruster".equals(deck) ? 18.0 : 15.0, 2, Set.of(), prices);
        }
        return null;
    }

    /** True if {@code siteId} matches an unpromoted Bernal's Promotion Dome for which we do NOT yet own any matching Factory! */
    private static boolean matchesUnmetBernalDome(GameState g, int seat, String siteId) {
        Player p = g.players.get(seat);
        GameMap map = GameData.get().map;
        GameMap.Node sn = map.node(siteId);
        if (sn == null) return false;
        List<CardDb.Dome> domes = new ArrayList<>();
        CardDb db = GameData.get().cards;
        for (String bk : BernalStack.KEYS) {
            Stack bs = p.stacks.get(bk);
            if (bs == null) continue;
            int bi = BernalStack.indexOfCard(bs.cards);
            if (bi >= 0 && !"p".equals(bs.cards.get(bi).side)) {
                CardStats st = Cards.stats(bs.cards.get(bi));
                if (st != null && st.dome != null) domes.add(st.dome);
            }
        }
        for (String cid : p.hand) {
            if ("bernal".equals(db.deckOf(cid))) {
                CardStats st = Cards.sideStats(cid, "w");
                if (st != null && st.dome != null) domes.add(st.dome);
            }
        }
        for (CardDb.Dome dome : domes) {
            if (!OuterClusterPlanner.matchesDome(sn, dome)) continue;
            // Check if we already own a Factory matching this dome
            boolean alreadyHave = false;
            for (Map.Entry<String, Site> e : g.sites.entrySet()) {
                Site st = e.getValue();
                if (st != null && st.factory && st.claim != null && st.claim == seat
                        && OuterClusterPlanner.matchesDome(map.node(e.getKey()), dome)) {
                    alreadyHave = true;
                    break;
                }
            }
            if (!alreadyHave) return true;
        }
        return false;
    }

    private static boolean matchesAnyUnpromotedBernalDome(GameState g, int seat, String siteId) {
        Player p = g.players.get(seat);
        GameMap.Node sn = GameData.get().map.node(siteId);
        if (sn == null) return false;
        CardDb db = GameData.get().cards;
        for (String bk : BernalStack.KEYS) {
            Stack bs = p.stacks.get(bk);
            if (bs == null) continue;
            int bi = BernalStack.indexOfCard(bs.cards);
            if (bi >= 0 && !"p".equals(bs.cards.get(bi).side)) {
                CardStats st = Cards.stats(bs.cards.get(bi));
                if (st != null && OuterClusterPlanner.matchesDome(sn, st.dome)) return true;
            }
        }
        for (String cid : p.hand) {
            if ("bernal".equals(db.deckOf(cid))) {
                CardStats st = Cards.sideStats(cid, "w");
                if (st != null && OuterClusterPlanner.matchesDome(sn, st.dome)) return true;
            }
        }
        return false;
    }

    /** Multi-leg staging: fly Rocket with Kit to an own Factory STRICTLY FURTHER OUT (Mars -> Ceres -> Jupiter+) to refuel 7 FTs for free toward the Outer Cluster. */
    private static MpcProject buildOuterStagingProject(
            GameState g, int seat, Stack rocket, Routes routes, int curSteps, int dry,
            Set<String> kitCards, SpaceCraftHelper.FactoryKit kit, OuterClusterPlanner.Cluster cluster,
            ShadowPrices prices, SpaceCraftHelper craft) {
        Player p = g.players.get(seat);
        GameMap map = GameData.get().map;
        String curZone = rocket.node != null ? map.zoneOf(rocket.node) : "earth";
        int curRank = zoneOutwardRank(curZone);
        String bestFac = null;
        RoutePlan bestRp = null;
        int bestRank = -1;
        for (Map.Entry<String, Site> e : g.sites.entrySet()) {
            Site st = e.getValue();
            if (st == null || !st.factory || st.claim == null || st.claim != seat) continue;
            String fid = e.getKey();
            if (fid.equals(rocket.node)) continue;
            GameMap.Node fn = map.node(fid);
            if (fn == null) continue;
            int zoneRank = zoneOutwardRank(fn.z);
            // CRITICAL: ONLY stage STRICTLY FURTHER OUT than our current zone! (Eliminates Ceres<->Ceres and Mars->orbit->Mars ping-pong!)
            if (zoneRank < 2 || zoneRank <= curRank) continue;
            RoutePlan rp = craft.bestRoute(routes, fid, rocket, curSteps, prices, null, prices.cfg().maxBeltLossP);
            if (rp == null || rp.legNow() == null) continue;
            int needTanks = StateOps.atBank(p, rocket.node) ? ShadowPrices.tanksForSteps(dry, curSteps, Math.max(0, rp.fuelSpent - curSteps)) : 0;
            int finao = rp.hazards * Actions.finaoCost(g, p);
            if (needTanks + finao > p.aquas) continue;
            if (zoneRank > bestRank || (zoneRank == bestRank && bestRp != null && rp.turns < bestRp.turns)) {
                bestRank = zoneRank;
                bestFac = fid;
                bestRp = rp;
            }
        }
        if (bestFac == null || bestRp == null) return null;
        String stageNode = bestFac;
        RoutePlan rp = bestRp;
        RoutePlan.Leg leg = rp.legNow();
        int needTanks = StateOps.atBank(p, rocket.node) ? ShadowPrices.tanksForSteps(dry, curSteps, Math.max(0, rp.fuelSpent - curSteps)) : 0;
        Integer engUid = craft.engineUidForLeg(g, seat, "rocket", leg, needTanks);
        if (engUid == null) return null;
        boolean hasOuterEngine = CoreBuilders.bestNonSolarRocketFuel(g, seat) <= 3.0;
        return new MpcProject(
                "factory:stage:" + stageNode, MpcProject.Kind.FACTORY, MpcProject.PriorityClass.PRIMARY,
                "Stage Factory Kit via " + map.name(stageNode) + " -> Outer Cluster " + map.name(cluster.anchorage()), stageNode,
                Set.of("rocket"), kitCards, kit.stackUids(), needTanks + rp.hazards * Actions.finaoCost(g, p), 1,
                hasOuterEngine ? 36.0 : 9.5, 4.0, prices.routeBeltLossP(rp, rocket) * prices.writeOffCost(rocket),
                rp.turns + (hasOuterEngine ? 2 : 4), 2, false,
                ops -> {
                    Player mp = ops.state().players.get(ops.me());
                    if (mp.stacks.rocket != null && StateOps.atBank(mp, mp.stacks.rocket.node) && needTanks > 0) {
                        CoreBuilders.loadBankFuel(ops, "rocket", needTanks);
                    }
                    return Flight.fly(ops, null, "rocket", leg, engUid) != Flight.Outcome.NOT_STARTED;
                },
                s -> CoreBuilders.stackLoc(s, seat, "rocket"));
    }

    private static int zoneOutwardRank(String z) {
        return switch (z == null ? "" : z) {
            case "jupiter", "saturn", "uranus", "neptune" -> 4;
            case "ceres" -> 3;
            case "mars" -> 2;
            default -> 0;
        };
    }

    private static MpcProject checkImmediateIndustrialize(GameState g, int seat, Regime regime, ShadowPrices prices) {
        GameState sc = Sim.asCurrent(g, seat);
        List<Operations.IndustrializeOpt> opts = Operations.industrializeOptions(sc);
        if (opts.isEmpty()) return null;
        for (int oi = 0; oi < opts.size(); oi++) {
            Operations.IndustrializeOpt opt = opts.get(oi);
            if (!"rocket".equals(opt.key)) continue;
            String siteId = opt.node;
            double vp = prices.siteFactoryValue(siteId, true);
            boolean freeInd = Boolean.TRUE.equals(opt.free);
            int chosenOpt = oi;
            return new MpcProject(
                    "factory:ind:" + siteId, MpcProject.Kind.FACTORY, MpcProject.PriorityClass.PRIMARY,
                    (freeInd ? "[FREE Industrialist] " : "") + "Industrialize " + GameData.get().map.name(siteId), siteId,
                    Set.of("rocket"), Set.of(), Set.of(), 0, 1,
                    vp, 4.0, 0.0, 1, freeInd ? 0 : 1, !freeInd,
                    ops -> executeSafeIndustrialize(ops, chosenOpt),
                    s -> {
                        Site st = s.sites.get(siteId);
                        return st != null && st.factory ? "built" : "claim";
                    });
        }
        return null;
    }

    /** Chooses a (robo, ref, support chain) combination that leaves the Rocket with an Operational engine if possible! */
    public static boolean executeSafeIndustrialize(GameOps ops, int optIdx) {
        GameState g = ops.state();
        List<Operations.IndustrializeOpt> opts = Operations.industrializeOptions(g);
        if (optIdx < 0 || optIdx >= opts.size()) return false;
        Operations.IndustrializeOpt opt = opts.get(optIdx);
        // Try each (robo, ref) pair on a dry copy and prefer one leaving >=1 engine operational!
        Integer bestRobo = null, bestRef = null;
        int bestRemainingEngines = -1;
        for (int refIdx : opt.refs) {
            List<Integer> robos = opt.robos.isEmpty() ? List.of(-1) : opt.robos;
            for (int rIdx : robos) {
                Integer roboArg = rIdx < 0 ? null : rIdx;
                GameState copy = Sim.copy(g);
                try {
                    Operations.industrialize(copy, optIdx, roboArg, refIdx, null);
                    int rem = Engines.of(copy, "rocket").size();
                    if (rem > bestRemainingEngines) {
                        bestRemainingEngines = rem;
                        bestRobo = roboArg;
                        bestRef = refIdx;
                    }
                } catch (RuntimeException ignored) { }
            }
        }
        if (bestRef == null) return false;
        return ops.exec(Cmd.of("ops.industrialize", optIdx, bestRobo, bestRef, null).labeled("industrialize " + GameData.get().map.name(opt.node)));
    }

    private static MpcProject checkImmediateProspect(GameState g, int seat, Regime regime, ShadowPrices prices, OuterClusterPlanner.Cluster cluster) {
        GameState sc = Sim.asCurrent(g, seat);
        List<Operations.ProspectOpt> opts = Operations.prospectOptions(sc);
        if (opts.isEmpty()) return null;
        Player p = g.players.get(seat);
        Set<String> clusterSites = cluster != null ? new HashSet<>(cluster.targetSites()) : Set.of();

        int bestIdx = -1;
        List<String> bestTargets = null;
        double bestVal = 0.0;
        boolean bestFree = false;
        for (int i = 0; i < opts.size(); i++) {
            Operations.ProspectOpt opt = opts.get(i);
            List<String> valid = new ArrayList<>();
            for (String sid : opt.targets) {
                if (Operations.isLuna(sid) && g.firstPlayer != seat) continue;
                if ("Kreutz Sungrazer".equals(GameData.get().map.name(sid)) && !Sungrazer.factoryLasts(g)) continue;
                valid.add(sid);
            }
            if (valid.isEmpty()) continue;
            double v = 0.0;
            for (String sid : valid) {
                var sn = GameData.get().map.node(sid);
                if (sn == null) continue;
                double ph = prospectProb(sn.size, "buggy".equals(opt.kind), 0);
                v += (prices.siteFactoryValue(sid, false) + (clusterSites.contains(sid) ? 6.0 : 0.0)) * ph;
            }
            if (v > bestVal) {
                bestVal = v;
                bestIdx = i;
                bestTargets = valid;
                bestFree = ColonistUse.freeProspector(g, seat, opt.node);
            }
        }
        if (bestIdx < 0) return null;
        int idx = bestIdx;
        List<String> targets = bestTargets;
        boolean free = bestFree;
        return new MpcProject(
                "factory:prospect:" + targets.get(0), MpcProject.Kind.FACTORY, MpcProject.PriorityClass.PRIMARY,
                (free ? "[FREE Prospector] " : "") + "Prospect " + targets.size() + " Site(s) (" + GameData.get().map.name(targets.get(0)) + ")",
                opts.get(idx).node,
                Set.of("rocket"), Set.of(), Set.of(), 0, 0,
                bestVal, 2.0, 0.0, 1, free ? 0 : 1, !free,
                ops -> {
                    boolean ok = ops.exec(Cmd.of("ops.prospect", idx, targets, g.firstPlayer == seat, null, targets, free)
                            .labeled("prospect " + targets.size() + " site(s)"));
                    if (ok && ops.state().turn.op == null) {
                        // If Prospector prospected for FREE and we got a Claim right under us -> Industrialize SAME TURN!
                        List<Operations.IndustrializeOpt> iopts = Operations.industrializeOptions(ops.state());
                        for (int ii = 0; ii < iopts.size(); ii++) {
                            if ("rocket".equals(iopts.get(ii).key)) { executeSafeIndustrialize(ops, ii); break; }
                        }
                    }
                    return ok;
                },
                s -> "prospect:" + targets.get(0));
    }

    private static void tryOnSiteProspectAndIndustrialize(GameOps ops, String siteId) {
        GameState g = ops.state();
        int me = ops.me();
        // 1. Try Prospector free prospect first, or Operation prospect if Operation free
        List<Operations.ProspectOpt> popts = Operations.prospectOptions(g);
        for (int i = 0; i < popts.size(); i++) {
            Operations.ProspectOpt po = popts.get(i);
            if (!"rocket".equals(po.key)) continue;
            List<String> valid = new ArrayList<>();
            for (String t : po.targets) if (!Operations.isLuna(t) || g.firstPlayer == me) valid.add(t);
            if (valid.isEmpty()) continue;
            boolean free = ColonistUse.freeProspector(g, me, po.node);
            if (free || g.turn.op == null) {
                ops.exec(Cmd.of("ops.prospect", i, valid, g.firstPlayer == me, null, valid, free).labeled("prospect on arrival"));
                break;
            }
        }
        // 2. Try Industrialist free industrialize, or Operation industrialize if Operation still free!
        g = ops.state();
        List<Operations.IndustrializeOpt> iopts = Operations.industrializeOptions(g);
        for (int i = 0; i < iopts.size(); i++) {
            Operations.IndustrializeOpt io = iopts.get(i);
            if (!"rocket".equals(io.key)) continue;
            if (Boolean.TRUE.equals(io.free) || g.turn.op == null) {
                executeSafeIndustrialize(ops, i);
                break;
            }
        }
    }

    public static MpcProject buildReturnToBank(GameState g, int seat, ShadowPrices prices, SpaceCraftHelper craft,
                                               String id, String label, double val, Set<String> resCards) {
        Player p = g.players.get(seat);
        Stack r = p.stacks.rocket;
        if (r == null || StateOps.atBank(p, r.node)) return null;
        String bank = StateOps.bankNode(p);
        Routes routes = craft.routesTo(g, seat, "rocket", bank, 0);
        int curSteps = r.fuel == null ? 0 : FuelTrack.fuelSteps(r.fuel);
        RoutePlan rp = craft.bestRoute(routes, bank, r, curSteps, prices, null, prices.cfg().maxBeltLossP);
        // Fallback during Red Season at Lagrange #87: allow slightly higher belt threshold (0.45) to avoid freezing mid-flight in P=none!
        if (rp == null && routes != null) {
            rp = craft.bestRoute(routes, bank, r, curSteps, prices, null, 0.45);
        }
        if (rp == null || rp.legNow() == null) {
            if (craft.canRefuelHere(g, seat, "rocket")) {
                return buildLocalRefuelProject(g, seat, id + ":refuel", MpcProject.Kind.FACTORY, "Refuel Rocket to return to Bank", val, resCards, Set.of());
            }
            // If standing near an own Factory (and NOT already at one, and low fuel < 10 steps!), hop to that Factory to refuel 7-14 FTs!
            boolean alreadyAtOwnFac = g.sites.get(r.node) != null && g.sites.get(r.node).factory
                    && g.sites.get(r.node).claim != null && g.sites.get(r.node).claim == seat;
            Routes near = (!alreadyAtOwnFac && curSteps < 10) ? craft.routesOf(g, seat, "rocket", 0) : null;
            if (near != null) {
                String bestFac = null;
                RoutePlan bestFacRp = null;
                int finaoPurse = Actions.finaoPurse(g, p, false);
                int finaoEach = Actions.finaoCost(g, p);
                for (Map.Entry<String, Site> e : g.sites.entrySet()) {
                    Site st = e.getValue();
                    if (st == null || !st.factory || st.claim == null || st.claim != seat) continue;
                    String fid = e.getKey();
                    if (fid.equals(r.node)) continue;
                    RoutePlan frp = craft.bestRoute(near, fid, r, curSteps, prices, null, prices.cfg().maxBeltLossP);
                    if (frp == null || frp.legNow() == null) continue;
                    if (frp.hazards > 0 && finaoPurse < frp.hazards * finaoEach) continue;
                    if (bestFacRp == null || frp.turns < bestFacRp.turns) { bestFacRp = frp; bestFac = fid; }
                }
                if (bestFac != null && bestFacRp != null) {
                    RoutePlan.Leg fleg = bestFacRp.legNow();
                    Integer fEng = craft.engineUidForLeg(g, seat, "rocket", fleg, 0);
                    if (fEng != null) {
                        String targetF = bestFac;
                        return new MpcProject(
                                id + ":hop-refuel:" + targetF, MpcProject.Kind.FACTORY, MpcProject.PriorityClass.PRIMARY,
                                "Hop to own Factory " + GameData.get().map.name(targetF) + " to refuel", targetF,
                                Set.of("rocket"), resCards, Set.of(), bestFacRp.hazards * Actions.finaoCost(g, p), 0,
                                Math.min(val, 5.0), 2.0, prices.routeBeltLossP(bestFacRp, r) * prices.writeOffCost(r), bestFacRp.turns + 4, 1, false,
                                ops -> Flight.fly(ops, null, "rocket", fleg, fEng) != Flight.Outcome.NOT_STARTED,
                                s -> CoreBuilders.stackLoc(s, seat, "rocket"));
                    }
                }
                // Fallback: if Rocket carries operational ISRU, hop to ANY reachable water-bearing Site to ISRU-refuel (closes gap with isStuck -> zero P=none!)
                int bestIsru = CoreBuilders.bestOperationalIsru(g, r);
                if (bestIsru <= 4) {
                    GameMap map = GameData.get().map;
                    String bestIsruSite = null;
                    RoutePlan bestIsruRp = null;
                    for (String nid : near.reachable()) {
                        if (nid.equals(r.node)) continue;
                        GameMap.Node sn = map.node(nid);
                        if (sn == null || !sn.isSite() || sn.water < bestIsru || Operations.isLuna(nid)) continue;
                        RoutePlan irp = craft.bestRoute(near, nid, r, curSteps, prices, null, prices.cfg().maxBeltLossP);
                        if (irp == null || irp.legNow() == null) continue;
                        if (irp.hazards > 0 && finaoPurse < irp.hazards * finaoEach) continue;
                        if (bestIsruRp == null || irp.turns < bestIsruRp.turns) { bestIsruRp = irp; bestIsruSite = nid; }
                    }
                    if (bestIsruSite != null && bestIsruRp != null) {
                        RoutePlan.Leg ileg = bestIsruRp.legNow();
                        Integer iEng = craft.engineUidForLeg(g, seat, "rocket", ileg, 0);
                        if (iEng != null) {
                            String targetI = bestIsruSite;
                            return new MpcProject(
                                    id + ":hop-isru:" + targetI, MpcProject.Kind.FACTORY, MpcProject.PriorityClass.PRIMARY,
                                    "Hop to ISRU site " + map.name(targetI) + " to refuel", targetI,
                                    Set.of("rocket"), resCards, Set.of(), bestIsruRp.hazards * Actions.finaoCost(g, p), 0,
                                    Math.min(val, 5.5), 2.0, prices.routeBeltLossP(bestIsruRp, r) * prices.writeOffCost(r), bestIsruRp.turns + 3, 1, false,
                                    ops -> Flight.fly(ops, null, "rocket", ileg, iEng) != Flight.Outcome.NOT_STARTED,
                                    s -> CoreBuilders.stackLoc(s, seat, "rocket"));
                        }
                    }
                }
            }
            return null;
        }
        int finaoNeed = rp.hazards * Actions.finaoCost(g, p);
        if (finaoNeed > 0 && Actions.finaoPurse(g, p, false) < finaoNeed) {
            return CoreBuilders.fundraiseFor(id + ":finao", MpcProject.Kind.FACTORY,
                    "Raise FINAO Aquas to return to Bank", finaoNeed, val, 2, Set.of(), resCards);
        }
        RoutePlan.Leg leg = rp.legNow();
        Integer engUid = craft.engineUidForLeg(g, seat, "rocket", leg, 0);
        if (engUid == null) return null;
        return new MpcProject(
                id, MpcProject.Kind.FACTORY, MpcProject.PriorityClass.PRIMARY, label, bank,
                Set.of("rocket"), resCards, Set.of(), rp.hazards * Actions.finaoCost(g, p), 0,
                val, 2.0, prices.routeBeltLossP(rp, r) * prices.writeOffCost(r), rp.turns, 0, false,
                ops -> Flight.fly(ops, null, "rocket", leg, engUid) != Flight.Outcome.NOT_STARTED,
                s -> CoreBuilders.stackLoc(s, seat, "rocket"));
    }

    public static MpcProject buildLocalRefuelProject(GameState g, int seat, String id, MpcProject.Kind kind,
                                                     String label, double val, Set<String> resCards, Set<Integer> resUids) {
        return new MpcProject(
                id, kind, MpcProject.PriorityClass.PRIMARY, label, g.players.get(seat).stacks.rocket.node,
                Set.of("rocket"), resCards, resUids, 0, 0,
                val, 2.0, 0.0, 2, 1, true,
                ops -> {
                    GameState stNow = ops.state();
                    Stack rNow = stNow.players.get(ops.me()).stacks.rocket;
                    List<Operations.RefuelOpt> opts = Operations.refuelOptions(stNow);
                    // If Rocket carries an ACTUALLY OPERATIONAL GW thruster needing Isotope fuel, prefer isotope refuel at Factory!
                    // CRITICAL: NEVER pump Isotope fuel into a Rocket whose GW thruster is INOPERATIONAL (bricks water engines!)
                    boolean hasOpGw = rNow != null && com.hf4all.game.bot.FuelPump.hasGw(rNow)
                            && Engines.of(stNow, "rocket").stream().anyMatch(h -> h.idx() >= 0 && h.idx() < rNow.cards.size()
                            && com.hf4all.game.engine.Isotope.isGw(rNow.cards.get(h.idx())));
                    if (hasOpGw && com.hf4all.game.bot.FuelPump.isotopes(rNow) < 2.5) {
                        for (int i = 0; i < opts.size(); i++) {
                            Operations.RefuelOpt o = opts.get(i);
                            if ("rocket".equals(o.key) && "isotope".equals(o.grade)) {
                                boolean okIso = ops.exec(Cmd.of("ops.refuel", i, "rocket", false, null).labeled("site refuel isotope (GW)"));
                                if (okIso) com.hf4all.game.bot.FuelPump.to(ops, "rocket", "isotope");
                                return okIso;
                            }
                        }
                    }
                    int best = -1;
                    int bestYield = -1;
                    for (int i = 0; i < opts.size(); i++) {
                        Operations.RefuelOpt o = opts.get(i);
                        if (!"rocket".equals(o.key)) continue;
                        if ((o.grade == null || "water".equals(o.grade)) && o.fts > bestYield) { bestYield = o.fts; best = i; }
                    }
                    if (best < 0) return false;
                    // Guard Wet Mass <= 32: only pass asFuel=true when curWet + bestYield fits inside MAX_MASS!
                    // Otherwise refuel into FTs (asFuel=false) and convert min(fts, MAX_MASS - curWet) safely -> ZERO Wet-Mass-32 refusals!
                    int curWetNow = (rNow != null && rNow.fuel != null) ? FuelTrack.stepToPos(rNow.fuel.wet).mass()
                            : (rNow != null ? StateOps.cargoMass(stNow.players.get(ops.me()), "rocket") : 0);
                    boolean asFuel = (curWetNow + bestYield <= FuelTrack.MAX_MASS);
                    boolean ok = ops.exec(Cmd.of("ops.refuel", best, "rocket", asFuel, null).labeled("site refuel water"));
                    if (ok) {
                        Stack mr = ops.state().players.get(ops.me()).stacks.rocket;
                        if (mr != null && mr.ftsOr0() > 0 && mr.fuel != null) {
                            int curWet = FuelTrack.stepToPos(mr.fuel.wet).mass();
                            int maxAdd = Math.max(0, FuelTrack.MAX_MASS - curWet);
                            int conv = Math.min(mr.ftsOr0(), maxAdd);
                            if (conv > 0) {
                                ops.exec(Cmd.of("actions.ftToFuel", conv, "water", "rocket").labeled("convert water FTs to fuel"));
                            }
                        }
                    }
                    return ok;
                },
                s -> "fuel:" + (s.players.get(seat).stacks.rocket == null || s.players.get(seat).stacks.rocket.fuel == null
                        ? 0 : FuelTrack.fuelSteps(s.players.get(seat).stacks.rocket.fuel)));
    }

    /** Boards any Prospector / Industrialist Colonists sitting in the Bank stack onto the Rocket (free action!). */
    public static void boardHelpfulColonistsAtBank(GameOps ops, Set<String> professions) {
        GameState g = ops.state();
        Player p = g.players.get(ops.me());
        Stack r = p.stacks.rocket;
        if (r == null || !StateOps.atBank(p, r.node)) return;
        String bankKey = BernalStack.hasHome(p) ? BernalStack.homeKey(p) : "leo";
        Stack bank = p.stacks.get(bankKey);
        if (bank == null) return;
        List<Integer> toBoard = new ArrayList<>();
        int curDry = r.fuel == null ? StateOps.cargoMass(p, "rocket") : r.fuel.dry;
        for (int i = 0; i < bank.cards.size(); i++) {
            CardInst c = bank.cards.get(i);
            if (!Colonists.isColonist(c)) continue;
            CardStats st = Cards.stats(c);
            if (st != null && st.profession != null && professions.contains(st.profession)) {
                int m = Cards.massOf(c);
                if (curDry + m <= FuelTrack.MAX_DRY_TO_MOVE - 2 && !hasColonistProfession(r, st.profession)) {
                    toBoard.add(i);
                    curDry += m;
                }
            }
        }
        if (!toBoard.isEmpty()) {
            ops.exec(Cmd.of("actions.transfer", bankKey, "rocket", toBoard, 0, 0).labeled("board Colonist(s) for free actions"));
        }
    }

    private static void assembleFactoryRocketAtBank(GameOps ops, SpaceCraftHelper.FactoryKit kit) {
        GameState g = ops.state();
        Player p = g.players.get(ops.me());
        String bankKey = BernalStack.hasHome(p) ? BernalStack.homeKey(p) : "leo";
        Stack bank = p.stacks.get(bankKey);
        if (bank == null) return;
        List<Integer> idxs = new ArrayList<>();
        for (int i = 0; i < bank.cards.size(); i++) {
            CardInst c = bank.cards.get(i);
            if (c.crew != null && p.stacks.rocket == null) idxs.add(i);
            else if (c.uid != null && kit.stackUids().contains(c.uid)) idxs.add(i);
        }
        if (!idxs.isEmpty()) {
            ops.exec(Cmd.of("actions.transfer", bankKey, "rocket", idxs, 0, 0).labeled("load Factory Kit into Rocket"));
        }
        boardHelpfulColonistsAtBank(ops, Set.of("prospector", "industrialist"));
    }

    private static boolean stackHasKit(Stack r, SpaceCraftHelper.FactoryKit kit) {
        if (r == null) return false;
        boolean hasRobo = false, hasRef = false;
        for (CardInst c : r.cards) {
            if (kit.roboId().equals(c.id)) hasRobo = true;
            if (kit.refId().equals(c.id)) hasRef = true;
        }
        return hasRobo && hasRef;
    }

    private static boolean hasColonistProfession(Stack s, String prof) {
        if (s == null) return false;
        for (CardInst c : s.cards) {
            if (!Colonists.isColonist(c)) continue;
            CardStats st = Cards.stats(c);
            if (st != null && prof.equals(st.profession)) return true;
        }
        return false;
    }

    private record KitResearchPlan(String deck, Set<String> keepCards) {}

    /**
     * 1-step public-top-card lookahead for completing a Factory Kit: checks which visible deck top (+ I2g pack!)
     * immediately makes {@link SpaceCraftHelper#findFactoryKit} succeed with the cheapest kit, and protects the
     * matching Hand cards from Academia discard!
     */
    private static KitResearchPlan planMissingKitDeck(GameState g, int seat, Player p, Regime regime, SpaceCraftHelper craft) {
        CardDb db = GameData.get().cards;
        // 1. 1-step lookahead: test each deck's visible public top card + I2g bonus supports!
        String bestDeck = null;
        double bestScore = Double.POSITIVE_INFINITY;
        Set<String> bestKeep = Set.of();
        for (String d : List.of("robonaut", "refinery", "generator", "reactor", "radiator")) {
            if (!deckTopNonEmpty(g, d)) continue;
            Operations.ResearchOffer offer = Operations.researchOffer(g, d);
            if (offer == null || offer.cards.isEmpty()) continue;
            GameState sim = Sim.copy(g);
            Player sp = sim.players.get(seat);
            sp.hand.addAll(offer.cards);
            SpaceCraftHelper.FactoryKit k = craft.findFactoryKit(sim, seat);
            if (k != null) {
                double sc = k.boostCost() + k.isru() * 3.0 + (k.completeInSpace() ? -5.0 : 0.0);
                if (sc < bestScore) {
                    bestScore = sc;
                    bestDeck = d;
                    Set<String> keep = new HashSet<>();
                    for (String cid : k.handCardIds()) {
                        if (p.hand.contains(cid)) keep.add(cid);
                    }
                    bestKeep = keep;
                }
            }
        }
        if (bestDeck != null) return new KitResearchPlan(bestDeck, bestKeep);

        // 2. No single draw completes the kit -> determine what is genuinely missing (never spinning a deck we already hold!)
        List<String> ownedRobos = new ArrayList<>();
        List<String> ownedRefs = new ArrayList<>();
        int handGens = 0, handReacs = 0, handRads = 0;
        Set<String> keep = new HashSet<>();
        for (String id : p.hand) {
            String d = db.deckOf(id);
            if ("robonaut".equals(d)) { ownedRobos.add(id); keep.add(id); }
            else if ("refinery".equals(d)) { ownedRefs.add(id); keep.add(id); }
            else if ("generator".equals(d)) handGens++;
            else if ("reactor".equals(d)) handReacs++;
            else if ("radiator".equals(d)) handRads++;
        }
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null) continue;
            for (CardInst c : s.cards) {
                if (c.crew != null) continue;
                String d = db.deckOf(c.id);
                if ("robonaut".equals(d)) ownedRobos.add(c.id);
                else if ("refinery".equals(d)) ownedRefs.add(c.id);
                else if ("generator".equals(d)) handGens++;
                else if ("reactor".equals(d)) handReacs++;
                else if ("radiator".equals(d)) handRads++;
            }
        }
        if (ownedRobos.isEmpty()) return new KitResearchPlan("robonaut", keep);
        if (ownedRefs.isEmpty()) return new KitResearchPlan("refinery", keep);

        // Check if our owned robonauts/refineries need gen, reactor, or radiator (therms on robonaut!)
        boolean needGen = false, needReac = false, needRad = false;
        for (String id : ownedRobos) {
            CardStats st = Cards.sideStats(id, "w");
            if (st != null && st.req != null) {
                if (st.req.gen != null && !st.req.gen.isEmpty()) needGen = true;
                if (st.req.reactor != null && !st.req.reactor.isEmpty()) needReac = true;
                if (st.req.therms != null && st.req.therms > 0) needRad = true;
            }
        }
        for (String id : ownedRefs) {
            CardStats st = Cards.sideStats(id, "w");
            if (st != null && st.req != null) {
                if (st.req.gen != null && !st.req.gen.isEmpty()) needGen = true;
                if (st.req.reactor != null && !st.req.reactor.isEmpty()) needReac = true;
            }
        }
        // Only research a support deck if we don't ALREADY have 2+ cards of that deck (prevents 60-turn reactor/generator spins!)
        if (needRad && handRads == 0 && deckTopNonEmpty(g, "radiator")) return new KitResearchPlan("radiator", keep);
        if (needGen && handGens == 0 && deckTopNonEmpty(g, "generator")) return new KitResearchPlan("generator", keep);
        if (needReac && handReacs == 0 && deckTopNonEmpty(g, "reactor")) return new KitResearchPlan("reactor", keep);
        // If we already have supports yet kit is still null, draw a simpler robonaut or refinery (preferring 0-support visible top!)
        if (deckTopNonEmpty(g, "robonaut")) {
            CardStats rt = Cards.sideStats(g.decks.get("robonaut").get(0), "w");
            if (rt != null && (rt.req == null || ((rt.req.gen == null || rt.req.gen.isEmpty()) && (rt.req.reactor == null || rt.req.reactor.isEmpty()) && (rt.req.therms == null || rt.req.therms == 0)))) {
                return new KitResearchPlan("robonaut", Set.of());
            }
        }
        if (deckTopNonEmpty(g, "refinery")) {
            CardStats rft = Cards.sideStats(g.decks.get("refinery").get(0), "w");
            if (rft != null && (rft.req == null || ((rft.req.gen == null || rft.req.gen.isEmpty()) && (rft.req.reactor == null || rft.req.reactor.isEmpty())))) {
                return new KitResearchPlan("refinery", Set.of());
            }
        }
        if (needRad && handRads < 2 && deckTopNonEmpty(g, "radiator")) return new KitResearchPlan("radiator", keep);
        if (needGen && handGens < 2 && deckTopNonEmpty(g, "generator")) return new KitResearchPlan("generator", keep);
        if (needReac && handReacs < 2 && deckTopNonEmpty(g, "reactor")) return new KitResearchPlan("reactor", keep);
        // Last resort: draw robonaut or refinery (dropping keep so Academia can cycle!)
        return new KitResearchPlan(ownedRobos.size() <= ownedRefs.size() ? "robonaut" : "refinery", Set.of());
    }

    private static boolean deckTopNonEmpty(GameState g, String deck) {
        List<String> d = g.decks.get(deck);
        return d != null && !d.isEmpty();
    }

    private static double prospectProb(int size, boolean buggy, int mod) {
        double s = Math.max(0.0, Math.min(1.0, (size - mod) / 6.0));
        return buggy ? 1.0 - (1.0 - s) * (1.0 - s) : s;
    }

    /** Recovers a Rocket sitting at Bank with ZERO operational engines (attaches Crew/thruster from Bank, boosts one from Hand, or researches thruster). */
    private static MpcProject buildBankEngineRecovery(
            GameState g, int seat, Player p, Stack rocket, ShadowPrices prices, SpaceCraftHelper craft) {
        String bankKey = BernalStack.hasHome(p) ? BernalStack.homeKey(p) : "leo";
        Stack bank = p.stacks.get(bankKey);
        CardDb db = GameData.get().cards;
        // 1. Transfer Crew or operational thruster already sitting in Bank stack onto Rocket!
        if (bank != null) {
            for (int i = 0; i < bank.cards.size(); i++) {
                CardInst c = bank.cards.get(i);
                if (c.crew != null || (!BernalStack.isBernalCard(c) && "thruster".equals(db.deckOf(c.id)))) {
                    int idx = i;
                    return new MpcProject(
                            "factory:attach-engine", MpcProject.Kind.FACTORY, MpcProject.PriorityClass.PRIMARY,
                            "Attach Crew/Thruster from Bank to Rocket", StateOps.bankNode(p),
                            Set.of("rocket"), Set.of(), Set.of(), 0, 0,
                            15.0, 5.0, 0.0, 1, 0, false,
                            ops -> ops.exec(Cmd.of("actions.transfer", bankKey, "rocket", List.of(idx), 0, 0).labeled("attach engine to Bank Rocket")),
                            s -> "attached-engine");
                }
            }
        }
        // 2. Boost ANY operational thruster (or robonaut with thrust triangle) from Hand!
        boolean toHome = BernalStack.hasHome(p);
        int factor = (toHome ? BernalStack.HOME_BOOST_FACTOR : 1) * Operations.boostFactor(g, p);
        for (int i = 0; i < p.hand.size(); i++) {
            String id = p.hand.get(i);
            CardStats st = Cards.sideStats(id, "w");
            if (st == null || st.thrust == null || st.thrust.t < 1) continue;
            List<CardInst> test = new ArrayList<>(rocket.cards);
            test.add(CardInst.patent(id, "w", 99555));
            int cost = (st.mass != null ? st.mass : 1) * factor;
            if (Cards.operational(Cards.analyze(test, "earth", StateOps.hasPowersat(g, p), true), test.size() - 1)) {
                if (p.aquas >= cost) {
                    List<String> ids = List.of(id);
                    return new MpcProject(
                            "factory:boost-engine:" + id, MpcProject.Kind.FACTORY, MpcProject.PriorityClass.PRIMARY,
                            "Boost engine " + st.name + " for unmanned Rocket (" + cost + " Aq)", StateOps.bankNode(p),
                            Set.of("rocket"), Set.of(id), Set.of(), cost, 0,
                            15.0, 5.0, 0.0, 1, 1, true,
                            ops -> {
                                Player mp = ops.state().players.get(ops.me());
                                List<Integer> idxs = SpaceCraftHelper.matchHandIndices(mp, ids);
                                if (idxs.isEmpty()) return false;
                                if (!ops.exec(Cmd.of("ops.boost", List.of(Map.of("handIdx", idxs.get(0))), null, BernalStack.hasHome(mp)).labeled("boost engine for unmanned Rocket"))) return false;
                                return CoreBuilders.transferCardsFromBankToRocket(ops, ids);
                            },
                            s -> "boosted-engine");
                }
                return CoreBuilders.fundraiseFor("factory:money-engine", MpcProject.Kind.FACTORY,
                        "Raise Aquas for Rocket engine (" + cost + " Aq)", cost, 14.0, 2, Set.of("rocket"), Set.of(id));
            }
        }
        // 3. Research thruster deck so unmanned Rocket can fly!
        return CoreBuilders.researchDeckProject("factory:res-engine", MpcProject.Kind.FACTORY, MpcProject.PriorityClass.PRIMARY,
                "Research thruster for unmanned Bank Rocket", "thruster", 15.0, 3, Set.of(), prices);
    }
}
