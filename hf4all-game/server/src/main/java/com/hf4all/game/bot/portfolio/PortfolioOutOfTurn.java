package com.hf4all.game.bot.portfolio;

import com.hf4all.game.api.Pendings;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.ContractEvaluator;
import com.hf4all.game.bot.DecisionLog;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.Events;
import com.hf4all.game.engine.MobileFactory;
import com.hf4all.game.engine.Politics;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.Assembly;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.util.Json;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Out-of-turn and pending decision handler for {@link PortfolioBot}.
 * Driven directly by {@link ShadowPrices}, {@link Regime}, and {@link Reservations}.
 */
public final class PortfolioOutOfTurn {

    private final PortfolioConfig cfg;

    public PortfolioOutOfTurn(PortfolioConfig cfg) {
        this.cfg = cfg;
    }

    public Cmd decide(GameState g, int seat, Pendings.View pv, Regime reg, ShadowPrices sp,
                      Reservations res, ContractEvaluator contractEval, List<DecisionLog.Candidate> why) {
        String type = pv.type();
        return switch (type) {
            case "auction" -> researchAuction(g, seat, pv, reg, sp, res, why);
            case "contractAuction" -> contractAuction(g, seat, pv, res, contractEval, why);
            case "budgetCuts" -> budgetCuts(g, seat, pv, sp, res, why);
            case "contractLate" -> payContractLate(pv, why);
            case "politicsTally" -> politicsTally(g, seat, pv, reg, why);
            case "politicsLegacy" -> politicsLegacy(g, seat, pv, reg);
            case "politicsRepresent" -> politicsRepresent(g, seat, pv, reg, res);
            case "politicsBaton" -> politicsBaton(g, seat, pv);
            case "contractDelegates" -> contractDelegates(g, seat, pv, reg, res);
            case "colonistQueue" -> colonistQueue(pv, reg);
            case "futureGrant" -> futureGrant(g, pv, sp);
            case "politicsMartial" -> politicsMartial(g, seat, pv);
            case "politicsInsure" -> politicsInsure(g, seat, pv);
            case "starshipPassenger" -> Cmd.of(pv.cmd(), (Object) null).labeled("decline starship passenger");
            case "contractInsure", "colonistFreeze", "regimeChange", "contractSwap", "contractColonyTax", "contractChipjack" ->
                    Cmd.of(pv.cmd(), false).labeled("decline " + type);
            default -> fallback(pv);
        };
    }

    /* ---------------------------------------------------------------- Research Auction (I2) */

    private Cmd researchAuction(GameState g, int seat, Pendings.View pv, Regime reg, ShadowPrices sp,
                                Reservations res, List<DecisionLog.Candidate> why) {
        Pendings.AuctionView a = pv.auction();
        if (a.tied() != null) {
            int pick = a.tied().contains(seat) ? seat : a.tied().get(0);
            for (int pi : a.tied()) {
                if (pi != seat && pick != seat && Events.score(g, pi).total < Events.score(g, pick).total) pick = pi;
            }
            return Cmd.of(pv.cmd(), pick).labeled("tie: pick self or lowest rival");
        }

        Player p = g.players.get(seat);
        boolean mine = a.initiator() == seat;
        // Value the ENTIRE I2g pack (top card + free bonus supports!), including Free Market arbitrage value!
        double vpUtility = sp.cardUtility(a.card());
        com.hf4all.game.engine.Operations.ResearchOffer offer = com.hf4all.game.engine.Operations.researchOffer(g, a.deck());
        int freeAquas = res.freeAquas(p.aquas);
        double aquaVp = sp.marginalAqua(freeAquas);
        if (offer != null && offer.cards.size() > 1) {
            for (int i = 1; i < offer.cards.size(); i++) {
                String bonusId = offer.cards.get(i);
                double u = sp.cardUtility(bonusId);
                double marketVp = com.hf4all.game.engine.Operations.freeMarketBlock(GameData.get().cards.def(bonusId)) == null
                        ? Math.max(0.0, 2.5 * aquaVp) : 0.0;
                vpUtility += Math.max(u, marketVp);
            }
        }
        // If we initiated a pack-arbitrage auction (2+ sellable cards), ensure we bid up to 1-2 Aq so rivals don't steal free money!
        if (mine && offer != null && offer.cards.size() >= 2 && vpUtility < offer.cards.size() * 2.2 * aquaVp) {
            vpUtility = offer.cards.size() * 2.2 * aquaVp;
        }
        if (res.isCardReserved(a.card())) vpUtility = Math.max(vpUtility, 3.5);

        int spendable = (vpUtility >= 4.0) ? p.aquas : Math.max(freeAquas, mine ? Math.min(p.aquas, 2) : 0);

        double vpPerAqua = Math.max(0.18, aquaVp);
        int rawCap = (int) Math.floor(vpUtility / vpPerAqua);
        int hardCap = mine ? cfg.maxBidOwn : cfg.maxBidRival;
        if (reg.hasHomeBernal && freeAquas >= cfg.aquaHomeHighThreshold) {
            hardCap = Math.max(hardCap, cfg.maxBidRich);
        }
        if (vpUtility >= 5.0) hardCap = Math.max(hardCap, cfg.maxBidRich);

        if (reg.budgetCutsNextYear && Contracts.patentHand(p) >= 2 && vpUtility < 3.5) {
            rawCap = -1;
        }

        int cap = Math.min(spendable, Math.min(hardCap, rawCap));
        if (vpUtility < (mine ? 0.5 : 1.1)) cap = -1;

        Integer myBid = a.bids() == null ? null : a.bids().get(String.valueOf(seat));
        int high = a.best();
        String cardName = GameData.get().cards.def(a.card()).front().name;
        why.add(new DecisionLog.Candidate(cardName, vpUtility,
                String.format(Locale.ROOT, "%s high=%d cap=%d freeAq=%d", mine ? "own" : "rival", high, cap, freeAquas)));

        if (high < 0) return Cmd.of("ops.bid", 0).labeled("open own auction at 0");
        if (myBid != null && myBid == high) return Cmd.of("ops.bid", high).labeled("hold winning bid");

        boolean rivalMarketeer = false;
        for (int pi = 0; pi < g.players.size(); pi++) {
            if (pi != seat && StateOps.privilegeActive(g, g.players.get(pi), "marketeer")) {
                rivalMarketeer = true;
                break;
            }
        }
        int neededBid = (mine && !rivalMarketeer) ? high : high + 1;
        if (cap >= 0 && neededBid <= cap && neededBid <= a.maxBid() && neededBid >= a.minBid()) {
            return Cmd.of("ops.bid", neededBid).labeled(neededBid == high ? "match tie as initiator" : "bid for " + cardName);
        }
        return Cmd.of("ops.pass").labeled(cap >= 0 ? "price exceeds cap " + cap : "pass low utility");
    }

