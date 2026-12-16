package com.hf4all.game.bot;

import com.hf4all.game.api.Pendings;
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
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;

/**
 * The decisions a player makes outside the flow of their Turn (layer 4): research and contract auctions (their own and
 * rivals'), the choices events and politics open, and offers from other players. Rule tables with thresholds from the
 * parameters; every answer is one of the valid commands the view lists, so the engine always accepts it.
 */
final class OutOfTurn {

    private final BotParams params;
    private final AuctionValuator auctionValuator;

    OutOfTurn(BotParams params) {
        this.params = params;
        this.auctionValuator = new AuctionValuator(params);
    }

    /** What the decision tables ask the bot that owns them: its goals' or projects' wishes (implemented by {@link Bot} and {@link GoalBot}). */
    interface Advisor {
        /** Is this card (seen in a research auction) wanted? */
        boolean wantsCard(GameState g, String cardId, String deck);

        /** The Ideology whose Law the bot would like active. */
        String wantedIdeology(GameState g);

        /** How much the bot values keeping this Hand card (0 = spare). */
        double cardValue(GameState g, String cardId);

        /** The value Budget Cuts read: the least valued card goes (default: {@link #cardValue}). */
        default double budgetCutValue(GameState g, String cardId) { return cardValue(g, cardId); }

        /** Does the seat hold a contract already (its timepiece is busy)? */
        boolean timepieceBusy(GameState g, int seat);

        /** Price a contract seen in an auction for this seat. */
        ContractEvaluator.Eval contractEval(GameState g, String cardId, String side, int maxYears);

        /** The Aquas of {@code seat} no goal asked for (change 177; default: all of them). */
        default int freeAquas(GameState g, int seat) { return g.players.get(seat).aquas; }
    }

    /** An offer from another player (a deal at the table). Stage 1 rejects every offer. */
    record Offer(int from, String text) {}

    boolean acceptOffer(GameState g, int seat, Offer offer) { return false; }

