package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.bot.goals.leaf.RefuelLeaf;
import com.hf4all.game.bot.goals.leaf.WriteOffLeaf;
import com.hf4all.game.engine.Actions;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import com.hf4all.game.util.Json;

import java.util.ArrayList;
import java.util.List;

/**
 * Bring the Crew home (WNIOSKI 5: never strand a Human), the goal {@code crew-home} ("home" is any of the player's Banks in the
 * sense of {@link StateOps#bankNode}: the anchored Home Bernal, else LEO): when the Crew's Rocket stands away from that node, the
 * distance is the one stored route there ({@link RocketKit#returnToBank}: the remembered rest of the flight first, LEO's fuel for
 * the last hop when it stands in LEO), {@code turns(back) + aquas(tanks + FINAO per Hazard)}, flown leg by leg by the flight leaf
 * (an intermediate stop only where the stored route goes on with the fuel aboard); with no such route the refuels where it stands
 * and the way home after it ({@code turns(1 + route)}); with none for the whole ship the Crew alone, its cargo decommissioned to the Hand (change 167,
 * {@link #dropped}: {@code turns(1 + cards + refuels + route)}, the write-off of the cards asked), else the write-off; 0 at the Bank node. The goals that fly the Crew out (the first factory)
 * outweigh it while they still gain; once their target is done, this goal flies the Crew home. Importance:
 * {@code crewHome.priority}, 0 while the Crew carries a factory kit (a Crew turned back halfway
 * by this goal's own distance parked for 42 years, seed 19 P0 Y19-Y61).
 */
public final class CrewHomeGoal implements Goal {

    public static final String ID = "crew-home";

    private final BotParams params;
    private final Currency cur;
    private GoalContext ctx;

    public CrewHomeGoal(BotParams params) {
        this.params = params;
        this.cur = new Currency(params);
    }

    @Override public String id() { return ID; }

    /** The goal's factory (BOT-KONCEPCJA-3, layer 2, {@code crew-home[bank=any]}): one instance, the standing one in the goal list. */
    public static com.hf4all.game.bot.GoalFactory factory(BotParams params) {
        return new com.hf4all.game.bot.GoalFactory() {
            @Override public String name() { return ID; }
            @Override public int layer() { return CAPABILITY; }
            @Override public java.util.Set<String> boostsTo() { return java.util.Set.of(RefuelLeaf.NAME, FlightLeaf.NAME, WriteOffLeaf.NAME); }
            @Override public java.util.Map<String, String> identity(java.util.Map<String, String> p) { return java.util.Map.of(); }
            @Override public Goal create(java.util.Map<String, String> p) { return new CrewHomeGoal(params); }
        };
    }

    /** v2 adapter: layer 2 of the goal DAG (BOT-KONCEPCJA-3, section 8, fragment 1). */
    @Override public int layer() { return CAPABILITY; }

    @Override public void begin(GoalContext ctx) { this.ctx = ctx; }

    /** Active with the Crew in play, unless its Rocket is stuck or parked for a rescue: then {@link StuckShipGoal} owns it (one owner per cost). */
    @Override public boolean active(GameState g, int me) {
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        return loc != null && !RocketKit.inOutpost(loc) && !("rocket".equals(loc.key()) && StuckShipGoal.stuck(g, me, ctx, "rocket", params));
    }

    /** 0 while the Crew flies for a target or with a kit: the way home is in the price of that trip (one owner per cost). */
    @Override public double importance(GameState g, int me) { return busy(g, me) ? 0 : params.crewHome.priority; }

    /** The Crew carries a factory kit: the way home is in the price of that trip. */
    private boolean busy(GameState g, int me) { return FactoryNetworkGoal.kitWithCrew(g, me); }

    /** The Crew in its Rocket away from the Bank (null otherwise). */
    private RocketKit.Ship away(GameState g, int me) {
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        if (loc == null || !"rocket".equals(loc.key())) return null;
        Player p = g.players.get(me);
        if (StateOps.bankNode(p).equals(loc.node())) return null;
        return RocketKit.shipOf(g, me, "rocket", ctx);
    }

    @Override public double distance(GameState g, int me) { return raw(g, me) + Glitches.penalty(g, me, cur, params, "rocket"); }

    @Override public java.util.Set<String> boostsTo() { return java.util.Set.of(RefuelLeaf.NAME, FlightLeaf.NAME, WriteOffLeaf.NAME); }

