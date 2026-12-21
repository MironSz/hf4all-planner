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
 *   <li>{@code ship-up}: SQ-04, a Black-Side of the ship made into the Rocket at the Factory of ours where it stands (the upgrade there
 *       before the next Factory: the user's rule of 2026-11-13, the first Factories serve the Rocket);</li>
 *   <li>{@code ship-trip}: SQ-05, the Rocket flown to a Factory of ours elsewhere and a Black-Side of the ship made into it there (planned
 *       by the rocket goals with the pickup's pull, before the next Factory);</li>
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
            case "factory", "factory-up" -> Set.of(FactoryNetworkGoal.ID);
            case "ship-up" -> Set.of(CruiseEngineGoal.ID, LanderEngineGoal.ID, StrongEngineGoal.ID); // SQ-04: the ship's goals plan it
            case "contract" -> Set.of(ContractGoal.ID); // CT-01: the Module 4 contract we hold
            // SQ-05: and the pickup's own pull - the rocket goals ask no flight (their distance drops only with the ET production at the end)
            case "ship-trip" -> Set.of(CruiseEngineGoal.ID, LanderEngineGoal.ID, StrongEngineGoal.ID, RocketPickupGoal.ID);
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
            if (id.startsWith("ship-")) break; // the rocket goals: whichever sees the upgrade (rocketUpgradeHere, rocketTrip)
            Goal goal = find(goals, s);
            // DP-01: the second Bernal's projects need its own goal only - the promotions goal is active only with a Black-Side Module 1 card or
            // a Colonist of ours on the map, which barred project dirtside in most seats (rounds m1, m2: 4 tries in 12 games)
            if (params.dirtside.pathEnabled && id.startsWith("dirtside") && PromotionsGoal.ID.equals(s)) continue;
            if (goal == null || !goal.active(g, me)) return false;
        }
        Player p = g.players.get(me);
        // SQ-04: a ship upgrade waiting at the Factory where the Rocket stands comes before the next Factory (the user's rule of 2026-11-13:
        // the first Factories serve the Rocket's upgrades) - the free Turn makes it, the project is planned again after.
        if (("factory".equals(id) || "factory-up".equals(id)) && rocketUpgradeHere(g, me, goals)) return false;
        return switch (id) {
            case "contract" -> !ContractGoal.waitsForHome(g, me, params); // CT-01: the goal is active (a contract held, not a default one); OT-01: after the Home Bernal
            case "ship-up" -> rocketUpgradeHere(g, me, goals);
            // SQ-05: the trip's whole set (the Factory where the Rocket stands too: the builder makes it there), or cards made there ahead of the Rocket waiting
            case "ship-trip" -> rocketTrip(g, me, goals) || rocketUpgradeHere(g, me, goals) || ShipTripBuilder.waitingNode(g, me) != null;
            case "tw" -> {
                String key = GwRocketGoal.gwStack(g, me);
                if (key == null || twDone(g, me)) yield false;
                if (GwRocketGoal.promotedTw(g, me)) yield true;
                if (params.projects.gw.twContract && GwProject.twBar(g, me) != null) yield false; // GT-01: Module 4 bars the promotion (4C7e)
                CardInst c = GwRocketGoal.gwCard(g, me);
                com.hf4all.game.data.CardDb.Dome dome = c == null ? null : Promotion.domeOf(c);
                yield dome != null && (PromotionsGoal.ownPlace(g, me, dome) != null || PromotionsGoal.promotionPlace(g, me, dome) != null
                        || !PromotionsGoal.domeFactories(g, me, dome).isEmpty());
            }
            case "gw" -> {
                if (gwDone(g, me, params.projects.gw.tripFuel)) yield false;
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
                if (DirtsidePath.beforeTrip(d.stagesLeft(g, me)) && factoryFirst(g, me, goals, params)) yield false; // dirtside.factoryFirst
                // DP-01: the card is the project's first step (DirtsidePath: the deck's top researched, or cycled toward one a Factory of ours promotes)
                if (d.stagesLeft(g, me).contains("card")) yield DirtsidePath.cardApplies(d, g, me, params);
                Stack b = secondBernal(p);
                if (b != null && BernalStack.isAnchored(b)) yield false;
                // DP-01 (the user's rule of 2026-11-17: never in the way of an Operational GW / TW): while a GW of ours is on its way to
                // Operational (made and not Operational, or in the Hand with a maker Factory of ours) the Rocket is the GW's
                // DP-03: but a trip under way is flown to its end - the Bernal aboard is never taken along on the GW's errands (replay
                // a9-s16148-y58 P0 Y76-Y77: a GW card researched the Turn the carrier left, the project "no longer applies", the Rocket
                // flew to Mercury with the second Bernal aboard and it ended in the Hand, one leg from its anchorage)
                if (params.dirtside.pathEnabled && gwOnItsWay(g, me) && !(params.dirtside.pathBuilt && DirtsideBernalGoal.aboard(p))) yield false;
                yield d.anchorages(g, me).stream().anyMatch(DirtsideBernalGoal.Anchorage::promotes);
            }
            case "factory" -> {
                FactoryNetworkGoal net = (FactoryNetworkGoal) find(goals, FactoryNetworkGoal.ID);
                yield net.assess(g, me).stage() >= 2;
            }
            // SQ-02 (the user's order of 2026-11-13): the next Factory of the plan's type together with the upgrades it makes - the kit flown on
            // whatever ship flies, the Factory, then our cards made there on their Black-Side into the Rocket - one committed plan. Seed 11485 P1
            // (q1): the kit ready Y29 for an M Factory that made four of our cards better, the bot read "a better ship from the decks" and "the kit"
            // apart, cycled decks for the ship and flew the kit only in Y33 on a 6/5 Dumbo; the M Factory came in Y58.
            case "factory-up" -> {
                FactoryNetworkGoal net = (FactoryNetworkGoal) find(goals, FactoryNetworkGoal.ID);
                String type = net.planType(g, me);
                yield net.assess(g, me).stage() >= 2 && type != null && FactoryNetworkGoal.ownsFactory(g, me, type) == null
                        && TypePlan.upgradeable(g, me, type) >= params.factoryNetwork.upgradeMinCards;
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
            case "contract" -> ContractGoal.done(start, me);
            case "gw" -> { boolean trip = find(goals, GwRocketGoal.ID) instanceof GwRocketGoal gr && gr.tripFuel(); yield s -> gwDone(s, me, trip); }
            case "gw-op" -> s -> GwRocketGoal.gwStack(s, me) != null && GwRocketGoal.operational(s, me);
            case "gw-made" -> s -> GwRocketGoal.gwStack(s, me) != null;
            case "gw-card" -> s -> {
                String hand = GwRocketGoal.gwInHand(s, me);
                return GwRocketGoal.gwStack(s, me) != null || (hand != null && !GwRocketGoal.makers(s, me, hand).isEmpty());
            };
            case "dirtside-up" -> s -> { Stack b = secondBernal(s.players.get(me)); return b != null && bernalPromoted(b); };
            // DP-01: without the Lab stage (Module 4's augmentations, DirtsideBernalGoal.labStage) the project ends with the anchoring
            case "dirtside" -> s -> { Stack b = secondBernal(s.players.get(me)); return b != null && BernalStack.isAnchored(b) && (bernalPromoted(b) || dg != null && dg.endsAnchored(s)); };
            case "factory" -> s -> FactoryNetworkGoal.factories(s, me) > factories;
            case "ship-up" -> { int made = blackAboard(start, me); yield s -> blackAboard(s, me) > made; }
            // SQ-05 (the user's model of 2026-11-14): done with the whole set aboard - every card of it made, one plan, not one per card
            case "ship-trip" -> {
                Goal x = find(goals, RocketPickupGoal.ID);
                ShipTripBuilder.Target t = x instanceof RocketPickupGoal rp ? ShipTripBuilder.target(start, me, rp) : null;
                yield t == null ? shipDone(start, me, 1) : ShipTripBuilder.done(start, me, t);
            }
            case "factory-up" -> {
                FactoryNetworkGoal net = (FactoryNetworkGoal) find(goals, FactoryNetworkGoal.ID);
                String type = net == null ? null : net.planType(start, me);
                // SQ-03: done with the Factory of the type - the upgrades there are GoodRocketGoal's Black-Side asks with the Rocket on it; a plan
                // that had to reach them too was never found within the horizon (the M and D scenarios, 20-250 s each try).
                yield s -> type != null && FactoryNetworkGoal.ownsFactory(s, me, type) != null;
            }
            default -> s -> false;
        };
    }

    /** SQ-04: a rocket goal (cruise, lander, strong engine) sees a Black-Side upgrade of the ship at the Factory where the Rocket stands. */
    static boolean rocketUpgradeHere(GameState g, int me, List<Goal> goals) {
        for (Goal x : goals) if (x instanceof GoodRocketGoal rg && rg.params().isEmpty() && rg.upgradeHere(g, me)) return true;
        return false;
    }

    /** SQ-05: done with {@code size} more Black-Sides aboard than in {@code start} (the chosen set of the trip). */
    public static Predicate<GameState> shipDone(GameState start, int me, int size) {
        int want = blackAboard(start, me) + size;
        return s -> blackAboard(s, me) >= want;
    }

    /** SQ-05: the Rocket's pickup sees a Black-Side upgrade of the ship at a Factory of ours elsewhere. */
    static boolean rocketTrip(GameState g, int me, List<Goal> goals) {
        Goal x = find(goals, RocketPickupGoal.ID);
        return x instanceof RocketPickupGoal rp && rp.active(g, me) && rp.factoryStopAway(g, me);
    }

    /** SQ-04: the unpromoted cards on their Black-Side in our Rocket. */
    static int blackAboard(GameState g, int me) {
        Stack r = g.players.get(me).stacks.rocket;
        if (r == null) return 0;
        int n = 0;
        for (CardInst c : r.cards) if (c.crew == null && "b".equals(c.side) && !Promotion.isPromoted(c)) n++;
        return n;
    }

    /** SQ-02: the cards on their Black-Side of {@code type} in our Rocket. */
    static int blackMade(GameState g, int me, String type) {
        Stack r = g.players.get(me).stacks.rocket;
        if (r == null || type == null) return 0;
        int n = 0;
        for (CardInst c : r.cards) {
            if (!"b".equals(c.side) || c.id == null) continue;
            com.hf4all.game.data.CardDb.CardDef d = com.hf4all.game.data.GameData.get().cards.def(c.id);
            if (d != null && d.b != null && type.equals(d.b.spec)) n++;
        }
        return n;
    }

    /** DP-01: a GW of ours on its way to Operational - in a stack and not Operational, or in the Hand with a Factory of ours that makes it. */
    static boolean gwOnItsWay(GameState g, int me) {
        if (GwRocketGoal.gwStack(g, me) != null) return !GwRocketGoal.operational(g, me);
        String hand = GwRocketGoal.gwInHand(g, me);
        return hand != null && !GwRocketGoal.makers(g, me, hand).isEmpty();
    }

    /** Our GW Operational in the Rocket with the isotope FTs it is refuelled to (or one that burns nothing). */
    public static boolean gwDone(GameState g, int me) { return gwDone(g, me, false); }

    /**
     * {@code tripFuel} (GT-02, {@code projects.gw.tripFuel}): away from our iso Factory the project is done with any isotopes aboard - what a
     * flight burns is the flight's cost; it applies again once they are burnt out (the refuel at the iso Factory, to the target's FTs).
     */
    public static boolean gwDone(GameState g, int me, boolean tripFuel) {
        if (!"rocket".equals(GwRocketGoal.gwStack(g, me)) || !GwRocketGoal.operational(g, me)) return false;
        Stack r = g.players.get(me).stacks.rocket;
        if (com.hf4all.game.bot.FuelPump.freeGw(r) || com.hf4all.game.bot.FuelPump.isotopes(r) >= GwRocketGoal.isotopeTarget(g, r) - 1e-9) return true;
        return tripFuel && GwRocketGoal.flying(g, me);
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

    /**
     * {@code dirtside.factoryFirst}: the factory network's next Factory has its kit made and paid for (stage 2 or later, no Aquas short) - the
     * second Bernal's steps before its trip wait for it (hand b14 s52024 P2 Y42-Y49: the Bernal deck cycled every Turn, the D kit never boosted;
     * with stage 2 only, Y55-Y61: the kit boosted, "waits for a ship", a 1-Turn dirtside plan committed every Turn, the Rocket idle at 341).
     */
    public static boolean factoryFirst(GameState g, int me, List<Goal> goals, BotParams params) {
        if (!params.dirtside.factoryFirst || !(find(goals, FactoryNetworkGoal.ID) instanceof FactoryNetworkGoal net)) return false;
        return net.assess(g, me).stage() >= 2 && !net.stagesLeft(g, me).contains("money") && !net.stagesLeft(g, me).contains("kit");
    }

    private static Goal find(List<Goal> goals, String id) {
        for (Goal g : goals) if (g.id().equals(id)) return g;
        return null;
    }
}