    /** The command that answers the open decision for {@code seat}; always one of the view's valid choices. */
    Cmd decide(GameState g, int seat, Pendings.View pv, Advisor bot, List<DecisionLog.Candidate> why) {
        Player p = g.players.get(seat);
        String type = pv.type();
        switch (type) {
            case "auction" -> { return researchAuction(g, seat, pv, bot, why); }
            case "contractAuction" -> { return contractAuction(g, seat, pv, bot, why); }
            case "budgetCuts" -> {
                int best = -1;
                double bestValue = Double.MAX_VALUE;
                for (List<Object> o : pv.options()) {
                    int idx = ((Number) o.get(0)).intValue();
                    double v = bot.budgetCutValue(g, p.hand.get(idx));
                    why.add(new DecisionLog.Candidate(p.hand.get(idx), v, "hand " + idx));
                    if (v < bestValue) { bestValue = v; best = idx; }
                }
                return Cmd.of(pv.cmd(), best).labeled("discard the least valuable card");
            }
            case "contractLate" -> {
                int max = 0;
                for (List<Object> o : pv.options()) max = Math.max(max, ((Number) o.get(0)).intValue());
                why.add(new DecisionLog.Candidate("pay " + max, max, "paying off frees the timepiece; paying less defaults"));
                return Cmd.of(pv.cmd(), max).labeled("pay the late fee");
            }
            case "politicsTally" -> {
                String want = bot.wantedIdeology(g);
                List<String> opts = strings(pv);
                boolean glory = Politics.gloryChits(g, seat) > 0;
                String own = Politics.factionIdeology(p);
                String pick = PhaseManager.progress(g) >= 0.60 ? bestVpIdeology(g, seat, opts, !glory) : null;
                if (pick == null) {
                    if (opts.contains(want) && !("honor".equals(want) && !glory)) pick = want;
                    else if (opts.contains(own) && !("honor".equals(own) && !glory)) pick = own;
                    else if (opts.contains(g.assembly.law) && !("honor".equals(g.assembly.law) && !glory)) pick = g.assembly.law;
                    else if (opts.contains("unity")) pick = "unity";
                    else { for (String o : opts) if (!"honor".equals(o) || glory) { pick = o; break; } }
                }
                if (pick == null) pick = opts.get(0);
                for (String o : opts) why.add(new DecisionLog.Candidate(o, o.equals(pick) ? 1 : 0, o.equals(want) ? "wanted (opens a contract deck)" : "honor".equals(o) && !glory ? "Paleoconservative: Fundraise pays nothing" : ""));
                return Cmd.of(pv.cmd(), pick).labeled("move the Active Law");
            }
            case "politicsLegacy" -> {
                String want = Politics.factionIdeology(p);
                List<String> opts = strings(pv);
                String pick = PhaseManager.progress(g) >= 0.60 ? bestVpIdeology(g, seat, opts, false) : null;
                if (pick == null) pick = opts.contains(want) ? want : opts.get(0);
                return Cmd.of(pv.cmd(), pick).labeled("legacy disk into the faction Ideology");
            }
            case "politicsRepresent" -> {
                boolean place = Politics.cubesFree(g, seat) >= params.politics.minFreeCubesForDelegate && pv.options().size() > 1;
                return Cmd.of(pv.cmd(), place, null).labeled(place ? "place a delegate" : "keep the cube for a Factory");
            }
            case "politicsBaton" -> {
                int pick = -1, lowest = Integer.MAX_VALUE;
                for (List<Object> o : pv.options()) {
                    int pi = ((Number) o.get(0)).intValue();
                    int vp = Events.score(g, pi).total + (pi == seat ? 0 : 0);
                    if (pi != seat && vp < lowest) { lowest = vp; pick = pi; }
                }
                if (pick < 0) pick = ((Number) pv.options().get(0).get(0)).intValue();
                return Cmd.of(pv.cmd(), pick).labeled("baton to the lowest-scoring rival");
            }
            case "contractDelegates" -> {
                String want = Politics.factionIdeology(p);
                boolean ok = Politics.cubesFree(g, seat) >= params.politics.minFreeCubesForDelegate && strings(pv).contains(want);
                return Cmd.of(pv.cmd(), ok ? want : null).labeled(ok ? "delegates into the faction Ideology" : "no delegates (cubes kept)");
            }
            case "colonistQueue" -> {
                List<String> opts = strings(pv);
                return Cmd.of(pv.cmd(), opts.contains("earth") ? "earth" : opts.get(0)).labeled("earthborn queue");
            }
            case "futureGrant" -> {
                List<String> opts = strings(pv);
                String pick = opts.contains("thruster") ? "thruster" : opts.get(0);
                return Cmd.of(pv.cmd(), pick).labeled("free research");
            }
            case "politicsMartial" -> {
                String bestTarget = bestMartialTarget(g, seat, strings(pv));
                if (bestTarget != null) return Cmd.of(pv.cmd(), bestTarget).labeled("martial law against the leader's delegate");
                return Cmd.of(pv.cmd(), (Object) null).labeled("decline");
            }
            case "starshipPassenger" -> { return Cmd.of(pv.cmd(), (Object) null).labeled("decline"); }
            case "politicsInsure" -> {
                boolean insure = shouldInsurePadLoss(g, seat, pv, bot);
                return Cmd.of(pv.cmd(), insure).labeled(insure ? "insure valuable pad-explosion loss" : "decline");
            }
            case "contractInsure", "colonistFreeze", "regimeChange", "contractSwap", "contractColonyTax", "contractChipjack" -> {
                return Cmd.of(pv.cmd(), false).labeled("decline");
            }
            default -> {
                List<Object> first = pv.options().get(0);
                return new Cmd(pv.cmd(), com.hf4all.game.util.Json.GSON.toJsonTree(first).getAsJsonArray(), "first valid option", null);
            }
        }
    }

    private static List<String> strings(Pendings.View pv) {
        List<String> out = new ArrayList<>();
        for (List<Object> o : pv.options()) if (!o.isEmpty() && o.get(0) != null) out.add(String.valueOf(o.get(0)));
        return out;
    }

