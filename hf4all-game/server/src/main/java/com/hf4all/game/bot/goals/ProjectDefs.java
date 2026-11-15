package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Promotion;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/**
 * FW-07 (the user's order of 2026-11-13: "follow a concrete plan to the goal instead of each Turn's distance"): the projects a committed plan
 * is built for - which strategic goals plan it, when it applies, when it is done. The plan itself is the {@code GoalPlanner}'s plan of these
 * goals alone ({@code planProject}), kept only when it reaches the project's end within {@code projects.commit.horizon} Turns.
 * <ul>
 *   <li>{@code tw}: our GW promoted to a TW and Operational (an unpromoted GW in space with a place to promote it at, or a promoted TW not at work);</li>
 *   <li>{@code gw}: our GW Operational in the Rocket with its isotope FTs (a GW card of ours with a maker Factory of ours, or a GW in space not done);</li>
 *   <li>{@code gw-card}: the GW card in the Hand (FW-19: the deck's visible top made by a Factory of ours, the GW model's way open from it);</li>
 *   <li>{@code dirtside-up}: the anchored second Bernal promoted (a place to promote it at);</li>
 *   <li>{@code dirtside}: the second Bernal's whole way, from its construction to its promotion (FW-09: one project, an anchorage that
 *       promotes it next to a Factory of ours of its dome);</li>
 *   <li>{@code factory}: one more Factory of ours (the kit complete).</li>
 * </ul>
 */
public final class ProjectDefs {
    private ProjectDefs() {}

    /** The strategic goals that plan project {@code id}. */
    public static Set<String> strategic(String id) {
        return switch (id) {
            case "tw" -> Set.of(GwRocketGoal.ID, PromotionsGoal.ID);
            case "gw", "gw-op", "gw-made", "gw-card" -> Set.of(GwRocketGoal.ID);
            case "dirtside-up" -> Set.of(DirtsideBernalGoal.ID, PromotionsGoal.ID);
            case "dirtside" -> Set.of(DirtsideBernalGoal.ID, PromotionsGoal.ID);
            case "factory" -> Set.of(FactoryNetworkGoal.ID);
            default -> Set.of();
        };
    }

    /** {@code goals} without the strategic goals that do not plan project {@code id} (the capability goals and leaves stay: the boosts reach them). */
    public static List<Goal> goalsOf(String id, List<Goal> goals) {
        Set<String> keep = strategic(id);
        List<Goal> out = new ArrayList<>();
        for (Goal g : goals) if (g.layer() != Goal.STRATEGIC || keep.contains(g.id())) out.add(g);
        return out;
    }

    /** Project {@code id} applies in {@code g} (its goals active, its start there, not done yet). */
    public static boolean applies(String id, GameState g, int me, List<Goal> goals, BotParams params) {
        for (String s : strategic(id)) {
            Goal goal = find(goals, s);
            if (goal == null || !goal.active(g, me)) return false;
        }
        Player p = g.players.get(me);
        return switch (id) {
            case "tw" -> {
                String key = GwRocketGoal.gwStack(g, me);
                if (key == null || twDone(g, me)) yield false;
                if (GwRocketGoal.promotedTw(g, me)) yield true;
                CardInst c = GwRocketGoal.gwCard(g, me);
                com.hf4all.game.data.CardDb.Dome dome = c == null ? null : Promotion.domeOf(c);
                yield dome != null && (PromotionsGoal.ownPlace(g, me, dome) != null || PromotionsGoal.promotionPlace(g, me, dome) != null
                        || !PromotionsGoal.domeFactories(g, me, dome).isEmpty());
            }
            case "gw" -> {
                if (gwDone(g, me)) yield false;
                String hand = GwRocketGoal.gwInHand(g, me);
                yield GwRocketGoal.gwStack(g, me) != null || (hand != null && !GwRocketGoal.makers(g, me, hand).isEmpty());
            }
            // FW-07c (the user's order of 2026-11-13: GW plans accepted earlier): the GW's milestones as projects of their own - each a short
            // concrete plan the horizon holds, committed one after the other, where the whole way to the fuelled GW was never found within it
            // (g82 Y48: no gw plan to its end in 24 Turns, the factory plan committed instead).
            case "gw-op" -> {
                if (GwRocketGoal.operational(g, me) && GwRocketGoal.gwStack(g, me) != null) yield false;
                String hand = GwRocketGoal.gwInHand(g, me);
                yield GwRocketGoal.gwStack(g, me) != null || (hand != null && !GwRocketGoal.makers(g, me, hand).isEmpty());
            }
            case "gw-made" -> {
                String hand = GwRocketGoal.gwInHand(g, me);
                yield GwRocketGoal.gwStack(g, me) == null && hand != null && !GwRocketGoal.makers(g, me, hand).isEmpty();
            }
            // FW-19: the GW card itself - the GW deck's visible top made by a Factory of ours, no GW of ours yet, the GW model's way open from
            // it. g110 P0 (FW-18 round, Y60): our Titan D Factory, Dense Plasma H-B Focus Fusion on top, the ETA read "research it first" -
            // but no project applies before the card is in the Hand: the free plan sold one card a Turn to get under the academia limit (I2a),
            // the research came 3 Turns later, Inspiration (Y62) sent the top to the bottom first; no GW all game.
            case "gw-card" -> {
                if (GwRocketGoal.gwStack(g, me) != null || GwRocketGoal.gwInHand(g, me) != null) yield false;
                String top = visibleGwTop(g);
                if (top == null || GwRocketGoal.makers(g, me, top).isEmpty()) yield false;
                Goal gw = find(goals, GwRocketGoal.ID);
                yield gw instanceof GwRocketGoal r && r.eta(g, me).open();
            }
            case "dirtside-up" -> secondBernal(p) != null && BernalStack.isAnchored(secondBernal(p)) && !bernalPromoted(secondBernal(p));
            // FW-09 (the user's model of 2026-11-13): the second Bernal is one project from its boost (the construction) to its promotion - never
            // a milestone of its own on the way (the Bernal put aboard and flown about on other errands mixes with the goal). It is committed only
            // once it can end with the promotion: the card ours (its research is no concrete step), not yet anchored, and an anchorage next to a
            // Factory of ours of its dome (DirtsideBernalGoal.Anchorage.promotes). Without such a Factory the type plan pulls to the dome's type
            // (factoryNetwork.planDirtsideDome) - the Factory comes first, by the factory project.
            case "dirtside" -> {
                DirtsideBernalGoal d = (DirtsideBernalGoal) find(goals, DirtsideBernalGoal.ID);
                if (d.stagesLeft(g, me).contains("card")) yield false;
                Stack b = secondBernal(p);
                if (b != null && BernalStack.isAnchored(b)) yield false;
                yield d.anchorages(g, me).stream().anyMatch(DirtsideBernalGoal.Anchorage::promotes);
            }
            case "factory" -> {
                FactoryNetworkGoal net = (FactoryNetworkGoal) find(goals, FactoryNetworkGoal.ID);
                yield net.assess(g, me).stage() >= 2;
            }
            default -> false;
        };
    }