    /**
     * The dependency on the Glitch repair for the stacks this goal relies on ({@link Glitches#boost}) and, with the Crew's Rocket
     * away, the asks: every refuel where it stands (each scored as the difference of the way home without and with its fuel), the
     * flight home; the cards-only write-off when only the Crew alone gets home ({@link #dropped}, change 167). No write-off of the Crew: a
     * Rocket with no way home is stuck, and {@link StuckShipGoal} decides (fragment 9).
     */
    @Override public List<Boost> boosts(GameState g, int me, GoalContext c) {
        List<Boost> out = new ArrayList<>(Glitches.boost(g, me, this, params, "rocket"));
        if (g.current != me || g.move != null || g.pending != null) return out;
        RocketKit.Ship ship = away(g, me);
        if (ship == null) return out;
        out.add(Asks.refuel(this, params, "rocket", java.util.Map.of(), "refuel for the way home"));
        RoutePlan back = home(g, me, ship);
        if (back != null && !StateOps.hasMoved(g, "rocket"))
            out.add(Asks.flight(this, params, "rocket", StateOps.bankNode(g.players.get(me)), null, FlightLeaf.Plan.of(back, tanks(g, me, ship, back), null), "fly the Crew home from " + ship.node()));
        if (back == null && RocketKit.afterRefuels(g, me, ctx, ship, List.of(StateOps.bankNode(g.players.get(me)))) == null && dropped(g, me) != null)
            out.add(Asks.writeOff(this, params, "rocket", false, "only the Crew alone gets home: its cargo to the Hand"));
        return out;
    }

    /** The distance without the Glitch penalty of the stacks the goal relies on ({@link Glitches}). */
    double raw(GameState g, int me) {
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        if (loc == null || StateOps.bankNode(g.players.get(me)).equals(loc.node())) return 0;
        Stack held = g.players.get(me).stacks.get(loc.key());
        if (BernalStack.isKey(loc.key()) && !BernalStack.isAnchored(held)) return 0; // riding in the Bernal Stack: the Home Bernal goal brings it home
        if (params.idle.homeBest && "rocket".equals(loc.key()) && g.current == me) { // IP-05 (GT-18): the FT cargo poured into the tank first
            GameState poured = RocketKit.ftsPoured(g, me);
            if (poured != null) return raw(poured, me);
        }
        RocketKit.Ship ship = away(g, me);
        if (ship == null) return WriteOff.cost(g, me, loc.key(), cur, params);
        RoutePlan back = home(g, me, ship);
        if (back == null) { // refuels where it stands (an ISRU card on a watered Site, the Crew's own, a Factory) first, then the way home
            RocketKit.Refuelled after = RocketKit.afterRefuels(g, me, ctx, ship, List.of(StateOps.bankNode(g.players.get(me))));
            if (after != null) return cur.turns(after.refuels() + RoutePrice.of(g, me, ctx, ship, params).turns(after.route()));
            // The Crew alone, its cargo decommissioned to the Hand (a kit that stays at a Factory is left behind): the drop, its refuels, its route.
            Dropped d = dropped(g, me);
            if (d != null) return cur.turns(d.steps());
            return WriteOff.cost(g, me, "rocket", cur, params); // stranded: the price of giving the Rocket up (stuck-ship decides)
        }
        double now = cur.turns(RoutePrice.of(g, me, ctx, ship, params).turns(back));
        if (params.idle.homeBest) { // IP-05 (GT-18): the refuels' way when it is the better one (a refuel then read as no loss)
            RocketKit.Refuelled after = RocketKit.afterRefuels(g, me, ctx, ship, List.of(StateOps.bankNode(g.players.get(me))));
            if (after != null) now = Math.min(now, cur.turns(after.refuels() + RoutePrice.of(g, me, ctx, ship, params).turns(after.route())));
        }
        return now;
    }

    /**
     * Change 167: the Crew's Rocket stands away from the Bank with cargo aboard and no way home for the whole ship, not even after the refuels
     * where it stands: only the Crew alone gets home ({@link #dropped}). A card made into the Rocket there is dropped again: {@code EtProduceLeaf}
     * reads this on the position after the production (seed 23 g09 replay P1 Y68-Y72: a Solar Carbotherm made into the dropped Rocket at Dione,
     * decommissioned, made again, for 4 years).
     */
    public static boolean onlyCrewGetsHome(GameState g, int me, GoalContext ctx, BotParams params) {
        if (ctx == null || g.current != me) return false;
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        if (r == null || StateOps.bankNode(p).equals(r.node) || r.cards.stream().noneMatch(c -> c.crew != null && c.crew.equals(p.crew))
                || r.cards.stream().allMatch(c -> c.crew != null)) return false;
        RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
        if (ship == null) return false;
        if (RocketKit.returnToBank(g, me, ctx, ship, params.factoryNetwork.maxFuelTanks) != null) return false;
        return RocketKit.afterRefuels(g, me, ctx, ship, List.of(StateOps.bankNode(p))) == null;
    }

