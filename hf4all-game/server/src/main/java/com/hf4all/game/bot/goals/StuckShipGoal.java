package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.BeltRisk;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalId;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.Routes;
import com.hf4all.game.bot.goals.leaf.AquasLeaf;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.bot.goals.leaf.RescueLeaf;
import com.hf4all.game.bot.goals.leaf.WriteOffLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Actions;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import com.hf4all.game.util.Json;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Free a stuck ship, the goal {@code stuck-ship[stack=KEY]} (BOT-KONCEPCJA-3, section 9; layer 1, one per stack that can fly: the
 * Rocket and the Bernal Stacks). The single owner of what to do with a stack that is stuck: no other goal asks a write-off that
 * takes the Crew along.
 * <p>
 * <b>Stuck</b> ({@link #stuck}): the stack stands away from a help point - the Bank node ({@link StateOps#bankNode}), a Factory of
 * ours, or any Space where it can refuel now (an ISRU card aboard on a watered Site, the Crew's own included) - and no route of
 * the planner's budget ({@code planner.maxTurns}) takes it, nor the Crew alone with the cargo dropped, to one with the fuel aboard.
 * An anchored Bernal is never stuck. Computed once per position (memoised in the context). The goal is active once the stack was in
 * trouble (stuck, or parked for its rescue) at the start of more than {@code stuckShip.confirmTurns} real Turns in a row (a stack
 * stuck for one Turn by a transient reason, an unpaid tank, is not rescued at once).
 * <p>
 * <b>The variants</b>, each priced through the {@link Currency}; the cheapest is boosted HIGH, the others LOW, so the planner can
 * switch when the prices change:
 * <ol>
 *   <li>(section 9, variant 1, the Rocket only) <b>rescue</b>: the stuck Rocket parked as an Outpost where it stands
 *       ({@link RescueLeaf}: its Fuel into FTs, {@code actions.swapRocket}, G1e - legal anywhere, a free action; the Rocket slot is
 *       freed), a relief Rocket built at the Bank ({@link #reliefShips}: one thruster and the supports it needs, no Crew: the cards
 *       already at the Bank first, the Hand's boosted only for what they lack) carrying the FTs the stuck stack lacks, flown to it
 *       ({@code transport[cargo=fts, stack=rocket, to=Space]}, the relief ship's cargo and tanks in the plan; {@code good-rocket[mass]}
 *       LOW for a better one), then the rendezvous ({@link RescueLeaf}: the relief ship's cards, Fuel and FTs into the Outpost, the
 *       swap back, the FTs into Fuel). Priced {@code turns(wait + relief route + 1) + aquas(the FTs + the relief tanks + the boost of
 *       its cards + FINAO)}; available when a relief ship has a route of {@code planner.maxTurns} that is sure to arrive
 *       ({@link #sureToArrive}), now or after a wait at the Bank, with the FTs (at most {@code stuckShip.maxRescueFts}) that take the
 *       merged ship to a help point. It leaves with all its tanks, FTs and FINAO in the purse;</li>
 *   <li>(variant 3) <b>water</b>: a Site in reach where an Operational ISRU card aboard refuels (ISRU at most the hydration; no
 *       Claim needed, I5b): {@code turns(route + 1) + aquas(FINAO x Hazards) + the belt risk}; asks {@code flight[stack, to=Site]};
 *       on the Site the stack is no longer stuck and the goals that fly it refuel there;</li>
 *   <li>(change 199) <b>outpost</b>: the Crew's Rocket marooned on a Factory of ours ({@link #crewMarooned}) becomes an Outpost
 *       there ({@link RescueLeaf} park): the Rocket slot is free and the next kit flies on a Rocket assembled at the Bank without the
 *       Crew; priced {@code writeOff.strandedCrew + turns(1)}. An Outpost on our Factory is no rescue's (no relief ship);</li>
 *   <li>(variant 2) <b>write-off</b>: every card to the Hand, the Crew's Suicide when a Felony is possible ({@link WriteOff#cost});
 *       asks {@code write-off[stack]}. The rebuild is the normal goals' work.</li>
 * </ol>
 * <pre>
 *   stake    = writeOff(stack) + turns(1) per card (its research again) + the Crew stranded (writeOff.strandedCrew, not its Felony)
 *   distance = 0 out of trouble (or the stack gone), else stake x the shares of stuckShip.stageShare left:
 *              plan   (no variant that keeps the stack: only the write-off),
 *              park   (the rescue chosen and the Rocket not parked yet),
 *              relief (the relief ship not at the Outpost yet; for the water, the Site more than a Turn away),
 *              free   (out of trouble)
 *   importance = stuckShip.priority x stake while active
 * </pre>
 * A write-off frees the stack at once; its price is the hand score ({@link #manualScore}: minus the write-off's cost of the cards
 * it took), so the planner nets the stake against it.
 */
public final class StuckShipGoal implements Goal {

    public static final String NAME = "stuck-ship";

    /** The stacks that fly (and so can be stuck). */
    public static final List<String> STACKS = List.of("rocket", BernalStack.KALPANA, BernalStack.STANFORD);

    /**
     * A priced variant: the water Site and its route; for the rescue the Outpost slot, the relief route from the Bank, the FTs it
     * carries, its tanks, its cards (at the Bank or in the Hand) and the years it waits at the Bank for a route sure to arrive.
     */
    public record Variant(String kind, double price, String site, RoutePlan route, String out, int fts, int tanks, List<String> cards, int delay) {
        static Variant writeOff(double price) { return writeOff(price, null); }
        /** The write-off of stack {@code stack} ({@code out}), null for the troubled stack. */
        static Variant writeOff(double price, String stack) { return new Variant("write-off", price, null, null, stack, 0, 0, List.of(), 0); }
    }

    /** What a Hand card of the relief ship is worth keeping (as a robonaut or refinery of a planned kit, {@link FactoryNetworkGoal#cardValue}). */
    private static final double RELIEF_CARD_VALUE = 30;

    private final BotParams params;
    private final Currency cur;
    private final String key;
    private GoalContext ctx;
    /** Real Turns in a row the stack was in trouble at their start. */
    private int stuckTurns;

    public StuckShipGoal(String key, BotParams params) {
        this.key = key;
        this.params = params;
        this.cur = new Currency(params);
    }

    /** {@code stuck-ship[stack=KEY]}: the stack is part of the name, so the three goals stand side by side in the bot's list (one name each). */
    @Override public String id() { return GoalId.of(NAME, Map.of("stack", key)).toString(); }

    @Override public String name() { return id(); }

    /** The stack this goal frees. */
    public String stack() { return key; }

    @Override public int layer() { return STRATEGIC; }

    @Override public void begin(GoalContext ctx) { this.ctx = ctx; }

    @Override public Set<String> boostsTo() {
        return Set.of(WriteOffLeaf.NAME, FlightLeaf.NAME, RescueLeaf.NAME, TransportGoal.NAME, GoodRocketGoal.NAME, GlitchRepairGoal.ID, AquasLeaf.NAME);
    }

    @Override public void realTurn(GameState g, int me) { stuckTurns = inTrouble(g, me) ? stuckTurns + 1 : 0; }

    @Override public boolean active(GameState g, int me) { return stuckTurns > params.stuckShip.confirmTurns && inTrouble(g, me); }

    @Override public double importance(GameState g, int me) { return params.stuckShip.priority * stake(g, me); }

    /** Real Turns in trouble after which a parked Outpost's write-off is priced beside a rescue that still has a relief ship ({@link #variants}). */
    static final int PARKED_PATIENCE = 6;

    /* ---------------------------------------------------------------- stuck, parked */

    /** The stack is stuck, or (the Rocket's goal) parked as an Outpost for its rescue. */
    boolean inTrouble(GameState g, int me) { return parked(g, me) != null || stuck(g, me, ctx, key, params); }

    /** The stack in trouble: the parked Outpost while the rescue runs, else the stack itself. */
    String troubled(GameState g, int me) {
        String out = parked(g, me);
        return out != null ? out : key;
    }

    /**
     * The Outpost of ours (the Rocket's goal only) that stands away from every help point: a stuck Rocket parked for its rescue
     * (the bot builds Outposts for nothing else); null when none.
     */
    String parked(GameState g, int me) {
        if (!"rocket".equals(key)) return null;
        Player p = g.players.get(me);
        for (String k : List.of("out1", "out2")) {
            Stack s = p.stacks.get(k);
            if (s != null && !s.cards.isEmpty() && !helpPoint(g, me, s.node)) return k;
        }
        return null;
    }

    /** Is our stack {@code key} stuck (see the class comment)? Memoised per position. A relief Rocket on its way is not. */
    public static boolean stuck(GameState g, int me, GoalContext ctx, String key, BotParams params) { return stuck(g, me, ctx, key, params, true); }

    /** {@link #stuck}; {@code shielded} false reads the Rocket on its own even while an Outpost is parked (the stranded Rocket beside it). */
    static boolean stuck(GameState g, int me, GoalContext ctx, String key, BotParams params, boolean shielded) {
        Player p = g.players.get(me);
        Stack s = p.stacks.get(key);
        if (s == null || s.cards.isEmpty() || (BernalStack.isKey(key) && BernalStack.isAnchored(s))) return false;
        // A Bernal standing on a free Home Orbit is where it wants to be, whatever it still lacks: the Home Bernal goal owns it (seed 19 P0 Y26).
        if (BernalStack.isKey(key) && BernalStack.isHomeOrbit(s.node) && !HomeRoutes.taken(g, s.node, me)) return false;
        // Change 170: our second Bernal on one of its anchorages waits there for its anchoring (loop g26-s87247 P1 Y77: written off the Turn after its unloading).
        if (BernalStack.isKey(key) && DirtsideBernalGoal.atAnchorage(g, me, key, params)) return false;
        if (shielded && "rocket".equals(key) && hasParked(g, me)) return false; // the relief ship: the parked Outpost is the stuck one
        // Change 136: a Rocket holding our GW thruster on a Factory of ours waits there for its supports (GwRocketGoal: researched by its support
        // chain, ET-produced at this Factory or boosted): a write-off only sends the GW to the Hand and the GW goal makes it again the next Turn
        // (seed 131 fix130 P0 Y80-Y84: the GW made three times, written off twice, never Operational).
        // Not for the GW Rocket without the Crew and with no engine left that an Outpost there frees (change 238, gwParkSlot).
        // Change 306 (expansion-17, B057): the wait is for the GW's supports made here; a Rocket no fuel takes home (crewMarooned, change 199)
        // whose GW has nothing made here waits for nothing and holds the Rocket slot the next kit needs. Seed 54290 (loop g94, 4e692a9) P0
        // Y68-Y84: the Operational TW Dusty Plasma (gw-rocket left []), a non-Operational VASIMR and two radiators on our Factory at Enceladus,
        // no route home on any fuel; read never stuck, the Rocket slot stayed held, the kit in the Hand "waited for a ship" 16 years, 25 -> 85 Aquas.
        // IP-10 (idle.gwMarooned): nor the crewless GW Rocket marooned there (marooned: no way home on any fuel) whose GW has nothing made here -
        // the GW goal reads its GW lost (change 165, GwProject "the Rocket is marooned"); shielded, it held the slot and no write-off was asked.
        // j3-s46365 P1 Y51-Y78: the GW Rocket (net 12, 0 fuel) on our Factory at Titan: Kraken Mare, the kit "waits for a ship" 27 years.
        if ("rocket".equals(key) && s.cards.stream().anyMatch(com.hf4all.game.engine.Isotope::isGw) && FreighterGoal.factories(g, me).contains(s.node)
                && gwParkSlot(g, me, ctx) == null && !(crewMarooned(g, me, ctx, s, params) && !gwFixHere(g, me, ctx, s.node))
                && !gwMarooned(g, me, ctx, s, params) // GT-24 (projects.gw.maroonedFree)
                && !(params.idle.gwMarooned && marooned(g, me, ctx, s) && !gwFixHere(g, me, ctx, s.node))) return false; // IP-10
        // FW-13 (the framework's long plans, 2026-11-14): the GW Rocket whose GW model sees the whole way to Operational (GwProject: no estimate in it,
        // the refuels, the flight to the support, its making) waits for nothing it lacks - the way is the plan. Scenario 2 Y52: the GW in the Rocket
        // on our Ganymede Factory, the reactor at our Io Factory six refuels and a flight away; crewMarooned (no way home) wrote it off, Dumbo and the
        // heat pipe to the Hand, the GW never Operational.
        if ("rocket".equals(key) && params.projects.gw.enabled && s.cards.stream().anyMatch(com.hf4all.game.engine.Isotope::isGw) && gwWayOpen(g, me, ctx)) return false;
        // A Rocket with no engine left, away from the Bank, is stuck even on our Factory: no refuel flies it, and the Rocket slot is
        // lost to the kits at the Bank (seed 61 P1 Y46: the kit's supports industrialized, the Crew home with the Colony, 36 idle years).
        boolean dead = "rocket".equals(key) && !StateOps.bankNode(p).equals(s.node) && RocketKit.shipOf(g, me, key, ctx) == null;
        if (!dead && "rocket".equals(key)) dead = marooned(g, me, ctx, s);
        if ("rocket".equals(key) && crewMarooned(g, me, ctx, s, params)) return true; // change 199: its only way out is the Outpost (or a Felony)
        if (!dead &&(helpPoint(g, me, s.node) || refuelsHere(g, me, key) && refuelsLeadHome(g, me, ctx, key))) return false;
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        Object mk = List.of("stuck", me, key, RocketKit.stateKey(g, me), g.cyclePos, shielded);
        if (m != null && m.get(mk) instanceof Boolean b) return b;
        // A flight under way, with its route still good, is not stuck for having no help point in reach (seed 11 P0 Y30 wrote off a kit 3 Turns from its Site).
        RoutePlan underway = ctx == null ? null : ctx.remembered(key, s.node, FuelTrack.fuelSteps(s.fuel), g.cyclePos, null);
        if (underway != null && !underway.movingLegs().isEmpty()) { if (m != null) m.put(mk, false); return false; }
        // A Bernal whose ferry is worth more than the rebuild waits for it: no write-off 3 Turns in (seed 19 P1 Y31).
        if (underRepair(g, me, ctx, key)) { if (m != null) m.put(mk, false); return false; }
        // A kit with a Site still in reach is on its way, wherever the Bank is (seed 7 P0 Y47: two Busts, more Sites a free flight on, and the kit written off).
        if ("rocket".equals(key) && onMission(g, me, ctx)) { if (m != null) m.put(mk, false); return false; }
        boolean out = !reachesHelp(g, me, ctx, RocketKit.shipOf(g, me, key, ctx));
        if (out && "rocket".equals(key)) {
            StateOps.CrewLoc loc = RocketKit.crew(g, me);
            RocketKit.EngineInfo alone = loc != null && "rocket".equals(loc.key()) ? RocketKit.crewOnly(g, me, ctx) : null;
            RocketKit.Ship ship = RocketKit.shipOf(g, me, key, ctx);
            if (alone != null && ship != null) // the Crew alone, the cargo dropped (the fuel steps stay, F2b)
                out = !reachesHelp(g, me, ctx, new RocketKit.Ship("rocket", s.node, alone.engine(), alone.dry(), ship.fuelSteps(), ship.wetStep(), false));
        }
        if (m != null) m.put(mk, out);
        return out;
    }

    /**
     * Change 132: the Rocket without the Crew on a Site away from the Bank that no fuel lifts home - no route on the fuel aboard, none after the
     * refuels there ({@link RocketKit#afterRefuels}) - holds the Rocket slot for good, even on our Factory (a help point). Seed 131 fix126 P0
     * Y54-Y84: a net 3 VASIMR on our Factory at the Mars north pole with an empty tank, the kit for V in the Hand "waits for a ship" for 30
     * years; the refuel there scored -0.055 and nothing wrote the Rocket off. Memoised per position.
     */
    static boolean marooned(GameState g, int me, GoalContext ctx, Stack s) {
        Player p = g.players.get(me);
        if (ctx == null || StateOps.bankNode(p).equals(s.node) || s.cards.stream().anyMatch(c -> c.crew != null)) return false;
        com.hf4all.game.data.GameMap.Node n = GameData.get().map.node(s.node);
        if (n == null || !n.isSite()) return false;
        Map<Object, Object> m = ctx.memo();
        Object mk = List.of("marooned", me, RocketKit.stateKey(g, me), g.cyclePos);
        if (m != null && m.get(mk) instanceof Boolean b) return b;
        RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
        boolean out = false;
        if (ship != null && RocketKit.returnHome(g, me, ctx, ship) == null) {
            GameState c = g.current == me ? g : com.hf4all.game.bot.Sim.asCurrent(g, me);
            out = RocketKit.afterRefuels(c, me, ctx, ship, List.of(StateOps.bankNode(p))) == null;
        }
        if (m != null) m.put(mk, out);
        return out;
    }

    /**
     * Change 199: the Rocket with the Crew aboard on a Factory of ours away from the Bank that no fuel takes home - no route to the Bank on
     * the fuel aboard, none after the refuels there ({@link RocketKit#afterRefuels}), for the ship as it stands or for the Crew alone - holds the
     * Rocket slot for good: the next kit "waits for a ship" at the Bank. Seed 3327 g27 P0 Y58-Y79: the Crew, a non-Operational De Laval and a
     * Black-Side Pulsed Plasmoid on our Factory at Prospero (Uranus) with an empty tank, the Factory's refuel scored -0.004 (no way home after
     * it), the kit at the Home Bernal written off and boosted again three times, 21 idle years. The Crew left there is a small minus next to
     * the next Factory (the user's rule, writeOff.strandedCrew). Not while the factory network makes the kit into it at this Factory
     * (change 98). Nor while the Crew alone, the cargo dropped to the Hand, has a way home (change 167, {@link CrewHomeGoal#dropped}: played
     * on a copy, the Crew's own Fuel Strip - the whole ship's wet step under-reads it). Memoised per position.
     */
    /** FW-13: our GW goal's model sees the whole way to an Operational GW ({@link GwProject.Eta#full}). */
    private static boolean gwWayOpen(GameState g, int me, GoalContext ctx) {
        if (ctx == null) return false;
        for (com.hf4all.game.bot.Goal goal : ctx.goals())
            if (goal instanceof GwRocketGoal gw) {
                GwProject.Eta e = gw.eta(g, me);
                return e != null && e.open() && e.full() && e.turns() > 0;
            }
        return false;
    }

    static boolean crewMarooned(GameState g, int me, GoalContext ctx, Stack s, BotParams params) {
        Player p = g.players.get(me);
        if (ctx == null || !helpPoint(g, me, s.node) || StateOps.bankNode(p).equals(s.node) || s.cards.stream().noneMatch(c -> c.crew != null)) return false;
        Map<Object, Object> m = ctx.memo();
        Object mk = List.of("crewMarooned", me, RocketKit.stateKey(g, me), g.cyclePos);
        if (m != null && m.get(mk) instanceof Boolean b) return b;
        boolean out = true;
        for (com.hf4all.game.bot.Goal goal : ctx.goals())
            if (goal instanceof FactoryNetworkGoal network) {
                FactoryNetworkGoal.MadeStep st = network.madeStep(g, me);
                if (st != null && s.node.equals(st.node())) out = false;
            }
        List<String> bank = List.of(StateOps.bankNode(p));
        RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
        RocketKit.EngineInfo alone = RocketKit.crewOnly(g, me, ctx);
        List<RocketKit.Ship> ships = new ArrayList<>();
        if (ship != null) ships.add(ship);
        if (alone != null && ship != null) ships.add(new RocketKit.Ship("rocket", s.node, alone.engine(), alone.dry(), ship.fuelSteps(), ship.wetStep(), false));
        GameState c = null;
        for (RocketKit.Ship x : ships) {
            if (!out) break;
            if (RocketKit.returnHome(g, me, ctx, x) != null) { out = false; break; }
            if (c == null) c = g.current == me ? g : com.hf4all.game.bot.Sim.asCurrent(g, me);
            if (RocketKit.afterRefuels(c, me, ctx, x, bank) != null) out = false;
        }
        if (out && CrewHomeGoal.dropped(c != null ? c : g.current == me ? g : com.hf4all.game.bot.Sim.asCurrent(g, me), me, ctx, params) != null) out = false; // change 167
        if (m != null) m.put(mk, out);
        return out;
    }

    /**
     * Change 199: the free Outpost slot ({@code out1}, else {@code out2}) for the Crew's Rocket marooned on our Factory, or null. Change 238:
     * also for the GW Rocket without the Crew and with no engine left on our Factory ({@link #gwParkSlot}).
     */
    private String outpostSlot(GameState g, int me) {
        if (!"rocket".equals(key)) return null;
        Player p = g.players.get(me);
        Stack s = p.stacks.rocket;
        if (s == null) return null;
        if (!crewMarooned(g, me, ctx, s, params)) return gwParkSlot(g, me, ctx);
        return p.stacks.out1 == null ? "out1" : p.stacks.out2 == null ? "out2" : null;
    }

    /**
     * Change 238 (B027): the free Outpost slot for our Rocket holding a GW on a Factory of ours, without the Crew and with no engine left
     * ({@link RocketKit#shipOf} null), while no Hand support of the GW is ET-produced at this Factory (the wait change 136 was for), else null.
     * Change 136 kept such a Rocket from ever being stuck - its write-off only sent the GW to the Hand to be made again - so it held the Rocket
     * slot for good. Seed 1451 g69 P1 Y58-Y76: the Black-Side Dense Plasma H-B Focus Fusion and a robonaut made at our Factory on #1149 into the
     * Rocket the industrialization had emptied, a Colonist aboard (its decommission a Felony), the support never found; the kit at the Home
     * Bernal "waited for a ship" 18 years. As an Outpost there (G1e) the GW keeps its Factory and its cards, and the Rocket slot is free.
     */
    /**
     * Change 238: a card of the GW Rocket that goes to the Hand before the park ({@link #gwParkSlot}): a robonaut or a refinery, the next kit's
     * cards (seed 1451 g69 P1 Y60: the kit at the Home Bernal counts on the Rocket's H-B Cat Inertial; parked with the GW it is out of reach).
     * The GW, its supports and the Colonists stay.
     */
    public static boolean gwParkDrop(CardInst c) {
        if (c.crew != null || Contracts.isContractCard(c)) return false;
        String deck = GameData.get().cards.deckOf(c.id);
        return "robonaut".equals(deck) || "refinery".equals(deck);
    }

    /** The park's ask: {@code drop=gw} sends the kit's cards ({@link #gwParkDrop}) to the Hand first. */
    static Map<String, String> gwParkArgs(String slot) { return Map.of("out", slot, "step", "park", "drop", "gw"); }

    /**
     * Change 299 (HUB-12): a card of the Crew's Rocket that goes to the Hand before it becomes the Outpost on our Factory (change 199): every card
     * but the Crew, a Colonist (its decommission a Felony), a contract card and a GW - the Crew waiting there needs none, the next kit may.
     * Seed 60211 g88 P1 Y29: the kit's robonaut (made Nanobot), generator and radiator went into out1 with the Crew, and the kit at the Home
     * Bernal read "missing [robonaut]" for 50 years with no Rocket built.
     */
    public static boolean crewParkDrop(CardInst c) {
        if (c.crew != null || Contracts.isContractCard(c) || com.hf4all.game.engine.Isotope.isGw(c)) return false;
        return !"colonist".equals(GameData.get().cards.deckOf(c.id));
    }

    /** The Crew's Outpost ask: {@code drop=crew} sends its cards ({@link #crewParkDrop}) to the Hand first. */
    static Map<String, String> crewParkArgs(String slot) { return Map.of("out", slot, "step", "park", "drop", "crew"); }

    static String gwParkSlot(GameState g, int me, GoalContext ctx) {
        Player p = g.players.get(me);
        Stack s = p.stacks.rocket;
        if (s == null || s.cards.isEmpty() || s.cards.stream().noneMatch(com.hf4all.game.engine.Isotope::isGw) || !FreighterGoal.factories(g, me).contains(s.node)) return null;
        if (s.cards.stream().anyMatch(c -> c.crew != null)) return null;
        // GT-24b: a marooned GW Rocket that still has an engine parks too (the GW kept in space, the Rocket slot free) - not only an engineless one
        if (RocketKit.shipOf(g, me, "rocket", ctx) != null && !(ctx != null && gwMarooned(g, me, ctx, s, ctx.params()))) return null;
        String slot = p.stacks.out1 == null ? "out1" : p.stacks.out2 == null ? "out2" : null;
        if (slot == null || ctx == null) return slot;
        return gwFixHere(g, me, ctx, s.node) ? null : slot;
    }

    /**
     * GT-24 ({@code projects.gw.maroonedFree}): our GW Rocket without the Crew, marooned ({@link #marooned}: no way home on any fuel, after
     * the refuels there) on a Site where the GW goal makes nothing of its GW ({@link #gwFixHere}) - it waits there for nothing.
     */
    public static boolean gwMarooned(GameState g, int me, GoalContext ctx, Stack s, BotParams params) {
        if (params == null || !params.projects.gw.maroonedFree || ctx == null || s == null || s != g.players.get(me).stacks.rocket) return false;
        if (s.cards.stream().noneMatch(com.hf4all.game.engine.Isotope::isGw)) return false;
        return (marooned(g, me, ctx, s) || gwEngineless(g, me, ctx, s, params)) && !gwFixHere(g, me, ctx, s.node);
    }

    /**
     * GT-24b ({@code projects.gw.maroonedFree}): our Operational GW's Rocket without the Crew that no engine flies on its tank (the GW burns only
     * isotopes, F4: a water refuel takes its last engine) on a Site away from the Bank and our iso Factories, where no refuel gives isotopes.
     */
    public static boolean gwEngineless(GameState g, int me, GoalContext ctx, Stack s, BotParams params) {
        if (params == null || !params.projects.gw.maroonedFree || ctx == null || s == null || s != g.players.get(me).stacks.rocket) return false;
        if (s.cards.stream().noneMatch(com.hf4all.game.engine.Isotope::isGw) || s.cards.stream().anyMatch(c -> c.crew != null)) return false;
        com.hf4all.game.data.GameMap.Node n = GameData.get().map.node(s.node);
        if (n == null || !n.isSite() || StateOps.bankNode(g.players.get(me)).equals(s.node) || GwRocketGoal.isoFactories(g, me).contains(s.node)) return false;
        return GwRocketGoal.operational(g, me) && RocketKit.shipOf(g, me, "rocket", ctx) == null;
    }

    /** A support of the Rocket's GW the GW goal ET-produces at our Factory on {@code node} (the wait of change 136). */
    static boolean gwFixHere(GameState g, int me, GoalContext ctx, String node) {
        if (ctx == null) return false;
        for (Goal goal : ctx.goals())
            if (goal instanceof GwRocketGoal gw)
                for (GwRocketGoal.Fix f : gw.fixes(g, me, "rocket")) if ("et".equals(f.kind()) && node.equals(f.site())) return true;
        return false;
    }

    /** The Home Bernal goal repairs stack {@code key}: a support is on its way (stage -1) for less than the rebuild. */
    private static boolean underRepair(GameState g, int me, GoalContext ctx, String key) {
        if (ctx == null || !BernalStack.isKey(key)) return false;
        for (com.hf4all.game.bot.Goal goal : ctx.goals()) {
            if (!(goal instanceof HomeBernalGoal home)) continue;
            HomeBernalGoal.Assessment a = home.assess(g, me);
            return a.stage() == -1 && key.equals(a.key()) && a.price() < home.rebuild(g, me, key) - 1e-9;
        }
        return false;
    }

    /** The factory network sends the kit aboard the Rocket on: to a Site from here, or it stands where the next step is the prospect or the Factory. */
    private static boolean onMission(GameState g, int me, GoalContext ctx) {
        if (ctx == null) return false;
        for (com.hf4all.game.bot.Goal goal : ctx.goals()) {
            if (!(goal instanceof FactoryNetworkGoal network) || !network.active(g, me) || !FactoryNetworkGoal.kitAboard(g, me)) continue;
            FactoryNetworkGoal.Assessment a = network.assess(g, me);
            return a.stage() >= 4 || (a.stage() == 3 && a.site() != null);
        }
        return false;
    }

    /**
     * Change 161: the Space of the parked Outpost the Rocket flies to first, or null. While the Crew waits in an Outpost and the rescue
     * with a relief flight still ahead is the cheapest variant (the relief ship at the Bank, to be assembled there, or on its way; not
     * while it waits years at the Bank for a route sure to arrive), every
     * other flight of the Rocket ({@link FlightLeaf}) waits: the relief ship and the merged ship are the only Rocket, and a trip elsewhere
     * leaves the Crew for years (seed 139 g05 P1 Y52-Y75: the relief ship planned for Y55, then "fly the factory kit to Minerva without the
     * Crew" scored 0.33 against the relief's 0.03 and took it; from Minerva no relief route, the Rocket marooned there for 12 years, the
     * Crew rescued only in Y75 by a second relief ship). After the rendezvous the merged ship (the Crew aboard) flies the trips.
     */
    public static String reliefDue(GameState g, int me, GoalContext ctx) {
        if (ctx == null) return null;
        for (Goal goal : ctx.goals()) {
            if (!(goal instanceof StuckShipGoal s) || !"rocket".equals(s.key)) continue;
            if (s.ctx == null || s.parked(g, me) == null) return null;
            List<Variant> vs = s.variants(g, me);
            Variant v = vs.isEmpty() ? null : vs.get(0);
            return v != null && "rescue".equals(v.kind()) && v.route() != null && v.delay() == 0 ? v.site() : null;
        }
        return null;
    }

    private static boolean hasParked(GameState g, int me) {
        Player p = g.players.get(me);
        for (String k : List.of("out1", "out2")) {
            Stack s = p.stacks.get(k);
            if (s != null && !s.cards.isEmpty() && !helpPoint(g, me, s.node)) return true;
        }
        return false;
    }

    /** The Bank node or a Factory of ours. */
    static boolean helpPoint(GameState g, int me, String node) {
        if (node == null) return false;
        if (StateOps.bankNode(g.players.get(me)).equals(node)) return true;
        Site site = g.sites.get(node);
        return site != null && site.factory && site.claim != null && site.claim == me;
    }

    private static boolean reachesHelp(GameState g, int me, GoalContext ctx, RocketKit.Ship ship) {
        if (ship == null) return false;
        Routes rt = RocketKit.routes(ctx, ship, ship.node(), ship.fuelSteps(), g.cyclePos);
        if (rt == null) return false;
        for (String node : rt.reachable()) if (helpPoint(g, me, node) && rt.best(node) != null) return true;
        return false;
    }

    /* ---------------------------------------------------------------- the stake, the variants */

    /** What the troubled stack stuck for good costs: its write-off, every card researched again, the Crew stranded (not its Felony). */
    public double stake(GameState g, int me) { return stakeOf(g, me, troubled(g, me)); }

    private double stakeOf(GameState g, int me, String k) {
        Player p = g.players.get(me);
        Stack s = p.stacks.get(k);
        if (s == null) return 0;
        double d = WriteOff.cost(g, me, k, cur, params);
        boolean crew = false;
        for (CardInst c : s.cards) {
            if (c.crew != null) crew = true;
            else d += cur.turns(1);
        }
        if (crew) d += params.writeOff.strandedCrew - WriteOff.crewCost(g, p, cur, params);
        return d;
    }

    /** The priced variants, cheapest first (memoised per position). While the rescue runs, the rescue alone. */
    public List<Variant> variants(GameState g, int me) {
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        Object mk = List.of("stuckVariants", me, key, RocketKit.stateKey(g, me), g.cyclePos, List.copyOf(g.players.get(me).hand));
        if (m != null && m.containsKey(mk)) {
            @SuppressWarnings("unchecked") List<Variant> hit = (List<Variant>) m.get(mk);
            return hit;
        }
        List<Variant> out = new ArrayList<>();
        Variant rescue = rescue(g, me);
        if (rescue != null) out.add(rescue);
        String park = parked(g, me);
        if (park == null) {
            Variant water = water(g, me);
            if (water != null) out.add(water);
            // Change 199: the Crew's Rocket marooned on our Factory becomes an Outpost there (G1e, its cards and the FTs of its Fuel kept):
            // the Rocket slot is free, the next kit flies on a Rocket assembled at the Bank without the Crew. Priced: the Crew left there.
            // Change 238: the GW Rocket without the Crew (gwParkSlot) leaves no Crew there.
            String slot = outpostSlot(g, me);
            boolean crew = slot != null && g.players.get(me).stacks.rocket.cards.stream().anyMatch(c -> c.crew != null);
            if (slot != null) out.add(new Variant("outpost", (crew ? params.writeOff.strandedCrew : 0) + cur.turns(1), g.players.get(me).stacks.rocket.node, null, slot, 0, 0, List.of(), 0));
            if (WriteOff.action(g, me, key, this, "stuck") != null) out.add(Variant.writeOff(WriteOff.cost(g, me, key, cur, params)));
        } else if ((rescue == null || stuckTurns > PARKED_PATIENCE) && WriteOff.action(g, me, park, this, "stuck") != null) {
            // The parked Outpost's write-off is priced too once no relief ship exists, or the rescue has dragged on: a relief that never comes
            // (no thruster, no money) must not hold the Crew for the rest of the game (seed 11 P0, 2026-11-04: the Crew alone in out1 at the
            // Cycler for 40 years, the Rocket engineless at a Factory). While a relief ship is priced and the wait is young the rescue stands alone.
            out.add(Variant.writeOff(WriteOff.cost(g, me, park, cur, params)));
        }
        // Change 95: the Rocket stranded beside the parked Outpost (no relief ship on its way) holds the Rocket slot, so no relief ship is
        // ever built: its write-off is a variant of its own. Seed 93 P0 Y66-Y84, 2026-11-08: the Crew in out1 at Lagrange #1061 without the
        // Felonious privilege (no Suicide, no write-off of out1), the next Rocket engineless at #1111 for 18 years, no variant at all.
        if (park != null && rescue == null && strandedRocket(g, me) && WriteOff.action(g, me, "rocket", this, "stuck", false) != null)
            out.add(Variant.writeOff(WriteOff.cost(g, me, "rocket", cur, params), "rocket"));
        out.sort(java.util.Comparator.comparingDouble(Variant::price));
        if (m != null) m.put(mk, out);
        return out;
    }

    /** The cheapest water Site in reach where an Operational ISRU card aboard refuels, or null. */
    Variant water(GameState g, int me) {
        Player p = g.players.get(me);
        Stack s = p.stacks.get(key);
        RocketKit.Ship ship = RocketKit.shipOf(g, me, key, ctx);
        if (s == null || ship == null) return null;
        Routes rt = RocketKit.routes(ctx, ship, ship.node(), ship.fuelSteps(), g.cyclePos);
        if (rt == null) return null;
        int finao = Actions.finaoCost(g, p);
        Variant best = null;
        for (String node : rt.reachable()) {
            var n = GameData.get().map.node(node);
            if (n == null || !n.isSite()) continue;
            int isru = isruAboard(s, n.z);
            if (isru < 0 || Operations.siteWater(g, p, node) < isru) continue;
            for (RoutePlan r : rt.all(node)) {
                if (!RocketKit.landsSafely(g, me, ship, r, params)) continue; // the landing keeps the liftoff reserve (WNIOSKI 5)
                double price = cur.turns(r.turns + 1) + cur.aquas(r.hazards * finao)
                        + params.planner.riskWeight * BeltRisk.pFailOfWorst(s.cards, r.worstBelt) * WriteOff.cost(g, me, key, cur, params);
                if (best != null && price >= best.price()) continue;
                // Change 91: the water is a way home only when its refuels lead there (RocketKit.afterRefuels, as crew-home reads it), their Turns in the price.
                Integer refuels = "rocket".equals(key) && ctx != null ? refuelsHomeFrom(g, me, node, r.fuelLeft) : Integer.valueOf(0);
                if (refuels == null) continue;
                price += cur.turns(refuels);
                if (best == null || price < best.price()) best = new Variant("water", price, node, r, null, 0, 0, List.of(), 0);
            }
        }
        return best;
    }

    /**
     * The refuels after which the Rocket, landed on {@code node} with {@code fuelLeft} fuel steps, has a way to the Bank
     * ({@link RocketKit#afterRefuels}), or null when they do not lead there (change 91).
     */
    private Integer refuelsHomeFrom(GameState g, int me, String node, int fuelLeft) {
        GameState c = com.hf4all.game.bot.Sim.copy(g);
        Stack cs = c.players.get(me).stacks.get(key);
        if (cs == null || cs.fuel == null) return null;
        cs.node = node;
        cs.fuel.wet = Math.min(FuelTrack.MAX_STEP, FuelTrack.massToStep(cs.fuel.dry) + Math.max(0, fuelLeft));
        c.turn = com.hf4all.game.model.Turn.fresh();
        c.move = null;
        RocketKit.Ship at = RocketKit.shipOf(c, me, key, ctx);
        if (at == null) return null;
        RocketKit.Refuelled after = RocketKit.afterRefuels(c, me, ctx, at, List.of(StateOps.bankNode(c.players.get(me))));
        return after == null ? null : after.refuels();
    }

    /**
     * The rescue mission (the Rocket only, see the class comment), or null: no free Outpost slot, no relief ship from the cards at
     * the Bank and in the Hand, no route sure to arrive, or no FTs that take the merged ship to a help point.
     */
    Variant rescue(GameState g, int me) {
        if (!"rocket".equals(key)) return null;
        Player p = g.players.get(me);
        String out = parked(g, me);
        boolean parkedNow = out != null;
        if (!parkedNow) {
            if (!stuck(g, me, ctx, key, params)) return null;
            if (crewMarooned(g, me, ctx, p.stacks.rocket, params) || gwParkSlot(g, me, ctx) != null) return null; // on our Factory: the outpost variant (an Outpost there is no rescue's)
            out = p.stacks.out1 == null ? "out1" : p.stacks.out2 == null ? "out2" : null;
            if (out == null) return null;
        }
        Stack s = p.stacks.get(parkedNow ? out : "rocket");
        String node = s.node;
        Stack rocketNow = p.stacks.rocket;
        if (parkedNow && rocketNow != null && rocketNow.node.equals(node)) // the relief ship is there: the rendezvous is due
            // Change 283 (HUB-11): only while the merged ship has a way to a help point; else the rescue has failed and the stranded relief
            // Rocket's write-off (change 95) and the Outpost's are the variants again.
            return mergedReachesHelp(g, me, s, rocketNow, node) ? new Variant("rescue", 0, node, null, out, 0, 0, List.of(), 0) : null;
        if (parkedNow && rocketNow != null && !StateOps.bankNode(p).equals(rocketNow.node)) return inFlight(g, me, out, node);
        for (ReliefShip ship : reliefShips(g, me, parkedNow ? rocketNow : null)) {
            Variant v = rescueBy(ship, g, me, s, node, out);
            if (v != null) return v;
        }
        return null;
    }

    /**
     * Change 283 (HUB-11): the merged ship of the parked Outpost {@code out} and the relief Rocket {@code relief} standing with it on {@code node}
     * reaches a help point: its best engine there, with the FTs and the Fuel of both stacks as its Fuel, the way {@link #rescueBy} planned it.
     * Seed 83235 g78 P0 Y61-Y69: the relief ship (Dumbo) reached the Crew's Outpost at Lagrange #354 with 1 fuel step and "0 FTs"; the
     * rendezvous read 0 here, the merged ship after it stuck again (-0.06), so neither the rendezvous nor the stranded Rocket's write-off
     * came, and the kit at the Home Bernal "waited for a ship" for 10 years.
     */
    private boolean mergedReachesHelp(GameState g, int me, Stack out, Stack relief, String node) {
        List<CardInst> merged = new ArrayList<>(out.cards);
        for (CardInst c : relief.cards) if (c.crew == null) merged.add(c);
        RocketKit.EngineInfo best = null;
        for (RocketKit.EngineInfo x : RocketKit.enginesOfExactly(g, me, merged, node)) if (best == null || x.net() > best.net()) best = x;
        if (best == null) return false;
        int fts = out.ftsOr0() + fuelAsFts(out) + relief.ftsOr0() + fuelAsFts(relief);
        int wet = FuelTrack.massToStep(Math.min(FuelTrack.MAX_MASS, best.dry() + fts));
        int steps = wet - FuelTrack.massToStep(best.dry());
        return steps > 0 && reachesHelp(g, me, ctx, new RocketKit.Ship("rocket", node, best.engine(), best.dry(), steps, wet, false));
    }

    /** The relief ship {@code ship} to the stuck stack {@code s} on {@code node}, the merged ship on to a help point; null when either fails. */
    private Variant rescueBy(ReliefShip ship, GameState g, int me, Stack s, String node, String out) {
        Player p = g.players.get(me);
        String bank = StateOps.bankNode(p);
        // The FTs the merged ship (the stuck stack and the relief cards) needs to reach a help point from the stuck Space.
        List<CardInst> merged = new ArrayList<>(s.cards);
        merged.addAll(ship.cards());
        RocketKit.EngineInfo me2 = null;
        // Change 283: the merged ship's engine where it flies from - the stuck Space, not the Bank (a solar or zone-bound engine reads
        // stronger at the Bank: g78 planned "0 FTs" for a merged ship that had no way on from Lagrange #354).
        for (RocketKit.EngineInfo x : RocketKit.enginesOfExactly(g, me, merged, node)) if (me2 == null || x.net() > me2.net()) me2 = x;
        if (me2 == null) return null;
        int own = s.ftsOr0() + fuelAsFts(s);
        int fts = -1;
        for (int t = 0; t <= params.stuckShip.maxRescueFts; t++) {
            int wet = FuelTrack.massToStep(Math.min(FuelTrack.MAX_MASS, me2.dry() + own + t));
            int steps = wet - FuelTrack.massToStep(me2.dry());
            if (steps <= 0) continue;
            if (reachesHelp(g, me, ctx, new RocketKit.Ship("rocket", node, me2.engine(), me2.dry(), steps, wet, false))) { fts = t; break; }
        }
        if (fts < 0) return null;
        // The relief ship from the Bank with the FTs as cargo and its tanks: the first year with a route sure to arrive.
        RocketKit.EngineInfo e = ship.engine();
        int dry = e.dry() + fts;
        int wet0 = FuelTrack.massToStep(dry);
        int fuel = RocketKit.stepsAfter(0, wet0, params.stuckShip.maxReliefTanks);
        RocketKit.Ship relief = new RocketKit.Ship("rocket", bank, e.engine(), dry, fuel, wet0 + fuel, true);
        RoutePrice routePrice = RoutePrice.of(g, me, ctx, relief, params).with(ship.cards());
        var target = GameData.get().map.node(node);
        com.hf4all.game.model.Site targetSite = g.sites.get(node);
        boolean ownFactory = targetSite != null && targetSite.factory && targetSite.claim != null && targetSite.claim == me; // it refuels the relief ship (RocketKit.landsSafely)
        int keep = target != null && target.isSite() && target.size > 0 && !ownFactory ? (int) Math.ceil(e.engine().fuelCons() - 1e-9) * params.landing.minBurnsReserve : 0;
        for (int wait = 0; wait < 12; wait++) {
            Routes rt = RocketKit.routes(ctx, relief, bank, fuel, g.cyclePos + wait);
            if (rt == null || (wait == 0 && rt.all(node).isEmpty())) return null; // out of reach, not a matter of the year
            RoutePlan best = null;
            for (RoutePlan r : rt.all(node))
                if (sureToArrive(g, me, relief, ship.cards(), r, g.cyclePos + wait) && (best == null || routePrice.order().compare(r, best) < 0)) best = r;
            if (best == null) continue;
            int tanks = RocketKit.tanksFor(dry, FuelTrack.stepToPos(wet0).mass(), best.fuelSpent + keep);
            if (tanks == Integer.MAX_VALUE) continue;
            double price = cur.turns(wait + routePrice.turns(best) + 1) + cur.aquas(fts + tanks + ship.boost() + best.hazards * Actions.finaoCost(g, p));
            return new Variant("rescue", price, node, best, out, fts, tanks, ship.ids(), wait);
        }
        return null;
    }

    /** The relief ship on its way to the Outpost on {@code node}: the remembered rest of its route, else the least risky one from where it stands; null when it is stranded. */
    private Variant inFlight(GameState g, int me, String out, String node) {
        RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
        if (ship == null) return null;
        RoutePlan r = ctx == null ? null : ctx.remembered("rocket", ship.node(), ship.fuelSteps(), g.cyclePos, node);
        if (r == null || r.movingLegs().isEmpty()) {
            Routes rt = RocketKit.routes(ctx, ship, ship.node(), ship.fuelSteps(), g.cyclePos);
            r = rt == null ? null : rt.best(node, BeltRisk.riskAware(g.players.get(me).stacks.rocket.cards, params));
        }
        if (r == null) return null;
        // Change 284 (HUB-11): a rescue only when the merged ship reaches a help point on the Fuel the Rocket has left there (change 283 read at
        // arrival): seed 83235 g78 P0 Y59 - the Rocket out on the kit's trip to Aegis moonlet (8 tanks) was read as the relief ship in flight
        // (reliefDue holds every other flight), turned to the Crew's Outpost at Lagrange #354, arrived with 1 fuel step, and was written off.
        Player p = g.players.get(me);
        Stack there = com.hf4all.game.model.StateCopy.copy(p.stacks.rocket);
        there.node = node;
        if (there.fuel != null) there.fuel.wet = FuelTrack.massToStep(there.fuel.dry) + Math.max(0, r.fuelLeft);
        if (!mergedReachesHelp(g, me, p.stacks.get(out), there, node)) return null;
        double price = cur.turns(r.turns + 1) + cur.aquas(r.hazards * Actions.finaoCost(g, p));
        return new Variant("rescue", price, node, r, out, 0, 0, List.of(), 0);
    }

    /** A possible relief ship: its cards (copies or the stacks' own, no Crew), their ids, the boost of those still in the Hand, its engine. */
    record ReliefShip(List<CardInst> cards, List<String> ids, int boost, RocketKit.EngineInfo engine) {}

    /**
     * The relief ships the player could send: per thruster at the Bank or in the Hand, it and the supports it needs (the Hand's given
     * up first). {@code assembled} is a Rocket of ours standing at the Bank, whose cards are aboard anyway. The ships needing the
     * fewest Aquas of boost first: the cards boosted for this rescue are used before the Hand is touched again. A ship flies on its
     * own thruster: the Crew stays aboard the Outpost, so its triangle does not count.
     */
    static List<ReliefShip> reliefShips(GameState g, int me, Stack assembled) {
        Player p = g.players.get(me);
        String bank = StateOps.bankNode(p);
        List<CardInst> aboard = assembled == null ? List.of() : assembled.cards;
        List<CardInst> atBank = new ArrayList<>(); // as RocketKit.assemble takes them
        for (String from : StateOps.STACKS) {
            if (from.equals("rocket")) continue;
            Stack st = p.stacks.get(from);
            if (st == null || !bank.equals(StateOps.stackNode(p, from)) || (BernalStack.isKey(from) && !BernalStack.isAnchored(st))) continue;
            for (CardInst c : st.cards) if (c.crew == null && !BernalStack.isBernalCard(c)) atBank.add(c);
        }
        List<CardInst> inHand = new ArrayList<>();
        for (String id : p.hand) {
            if (Contracts.isContract(id) || BernalStack.isBernalCard(CardInst.patent(id, "w", 0))) continue;
            inHand.add(CardInst.patent(id, "w", 900000 + inHand.size()));
        }
        List<ReliefShip> out = new ArrayList<>();
        for (List<CardInst> pool : List.of(aboard, atBank, inHand)) for (CardInst thruster : pool) {
            if (Cards.stats(thruster).thrust == null) continue;
            ReliefShip ship = relief(g, me, thruster, aboard, atBank, inHand);
            if (ship != null) out.add(ship);
        }
        out.sort(java.util.Comparator.comparingInt(ReliefShip::boost).thenComparingDouble(x -> -x.engine().net()));
        return out;
    }

    /** {@code thruster} with the cards {@code aboard} and the supports of {@code inHand} and {@code atBank} it cannot fly without, or null when it does not fly. */
    private static ReliefShip relief(GameState g, int me, CardInst thruster, List<CardInst> aboard, List<CardInst> atBank, List<CardInst> inHand) {
        List<CardInst> ship = new ArrayList<>(aboard);
        if (!ship.contains(thruster)) ship.add(thruster);
        List<CardInst> optional = new ArrayList<>();
        for (List<CardInst> pool : List.of(inHand, atBank)) { // given up in this order, the heaviest of each first
            List<CardInst> supports = new ArrayList<>();
            for (CardInst c : pool) if (GoodRocketGoal.SUPPORTS.contains(GameData.get().cards.deckOf(c.id)) && !ship.contains(c)) supports.add(c);
            supports.sort(java.util.Comparator.comparingInt((CardInst c) -> -Cards.massOf(c)));
            optional.addAll(supports);
        }
        ship.addAll(optional);
        if (reliefEngine(g, me, ship, thruster) == null) return null;
        for (CardInst c : optional) {
            ship.remove(c);
            if (reliefEngine(g, me, ship, thruster) == null) ship.add(c);
        }
        RocketKit.EngineInfo e = reliefEngine(g, me, ship, thruster);
        if (e == null) return null;
        int boost = 0;
        List<String> ids = new ArrayList<>();
        for (CardInst c : ship) {
            ids.add(c.id);
            if (inHand.contains(c)) boost += Cards.massOf(c);
        }
        return new ReliefShip(ship, ids, boost, e);
    }

    /** The thrust option of {@code thruster} in a Rocket of exactly {@code ship} at the Bank, or null. */
    private static RocketKit.EngineInfo reliefEngine(GameState g, int me, List<CardInst> ship, CardInst thruster) {
        int idx = ship.indexOf(thruster);
        for (RocketKit.EngineInfo e : RocketKit.enginesOfExactly(g, me, ship, StateOps.bankNode(g.players.get(me)))) if (e.engine().idx() == idx) return e;
        return null;
    }

    /**
     * Nothing can stop the relief ship on route {@code r} leaving at Sunspot position {@code cyclePos} (the money for tanks, FTs and
     * FINAO is the flight's own condition, {@link #rescueAsks}; a Hazard flown with FINAO is safe, H7):
     * <ul>
     *   <li>no Belt Roll can take a card (H10);</li>
     *   <li>the landing keeps its reserve;</li>
     *   <li>its thruster and supports work in every zone a leg starts from;</li>
     *   <li>no Turn ends, before the last, where a Solar Flare at the Event Roll after it could take a card (K2d);</li>
     *   <li>no flyby after an Event Roll on the way: the relief ship has no Humans aboard, so a Glitch event picks it (K2b) and a
     *       flyby's Glitch Roll can take a card (H8g).</li>
     * </ul>
     */
    private boolean sureToArrive(GameState g, int me, RocketKit.Ship ship, List<CardInst> cards, RoutePlan r, int cyclePos) {
        if (r.movingLegs().isEmpty() || BeltRisk.pFailOfWorst(cards, r.worstBelt) > 0 || !RocketKit.landsSafely(g, me, ship, r, params)) return false;
        Player p = g.players.get(me);
        var map = GameData.get().map;
        var cycle = GameData.get().rules.cycle;
        Set<String> zones = new java.util.HashSet<>();
        boolean glitchable = false;
        String at = r.start;
        int turn = 0;
        for (RoutePlan.Leg leg : r.movingLegs()) {
            if (zones.add(map.zoneOf(leg.from())) && !worksAt(g, me, cards, ship, leg.from())) return false;
            for (turn++; turn < leg.turn(); turn++) { // a Turn without a move: its Event Roll finds the ship where it stands
                var space = cycle.get((cyclePos + turn) % cycle.size());
                if (space.event() && "red".equals(space.season()) && FlareShelter.canLoseAny(g, p, cards, at)) return false;
                glitchable |= space.event();
            }
            for (String step : leg.steps()) {
                var n = map.node(step);
                if (glitchable && n != null && ("flyby".equals(n.t) || "venus".equals(n.t))) return false;
            }
            at = leg.to();
            if (leg.turn() == r.turns) break; // arrived: the rendezvous follows
            var space = cycle.get((cyclePos + leg.turn()) % cycle.size());
            if (space.event() && "red".equals(space.season()) && FlareShelter.canLoseAny(g, p, cards, at)) return false;
            glitchable |= space.event();
        }
        return true;
    }

    /** The relief ship's engine still works on {@code node} (its zone may switch off a support). */
    private static boolean worksAt(GameState g, int me, List<CardInst> cards, RocketKit.Ship ship, String node) {
        for (RocketKit.EngineInfo e : RocketKit.enginesOfExactly(g, me, cards, node)) if (e.engine().idx() == ship.engine().idx()) return true;
        return false;
    }

    /** The FTs the Fuel of stack {@code s} would make (G2b), 0 without Fuel or with dirt Fuel. */
    private static int fuelAsFts(Stack s) {
        if (s.fuel == null || "dirt".equals(s.fuel.grade)) return 0;
        int n = 0;
        while (s.fuel.dry + n + 1 <= FuelTrack.MAX_MASS && s.fuel.wet >= FuelTrack.massToStep(s.fuel.dry + n + 1)) n++; // FW-05: massToStep saturates at 32
        return n;
    }

    /** The best (lowest) ISRU of an Operational ISRU card in the stack in {@code zone}, or -1. */
    static int isruAboard(Stack s, String zone) {
        Cards.Analysis an = Cards.analyze(s.cards, zone);
        int best = -1;
        for (int i = 0; i < an.st.size(); i++) {
            var st = an.st.get(i);
            if (st.isru == null || !Cards.operational(an, i)) continue;
            if (best < 0 || st.isru.r < best) best = st.isru.r;
        }
        return best;
    }

    /** A refuel of stack {@code key} is possible where it stands (an ISRU card on a watered Site, the Crew's own included). */
    /**
     * Do the Rocket's refuels where it stands lead it home ({@link RocketKit#afterRefuels}, as crew-home reads it)? Change 91: seed 85 P0
     * Y35-Y63, 2026-11-08, the Crew's Rocket at Unitas with 0 fuel: each ISRU refuel gave 1 fuel step, a Burn of the Crew takes 8, no
     * way home in the refuels counted; crew-home priced the Rocket as written off, yet a refuel on the spot kept it from being stuck, and
     * the Crew stood there for 28 years. True for a Bernal Stack or without a context (the refuel alone, as before).
     */
    static boolean refuelsLeadHome(GameState g, int me, GoalContext ctx, String key) {
        if (ctx == null || !"rocket".equals(key)) return true;
        RocketKit.Ship ship = RocketKit.shipOf(g, me, key, ctx);
        return ship == null || RocketKit.afterRefuels(g, me, ctx, ship, List.of(StateOps.bankNode(g.players.get(me)))) != null;
    }

    static boolean refuelsHere(GameState g, int me, String key) {
        if (g.current != me) return false;
        for (Operations.RefuelOpt o : Operations.refuelOptions(g)) if (key.equals(o.key)) return true;
        return false;
    }

    /* ---------------------------------------------------------------- distance and asks */

    @Override public double distance(GameState g, int me) {
        if (!inTrouble(g, me)) return 0;
        double d = 0;
        for (String stage : stagesLeft(g, me)) d += params.stuckShip.stage(stage);
        return stake(g, me) * d + strandedBeside(g, me);
    }

    /**
     * Change 92: a Rocket stranded away from the Bank while an Outpost is parked, and no relief ship on its way: its whole stake (every
     * stage left), so the parked Outpost's write-off, which hands the goal over to that Rocket, is not priced as a loss. Seed 85 P0
     * Y47-Y72, 2026-11-08: the Crew parked as out1 at Lagrange #369, the next Rocket lost its thruster to a flyby Glitch at #7; the
     * write-off of out1 scored -0.03 (it unmasked the stuck Rocket) and the Crew waited 25 more years.
     */
    double strandedBeside(GameState g, int me) {
        if (parked(g, me) == null) return 0;
        for (Variant v : variants(g, me)) if ("rescue".equals(v.kind())) return 0; // the relief ship on its way
        return strandedRocket(g, me) ? stakeOf(g, me, "rocket") : 0;
    }

    /** Our Rocket away from the Bank and stuck on its own, whatever Outpost is parked. */
    private boolean strandedRocket(GameState g, int me) {
        Stack r = g.players.get(me).stacks.rocket;
        if (r == null || r.cards.isEmpty() || StateOps.bankNode(g.players.get(me)).equals(r.node)) return false;
        return stuck(g, me, ctx, "rocket", params, false);
    }

    /** The stages not done: {@code plan, park, relief, free} (see the class comment). */
    List<String> stagesLeft(GameState g, int me) {
        List<Variant> vs = variants(g, me);
        Variant v = vs.isEmpty() ? null : vs.get(0);
        if (parked(g, me) != null) return v != null && v.route() == null ? List.of("free") : List.of("relief", "free");
        if (v == null || "write-off".equals(v.kind())) return List.of("plan", "park", "relief", "free");
        if ("rescue".equals(v.kind())) return List.of("park", "relief", "free");
        if ("outpost".equals(v.kind())) return List.of("park", "free");
        return v.route().turns <= 1 ? List.of("free") : List.of("relief", "free");
    }

    /** A write-off of this stuck stack is paid for: minus the write-off cost of what it took (the stake is the gain). */
    @Override public double manualScore(GameState before, GameState after, MacroAction a, int me) {
        if (a.evidence() == null || !a.evidence().containsKey(WriteOff.EVIDENCE) || !stuck(before, me, ctx, key, params)) return 0;
        return -(WriteOff.cost(before, me, key, cur, params) - WriteOff.cost(after, me, key, cur, params));
    }

    @Override public List<Boost> boosts(GameState g, int me, GoalContext c) {
        List<Boost> out = new ArrayList<>(Glitches.boost(g, me, this, params, troubled(g, me)));
        if (g.current != me || g.move != null || g.pending != null) return out;
        List<Variant> vs = variants(g, me);
        for (int i = 0; i < vs.size(); i++) {
            Variant v = vs.get(i);
            Boost.Strength st = i == 0 ? Boost.Strength.HIGH : Boost.Strength.LOW;
            switch (v.kind()) {
                case "water" -> {
                    if (!StateOps.hasMoved(g, key))
                        out.add(Boost.of(GoalId.of(this), FlightLeaf.NAME, FlightLeaf.args(key, v.site(), null), st, "fly the stuck " + key + " to the water of "
                                + GameData.get().map.name(v.site())).with(FlightLeaf.Plan.of(v.route())));
                }
                case "write-off" -> out.add(Boost.of(GoalId.of(this), WriteOffLeaf.NAME, Map.of("stack", v.out() != null ? v.out() : troubled(g, me)), st, "stuck: no way to a Bank or a Factory" + (parked(g, me) != null ? " and no relief ship worth its price" : "")));
                case "rescue" -> out.addAll(rescueAsks(g, me, v, st));
                // Change 299 (HUB-12): the Crew's Outpost sends its cards to the Hand first (drop=crew, crewParkDrop).
                case "outpost" -> out.add(Boost.of(GoalId.of(this), RescueLeaf.NAME, gwParkSlot(g, me, ctx) != null ? gwParkArgs(v.out()) : crewParkArgs(v.out()), st,
                        (gwParkSlot(g, me, ctx) != null ? "leave the GW" : "leave the Crew") + " on our Factory " + GameData.get().map.name(v.site()) + " as " + v.out() + ": the Rocket slot for the next kit"));
                default -> { }
            }
        }
        return out;
    }

    /** The asks of the rescue's step: the park, the relief ship (its boost, cargo and flight) or the rendezvous. */
    private List<Boost> rescueAsks(GameState g, int me, Variant v, Boost.Strength st) {
        List<Boost> out = new ArrayList<>();
        GoalId from = GoalId.of(this);
        if (parked(g, me) == null) { // step 1: park the stuck Rocket as an Outpost
            out.add(Boost.of(from, RescueLeaf.NAME, Map.of("out", v.out(), "step", "park"), st, "park the stuck Rocket as " + v.out()));
            return out;
        }
        if (v.route() == null) { // step 3: the relief ship is there
            out.add(Boost.of(from, RescueLeaf.NAME, Map.of("out", v.out(), "step", "rendezvous"), st, "the relief ship meets " + v.out()));
            return out;
        }
        // Step 2: the relief ship - its Hand cards boosted to the Bank, assembled without the Crew, the FTs as cargo, the tanks, the flight.
        Player p = g.players.get(me);
        boolean onItsWay = p.stacks.rocket != null && !StateOps.bankNode(p).equals(p.stacks.rocket.node);
        Set<String> ids = Set.copyOf(v.cards());
        FlightLeaf.Plan flight = onItsWay ? FlightLeaf.Plan.of(v.route()) : new FlightLeaf.Plan(v.route(), null, v.tanks(), x -> x.crew == null && ids.contains(x.id), v.fts(), false);
        String boostTo = BernalStack.homeKey(p) != null ? "home" : "leo";
        List<String> inHand = new ArrayList<>();
        for (String id : v.cards()) if (p.hand.contains(id)) inHand.add(id);
        int purse = v.fts() + v.tanks() + v.route().hazards * Actions.finaoCost(g, p);
        boolean paid = p.aquas - params.economy.reserveAquas >= purse;
        if (!inHand.isEmpty() || onItsWay || (v.delay() == 0 && paid)) { // else the flight is not sure yet: the ship waits at the Bank
            TransportGoal.Plan plan = new TransportGoal.Plan(inHand, boostTo, null, purse, null, flight, null);
            out.add(Boost.of(from, TransportGoal.NAME, TransportGoal.args("fts", "rocket", v.site(), null), st,
                    "the relief ship with " + v.fts() + " FTs to " + GameData.get().map.name(v.site())).with(plan));
        } else if (!paid) {
            out.add(Boost.of(from, AquasLeaf.NAME, Map.of("amount", String.valueOf(purse + params.economy.reserveAquas), "by", String.valueOf(g.year)), st,
                    purse + " Aquas of tanks, FTs and FINAO for the relief ship"));
        }
        int mass = v.fts();
        // FW-12 guard (framework, 2026-11-16): a relief card with no card definition crashed the game (g108 fw27b Y47 P0, NPE in Cards.sideStats);
        // its Mass is skipped here - the root cause (where such an id enters the variant's cards) is the hub's (bugs.txt FW-12).
        for (String id : v.cards()) if (GameData.get().cards.def(id) != null) mass += Cards.massOf(CardInst.patent(id, "w", 0));
        out.add(Boost.of(from, GoodRocketGoal.NAME, Map.of("mass", String.valueOf(mass)), Boost.Strength.LOW, "a relief ship for " + mass + " Mass"));
        return out;
    }

    /** The Hand cards of the relief ship are not for sale while the Rocket waits for it. */
    @Override public double cardValue(GameState g, int me, String cardId) {
        if (parked(g, me) == null) return 0;
        for (Variant v : variants(g, me)) if ("rescue".equals(v.kind()) && v.cards().contains(cardId)) return RELIEF_CARD_VALUE;
        return 0;
    }

    @Override public String status(GameState g, int me) {
        if (!inTrouble(g, me)) return null;
        List<Variant> vs = variants(g, me);
        String k = troubled(g, me);
        StringBuilder b = new StringBuilder("the " + k + (k.equals(key) ? " is stuck" : " is parked for its rescue") + " (" + stuckTurns + " real Turns, stake "
                + String.format(java.util.Locale.ROOT, "%.2f", stake(g, me)) + ")");
        for (Variant v : vs) b.append(String.format(java.util.Locale.ROOT, "; %s %.2f", v.site() == null ? v.kind() : v.kind() + " at " + GameData.get().map.name(v.site()), v.price()))
                .append(v.delay() > 0 ? " (leaves in " + v.delay() + " years)" : "");
        return b.toString();
    }
}