    /* ---------------------------------------------------------------- Contract Auction (4B3) */

    private Cmd contractAuction(GameState g, int seat, Pendings.View pv, Reservations res,
                                ContractEvaluator contractEval, List<DecisionLog.Candidate> why) {
        Pendings.AuctionView a = pv.auction();
        if (a.tied() != null) {
            int pick = a.tied().contains(seat) ? seat : a.tied().get(0);
            return Cmd.of(pv.cmd(), pick).labeled("contract tie: pick winner");
        }
        Player p = g.players.get(seat);
        boolean busy = p.contract != null;
        String side = Contracts.deckSide(g, a.deck(), a.card());
        ContractEvaluator.Eval ev = contractEval.evaluate(g, seat, a.card(), side, a.best(), 0, res.reservedAquas());
        Integer myBid = a.bids() == null ? null : a.bids().get(String.valueOf(seat));
        int low = a.best();
        why.add(new DecisionLog.Candidate(ev.name(), ev.utility(), ev.summary() + " low=" + low));

        if (myBid != null && myBid == low) {
            if (ev.ok() && low >= ev.safeDeadline()) {
                return Cmd.of("contracts.bid", low).labeled("hold contract bid").withEvidence(ev);
            }
            return Cmd.of("contracts.pass").labeled("drop unroutable contract");
        }
        int under = low - 1;
        if (!busy && ev.ok() && ev.utility() > 0.5 && under >= ev.safeDeadline() && under >= a.minBid()) {
            return Cmd.of("contracts.bid", under).labeled("underbid contract safely").withEvidence(ev);
        }
        return Cmd.of("contracts.pass").labeled(busy ? "timepiece busy" : "contract not profitable");
    }

    /* ---------------------------------------------------------------- Budget Cuts */

    private Cmd budgetCuts(GameState g, int seat, Pendings.View pv, ShadowPrices sp, Reservations res,
                           List<DecisionLog.Candidate> why) {
        Player p = g.players.get(seat);
        int bestIdx = -1;
        double lowestVal = Double.MAX_VALUE;
        for (List<Object> o : pv.options()) {
            int idx = ((Number) o.get(0)).intValue();
            String id = p.hand.get(idx);
            double v = sp.cardUtility(id);
            if (res.isCardReserved(id)) v += 1000.0; // strictly protect portfolio-reserved cards
            why.add(new DecisionLog.Candidate(id, v, res.isCardReserved(id) ? "RESERVED" : "hand " + idx));
            if (v < lowestVal) {
                lowestVal = v;
                bestIdx = idx;
            }
        }
        if (bestIdx < 0) bestIdx = ((Number) pv.options().get(0).get(0)).intValue();
        return Cmd.of(pv.cmd(), bestIdx).labeled("discard least valuable unreserved card");
    }

