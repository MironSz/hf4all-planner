package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalId;
import com.hf4all.game.bot.goals.leaf.AcquireCardLeaf;
import com.hf4all.game.bot.goals.leaf.AnchorLeaf;
import com.hf4all.game.bot.goals.leaf.AquasLeaf;
import com.hf4all.game.bot.goals.leaf.BoostLeaf;
import com.hf4all.game.bot.goals.leaf.ClaimLeaf;
import com.hf4all.game.bot.goals.leaf.ColonyLeaf;
import com.hf4all.game.bot.goals.leaf.CubesLeaf;
import com.hf4all.game.bot.goals.leaf.DiscardCardLeaf;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.bot.goals.leaf.IndustrializeLeaf;
import com.hf4all.game.bot.goals.leaf.RefuelLeaf;
import com.hf4all.game.bot.goals.leaf.TransferLeaf;
import com.hf4all.game.bot.goals.leaf.WriteOffLeaf;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The boosts the v2 goals give the leaves instead of proposing the actions themselves (BOT-KONCEPCJA-3, section 8, fragment 2):
 * one builder per leaf, the edge's strength from {@code dag.edges} / {@code dag.defaultStrength}, the v2 label as the note.
 * The money asked for goes to {@link AquasLeaf} as a weighted boost with the amount: the money's importance is the booster's.
 */
final class Asks {

    private Asks() {}

    private static Boost ask(Goal from, BotParams params, String to, Map<String, String> args, String label) {
        return Boost.of(GoalId.of(from), to, args, params.dag.strength(from.name(), to), label);
    }

