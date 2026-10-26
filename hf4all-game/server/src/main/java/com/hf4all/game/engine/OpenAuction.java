package com.hf4all.game.engine;

import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Pending;
import com.hf4all.game.model.Player;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.hf4all.game.engine.RuleError.check;

/**
 * The research auction (I2) and the contract auction (4B3) played seat by seat - for API play, where every player decides for themselves. After
 * {@code startAuction} the eligible bidders act in turn order from the initiator ({@link #bid}, {@link #pass}); the auction ends when every player still in has
 * acted since the last change of the best bid. Passed players drop out. The tie rules are the one-shot resolution's ({@code Operations.resolveAuction},
 * {@code Contracts.resolveAuction}): the initiator wins a tie it is in, the Marketeer always wins, otherwise the initiator chooses ({@link #chooseWinner}).
 *
 * <p>Research: the initiator opens (0 or more Aquas, never more than their funds), then each bidder raises (more than the high bid), matches it, holds a matched
 * high bid, or passes. Contract: the initiator opens at the starting bid automatically; each bidder lowers (fewer years, 0 at least), matches the lowest bid,
 * holds, or passes; the LOWEST bid wins. The state lives in the pending decision ({@code Pending.order / bids / passed / acted / high / turn / tied}); it is
 * created by the first per-seat command, so the hot-seat client, which resolves the same auction in one command, never sees it.
 */
public final class OpenAuction {

    private OpenAuction() {}

    public static boolean isAuction(Pending pd) { return pd != null && ("auction".equals(pd.type) || "contractAuction".equals(pd.type)); }

    private static boolean contract(Pending pd) { return "contractAuction".equals(pd.type); }

    /** The eligible bidders in turn order from the initiator. */
    static List<Integer> eligible(GameState g, Pending pd) {
        List<Integer> order = StateOps.order(g);
        int s = order.indexOf(pd.initiator);
        List<Integer> ring = new ArrayList<>();
        for (int k = 0; k < order.size(); k++) ring.add(order.get((s + k) % order.size()));
        List<Integer> out = new ArrayList<>();
        String side = contract(pd) ? Contracts.deckSide(g, pd.deck, pd.card) : null;
        for (int pi : ring) {
            boolean ok = contract(pd) ? Contracts.bidBlock(g, g.players.get(pi), pd.card, side) == null : Operations.canBid(g, pi, pd.deck);
            if (ok || pi == pd.initiator) out.add(pi);
        }
        return out;
    }

    /** A copy of the pending decision with the open-auction fields filled in as they are before anyone has acted (does not change the game). */
    public static Pending view(GameState g) {
        Pending pd = g.pending;
        if (!isAuction(pd) || pd.order != null) return pd;
        Pending c = new Pending();
        c.type = pd.type; c.deck = pd.deck; c.card = pd.card; c.initiator = pd.initiator; c.amount = pd.amount; c.queue = pd.queue;
        init(g, c);
        return c;
    }

    private static void init(GameState g, Pending pd) {
        pd.order = eligible(g, pd);
        pd.bids = new LinkedHashMap<>();
        pd.passed = new ArrayList<>();
        pd.acted = new ArrayList<>();
        if (contract(pd)) { // the initiator opens at the starting bid
            pd.bids.put(String.valueOf(pd.initiator), pd.amount);
            pd.high = pd.amount;
            pd.acted.add(pd.initiator);
            pd.turn = pd.initiator;
            advance(pd); // alone, the initiator keeps the turn: holding or passing ends the auction
        } else {
            pd.high = -1;
            pd.turn = pd.initiator;
        }
    }

    private static Pending live(GameState g) {
        Pending pd = g.pending;
        check(isAuction(pd), "No auction running.");
        if (pd.order == null) init(g, pd);
        return pd;
    }

    private static List<Integer> active(Pending pd) {
        List<Integer> out = new ArrayList<>();
        for (int pi : pd.order) if (!pd.passed.contains(pi)) out.add(pi);
        return out;
    }

    private static boolean done(Pending pd) {
        if (!contract(pd) && pd.high < 0) return false;
        for (int pi : active(pd)) if (!pd.acted.contains(pi)) return false;
        return true;
    }

    private static void advance(Pending pd) {
        int i = pd.order.indexOf(pd.turn);
        for (int k = 1; k <= pd.order.size(); k++) {
            int pi = pd.order.get((i + k) % pd.order.size());
            if (!pd.passed.contains(pi)) { pd.turn = pi; return; }
        }
    }

    /** The bid limits of the player to act: {min, max} (research: Aquas; contract: years); max < min when they can only pass / hold. */
    public static int[] limits(GameState g, Pending pd) {
        if (pd.turn == null) return new int[] {0, -1};
        Player p = g.players.get(pd.turn);
        Integer mine = pd.bids.get(String.valueOf(pd.turn));
        if (contract(pd)) return new int[] {0, mine != null && mine.equals(pd.high) ? pd.high : pd.high}; // lower to anything from 0, or match / hold the lowest
        int funds = Isobank.funds(g, p);
        return new int[] {pd.high < 0 ? 0 : pd.high, funds}; // research: open at 0+, raise above, or match the high bid
    }

