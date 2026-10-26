package com.hf4all.game.api;

import com.hf4all.game.engine.Colonists;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.Events;
import com.hf4all.game.engine.OpenAuction;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.Politics;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Pending;
import com.hf4all.game.model.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The open decision ({@code GameState.pending}) as an API client needs it: who must act (the seat), the command that resolves it, what its arguments mean and
 * the argument lists that are valid right now ({@code options}; each is a complete {@code args} array for {@code cmd}). A client that cannot (or does not want
 * to) understand a decision can always send {@code options[0]}. For the decisions that take free-form numbers (bids) the options hold the safe minimum and
 * {@code args} says how to build others.
 */
public final class Pendings {

    private Pendings() {}

    /**
     * {@code seat}: the player who must decide; {@code cmd}: the main resolving command, {@code args}: the meaning of its arguments, {@code options}: valid argument
     * lists for it (never empty); {@code choices}: every valid command with its arguments (the options as commands, plus the alternatives such as {@code ops.pass});
     * {@code auction}: the state of an open auction (null for other decisions).
     */
    public record View(String type, int seat, String cmd, String args, List<List<Object>> options, List<Choice> choices, AuctionView auction, String note) {}

    /** One complete command an API client may send now. */
    public record Choice(String cmd, List<Object> args) {}

    /**
     * An open auction: the lot, the initiator, the bidders in turn order, their bids, who passed, the best bid ({@code lowestWins}: a contract's years, else
     * Aquas), whose bid it is ({@code turn}) with the legal range {@code minBid..maxBid} ({@code maxBid < minBid}: only pass), and the tied players once the
     * initiator must choose the winner.
     */
    public record AuctionView(String card, String deck, int initiator, boolean lowestWins, List<Integer> order, java.util.Map<String, Integer> bids, List<Integer> passed,
                              int best, Integer turn, int minBid, int maxBid, List<Integer> tied) {}

    /** The player whose decision is next: the open decision's deciding player, else the player whose Turn it is. */
    public static int seat(GameState g) {
        Pending pd = g.pending;
        if (pd == null) return g.current;
        if (OpenAuction.isAuction(pd) && pd.initiator != null) {
            Pending v = OpenAuction.view(g);
            if (v.tied != null || v.turn == null) return pd.initiator;
            return v.turn;
        }
        if (pd.queue != null && !pd.queue.isEmpty()) return pd.queue.get(0);
        return g.current;
    }

    private static List<Object> a(Object... xs) { return new ArrayList<>(Arrays.asList(xs)); }