    /* ---------------------------------------------------------------- Politics & Colonists */

    private Cmd payContractLate(Pendings.View pv, List<DecisionLog.Candidate> why) {
        int max = 0;
        for (List<Object> o : pv.options()) max = Math.max(max, ((Number) o.get(0)).intValue());
        why.add(new DecisionLog.Candidate("pay " + max, max, "avoid contract default"));
        return Cmd.of(pv.cmd(), max).labeled("pay late fee");
    }

    private Cmd politicsTally(GameState g, int seat, Pendings.View pv, Regime reg, List<DecisionLog.Candidate> why) {
        List<String> opts = strings(pv);
        Player p = g.players.get(seat);
        boolean hasGlory = Politics.gloryChits(g, seat) > 0;
        String own = Politics.factionIdeology(p);

        String pick = reg.progress >= 0.55 ? bestVpIdeology(g, seat, opts, !hasGlory) : null;
        if (pick == null) {
            if (opts.contains("freedom") && reg.factoryCount >= 2) pick = "freedom";
            else if (opts.contains("equality") && (reg.hasSecondBernal || reg.colonyCount >= 1)) pick = "equality";
            else if (opts.contains(own) && !("honor".equals(own) && !hasGlory)) pick = own;
            else if (opts.contains("unity")) pick = "unity";
            else {
                for (String o : opts) {
                    if (!"honor".equals(o) || hasGlory) { pick = o; break; }
                }
            }
        }
        if (pick == null) pick = opts.get(0);
        for (String o : opts) why.add(new DecisionLog.Candidate(o, o.equals(pick) ? 1.0 : 0.0, ""));
        return Cmd.of(pv.cmd(), pick).labeled("set Active Law to " + pick);
    }

    private Cmd politicsLegacy(GameState g, int seat, Pendings.View pv, Regime reg) {
        List<String> opts = strings(pv);
        String pick = reg.progress >= 0.50 ? bestVpIdeology(g, seat, opts, false) : null;
        String own = Politics.factionIdeology(g.players.get(seat));
        if (pick == null) pick = opts.contains(own) ? own : opts.get(0);
        return Cmd.of(pv.cmd(), pick).labeled("legacy disk in " + pick);
    }

    private Cmd politicsRepresent(GameState g, int seat, Pendings.View pv, Regime reg, Reservations res) {
        int freeCubes = Politics.cubesFree(g, seat);
        int needed = Math.max(res.reservedCubes(), Math.max(0, 5 - reg.factoryCount)) + 1;
        boolean place = freeCubes >= Math.max(cfg.minFreeCubesForDelegate, needed) && pv.options().size() > 1;
        return Cmd.of(pv.cmd(), place, null).labeled(place ? "place delegate with surplus cube" : "save cube for Factory");
    }

    private Cmd contractDelegates(GameState g, int seat, Pendings.View pv, Regime reg, Reservations res) {
        int freeCubes = Politics.cubesFree(g, seat);
        int needed = Math.max(res.reservedCubes(), Math.max(0, 5 - reg.factoryCount)) + 2;
        String own = Politics.factionIdeology(g.players.get(seat));
        boolean ok = freeCubes >= Math.max(cfg.minFreeCubesForDelegate, needed) && strings(pv).contains(own);
        return Cmd.of(pv.cmd(), ok ? own : null).labeled(ok ? "place contract delegates" : "preserve cubes for factories");
    }

    private Cmd politicsBaton(GameState g, int seat, Pendings.View pv) {
        int pick = -1, lowest = Integer.MAX_VALUE;
        for (List<Object> o : pv.options()) {
            int pi = ((Number) o.get(0)).intValue();
            int vp = Events.score(g, pi).total;
            if (pi != seat && vp < lowest) { lowest = vp; pick = pi; }
        }
        if (pick < 0) pick = ((Number) pv.options().get(0).get(0)).intValue();
        return Cmd.of(pv.cmd(), pick).labeled("pass baton to lowest-scoring rival");
    }

    private Cmd colonistQueue(Pendings.View pv, Regime reg) {
        List<String> opts = strings(pv);
        String prefer = "space".equals(reg.colonistTrack) && opts.contains("space") ? "space"
                : opts.contains("earth") ? "earth" : opts.get(0);
        return Cmd.of(pv.cmd(), prefer).labeled("exomigrate from " + prefer + " queue");
    }