    /** The player to act bids: research Aquas (open, raise, match or hold), contract years (lower, match or hold). */
    public static void bid(GameState g, int amount) {
        Pending pd = live(g);
        check(pd.tied == null, "The bidding is over: the initiator chooses the winner among the tied players.");
        check(pd.turn != null, "The bidding is over.");
        int pi = pd.turn;
        Player p = g.players.get(pi);
        String key = String.valueOf(pi);
        Integer mine = pd.bids.get(key);
        if (contract(pd)) {
            check(amount >= 0, "A bid is 0 years or more.");
            check(amount <= pd.high, "Bid " + pd.high + " years or fewer: the lowest bid wins (4B3f).");
            if (amount < pd.high) {
                pd.bids.put(key, amount);
                pd.high = amount;
                pd.acted = new ArrayList<>(List.of(pi));
                Dice.log(g, p.name + " lowers the bid to " + amount + " year" + (amount == 1 ? "" : "s") + ".", pi, null);
            } else {
                boolean hold = mine != null && mine == amount;
                pd.bids.put(key, amount);
                if (!pd.acted.contains(pi)) pd.acted.add(pi);
                Dice.log(g, p.name + (hold ? " holds at " : " matches ") + amount + " year" + (amount == 1 ? "" : "s") + ".", pi, null);
            }
        } else {
            int funds = Isobank.funds(g, p);
            check(amount >= 0 && amount <= funds, p.name + " cannot bid " + amount + " (funds " + funds + ").");
            if (pd.high < 0) {
                check(pi == pd.initiator, "The initiator opens the auction.");
                pd.bids.put(key, amount);
                pd.high = amount;
                pd.acted = new ArrayList<>(List.of(pi));
                Dice.log(g, p.name + " opens the auction at " + amount + " Aqua" + (amount == 1 ? "" : "s") + ".", pi, null);
            } else if (amount > pd.high) {
                pd.bids.put(key, amount);
                pd.high = amount;
                pd.acted = new ArrayList<>(List.of(pi));
                Dice.log(g, p.name + " raises to " + amount + ".", pi, null);
            } else {
                check(amount == pd.high, "Bid more than " + pd.high + " (raise), exactly " + pd.high + " (match / hold) or pass.");
                boolean hold = mine != null && mine == amount;
                pd.bids.put(key, amount);
                if (hold) { if (!pd.acted.contains(pi)) pd.acted.add(pi); }
                else pd.acted = new ArrayList<>(List.of(pi));
                Dice.log(g, p.name + (hold ? " holds at " : " matches ") + amount + ".", pi, null);
            }
        }
        after(g, pd);
    }

    /** The player to act passes and drops out (not the research opening). */
    public static void pass(GameState g) {
        Pending pd = live(g);
        check(pd.tied == null && pd.turn != null, "The bidding is over.");
        check(contract(pd) || pd.high >= 0, "The initiator must open the auction (0 or more).");
        int pi = pd.turn;
        pd.passed.add(pi);
        if (!pd.acted.contains(pi)) pd.acted.add(pi);
        Dice.log(g, g.players.get(pi).name + " passes.", pi, null);
        after(g, pd);
    }

    private static void after(GameState g, Pending pd) {
        if (!done(pd)) { advance(pd); return; }
        pd.turn = null;
        List<Integer> tied = leaders(pd);
        Integer w = winner(g, pd, tied);
        if (w == null) {
            pd.tied = tied;
            Dice.log(g, "The bids are tied: " + g.players.get(pd.initiator).name + " (initiator) chooses the winner.", pd.initiator, null);
            return;
        }
        resolve(g, pd, w);
    }

    private static List<Integer> leaders(Pending pd) {
        List<Integer> out = new ArrayList<>();
        for (int pi : pd.order) { Integer b = pd.bids.get(String.valueOf(pi)); if (b != null && b.equals(pd.high)) out.add(pi); }
        return out;
    }

    /** The tie rules (I2e, 4B3g): the only leader; the initiator when tied and no other Marketeer is; the one Marketeer; else null (the initiator chooses). */
    private static Integer winner(GameState g, Pending pd, List<Integer> tied) {
        if (tied.size() == 1) return tied.get(0);
        List<Integer> mk = new ArrayList<>();
        for (int k : tied) if (StateOps.privilegeActive(g, g.players.get(k), "marketeer")) mk.add(k);
        if (tied.contains(pd.initiator) && mk.stream().noneMatch(k -> k != pd.initiator.intValue())) return pd.initiator;
        if (mk.size() == 1) return mk.get(0);
        return null;
    }

    /** After a tie the initiator names the winner among the tied players. */
    public static void chooseWinner(GameState g, int pi) {
        Pending pd = live(g);
        check(pd.tied != null, "There is no tie to break.");
        check(pd.tied.contains(pi), "Choose one of the tied players.");
        resolve(g, pd, pi);
    }

    private static void resolve(GameState g, Pending pd, int winner) {
        Map<Integer, Double> bids = new LinkedHashMap<>();
        for (var e : pd.bids.entrySet()) bids.put(Integer.parseInt(e.getKey()), (double) e.getValue());
        if (contract(pd)) Contracts.resolveAuction(g, bids, winner);
        else Operations.resolveAuction(g, bids, winner);
    }
}
