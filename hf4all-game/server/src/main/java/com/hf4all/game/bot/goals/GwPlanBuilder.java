package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GameOps;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.goals.leaf.AcquireCardLeaf;
import com.hf4all.game.bot.goals.leaf.AquasLeaf;
import com.hf4all.game.bot.goals.leaf.BoostLeaf;
import com.hf4all.game.bot.goals.leaf.EtProduceLeaf;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.bot.goals.leaf.Leaf;
import com.hf4all.game.bot.goals.leaf.RefuelLeaf;
import com.hf4all.game.bot.goals.leaf.ShipSwapLeaf;
import com.hf4all.game.bot.goals.leaf.TransferLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.BernalStack;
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
        return build(gw, me, ctx, params, sim, done, horizon, false);
    }

    /** {@link #build}; {@code preload}: the GW's supports go aboard the Rocket before it fetches the GW from an Outpost ({@link #preload}). */
    public static List<List<MacroAction>> build(GwRocketGoal gw, int me, GoalContext ctx, BotParams params, Sim sim, Predicate<GameState> done, int horizon, boolean preload) {
        return build(gw, me, ctx, params, sim, done, horizon, preload, false);
    }

    /** {@link #build}; {@code tw} (GT-12): the TW project's way - the promotion first ({@link #nextTw}), then the Purple-Side's supports. */
    public static List<List<MacroAction>> build(GwRocketGoal gw, int me, GoalContext ctx, BotParams params, Sim sim, Predicate<GameState> done, int horizon, boolean preload, boolean tw) {
        List<List<MacroAction>> turns = new ArrayList<>();
        for (int t = 0; t < horizon; t++) {
            List<MacroAction> turn = new ArrayList<>();
            for (int step = 0; step < 4; step++) {
                GameState s = sim.ops().state();
                if (done.test(s)) break;
                MacroAction a = tw ? nextTw(gw, s, me, ctx, params) : next(gw, s, me, ctx, params, preload);
                boolean dbg = "gwplan".equals(System.getProperty("fw.debug"));
                if (dbg) System.err.println("GWPLAN T" + (t + 1) + " Y" + s.year + " step " + step + ": " + (a == null ? "(none)" : a.label())
                        + " | rocket@" + s.players.get(me).stacks.rocket.node + " fuel " + com.hf4all.game.engine.FuelTrack.fuelSteps(s.players.get(me).stacks.rocket.fuel)
                        + " op " + s.turn.op + " moved " + StateOps.hasMoved(s, "rocket"));
                if (a == null) break;
                String why = sim.run(a);
                if (dbg && why != null) System.err.println("GWPLAN    refused: " + why);
                if (why != null) break;
                turn.add(a);
                if (a.label().startsWith(CYCLED)) { turns.add(turn); return turns; } // FW-35: planned anew on the deck's new top
            }
            turns.add(turn);
            if (done.test(sim.ops().state())) return turns;
            if (!sim.nextTurn()) return null;
        }
        return null;
    }

    /** The next step on the model's way, given what this Turn still allows (an Operation, the Rocket's move); null when none. */
    static MacroAction next(GwRocketGoal gw, GameState g, int me, GoalContext ctx, BotParams params) { return next(gw, g, me, ctx, params, false); }

    /**
     * GT-12 (gw-to-tw): the TW project's next step - the promotion where the engine offers it, else the Colony on our bare Factory of the
     * dome where the Rocket stands with the Crew, else the Rocket's trip to the promotion place ({@link GwProject#twPlan}); once promoted,
     * the Purple-Side's supports as {@link #next} brings a GW's. The greedy search found no tw plan where the flight to the place scored
     * low: j1-s53921 P0 (replay without the contract bar, Y48-Y66) "ETA 1.0 Turns to an Operational TW [TW: to Badenia 1 + promote 1]"
     * 18 years, the flight there -0.78..-0.94 (eta:gw -0.35, eta:next-factory -0.29), every tw try "no concrete plan".
     */
    static MacroAction nextTw(GwRocketGoal gw, GameState g, int me, GoalContext ctx, BotParams params) {
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        String key = GwRocketGoal.gwStack(g, me);
        if (r == null || key == null || g.current != me) return null;
        if (GwRocketGoal.promotedTw(g, me) || !"rocket".equals(key)) return next(gw, g, me, ctx, params, false); // its supports, or the fetch
        boolean opFree = g.turn.op == null, moveFree = !StateOps.hasMoved(g, "rocket");
        CardInst c = GwRocketGoal.gwCard(g, me);
        if (c == null || c.uid == null) return null;
        for (com.hf4all.game.engine.Promotion.Opt o : com.hf4all.game.engine.Promotion.options(g)) {
            CardInst oc = p.stacks.get(o.key).cards.get(o.idx);
            if (oc.uid == null || !oc.uid.equals(c.uid) || o.block != null || o.owner != null) continue;
            MacroAction a = first(leaf(new com.hf4all.game.bot.goals.leaf.PromoteLeaf(args("card", String.valueOf(c.uid), "at", o.node), params), g, me, ctx));
            if (a != null) return a;
        }
        GwProject.Tw tw = GwProject.twPlan(gw, g, me, null, key, ctx);
        if (tw == null || tw.bar() != null) return null;
        String place = tw.place();
        // GT-23: a Crew with a glory chit founds no Colony - the Rocket takes it to the Bank first (the ticker tape parade in LEO, L a)
        com.hf4all.game.model.Site ps = g.sites.get(place);
        if (gw.twParade() && ps != null && !ps.colony && r.cards.stream().anyMatch(x -> x.crew != null && x.glory != null)) {
            String bank = StateOps.bankNode(p);
            MacroAction t = toward(gw, g, me, ctx, params, gw.tripTo(g, me, List.of(bank)), opFree, moveFree);
            if (t != null) return t;
            if (moveFree) { MacroAction f = leg(leaf(new FlightLeaf(FlightLeaf.args("rocket", bank, null), params), g, me, ctx), params); if (f != null) return f; }
            return opFree ? refuel(g, me, ctx, params, !"isotope".equals(GwRocketGoal.flyGrade(g, me))) : null;
        }
        if (place.equals(r.node)) // our bare Factory of the dome: the Colony first (the Crew's action on arrival)
            return first(leaf(new com.hf4all.game.bot.goals.leaf.ColonyLeaf(args("site", place), params), g, me, ctx));
        MacroAction t = toward(gw, g, me, ctx, params, gw.tripTo(g, me, List.of(place)), opFree, moveFree);
        if (t != null) return t;
        if (moveFree) { MacroAction f = leg(leaf(new FlightLeaf(FlightLeaf.args("rocket", place, null), params), g, me, ctx), params); if (f != null) return f; }
        return opFree ? refuel(g, me, ctx, params, !"isotope".equals(GwRocketGoal.flyGrade(g, me))) : null;
    }

    static MacroAction next(GwRocketGoal gw, GameState g, int me, GoalContext ctx, BotParams params, boolean preload) {
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        if (r == null || g.current != me) return null;
        boolean opFree = g.turn.op == null, moveFree = !StateOps.hasMoved(g, "rocket");
        String hand = GwRocketGoal.gwInHand(g, me), key = GwRocketGoal.gwStack(g, me);
        if (key == null && hand != null) {
            List<String> makers = GwRocketGoal.makers(g, me, hand);
            if (makers.isEmpty()) return null;
            if (makers.contains(r.node) && opFree) return first(leaf(new EtProduceLeaf(args("site", r.node, "card", hand, "into", "rocket"), params), g, me, ctx));
            if (moveFree) { MacroAction f = leg(leaf(new FlightLeaf(FlightLeaf.args("rocket", makers.get(0), null), params), g, me, ctx), params); if (f != null) return f; }
            if (opFree && com.hf4all.game.engine.FreighterStack.freeOutpostKey(p) != null)
                return first(leaf(new EtProduceLeaf(args("site", makers.get(0), "card", hand), params), g, me, ctx));
            return opFree ? refuel(g, me, ctx, params, !GwRocketGoal.operational(g, me)) : null;
        }
        if (key == null) return null;
        if (GwRocketGoal.isOutpost(key)) {
            Stack o = p.stacks.get(key);
            if (preload) {
                MacroAction a = preload(gw, g, me, ctx, params, o, opFree);
                if (a != null) return a;
                if (!opFree && preload(gw, g, me, ctx, params, o, true) != null) return null; // the support's step waits for next Turn's Operation, the Rocket with it
            }
            if (o.node.equals(r.node)) return first(leaf(new ShipSwapLeaf(args("out", key), params), g, me, ctx));
            // The fetch on the GW model's trip (its refuels first), as the other legs (g24 P1 FW-15 round: the GW made into an Outpost at Ganymede
            // while the Rocket stood at Saturn, the leaf's own search found no flight, the GW waited there 13 years).
            MacroAction t = toward(gw, g, me, ctx, params, gw.tripTo(g, me, List.of(o.node)), opFree, moveFree);
            if (t != null) return t;
            if (moveFree) { MacroAction f = leg(leaf(new FlightLeaf(FlightLeaf.args("rocket", o.node, null), params), g, me, ctx), params); if (f != null) return f; }
            return opFree ? refuel(g, me, ctx, params, true) : null;
        }
        if (!"rocket".equals(key)) {
            Stack o = p.stacks.get(key);
            if (o == null) return null;
            if (o.node.equals(r.node)) {
                CardInst gwCard = GwRocketGoal.gwCard(g, me);
                if (gwCard != null && gwCard.uid != null) {
                    MacroAction tr = first(leaf(new TransferLeaf(TransferLeaf.args(key, "rocket", List.of(gwCard.uid)), params), g, me, ctx));
                    if (tr != null) return tr;
                }
                return null;
            }
            MacroAction t = toward(gw, g, me, ctx, params, gw.tripTo(g, me, List.of(o.node)), opFree, moveFree);
            if (t != null) return t;
            if (moveFree) { MacroAction f = leg(leaf(new FlightLeaf(FlightLeaf.args("rocket", o.node, null), params), g, me, ctx), params); if (f != null) return f; }
            return opFree ? refuel(g, me, ctx, params, true) : null;
        }
        if (!GwRocketGoal.operational(g, me)) {
            List<GwRocketGoal.Fix> fx = gw.fixes(g, me, key);
            for (GwRocketGoal.Fix f : fx) {
                if (!gw.isHere(g, me, key, f)) continue;
                if ("et".equals(f.kind()) && opFree) { MacroAction a = first(leaf(new EtProduceLeaf(args("site", f.site(), "card", f.card(), "into", key), params), g, me, ctx)); if (a != null) return a; }
                if ("transfer".equals(f.kind())) { MacroAction a = first(leaf(new TransferLeaf(TransferLeaf.args(f.from(), key, f.uids()), params), g, me, ctx)); if (a != null) return a; }
                // FW-33: a Hand support boosted into the GW Rocket at the Bank (g108 fw32 P1: the researched reactor in the Hand, the Rocket back
                // at the Bank, the builder stood there - only the ET and the transfer were taken)
                if ("boost".equals(f.kind()) && opFree) {
                    MacroAction a = first(leaf(new BoostLeaf(BoostLeaf.args(List.of(f.card()), BernalStack.hasHome(p) ? "home" : "leo", key), params), g, me, ctx));
                    if (a != null) return a;
                }
            }
            if ("rocket".equals(key) && fx.isEmpty()) {
                MacroAction w = beforeResearch(gw, g, me, ctx, params, opFree, moveFree);
                if (w != null) return w;
                if (!opFree) return null;
                MacroAction res = supportResearch(gw, g, me, ctx, params, key);
                return res != null ? res : supportCycle(gw, g, me, ctx, params, key);
            }
            if (!"rocket".equals(key)) return null;
            List<String> places = GwRocketGoal.fixPlaces(g, me, fx);
            GwRocketGoal.Trip trip = gw.tripTo(g, me, places);
            if ("gwplan".equals(System.getProperty("fw.debug"))) System.err.println("GWPLAN    trip " + (trip == null ? "none" : trip.site() + " turns " + trip.turns() + " refuels " + trip.refuels() + " tanks " + trip.tanks() + " route " + (trip.route() != null)) + " places " + places);
            MacroAction t = toward(gw, g, me, ctx, params, trip, opFree, moveFree);
            if (t != null) return t;
            if (moveFree) for (String place : places) {
                MacroAction f = leg(leaf(new FlightLeaf(FlightLeaf.args("rocket", place, null), params), g, me, ctx), params);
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
        if (moveFree) { MacroAction f = leg(leaf(new FlightLeaf(FlightLeaf.args("rocket", iso.get(0), null), params), g, me, ctx), params); if (f != null) return f; }
        return opFree ? refuel(g, me, ctx, params, true) : null;
    }

    /**
     * FW-33: a support of the GW in Outpost {@code o} taken aboard the Rocket where it stands, before it flies to the Outpost (the swap then
     * carries it): the fixes read as if the GW were in the Rocket - ET-produced into it on our Factory, boosted into it at the Bank,
     * transferred from a stack with it - and, with none and the Rocket at the Bank, the support deck's visible top researched (boosted then).
     * g108 fw32 P1 Y57-Y84: the GW made into an Outpost at Flora lacked a reactor (the reactor deck's top), the Rocket at the Bank; the builder
     * fetched the GW first, the swapped GW Rocket at Flora had no thrust and no fuel to reach a support, every gw try "no concrete plan".
     * Null when the GW lacks nothing or no such step is here.
     */
    static MacroAction preload(GwRocketGoal gw, GameState g, int me, GoalContext ctx, BotParams params, Stack o, boolean opFree) {
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        if (GwRocketGoal.lack(o.cards, GameData.get().map.zoneOf(o.node)) == 0) return null;
        GameState v = com.hf4all.game.bot.Sim.copy(g);
        Stack vr = v.players.get(me).stacks.rocket;
        for (CardInst c : o.cards) if (com.hf4all.game.engine.Isotope.isGw(c)) vr.cards.add(c);
        v.players.get(me).stacks.set(GwRocketGoal.gwStack(g, me), null);
        if (!"rocket".equals(GwRocketGoal.gwStack(v, me))) return null;
        List<GwRocketGoal.Fix> fx = gw.fixes(v, me, "rocket");
        for (GwRocketGoal.Fix f : fx) {
            if (!gw.isHere(v, me, "rocket", f)) continue;
            MacroAction a = switch (f.kind()) {
                case "et" -> opFree ? first(leaf(new EtProduceLeaf(args("site", f.site(), "card", f.card(), "into", "rocket"), params), g, me, ctx)) : null;
                case "boost" -> opFree ? first(leaf(new BoostLeaf(BoostLeaf.args(List.of(f.card()), BernalStack.hasHome(p) ? "home" : "leo", "rocket"), params), g, me, ctx)) : null;
                default -> first(leaf(new TransferLeaf(TransferLeaf.args(f.from(), "rocket", f.uids()), params), g, me, ctx));
            };
            if (a != null) return a;
        }
        if (!fx.isEmpty() || !opFree || !StateOps.atBank(p, r.node)) return null;
        String deck = supportDeck(v, me, "rocket");
        return deck == null ? null : research(gw, g, me, ctx, params, deck);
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
        return deck == null ? null : research(gw, g, me, ctx, params, deck);
    }

    /**
     * FW-34: the way to where the support still to be researched comes aboard, taken first - the trip's refuels where the Rocket stands
     * (they need the Operation the research would take), then its flight, the research and the Hand's room made on the way (an Operation
     * beside the move). Read on a virtual copy with the support deck's visible top in the Hand. Null when no such trip (the support comes
     * aboard here, or no route): the research first. g114 fw33b P0 Y64-Y75: the GW in the Rocket at our Factory at 1147, one generator short,
     * the Rocket dry - sell, boost, research, then three refuels, then the 4-Turn flight to Hertha: 11 Turns where 3 + 5 would do.
     */
    static MacroAction beforeResearch(GwRocketGoal gw, GameState g, int me, GoalContext ctx, BotParams params, boolean opFree, boolean moveFree) {
        String deck = supportDeck(g, me, "rocket");
        if (deck == null) return null;
        GameState v = com.hf4all.game.bot.Sim.copy(g);
        v.players.get(me).hand.add(g.decks.get(deck).get(0));
        List<GwRocketGoal.Fix> fx = gw.fixes(v, me, "rocket");
        for (GwRocketGoal.Fix f : fx) if (gw.isHere(v, me, "rocket", f)) return null;
        GwRocketGoal.Trip trip = gw.tripTo(v, me, GwRocketGoal.fixPlaces(v, me, fx));
        if ("gwplan".equals(System.getProperty("fw.debug"))) System.err.println("GWPLAN    before research: " + (trip == null ? "no trip" : trip.site() + " turns " + trip.turns() + " refuels " + trip.refuels() + " route " + (trip.route() != null)));
        if (trip == null || trip.route() == null) return null;
        if (trip.refuels() > 0) return opFree ? refuel(g, me, ctx, params, true) : null;
        return moveFree ? leg(flight(gw, g, me, ctx, params, trip), params) : null;
    }

    /** The visible top of support deck {@code deck} researched (after the sales the academia limit asks, I2a). */
    private static MacroAction research(GwRocketGoal gw, GameState g, int me, GoalContext ctx, BotParams params, String deck) {
        String top = g.decks.get(deck).get(0);
        if (com.hf4all.game.engine.Operations.canBid(g, me))
            return first(leaf(new AcquireCardLeaf(args("deck", deck, "card", top), params), g, me, ctx));
        MacroAction clear = first(leaf(new AcquireCardLeaf(args("deck", deck, "card", top, AcquireCardLeaf.CLEAR, "yes"), params), g, me, ctx));
        if (clear != null) return clear;
        // The Hand over the limit with no discard allowed: a spare card sold (an Operation), the research a Turn later.
        List<Integer> spare = AquasLeaf.spareCards(g, me, ctx);
        // No spare card: the cards some goal keeps go up (to the Home Bernal, else LEO - hand-hygiene's own way out of the limit).
        if (spare.isEmpty()) {
            MacroAction up = first(leaf(new com.hf4all.game.bot.goals.leaf.HandHygieneLeaf(params), g, me, ctx));
            return up != null ? up : roomBoost(gw, g, me, ctx, params);
        }
        int i = spare.get(0);
        String id = g.players.get(me).hand.get(i);
        return MacroAction.of("sell hand " + i + " (" + name(id) + ", spare: room for " + name(top) + ")", gw,
                com.hf4all.game.bot.Cmd.of("ops.sellHand", i).withEvidence(com.hf4all.game.bot.GoalPlanner.EV_DISCARDS, List.of(id)));
    }

    /**
     * FW-33: the Hand full of cards our goals keep (a factory kit made or boosted later: hand-hygiene leaves them) - the lightest goes up,
     * to the Home Bernal (else LEO), still ours, for the research the GW's path needs. g108 fw32 P1 Y59: 4 kit patents, the reactor the GW in
     * the Outpost at Flora lacked on the deck's top, no sale and no hygiene boost; the GW stood there to the end.
     */
    private static MacroAction roomBoost(GwRocketGoal gw, GameState g, int me, GoalContext ctx, BotParams params) {
        Player p = g.players.get(me);
        String best = null;
        int mass = Integer.MAX_VALUE;
        for (String id : p.hand) {
            if (com.hf4all.game.engine.Contracts.isContract(id) || AquasLeaf.neverSpare(id)) continue;
            int m = com.hf4all.game.engine.Cards.massOf(CardInst.patent(id, "w", 728530));
            if (m < mass) { mass = m; best = id; }
        }
        if (best == null) return null;
        return first(leaf(new BoostLeaf(BoostLeaf.args(List.of(best), BernalStack.hasHome(p) ? "home" : "leo", null), params), g, me, ctx));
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
            if (lowers(g, me, s.cards, zone, now, deck.get(0))) return d;
        }
        return null;
    }

    /** Card {@code id} aboard lowers what the GW among {@code cards} lacks: its White-Side, or its Black-Side made at a Factory of ours. */
    private static boolean lowers(GameState g, int me, List<CardInst> cards, String zone, int now, String id) {
        List<CardInst> w = new ArrayList<>(cards);
        w.add(CardInst.patent(id, "w", 728520));
        if (GameData.get().cards.def(id).w != null && GwRocketGoal.lack(w, zone) < now) return true;
        if (GameData.get().cards.def(id).b == null || GwRocketGoal.makers(g, me, id).isEmpty()) return false;
        List<CardInst> b = new ArrayList<>(cards);
        b.add(CardInst.patent(id, "b", 728521));
        return GwRocketGoal.lack(b, zone) < now;
    }

    /** The label prefix of the builder's deck cycle: its plan ends there and is planned anew on the new top (as a dice step, FW-10). */
    public static final String CYCLED = "cycle a support deck for the GW: ";

    /**
     * FW-35: no visible top of a support deck lowers what the GW lacks - the deck with the most such cards under its top is cycled (its top
     * researched to sell, the room the Hand needs for it made first). The plan ends with it: the next top is unseen, so it is planned anew on
     * it (the project's dice step). g114 fw33b P0 Y43-Y64: the GW made into the Rocket one generator short, the builder found no deck top that
     * gives it and returned none every Turn - 21 years until Radioisotope Stirling came up by itself, Operational Y75.
     */
    static MacroAction supportCycle(GwRocketGoal gw, GameState g, int me, GoalContext ctx, BotParams params, String key) {
        String deck = cycleDeck(g, me, key);
        if ("gwplan".equals(System.getProperty("fw.debug"))) System.err.println("GWPLAN    cycle deck " + deck);
        if (deck == null) return null;
        MacroAction a = first(leaf(new AcquireCardLeaf(args("deck", deck, "cycle", "yes"), params), g, me, ctx));
        if (a == null) a = research(gw, g, me, ctx, params, deck); // the top researched as it is, or the Hand's room for it first
        if (a == null || !a.label().contains("research")) return a;
        return new MacroAction(CYCLED + a.label(), a.source(), a::run, a::invalid, a.evidence());
    }

    /** The support deck whose cards under its visible top most often lower what the GW in stack {@code key} lacks; null when none does. */
    static String cycleDeck(GameState g, int me, String key) {
        Stack s = g.players.get(me).stacks.get(key);
        if (s == null) return null;
        String zone = GameData.get().map.zoneOf(s.node);
        int now = GwRocketGoal.lack(s.cards, zone);
        if (now == 0) return null;
        String best = null;
        double share = 0;
        for (String d : SupportChainGoal.SUPPORTS) {
            List<String> deck = g.decks.get(d);
            if (deck == null || deck.size() < 2 || !com.hf4all.game.model.SimHooks.visible(g, deck.get(0)) || !AcquireCardLeaf.available(g, me, d)) continue;
            int n = 0;
            for (String id : deck.subList(1, deck.size())) if (lowers(g, me, s.cards, zone, now, id)) n++;
            double sh = n / (double) (deck.size() - 1);
            if (n > 0 && sh > share) { share = sh; best = d; }
        }
        return best;
    }

    /**
     * The next step of {@code trip} (GwRocketGoal.tripTo): its own refuels where the Rocket stands first (change 272), water ones (the GW's
     * isotopes are for its use, the trip flies on water), then the flight on the trip's route; null when the trip gives none now.
     */
    static MacroAction toward(com.hf4all.game.bot.Goal gw, GameState g, int me, GoalContext ctx, BotParams params, GwRocketGoal.Trip trip, boolean opFree, boolean moveFree) {
        if (trip == null || trip.route() == null) return null;
        if (trip.refuels() > 0) return opFree ? refuel(g, me, ctx, params, true) : null;
        return moveFree ? leg(flight(gw, g, me, ctx, params, trip), params) : null;
    }

    /**
     * A refuel where the Rocket stands: while the GW does not work yet the ship flies on water, so a water refuel first (the isotope FTs kept
     * as cargo fill nothing it burns - scn2: three such refuels at Ganymede, the tank stayed at 1 step, no flight to Io was ever possible).
     */
    static MacroAction refuel(GameState g, int me, GoalContext ctx, BotParams params, boolean water) {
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
    static List<MacroAction> flight(com.hf4all.game.bot.Goal gw, GameState g, int me, GoalContext ctx, BotParams params, GwRocketGoal.Trip trip) {
        FlightLeaf l = new FlightLeaf(FlightLeaf.args("rocket", trip.site(), null), params);
        try {
            l.begin(ctx);
            l.receive(g, me, List.of(Asks.flight(gw, params, "rocket", trip.site(), null, GwRocketGoal.planOf(trip), (gw instanceof GwRocketGoal ? "fly the GW Rocket to " : "fly the Rocket to ") + GameData.get().map.name(trip.site()))));
            return l.propose(g, me, ctx);
        } catch (RuntimeException e) {
            if ("gwplan".equals(System.getProperty("fw.debug"))) System.err.println("GWPLAN    flight threw: " + e);
            return List.of();
        }
    }

    static Map<String, String> args(String... kv) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    static List<MacroAction> leaf(Leaf l, GameState g, int me, GoalContext ctx) {
        try {
            l.begin(ctx);
            return l.propose(g, me, ctx);
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    static MacroAction first(List<MacroAction> as) { return as == null || as.isEmpty() ? null : as.get(0); }

    /** The label part of the flight leaf's leg that ends this Turn in a flare shelter. */
    static final String SHELTER = ", this Turn to the flare shelter ";

    /**
     * GT-07: of a flight's proposals the leg that ends this Turn in a flare shelter when the leaf offers one (a red Event Roll next and a
     * card a flare takes aboard: {@code FlightLeaf.shelter}), else the first - the trip goes on from the shelter next Turn.
     */
    static MacroAction sheltered(List<MacroAction> as) {
        if (as != null) for (MacroAction a : as) if (a.label().contains(SHELTER)) return a;
        return first(as);
    }

    /** {@link #sheltered} with {@code projects.gw.shelterFirst}, else {@link #first}. */
    static MacroAction leg(List<MacroAction> as, BotParams params) { return params.projects.gw.shelterFirst ? sheltered(as) : first(as); }

    /** For the log: the card name of an id. */
    static String name(String id) { return GameData.get().cards.def(id).front().name; }
}