    /** The research of {@code deck}; {@code cycle}: its useless top researched to be sold. */
    static Boost research(Goal from, BotParams params, String deck, boolean cycle, String label) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("deck", deck);
        if (cycle) m.put("cycle", "yes");
        return ask(from, params, AcquireCardLeaf.NAME, m, label);
    }

    /** The research of {@code deck}, worth discarding useless Hand cards for when the Academia limit bars it ({@link AcquireCardLeaf#CLEAR}). */
    static Boost researchClearing(Goal from, BotParams params, String deck, String label) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("deck", deck);
        m.put(AcquireCardLeaf.CLEAR, "yes");
        return ask(from, params, AcquireCardLeaf.NAME, m, label);
    }

    /** The sale of a spare card. */
    static Boost sale(Goal from, BotParams params, String label) { return sale(from, params, DiscardCardLeaf.SPARE, label); }

    /** The sale of card {@code card} (an id, or {@link DiscardCardLeaf#SPARE}). */
    static Boost sale(Goal from, BotParams params, String card, String label) {
        return ask(from, params, DiscardCardLeaf.NAME, Map.of("card", card), label);
    }

    /** The boost of these Hand cards to {@code to} (leo, home, bernal), into stack {@code into} (null: none), {@code reserve} Aquas kept. */
    static Boost boost(Goal from, BotParams params, List<String> cardIds, String to, String into, int reserve, String label) {
        Map<String, String> m = BoostLeaf.args(cardIds, to, into);
        if (reserve > 0) m.put("reserve", String.valueOf(reserve));
        return ask(from, params, BoostLeaf.NAME, m, label);
    }

    /** A flight of stack {@code stack} to {@code to} on the booster's plan ({@code variant}: a second route to the same place, null: none). */
    static Boost flight(Goal from, BotParams params, String stack, String to, String variant, FlightLeaf.Plan plan, String label) {
        Map<String, String> m = FlightLeaf.args(stack, to, null);
        if (variant != null) m.put("route", variant);
        return ask(from, params, FlightLeaf.NAME, m, label).with(plan);
    }

    /** A refuel of stack {@code stack} ({@code extra}: the way, see {@link RefuelLeaf}; empty: the refuels where it stands). */
    static Boost refuel(Goal from, BotParams params, String stack, Map<String, String> extra, String label) {
        Map<String, String> m = new LinkedHashMap<>(extra);
        m.put("stack", stack);
        return ask(from, params, RefuelLeaf.NAME, m, label);
    }

    /** The write-off of stack {@code stack} ({@code withCrew}: and the Crew aboard). */
    static Boost writeOff(Goal from, BotParams params, String stack, boolean withCrew, String why) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("stack", stack);
        if (!withCrew) m.put("cards", "only");
        return ask(from, params, WriteOffLeaf.NAME, m, why);
    }

    /** The write-off of the Crew alone (its Suicide where it stands). */
    /** The write-off of only these cards of stack {@code stack} (decommissioned to the Hand). */
    static Boost writeOffCards(Goal from, BotParams params, String stack, java.util.Collection<Integer> uids, String why) {
        List<String> u = new java.util.ArrayList<>();
        for (Integer x : new java.util.TreeSet<>(uids)) u.add(String.valueOf(x));
        return ask(from, params, WriteOffLeaf.NAME, Map.of("stack", stack, "cards", "only", "uids", String.join(",", u)), why);
    }

    /** Delegates: {@code n} of ours in the Assembly. */
    static Boost delegates(Goal from, BotParams params, int n, String label) {
        return ask(from, params, CubesLeaf.NAME, Map.of("n", String.valueOf(n)), label);
    }

    /** The anchoring of Bernal Stack {@code stack} at {@code at}. */
    static Boost anchor(Goal from, BotParams params, String stack, String at, String label) {
        return ask(from, params, AnchorLeaf.NAME, AnchorLeaf.args(stack, at), label);
    }

    /** A Claim on {@code site} by our stack {@code stack} standing there (its prospect). */
    static Boost claim(Goal from, BotParams params, String stack, String site, String label) {
        return ask(from, params, ClaimLeaf.NAME, ClaimLeaf.args(stack, site), label);
    }

    /** A Factory on {@code site}. */
    static Boost industrialize(Goal from, BotParams params, String site, String label) {
        return ask(from, params, IndustrializeLeaf.NAME, Map.of("site", site), label);
    }

    /** A Colony on our Factory at {@code site}. */
    static Boost colony(Goal from, BotParams params, String site, String label) {
        return ask(from, params, ColonyLeaf.NAME, Map.of("site", site), label);
    }

    /** A Colony on our Factory at {@code site}, by our Crew or a Colonist there or by Homesteading (change 172). */
    static Boost colonyOrHomestead(Goal from, BotParams params, String site, String label) {
        return ask(from, params, ColonyLeaf.NAME, Map.of("site", site, "homestead", "yes"), label);
    }

    /** The Colony on {@code site} founded by a Human Colonist of ours standing there or by Homesteading when {@code homestead} (change 188: never the Crew). */
    static Boost colonistColony(Goal from, BotParams params, String site, boolean homestead, String label) {
        return ask(from, params, ColonyLeaf.NAME, homestead ? Map.of("site", site, "founder", "colonist", "homestead", "yes") : Map.of("site", site, "founder", "colonist"), label);
    }

    /** The Aquas the booster needs in the Bank by year {@code by} ({@code amount}): the money leaf's demand. */
    static Boost aquas(Goal from, BotParams params, int amount, int by, String why) {
        return ask(from, params, AquasLeaf.NAME, Map.of("amount", String.valueOf(amount), "by", String.valueOf(by)), why);
    }

    /**
     * Change 288: a soft ask ({@code hold=soft}) - the Aquas the booster expects to need, counted in the money leaf's demand (its price of a spend)
     * but not in {@link AquasLeaf#free}, so no boost is blocked by it ({@link AquasLeaf#SOFT}).
     */
    static Boost aquasSoft(Goal from, BotParams params, int amount, int by, String why) {
        return ask(from, params, AquasLeaf.NAME, Map.of("amount", String.valueOf(amount), "by", String.valueOf(by), "hold", AquasLeaf.SOFT), why);
    }

    /* ---------------------------------------------------------------- the capability goals (layer 2, fragment 4) */

    /** The support chain of card {@code card}. */
    static Boost supportChain(Goal from, BotParams params, String card, String label) {
        return ask(from, params, SupportChainGoal.NAME, Map.of("card", card), label);
    }

    /** A Bernal bundle that flies, for Bernal card {@code card}. */
    static Boost bernalKit(Goal from, BotParams params, String card, String label) {
        return ask(from, params, BernalKitGoal.NAME, Map.of("card", card), label);
    }

    /** A factory kit for a Factory of {@code type} ("any"). */
    static Boost factoryKit(Goal from, BotParams params, String type, String label) {
        return ask(from, params, FactoryKitGoal.NAME, Map.of("type", type), label);
    }

    /** A transport ({@link TransportGoal#args}) on the booster's plan. */
    static Boost transport(Goal from, BotParams params, Map<String, String> args, TransportGoal.Plan plan, String label) {
        return ask(from, params, TransportGoal.NAME, args, label).with(plan);
    }

    /* ---------------------------------------------------------------- the strategic layer (fragment 5) */

    /** Any goal by name with these parameters (the generic edge of the strategic layer). */
    static Boost to(Goal from, BotParams params, String to, Map<String, String> args, String label) { return ask(from, params, to, args, label); }

    /** A hand-over of the cards with these uids from stack {@code from} to stack {@code to}. */
    static Boost transfer(Goal from, BotParams params, String stackFrom, String stackTo, List<Integer> uids, String label) {
        return ask(from, params, TransferLeaf.NAME, TransferLeaf.args(stackFrom, stackTo, uids), label);
    }

    /** {@link #transfer} with every FT of {@code stackFrom} too (change 170, the lean carrier's parking). */
    static Boost transferWithAllFts(Goal from, BotParams params, String stackFrom, String stackTo, List<Integer> uids, String label) {
        return ask(from, params, TransferLeaf.NAME, TransferLeaf.argsWithAllFts(stackFrom, stackTo, uids), label);
    }
}
