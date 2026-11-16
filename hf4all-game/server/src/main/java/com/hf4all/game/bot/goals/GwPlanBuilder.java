package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GameOps;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.goals.leaf.AcquireCardLeaf;
import com.hf4all.game.bot.goals.leaf.AquasLeaf;
import com.hf4all.game.bot.goals.leaf.EtProduceLeaf;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.bot.goals.leaf.Leaf;
import com.hf4all.game.bot.goals.leaf.RefuelLeaf;
import com.hf4all.game.bot.goals.leaf.ShipSwapLeaf;
import com.hf4all.game.bot.goals.leaf.TransferLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * FW-12 (the user's order of 2026-11-14): the GW project's plan built from the GW model itself, not searched for by the greedy planner. The
 * greedy rollout found no concrete plan where the next step scored low (scenario 2: the GW in the Rocket at Ganymede, its exotic reactor
 * only at our M Factory Io: the flight there scored ~+0.03 against refuels, "no concrete plan within 14 Turns" every try, the GW never
 * Operational). Here the steps follow the model, Turn by Turn on a simulator:
 * <ul>
 *   <li>the GW in the Hand: ET-produced into the Rocket on its maker, else into a new Outpost there (change 318);</li>
 *   <li>the GW in an Outpost: the Rocket to it, then the Outpost takes over the Rocket ({@link ShipSwapLeaf});</li>
 *   <li>the GW not Operational: a support where its stack stands (ET-produced into it, or transferred), else the Rocket to the nearest place
 *       of one ({@link GwRocketGoal#fixPlaces}), a refuel where it stands when no flight is possible;</li>
 *   <li>Operational, isotopes short: the refuels at our iso Factory (the flight there first).</li>
 * </ul>
 * Every step is run on the simulator; the plan is kept only when it reaches {@code done} within the horizon.
 */
public final class GwPlanBuilder {
    private GwPlanBuilder() {}

    /** The simulator's side the builder needs: run a step, the Turn's start and end. */
    public interface Sim {
        GameOps ops();
        /** Runs {@code a}; null when it played, else why not. */
        String run(MacroAction a);
        /** Ends this Turn and starts our next one (its free actions); false when the simulation cannot. */
        boolean nextTurn();
    }

    /** The plan's Turns (each a list of steps), or null when it does not reach {@code done} within {@code horizon} Turns. */
    public static List<List<MacroAction>> build(GwRocketGoal gw, int me, GoalContext ctx, BotParams params, Sim sim, Predicate<GameState> done, int horizon) {
        List<List<MacroAction>> turns = new ArrayList<>();
        for (int t = 0; t < horizon; t++) {
            List<MacroAction> turn = new ArrayList<>();
            for (int step = 0; step < 4; step++) {
                GameState s = sim.ops().state();
                if (done.test(s)) break;
                MacroAction a = next(gw, s, me, ctx, params);
                boolean dbg = "gwplan".equals(System.getProperty("fw.debug"));
                if (dbg) System.err.println("GWPLAN T" + (t + 1) + " Y" + s.year + " step " + step + ": " + (a == null ? "(none)" : a.label())
                        + " | rocket@" + s.players.get(me).stacks.rocket.node + " fuel " + com.hf4all.game.engine.FuelTrack.fuelSteps(s.players.get(me).stacks.rocket.fuel)
                        + " op " + s.turn.op + " moved " + StateOps.hasMoved(s, "rocket"));
                if (a == null) break;
                String why = sim.run(a);
                if (dbg && why != null) System.err.println("GWPLAN    refused: " + why);
                if (why != null) break;
                turn.add(a);
            }
            turns.add(turn);
            if (done.test(sim.ops().state())) return turns;
            if (!sim.nextTurn()) return null;
        }
        return null;
    }

    /** The next step on the model's way, given what this Turn still allows (an Operation, the Rocket's move); null when none. */
    static MacroAction next(GwRocketGoal gw, GameState g, int me, GoalContext ctx, BotParams params) {
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        if (r == null || g.current != me) return null;
        boolean opFree = g.turn.op == null, moveFree = !StateOps.hasMoved(g, "rocket");
        String hand = GwRocketGoal.gwInHand(g, me), key = GwRocketGoal.gwStack(g, me);
        if (key == null && hand != null) {
            List<String> makers = GwRocketGoal.makers(g, me, hand);
            if (makers.isEmpty()) return null;
            if (makers.contains(r.node) && opFree) return first(leaf(new EtProduceLeaf(args("site", r.node, "card", hand, "into", "rocket"), params), g, me, ctx));
            if (moveFree) { MacroAction f = first(leaf(new FlightLeaf(FlightLeaf.args("rocket", makers.get(0), null), params), g, me, ctx)); if (f != null) return f; }
            if (opFree && com.hf4all.game.engine.FreighterStack.freeOutpostKey(p) != null)
                return first(leaf(new EtProduceLeaf(args("site", makers.get(0), "card", hand), params), g, me, ctx));
            return opFree ? refuel(g, me, ctx, params, !GwRocketGoal.operational(g, me)) : null;
        }
        if (key == null) return null;
        if (GwRocketGoal.isOutpost(key)) {
            Stack o = p.stacks.get(key);
            if (o.node.equals(r.node)) return first(leaf(new ShipSwapLeaf(args("out", key), params), g, me, ctx));
            // The fetch on the GW model's trip (its refuels first), as the other legs (g24 P1 FW-15 round: the GW made into an Outpost at Ganymede
            // while the Rocket stood at Saturn, the leaf's own search found no flight, the GW waited there 13 years).
            MacroAction t = toward(gw, g, me, ctx, params, gw.tripTo(g, me, List.of(o.node)), opFree, moveFree);
            if (t != null) return t;
            if (moveFree) { MacroAction f = first(leaf(new FlightLeaf(FlightLeaf.args("rocket", o.node, null), params), g, me, ctx)); if (f != null) return f; }
            return opFree ? refuel(g, me, ctx, params, true) : null;
        }
        if (!GwRocketGoal.operational(g, me)) {
            List<GwRocketGoal.Fix> fx = gw.fixes(g, me, key);
            for (GwRocketGoal.Fix f : fx) {
                if (!gw.isHere(g, me, key, f)) continue;
                if ("et".equals(f.kind()) && opFree) { MacroAction a = first(leaf(new EtProduceLeaf(args("site", f.site(), "card", f.card(), "into", key), params), g, me, ctx)); if (a != null) return a; }
                if ("transfer".equals(f.kind())) { MacroAction a = first(leaf(new TransferLeaf(TransferLeaf.args(f.from(), key, f.uids()), params), g, me, ctx)); if (a != null) return a; }
            }
            if ("rocket".equals(key) && fx.isEmpty()) return opFree ? supportResearch(gw, g, me, ctx, params, key) : null;
            if (!"rocket".equals(key)) return null;
            List<String> places = GwRocketGoal.fixPlaces(g, me, fx);
            GwRocketGoal.Trip trip = gw.tripTo(g, me, places);
            if ("gwplan".equals(System.getProperty("fw.debug"))) System.err.println("GWPLAN    trip " + (trip == null ? "none" : trip.site() + " turns " + trip.turns() + " refuels " + trip.refuels() + " tanks " + trip.tanks() + " route " + (trip.route() != null)) + " places " + places);
            MacroAction t = toward(gw, g, me, ctx, params, trip, opFree, moveFree);
            if (t != null) return t;
            if (moveFree) for (String place : places) {
                MacroAction f = first(leaf(new FlightLeaf(FlightLeaf.args("rocket", place, null), params), g, me, ctx));
                if (f != null) return f;
            }
            return opFree ? refuel(g, me, ctx, params, !GwRocketGoal.operational(g, me)) : null;
        }
        // Operational: the isotopes it is refuelled to, at our iso Factory.
        if (!"rocket".equals(key)) return null;
        List<String> iso = GwRocketGoal.isoFactories(g, me);
        if (iso.isEmpty()) return null;
        if (iso.contains(r.node)) return opFree ? refuel(g, me, ctx, params, false) : null;
        // The way to the iso Factory as the GW model reads it (its refuels where the Rocket stands, then its route; scn2c Y57: Operational at Io
        // with 1 water step, "isotopes: leg 3 + 3 refuels" in the ETA, the leaf's own search found no flight and the builder gave up).
        MacroAction t = toward(gw, g, me, ctx, params, gw.tripTo(g, me, iso), opFree, moveFree);
        if (t != null) return t;
        if (moveFree) { MacroAction f = first(leaf(new FlightLeaf(FlightLeaf.args("rocket", iso.get(0), null), params), g, me, ctx)); if (f != null) return f; }
        return opFree ? refuel(g, me, ctx, params, true) : null;
    }

    /**
     * FW-28: no support of ours lowers what the GW lacks ({@link GwRocketGoal#fixes} empty) - the visible top of a support deck that does is
     * researched (after the sales the academia limit asks, I2a), and the way goes on from it in the Hand (its boost at the Bank or its ET
     * production at a Factory of ours, then the flight). Before, the builder stopped there: g114 P0 (FW-26 round) had the GW made into the
     * Rocket in Y43, one generator short - "operational: 1 support(s), leg 4" for 26 years, every gw-op try "no concrete plan", the factory
     * project committed four more kits; the generator researched only in Y69, Operational Y73.
     */
    static MacroAction supportResearch(GwRocketGoal gw, GameState g, int me, GoalContext ctx, BotParams params, String key) {
        String deck = supportDeck(g, me, key);
        if (deck == null) return null;
        String top = g.decks.get(deck).get(0);
        if (com.hf4all.game.engine.Operations.canBid(g, me))
            return first(leaf(new AcquireCardLeaf(args("deck", deck, "card", top), params), g, me, ctx));
        MacroAction clear = first(leaf(new AcquireCardLeaf(args("deck", deck, "card", top, AcquireCardLeaf.CLEAR, "yes"), params), g, me, ctx));
        if (clear != null) return clear;
        // The Hand over the limit with no discard allowed: a spare card sold (an Operation), the research a Turn later.
        List<Integer> spare = AquasLeaf.spareCards(g, me, ctx);
        // No spare card: the cards some goal keeps go up (to the Home Bernal, else LEO - hand-hygiene's own way out of the limit).
        if (spare.isEmpty()) return first(leaf(new com.hf4all.game.bot.goals.leaf.HandHygieneLeaf(params), g, me, ctx));
        int i = spare.get(0);
        String id = g.players.get(me).hand.get(i);
        return MacroAction.of("sell hand " + i + " (" + name(id) + ", spare: room for " + name(top) + ")", gw,
                com.hf4all.game.bot.Cmd.of("ops.sellHand", i).withEvidence(com.hf4all.game.bot.GoalPlanner.EV_DISCARDS, List.of(id)));
    }

    /** The support deck whose visible top lowers what the GW in stack {@code key} lacks (White, or Black when a Factory of ours makes it). */
    static String supportDeck(GameState g, int me, String key) {
        Stack s = g.players.get(me).stacks.get(key);
        if (s == null) return null;
        String zone = GameData.get().map.zoneOf(s.node);
        int now = GwRocketGoal.lack(s.cards, zone);
        if (now == 0) return null;
        for (String d : SupportChainGoal.SUPPORTS) {
            List<String> deck = g.decks.get(d);
            if (deck == null || deck.isEmpty() || !com.hf4all.game.model.SimHooks.visible(g, deck.get(0))) continue;
            if (!AcquireCardLeaf.available(g, me, d)) continue;
            String top = deck.get(0);
            List<CardInst> w = new ArrayList<>(s.cards);
            w.add(CardInst.patent(top, "w", 728520));
            if (GameData.get().cards.def(top).w != null && GwRocketGoal.lack(w, zone) < now) return d;
            if (GameData.get().cards.def(top).b == null || GwRocketGoal.makers(g, me, top).isEmpty()) continue;
            List<CardInst> b = new ArrayList<>(s.cards);
            b.add(CardInst.patent(top, "b", 728521));
            if (GwRocketGoal.lack(b, zone) < now) return d;
        }
        return null;
    }

    /**
     * The next step of {@code trip} (GwRocketGoal.tripTo): its own refuels where the Rocket stands first (change 272), water ones (the GW's
     * isotopes are for its use, the trip flies on water), then the flight on the trip's route; null when the trip gives none now.
     */
    private static MacroAction toward(GwRocketGoal gw, GameState g, int me, GoalContext ctx, BotParams params, GwRocketGoal.Trip trip, boolean opFree, boolean moveFree) {
        if (trip == null || trip.route() == null) return null;
        if (trip.refuels() > 0) return opFree ? refuel(g, me, ctx, params, true) : null;
        return moveFree ? first(flight(gw, g, me, ctx, params, trip)) : null;
    }

    /**
     * A refuel where the Rocket stands: while the GW does not work yet the ship flies on water, so a water refuel first (the isotope FTs kept
     * as cargo fill nothing it burns - scn2: three such refuels at Ganymede, the tank stayed at 1 step, no flight to Io was ever possible).
     */
    private static MacroAction refuel(GameState g, int me, GoalContext ctx, BotParams params, boolean water) {
        List<MacroAction> as = leaf(new RefuelLeaf(args("stack", "rocket"), params), g, me, ctx);
        if (as == null || as.isEmpty()) return null;
        if (!water) { // the GW's own isotopes (its stage "isotopes", at our iso Factory)
            for (MacroAction a : as) if (a.label().contains("isotope")) return a;
            return as.get(0);
        }
        // The water refuel with the most FTs, as the GW model's trip reads it (RocketKit.bestRefuel: scn2c, the Factory's 7 water FTs, not
        // the ISRU's 1-2 the first label gave - the tank grew a step a Turn and the plan never reached Io).
        com.hf4all.game.engine.Operations.RefuelOpt best = RocketKit.bestRefuel(g, me, "rocket");
        if (best != null && !"isotope".equals(best.grade))
            for (MacroAction a : as) if (!a.label().contains("isotope") && a.label().contains("(" + best.kind)) return a;
        for (MacroAction a : as) if (!a.label().contains("isotope")) return a;
        return as.get(0);
    }

    /** The Rocket's flight on {@code trip}'s route, given to the leaf as its booster's plan (as {@link Asks#flight} does). */
    private static List<MacroAction> flight(GwRocketGoal gw, GameState g, int me, GoalContext ctx, BotParams params, GwRocketGoal.Trip trip) {
        FlightLeaf l = new FlightLeaf(FlightLeaf.args("rocket", trip.site(), null), params);
        try {
            l.begin(ctx);
            l.receive(g, me, List.of(Asks.flight(gw, params, "rocket", trip.site(), null, GwRocketGoal.planOf(trip), "fly the GW Rocket to " + GameData.get().map.name(trip.site()))));
            return l.propose(g, me, ctx);
        } catch (RuntimeException e) {
            if ("gwplan".equals(System.getProperty("fw.debug"))) System.err.println("GWPLAN    flight threw: " + e);
            return List.of();
        }
    }

    private static Map<String, String> args(String... kv) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    private static List<MacroAction> leaf(Leaf l, GameState g, int me, GoalContext ctx) {
        try {
            l.begin(ctx);
            return l.propose(g, me, ctx);
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private static MacroAction first(List<MacroAction> as) { return as == null || as.isEmpty() ? null : as.get(0); }

    /** For the log: the card name of an id. */
    static String name(String id) { return GameData.get().cards.def(id).front().name; }
}
