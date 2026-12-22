package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Framework A (FW-01, the user's order of 2026-11-11: projects with a cost of delay): the next Factory as a project with an ETA in Turns.
 *
 * <p>The greedy Turn choice scores each action by the distance it takes off the goals it serves. A project whose value comes at its end
 * (the Rocket's way home, then the kit's trip) gains little per step, so cheap steps of other goals won Turn after Turn (B026, B041, rocket-idle).
 * Here the next Factory is read as two chains that run side by side and meet at the kit's departure:
 * <ul>
 *   <li>the Operations chain: the kit's missing cards (a research each, one more to cycle a deck), the room in the Hand the academia limit asks
 *       for them, the Aquas short of the boost and its tanks ({@code projects.aquasPerOp} a Fundraise or a sale), the boost; one Operation a Turn;
 *   <li>the Rocket's chain: its refuels where it stands (Operations too) and its way home ({@link RoutePlan#turns}).
 * </ul>
 * The kit departs once both are done, then flies out, refuels on the way, prospects ({@code tries}) and industrializes. A step that shortens the
 * longer chain brings the Factory a Turn nearer; a step on the shorter one, or a Turn spent elsewhere, does not. The planner prices the change of
 * {@code eta - projects.turnsPerFactory x Factories} (the potential: building the Factory is not a loss although the next one opens far) at the
 * cost of delay of a Turn of the network ({@link #costOfDelay}).
 */
public final class NextFactory {
    private NextFactory() {}

    /**
     * The ETA in Turns (the Turn of this one counted as Turn 1 while its Operation is free) and its parts for the log: {@code ops} the
     * Operations before the departure, {@code home} the Turn the Rocket is home in (0: at the Bank), {@code depart} the Turn the kit leaves in,
     * {@code tail} the Turns after it (the flight out, its refuels, the prospect, the industrialization).
     */
    public record Eta(double turns, int ops, double home, double depart, double tail, int stage, String why) {
        public String line() {
            return String.format(Locale.ROOT, "ETA %.1f Turns (stage %d: ops %d, Rocket home in %.1f, departs in %.1f, then %.1f) %s", turns, stage, ops, home, depart, tail, why);
        }
    }

    static Eta eta(FactoryNetworkGoal net, GameState g, int me, BotParams params, Currency cur, GoalContext ctx) {
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        Object mk = m == null ? null : List.of("nextFactoryEta", RocketKit.stateKey(g, me), List.copyOf(g.players.get(me).hand), g.players.get(me).aquas,
                g.year, g.cyclePos, String.valueOf(g.turn.op), g.turn.moved, g.current);
        if (m != null && m.get(mk) instanceof Eta e) return e;
        Eta out = compute(net, g, me, params, cur, ctx);
        if (m != null) m.put(mk, out);
        return out;
    }

    private static Eta compute(FactoryNetworkGoal net, GameState g, int me, BotParams params, Currency cur, GoalContext ctx) { return compute(net, g, me, params, cur, ctx, 0); }

    private static Eta compute(FactoryNetworkGoal net, GameState g, int me, BotParams params, Currency cur, GoalContext ctx, int depth) {
        Player p = g.players.get(me);
        boolean mine = g.current == me;
        boolean opFree = mine && g.turn.op == null;
        boolean moveFree = mine && !g.turn.moved;
        int opStart = opFree ? 0 : 1; // the Turns before the next free Operation
        FactoryNetworkGoal.Assessment a = net.assess(g, me);
        int stage = a.stage();
        FactoryNetworkGoal.SiteChoice site = a.site();
        double tries = site != null ? site.tries() : FactoryNetworkGoal.EST_TRIES;
        StringBuilder why = new StringBuilder();
        if (stage >= 5) return new Eta(opStart + 1, 1, 0, 0, 0, stage, "[industrialize]");
        if (stage == 4) return new Eta(opStart + Math.max(1, tries) + 1, 0, 0, 0, Math.max(1, tries) + 1, stage, "[prospect, industrialize]");
        double out = site != null && site.out() != null ? site.out().turns : FactoryNetworkGoal.FLIGHT_TURNS;
        double tail = out + a.refuelTurns() + tries + 1;
        // OT-11 (opening.etaStop): "no Site on this fuel: land on X to refuel" - its Site is the stop, not a Factory's: the way on from there is
        // read after the landing as the estimate (FLIGHT_TURNS, a refuelling kit has no Site yet), so the landing read as a loss of the Turns
        // the stop's own short way hid. k1-s53020 P0 Y32-Y44: the kit at Lagrange #369 after a missed prospect, "land on Eichsfeldia to
        // refuel (out 1 Turns)" ETA 5.0, "fly the factory kit to Eichsfeldia" eta:next-factory -0.287 against "nothing" -0.096 for 13 years.
        if (params.opening.etaStop && stage == 3 && a.detail().startsWith(FactoryNetworkGoal.STOP)) tail = FactoryNetworkGoal.FLIGHT_TURNS + a.refuelTurns() + tries + 1;
        // IP-06 (idle.homePriced): the kit's way home, then the next Factory's ETA read at the Bank with the kit aboard (a Turn per leg Turn)
        if (params.idle.homePriced && stage == 3 && depth < 3 && a.detail().startsWith(FactoryNetworkGoal.COMES_HOME)) {
            FactoryNetworkGoal.HomeView hv = net.comesHomeView(g, me);
            if (hv != null) {
                try {
                    Eta on = compute(net, hv.at(), me, params, cur, ctx, depth + 1);
                    double go = (moveFree ? 0 : 1) + Math.ceil(hv.turns());
                    return new Eta(go + on.turns(), on.ops(), go, go + on.depart(), on.tail(), stage, String.format(Locale.ROOT, "[home in %.0f, then %s]", hv.turns(), on.why()));
                } catch (RuntimeException e) {
                    // the reading at the Bank fails: the estimate as before
                }
            }
        }
        // "no Site for the kit": the network prices the kit's write-off (its cards to the Hand, free actions), so the next Factory is read from
        // the position after it. Read with the kit aboard as if at home (ETA 7.0: "Rocket home in 0.0") the write-off itself read as a loss -
        // hand b28 s23453 P1 Y27-Y44: the Rocket at Lagrange #1061 on 0 fuel after four busted Size Rolls, "write off the rocket (no Site for
        // the kit)" eta:next-factory -0.964, factory-network +0.225, passed over 17 years (0 Factories all game).
        if (stage == 3 && depth < 3 && a.detail().startsWith("no Site for the kit")) {
            try {
                com.hf4all.game.bot.MacroAction w = WriteOff.action(g, me, "rocket", net, "no Site for the kit", true);
                if (w != null) {
                    com.hf4all.game.bot.Simulator sim = new com.hf4all.game.bot.Simulator(g, me, params);
                    if (w.run(sim)) {
                        Eta on = compute(net, sim.state(), me, params, cur, ctx, depth + 1);
                        return new Eta(on.turns(), on.ops(), on.home(), on.depart(), on.tail(), stage, "[written off, then " + on.why() + "]");
                    }
                }
            } catch (RuntimeException e) {
                // the written-off position fails to read: the estimate as before
            }
        }
        if (stage == 3) {
            // The kit waits for a ship (FactoryNetworkGoal.WAITS): the Rocket away comes home first, then the kit departs (the g82 Y50 gap:
            // "fly the Crew home" read the next Factory's ETA as unchanged, so the GW project's leg to its maker won the Turn).
            Home h = FactoryNetworkGoal.kitAboard(g, me) ? new Home(false, 0, 0, "home") : home(net, g, me, params, cur, ctx);
            double homeTurn = !h.away ? 0 : (h.refuels > 0 ? opStart + h.refuels - 1 : (moveFree ? 0 : 1)) + h.move;
            double depart = h.away ? homeTurn + 1 : (moveFree ? 0 : 1);
            // OT-04: the boosted kit's tanks (and the FINAO of its way out) short of the purse are money Operations before its departure. They
            // were none: with "out 3 Turns, 11 tanks" and 2 Aquas the ETA read 5 Turns, a sale, a Fundraise and a rocket research all cost the
            // same Turn (m1-s95390 P1 Y35-Y37, m1-s60918 P1 Y33-Y36, m2-s16148 P1 Y24-Y30: 1-2 Aquas a Turn to the tanks).
            int tankOps = 0, tankShort = 0;
            if (params.opening.etaMoney && site != null && site.tanks() > 0 && !h.away) {
                int hazards = site.out() == null ? 0 : site.out().hazards;
                tankShort = Math.max(0, site.tanks() + hazards * com.hf4all.game.engine.Actions.finaoCost(g, p) + params.economy.reserveAquas - p.aquas);
                tankOps = moneyOps(g, me, params, ctx, tankShort, 0)[0];
                if (tankOps > 0) depart = Math.max(depart, opStart + tankOps);
            }
            double t = depart + tail;
            return new Eta(t, h.refuels + tankOps, homeTurn, depart, tail, stage, String.format(Locale.ROOT, "[rocket %s; %sout %.0f, refuels %d, tries %.1f]", h.why,
                    tankOps > 0 ? "tanks short " + tankShort + ": money " + tankOps + "; " : "", out, a.refuelTurns(), tries));
        }
        // IP-02 (idle.etaMade): the kit made at our Factory - the Rocket's trip there, the ET productions, then the way on read from the position
        // with the cards made into the Rocket (its stage-3 flight from the Factory, or the next Factory of a chain). Read as from the Bank (the way
        // home, FLIGHT_TURNS out and the trip's Turns as refuels) the flight to the Factory read as a loss: j1-s54608 P0 Y60-Y63, ETA 16.
        if (params.idle.etaMade && stage == 2 && depth < 3 && a.detail().startsWith(FactoryNetworkGoal.MADE)) {
            FactoryNetworkGoal.MadeView v = net.madeView(g, me);
            if (v != null && v.at() != null) {
                try {
                    Eta on = compute(net, v.at(), me, params, cur, ctx, depth + 1);
                    double t = opStart + v.trip() + v.ops() + on.turns();
                    return new Eta(t, v.ops() + on.ops(), 0, opStart + v.trip() + v.ops() + on.depart(), on.tail(), stage,
                            String.format(Locale.ROOT, "[made: trip %d, ET %d, then %s]", v.trip(), v.ops(), on.why()));
                } catch (RuntimeException e) {
                    // the made position fails to read: the estimate as before
                }
            }
        }
        // Stages 1-2: the kit not on the map yet.
        int ops = 0;
        FactoryKitGoal.Kit kit = a.kit();
        int missing = 0;
        if (kit != null && stage <= 1) missing = kit.missing().size() + (kit.cycle() ? 1 : 0);
        ops += missing;
        int room = 0;
        if (missing > 0 && !Operations.canBid(g, me)) room = Math.max(0, Contracts.patentHand(p) - 3);
        // OT-04: the cycle of a useless top brings cards to sell before the next research (the academia limit) - counted here, before the cycle,
        // so the cycle itself is a step done and not a loss. m1-s95390 P0 Y25-Y36 and P1 Y20-Y33, m1-s69903 P1 Y22-Y30: "missing [reactor]
        // (cycle a useless top)" 9-13 years with 9-16 Aquas; "cycle the reactor deck (research ... to sell)" read eta:next-factory -0.112 (the
        // research left as it was, two cards more in the Hand: room 2) against a Fundraise's -0.056, and the seat fundraised.
        int cycleRoom = 0;
        if (params.opening.etaMoney && stage <= 1 && kit != null && kit.cycle())
            cycleRoom = (int) Math.max(0, Math.min(3, Contracts.patentHand(p)) + Math.ceil(params.opening.researchCards) - 3);
        // OT-10 (opening.etaRoom): every research after the first finds the Hand the one before it left (its card and bonus supports,
        // opening.researchCards) - the room before each is counted now, so a research of a kit card is a step done and not a loss. k1-s32352 P1
        // Y15-Y44: "missing [refinery, reactor]", 3 patents, 16-69 Aquas (no money short for the room's sales to pay): "research
        // Carbo-Chlorination for the factory kit" read eta:next-factory -0.194 (research 1, room 2 after it) against a Fundraise's -0.097
        // (research 2, room 0), the refinery was researched in Y44.
        if (params.opening.etaRoom && stage <= 1 && missing > 1 && !StateOps.academiaExempt(g, p)) {
            int hand = Math.min(3, Contracts.patentHand(p)), cards = (int) Math.ceil(params.opening.researchCards);
            cycleRoom = 0;
            for (int i = 1; i < missing; i++) {
                hand += cards; // the research before this one
                cycleRoom += Math.max(0, hand - 3);
                hand = Math.min(3, hand);
            }
        }
        ops += room + cycleRoom;
        int quote = kit == null ? 0 : params.opening.etaMoney && !kit.complete() ? fullQuote(g, me, kit, ctx)
                : FactoryKitGoal.quote(g, me, kit, kit.complete() ? 0 : FactoryKitGoal.CARD_COST * kit.missing().size(), ctx);
        int tanks = site != null ? site.tanks() : params.factoryNetwork.maxFuelTanks / 2;
        int shortBy = Math.max(0, quote + tanks + params.economy.reserveAquas - p.aquas);
        int money;
        if (params.opening.etaMoney) {
            // the sales that make the room are the kit's money too (saleAquas each): a spare card's now, the cycle's cards' after it
            int[] mo = moneyOps(g, me, params, ctx, shortBy, room + cycleRoom);
            money = mo[0];
        } else money = (int) Math.ceil(shortBy / Math.max(0.5, params.projects.aquasPerOp));
        ops += money;
        room += cycleRoom;
        ops += 1; // the boost
        // The Rocket's way home: the refuels where it stands are Operations as well.
        Home h = home(net, g, me, params, cur, ctx);
        int allOps = ops + h.refuels;
        double opsDone = opStart + allOps; // the Turn the last Operation is done in
        double homeTurn = 0;
        if (h.away) {
            double start = h.refuels > 0 ? opStart + h.refuels - 1 : (moveFree ? 0 : 1); // a refuel and the leg after it in one Turn
            homeTurn = start + h.move;
        }
        double depart = Math.max(opsDone, h.away ? homeTurn + 1 : 0);
        double t = depart + tail;
        why.append(String.format(Locale.ROOT, "[research %d, room %d, money %d (short %d), boost 1; rocket %s; out %.0f, refuels %d, tries %.1f]",
                missing, room, money, shortBy, h.why, out, a.refuelTurns(), tries));
        return new Eta(t, allOps, homeTurn, depart, tail, stage, why.toString());
    }

    /**
     * OT-04: the boost of the kit as it will be - its Hand cards and the visible deck tops it counts on quoted together (double to the Home
     * Bernal, 2B3e), {@code CARD_COST} only for a missing card with no top to read. With {@code CARD_COST} (3) for every missing card the
     * research of the kit's last card showed its real bill and read as a loss: the a1 probe of seed 60918 P1, Y21-Y25, "missing [refinery]"
     * with 17-21 Aquas - "research Foamglass Sintering for the factory kit" eta:next-factory -0.254 (three Turns: the Turn, and two of money
     * for a refinery whose boost is not 3), a Fundraise -0.085; the refinery came in Y30 after an Inspiration moved the deck.
     */
    static int fullQuote(GameState g, int me, FactoryKitGoal.Kit kit, GoalContext ctx) {
        Player p = g.players.get(me);
        int hand = p.hand.size();
        List<String> tops = new java.util.ArrayList<>();
        for (GoodRocketGoal.Owned o : kit.cards()) if (o.handIdx() >= hand && o.card() != null && o.card().id != null && o.card().uid != null && o.card().uid >= 700000) tops.add(o.card().id);
        int unknown = Math.max(0, kit.missing().size() - tops.size());
        int plain = FactoryKitGoal.quote(g, me, kit, FactoryKitGoal.CARD_COST * kit.missing().size(), ctx);
        if (tops.isEmpty()) return plain;
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        Object mk = List.of("factoryFullQuote", me, List.copyOf(p.hand), tops, com.hf4all.game.engine.BernalStack.hasHome(p), unknown, plain);
        if (m != null && m.get(mk) instanceof Integer v) return v;
        int out = plain;
        try {
            GameState c = com.hf4all.game.bot.Sim.asCurrent(g, me);
            Player cp = c.players.get(me);
            List<Operations.BoostItem> items = new java.util.ArrayList<>();
            for (GoodRocketGoal.Owned o : kit.cards()) if (o.handIdx() >= 0 && o.handIdx() < hand) items.add(new Operations.BoostItem(o.handIdx(), null));
            for (String id : tops) { cp.hand.add(id); items.add(new Operations.BoostItem(cp.hand.size() - 1, null)); }
            out = Math.max(plain, Operations.boostQuote(c, items, com.hf4all.game.engine.BernalStack.hasHome(p), null) + FactoryKitGoal.CARD_COST * unknown);
        } catch (RuntimeException e) {
            out = plain;
        }
        if (m != null) m.put(mk, out);
        return out;
    }

    /**
     * OT-04: the Operations that raise {@code shortBy} Aquas beyond the {@code roomSales} sales already counted as room (each of them
     * {@code opening.saleAquas}): first the spare cards of the Hand not sold for room, a sale each, then {@code projects.aquasPerOp} an Operation.
     * Returns {the Operations, the Aquas still short after the room's sales}.
     */
    static int[] moneyOps(GameState g, int me, BotParams params, GoalContext ctx, int shortBy, int roomSales) {
        int sale = Math.max(1, params.opening.saleAquas);
        int left = Math.max(0, shortBy - sale * roomSales);
        if (left <= 0) return new int[] {0, 0};
        int spare = 0;
        try {
            spare = Math.max(0, com.hf4all.game.bot.goals.leaf.AquasLeaf.spareCount(g, me, ctx) - roomSales);
        } catch (RuntimeException e) {
            spare = 0;
        }
        int sells = Math.min(spare, (left + sale - 1) / sale);
        int rest = Math.max(0, left - sale * sells);
        return new int[] {sells + (int) Math.ceil(rest / Math.max(0.5, Math.min(params.projects.aquasPerOp, blockedIncome(g, me, params, roomSales + sells)))), left};
    }

    /**
     * OT-09 ({@code opening.kitInParts}): the Aquas a Turn while the income is blocked - the Hand at the academia limit (I2a) after the sales
     * counted ({@code sold}), so no research to sell, and nothing spare left to sell: the Home Bernal's profit (2B3d) and what a Fundraise
     * pays (nothing under the Paleoconservative Directive without glory, O5b). Infinite when the income is not blocked or the switch is off.
     * j1-s53921 P1 Y16-Y22: the complete kit of four cards in the Hand, 13-19 Aquas of its 20, the Honor Law in force - no Fundraise, no
     * research, no spare card; "nothing" seven Turns at an Aqua a year while the ETA read "money 9 (short 13)" at {@code projects.aquasPerOp}
     * and the boost of three of the kit's cards (room for a research to sell) read as no gain.
     */
    static double blockedIncome(GameState g, int me, BotParams params, int sold) {
        if (!params.opening.kitInParts || g.war != null) return Double.POSITIVE_INFINITY;
        Player p = g.players.get(me);
        if (Operations.canBid(g, me) || Contracts.patentHand(p) - sold < 4) return Double.POSITIVE_INFINITY;
        return (com.hf4all.game.engine.BernalStack.hasHome(p) ? 1 : 0) + Math.max(0, com.hf4all.game.engine.Politics.fundraiseIncome(g, me));
    }

    /** The Rocket's way to the Bank: the refuels where it stands and the Turns of the route. */
    record Home(boolean away, int refuels, double move, String why) {}

    static Home home(FactoryNetworkGoal net, GameState g, int me, BotParams params, Currency cur, GoalContext ctx) {
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        if (r == null || ctx == null || r.node.equals(StateOps.bankNode(p)) || FactoryNetworkGoal.kitAboard(g, me)) return new Home(false, 0, 0, "home");
        if (net.deadView(g, me) != null) {
            double w = WriteOff.cost(g, me, "rocket", cur, params) / cur.turns(1);
            // IP-07 (idle.etaStranded): the dead Rocket holds the slot until it is written off - its write-off's Turns are in the ETA, so the
            // write-off is a step (j2-s63980 P0 Y55-Y66: "dead (write-off 3.6 Turns)" read as 0, the write-off gained the ETA nothing)
            if (params.idle.etaStranded) return new Home(true, 0, w, String.format(Locale.ROOT, "dead (write-off %.1f Turns, counted)", w));
            return new Home(false, 0, 0, String.format(Locale.ROOT, "dead (write-off %.1f Turns)", w)); // the slot freed by a write-off: the kit flies on a new Rocket
        }
        if (g.current != me) return new Home(true, 0, FactoryNetworkGoal.FLIGHT_TURNS, "away (estimate)");
        if (params.idle.homeBest) { // IP-05 (GT-18): the FT cargo poured into the tank first (a free action)
            GameState poured = RocketKit.ftsPoured(g, me);
            if (poured != null) return home(net, poured, me, params, cur, ctx);
        }
        RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
        if (ship != null) {
            RoutePlan home = RocketKit.returnHome(g, me, ctx, ship);
            if (home != null && params.idle.homeBest) {
                // IP-05 (idle.homeBest, GT-18 / SU-01): the better of the way home on the fuel aboard and the one after refuels where it stands
                // (a refuel and its leg in one Turn). k1-s82478 P0 Y28-Y82: the Crew's Rocket with the Operational GW on our Factory at Mercury:
                // North pole, empty tank - "1 refuel(s), then 3"; after the water refuel the slow way on that water, "home in 6", so every refuel
                // read as a loss (eta:next-factory -0.19) and was never taken: 44 years there with 46-138 Aquas.
                RocketKit.Refuelled rf = RocketKit.afterRefuels(g, me, ctx, ship, List.of(StateOps.bankNode(p)));
                if (rf != null && rf.refuels() - 1 + rf.route().turns < home.turns)
                    return new Home(true, rf.refuels(), rf.route().turns, rf.refuels() + " refuel(s), then " + rf.route().turns + " (on the fuel aboard " + home.turns + ")");
            }
            if (home != null) return new Home(true, 0, home.turns, "home in " + home.turns);
            RocketKit.Refuelled rf = RocketKit.afterRefuels(g, me, ctx, ship, List.of(StateOps.bankNode(p)));
            if (rf != null) return new Home(true, rf.refuels(), rf.route().turns, rf.refuels() + " refuel(s), then " + rf.route().turns);
            CrewHomeGoal.Dropped d = CrewHomeGoal.dropped(g, me, ctx, params);
            if (d != null) return new Home(true, 1 + d.cards() + d.refuels(), d.turns(), "Crew alone: drop " + d.cards() + ", " + d.refuels() + " refuel(s), then " + d.turns());
        }
        double w = WriteOff.cost(g, me, "rocket", cur, params) / cur.turns(1);
        // IP-07 (idle.etaStranded, SU-01): the stranded Rocket's write-off Turns counted - read as 0, every step that gives it a real way out
        // (the Crew left as an Outpost, a Colony that takes the Colonist, the Crew alone home) raised the ETA. s1-s85818 P1 Y25-Y38: ETA 8
        // "no way home (write-off 6.9 Turns)", the Colony at our Mars Factory read 12.4 (the Crew alone home in 4.4), eta:next-factory -0.49.
        if (params.idle.etaStranded) return new Home(true, 0, w, String.format(Locale.ROOT, "no way home (write-off %.1f Turns, counted)", w));
        return new Home(false, 0, 0, String.format(Locale.ROOT, "no way home (write-off %.1f Turns)", w));
    }

    /**
     * What a Turn of the next Factory is worth in the planner's units: the network's importance x its value over the Turns a Factory takes,
     * x {@code projects.weight}.
     */
    public static double costOfDelay(double importance, BotParams params, Currency cur) {
        return params.projects.weight * importance * cur.vp(params.factoryNetwork.value) / Math.max(1, params.projects.turnsPerFactory);
    }

    /** FW-04: where the next Factory releases the Rocket - the Site it is built on (null without one chosen, or once the Rocket is not needed). */
    public static String release(FactoryNetworkGoal net, GameState g, int me) {
        FactoryNetworkGoal.Assessment a = net.assess(g, me);
        if (a.stage() != 3) return null; // only the kit's flight holds the Rocket: before it the kit is not ready, after it the kit stands on its Site
        return a.site() == null ? null : a.site().node();
    }

    /** FW-05: the uids the next Factory's kit ship flies with (its cargo and the kit's cards), empty without a Site chosen - not to be left behind. */
    public static java.util.Set<Integer> kitCargo(GoalContext ctx, GameState g, int me) {
        if (ctx == null || ctx.goals() == null) return java.util.Set.of();
        for (var x : ctx.goals()) if (x instanceof FactoryNetworkGoal net && net.active(g, me)) {
            FactoryNetworkGoal.Assessment a = net.assess(g, me);
            java.util.Set<Integer> out = new java.util.HashSet<>();
            if (a.site() != null && a.site().cargo() != null) out.addAll(a.site().cargo());
            // the kit's own cards (robonauts, refineries, their supports): g82 Y61 probe, the cargo set alone left 2 of them behind
            if (a.kit() != null) for (GoodRocketGoal.Owned o : a.kit().cards()) if (o.card() != null && o.card().uid != null) out.add(o.card().uid);
            return out;
        }
        return java.util.Set.of();
    }

    /** Our Factories (for the planner). */
    public static int factories(GameState g, int me) { return FactoryNetworkGoal.factories(g, me); }

    /** The potential the planner compares: the ETA less {@code turnsPerFactory} a Factory of ours. */
    public static double potential(Eta e, GameState g, int me, BotParams params) {
        return e.turns() - params.projects.turnsPerFactory * FactoryNetworkGoal.factories(g, me);
    }
}