    /**
     * The Crew's way home once the Rocket's cargo is in the Hand: the cards dropped, the refuels where it stands and the route's price in Turns.
     * {@link #steps}: one Turn for the drop and one per card it puts in the Hand (a Turn per patent is what the Hand's room costs, hand-hygiene:
     * priced as one Turn, the drop of 2 cards lost to the Hand's room for 3 years, seed 23 g12 replay P0 Y39-Y42 on Lagrange #357), then the
     * refuels and the route.
     */
    record Dropped(int cards, int refuels, double turns) {
        double steps() { return 1 + cards + refuels + turns; }
    }

    /**
     * Change 167: the Crew's Rocket away from the Bank whose whole ship has no way home, not even after the refuels where it stands, while the
     * Crew alone has one - its cargo decommissioned to the Hand (played on a copy: the engine's Fuel Strip after the drop), then the refuels
     * there, then the route; null otherwise, and never while the Rocket carries the factory kit (it flies on to its Site) or a GW thruster
     * (it waits on our Factory for its supports, {@link StuckShipGoal}). Seed 23 P1 Y60-Y84 (g09): the Rocket on our Factory at Dione with
     * the Crew, a dry mass of 15 on a 17-step Strip, the Crew's 9 fuel per Burn and a solar Hall Effect dead at Saturn: no way home, the next
     * kit "waited for a ship" in the Hand for 24 years; the Crew alone, after 4 refuels at the Factory, is home in 5 Turns. Memoised per position.
     */
    Dropped dropped(GameState g, int me) { return dropped(g, me, ctx, params); }

    /** {@link #dropped(GameState, int)} for any goal (the factory network prices the Rocket's way home by it). */
    static Dropped dropped(GameState g, int me, GoalContext ctx, BotParams params) {
        if (ctx == null || g.current != me || g.move != null || g.pending != null) return null;
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        if (r == null || r.cards.stream().noneMatch(c -> c.crew != null && c.crew.equals(p.crew)) || r.cards.stream().allMatch(c -> c.crew != null)) return null;
        if (r.cards.stream().anyMatch(com.hf4all.game.engine.Isotope::isGw) || FactoryNetworkGoal.kitAboard(g, me)) return null;
        java.util.Map<Object, Object> m = ctx.memo();
        Object mk = List.of("crewDropped", me, RocketKit.stateKey(g, me), g.cyclePos);
        if (m != null && m.containsKey(mk)) return (Dropped) m.get(mk);
        Dropped out = null;
        try {
            GameState c = Json.read(Json.write(g), GameState.class);
            Stack cr = c.players.get(me).stacks.rocket;
            int cards = 0;
            for (int i = cr.cards.size() - 1; i >= 0; i--) if (cr.cards.get(i).crew == null) { Actions.voluntaryDecommission(c, "rocket", i); cards++; }
            RocketKit.Ship alone = RocketKit.shipOf(c, me, "rocket", ctx);
            if (alone != null) {
                RoutePrice price = RoutePrice.of(c, me, ctx, alone, params);
                RoutePlan back = RocketKit.returnToBank(c, me, ctx, alone, params.factoryNetwork.maxFuelTanks);
                if (back != null) out = new Dropped(cards, 0, price.turns(back));
                else {
                    RocketKit.Refuelled after = RocketKit.afterRefuels(c, me, ctx, alone, List.of(StateOps.bankNode(c.players.get(me))));
                    if (after != null) out = new Dropped(cards, after.refuels(), price.turns(after.route()));
                }
            }
        } catch (RuntimeException e) {
            out = null; // a card the engine does not let go
        }
        if (m != null) m.put(mk, out);
        return out;
    }

    /** The one stored route to the Bank node ({@link RocketKit#returnToBank}, tanks bought where the Rocket stands at a Bank). */
    private RoutePlan home(GameState g, int me, RocketKit.Ship ship) { return RocketKit.returnToBank(g, me, ctx, ship, params.factoryNetwork.maxFuelTanks); }

    /** The tanks the route needs beyond the fuel aboard (bought where the Bank sells fuel, {@link RocketKit#sellsFuel}), 0 elsewhere. */
    static int tanks(GameState g, int me, RocketKit.Ship ship, RoutePlan back) {
        return RocketKit.sellsFuel(g.players.get(me), ship.node()) && back.fuelSpent > ship.fuelSteps() ? RocketKit.tanksFor(ship.dry(), ship.wetMass(), back.fuelSpent) : 0;
    }

    @Override public String status(GameState g, int me) {
        double d = distance(g, me);
        return d > 0 ? String.format(java.util.Locale.ROOT, "the Crew is away (distance %.2f)", d) : null;
    }

}