    /** When project {@code id}, planned from {@code start}, is done. */
    public static Predicate<GameState> done(String id, GameState start, int me) { return done(id, start, me, List.of()); }

    /** When project {@code id}, planned from {@code start}, is done ({@code goals}: for the stage-read milestones). */
    public static Predicate<GameState> done(String id, GameState start, int me, List<Goal> goals) {
        int factories = FactoryNetworkGoal.factories(start, me);
        DirtsideBernalGoal dg = (DirtsideBernalGoal) find(goals, DirtsideBernalGoal.ID);
        return switch (id) {
            case "tw" -> s -> twDone(s, me);
            case "gw" -> s -> gwDone(s, me);
            case "gw-op" -> s -> GwRocketGoal.gwStack(s, me) != null && GwRocketGoal.operational(s, me);
            case "gw-made" -> s -> GwRocketGoal.gwStack(s, me) != null;
            case "gw-card" -> s -> {
                String hand = GwRocketGoal.gwInHand(s, me);
                return GwRocketGoal.gwStack(s, me) != null || (hand != null && !GwRocketGoal.makers(s, me, hand).isEmpty());
            };
            case "dirtside-up" -> s -> { Stack b = secondBernal(s.players.get(me)); return b != null && bernalPromoted(b); };
            case "dirtside" -> s -> { Stack b = secondBernal(s.players.get(me)); return b != null && BernalStack.isAnchored(b) && bernalPromoted(b); };
            case "factory" -> s -> FactoryNetworkGoal.factories(s, me) > factories;
            default -> s -> false;
        };
    }

    /** Our GW Operational in the Rocket with the isotope FTs it is refuelled to (or one that burns nothing). */
    public static boolean gwDone(GameState g, int me) {
        if (!"rocket".equals(GwRocketGoal.gwStack(g, me)) || !GwRocketGoal.operational(g, me)) return false;
        Stack r = g.players.get(me).stacks.rocket;
        return com.hf4all.game.bot.FuelPump.freeGw(r) || com.hf4all.game.bot.FuelPump.isotopes(r) >= GwRocketGoal.isotopeTarget(g, r) - 1e-9;
    }

    /** Our GW promoted to a TW and Operational. */
    public static boolean twDone(GameState g, int me) {
        return GwRocketGoal.promotedTw(g, me) && GwRocketGoal.operational(g, me);
    }

    /** Our second Bernal's stack (not the Home Bernal), or null. */
    public static Stack secondBernal(Player p) {
        String home = BernalStack.homeKey(p);
        for (String k : BernalStack.KEYS) {
            Stack s = p.stacks.get(k);
            if (s != null && !k.equals(home) && BernalStack.holdsCard(s)) return s;
        }
        return null;
    }

    static boolean bernalPromoted(Stack s) {
        int i = BernalStack.indexOfCard(s.cards);
        return i >= 0 && Promotion.isPromoted(s.cards.get(i));
    }

    /** The GW deck's top card when it is face up, else null. */
    static String visibleGwTop(GameState g) {
        List<String> d = g.decks.get(com.hf4all.game.engine.Isotope.DECK);
        return d == null || d.isEmpty() || !com.hf4all.game.model.SimHooks.visible(g, d.get(0)) ? null : d.get(0);
    }

    private static Goal find(List<Goal> goals, String id) {
        for (Goal g : goals) if (g.id().equals(id)) return g;
        return null;
    }
}