    private Cmd futureGrant(GameState g, Pendings.View pv, ShadowPrices sp) {
        List<String> opts = strings(pv);
        String bestDeck = opts.get(0);
        double bestVal = -1e9;
        for (String deck : opts) {
            List<String> stack = g.decks.get(deck);
            if (stack == null || stack.isEmpty()) continue;
            double v = sp.cardUtility(stack.get(0));
            if (v > bestVal) { bestVal = v; bestDeck = deck; }
        }
        return Cmd.of(pv.cmd(), bestDeck).labeled("free research from " + bestDeck);
    }

    private Cmd politicsMartial(GameState g, int seat, Pendings.View pv) {
        List<String> opts = strings(pv);
        String best = null;
        int bestScore = Integer.MIN_VALUE;
        for (String opt : opts) {
            int colon = opt.indexOf(':');
            if (colon <= 0) continue;
            int rival = Integer.parseInt(opt.substring(colon + 1));
            if (rival == seat || rival < 0 || rival >= g.players.size()) continue;
            int sc = Events.score(g, rival).total;
            if (sc > bestScore) { bestScore = sc; best = opt; }
        }
        if (best != null) return Cmd.of(pv.cmd(), best).labeled("martial law against leader");
        return Cmd.of(pv.cmd(), (Object) null).labeled("decline martial law");
    }

    private Cmd politicsInsure(GameState g, int seat, Pendings.View pv) {
        boolean can = false;
        for (List<Object> o : pv.options()) if (!o.isEmpty() && Boolean.TRUE.equals(o.get(0))) { can = true; break; }
        if (!can) return Cmd.of(pv.cmd(), false).labeled("cannot insure");
        Player p = g.players.get(seat);
        if (p.aquas < 2 && g.war == null) return Cmd.of(pv.cmd(), false).labeled("insufficient Aquas to insure");
        if (g.assembly != null && g.assembly.pad != null) {
            for (Assembly.PadLoss loss : g.assembly.pad) {
                if (loss.pi == seat && loss.mass >= 2) {
                    return Cmd.of(pv.cmd(), true).labeled("insure pad loss");
                }
            }
        }
        return Cmd.of(pv.cmd(), false).labeled("decline insurance");
    }

    private Cmd fallback(Pendings.View pv) {
        List<Object> first = pv.options().get(0);
        return new Cmd(pv.cmd(), Json.GSON.toJsonTree(first).getAsJsonArray(), "fallback valid option", null);
    }

    private static List<String> strings(Pendings.View pv) {
        List<String> out = new ArrayList<>();
        for (List<Object> o : pv.options()) {
            if (!o.isEmpty() && o.get(0) != null) out.add(String.valueOf(o.get(0)));
        }
        return out;
    }

    private static String bestVpIdeology(GameState g, int seat, List<String> opts, boolean avoidHonor) {
        if (opts == null || opts.isEmpty() || g.assembly == null) return null;
        int n = g.players.size();
        int[] factories = new int[n], claims = new int[n], colonies = new int[n];
        for (String id : StateOps.siteIds(g)) {
            Site s = g.sites.get(id);
            if (s == null || s.claim == null) continue;
            int owner = s.claim;
            claims[owner]++;
            if (s.factory) factories[owner]++;
            if (s.colony) colonies[owner]++;
        }
        String best = null;
        int bestMargin = Integer.MIN_VALUE;
        for (String id : opts) {
            if (avoidHonor && "honor".equals(id)) continue;
            int myVp = lawVpFor(g, seat, id, factories[seat], claims[seat], colonies[seat]);
            int maxRival = 0;
            for (int pi = 0; pi < n; pi++) {
                if (pi == seat) continue;
                maxRival = Math.max(maxRival, lawVpFor(g, pi, id, factories[pi], claims[pi], colonies[pi]));
            }
            int margin = myVp - maxRival;
            if (margin > bestMargin || (margin == bestMargin && id.equals(g.assembly.law))) {
                bestMargin = margin;
                best = id;
            }
        }
        return best;
    }

    private static int lawVpFor(GameState g, int pi, String law, int factories, int claims, int colonies) {
        Player p = g.players.get(pi);
        return switch (law) {
            case "freedom" -> factories + MobileFactory.tokenCubes(g, p);
            case "honor" -> Politics.gloryChits(g, pi);
            case "unity" -> Politics.withDelegate(g, pi).size();
            case "authority" -> claims;
            case "equality" -> {
                int domes = colonies;
                if (StateOps.hasModule(g, "m2")) {
                    for (String bk : BernalStack.KEYS) if (BernalStack.isAnchored(p.stacks.get(bk))) domes++;
                }
                yield domes;
            }
            case "individuality" -> Politics.hazardLanderTokens(g, pi);
            default -> 0;
        };
    }
}
