package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.Engines;
import com.hf4all.game.bot.GameOps;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.RoutePlanner;
import com.hf4all.game.bot.Routes;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import com.hf4all.game.model.StateCopy;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * The Crew's Rocket for the goals that fly it: assembling it at the Bank, its engines (also of a hypothetical Rocket), route
 * searches memoised in {@link GoalContext#memo()}, fuel, flying a leg and the way home. Static helpers: the state lives in
 * the game and the memo.
 */
public final class RocketKit {

    private RocketKit() {}

    /**
     * A craft as the route search sees it: where, the strongest engine, Dry Mass, fuel steps aboard, the Wet Mass chit's step, and
     * every engine a route may use, leg by leg ({@link #chosen}; the Crew's triangle is one of them when the Crew is aboard).
     */
    public record Ship(String key, String node, Engines.Handle engine, int dry, int fuelSteps, int wetStep, boolean atBank, List<Engines.Handle> engines, boolean noAero) {
        /** A craft that flies on one engine. */
        public Ship(String key, String node, Engines.Handle engine, int dry, int fuelSteps, int wetStep, boolean atBank) {
            this(key, node, engine, dry, fuelSteps, wetStep, atBank, List.of(engine));
        }

        /** A craft that may enter aerobrake hazards. */
        public Ship(String key, String node, Engines.Handle engine, int dry, int fuelSteps, int wetStep, boolean atBank, List<Engines.Handle> engines) {
            this(key, node, engine, dry, fuelSteps, wetStep, atBank, engines, false);
        }

        /** This craft with {@code cards} aboard: no aerobrake hazard when one of them forbids it ({@link #noAerobrake}). */
        public Ship carrying(java.util.Collection<CardInst> cards) {
            boolean no = noAero || noAerobrake(cards);
            return no == noAero ? this : new Ship(key, node, engine, dry, fuelSteps, wetStep, atBank, engines, no);
        }

        public int wetMass() { return FuelTrack.stepToPos(wetStep).mass(); }

        /** The engine of this craft a leg of a route was planned on: the one with its spec, else the strongest. */
        public Engines.Handle engineOf(RoutePlan r, RoutePlan.Leg leg) {
            com.hf4all.planner.api.EngineSpec spec = r.engineOf(leg);
            if (spec == null) return engine;
            for (Engines.Handle h : engines) if (spec.equals(h.spec())) return h;
            // Change 128: no card of that spec now (a route remembered from another position): the engine of the same fuel per Burn and solar
            // power with the nearest thrust, never silently the strongest (seed 103 fix121 P0 Y59: a Dumbo leg, 5 per Burn on 7 Fuel, flown
            // with the Crew at 8 per Burn: its first step refused).
            Engines.Handle near = null;
            for (Engines.Handle h : engines) {
                com.hf4all.planner.api.EngineSpec e = h.spec();
                if (e.fuelConsumptionNum() * spec.fuelConsumptionDen() != spec.fuelConsumptionNum() * e.fuelConsumptionDen() || e.solarPowered() != spec.solarPowered()) continue;
                if (near == null || Math.abs(e.baseThrust() - spec.baseThrust()) < Math.abs(near.spec().baseThrust() - spec.baseThrust())) near = h;
            }
            return near != null ? near : engine;
        }

        /** The engine that lands at the end of {@code r} (the engine of its last moving leg). */
        public Engines.Handle landing(RoutePlan r) {
            List<RoutePlan.Leg> legs = r.movingLegs();
            return legs.isEmpty() ? engine : engineOf(r, legs.get(legs.size() - 1));
        }
    }

    /**
     * Change 232 (colonists-02, HUB-03): a card aboard that keeps the craft out of aerobrake hazards - a Colonist with the noAerobrake icon (2C4:
     * Calypso 2 Seed Sail M2C180, M4B264, M4B256), as the engine reads it (Movement.noAerobrake: the stack's non-Crew cards). The planner does
     * not tell aerobrake hazards from crash hazards, so such a craft's routes are filtered ({@link Routes#withoutAerobrake}). Seed 3327 loop
     * g40 P0 (ffae0db): the factory kit with Calypso 2 Seed Sail aboard stood at #1184 Y43-Y84, its leg ended at the aerobrake into #1185
     * every Turn (493 times), 1 Factory, 34 VP.
     */
    public static boolean noAerobrake(java.util.Collection<CardInst> cards) {
        if (cards == null) return false;
        for (CardInst c : cards) if (c != null && c.crew == null && com.hf4all.game.engine.Cards.stats(c).ab("noAerobrake")) return true;
        return false;
    }

    /** Does route {@code r} enter an aerobrake hazard (change 232: closed to a {@link Ship#noAero} craft)? */
    public static boolean entersAero(RoutePlan r) {
        if (r == null) return false;
        var map = GameData.get().map;
        for (RoutePlan.Leg l : r.legs) for (String step : l.steps()) { var n = map.node(step); if (n != null && "aero".equals(n.haz)) return true; }
        return false;
    }

    /** The best thrust option of a Rocket: its engine, net thrust, fuel per Burn and Dry Mass. */
    public record EngineInfo(Engines.Handle engine, int net, double fuelPerBurn, int dry) {}

    /* ---------------------------------------------------------------- the Rocket at the Bank */

    /** The Crew card of the player wherever it is in their stacks, or null. */
    public static CardInst crewCard(Player p) {
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null) continue;
            for (CardInst c : s.cards) if (c.crew != null && c.crew.equals(p.crew)) return c;
        }
        return null;
    }

    /** Is the Crew in one of the player's own stacks (not lost, not aboard a rival's craft)? */
    public static StateOps.CrewLoc crew(GameState g, int me) {
        StateOps.CrewLoc loc = StateOps.crewLocation(g, g.players.get(me));
        return loc != null && loc.pi() == me ? loc : null;
    }

    /** Is the Crew aboard an Outpost (a parked stuck Rocket waiting for its relief ship, section 9)? */
    public static boolean inOutpost(StateOps.CrewLoc loc) { return loc != null && ("out1".equals(loc.key()) || "out2".equals(loc.key())); }

    /**
     * The Crew and the cards {@code want} accepts, from the stacks at the Crew's Space into the Rocket there (created when
     * missing; the Rocket may already stand there). With the Crew aboard an Outpost (a rescue), a relief Rocket without the Crew
     * at the Bank node. False when nothing moved or the Rocket stands elsewhere.
     */
    public static boolean assemble(GameOps ops, Predicate<CardInst> want) { return assemble(ops, want, false); }

    /**
     * {@link #assemble(GameOps, Predicate)}; with {@code leaveCrew} a Rocket without the Crew at the Bank node (E5: a Crew is not
     * required): a Crew aboard it there steps out first.
     */
    public static boolean assemble(GameOps ops, Predicate<CardInst> want, boolean leaveCrew) {
        GameState g = ops.state();
        int me = ops.me();
        StateOps.CrewLoc crew = crew(g, me);
        Player p = g.players.get(me);
        StateOps.CrewLoc loc = leaveCrew || inOutpost(crew) ? new StateOps.CrewLoc(me, "bank", -1, StateOps.bankNode(p)) : crew;
        if (loc == null) return false;
        if (p.stacks.rocket != null && !p.stacks.rocket.node.equals(loc.node())) return false;
        boolean did = false;
        if (leaveCrew && crew != null && "rocket".equals(crew.key())) {
            String home = BernalStack.homeKey(p);
            if (!ops.exec(Cmd.of("actions.transfer", "rocket", home != null ? home : "leo", List.of(crew.idx()), 0, 0).labeled("the Crew stays at the Bank"))) return false;
            did = true;
        }
        for (String from : StateOps.STACKS) {
            if (from.equals("rocket")) continue;
            Player np = ops.state().players.get(me);
            Stack s = np.stacks.get(from);
            if (s == null || !loc.node().equals(StateOps.stackNode(np, from))) continue;
            if (BernalStack.isKey(from) && !BernalStack.isAnchored(s) && !from.equals(loc.key())) continue;
            List<Integer> idxs = new ArrayList<>();
            for (int i = 0; i < s.cards.size(); i++) {
                CardInst c = s.cards.get(i);
                boolean crewCard = !leaveCrew && c.crew != null && c.crew.equals(np.crew);
                if (crewCard || (c.crew == null && !BernalStack.isBernalCard(c) && want.test(c))) idxs.add(i);
            }
            if (idxs.isEmpty()) continue;
            if (ops.exec(Cmd.of("actions.transfer", from, "rocket", idxs, 0, 0).labeled("assemble the Rocket: " + from + " -> rocket"))) did = true;
        }
        return did;
    }

    /**
     * F2a with the readings' fountains: {@link #enginesOn} counts a heatsink fountain on its light side ({@link FactoryKitGoal#afterFirstUse});
     * a stack over Dry Mass {@code maxDry} rotates its heavy fountains to light (G1g, a free action) until it is not. Hand b20 s28605 P1
     * Y56-Y71: Dry Mass 24 with a heavy fountain aboard, 23 as priced - every leg refused for 15 years. (b24-b27 with the readings made
     * heavy instead, 4ade854b: GW Op 19 / TW 9.5 per 42 seats against 28 / 15 - ships that fly were dropped.)
     */
    public static boolean fountainsToLight(GameOps ops, String key, int maxDry) {
        boolean did = false;
        for (int i = 0; ; i++) {
            Stack s = ops.state().players.get(ops.me()).stacks.get(key);
            if (s == null || s.fuel == null || s.fuel.dry <= maxDry || i >= s.cards.size()) return did;
            CardInst c = s.cards.get(i);
            if (c.crew != null || c.isLight() || !com.hf4all.game.engine.Cards.stats(c).ab("fountain")) continue;
            if (!ops.exec(Cmd.of("actions.radiatorToLight", key, i, false).labeled("rotate " + com.hf4all.game.engine.Cards.stats(c).name + " to light: Dry Mass " + s.fuel.dry + " over " + maxDry + " (F2a)"))) return did;
            did = true;
        }
    }

    /** The heavy heatsink fountains among the cards {@code uids} at the Bank node rotated to light (G1g), as the readings count them: the assembly's room on the Fuel Strip. */
    public static boolean fountainsToLight(GameOps ops, java.util.Set<Integer> uids) {
        boolean did = false;
        Player p = ops.state().players.get(ops.me());
        String bank = StateOps.bankNode(p);
        for (String key : StateOps.STACKS) {
            for (int i = 0; ; i++) {
                Player np = ops.state().players.get(ops.me());
                Stack s = np.stacks.get(key);
                if (s == null || !bank.equals(StateOps.stackNode(np, key)) || i >= s.cards.size()) break;
                CardInst c = s.cards.get(i);
                if (c.uid == null || !uids.contains(c.uid) || c.crew != null || c.isLight() || !com.hf4all.game.engine.Cards.stats(c).ab("fountain")) continue;
                if (ops.exec(Cmd.of("actions.radiatorToLight", key, i, false).labeled("rotate " + com.hf4all.game.engine.Cards.stats(c).name + " to light: room for the assembly"))) did = true;
            }
        }
        return did;
    }

    /* ---------------------------------------------------------------- engines */

    /** The best engine (net thrust) of stack {@code key}, read on a copy where we are current with some fuel aboard (memoised). */
    public static Engines.Handle bestEngine(GameState g, int me, String key, GoalContext ctx) {
        Stack s = g.players.get(me).stacks.get(key);
        if (s == null) return null;
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        Object mk = List.of("rocketEngine", me, key, StateCopy.fingerprint(s), g.cyclePos);
        if (m != null && m.containsKey(mk)) return (Engines.Handle) m.get(mk);
        GameState c = Sim.asCurrent(g, me);
        Stack cs = c.players.get(me).stacks.get(key);
        if (cs.cards.stream().anyMatch(x -> x != FactoryKitGoal.afterFirstUse(x))) { // a fountain at its 1 Therm
            cs.cards.replaceAll(FactoryKitGoal::afterFirstUse);
            syncDryJettison(c.players.get(me), key); // CT-08: a copy - Fuel jettisoned over Wet Mass 32 (a2-off-s80920 Y58 ended the game here)
        }
        withFuel(c, c.players.get(me), key, cs);
        Engines.Handle best = null;
        for (Engines.Handle h : Engines.of(c, key)) {
            // A Bernal Stack flies on the Bernal card's triangle (the dirt rocket), never on a Crew riding along.
            if (BernalStack.isKey(key) && (h.idx() >= cs.cards.size() || !BernalStack.isBernalCard(cs.cards.get(h.idx())))) continue;
            if (best == null || h.net() > best.net()) best = h;
        }
        if (m != null) m.put(mk, best);
        return best;
    }

    private static void withFuel(GameState g, Player p, String key, Stack s) {
        if (FuelTrack.fuelSteps(s.fuel) > 0) return; // an empty tank hides the engine: one tank shows it
        if (s.fuel == null) s.fuel = FuelTrack.preview(Math.max(1, StateOps.cargoMass(p, key)));
        // Change 302 (gw-tw-14, B055): at the Bank with no isotope FTs aboard the tanks bought are water - previewed with isotopes, a GW/TW that
        // burns nothing per Burn kept its afterburn (F4c: an Isotope thruster afterburns only on gold Fuel), the route planner drew legs on it and
        // the engine refused them. Seed 96391 (loop g66 replay y66y30-A1, a03e253 + WIP 280) P1 Y73-Y84: "fly the factory kit to Mimas" refused
        // 52 times ("an Isotope thruster needs gold Fuel to afterburn"), the Levitated Dipole's Rocket stood at the Bank with 47 Aquas.
        // Only a GW/TW that burns nothing per Burn (FuelPump.freeGw: it flies on water, its afterburn needs gold Fuel) - one that burns isotopes per
        // Burn is still previewed with them (its ship is planned to the iso Factory's refuel, GwFuelTest).
        // Change 304 (expansion-16, B056): on a Site the next fuel is that Site's refuel - water unless a Factory refuel there makes our isotopes.
        // Seed 96391 (g66 replay y66y30-A2, a03e253 + WIP 280 + 302) P1 Y68-Y72: the Crew's Rocket with the Operational Levitated Dipole on our
        // Factory at Ceres, its tank empty; previewed with isotopes the GW kept its afterburn, "2 refuels, then fly to our Factory Vesta" (the
        // made kit, 2.27) was read on it, but Ceres refuels water: after one refuel the GW had no afterburn and no way on, the network fell back to
        // the kit boosted at the Bank (2.40), so every refuel scored a loss (factory-network, gw-rocket, crew-home) and the Rocket stood there 17 years.
        boolean waterOnly = s.isoFtsOr0() <= 0 && com.hf4all.game.bot.FuelPump.freeGw(s)
                && (bankNode(p, s.node) || GameData.get().map.isSite(s.node) && !com.hf4all.game.engine.Operations.isotopeRefuelOn(g, p, s.node));
        String grade = BernalStack.isKey(key) ? "dirt" : isotopeFor(g, p.idx, s.cards) && !waterOnly ? "isotope" : "water";
        if (FuelTrack.stepToPos(s.fuel.wet).mass() < FuelTrack.MAX_MASS) FuelTrack.addFuel(s.fuel, 1, grade);
    }

    /**
     * Would these cards fly on isotopes: a GW/TW thruster among them whose spectral type a Factory of ours has, where its isotope FTs are made
     * (1C1a, the iso-standard of the card)? Then an empty tank is previewed with isotope fuel, which every other triangle burns too (F4).
     */
    public static boolean isotopeFor(GameState g, int me, List<CardInst> cards) {
        for (CardInst c : cards) if (c.crew == null && com.hf4all.game.engine.Isotope.isGw(c) && isotopeSource(g, me, com.hf4all.game.engine.Isotope.specOf(c))) return true;
        return false;
    }

    /**
     * A GW/TW thruster aboard on a tank of isotope fuel: no water is loaded into it (it would mix the isotopes down to water, F4d, and the GW
     * would burn nothing), so the routes of such a ship assume no tanks at the Bank.
     */
    public static boolean isotopeTank(Stack s) {
        if (s == null || s.fuel == null || !"isotope".equals(s.fuel.grade) || FuelTrack.fuelSteps(s.fuel) <= 0) return false;
        for (CardInst c : s.cards) if (com.hf4all.game.engine.Isotope.isGw(c)) return true;
        return false;
    }

    /** A Factory of ours of spectral type {@code spec}, where a factory refuel makes isotope FTs of that type. */
    public static boolean isotopeSource(GameState g, int me, String spec) {
        return spec != null && FactoryNetworkGoal.ownsFactory(g, me, spec) != null;
    }

    /**
     * Every thrust option of a hypothetical Rocket at the Bank: the Crew and {@code cards} (copies; Hand cards as their
     * White-Side), on a copy of the game with one tank aboard. Empty when nothing flies.
     */
    public static List<EngineInfo> enginesOf(GameState g, int me, List<CardInst> cards) { return enginesOf(g, me, cards, true); }

    /** {@link #enginesOf(GameState, int, List)} with the Crew aboard or not (E5: a Rocket Stack needs an activated thruster, not a Crew). */
    public static List<EngineInfo> enginesOf(GameState g, int me, List<CardInst> cards, boolean withCrew) {
        return enginesOn(Sim.asCurrent(g, me), me, cards, withCrew);
    }

    /** {@link #enginesOf(GameState, int, List, boolean)} on {@code c}, a copy from {@link Sim#asCurrent} the caller reuses for many ships (its Rocket is replaced). */
    static List<EngineInfo> enginesOn(GameState c, int me, List<CardInst> cards, boolean withCrew) {
        Player p = c.players.get(me);
        CardInst crew = crewCard(p);
        List<EngineInfo> out = new ArrayList<>();
        if (withCrew && crew == null) return out;
        Stack r = Stack.at(StateOps.bankNode(p));
        if (withCrew) r.cards.add(StateCopy.copy(crew));
        for (CardInst x : cards) r.cards.add(FactoryKitGoal.afterFirstUse(StateCopy.copy(x)));
        if (r.cards.isEmpty()) return out;
        p.stacks.rocket = r;
        if (StateOps.cargoMass(p, "rocket") >= FuelTrack.MAX_MASS) return out; // no room on the Fuel Strip for the kit and a tank (F2a, F3a): nothing flies
        StateOps.syncRocketDry(p);
        withFuel(c, p, "rocket", r);
        int dry = r.fuel.dry;
        for (Engines.Handle h : Engines.of(c, "rocket")) out.add(new EngineInfo(h, h.net(), h.fuelCons(), dry));
        return out;
    }

    /**
     * The Glitch Roll values that would leave stack {@code s} on {@code node} with no engine (change 220, sim-vs-real-05, SVR-01): a Glitch Roll
     * decommissions every Colocated card whose rad-hardness equals the roll ({@code Actions.glitchRoll}); a value that takes the last thruster
     * or a support it cannot fly without strands the ship. Empty when the stack has no engine now (nothing to lose) or none of its values
     * strands it. Seed 98113 g30 P0 Y36: the crewless Rocket, glitched by the Y35 Glitch event, flew through the flyby #252; the roll took
     * In-core Thermionic and De Laval Nozzle, the Rocket drifted to #371 and was written off - the leg was priced as one card to the Hand.
     */
    public static java.util.Set<Integer> strandingRads(GameState g, int me, Stack s, String node) {
        java.util.Set<Integer> out = new java.util.TreeSet<>();
        if (s == null || s.cards.isEmpty() || enginesOfExactly(g, me, s.cards, node).isEmpty()) return out;
        java.util.Set<Integer> rads = new java.util.TreeSet<>();
        for (CardInst c : s.cards) {
            Integer r = com.hf4all.game.engine.Cards.stats(c).rad;
            if (r != null && r >= 1 && r <= 6) rads.add(r);
        }
        for (int v : rads) {
            List<CardInst> left = new ArrayList<>();
            for (CardInst c : s.cards) if (!Integer.valueOf(v).equals(com.hf4all.game.engine.Cards.stats(c).rad)) left.add(c);
            if (left.isEmpty() || enginesOfExactly(g, me, left, node).isEmpty()) out.add(v);
        }
        return out;
    }

    /**
     * Every thrust option of a hypothetical Rocket on {@code node} of exactly {@code cards} (copies; no Crew unless among them: a
     * relief ship flies without it), on a copy of the game with one tank aboard. Empty when nothing flies.
     */
    public static List<EngineInfo> enginesOfExactly(GameState g, int me, List<CardInst> cards, String node) { return enginesOfExactly(g, me, cards, node, 0, 0); }

    /** {@link #enginesOfExactly(GameState, int, List, String)} with {@code fts} water and {@code isoFts} isotope FTs aboard as Cargo (their mass, 1B6; change 170). */
    public static List<EngineInfo> enginesOfExactly(GameState g, int me, List<CardInst> cards, String node, int fts, int isoFts) {
        GameState c = Sim.asCurrent(g, me);
        Player p = c.players.get(me);
        Stack r = Stack.at(node);
        for (CardInst x : cards) r.cards.add(FactoryKitGoal.afterFirstUse(StateCopy.copy(x)));
        if (fts > 0) r.fts = fts;
        if (isoFts > 0) r.isoFts = isoFts;
        p.stacks.rocket = r;
        List<EngineInfo> out = new ArrayList<>();
        if (r.cards.isEmpty() || StateOps.cargoMass(p, "rocket") >= FuelTrack.MAX_MASS) return out;
        StateOps.syncRocketDry(p);
        withFuel(c, p, "rocket", r);
        int dry = r.fuel.dry;
        for (Engines.Handle h : Engines.of(c, "rocket")) out.add(new EngineInfo(h, h.net(), h.fuelCons(), dry));
        return out;
    }

    /** The Crew's Rocket with nothing else aboard (memoised per plan): its best engine and Dry Mass, or null. */
    public static EngineInfo crewOnly(GameState g, int me, GoalContext ctx) {
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        Object mk = List.of("crewOnly", me, String.valueOf(crewCard(g.players.get(me)) == null ? null : crewCard(g.players.get(me)).id));
        if (m != null && m.containsKey(mk)) return (EngineInfo) m.get(mk);
        EngineInfo e = bestEngineOf(g, me, List.of());
        if (m != null) m.put(mk, e);
        return e;
    }

    /** The best thrust option (highest net thrust) of the hypothetical Rocket, or null. */
    public static EngineInfo bestEngineOf(GameState g, int me, List<CardInst> cards) {
        EngineInfo best = null;
        for (EngineInfo e : enginesOf(g, me, cards)) if (best == null || e.net() > best.net()) best = e;
        return best;
    }

    /** Engines a route search gets at most: every engine more makes the search larger. */
    static final int MAX_ENGINES = 3;

    /**
     * The engines a craft's routes may use: with more than {@link #MAX_ENGINES}, the strongest now, the strongest on the card, the
     * thriftiest, then by thrust; in the order of their cards, so the same craft asks the same search.
     */
    static List<Engines.Handle> chosen(List<Engines.Handle> all, Engines.Handle strongest) {
        if (all.size() <= 1) return all;
        List<Engines.Handle> byThrust = new ArrayList<>(all);
        byThrust.sort(java.util.Comparator.comparingDouble((Engines.Handle h) -> -h.spec().baseThrust()).thenComparingDouble(Engines.Handle::fuelCons));
        Engines.Handle thrifty = all.stream().min(java.util.Comparator.comparingDouble(Engines.Handle::fuelCons)).orElseThrow();
        java.util.LinkedHashSet<Engines.Handle> out = new java.util.LinkedHashSet<>(List.of(strongest));
        out.add(byThrust.get(0));
        out.add(thrifty);
        for (Engines.Handle h : byThrust) if (out.size() < MAX_ENGINES) out.add(h);
        List<Engines.Handle> list = new ArrayList<>(out);
        list.sort(java.util.Comparator.comparingInt((Engines.Handle h) -> h.uid() == null ? Integer.MAX_VALUE : h.uid()).thenComparingDouble(h -> -h.spec().baseThrust()));
        return list;
    }

    /** The hypothetical Rocket of these thrust options on {@code node} with the Rocket's {@code fuel} aboard (null: none), standing at a Bank; null when nothing flies. */
    public static Ship shipAt(String node, List<EngineInfo> options, com.hf4all.game.model.Fuel fuel) { return shipAt(node, options, fuel, 0); }

    /**
     * {@link #shipAt(String, List, com.hf4all.game.model.Fuel)} with {@code isoFts} isotope FTs aboard as cargo. Change 162 (gw-tw-03): a ship that
     * buys its tanks here (water, the only fuel a Bank sells) with no isotopes aboard - neither in the tank nor as FTs - flies without the triangles
     * that burn isotopes per Burn ({@link Engines.Handle#burnsIsotopes}); its empty tank was previewed with isotopes ({@link #withFuel}), so the GW
     * read as its engine. Seed 131 (loop g10) P0 Y62-Y72: the Mini-Mag Orion (net 13, 1/3 isotope per Burn) at the Bank on an empty tank; the kit
     * priced "out 1 Turns, 3 tanks" to Lagrange #623 on water tanks the GW cannot burn - every Turn's move refused (insufficient Fuel), eleven years.
     */
    public static Ship shipAt(String node, List<EngineInfo> options, com.hf4all.game.model.Fuel fuel, double isoFts) {
        boolean isotopes = isoFts > 1e-9 || fuel != null && "isotope".equals(fuel.grade) && FuelTrack.fuelSteps(fuel) > 0;
        if (!isotopes) options = options.stream().filter(e -> !e.engine().burnsIsotopes()).toList();
        // F2a: above Dry Mass 23 no engine is activated - no ship. Hand b20 s28605 P1 Y56-Y71: the Rocket at the Bank with the GW, the D kit and
        // 8 more cards, Dry Mass 24; the kit priced "fly to Titan" on it, every leg refused, the lean ship (FactoryNetworkGoal change 273) never tried
        options = options.stream().filter(e -> e.dry() <= FuelTrack.MAX_DRY_TO_MOVE).toList();
        EngineInfo best = null;
        List<Engines.Handle> all = new ArrayList<>();
        for (EngineInfo e : options) {
            all.add(e.engine());
            if (best == null || e.net() > best.net()) best = e;
        }
        if (best == null) return null;
        // A Cargo transfer moves both markers by the same mass along the red line (F2b), which is not the same number of steps: seed 7 P1 Y40 had
        // 2 steps at Dry Mass 10 and 1 once the kit made it 12, on a route planned for the 2 with no tank loaded.
        int wet = fuel == null ? FuelTrack.massToStep(best.dry()) : Math.max(FuelTrack.massToStep(best.dry()), FuelTrack.redShift(fuel.wet, best.dry() - fuel.dry));
        // Change 161 (gw-tw-02): an isotope tank (a GW's) takes no water at the Bank - it would mix the isotopes down (F4d) and loadFuel refuses it -
        // as shipOf reads it (isotopeTank). Seed 131 (loop g04) P1 Y64-Y84: the kit priced "out 1 Turns, 1 tanks" on tanks the Rocket never
        // loaded; every leg was refused at 368 for want of fuel and the plan never changed.
        boolean buys = fuel == null || !"isotope".equals(fuel.grade) || FuelTrack.fuelSteps(fuel) <= 0;
        return new Ship(null, node, best.engine(), best.dry(), wet - FuelTrack.massToStep(best.dry()), wet, buys, chosen(all, best.engine()));
    }

    /* ---------------------------------------------------------------- the Crew's craft and routes */

    /**
     * The craft the Crew would fly: the Rocket with the Crew aboard, or at the Bank the Rocket the Crew and the Rocket's
     * cards there would make (synthesized on a copy). Null when the Crew is lost, away without the Rocket, or nothing flies.
     */
    public static Ship crewShip(GameState g, int me, GoalContext ctx) {
        Map<Object, Object> memo = ctx == null ? null : ctx.memo();
        Object sk = memo == null ? null : List.of("crewShipOf", stateKey(g, me));
        if (memo != null && memo.containsKey(sk)) return (Ship) memo.get(sk);
        Ship s = crewShipNow(g, me, ctx);
        if (memo != null) memo.put(sk, s);
        return s;
    }

    /**
     * A cheap identity of the player's position for the per-plan memo: the year, the Turn, the player's stacks (hash of their
     * JSON), Aquas, the Operation and the move. The goals ask for the same ship many times per planner decision.
     */
    public static Object stateKey(GameState g, int me) {
        Player p = g.players.get(me);
        return List.of(g.year, g.turnNo, me, StateCopy.fingerprint(p.stacks).hashCode(), p.aquas, String.valueOf(g.turn == null ? null : g.turn.op), g.move == null);
    }

    private static Ship crewShipNow(GameState g, int me, GoalContext ctx) {
        StateOps.CrewLoc loc = crew(g, me);
        if (loc == null) return null;
        Player p = g.players.get(me);
        if (!StateOps.bankNode(p).equals(loc.node())) return "rocket".equals(loc.key()) ? shipOf(g, me, "rocket", ctx) : null;
        return assembled(g, me, crewKit(g, me, ctx), false, ctx);
    }

    /**
     * The cards the Crew's Rocket takes along from the Bank, so the Crew flies the best ship on the map: the good rocket's best kit of the cards
     * there, once it beats the Crew's own engine by {@code goodRocket.switchMargin}. No card while the Home Bernal goal is active (its ferries stay light).
     */
    public static Predicate<CardInst> crewKit(GameState g, int me, GoalContext ctx) {
        if (ctx == null || FactoryNetworkGoal.homeFirst(g, me, ctx)) return c -> false;
        for (com.hf4all.game.bot.Goal goal : ctx.goals()) {
            if (!(goal instanceof GoodRocketGoal rg) || !rg.params().isEmpty()) continue;
            java.util.Set<Integer> uids = rg.flyingKit(g, me);
            return c -> c.uid != null && uids.contains(c.uid);
        }
        return c -> false;
    }

    /**
     * The Rocket as {@link #assemble(GameOps, Predicate, boolean)} would leave it at the Bank node (synthesized on a copy, the fuel it holds there
     * aboard), so a flight's price sees the ship that flies. Null when the Rocket stands elsewhere, the Crew it needs is away, or nothing flies.
     */
    public static Ship assembled(GameState g, int me, Predicate<CardInst> want, boolean leaveCrew, GoalContext ctx) {
        Player p = g.players.get(me);
        String bank = StateOps.bankNode(p);
        Stack r = p.stacks.rocket;
        if (r != null && !r.node.equals(bank)) return null;
        StateOps.CrewLoc loc = crew(g, me);
        if (!leaveCrew && (loc == null || !bank.equals(loc.node()))) return null;
        List<CardInst> cards = assembledCards(g, me, want);
        if (r != null && (loc != null && "rocket".equals(loc.key())) != leaveCrew && cards.size() == r.cards.stream().filter(c -> c.crew == null).count()) return shipOf(g, me, "rocket", ctx); // nothing to assemble: the Rocket as it stands
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        Object mk = List.of("assembledShip", me, bank, StateCopy.fingerprint(cards), leaveCrew, g.cyclePos);
        List<EngineInfo> options;
        if (m != null && m.containsKey(mk)) {
            @SuppressWarnings("unchecked") List<EngineInfo> hit = (List<EngineInfo>) m.get(mk);
            options = hit;
        } else {
            options = enginesOf(g, me, cards, !leaveCrew);
            if (m != null) m.put(mk, options);
        }
        options = fountainsHeavy(options, cards, ctx); // OT-20
        Ship ship = shipAt(bank, options, r == null ? null : r.fuel, r == null ? 0 : r.isoFtsOr0());
        return ship == null ? null : ship.carrying(cards); // change 232
    }

    /**
     * OT-20 ({@code opening.fountainDry}): the thrust options of a hypothetical Rocket of {@code cards} with the Dry Mass the engine gives it.
     * {@link #enginesOn} reads every heatsink fountain after its first use ({@link FactoryKitGoal#afterFirstUse}, 1 Therm), which is its
     * light side - a Mass lighter too, while the card flies heavy until a burn needs its cooling. The options as they are with the flag off.
     */
    public static List<EngineInfo> fountainsHeavy(List<EngineInfo> options, List<CardInst> cards, GoalContext ctx) {
        if (options.isEmpty() || ctx == null || ctx.params() == null || !ctx.params().opening.fountainDry) return options;
        int more = unusedFountainMass(cards);
        if (more <= 0) return options;
        List<EngineInfo> out = new ArrayList<>(options.size());
        for (EngineInfo e : options) out.add(new EngineInfo(e.engine(), e.net(), e.fuelPerBurn(), Math.min(FuelTrack.MAX_MASS, e.dry() + more)));
        return out;
    }

    /** OT-20: the Mass the unused heatsink fountains among {@code cards} weigh over their light side. */
    static int unusedFountainMass(List<CardInst> cards) {
        int more = 0;
        for (CardInst c : cards) {
            CardInst light = FactoryKitGoal.afterFirstUse(c);
            if (light != c) more += Math.max(0, com.hf4all.game.engine.Cards.stats(c).massOr0() - com.hf4all.game.engine.Cards.stats(light).massOr0());
        }
        return more;
    }

    /** The cards other than Crews the Rocket would hold at the Bank node: its own and those {@code want} accepts from the stacks there (see {@link #assemble(GameOps, Predicate, boolean)}). */
    public static List<CardInst> assembledCards(GameState g, int me, Predicate<CardInst> want) {
        Player p = g.players.get(me);
        String bank = StateOps.bankNode(p);
        List<CardInst> out = new ArrayList<>();
        for (String from : StateOps.STACKS) {
            Stack s = p.stacks.get(from);
            if (s == null || !bank.equals(StateOps.stackNode(p, from)) || (BernalStack.isKey(from) && !BernalStack.isAnchored(s))) continue;
            for (CardInst c : s.cards) if (c.crew == null && !BernalStack.isBernalCard(c) && ("rocket".equals(from) || want.test(c))) out.add(c);
        }
        return out;
    }

    private static boolean bankNode(Player p, String node) { return StateOps.bankNode(p).equals(node); }

    /**
     * Can a stack on {@code node} buy water from the Bank there: only at the player's Bank node, LEO before a Home Bernal is
     * anchored, the Home Bernal's Space after (2B3a: the Aquas are not available in LEO as long as there is a Home Bernal).
     */
    public static boolean sellsFuel(Player p, String node) { return bankNode(p, node); }

    /**
     * Does route {@code r} of {@code ship} end where the craft may stop (the invariant fuel-for-return, WNIOSKI 5): anywhere but a
     * Site of Size 1 or more, or such a Site that is a Bank or a Factory of ours, or one landed on with net thrust above its Size and
     * the liftoff reserve ({@link #liftoffReserve}) left, unless no reserve is needed there ({@link #needsNoReserve}).
     */
    public static boolean landsSafely(GameState g, int me, Ship ship, RoutePlan r, com.hf4all.game.bot.BotParams params) {
        if (!stopsSafely(g, me, ship, r, params)) return false; // change 120: the landings on the way too
        com.hf4all.game.data.GameMap.Node n = com.hf4all.game.data.GameData.get().map.node(r.end);
        Player p = g.players.get(me);
        // FW-06 (the user's rule of 2026-11-13): a stack with our GW/TW refuels only isotopes, only at a Factory of ours of the iso-standard
        // (1C2; never water into its tank, F4d) - so its way back counts to any such Factory, not to any Factory of ours or the Bank. Away from
        // one it keeps the fuel to fly the same way back (at least what this route spends). g82 FW-05 P1 Y59-Y84: the GW Rocket flew from the
        // Bank to our D Factory Hygiea on its last isotopes and stood there with an empty tank to the end (the iso-standard M, Hertha).
        // Only a ship that flies on its GW (every engine of it burns isotopes): a GW aboard that is not working yet, the ship flown on a water
        // engine, refuels water anywhere (g87 FW-07 P0 Y48-Y51: the non-Operational GW in the Rocket barred every flight, stuck-ship wrote the
        // Rocket off with the GW in it).
        if (params.projects.gw.enabled && gwAboard(p, ship.key()) && ship.engines().stream().allMatch(h -> h.burnsIsotopes())) {
            if (GwRocketGoal.isoFactories(g, me).contains(r.end)) return true;
            return r.fuelLeft >= r.fuelSpent;
        }
        if (n == null || !n.isSite() || n.size <= 0 || StateOps.atBank(p, r.end)) return true;
        com.hf4all.game.model.Site site = g.sites.get(r.end);
        if (site != null && site.factory && site.claim != null && site.claim == me) return true;
        if (ship.landing(r).net() <= n.size) return false;
        Stack s = ship.key() == null ? null : p.stacks.get(ship.key());
        return (s != null && needsNoReserve(g, p, s, r.end)) || r.fuelLeft >= liftoffReserve(ship, r, n, params);
    }

    /**
     * Change 120: every Site route {@code r} lands on before its end (a leg that ends on a Site of Size 1 or more) keeps what the invariant
     * fuel-for-return asks there (WNIOSKI 5): an engine with net thrust above its Size and the liftoff reserve ({@link #liftoffReserve}) after
     * the leg, unless it is a Bank, a Factory of ours or a Site the stack refuels on. Seed 109 fix116 P1 Y67-Y72: the kit's route to Titan:
     * Kraken Mare landed on Titan Aerostat with 5 fuel steps (the reserve 9); the network priced "out 2 Turns, 0 tanks", the invariant refused
     * every flight, and the kit stood 2 Turns from its Site until the goal went away.
     */
    public static boolean stopsSafely(GameState g, int me, Ship ship, RoutePlan r, com.hf4all.game.bot.BotParams params) {
        return stopsFuel(g, me, ship, r, params) <= r.fuelLeft + r.fuelSpent;
    }

    /**
     * Change 135: the fuel steps at the start of route {@code r} that keep every landing on the way ({@link #stopsSafely}) at its liftoff
     * reserve - what the tanks loaded at the Bank must hold besides the final landing; 0 with no such landing, {@code Integer.MAX_VALUE}
     * when no engine lifts off from one. Seed 131 fix129 P0 Y51-Y60: the kit's route to Titan: Kraken Mare stops on Size 9 before its
     * Site; the network loaded the 4 tanks of the final landing, and from the first Space on the route failed {@link #stopsSafely} with
     * the fuel aboard: no remembered Site, the target hopped (Phoebe, Rhea, Hertha) and the kit drifted 8 years.
     */
    public static int stopsFuel(GameState g, int me, Ship ship, RoutePlan r, com.hf4all.game.bot.BotParams params) {
        com.hf4all.game.data.GameMap map = com.hf4all.game.data.GameData.get().map;
        Player p = g.players.get(me);
        List<RoutePlan.Leg> legs = r.movingLegs();
        int start = r.fuelLeft + r.fuelSpent, need = 0;
        for (int i = 0; i < legs.size() - 1; i++) {
            RoutePlan.Leg l = legs.get(i);
            com.hf4all.game.data.GameMap.Node n = map.node(l.to());
            if (n == null || !n.isSite() || n.size <= 0 || StateOps.atBank(p, l.to())) continue;
            com.hf4all.game.model.Site site = g.sites.get(l.to());
            if (site != null && site.factory && site.claim != null && site.claim == me) continue;
            Stack s = ship.key() == null ? null : p.stacks.get(ship.key());
            if (s != null && com.hf4all.game.engine.Operations.refuelsOn(g, p, s, l.to())) continue;
            boolean lifts = false;
            for (Engines.Handle h : ship.engines()) if (h.net() > n.size) lifts = true;
            if (!lifts) return Integer.MAX_VALUE;
            need = Math.max(need, start - l.fuelAfter() + liftoffReserve(ship, r, n, params));
        }
        return need;
    }

    /**
     * One landing with stack {@code s} on Site {@code node} needs no fuel kept for the liftoff: a powered liftoff burns none (H6a) and the stack
     * refuels there ({@code Operations.refuelsOn}), or the kit it holds builds its Factory on our Claim, which refuels it. Game L of 2026-11-04.
     */
    /** FW-06: stack {@code key} holds our GW/TW thruster. */
    static boolean gwAboard(Player p, String key) {
        Stack s = key == null ? null : p.stacks.get(key);
        return s != null && s.cards.stream().anyMatch(com.hf4all.game.engine.Isotope::isGw);
    }

    public static boolean needsNoReserve(GameState g, Player p, Stack s, String node) {
        if (com.hf4all.game.engine.Operations.refuelsOn(g, p, s, node)) return true;
        com.hf4all.game.model.Site site = g.sites.get(node);
        return site != null && site.claim != null && site.claim == p.idx && FactoryKitGoal.kitIn(g, p.idx, s, com.hf4all.game.data.GameData.get().map.zoneOf(node)) != null;
    }

    /** The fuel a landing keeps where it cannot refuel: {@code landing.minBurnsReserve} Burns of the thriftiest engine that lifts off from that Size. */
    public static int liftoffReserve(Ship ship, RoutePlan r, com.hf4all.game.data.GameMap.Node n, com.hf4all.game.bot.BotParams params) {
        double cons = ship.landing(r).fuelCons();
        for (Engines.Handle h : ship.engines()) if (h.net() > n.size) cons = Math.min(cons, h.fuelCons());
        return (int) Math.ceil(cons - 1e-9) * params.landing.minBurnsReserve;
    }

    /** Routes of {@code ship} with {@code fuelSteps} aboard from {@code node} at Sunspot position {@code cyclePos} (memoised; null without a planner). */
    public static Routes routes(GoalContext ctx, Ship ship, String node, int fuelSteps, int cyclePos) {
        RoutePlanner planner = ctx == null ? null : ctx.routes();
        if (planner == null || fuelSteps < 0) return null; // 0 steps still fly the free routes (a laser hub's hop to its Claim, seed 7 P0 Y46)
        Routes rt = ctx.routes(new RoutePlanner.Query(node, ship.engines().stream().map(Engines.Handle::spec).toList(), ship.dry(), fuelSteps, cyclePos % 12));
        return rt != null && ship.noAero() ? rt.withoutAerobrake() : rt; // change 232: a Colonist aboard that may not aerobrake (2C4)
    }

    /** {@link #routes(GoalContext, Ship, String, int, int)} for a caller that reads only the routes to {@code target}: a search for that target alone. */
    public static Routes routesTo(GoalContext ctx, Ship ship, String node, int fuelSteps, int cyclePos, String target) {
        RoutePlanner planner = ctx == null ? null : ctx.routes();
        if (planner == null || fuelSteps < 0) return null;
        Routes rt = ctx.routesTo(new RoutePlanner.Query(node, ship.engines().stream().map(Engines.Handle::spec).toList(), ship.dry(), fuelSteps, cyclePos % 12), target);
        return rt != null && ship.noAero() ? rt.withoutAerobrake() : rt; // change 232
    }

    /** The routes of the stack {@code key} from where it stands, with {@code fuelStepsAssumed} aboard (memoised). */
    public static Routes routes(GameState g, int me, GoalContext ctx, String key, int fuelStepsAssumed) {
        Ship s = shipOf(g, me, key, ctx);
        return s == null ? null : routes(ctx, s, s.node(), fuelStepsAssumed, g.cyclePos);
    }

    /** Change 196: in Space a GW Rocket flies on water when that way home is at least this many Turns cheaper than the GW's (the user's rule of 2026-11-11). */
    static final double WATER_MARGIN_TURNS = 1.0;

    /** Stack {@code key} as a {@link Ship}, or null when it does not fly. */
    public static Ship shipOf(GameState g, int me, String key, GoalContext ctx) {
        Map<Object, Object> memo = ctx == null ? null : ctx.memo();
        Object sk = memo == null ? null : List.of("shipOf", key, stateKey(g, me));
        if (memo != null && memo.containsKey(sk)) return (Ship) memo.get(sk);
        Ship s = shipOfNow(g, me, key, ctx, null);
        if (memo != null) memo.put(sk, s);
        if (s != null && ctx != null && "rocket".equals(key) && !bankNode(g.players.get(me), s.node()) && "isotope".equals(GwRocketGoal.flyGrade(g, me))
                && com.hf4all.game.bot.FuelPump.hasWater(g.players.get(me).stacks.rocket)) {
            // Change 196 (gw-tw-07, seed 87247 loop g26 P0 Y67-Y84): the commitment to the Operational GW (change 153) holds only while the GW has
            // a way home - the Rocket left Titan: Ontario Lacus on water (the GW cannot lift off Size 9, gwLiftsOff) for the Bank; at #1141 (no
            // Site) the commitment came back, the GW alone (net 0, 3 isotope steps) had no way on, the Crew (net 12) and Dumbo with 6 water steps,
            // 5 Turns from home, were never read: the Rocket stood there 18 years. The ship on water when only it has the way home - and in
            // Space (no Site) also when its way home is clearly cheaper (the user's rule of 2026-11-11, WATER_MARGIN_TURNS): one leg on, at
            // 1130, the GW alone had a way home over a belt (priced 1.3 against the water's 0.4 from #1141), so every flight from #1141 scored
            // crew-home -0.126 and the Rocket stood there again.
            RoutePlan gwHome = returnHome(g, me, ctx, s);
            com.hf4all.game.data.GameMap.Node n = GameData.get().map.node(s.node());
            if (gwHome == null || n == null || !n.isSite()) {
                Ship w = shipOfNow(g, me, key, ctx, "water");
                RoutePlan wHome = w == null ? null : returnHome(g, me, ctx, w);
                if (wHome != null && (gwHome == null || RoutePrice.of(g, me, ctx, w, ctx.params()).turns(wHome)
                        <= RoutePrice.of(g, me, ctx, s, ctx.params()).turns(gwHome) - WATER_MARGIN_TURNS)) {
                    s = w;
                    if (memo != null) memo.put(sk, s);
                }
            }
        }
        return s;
    }

    private static Ship shipOfNow(GameState real, int me, String key, GoalContext ctx, String force) {
        // Change 153 (the user's rule of 2026-11-09): the Rocket is read as it will fly, its fuel pumped to the grade it flies on
        // (GwRocketGoal.flyGrade, FuelPump); committed to an Operational GW it flies only the GW and the engines that burn nothing.
        // Change 196: {@code force} reads it on that grade instead (shipOf: on water when only that ship has the way home).
        String grade = force != null ? force : "rocket".equals(key) ? GwRocketGoal.flyGrade(real, me) : null;
        GameState g = grade == null || com.hf4all.game.bot.FuelPump.ready(real.players.get(me).stacks.get(key), grade) ? real
                : com.hf4all.game.bot.FuelPump.pumped(real, me, key, grade);
        Player p = g.players.get(me);
        Stack s = p.stacks.get(key);
        if (s == null) return null;
        Engines.Handle e = bestEngine(g, me, key, ctx);
        if (e == null) return null;
        int dry = s.fuel != null ? s.fuel.dry : Math.max(1, StateOps.cargoMass(p, key));
        List<Engines.Handle> engines = "rocket".equals(key) ? rocketEngines(g, me, ctx, e) : List.of(e);
        if ("isotope".equals(grade)) {
            List<Engines.Handle> gw = new ArrayList<>();
            for (Engines.Handle h : engines) if (isotopeEngine(s, h) || h.fuelCons() <= 1e-9) gw.add(h);
            if (gw.stream().anyMatch(h -> isotopeEngine(s, h))) {
                engines = gw;
                Engines.Handle best = null;
                for (Engines.Handle h : gw) if (best == null || h.net() > best.net()) best = h;
                e = best;
            }
        }
        if (bankNode(p, s.node) && com.hf4all.game.bot.FuelPump.isotopes(s) <= 1e-9 && e.burnsIsotopes()) {
            // Change 162 (gw-tw-03): no isotopes aboard at the Bank - the tanks bought here are water, which a GW triangle that burns per Burn
            // cannot fly on (its empty tank was previewed with isotopes, withFuel); the ship is the rest of its engines (see shipAt).
            List<Engines.Handle> water = engines.stream().filter(h -> !h.burnsIsotopes()).toList();
            if (!water.isEmpty()) {
                engines = water;
                Engines.Handle best = null;
                for (Engines.Handle h : water) if (best == null || h.net() > best.net()) best = h;
                e = best;
            }
        }
        return new Ship(key, s.node, e, dry, FuelTrack.fuelSteps(s.fuel), s.fuel != null ? s.fuel.wet : FuelTrack.massToStep(dry), bankNode(p, s.node) && !isotopeTank(s), engines, noAerobrake(s.cards));
    }

    /**
     * FW-17: the Rocket's Dry Mass synced on a hypothetical copy (cards put aboard by a model), Fuel jettisoned as far as the Wet Mass needs
     * (G1f) - the engine's F3a refusal (Wet Mass past 32) escaped the GW model and ended the game (g84 FW-16 Y66: the Outpost's GW merged into
     * a full-tanked Rocket in GwProject's fetch reading). Never throws for the Wet Mass.
     */
    /** CT-08: {@link #syncDryJettison(Player)} for any fuelled stack {@code key} of a copy. */
    public static void syncDryJettison(Player p, String key) {
        if ("rocket".equals(key)) { syncDryJettison(p); return; }
        Stack r = p.stacks.get(key);
        for (int k = 0; k < 64; k++) {
            try {
                StateOps.syncFuelDry(p, key);
                return;
            } catch (com.hf4all.game.engine.RuleError e) {
                if (r == null || r.fuel == null || FuelTrack.fuelSteps(r.fuel) <= 0) throw e;
                r.fuel.wet--; // one Fuel step jettisoned
            }
        }
    }

    public static void syncDryJettison(Player p) {
        Stack r = p.stacks.rocket;
        for (int k = 0; k < 64; k++) {
            try {
                StateOps.syncRocketDry(p);
                return;
            } catch (com.hf4all.game.engine.RuleError e) {
                if (r == null || r.fuel == null || FuelTrack.fuelSteps(r.fuel) <= 0) throw e;
                r.fuel.wet--; // one Fuel step jettisoned
            }
        }
    }

    /** Is this engine of stack {@code s} a GW/TW thruster (it burns only isotopes)? */
    public static boolean isotopeEngine(Stack s, Engines.Handle h) {
        return s != null && h.idx() >= 0 && h.idx() < s.cards.size() && s.cards.get(h.idx()).crew == null && com.hf4all.game.engine.Isotope.isGw(s.cards.get(h.idx()));
    }

    /** The Rocket's engines ({@link #chosen}), read as {@link #bestEngine} reads them. */
    private static List<Engines.Handle> rocketEngines(GameState g, int me, GoalContext ctx, Engines.Handle strongest) {
        Stack s = g.players.get(me).stacks.rocket;
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        Object mk = List.of("rocketEngines", me, StateCopy.fingerprint(s), g.cyclePos);
        if (m != null && m.containsKey(mk)) {
            @SuppressWarnings("unchecked") List<Engines.Handle> hit = (List<Engines.Handle>) m.get(mk);
            return hit;
        }
        GameState c = Sim.asCurrent(g, me);
        withFuel(c, c.players.get(me), "rocket", c.players.get(me).stacks.rocket);
        List<Engines.Handle> out = chosen(Engines.of(c, "rocket"), strongest);
        if (m != null) m.put(mk, out);
        return out;
    }

    /* ---------------------------------------------------------------- fuel */

    /** Tanks to load so a craft of {@code dry} with its Wet Mass chit at mass {@code wetMassNow} holds {@code stepsNeeded} fuel steps (0 when it does). */
    public static int tanksFor(int dry, int wetMassNow, int stepsNeeded) {
        if (stepsNeeded <= 0) return 0;
        Integer wet = FuelTrack.requiredWet(dry, stepsNeeded);
        if (wet == null) return Integer.MAX_VALUE;
        return Math.max(0, wet - wetMassNow);
    }

    /** Fuel steps after loading {@code tanks} onto a craft whose Wet Mass chit stands at step {@code wetStep}. */
    public static int stepsAfter(int fuelSteps, int wetStep, int tanks) {
        int mass = FuelTrack.stepToPos(wetStep).mass();
        return fuelSteps + (FuelTrack.massToStep(Math.min(FuelTrack.MAX_MASS, mass + tanks)) - wetStep);
    }

    /**
     * Change 235: fuel steps after {@code n} refuels of {@code fts} FTs each where the craft stands. A refuel puts all its FTs aboard as cargo
     * first, and the Wet Mass chit moves along the red line (F2b); the engine refuses it when that passes Wet Mass 32 (F3a). There is no part
     * refuel, so the refuels stop at the first one that does not fit. {@link #stepsAfter} only caps the chit, which holds for the tanks
     * loaded at the Bank but not here. Seed 91215 g42 P1 Y58-Y76: the Crew and a refinery on our Factory at 1148, 35 fuel steps, Wet Mass 26 (+7 = 33);
     * the way home needs 36. afterRefuels read "1 refuel, then 5 Turns home", but each Factory refuel (7 FTs) was refused. So no cards-only
     * drop was asked for the Crew alone (2.5 Turns home), and the kit waited in the Hand for 18 years.
     */
    public static int stepsAfterRefuels(int fuelSteps, int wetStep, int fts, int n) {
        int mass = FuelTrack.stepToPos(wetStep).mass(), k = 0;
        while (k < n && mass + fts * (k + 1) <= FuelTrack.MAX_MASS) k++;
        return k == 0 ? fuelSteps : stepsAfter(fuelSteps, wetStep, fts * k);
    }

    /** Load {@code tanks} of water from the Bank into the Rocket standing at the Bank; true when done or nothing to load. */
    public static boolean loadFuel(GameOps ops, String key, int tanks) {
        if (tanks <= 0) return true;
        if (isotopeTank(ops.state().players.get(ops.me()).stacks.get(key))) {
            // water would mix the isotopes down and the GW would not burn it (F4d); a Rocket flying on water pumps them into FTs first (change 153)
            if (!"rocket".equals(key) || !"water".equals(GwRocketGoal.flyGrade(ops.state(), ops.me())) || !com.hf4all.game.bot.FuelPump.to(ops, key, "water")) return false;
            if (isotopeTank(ops.state().players.get(ops.me()).stacks.get(key))) return false;
        }
        // No more than the Fuel Strip takes (F3a), as ContractLoopProject: seed 67232 (hand b09) P2 Y77 asked 24 tanks at Wet Mass 13 - refused
        Player pl = ops.state().players.get(ops.me());
        Stack st = pl.stacks.get(key);
        int wetMass = st == null ? 0 : st.fuel == null ? Math.max(1, StateOps.cargoMass(pl, key)) : FuelTrack.stepToPos(st.fuel.wet).mass();
        tanks = Math.min(tanks, FuelTrack.MAX_MASS - wetMass);
        if (tanks <= 0) return false;
        return ops.exec(Cmd.of("actions.loadFuel", "leo", tanks, "water", key).labeled("fuel: " + tanks + " tanks"));
    }

    /**
     * Can the Crew collect a kit boosted now (to LEO or the Home Bernal): it stands at a Bank or its ship has a way back to one.
     * A kit written off while the Crew is stranded is not boosted again (11 P2 Y70).
     */
    public static boolean crewCanCollect(GameState g, int me, GoalContext ctx) {
        StateOps.CrewLoc loc = crew(g, me);
        if (loc == null) return false;
        if (StateOps.atBank(g.players.get(me), loc.node())) return true;
        Ship ship = crewShip(g, me, ctx);
        return ship != null && returnHome(g, me, ctx, ship) != null;
    }

    /**
     * The fastest safe way back to the player's own Bank node for {@code ship} with the fuel aboard (the remembered one first), or
     * null. Never LEO once a Home Bernal is anchored: no Aquas there (2B3a), an empty tank would strand the ship.
     */
    public static RoutePlan returnHome(GameState g, int me, GoalContext ctx, Ship ship) {
        Player p = g.players.get(me);
        return wayTo(g, me, ctx, ship, List.of(StateOps.bankNode(p)), ship.fuelSteps());
    }

    /**
     * The way to the player's own Bank node ({@link StateOps#bankNode}: the anchored Home Bernal, else LEO) - never an "any Bank"
     * stop short of it: the remembered route first, else the search with the fuel aboard, plus {@code maxTanks} tanks when the
     * ship stands where the Bank sells fuel ({@link #sellsFuel}: never LEO once a Home Bernal is anchored). Null when none.
     */
    /** At most this many refuels ahead where a ship stands: a Strip holds about three Factory refuels. */
    static final int MAX_REFUELS = 4;

    /**
     * FW-13 (the framework's long plans, 2026-11-14): the refuels {@link #afterRefuels} looks ahead - with the projects' plans on, until the Strip
     * is full (at most {@code MAX_REFUELS_PLANS}). Scenario 2 (the GW in the Rocket at our Ganymede Factory, its reactor only at our Io Factory):
     * Io needs 22 water steps, the Rocket stood at 1 and an ISRU refuel there gives 3-4 FTs - six refuels; four read "no way", tripTo found no
     * trip, the GW model no route, stuck-ship wrote the Rocket off (Dumbo to the Hand) and the GW never flew.
     */
    static final int MAX_REFUELS_PLANS = 8;

    static int maxRefuels(com.hf4all.game.bot.BotParams params) { return params != null && params.projects.gw.enabled ? MAX_REFUELS_PLANS : MAX_REFUELS; }

    /**
     * IP-05 ({@code idle.homeBest}, GT-18): a copy of {@code g} (our Turn) with the Rocket's FT cargo poured into its Fuel Strip (G2a, a free
     * action: water FTs into a water or empty tank, isotope FTs into an isotope or empty one); null when it carries none or none pours. A refuel
     * on a Factory that keeps the water as FTs left the tank empty on paper: k1-s82478 P0 on Mercury: North pole read "1 refuel, then 3"
     * before the refuel and "2 refuels, then 3" after it (7 water FTs aboard), so it never refuelled.
     */
    public static GameState ftsPoured(GameState g, int me) {
        Stack r = g.players.get(me).stacks.rocket;
        if (r == null || r.allFts() <= 0) return null;
        GameState c = com.hf4all.game.bot.Sim.asCurrent(g, me);
        boolean poured = false;
        for (String grade : List.of("water", "isotope")) {
            Stack cr = c.players.get(me).stacks.rocket;
            int n = "water".equals(grade) ? cr.ftsOr0() : cr.isoFtsOr0();
            if (n <= 0) continue;
            try {
                GameState t = com.hf4all.game.bot.Sim.copy(c);
                com.hf4all.game.engine.Actions.ftToFuel(t, n, grade, "rocket");
                c = t;
                poured = true;
            } catch (RuntimeException e) {
                // the tank holds the other grade, or the Wet Mass limit: these FTs stay cargo
            }
        }
        return poured ? c : null;
    }

    /**
     * IP-05 ({@code idle.homeBest}, GT-18): {@link #afterRefuels} with each refuel played on a copy as the leaves play it - the option with the
     * most FTs that adds Fuel ({@link #bestRefuel}), the FT cargo poured into the tank ({@link #ftsPoured}), the ship read again
     * ({@link #shipOf}) - so the way after the refuels is the one the Rocket has once it refuelled. The arithmetic reading promised "1 refuel,
     * then 3" on the empty tank at Mercury: North pole (k1-s82478 P0); the refuel played gave 7 water FTs and a 6-Turn way, so the refuel read
     * as a loss against its own promise and was never taken (44 years). Memoised per position.
     */
    /** Routes to {@code to}: targeted {@link #routesTo} for a single endpoint (10x faster), else plain {@link #routes}. */
    private static Routes routesFor(GoalContext ctx, Ship ship, int steps, int cyclePos, List<String> to) {
        if (to.size() == 1) return routesTo(ctx, ship, ship.node(), steps, cyclePos, to.get(0));
        return routes(ctx, ship, ship.node(), steps, cyclePos);
    }

    private static RoutePlan bestLanding(Ship ship, Routes rt, List<String> to, RoutePrice price, GoalContext ctx) {
        if (rt == null) return null;
        RoutePlan best = null;
        for (String node : to) {
            var site = GameData.get().map.node(node);
            for (RoutePlan r : rt.all(node))
                if ((site == null || !site.isSite() || landingNet(ship, r, ctx.params()) > site.size) && (best == null || price.order().compare(r, best) < 0)) best = r;
        }
        return best;
    }

    static Refuelled afterRefuelsPlayed(GameState g, int me, GoalContext ctx, List<String> to) {
        if (to.isEmpty()) return null;
        Map<Object, Object> memo = ctx.memo();
        Object mk = memo == null ? null : List.of("afterRefuelsPlayed", stateKey(g, me), g.cyclePos, List.copyOf(to));
        if (memo != null && memo.containsKey(mk)) { Object v = memo.get(mk); return v instanceof Refuelled r ? r : null; }
        Refuelled out = null;
        GameState c = com.hf4all.game.bot.Sim.asCurrent(g, me);
        record Step(int n, GameState state, Ship ship) {}
        List<Step> snaps = new ArrayList<>();
        try {
            for (int n = 1, max = maxRefuels(ctx.params()); n <= max; n++) {
                c.turn = com.hf4all.game.model.Turn.fresh();
                c.move = null;
                Stack t = c.players.get(me).stacks.rocket;
                List<com.hf4all.game.engine.Operations.RefuelOpt> opts = com.hf4all.game.engine.Operations.refuelOptions(c);
                int idx = -1;
                for (int i = 0; i < opts.size(); i++) {
                    com.hf4all.game.engine.Operations.RefuelOpt o = opts.get(i);
                    if ("rocket".equals(o.key) && o.fts > 0 && gradeAfterRefuel(t, o) != null && (idx < 0 || o.fts > opts.get(idx).fts)) idx = i;
                }
                if (idx < 0) break;
                int before = FuelTrack.fuelSteps(t.fuel) + t.allFts();
                com.hf4all.game.engine.Operations.refuel(c, idx, "rocket", false, null);
                GameState p = ftsPoured(c, me);
                if (p != null) c = p;
                Stack after = c.players.get(me).stacks.rocket;
                if (FuelTrack.fuelSteps(after.fuel) + after.allFts() <= before) break; // the Strip is full
                Ship ship = shipOf(c, me, "rocket", ctx);
                if (ship != null) snaps.add(new Step(n, com.hf4all.game.bot.Sim.copy(c), ship));
            }
        } catch (RuntimeException e) {
            // a refuel the engine refuses (past Wet Mass 32): stop collecting further refuels
        }
        if (!snaps.isEmpty()) {
            // Group consecutive snapshots by weight class (same net thrust -> reachability is monotone in fuelSteps).
            // Probe highest-fuel step of each class first: populates fuelBand cache (earlier steps hit via withFuel) and skips unreachable classes in 1 search.
            int idx = 0;
            while (idx < snaps.size() && out == null) {
                int wc = FuelTrack.weightClass(snaps.get(idx).ship().wetStep()).mod();
                int end = idx;
                while (end + 1 < snaps.size() && FuelTrack.weightClass(snaps.get(end + 1).ship().wetStep()).mod() == wc) end++;
                Step top = snaps.get(end);
                Routes topRt = routesFor(ctx, top.ship(), top.ship().fuelSteps(), top.state().cyclePos, to);
                RoutePlan topBest = bestLanding(top.ship(), topRt, to, RoutePrice.of(top.state(), me, ctx, top.ship(), ctx.params()), ctx);
                if (topBest != null) {
                    for (int i = idx; i < end; i++) {
                        Step st = snaps.get(i);
                        Routes rt = routesFor(ctx, st.ship(), st.ship().fuelSteps(), st.state().cyclePos, to);
                        RoutePlan best = bestLanding(st.ship(), rt, to, RoutePrice.of(st.state(), me, ctx, st.ship(), ctx.params()), ctx);
                        if (best != null) { out = new Refuelled(st.n(), best); break; }
                    }
                    if (out == null) out = new Refuelled(top.n(), topBest);
                }
                idx = end + 1;
            }
        }
        if (memo != null) memo.put(mk, out == null ? "none" : out);
        return out;
    }

    /** The fewest refuels where a ship stands that find it a way on, and that way. */
    public record Refuelled(int refuels, RoutePlan route) {}

    /**
     * The fewest refuels (the most FTs of its options, one an Operation) after which {@code ship} has a route to one of {@code to}, or null. One refuel ahead was not enough: a Rocket
     * three refuels from home at its own Factory read no way, was priced as the write-off, which grows with the fuel aboard, so every refuel scored below zero and it stood there to the
     * end of the game (seed 7 P1 Y50-Y84 on Fortuna, 2026-11-05).
     */
    public static Refuelled afterRefuels(GameState g, int me, GoalContext ctx, Ship ship, List<String> to) {
        if (g.current != me || to.isEmpty()) return null;
        if (ctx != null && ctx.params() != null && ctx.params().idle.homeBest && "rocket".equals(ship.key())) return afterRefuelsPlayed(g, me, ctx, to);
        com.hf4all.game.engine.Operations.RefuelOpt opt = bestRefuel(g, me, ship.key());
        if (opt == null) return null;
        int fts = opt.fts;
        ship = onGrade(g, me, ctx, ship, gradeAfterRefuel(g.players.get(me).stacks.get(ship.key()), opt)); // change 239: the engine that burns the refuel
        if (ship == null) return null;
        RoutePrice price = RoutePrice.of(g, me, ctx, ship, ctx.params());
        int last = ship.fuelSteps();
        List<int[]> stepList = new ArrayList<>();
        for (int n = 1, max = maxRefuels(ctx.params()); n <= max; n++) {
            int steps = stepsAfterRefuels(ship.fuelSteps(), ship.wetStep(), fts, n); // change 235: a refuel past Wet Mass 32 is refused
            if (steps <= last) break; // the Strip is full
            last = steps;
            stepList.add(new int[]{n, steps});
        }
        if (stepList.isEmpty()) return null;
        int dryStep = FuelTrack.massToStep(Math.max(1, ship.dry()));
        int idx = 0;
        while (idx < stepList.size()) {
            int wc = FuelTrack.weightClass(Math.min(FuelTrack.MAX_STEP, dryStep + stepList.get(idx)[1])).mod();
            int end = idx;
            while (end + 1 < stepList.size() && FuelTrack.weightClass(Math.min(FuelTrack.MAX_STEP, dryStep + stepList.get(end + 1)[1])).mod() == wc) end++;
            int[] top = stepList.get(end);
            Routes topRt = routesFor(ctx, ship, top[1], g.cyclePos, to);
            RoutePlan topBest = bestLanding(ship, topRt, to, price, ctx);
            if (topBest != null) {
                for (int i = idx; i < end; i++) {
                    int[] pair = stepList.get(i);
                    Routes rt = routesFor(ctx, ship, pair[1], g.cyclePos, to);
                    RoutePlan best = bestLanding(ship, rt, to, price, ctx);
                    if (best != null) return new Refuelled(pair[0], best);
                }
                return new Refuelled(top[0], topBest);
            }
            idx = end + 1;
        }
        return null;
    }

    /**
     * The net thrust route {@code r}'s last engine lands with. FW-13b (projects on): at the Wet Mass of the landing (the fuel left then, its
     * weight class), with the afterburn the leg plans - read at the mass now, the full tank's class cost a point. Scenario 2c Y52: Dumbo net 8
     * on 26 steps, the route to Io (Size 9) afterburning down to its last steps was refused; the Rocket did land there with it (Y56).
     */
    static int landingNet(Ship ship, RoutePlan r, com.hf4all.game.bot.BotParams params) {
        Engines.Handle h = ship.landing(r);
        if (params == null || !params.projects.gw.enabled) return h.net();
        List<RoutePlan.Leg> legs = r.movingLegs();
        if (legs.isEmpty()) return h.net();
        RoutePlan.Leg last = legs.get(legs.size() - 1);
        int dryStep = FuelTrack.massToStep(ship.dry());
        int classNow = FuelTrack.weightClass(ship.wetStep()).mod(), classThen = FuelTrack.weightClass(dryStep + Math.max(0, last.fuelAfter())).mod();
        return h.net() - classNow + classThen + (last.afterburn() ? h.spec().afterburnThrustGain() : 0);
    }

    /**
     * Change 239 (SS-03): the grade of stack {@code s}'s Fuel after a refuel of option {@code o} where it stands, as {@code RefuelLeaf} does it,
     * or null when the refuel adds no Fuel: water into an isotope tank with Fuel left stays FTs (change 153), into an empty one it is the
     * Fuel and the tank is water; isotopes into a tank of water with Fuel left stay FTs.
     */
    public static String gradeAfterRefuel(Stack s, com.hf4all.game.engine.Operations.RefuelOpt o) {
        boolean iso = "isotope".equals(o.grade);
        String tank = s == null || s.fuel == null ? null : s.fuel.grade;
        boolean isoTank = "isotope".equals(tank), empty = tank == null || FuelTrack.fuelSteps(s.fuel) <= 0;
        if (iso) return empty || isoTank ? "isotope" : null;
        return empty || !isoTank ? "water" : null;
    }

    /** The refuel option of stack {@code key} where it stands with the most FTs that adds Fuel ({@link #gradeAfterRefuel}), or null. */
    public static com.hf4all.game.engine.Operations.RefuelOpt bestRefuel(GameState g, int me, String key) {
        Stack s = g.players.get(me).stacks.get(key);
        com.hf4all.game.engine.Operations.RefuelOpt best = null;
        for (com.hf4all.game.engine.Operations.RefuelOpt o : com.hf4all.game.engine.Operations.refuelOptions(g))
            if (key.equals(o.key) && o.fts > 0 && gradeAfterRefuel(s, o) != null && (best == null || o.fts > best.fts)) best = o;
        return best;
    }

    /**
     * Change 239 (SS-03): {@code ship} as it flies once its tank holds Fuel of {@code grade}: itself when the tank keeps its grade, else read
     * again on a copy with that grade (a GW that burns only isotopes gives no thrust on water), null when nothing flies. Seed 73125 g67 P1
     * Y64-Y76: the Crew's Rocket with the Operational Amat-catalyzed GW and the kit on our Factory at Dione, its isotope tank empty; "1 refuel,
     * then fly the kit to Oberon" (1.36) was read on the GW, the Factory's refuel is water, after it the GW had no Fuel and Oberon was out of
     * reach (2.28 to Hyperion), so the refuel scored a loss every year and the kit never flew.
     */
    public static Ship onGrade(GameState g, int me, GoalContext ctx, Ship ship, String grade) {
        Stack s = g.players.get(me).stacks.get(ship.key());
        if (s == null || s.fuel == null || grade == null) return ship;
        String tank = s.fuel.grade == null ? "water" : s.fuel.grade;
        if (grade.equals(tank) || "dirt".equals(tank)) return ship;
        GameState c = Sim.copy(g);
        c.players.get(me).stacks.get(ship.key()).fuel.grade = grade;
        return shipOf(c, me, ship.key(), ctx);
    }

    /** Can the craft take more fuel: its Wet Mass chit is not at the end of the Strip. */
    public static boolean takesFuel(Ship ship) { return ship.wetMass() < FuelTrack.MAX_MASS; }

    /**
     * The cheapest landing, on the fuel aboard, on a Site where the stack refuels ({@code Operations.refuelsOn}; a Busted Site still does, I6.5); null when it has none.
     * Seed 7 P1 Y60 and P0 Y64: a laser kit on a Lagrange with 0 fuel, the Sites a free flight away Busted, a sure Size 6 claimed out of reach, and the kit written off.
     */
    public static RoutePlan refuelStop(GameState g, int me, GoalContext ctx, Ship ship) {
        Player p = g.players.get(me);
        Stack s = p.stacks.get(ship.key());
        Routes rt = s == null ? null : routes(ctx, ship, ship.node(), ship.fuelSteps(), g.cyclePos);
        if (rt == null) return null;
        RoutePrice price = RoutePrice.of(g, me, ctx, ship, ctx.params());
        RoutePlan best = null;
        for (String node : rt.reachable()) {
            var n = GameData.get().map.node(node);
            if (n == null || !n.isSite() || node.equals(ship.node()) || com.hf4all.game.engine.Operations.isLuna(node) || !com.hf4all.game.engine.Operations.refuelsOn(g, p, s, node)) continue;
            // IP-04 (idle.homeSafe): our Factory takes the landing as landsSafely reads it (the GW Rocket's isotope stop at our iso-standard Factory)
            com.hf4all.game.model.Site site = g.sites.get(node);
            boolean ours = ctx.params().idle.homeSafe && site != null && site.factory && site.claim != null && site.claim == me;
            for (RoutePlan c : rt.all(node)) if ((ours || ship.landing(c).net() > n.size) && (best == null || price.order().compare(c, best) < 0)) best = c;
        }
        return best;
    }

    public static RoutePlan returnToBank(GameState g, int me, GoalContext ctx, Ship ship, int maxTanks) {
        Player p = g.players.get(me);
        int fuel = sellsFuel(p, ship.node()) ? stepsAfter(ship.fuelSteps(), ship.wetStep(), maxTanks) : ship.fuelSteps();
        return wayTo(g, me, ctx, ship, List.of(StateOps.bankNode(p)), fuel);
    }

    /** The cheapest route of {@code ship} to one of {@code banks} with {@code fuel} steps ({@link RoutePrice}; the remembered one first; one leg when no riskier and at most a Turn dearer). */
    private static RoutePlan wayTo(GameState g, int me, GoalContext ctx, Ship ship, List<String> banks, int fuel) {
        if (ctx != null) for (String node : banks) { // the route the flight home was chosen on, continued
            RoutePlan m = ctx.remembered(ship.key(), ship.node(), ship.fuelSteps(), g.cyclePos, node);
            if (m != null) return m;
        }
        Routes rt = routes(ctx, ship, ship.node(), fuel, g.cyclePos);
        if (rt == null) return null;
        RoutePrice price = RoutePrice.of(g, me, ctx, ship, ctx.params());
        RoutePlan back = null;
        for (String node : banks) {
            RoutePlan r = price.best(rt, node);
            if (r != null && (back == null || price.order().compare(r, back) < 0)) back = r;
        }
        if (back == null || back.movingLegs().size() <= 1) return back;
        // A one-leg route home, when there is one no riskier: no stop from which nothing continues (7 P0 Y71: 482 -> 80 in one Burn).
        RoutePlan one = null;
        for (String node : banks) for (RoutePlan r : rt.all(node)) {
            if (r.movingLegs().size() != 1 || r.hazards > back.hazards || r.worstBelt > back.worstBelt) continue;
            if (one == null || price.order().compare(r, one) < 0) one = r;
        }
        return one != null && price.turns(one) <= price.turns(back) + 1 ? one : back;
    }
}
