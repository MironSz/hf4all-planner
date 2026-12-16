package com.hf4all.game.bot;

import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.CardStats;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Layer-1 marginal auction valuator:
 * {@code V(C, b) = V_self(C) + V_option(C) - Penalty_liquidity(b)},
 * respecting the configured hard bid caps while damping speculative late-game buys
 * and boosting synergies with cards already held in Hand or on the map.
 */
final class AuctionValuator {

    private final BotParams params;

    AuctionValuator(BotParams params) {
        this.params = params;
    }

    /**
     * Maximum Aqua bid the bot is willing to place for {@code cardId} from {@code deck},
     * or {@code -1} when the card is unwanted.
     */
    int maxBid(GameState g, int seat, String cardId, String deck, boolean mine, OutOfTurn.Advisor advisor) {
        boolean wanted = advisor.wantsCard(g, cardId, deck);
        double rawVal = advisor.cardValue(g, cardId);
        if (!wanted && rawVal <= 0.0) return -1;

        Player p = g.players.get(seat);
        boolean hasHome = BernalStack.hasHome(p);
        int freeAquas = Math.max(0, advisor.freeAquas(g, seat));
        int yearsLeft = Currency.yearsLeft(g);
        int hardCap = OutOfTurn.bidCap(params, mine, hasHome, freeAquas, yearsLeft);

        double damper = PhaseManager.auctionDamper(g);
        double vSelf = Math.max(rawVal, wanted ? 1.0 : 0.0) * damper;
        double vOption = optionValue(g, seat, p, cardId, deck, hasHome) * damper;
        double totalV = vSelf + vOption;

        // Measure marginal liquidity penalty against an unfaded curve so late-game low-value cards do not overbid.
        Currency.Purse purse = Currency.purse(params, freeAquas, hasHome);
        double aquaPenaltyScale = 0.30;
        int bestBid = 0;
        for (int b = 1; b <= hardCap && b <= p.aquas; b++) {
            double penalty = aquaPenaltyScale * purse.cost(b);
            if (totalV >= penalty) bestBid = b;
            else break;
        }
        return bestBid;
    }

    /** Immediate option / synergy value of {@code cardId} for the player's current setup. */
    private double optionValue(GameState g, int seat, Player p, String cardId, String deck, boolean hasHome) {
        double bonus = 0.0;
        MilestoneManager.Snapshot ms = MilestoneManager.evaluate(g, seat);
        int ownedBernals = countOwnedDeck(p, "bernal");
        if ("bernal".equals(deck)) {
            if ((!hasHome && ownedBernals >= 1) || ownedBernals >= 2) return 0.0;
            if (!hasHome) bonus += 1.5;
            if (!BernalStack.freeFigures(p).isEmpty() && ms.firstFactory()) bonus += 2.0;
        }
        if ("freighter".equals(deck) && ms.firstFactory() && p.stacks.freighter == null && countOwnedDeck(p, "freighter") == 0) {
            bonus += 1.8;
        }
        if ("gw".equals(deck) && ms.firstFactory() && !ms.endgame() && countOwnedDeck(p, "gw") == 0) {
            bonus += 2.4;
        }

        // Extra bonus if the card's Black-Side can be ET-produced at one of our existing factories
        for (String id : StateOps.siteIds(g)) {
            Site s = g.sites.get(id);
            if (s != null && s.factory && s.claim != null && s.claim == seat && Operations.etMatches(g, p, id, cardId)) {
                bonus += "gw".equals(deck) ? 1.0 : 0.8;
                break;
            }
        }

        CardDb.CardDef def = GameData.get().cards.def(cardId);
        if (def == null) return bonus;
        Set<String> needed = neededSupportTags(p);
        CardStats front = Cards.sideStats(cardId, def.frontKey());
        if (front != null && front.prov != null) {
            if (matchesSupport(front.prov.gen, needed)) bonus += 0.8;
            if (matchesSupport(front.prov.reactor, needed)) bonus += 0.8;
        }
        if (def.b != null) {
            CardStats back = Cards.sideStats(cardId, "b");
            if (back != null && back.prov != null) {
                if (matchesSupport(back.prov.gen, needed)) bonus += 0.5;
                if (matchesSupport(back.prov.reactor, needed)) bonus += 0.5;
            }
        }
        if ("radiator".equals(deck) && needsRadiator(p)) {
            bonus += 0.8;
        }
        return bonus;
    }

    private static boolean matchesSupport(List<String> provided, Set<String> needed) {
        if (provided == null || needed.isEmpty()) return false;
        for (String tag : provided) if (needed.contains(tag)) return true;
        return false;
    }

    private static Set<String> neededSupportTags(Player p) {
        Set<String> needed = new HashSet<>();
        for (String id : p.hand) {
            CardDb.CardDef d = GameData.get().cards.def(id);
            if (d == null) continue;
            addReqs(Cards.sideStats(id, d.frontKey()), needed);
            if (d.b != null && ("gw".equals(GameData.get().cards.deckOf(id)) || "thruster".equals(GameData.get().cards.deckOf(id)))) {
                addReqs(Cards.sideStats(id, "b"), needed);
            }
            if (d.p != null && "gw".equals(GameData.get().cards.deckOf(id))) {
                addReqs(Cards.sideStats(id, "p"), needed);
            }
        }
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null) continue;
            for (CardInst c : s.cards) {
                if (c.crew != null) continue;
                addReqs(Cards.stats(c), needed);
                if (com.hf4all.game.engine.Isotope.isGw(c) && "b".equals(c.side)) {
                    addReqs(Cards.sideStats(c.id, "p"), needed);
                }
            }
        }
        return needed;
    }

    private static boolean hasTherms(CardStats st) {
        return st != null && st.req != null && st.req.therms != null && st.req.therms > 0;
    }

    private static boolean needsRadiator(Player p) {
        for (String id : p.hand) {
            CardDb.CardDef d = GameData.get().cards.def(id);
            if (d == null) continue;
            if (hasTherms(Cards.sideStats(id, d.frontKey()))) return true;
            if ("gw".equals(GameData.get().cards.deckOf(id)) && d.p != null && hasTherms(Cards.sideStats(id, "p"))) return true;
        }
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null) continue;
            for (CardInst c : s.cards) {
                if (c.crew != null) continue;
                if (hasTherms(Cards.stats(c))) return true;
                if (com.hf4all.game.engine.Isotope.isGw(c) && "b".equals(c.side) && hasTherms(Cards.sideStats(c.id, "p"))) return true;
            }
        }
        return false;
    }

    private static int countOwnedDeck(Player p, String deck) {
        int c = 0;
        for (String id : p.hand) if (deck.equals(GameData.get().cards.deckOf(id))) c++;
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null) continue;
            for (CardInst ci : s.cards) if (ci.crew == null && deck.equals(GameData.get().cards.deckOf(ci.id))) c++;
        }
        return c;
    }

    private static void addReqs(CardStats st, Set<String> out) {
        if (st == null || st.req == null) return;
        if (st.req.gen != null) out.addAll(st.req.gen);
        if (st.req.reactor != null) out.addAll(st.req.reactor);
    }
}