    public static View of(GameState g) {
        Pending pd = g.pending;
        if (pd == null) return null;
        int seat = seat(g);
        Player p = g.players.get(seat);
        List<List<Object>> o = new ArrayList<>();
        List<Choice> extra = new ArrayList<>();
        AuctionView auction = null;
        String cmd, args, note = null;
        switch (pd.type) {
            case "auction", "contractAuction" -> {
                boolean con = "contractAuction".equals(pd.type);
                String pre = con ? "contracts." : "ops.";
                Pending av = OpenAuction.view(g);
                int[] lim = OpenAuction.limits(g, av);
                auction = new AuctionView(pd.card, pd.deck, pd.initiator, con, av.order, av.bids, av.passed, av.high, av.tied != null ? null : av.turn, lim[0], lim[1], av.tied);
                if (av.tied != null) {
                    cmd = pre + "chooseWinner";
                    args = "[playerIndex]: the initiator names the winner among the tied players";
                    for (int pi : av.tied) o.add(a(pi));
                } else {
                    cmd = pre + "bid";
                    args = con ? "[years]: lower the lowest bid (" + lim[0] + " .. " + (lim[1] - 1) + "), or match / hold it (" + lim[1] + "); the lowest bid wins (4B3f)"
                            : "[aquas]: " + (av.high < 0 ? "open the auction (" + lim[0] + " .. " + lim[1] + ")" : "raise (" + (av.high + 1) + " .. " + lim[1] + ") or match / hold the high bid (" + av.high + ")");
                    // Every legal bid (a contract: from holding the lowest bid down to 0; research: from the minimum up to the bidder's funds).
                    if (con) for (int b = lim[1]; b >= lim[0]; b--) o.add(a(b));
                    else for (int b = lim[0]; b <= lim[1]; b++) o.add(a(b));
                    boolean opening = !con && av.high < 0;
                    if (!opening) extra.add(new Choice(pre + "pass", a()));
                    if (o.isEmpty() && !opening) { cmd = pre + "pass"; args = "[]: drop out of the auction"; o.add(a()); extra.clear(); }
                }
                note = (con ? "Contract auction for " : "Research auction for ") + pd.card + ": each seat bids in turn with " + pre + "bid / " + pre + "pass (hot-seat play may instead resolve it at once with " + pre + "resolveAuction, without a seat).";
            }
            case "budgetCuts" -> {
                cmd = "events.resolveBudgetCut";
                args = "[handIdx]: the Hand card (not a contract) the player discards";
                for (int i = 0; i < p.hand.size(); i++) if (!Contracts.isContract(p.hand.get(i))) o.add(a(i));
            }
            case "glitchEvent" -> { cmd = "events.resolveGlitch"; args = "[stackKey]"; for (String s : pd.stacks) o.add(a(s)); }
            case "padExplosion" -> { cmd = "events.resolvePadExplosion"; args = "[\"stack:index\"]"; for (String s : pd.cards) o.add(a(s)); }
            case "freighterDecom" -> {
                cmd = "events.resolveFreighterDecom";
                args = "[choice]: a small cube key the big cube replaces, or \"hand\" to return the Freighter card to the Hand";
                for (String s : pd.stacks) o.add(a(s));
                o.add(a("hand"));
            }
            case "politicsTally" -> { cmd = "politics.resolveTally"; args = "[ideology]: where the Active Law moves"; for (String s : pd.stacks) o.add(a(s)); }
            case "politicsRepresent" -> {
                cmd = "politics.resolveRepresentation";
                args = "[place, discard]: place = put a cube as a delegate into " + pd.stacks.get(0) + "; discard = \"delegate:IDEOLOGY\" / \"factory:SITE\" / \"partner:ID\" to free a cube when all 7 are in use, else null";
                o.add(a(false, null));
                if (Politics.cubesFree(g, seat) > 0) o.add(a(true, null));
            }
            case "politicsMartial" -> {
                cmd = "politics.resolveMartial";
                args = "[\"IDEOLOGY:PLAYER\" | null]: the opponent delegate to discard, or null for none";
                o.add(a((Object) null));
                for (String s : pd.stacks) o.add(a(s));
            }
            case "politicsInsure" -> {
                cmd = "politics.resolveInsurance";
                args = "[lobby]: true = pay 1 Aqua and discard a centrist delegate to be repaid the card";
                o.add(a(false));
                if ((g.war != null || p.aquas >= 1) && Politics.count(g, Politics.CENTRIST, seat) > 0) o.add(a(true));
            }
            case "politicsLegacy" -> { cmd = "politics.resolveLegacy"; args = "[ideology]: where the Seniority Disk goes"; for (String s : pd.stacks) o.add(a(s)); }
            case "politicsBaton" -> { cmd = "politics.resolveBaton"; args = "[playerIndex]: the new 1st Player"; for (String s : pd.stacks) o.add(a(Integer.parseInt(s))); }
            case "politicsCubeSwap" -> { cmd = "politics.resolveCubeSwap"; args = "[ref]: the cube to discard (\"delegate:IDEOLOGY\" / \"factory:SITE\")"; for (String s : pd.stacks) o.add(a(s)); }
            case "contractLate" -> {
                cmd = "contracts.resolveLate";
                args = "[aquas]: how much of the late fee to pay now (0 .. " + pd.max + ")";
                o.add(a(0));
                if (pd.max != null && pd.max > 0) o.add(a(pd.max));
            }
            case "contractInsure" -> {
                cmd = "contracts.resolveInsurance";
                args = "[lobby]: true = pay 1 Aqua and discard a centrist delegate so Mishap Insurance pays the first late fee";
                o.add(a(false));
                if ((g.war != null || p.aquas >= 1) && Politics.count(g, Politics.CENTRIST, seat) > 0 && p.contract != null && p.contract.isLate()) o.add(a(true));
            }
            case "contractDelegates" -> {
                cmd = "contracts.resolveDelegates";
                args = "[ideology | null]: the Ideology that gets up to " + pd.amount + " delegates, or null for none";
                o.add(a((Object) null));
                for (String id : Politics.ids()) o.add(a(id));
            }
            case "contractColonyTax" -> {
                cmd = "contracts.resolveColonyTax";
                args = "[payAquas]: true = discard " + pd.amount + " Aquas to keep the Colony, false = discard the Colony";
                o.add(a(false));
                if (p.aquas >= pd.amount) o.add(a(true));
            }
            case "colonistQueue" -> {
                cmd = "colonists.resolveQueue";
                args = "[queue]: \"earth\" or \"space\"";
                for (String q : Colonists.options(g, p)) o.add(a(q));
                if (o.isEmpty()) for (String q : pd.stacks) o.add(a(q));
            }
            case "colonistRobots" -> { cmd = "colonists.resolveRobots"; args = "[cardId]: the Robot to keep"; for (String c : pd.cards) o.add(a(c)); }
            case "colonistFreeze" -> { cmd = "colonists.resolveFreeze"; args = "[discard]: true = send the top card " + pd.cards.get(0) + " to the bottom of the " + pd.stacks.get(0) + " queue first"; o.add(a(false)); o.add(a(true)); }
            case "colonistAge" -> {
                cmd = "colonists.resolveAge";
                args = "[cardId]: the child (a Human) taken from the " + pd.stacks.get(0) + " queue";
                List<String> q = "space".equals(pd.stacks.get(0)) ? g.spaceborn : g.colonists;
                for (String c : q) if (!Colonists.isRobotId(c)) o.add(a(c));
            }
            case "contractChipjack" -> {
                cmd = "contracts.resolveChipjack";
                args = "[payAquas]: true = discard " + pd.amount + " Aquas, false = the Colonist moves to LEO";
                o.add(a(false));
                if (p.aquas >= pd.amount) o.add(a(true));
            }
            case "futureGrant" -> {
                cmd = "futures.resolveGrant";
                args = "[deck]: a patent deck whose top card is taken free";
                for (String d : StateOps.patentDecks(g)) if (g.decks.get(d) != null && !g.decks.get(d).isEmpty() && Operations.limitBlock(p, d) == null) o.add(a(d));
            }
            case "contractSwap" -> { cmd = "contracts.resolveSwap"; args = "[swap]: true = swap the two Bernal cards"; o.add(a(false)); o.add(a(true)); }
            case "contractDiscard" -> {
                cmd = "contracts.resolveDiscard";
                args = "[uid | null]: the Colonist to discard" + (pd.max != null ? " (required)" : ", or null to keep them all");
                for (String s : pd.stacks) o.add(a(s));
                if (pd.max == null) o.add(a((Object) null));
            }
            case "contractWarden" -> { cmd = "contracts.resolveWarden"; args = "[choice]: \"promote\" or \"mobile\""; for (String s : pd.stacks) o.add(a(s)); }
            case "starshipPassenger" -> {
                cmd = "starship.resolvePassenger";
                args = "[uid | null]: the augmented Colonist the player sends aboard, or null to stay behind";
                o.add(a((Object) null));
                for (String s : pd.stacks) o.add(a(s));
            }
            case "regimeChange" -> {
                cmd = "events.resolveRegime";
                args = "[change]: true = change the Event Roll to Inspiration (or cancel an Inspiration) by discarding an authority delegate";
                o.add(a(false));
                if (Events.regimeUsable(g)) o.add(a(true));
            }
            default -> { cmd = null; args = "unknown decision"; }
        }
        if (o.isEmpty() && cmd != null) o.add(a());
        List<Choice> choices = new ArrayList<>();
        if (cmd != null) for (List<Object> x : o) choices.add(new Choice(cmd, x));
        choices.addAll(extra);
        return new View(pd.type, seat, cmd, args, o, choices, auction, note);
    }
}
