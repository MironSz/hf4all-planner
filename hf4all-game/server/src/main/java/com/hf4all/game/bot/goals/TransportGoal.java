package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.GoalId;
import com.hf4all.game.bot.goals.leaf.AquasLeaf;
import com.hf4all.game.bot.goals.leaf.BoostLeaf;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.bot.goals.leaf.RefuelLeaf;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Getting a cargo somewhere, the goal {@code transport[cargo=bernal|kit|support|fuel|colonist:PROFESSION|..., stack=KEY, to=NODE|bank,
 * route=fast|safe]} (BOT-KONCEPCJA-3, section 3, layer 2): the compound steps v2 did in one macro-action or in the ferries - the
 * cargo boosted from the Hand at the Bank, the stack assembled and fuelled, the flight leg by leg (route memory), the hand-over
 * on arrival. The booster's {@link Plan} (the payload) names the cards, the stack's route and the hand-over; boost parameters
 * {@code mass} (the cargo's, for the ship that carries it) and {@code back} ({@code any-bank}: never strand the ship). A Colonist's
 * transport ({@code colonist:PROFESSION}) prices its mass and the Turns like any other cargo (spec section 5; its boosters come
 * with the strategic goals).
 * <pre>
 *   distance = turns(1) + aquas(Mass) of the cargo's cards still in the Hand
 *            + the flight's distance while the stack is not there ({@link FlightLeaf#bestDistance}: the Turns left on the cheaper of
 *              the route from where the stack stands - the booster's or the remembered rest - and a fresh search from there, plus
 *              aquas(tanks + FTs + FINAO) and the belt risk; the write-off without a route), turns(1) while the stack is not on the map,
 *              plus the asked route's price when one was asked (a stack written off has not delivered its cargo)
 *            + the way home and the whole flight again for a kit the Crew flew away from
 * </pre>
 * The flight part is fine-grained (fragment 7): every leg flown along the route gains its Turns, a leg off the route loses what
 * the new route from there costs more.
 * Boosts: the boost of the cards ({@code boost} MID), the flight ({@code flight} HIGH), the hand-over or the fuel
 * ({@code refuel} MID), the Aquas the flight's tanks and FINAO take beyond the purse ({@code aquas[amount]} MID), the Glitch repair
 * of the stack ({@code glitch-repair} MID), a ship for the mass ({@code good-rocket} MID, also without a route) and the fuel where
 * the stack stands away from a Bank ({@code refuel} MID) when no route is left.
 * The factory kit's rendezvous ({@code cargo=kit}): there is one Rocket, so while it is away from the Bank node without the kit the kit
 * waits (in the Hand, or boosted at the Bank): the transport asks {@code crew-home} HIGH first when the Crew rides it, else the Rocket's
 * flight home; the kit flies once the Rocket is free, and leg after leg from wherever the Rocket carrying it stands
 * ({@link FactoryNetworkGoal#kitAboard}).
 */
public final class TransportGoal extends Capability {

    public static final String NAME = "transport";

    /**
     * The booster's plan: the Hand cards to boost first ({@code boostTo}: leo, home, bernal; {@code into}: the stack they join;
     * {@code reserve}: Aquas kept; {@code check}: the booster's veto), the flight of the stack ({@code flight}: its plan, null = the
     * leaf's own route), the hand-over or fuel on arrival ({@code refuel}: a refuel leaf's parameters, null = none).
     */
    public record Plan(List<String> cards, String boostTo, String into, int reserve, BoostLeaf.Plan check, FlightLeaf.Plan flight,
                       Map<String, String> refuel) {
        /** A flight only. */
        public static Plan flight(FlightLeaf.Plan flight) { return new Plan(List.of(), null, null, 0, null, flight, null); }

        /** A boost of Hand cards only. */
        public static Plan boost(List<String> cards, String boostTo, String into, int reserve, BoostLeaf.Plan check) {
            return new Plan(cards, boostTo, into, reserve, check, null, null);
        }

        /** A hand-over only. */
        public static Plan handOver(Map<String, String> refuel) { return new Plan(List.of(), null, null, 0, null, null, refuel); }
    }

    public TransportGoal(Map<String, String> args, BotParams params) { super(NAME, args, params); }

    private static final Set<String> EDGES = Set.of(BoostLeaf.NAME, FlightLeaf.NAME, RefuelLeaf.NAME, GlitchRepairGoal.ID, GoodRocketGoal.NAME, CrewHomeGoal.ID, AquasLeaf.NAME);

    public static GoalFactory factory(BotParams params) {
        return factory(NAME, EDGES, p -> {
            Map<String, String> id = new LinkedHashMap<>();
            for (String k : List.of("cargo", "stack", "to", "route")) if (p.containsKey(k)) id.put(k, p.get(k));
            return id;
        }, p -> new TransportGoal(p, params));
    }

    /** The transport parameters ({@code route} null: none). */
    public static Map<String, String> args(String cargo, String stack, String to, String route) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("cargo", cargo);
        m.put("stack", stack);
        m.put("to", to);
        if (route != null) m.put("route", route);
        return m;
    }

    @Override public Set<String> boostsTo() { return EDGES; }

    private String stack() { return arg("stack", "rocket"); }

    private String to() { return arg("to", FlightLeaf.BANK); }

    /** The flight of the booster's plan, or null. */
    private FlightLeaf.Plan flightPlan() {
        Plan plan = payload(Plan.class);
        return plan == null ? null : plan.flight();
    }

    @Override public boolean satisfies(GameState g, int me, Map<String, String> p) { return there(g, me, p, flightPlan()); }

    @Override public boolean satisfiedBy(GameState g, int me, com.hf4all.game.bot.Boost b) {
        return there(g, me, b.params(), b.payload() instanceof Plan plan ? plan.flight() : flightPlan());
    }

    private static boolean there(GameState g, int me, Map<String, String> p, FlightLeaf.Plan flight) {
        String node = FlightLeaf.craftNode(g, me, p.getOrDefault("stack", "rocket"), flight);
        String to = p.getOrDefault("to", FlightLeaf.BANK);
        if (node == null) return false;
        return FlightLeaf.BANK.equals(to) ? StateOps.atBank(g.players.get(me), node) : to.equals(node);
    }

    /** The plan's cards still in the Hand. */
    private List<String> inHand(GameState g, int me, Plan plan) {
        List<String> out = new ArrayList<>();
        if (plan == null) return out;
        for (String id : plan.cards()) if (g.players.get(me).hand.contains(id)) out.add(id);
        return out;
    }

    @Override public double distance(GameState g, int me) {
        Plan plan = payload(Plan.class);
        double d = 0;
        List<String> hand = inHand(g, me, plan);
        if (!hand.isEmpty()) {
            int mass = 0;
            for (String id : hand) mass += com.hf4all.game.engine.Cards.massOf(CardInst.patent(id, "w", 0));
            d += cur.turns(1) + cur.aquas(mass);
        }
        if (satisfies(g, me, params()) || !place()) return d;
        FlightLeaf f = flight(plan);
        boolean routed = plan != null && plan.flight() != null && plan.flight().route() != null;
        if (FlightLeaf.craftNode(g, me, stack(), flightPlan()) == null) // not on the map: with a route asked for, the stack was and its flight is still ahead (a write-off delivers nothing)
            return d + cur.turns(1) + (routed ? f.priced(g, me, plan.flight()) : 0);
        if (kitLeftBehind(g, me)) { // the Crew flew off without the kit: the way home first, then the whole flight
            FlightLeaf home = new FlightLeaf(FlightLeaf.args(stack(), StateOps.bankNode(g.players.get(me)), null), params); // the Crew's own Bank node, as crew-home asks
            home.begin(ctx);
            return d + home.bestDistance(g, me) + (routed ? f.priced(g, me, plan.flight()) : f.bestDistance(g, me));
        }
        return d + f.bestDistance(g, me);
    }

    /** A kit bound for a Site while the Rocket is away from the Bank node without it (the rendezvous at the Bank is not such a flight). */
    private boolean kitLeftBehind(GameState g, int me) {
        return "kit".equals(arg("cargo", null)) && !FlightLeaf.BANK.equals(to()) && !to().equals(StateOps.bankNode(g.players.get(me)))
                && !FactoryNetworkGoal.rocketFree(g, me) && !FactoryNetworkGoal.kitAboard(g, me);
    }

    /** The destination is a Space of the map or any Bank (not a choice left to the booster, like a free Home Orbit). */
    private boolean place() { return FlightLeaf.BANK.equals(to()) || com.hf4all.game.data.GameData.get().map.node(to()) != null; }

    /** The parameters of the flight this transport asks for. */
    private Map<String, String> flightArgs() {
        Map<String, String> m = FlightLeaf.args(stack(), to(), boostArg("back"));
        if (arg("route", null) != null) m.put("route", arg("route", null));
        return m;
    }

    /**
     * The flight leaf as this transport's distance reads it: the same route choice as the leaf asked for (the booster's route
     * from where the stack stands, else the remembered rest, else its own search), bound to the context.
     */
    private FlightLeaf flight(Plan plan) {
        Map<String, String> m = flightArgs();
        FlightLeaf f = new FlightLeaf(m, params);
        f.begin(ctx);
        f.receive(null, -1, List.of(Boost.of(GoalId.of(this), FlightLeaf.NAME, m, Boost.Strength.HIGH, null).with(plan == null ? null : plan.flight())));
        return f;
    }

    @Override public String status(GameState g, int me) { return arg("cargo", "?") + " by the " + stack() + " to " + to() + (satisfies(g, me, params()) ? ": there" : ""); }

    @Override public List<Boost> boosts(GameState g, int me, GoalContext c) {
        List<Boost> out = new ArrayList<>();
        if (!ourTurn(g, me)) return out;
        Plan plan = payload(Plan.class);
        String note = null;
        for (Boost b : incoming) if (b.note() != null) { note = b.note(); break; }
        List<String> hand = inHand(g, me, plan);
        Player p = g.players.get(me);
        if ("kit".equals(arg("cargo", null)) && !FactoryNetworkGoal.rocketFree(g, me) && !FactoryNetworkGoal.kitAboard(g, me)) { // the rendezvous: the Rocket comes home first
            StateOps.CrewLoc crew = RocketKit.crew(g, me);
            if (crew != null && "rocket".equals(crew.key())) {
                out.add(ask(CrewHomeGoal.ID, Map.of(), Boost.Strength.HIGH, "the Crew home to fly the factory kit"));
                return out;
            }
        }
        if (!hand.isEmpty()) {
            Map<String, String> m = BoostLeaf.args(plan.cards(), plan.boostTo(), plan.into());
            if (plan.reserve() > 0) m.put("reserve", String.valueOf(plan.reserve()));
            out.add(ask(BoostLeaf.NAME, m, Boost.Strength.MID, note).with(plan.check()));
            return out;
        }
        if (plan != null && plan.refuel() != null) out.add(ask(RefuelLeaf.NAME, plan.refuel(), Boost.Strength.MID, note));
        Stack s = p.stacks.get(stack());
        String mass = boostArg("mass");
        if (place() && !satisfies(g, me, params()) && FlightLeaf.craftNode(g, me, stack(), flightPlan()) != null && (plan == null || plan.refuel() == null)) {
            out.add(ask(FlightLeaf.NAME, flightArgs(), Boost.Strength.HIGH, note).with(plan == null ? null : plan.flight()));
            FlightLeaf f = flight(plan);
            int need = f.aquasNeeded(g, me);
            // The tanks and FINAO are the flight's, in the purse or not (change 244, B008: seed 26883 g70 P0 Y61, 12 Aquas and the kit's 7 tanks to
            // Lagrange #646 in it, asked for only once short: a boost for room in the Hand took 8 of them and the kit flew at Y68 - the purse held
            // for it is what AquasLeaf.free keeps from such boosts).
            if (need > 0)
                out.add(ask(AquasLeaf.NAME, Map.of("amount", String.valueOf(need + params.economy.reserveAquas), "by", String.valueOf(g.year)), Boost.Strength.MID,
                        need + " Aquas of tanks and FINAO for the " + arg("cargo", "?") + "'s flight"));
            if (!f.routed(g, me) && s != null) { // no route: a ship that carries the mass, and the fuel where the stack stands
                if (mass == null && "rocket".equals(stack())) mass = String.valueOf(StateOps.cargoMass(p, stack()));
                if (!StateOps.atBank(p, s.node)) out.add(ask(RefuelLeaf.NAME, Map.of("stack", stack()), Boost.Strength.MID, "fuel for the " + arg("cargo", "?") + ": no route from here"));
            }
        }
        if (s != null && s.glitch) out.add(ask(GlitchRepairGoal.ID, Map.of("stack", stack()), Boost.Strength.MID, "the " + stack() + " carries " + arg("cargo", "?")));
        if (mass != null && "rocket".equals(stack())) out.add(ask(GoodRocketGoal.NAME, Map.of("mass", mass), Boost.Strength.MID, "a ship for " + mass + " Mass of " + arg("cargo", "?")));
        return out;
    }

    /** A boost parameter outside the identity (the first boost that has it), or null. */
    private String boostArg(String key) {
        for (Boost b : incoming) if (b.params().containsKey(key)) return b.params().get(key);
        return null;
    }
}
