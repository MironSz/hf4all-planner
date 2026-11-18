package com.hf4all.game.bot;

import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.CardStats;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.planner.model.Season;
import com.hf4all.planner.rules.MoveRules;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.IntUnaryOperator;
import java.util.function.Predicate;

/**
 * The Belt Roll's risk to a stack (H10), shared by the {@link Simulator}'s risk record and the route choice: the share of the
 * six rolls whose severity exceeds the rad-hardness of at least one card (cards with the {@code beltImmune} ability excluded). The
 * Crew is no risk: a decommissioned Crew goes back to the LEO Stack or Bank (B6a). A Crew with a glory chit is: the chit loses its VP.
 */
public final class BeltRisk {

    private BeltRisk() {}

    /** The probability (0..1) that at least one card is lost, the severity of each roll given by {@code severityOfRoll}; the cards at risk go to {@code atRisk} (may be null). */
    public static double pFail(List<CardInst> cards, IntUnaryOperator severityOfRoll, Set<String> atRisk) {
        int failing = 0;
        for (int roll = 1; roll <= 6; roll++) {
            List<CardInst> lost = lost(cards, severityOfRoll.applyAsInt(roll));
            if (atRisk != null) for (CardInst c : lost) { CardStats st = Cards.stats(c); atRisk.add(st.name != null ? st.name : c.id); }
            if (!lost.isEmpty()) failing++;
        }
        return failing / 6.0;
    }

    /** The cards a Belt Roll of this severity takes (a heavy radiator among them ablates instead, as {@code Actions.decommission} decides). */
    public static List<CardInst> lost(List<CardInst> cards, int severity) {
        List<CardInst> out = new ArrayList<>();
        for (CardInst c : cards) {
            if (c.crew != null && c.glory == null) continue;
            CardStats st = Cards.stats(c);
            if (!st.ab("beltImmune") && st.radOr0() < severity) out.add(c);
        }
        return out;
    }

    /** The probability that a Belt Roll takes a card {@code which} accepts. */
    public static double pFailOf(List<CardInst> cards, IntUnaryOperator severityOfRoll, Predicate<CardInst> which) {
        int failing = 0;
        for (int roll = 1; roll <= 6; roll++) if (lost(cards, severityOfRoll.applyAsInt(roll)).stream().anyMatch(which)) failing++;
        return failing / 6.0;
    }

    /** The severity of each roll for a route whose worst Belt Roll (the planner's {@code worstRadRoll}, on a roll of 6) is {@code worst}. */
    public static IntUnaryOperator ofWorst(int worst) { return roll -> worst - (6 - roll); }

    /** The probability of a loss for a route whose worst Belt Roll severity (the planner's {@code worstRadRoll}, on a roll of 6) is {@code worst}. */
    public static double pFailOfWorst(List<CardInst> cards, int worst) {
        if (worst <= 0) return 0;
        return pFail(cards, ofWorst(worst), null);
    }

    /**
     * The probability of a loss on the route's first moving leg flown <em>now</em>, as the Belt Roll reads it: this year's season, net
     * thrust {@code net}. The flight leaf flies that leg at once, while the planner's {@code worstBelt} may price it in a later season
     * (seed 11 P1 Y22: assessed 0.17, rolled at 0.50 in the red).
     */
    public static double pFailNow(GameState g, Player p, List<CardInst> cards, RoutePlan route, int net) {
        IntUnaryOperator now = now(g, p, route, net);
        return now == null ? 0 : pFail(cards, now, null);
    }

    /** The severity of each roll on the route's first moving leg flown now (see {@link #pFailNow}), or null when that leg crosses no belt. */
    public static IntUnaryOperator now(GameState g, Player p, RoutePlan route, int net) {
        List<RoutePlan.Leg> legs = route.movingLegs();
        if (legs.isEmpty() || firstBelt(legs.subList(0, 1)) == null) return null;
        Season season = Season.valueOf(StateOps.season(g).toUpperCase(Locale.ROOT));
        int shield = Contracts.shieldedBy(g, p), floored = Math.max(0, net);
        return roll -> Math.max(0, MoveRules.beltSeverity(roll, floored, season) - shield);
    }

    /**
     * OT-06 (opening-tempo): the probability of a loss on the route's first moving leg were it flown outside the red season (no red-season
     * penalty on the Belt Roll), net thrust {@code net}; 0 when that leg crosses no belt.
     */
    public static double pFailCalm(GameState g, Player p, List<CardInst> cards, RoutePlan route, int net) {
        List<RoutePlan.Leg> legs = route.movingLegs();
        if (legs.isEmpty() || firstBelt(legs.subList(0, 1)) == null) return 0;
        int shield = Contracts.shieldedBy(g, p), floored = Math.max(0, net);
        return pFail(cards, roll -> Math.max(0, MoveRules.beltSeverity(roll, floored, Season.BLUE) - shield), null);
    }

    /** The first radiation belt on these legs, or null: where a stack stops when a Belt Roll takes its power. */
    public static String firstBelt(List<RoutePlan.Leg> legs) {
        for (RoutePlan.Leg leg : legs) for (String step : leg.steps()) {
            GameMap.Node n = GameData.get().map.node(step);
            if (n != null && "radhaz".equals(n.t)) return step;
        }
        return null;
    }

    /**
     * Routes by their expected cost in {@code params.weights}: {@code turns x turn + P(belt loss) x risk + hazards x risk / 6}
     * (a Hazard is flown with FINAO, its cost is the purse, counted lightly), the cards of the stack deciding the belt risk.
     */
    public static Comparator<RoutePlan> riskAware(List<CardInst> cards, BotParams params) {
        BotParams.Weights w = params.weights;
        return Comparator.comparingDouble(r -> r.turns * w.turn + pFailOfWorst(cards, r.worstBelt) * w.risk + r.hazards * w.risk / 6);
    }

    /** The names of the cards a belt of this severity can take (for the logs). */
    public static Set<String> atRisk(List<CardInst> cards, IntUnaryOperator severityOfRoll) {
        Set<String> out = new TreeSet<>();
        pFail(cards, severityOfRoll, out);
        return out;
    }
}
