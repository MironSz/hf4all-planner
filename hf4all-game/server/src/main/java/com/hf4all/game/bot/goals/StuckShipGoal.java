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
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.bot.goals.leaf.WriteOffLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Actions;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;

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
 * ours, or any Space where it can refuel now (an ISRU card aboard on a watered Site, the Crew's own included) - and no route of the planner's budget ({@code planner.maxTurns}) takes it, nor the Crew alone with the
 * cargo dropped, to one with the fuel aboard. An anchored Bernal is never stuck. Computed once per position (memoised in the
 * context). The goal is active once the stack was stuck at the start of more than {@code stuckShip.confirmTurns} real Turns in a
 * row (a stack stuck for one Turn by a transient reason, an unpaid tank, is not rescued at once).
 * <p>
 * <b>The variants</b>, each priced through the {@link Currency}; the cheapest is boosted HIGH, the others LOW, so the planner can
 * switch when the prices change:
 * <ol>
 *   <li>(section 9, variant 3) <b>water</b>: a Site in reach where an Operational ISRU card aboard refuels (ISRU at most the
 *       hydration; no Claim needed, I5b): {@code turns(route + 1) + aquas(FINAO x Hazards) + the belt risk}; asks
 *       {@code flight[stack, to=Site]}; on the Site the stack is no longer stuck and the goals that fly it refuel there;</li>
 *   <li>(variant 2) <b>write-off</b>: every card to the Hand, the Crew's Suicide when a Felony is possible ({@link WriteOff#cost});
 *       asks {@code write-off[stack]}. The rebuild is the normal goals' work.</li>
 * </ol>
 * The rescue mission of section 9 (variant 1: an Outpost where it stands, or a second ship bringing fuel) is not modelled: a
 * player has one Rocket slot, so a rescue ship needs the stuck Rocket swapped into an Outpost first and a Rocket built and flown
 * to it (README, "Action coverage": {@code actions.swapRocket}).
 * <pre>
 *   stake    = writeOff(stack) + turns(1) per card (its research again) + the Crew stranded (writeOff.strandedCrew, not its Felony)
 *   distance = 0 not stuck (or the stack gone), else stake x the shares of stuckShip.stageShare left:
 *              plan (a variant that keeps the stack is in reach: a water Site), help (the water one Turn away at most),
 *              free (not stuck any more: on the water Site it refuels where it stands, so it is no longer stuck)
 *   importance = stuckShip.priority x stake while active
 * </pre>
 * A write-off frees the stack at once; its price is the hand score ({@link #manualScore}: minus the write-off's cost of the cards
 * it took), so the planner nets the stake against it.
 */
public final class StuckShipGoal implements Goal {

    public static final String NAME = "stuck-ship";

    /** The stacks that fly (and so can be stuck). */
    public static final List<String> STACKS = List.of("rocket", BernalStack.KALPANA, BernalStack.STANFORD);

    /** A variant of the rescue with its price: the water Site's route ({@code site} null for the write-off). */
    public record Variant(String kind, double price, String site, RoutePlan route) {}

    private final BotParams params;
    private final Currency cur;
    private final String key;
    private GoalContext ctx;
    /** Real Turns in a row the stack was stuck at their start. */
    private int stuckTurns;

    public StuckShipGoal(String key, BotParams params) {
        this.key = key;
        this.params = params;
        this.cur = new Currency(params);
    }

    /** One goal per stack that flies. */
    public static List<Goal> all(BotParams params) {
        List<Goal> out = new ArrayList<>();
        for (String k : STACKS) out.add(new StuckShipGoal(k, params));
        return out;
    }

    /** {@code stuck-ship[stack=KEY]}: the stack is part of the name, so the three goals stand side by side in the bot's list (one name each). */
    @Override public String id() { return GoalId.of(NAME, Map.of("stack", key)).toString(); }

    @Override public String name() { return id(); }

    /** The stack this goal frees. */
    public String stack() { return key; }

    @Override public int layer() { return STRATEGIC; }

    @Override public void begin(GoalContext ctx) { this.ctx = ctx; }

    @Override public Set<String> boostsTo() { return Set.of(WriteOffLeaf.NAME, FlightLeaf.NAME, GlitchRepairGoal.ID); }

    @Override public void realTurn(GameState g, int me) { stuckTurns = stuck(g, me, ctx, key, params) ? stuckTurns + 1 : 0; }

    @Override public boolean active(GameState g, int me) { return stuckTurns > params.stuckShip.confirmTurns && stuck(g, me, ctx, key, params); }

    @Override public double importance(GameState g, int me) { return params.stuckShip.priority * stake(g, me); }

    /* ---------------------------------------------------------------- stuck */

    /** Is our stack {@code key} stuck (see the class comment)? Memoised per position. */
    public static boolean stuck(GameState g, int me, GoalContext ctx, String key, BotParams params) {
        Player p = g.players.get(me);
        Stack s = p.stacks.get(key);
        if (s == null || s.cards.isEmpty() || (BernalStack.isKey(key) && BernalStack.isAnchored(s))) return false;
        if (helpPoint(g, me, s.node) || refuelsHere(g, me, key)) return false;
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        Object mk = List.of("stuck", me, key, RocketKit.stateKey(g, me), g.cyclePos);
        if (m != null && m.get(mk) instanceof Boolean b) return b;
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

    /** What a stack stuck for good costs: its write-off, every card researched again, the Crew stranded (not its Felony). */
    public double stake(GameState g, int me) {
        Player p = g.players.get(me);
        Stack s = p.stacks.get(key);
        if (s == null) return 0;
        double d = WriteOff.cost(g, me, key, cur, params);
        boolean crew = false;
        for (CardInst c : s.cards) {
            if (c.crew != null) crew = true;
            else d += cur.turns(1);
        }
        if (crew) d += params.writeOff.strandedCrew - WriteOff.crewCost(g, p, cur, params);
        return d;
    }

    /** The priced variants, cheapest first (memoised per position). */
    public List<Variant> variants(GameState g, int me) {
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        Object mk = List.of("stuckVariants", me, key, RocketKit.stateKey(g, me), g.cyclePos);
        if (m != null && m.containsKey(mk)) {
            @SuppressWarnings("unchecked") List<Variant> hit = (List<Variant>) m.get(mk);
            return hit;
        }
        List<Variant> out = new ArrayList<>();
        Variant water = water(g, me);
        if (water != null) out.add(water);
        if (WriteOff.action(g, me, key, this, "stuck") != null) out.add(new Variant("write-off", WriteOff.cost(g, me, key, cur, params), null, null));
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
                if (best == null || price < best.price()) best = new Variant("water", price, node, r);
            }
        }
        return best;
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
    static boolean refuelsHere(GameState g, int me, String key) {
        if (g.current != me) return false;
        for (Operations.RefuelOpt o : Operations.refuelOptions(g)) if (key.equals(o.key)) return true;
        return false;
    }

    /* ---------------------------------------------------------------- distance and asks */

    @Override public double distance(GameState g, int me) {
        if (!stuck(g, me, ctx, key, params)) return 0;
        double d = 0;
        for (String stage : stagesLeft(g, me)) d += params.stuckShip.stage(stage);
        return stake(g, me) * d;
    }

    /** The stages not done: {@code plan, help, free} (see the class comment). */
    List<String> stagesLeft(GameState g, int me) {
        List<Variant> vs = variants(g, me);
        if (vs.isEmpty() || !"water".equals(vs.get(0).kind())) return List.of("plan", "help", "free");
        return vs.get(0).route().turns <= 1 ? List.of("free") : List.of("help", "free");
    }

    /** A write-off of this stuck stack is paid for: minus the write-off cost of what it took (the stake is the gain). */
    @Override public double manualScore(GameState before, GameState after, MacroAction a, int me) {
        if (a.evidence() == null || !a.evidence().containsKey(WriteOff.EVIDENCE) || !stuck(before, me, ctx, key, params)) return 0;
        return -(WriteOff.cost(before, me, key, cur, params) - WriteOff.cost(after, me, key, cur, params));
    }

    @Override public List<Boost> boosts(GameState g, int me, GoalContext c) {
        List<Boost> out = new ArrayList<>(Glitches.boost(g, me, this, params, key));
        if (g.current != me || g.move != null || g.pending != null) return out;
        List<Variant> vs = variants(g, me);
        for (int i = 0; i < vs.size(); i++) {
            Variant v = vs.get(i);
            Boost.Strength st = i == 0 ? Boost.Strength.HIGH : Boost.Strength.LOW;
            if ("water".equals(v.kind()) && !StateOps.hasMoved(g, key))
                out.add(Boost.of(GoalId.of(this), FlightLeaf.NAME, FlightLeaf.args(key, v.site(), null), st, "fly the stuck " + key + " to the water of "
                        + GameData.get().map.name(v.site())).with(FlightLeaf.Plan.of(v.route())));
            if ("write-off".equals(v.kind()))
                out.add(Boost.of(GoalId.of(this), WriteOffLeaf.NAME, Map.of("stack", key), st, "stuck: no way to a Bank or a Factory"));
        }
        return out;
    }

    @Override public String status(GameState g, int me) {
        if (!stuck(g, me, ctx, key, params)) return null;
        List<Variant> vs = variants(g, me);
        StringBuilder b = new StringBuilder("the " + key + " is stuck (" + stuckTurns + " real Turns, stake "
                + String.format(java.util.Locale.ROOT, "%.2f", stake(g, me)) + ")");
        for (Variant v : vs) b.append(String.format(java.util.Locale.ROOT, "; %s %.2f", v.site() == null ? v.kind() : v.kind() + " at " + GameData.get().map.name(v.site()), v.price()));
        return b.toString();
    }
}