    /** Picks the ideology from {@code opts} maximizing {@code myLawVp - maxRivalLawVp} without mutating state. */
    private static String bestVpIdeology(GameState g, int seat, List<String> opts, boolean avoidHonorWithoutGlory) {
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
            if (avoidHonorWithoutGlory && "honor".equals(id)) continue;
            int myVp = lawVpFor(g, seat, id, factories[seat], claims[seat], colonies[seat]);
            int maxRival = 0;
            for (int pi = 0; pi < n; pi++) {
                if (pi == seat) continue;
                int rv = lawVpFor(g, pi, id, factories[pi], claims[pi], colonies[pi]);
                if (rv > maxRival) maxRival = rv;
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

    /** Picks an opponent delegate ("ideology:player") targeting the highest-scoring rival. */
    private static String bestMartialTarget(GameState g, int seat, List<String> opts) {
        if (opts == null || opts.isEmpty()) return null;
        int[] totals = new int[g.players.size()];
        for (int i = 0; i < g.players.size(); i++) totals[i] = Events.score(g, i).total;
        String best = null;
        int bestScore = Integer.MIN_VALUE;
        for (String opt : opts) {
            int colon = opt.indexOf(':');
            if (colon <= 0) continue;
            String ideo = opt.substring(0, colon);
            int rival = Integer.parseInt(opt.substring(colon + 1));
            if (rival == seat || rival < 0 || rival >= totals.length) continue;
            int priority = totals[rival] * 10
                    + (g.assembly != null && ideo.equals(g.assembly.law) ? 3 : 0)
                    + (ideo.equals(Politics.factionIdeology(g.players.get(rival))) ? 2 : 0);
            if (priority > bestScore) {
                bestScore = priority;
                best = opt;
            }
        }
        return best;
    }

    /** Insures a pad explosion loss when allowed and the lost card has Mass >= 2 or high strategic value. */
    private static boolean shouldInsurePadLoss(GameState g, int seat, Pendings.View pv, Advisor bot) {
        boolean canInsure = false;
        for (List<Object> o : pv.options()) {
            if (!o.isEmpty() && Boolean.TRUE.equals(o.get(0))) { canInsure = true; break; }
        }
        if (!canInsure) return false;
        Player p = g.players.get(seat);
        if (p.aquas < 2 && g.war == null) return false;
        if (g.assembly == null || g.assembly.pad == null) return false;
        for (Assembly.PadLoss loss : g.assembly.pad) {
            if (loss.pi != seat) continue;
            if (loss.mass >= 2) return true;
            if (loss.ref != null) {
                int colon = loss.ref.indexOf(':');
                if (colon > 0) {
                    String sk = loss.ref.substring(0, colon);
                    int idx = Integer.parseInt(loss.ref.substring(colon + 1));
                    Stack st = p.stacks.get(sk);
                    if (st != null && idx >= 0 && idx < st.cards.size()) {
                        if (bot.cardValue(g, st.cards.get(idx).id) >= 1.5) return true;
                    }
                }
            }
        }
        return false;
    }

    /* ---------------------------------------------------------------- research auction (I2) */

    private Cmd researchAuction(GameState g, int seat, Pendings.View pv, Advisor bot, List<DecisionLog.Candidate> why) {
        Pendings.AuctionView a = pv.auction();
        if (a.tied() != null) { // the initiator breaks a tie: themselves when tied, else the lowest-scoring rival
            int pick = a.tied().contains(seat) ? seat : a.tied().get(0);
            for (int pi : a.tied()) if (pi != seat && pick != seat && Events.score(g, pi).total < Events.score(g, pick).total) pick = pi;
            return Cmd.of(pv.cmd(), pick).labeled("tie: choose the winner");
        }
        boolean mine = a.initiator() == seat;
        int cap = auctionValuator.maxBid(g, seat, a.card(), a.deck(), mine, bot);
        boolean wanted = cap >= 0;
        Integer myBid = a.bids() == null ? null : a.bids().get(String.valueOf(seat));
        int high = a.best();
        why.add(new DecisionLog.Candidate(GameData.get().cards.def(a.card()).front().name, wanted ? 1 : 0, (mine ? "own" : "rival") + " auction, high " + high + ", cap " + cap));
        if (high < 0) return Cmd.of("ops.bid", 0).labeled("open at 0"); // the initiator opens
        if (myBid != null && myBid == high) return Cmd.of("ops.bid", high).labeled("hold");
        // The initiator wins a tie it is in unless a tied rival is the Marketeer (I2, Operations.resolveAuction): matching is enough,
        // a raise only pays one Aqua more (change 150; seeds 131/139 fix135: every own auction a rival bid 1 on went for 2).
        boolean marketeer = false;
        for (int pi = 0; pi < g.players.size(); pi++) if (pi != seat && com.hf4all.game.engine.StateOps.privilegeActive(g, g.players.get(pi), "marketeer")) marketeer = true;
        int raise = mine && !marketeer ? high : high + 1;
        if (wanted && raise <= cap && raise <= a.maxBid() && raise >= a.minBid()) return Cmd.of("ops.bid", raise).labeled(raise == high ? "match: the initiator wins the tie" : "raise for a wanted card");
        return Cmd.of("ops.pass").labeled(wanted ? "too dear" : "not wanted");
    }

    private static Player p(GameState g, int seat) { return g.players.get(seat); }

    /**
     * Change 177 (economy-01): the most a wanted card is bid. {@code research.maxBidOwn} / {@code maxBidRival}, and with a Home Bernal and a free
     * purse above {@code aquas.high} that plus {@code richBidShare x} the free Aquas above it, divided by the endgame fade, up to {@code maxBidRich}
     * and never above the free purse. Loop games (26, bot-loop 8ac4803): 1774 bids, every one 0 or 1, while 41 Aquas per seat went unspent at the
     * end; a rival's GW or key thruster went for 2.
     */
    static int bidCap(BotParams params, boolean mine, boolean home, int free, int yearsLeft) {
        int cap = mine ? params.research.maxBidOwn : params.research.maxBidRival;
        int high = params.aquas.high(home);
        if (!home || free <= high) return cap;
        double extra = params.research.richBidShare * (free - high) / Currency.fade(params, yearsLeft);
        int rich = Math.min(params.research.maxBidRich, cap + (int) Math.floor(extra));
        return Math.max(cap, Math.min(rich, free));
    }

    /* ---------------------------------------------------------------- contract auction (4B3): the lowest bid in years wins */

    private Cmd contractAuction(GameState g, int seat, Pendings.View pv, Advisor bot, List<DecisionLog.Candidate> why) {
        Pendings.AuctionView a = pv.auction();
        if (a.tied() != null) {
            int pick = a.tied().contains(seat) ? seat : a.tied().get(0);
            return Cmd.of(pv.cmd(), pick).labeled("tie: choose the winner");
        }
        String side = Contracts.deckSide(g, a.deck(), a.card());
        ContractEvaluator.Eval ev = bot.contractEval(g, a.card(), side, a.best());
        Integer myBid = a.bids() == null ? null : a.bids().get(String.valueOf(seat));
        int low = a.best();
        why.add(new DecisionLog.Candidate(ev.name(), ev.utility(), ev.summary() + " low " + low));
        if (myBid != null && myBid == low) {
            // We hold the lowest bid: hold it (a contract bid is a promise, so only with a route).
            if (ev.ok() && low >= ev.safeDeadline()) return Cmd.of("contracts.bid", low).labeled("hold").withEvidence(ev);
            if (a.initiator() == seat && a.order().size() == 1) return Cmd.of("contracts.pass").labeled("alone and unroutable: give up");
            return Cmd.of("contracts.pass").labeled("no safe route: drop out");
        }
        int under = low - 1;
        if (ev.ok() && under >= ev.safeDeadline() && under >= a.minBid() && !bot.timepieceBusy(g, seat)) {
            return Cmd.of("contracts.bid", under).labeled("under-bid within the safe deadline " + ev.safeDeadline()).withEvidence(ev);
        }
        return Cmd.of("contracts.pass").labeled(ev.ok() ? "cannot go below " + ev.safeDeadline() : "not routable");
    }
}
