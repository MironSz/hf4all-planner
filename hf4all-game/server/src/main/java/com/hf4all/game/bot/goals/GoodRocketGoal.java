package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Engines;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalId;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.bot.goals.leaf.AcquireCardLeaf;
import com.hf4all.game.bot.goals.leaf.AquasLeaf;
import com.hf4all.game.bot.goals.leaf.BoostLeaf;
import com.hf4all.game.bot.goals.leaf.DiscardCardLeaf;
import com.hf4all.game.bot.goals.leaf.EtProduceLeaf;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.SimHooks;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A good rocket, the capability goal {@code good-rocket[net=N, mass=X]} (BOT-KONCEPCJA-3, section 3, layer 2; v2's RocketGoal,
 * WNIOSKI 7): one reusable ship replacing the Crew's weak engine, which is only the baseline. A ship may fly on two engines, a thrifty
 * one for the way and a strong one for the landing, so its quality has two parts, in {@link Currency} units (rad-hardness ignored for now):
 * <pre>
 *   cruise = fuel per Burn of its thriftiest engine x wFuel + max(0, that - thriftyFuel) x wFuelOver + Dry Mass x wMass
 *          + the water of the trips ahead on that engine ({@link #waterTerm}: tanks for assumedBurns Burns x tripsAhead, as Aquas and income Turns)
 *   lander = max(0, wanted net - net of its strongest engine) x wNet        the wanted net rising from targetNet to finalNet over the game
 * </pre>
 * One engine good at both fills both parts. The ship is the one the player could assemble from the cards they own (Hand, the Rocket,
 * LEO and the Home stack; the Crew's own engine counts), with the lowest sum of the parts and its steps ahead ({@link #bestKit}), so the
 * mass of a second engine is weighed against what it brings. Two goals read it, each its own part and half the steps
 * ({@code aquas(boost cost) + turns(1)} for the kit's cards still in the Hand): {@link CruiseEngineGoal} and {@link LanderEngineGoal}, listed
 * from the start. Each falls when a better thruster or a needed support is acquired, and when the kit is boosted. Unknown deck cards add
 * nothing. Importance: their priority x a factor of 1 that falls linearly to 0 over {@code goodRocket.fadeYears} as
 * {@code yearsLeft} approaches {@code goodRocket.minYearsLeft}. This class itself, with no parameters, is the whole ship for the goals
 * that ask for a better rocket ({@code good-rocket}, no importance of its own). An instance boosted with parameters ({@code net}: the net thrust a
 * booster needs, the Crew's own engine as the baseline; {@code mass}: a cargo's Mass - satisfied while the Crew's ship flies,
 * its weight class is not checked yet; {@code fuel}: the fuel per Burn a thrifty engine has at most) has no importance of its own: {@code distance = max(0, N - best net) x wNet},
 * the cruise part short of an engine of {@code fuel} per Burn, or turns(1) for a mass, 0 when satisfied. Boosts: the research ({@code acquire-card}), the support chain of the target thruster when it is
 * owned ({@code support-chain}), the kit's boost ({@code boost}) or a sale for its money.
 */
public class GoodRocketGoal implements Goal {

    public static final String ID = "good-rocket";
    /** The goal's name (also the standing instance's id). */
    public static final String NAME = ID;
    /** The decks whose cards can make or support a thruster. */
    static final List<String> THRUSTERS = List.of("thruster", "gw");
    static final List<String> SUPPORTS = List.of("generator", "reactor", "radiator");
    /** Fuel per Burn a ship without any engine is priced at (worse than every real engine). */
    static final double NO_ENGINE_FUEL = 20;

    /** A card the player owns: the card, its Hand index (-1 in a stack) and its deck. */
    record Owned(CardInst card, int handIdx, String deck) {}

    /**
     * The best ship from owned cards: the kit (one or two thrusters + supports, empty = the Crew's own engine), its strongest and
     * thriftiest engines, the parts of its quality and their sum, the boost, the steps ahead and the sum with them.
     */
    public record Kit(List<Owned> cards, RocketKit.EngineInfo engine, double quality, int boostCost, boolean inHand, double distance, String thrusterId, RocketKit.EngineInfo thrifty, double cruise, double lander, double steps, double single) {
        public Kit(List<Owned> cards, RocketKit.EngineInfo engine, double quality, int boostCost, boolean inHand, double distance, String thrusterId) {
            this(cards, engine, quality, boostCost, inHand, distance, thrusterId, engine, 0, 0, 0, 0);
        }

        public List<Integer> handIdxs() {
            List<Integer> out = new ArrayList<>();
            for (Owned o : cards) if (o.handIdx() >= 0) out.add(o.handIdx());
            return out;
        }
    }

    private final BotParams params;
    private final Currency cur;
    private final Map<String, String> args;
    private GoalContext ctx;

    /** The standing instance (v2's better rocket). */
    public GoodRocketGoal(BotParams params) { this(Map.of(), params); }

    /** An instance with parameters ({@code net}, {@code mass}). */
    public GoodRocketGoal(Map<String, String> args, BotParams params) {
        this.params = params;
        this.cur = new Currency(params);
        this.args = Map.copyOf(args);
    }

    /** The instances by parameters; the standing one is listed. */
    public static com.hf4all.game.bot.GoalFactory factory(BotParams params) {
        return new com.hf4all.game.bot.GoalFactory() {
            @Override public String name() { return NAME; }
            @Override public int layer() { return CAPABILITY; }
            @Override public Set<String> boostsTo() { return EDGES; }
            @Override public Goal create(Map<String, String> p) { return new GoodRocketGoal(p, params); }
        };
    }

    private static final Set<String> EDGES = Set.of(AcquireCardLeaf.NAME, BoostLeaf.NAME, DiscardCardLeaf.NAME, SupportChainGoal.NAME, GlitchRepairGoal.ID, EtProduceLeaf.NAME);

    @Override public String id() { return GoalId.of(name(), args).toString(); }
    @Override public String name() { return NAME; }
    @Override public Map<String, String> params() { return args; }

    /** What this goal counts of a ship's quality: both parts. */
    protected double own(double cruise, double lander) { return cruise + lander; }

    /** What this goal counts of a ship, with the shortfall of its best single engine ({@link #singlePart}): only {@link StrongEngineGoal} reads that. */
    protected double own(double cruise, double lander, double single) { return own(cruise, lander); }

    /** The share of the steps ahead this goal counts: all of them. */
    protected double stepShare() { return 1; }

    /** Its importance at full strength. */
    protected double priority() { return 0; }

    /** Does it answer for the Rocket's Glitch (one owner per cost)? */
    protected boolean ownsGlitch() { return true; }

    /** The ship as this goal counts it. */
    double view(Kit k) { return own(k.cruise(), k.lander(), k.single()) + stepShare() * k.steps(); }

    /**
     * SQ-06 (ship-upgrade-review-01, p. 1-2): the whole ship's Q rate - cruise and landing per flying Turn - whichever rocket goal reads it
     * (one decision for the ship, not a threshold per part: q5 Y56 P0, n-6Li at our new V Factory, the pickup saw it, ship-up never applied).
     */
    static double shipRate(Kit k) { return k.cruise() + k.lander(); }

    /** The flying Turns left over Q's horizon from {@code g}'s year (Q's per-Turn rate to a sum); 1 when Q is a sum already. */
    double flyingLeft(GameState g) {
        BotParams.GoodRocket p = params.goodRocket;
        if (!p.qModel || !p.qPerTurn) return 1;
        int end = g.config.cycles * 12;
        double f = 0;
        for (int t = Math.max(0, g.year); t < Math.min(end, g.year + p.qHorizon); t++) f += t >= 12 ? p.qFlyShare : p.qFlyEarly;
        return f;
    }

    /**
     * SQ-06: what Black-Side set {@code b} is worth against the ship {@code now}, in VP over the horizon: the rate it saves x the flying Turns
     * left, less an Operation's Turn per card after the first. The rate against a one-off threshold (significantDrop 0.5 a Turn, ~6.75 VP)
     * let only an engine swap off fuel 4 through; fuel 2 -> 1 or a lighter support never counted (review p. 1).
     */
    double setWorth(GameState g, Kit now, BlackSide b) {
        double w = (shipRate(now) - shipRate(b.kit())) * flyingLeft(g) - cur.turns(Math.max(0, b.flips().size() - 1));
        double s = params.goodRocket.upSingleShare; // SU-01: the strong thrifty single engine it brings
        if (s > 0) w += s * (now.single() - b.kit().single()) * flyingLeft(g);
        return w;
    }

    /**
     * SU-03: the share of Q's flying Turns an upgrade made now still serves - 1 while the whole horizon fits in the game, falling to 0 at
     * its end; the clock's {@link #fade} with Q off.
     */
    final double useShare(GameState g) {
        BotParams.GoodRocket p = params.goodRocket;
        if (!p.qModel || !p.qPerTurn) return fade(g);
        return Math.max(0, Math.min(1, flyingLeft(g) / Math.max(1e-9, p.qHorizon * p.qFlyShare)));
    }

    /**
     * SU-03 ({@code goodRocket.upFadeByUse}): the rocket goals' fade - the clock's, or the use share while a Black-Side set worth making
     * waits at a Factory of ours ({@link #upgradeWaits}) and {@code upMinYearsLeft} years are left.
     */
    final double fadeFor(GameState g, int me) {
        double f = fade(g);
        BotParams.GoodRocket p = params.goodRocket;
        if (!p.upFadeByUse || yearsLeft(g) < p.upMinYearsLeft) return f;
        double u = useShare(g);
        return u > f && upgradeWaits(g, me) ? u : f;
    }

    /** SU-03: the years after the clock's window ({@code minYearsLeft}) in which the goals live for the Black-Side sets only. */
    final boolean late(GameState g) { return params.goodRocket.upFadeByUse && yearsLeft(g) < params.goodRocket.minYearsLeft; }

    /**
     * SU-03: a Black-Side set of our cards worth making ({@link #worthMaking}) at a Factory of ours, from the ship we can fly - memoised per
     * plan and year, not per position: it sets the goals' importance, which a plan does not re-read in every simulated position (keyed by the
     * position it doubled the replay's time, r3s-f1-s67215: 2.5 h against 1.2 h).
     */
    final boolean upgradeWaits(GameState g, int me) {
        Map<Object, Object> m = memo();
        Object mk = List.of("upgradeWaits", me, g.year);
        if (m != null && m.get(mk) instanceof Boolean v) return v;
        boolean out = false;
        Kit now = RocketKit.crew(g, me) == null ? null : bestKit(g, me, List.of());
        if (now != null) for (BlackSide b : blackSides(g, me)) if (worthMaking(g, me, now, b) && makeable(g, me, b)) { out = true; break; }
        if (m != null) m.put(mk, out);
        return out;
    }

    /** SQ-06: set {@code b} is worth making ({@code goodRocket.upgradeMinVp}; SU-06 {@code upHereMinVp} where the Rocket already stands). */
    boolean worthMaking(GameState g, int me, Kit now, BlackSide b) { return setWorth(g, now, b) >= minWorth(g, me, b); }

    /** SU-06: the least worth of set {@code b} - {@code goodRocket.upHereMinVp} at the Factory where our Rocket stands (when set), else {@code upgradeMinVp}. */
    double minWorth(GameState g, int me, BlackSide b) {
        BotParams.GoodRocket p = params.goodRocket;
        if (p.upHereMinVp < 0 || b.node() == null) return p.upgradeMinVp;
        Stack r = g.players.get(me).stacks.rocket;
        return r != null && b.node().equals(r.node) ? Math.min(p.upgradeMinVp, p.upHereMinVp) : p.upgradeMinVp;
    }

    /** A ship with no engine as this goal counts it. */
    private double noShip(GameState g) {
        double w = wantedNet(g);
        if (params.goodRocket.qModel) { double[] q = q(List.of(), 1); return own(q[0], q[1], singlePart(0, NO_ENGINE_FUEL)); }
        return own(cruisePart(NO_ENGINE_FUEL, 0), landerPart(0, w), singlePart(0, NO_ENGINE_FUEL));
    }

    /* ---------------------------------------------------------------- the Q model (the user's formula of 2026-11-13, ShipQuality) */

    /** The year and the game's length of the position last read ({@link #wantedNet}). */
    private int qYear, qEnd = 84;

    /** Q's {cruise, landing} parts for these thrust options (the Dry Mass of the first), from {@link #qYear}. */
    private double[] q(List<RocketKit.EngineInfo> options, int dryIfNone) {
        List<ShipQuality.Engine> es = new ArrayList<>();
        int dry = dryIfNone;
        for (RocketKit.EngineInfo e : options) { es.add(new ShipQuality.Engine(e.net(), e.fuelPerBurn())); dry = e.dry(); }
        return ShipQuality.parts(es, dry, qYear, qEnd, params.goodRocket);
    }

    private double[] q(int net, double fuel, int dry) {
        return ShipQuality.parts(List.of(new ShipQuality.Engine(net, fuel)), dry, qYear, qEnd, params.goodRocket);
    }

    /** Layer 2 of the goal DAG (BOT-KONCEPCJA-3, section 3). */
    @Override public int layer() { return CAPABILITY; }

    /** The best net thrust we can fly: the best ship from the owned cards, the Crew's own engine as the baseline. */
    int bestNet(GameState g, int me) {
        RocketKit.EngineInfo crew = crewOnly(g, me);
        Kit k = bestKit(g, me, List.of());
        return Math.max(crew == null ? 0 : crew.net(), k == null || k.engine() == null ? 0 : k.engine().net());
    }

    /** The fuel per Burn of the thriftiest engine we can fly: the best kit's or the Crew's own ({@code NO_ENGINE_FUEL} with neither). */
    double bestThriftyFuel(GameState g, int me) {
        RocketKit.EngineInfo crew = crewOnly(g, me);
        Kit k = bestKit(g, me, List.of());
        double f = crew == null ? NO_ENGINE_FUEL : crew.fuelPerBurn();
        if (k != null && k.thrifty() != null) f = Math.min(f, k.thrifty().fuelPerBurn());
        return f;
    }

    @Override public boolean satisfies(GameState g, int me, Map<String, String> p) {
        if ("yes".equals(p.get("gw"))) return ownsGw(g, me);
        if (p.containsKey("net")) return bestNet(g, me) >= Integer.parseInt(p.get("net"));
        if (p.containsKey("fuel")) return bestThriftyFuel(g, me) <= Double.parseDouble(p.get("fuel")) + 1e-9;
        if (p.containsKey("mass")) return crewOnly(g, me) != null;
        return false;
    }

    @Override public void begin(GoalContext ctx) { this.ctx = ctx; }

    /** Do we own a GW thruster card (Module 1; Hand or a stack)? */
    static boolean ownsGw(GameState g, int me) {
        Player p = g.players.get(me);
        CardDb db = GameData.get().cards;
        for (String id : p.hand) if (!Contracts.isContract(id) && "gw".equals(db.deckOf(id))) return true;
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s != null) for (CardInst c : s.cards) if (c.crew == null && "gw".equals(db.deckOf(c.id))) return true;
        }
        return false;
    }

    private Map<Object, Object> memo() { return ctx == null ? null : ctx.memo(); }

    /** The context the goal was bound to. */
    final GoalContext context() { return ctx; }

    private static int yearsLeft(GameState g) { return g.config.cycles * 12 - g.year; }

    @Override public boolean active(GameState g, int me) {
        if (!args.isEmpty()) return RocketKit.crew(g, me) != null;
        if (RocketKit.crew(g, me) == null) return false;
        if (yearsLeft(g) < params.goodRocket.minYearsLeft) // SU-03: late, only for a Black-Side set waiting at a Factory of ours
            return late(g) && yearsLeft(g) >= params.goodRocket.upMinYearsLeft && !homeFirst(g, me) && upgradeWaits(g, me);
        if (homeFirst(g, me)) return false;
        for (String d : THRUSTERS) if (g.decks.get(d) != null && !g.decks.get(d).isEmpty()) return true;
        return false;
    }

    /**
     * Opening-01 (2026-11-09): no rocket before the Home Bernal is anchored (Module 2), as the factory network (the user's rule of 2026-11-04). With the
     * rocket goals active from Y1 they researched thrusters and their supports for a target ship, held them in the Hand as valued (never spare, never
     * sold) and boosted them to LEO for room in the Hand, while the Bernal waited in LEO for 3-7 Aquas of tanks: seed 139 P0 Y17-Y27 (cash 13 in the
     * Hand, 1 Aqua in the Bank, anchored Y30), seed 23 P1 Y16-Y24, seed 131 P1 Y4-Y12 (the thruster's generator researched twice). The crew kit
     * already flew no rocket card while the Home Bernal comes first ({@link RocketKit#crewKit}).
     */
    static boolean homeFirst(GameState g, int me) {
        return !BernalStack.hasHome(g.players.get(me)) && StateOps.hasModule(g, "m2");
    }

    @Override public double importance(GameState g, int me) {
        if (!args.isEmpty()) return 0;
        return priority() * fadeFor(g, me) * richFactor(g, me) * firstKitFactor(g, me);
    }

    /**
     * OT-03 (opening-tempo, {@code opening.sellForRoom}): before our first Factory, with the Home Bernal anchored and no kit under way, a Hand
     * card only the ship would use is spare - it is sold for the kit's boost and tanks, not boosted to the Home Bernal at double cost for room
     * in the Hand. The ship is bettered on Black-Sides once a Factory stands (the user's rules of 2026-11-13/14). The a1 probe of seed 47360 P1,
     * Y13-Y14: Hall Effect researched with its bonus generator (the next Factory's ETA read their sales as the kit's money), then both boosted
     * "for room" for 4 Aquas with the kit 23 Aquas short.
     */
    final boolean kitBeforeShip(GameState g, int me) {
        return params.opening.sellForRoom && com.hf4all.game.engine.BernalStack.hasHome(g.players.get(me)) && FactoryNetworkGoal.factories(g, me) == 0 && !FactoryNetworkGoal.kitOut(g, me);
    }

    /** OT-02 (opening-tempo): {@code opening.firstKitShare} while the first factory kit waits at home ({@link FactoryNetworkGoal#firstKitWaits}), else 1. */
    final double firstKitFactor(GameState g, int me) {
        return params.opening.firstKitShare < 1 && FactoryNetworkGoal.firstKitWaits(g, me, ctx) ? params.opening.firstKitShare : 1;
    }

    /** 1, falling linearly to 0 over {@code goodRocket.fadeYears} as the years left approach {@code goodRocket.minYearsLeft}. */
    final double fade(GameState g) {
        double f = (yearsLeft(g) - params.goodRocket.minYearsLeft) / (double) Math.max(1, params.goodRocket.fadeYears);
        return Math.max(0, Math.min(1, f));
    }

    /** With a Home Bernal and a rich purse the money goes into the rocket: its goals count {@code goodRocket.richFactor} times. */
    final double richFactor(GameState g, int me) { return rich(g, me, params) ? params.goodRocket.richFactor : 1; }

    static boolean rich(GameState g, int me, BotParams params) {
        Player p = g.players.get(me);
        return params.aquas.rich(p.aquas, BernalStack.hasHome(p));
    }

    /** The cruise part of a ship's quality (see the class comment). */
    final double cruisePart(double fuelPerBurn, int dry) {
        BotParams.GoodRocket r = params.goodRocket;
        return fuelPerBurn * r.wFuel + Math.max(0, fuelPerBurn - r.thriftyFuel) * r.wFuelOver + dry * r.wMass + waterTerm(fuelPerBurn, dry);
    }

    /**
     * The water the trips ahead burn on an engine of {@code fuelPerBurn} at Dry Mass {@code dry}: the tanks for {@code goodRocket.assumedBurns}
     * Burns from an empty Fuel Strip, {@code x tripsAhead}, as {@code aquas(tanks) + turns(tanks / incomePerTurn)} - the water and the income
     * Turns a thrifty engine saves (the Crew's engine at 20 tanks a trip left the bot standing for the money). 0 with {@code tripsAhead} 0.
     */
    final double waterTerm(double fuelPerBurn, int dry) {
        BotParams.GoodRocket r = params.goodRocket;
        if (r.tripsAhead <= 0 || r.assumedBurns <= 0) return 0;
        int d = Math.max(1, dry);
        int steps = (int) Math.ceil(r.assumedBurns * fuelPerBurn);
        Integer wet = com.hf4all.game.engine.FuelTrack.requiredWet(d, steps);
        int tanks = (wet == null ? com.hf4all.game.engine.FuelTrack.MAX_MASS : wet) - d;
        double water = tanks * r.tripsAhead;
        return cur.aquas(water) + cur.turns(water / Math.max(1, r.incomePerTurn));
    }

    /** The lander part of a ship's quality (see the class comment). */
    final double landerPart(int net, double wanted) { return Math.max(0, wanted - net) * params.goodRocket.wNet; }

    /** How far one engine of this net and fuel per Burn is from the strong thrifty engine wanted ({@link StrongEngineGoal}). */
    final double singlePart(int net, double fuelPerBurn) {
        BotParams.GoodRocket r = params.goodRocket;
        return Math.max(0, r.strongNet - net) * r.wStrongNet + Math.max(0, fuelPerBurn - r.strongFuel) * r.wStrongFuel;
    }

    /** The shortfall of the best of these engines. */
    private double singlePart(List<RocketKit.EngineInfo> options) {
        double best = singlePart(0, NO_ENGINE_FUEL);
        for (RocketKit.EngineInfo e : options) best = Math.min(best, singlePart(e.net(), e.fuelPerBurn()));
        return best;
    }

    /** The net thrust a good ship has by now: {@code goodRocket.targetNet} at the start of the game, {@code goodRocket.finalNet} at its end. */
    final double wantedNet(GameState g) {
        BotParams.GoodRocket r = params.goodRocket;
        qYear = g.year; // the Q model reads the year of the position the targets are taken in
        qEnd = g.config.cycles * 12;
        return r.targetNet + (r.finalNet - r.targetNet) * Math.min(1, g.year / (double) Math.max(1, g.config.cycles * 12));
    }

    @Override public double distance(GameState g, int me) {
        if (!args.isEmpty()) {
            if (satisfies(g, me, args)) return 0;
            if (args.containsKey("gw")) return cur.card(1, params.research.assumedCost); // a GW thruster to research
            if (args.containsKey("net")) return Math.max(0, Integer.parseInt(args.get("net")) - bestNet(g, me)) * params.goodRocket.wNet;
            if (args.containsKey("fuel")) { // the cruise part short of an engine of that fuel per Burn, at the best kit's Dry Mass
                Kit k = bestKit(g, me, List.of());
                int dry = k == null || k.thrifty() == null ? 1 : k.thrifty().dry();
                return Math.max(0, cruisePart(bestThriftyFuel(g, me), dry) - cruisePart(Double.parseDouble(args.get("fuel")), dry));
            }
            return cur.turns(1);
        }
        return raw(g, me) + (ownsGlitch() ? Glitches.penalty(g, me, cur, params, "rocket") : 0);
    }

    /** The distance without the Glitch penalty: the better of the current ship and the target ship with its steps ahead. */
    double raw(GameState g, int me) {
        // Change 206 (the user's rule of 2026-11-10): the ship we can fly, less the expected gain of the target ships - each counted times the
        // chance of the cards it lacks, never one deck card as certain (before: the best target in full, so a research of its card only saved
        // that card's cost, whatever the ship was worth).
        return RocketCatalog.expected(nowView(g, me), targets(g, me), params.rocketCatalog.softness);
    }

    /** This goal's view of the ship we hold: the best kit, or the best one on the map when that kit waits in the Hand. */
    double nowView(GameState g, int me) {
        Kit k = bestKit(g, me, List.of());
        double now = k == null ? noShip(g) : view(k);
        // The miscount hunt (2026-11-08, seed 109 Y1-Y12, dozens a game): the best kit is chosen by the whole ship, so a Hand card that betters the
        // cruise (Photon Kite Sail) became "the" kit and the lander read its Hand step (0 -> 0.1): the research a goal asked for was a step away.
        // The ship that flies without a boost is still there: no goal reads the position as worse than it.
        Kit onMap = k == null || !k.inHand() ? null : bestKitOnMap(g, me);
        if (onMap != null) now = Math.min(now, view(onMap));
        return now;
    }

    @Override public String status(GameState g, int me) {
        Kit k = bestKit(g, me, List.of());
        if (k == null) return null;
        Target t = target(g, me);
        // The strongest engine's own fuel, and the thriftiest engine apart when it is another one (q10-s11485 Y60: "net 13 fuel/burn 0.50"
        // read as one 13/0.5 engine - the Crew's 13/8 and n-6Li Microfission's 4/0.5); each by the name of the side it flies on (review p14:
        // the White name showed for a Black-Side ship).
        RocketKit.EngineInfo e = k.engine(), th = k.thrifty();
        String name = k.thrusterId() == null ? "the Crew's engine" : e.engine().name();
        String thrifty = th == null || th.engine().idx() == e.engine().idx() ? ""
                : String.format(java.util.Locale.ROOT, ", thriftiest %s net %d fuel/burn %.2f", th.engine().name(), th.net(), th.fuelPerBurn());
        return String.format(java.util.Locale.ROOT, "best ship %s net %d fuel/burn %.2f%s dry %d%s (%.2f); target %s (quality %.2f + steps %.2f, chance %.2f) (distance %.2f)", name, e.net(), e.fuelPerBurn(), thrifty,
                e.dry(), k.inHand() ? ", kit in the Hand (boost " + k.boostCost() + ")" : "", view(k),
                t == null ? "none" : t.text(), t == null ? 0 : t.quality(), t == null ? 0 : t.cost(), t == null ? 0 : t.p(), raw(g, me));
    }

    /* ---------------------------------------------------------------- the best kit */

    /** The cards that could go into the Rocket: patents of the thruster and support decks in the Hand and in the stacks at hand. */
    static List<Owned> owned(GameState g, int me) {
        Player p = g.players.get(me);
        CardDb db = GameData.get().cards;
        List<Owned> out = new ArrayList<>();
        Set<String> bernals = BernalKit.reserved(g, me); // the Home Bernal's supports are not the ship's
        for (int i = 0; i < p.hand.size(); i++) {
            String id = p.hand.get(i);
            if (Contracts.isContract(id) || bernals.contains(id)) continue;
            String deck = db.deckOf(id);
            if (THRUSTERS.contains(deck) || SUPPORTS.contains(deck)) out.add(new Owned(CardInst.patent(id, "w", 800000 + i), i, deck));
        }
        for (String k : List.of("rocket", "leo", BernalStack.KALPANA, BernalStack.STANFORD)) {
            Stack s = p.stacks.get(k);
            if (s == null || (BernalStack.isKey(k) && !BernalStack.isAnchored(s))) continue;
            for (CardInst c : s.cards) {
                if (c.crew != null || BernalStack.isBernalCard(c) || Contracts.isContractCard(c)) continue;
                String deck = db.deckOf(c.id);
                if (THRUSTERS.contains(deck) || SUPPORTS.contains(deck)) out.add(new Owned(c, -1, deck));
            }
        }
        return out;
    }

    /**
     * The owned cards by the node they stand on: the Hand's (and the cards imagined in it) at the Bank node, a stack's where the stack stands, a
     * Black-Side imagined made ({@link #flipSets}: in no stack, no Hand index) where the Rocket stands - it is made into the Rocket (change 160:
     * at the Bank it joined the Hand's cards and not the Rocket's, so with one card of a set made the rest of the set was no target any more,
     * and the first ET production read as a loss).
     */
    static Map<String, List<Owned>> places(GameState g, int me, List<Owned> own) {
        Player p = g.players.get(me);
        String bank = StateOps.bankNode(p);
        Map<String, List<Owned>> out = new java.util.LinkedHashMap<>();
        for (Owned o : own) {
            String node = bank;
            if (o.handIdx() < 0) {
                boolean found = false;
                for (String k : List.of("rocket", "leo", BernalStack.KALPANA, BernalStack.STANFORD)) {
                    Stack s = p.stacks.get(k);
                    if (s != null && s.cards.contains(o.card())) { node = StateOps.stackNode(p, k); found = true; break; }
                }
                if (!found && "b".equals(o.card().side) && p.stacks.rocket != null && p.stacks.rocket.node != null) node = p.stacks.rocket.node;
            }
            out.computeIfAbsent(node == null ? bank : node, x -> new ArrayList<>()).add(o);
        }
        return out;
    }

    /**
     * The best kit from the owned cards plus {@code extraIds} (deck cards imagined in the Hand), minus nothing: the Crew alone, each
     * thruster with the supports it needs, and the thriftiest thrusters paired with the strongest. Memoised by the cards, the same
     * for every instance of the goal. Null when the Crew is lost.
     */
    public Kit bestKit(GameState g, int me, List<String> extraIds) {
        return bestKit(g, me, extraIds, null);
    }

    private Kit bestKit(GameState g, int me, List<String> extraIds, String withoutId) {
        if (RocketKit.crew(g, me) == null) return null;
        List<Owned> own = new ArrayList<>(owned(g, me));
        if (withoutId != null) { // one copy of the card less: a Hand copy first, else the one on the map (a thruster flying in the Rocket is not spare)
            int at = -1;
            for (int i = 0; i < own.size(); i++) if (own.get(i).card().id.equals(withoutId) && (at < 0 || (own.get(i).handIdx() >= 0 && own.get(at).handIdx() < 0))) at = i;
            if (at >= 0) own.remove(at);
        }
        CardDb db = GameData.get().cards;
        int n = g.players.get(me).hand.size();
        for (String id : extraIds) own.add(new Owned(CardInst.patent(id, "w", 810000 + own.size()), n++, db.deckOf(id)));
        return bestOf(g, me, own);
    }

    /** The best kit from the cards on the map (no Hand card): the ship that flies without a boost. Null when the Crew is lost. */
    Kit bestKitOnMap(GameState g, int me) {
        if (RocketKit.crew(g, me) == null) return null;
        List<Owned> own = new ArrayList<>(owned(g, me));
        own.removeIf(o -> o.handIdx() >= 0);
        return bestOf(g, me, own);
    }

    /** The best kit from the cards aboard the Rocket: the ship that flies now. Null when the Crew is lost. */
    Kit bestKitAboard(GameState g, int me) {
        Stack r = g.players.get(me).stacks.rocket;
        if (r == null || RocketKit.crew(g, me) == null) return null;
        List<Owned> own = new ArrayList<>(owned(g, me));
        own.removeIf(o -> o.handIdx() >= 0 || !r.cards.contains(o.card()));
        return bestOf(g, me, own);
    }

    /** The uids of the best kit on the map once it beats the Crew's own engine ({@link #beatsCrew}), else none: the ship the Crew flies. */
    Set<Integer> flyingKit(GameState g, int me) {
        Kit k = bestKitOnMap(g, me);
        if (k == null || k.thrusterId() == null || !beatsCrew(g, me, k)) return Set.of();
        Set<Integer> out = new java.util.HashSet<>();
        for (Owned o : k.cards()) if (o.card().uid != null) out.add(o.card().uid);
        return out;
    }

    private Kit bestOf(GameState g, int me, List<Owned> own) {
        // A kit is made of cards in one place: the Hand joins the stacks at the Bank, a stack elsewhere (the Rocket out on a flight) is a
        // place of its own (change 80, seed 61 P1 Y46: the Rocket's thruster at Ceres paired with a generator at the Bank, a kit nobody could build).
        Map<String, List<Owned>> places = places(g, me, own);
        // Only where the Rocket is assembled: the Bank and the Rocket's own Space (change 85, seed 71 fix84 P0 Y40-Y84: De Laval Nozzle + Rubbia
        // lay in LEO since Y12, the Bank moved to the Home Bernal at Y25, and the kit counted as the ship the Crew flies - nothing took it aboard).
        Stack rocket = g.players.get(me).stacks.rocket;
        String bank = StateOps.bankNode(g.players.get(me));
        places.keySet().removeIf(n -> !n.equals(bank) && (rocket == null || !n.equals(rocket.node)));
        if (places.size() > 1) {
            Kit best = null;
            for (List<Owned> at : places.values()) {
                Kit k = bestOne(g, me, at);
                if (k != null && (best == null || k.distance() < best.distance())) best = k;
            }
            return best;
        }
        return bestOne(g, me, places.isEmpty() ? List.of() : places.values().iterator().next());
    }

    /**
     * The best kit of the Rocket's cards and those lying in LEO while the Bank stands elsewhere, as if they were in one place (the Rocket flies
     * there and takes them aboard, {@link RocketPickupGoal}); null without such cards or without the Crew.
     */
    Kit bestKitWithLeo(GameState g, int me) {
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket, leo = p.stacks.leo;
        if (r == null || leo == null || leo.cards.isEmpty() || RocketKit.crew(g, me) == null) return null;
        if (StateOps.stackNode(p, "leo").equals(StateOps.bankNode(p))) return null;
        List<Owned> own = new ArrayList<>(owned(g, me));
        own.removeIf(o -> o.handIdx() >= 0 || !(r.cards.contains(o.card()) || leo.cards.contains(o.card())));
        if (own.stream().noneMatch(o -> leo.cards.contains(o.card()))) return null;
        return bestOne(g, me, own);
    }

    /** {@link #bestOf} of cards in one place. */
    private Kit bestOne(GameState g, int me, List<Owned> own) {
        List<String> sig = new ArrayList<>();
        for (Owned o : own) sig.add(o.card().id + (o.handIdx() >= 0 ? "@h" + o.handIdx() : "@s" + o.card().side)); // the Hand index too: the kit keeps indices
        List<CardInst> cargo = cargo(g, me);
        List<String> cargoIds = new ArrayList<>();
        for (CardInst c : cargo) cargoIds.add(c.id);
        Object mk = List.of("rocketKit", me, sig, cargoIds, StateOps.bankNode(g.players.get(me)), g.year);
        Map<Object, Object> m = memo();
        if (m != null && m.containsKey(mk)) return (Kit) m.get(mk);
        GameState c = Sim.asCurrent(g, me); // one copy for every ship tried here (its Rocket replaced each time): the copy was 39% of the plan time
        Kit best = price(g, me, List.of(), RocketKit.enginesOn(c, me, cargo, true), null);
        List<Owned> supports = own.stream().filter(o -> SUPPORTS.contains(o.deck())).toList();
        List<Alone> alone = new ArrayList<>();
        for (Owned t : own) {
            if (!THRUSTERS.contains(t.deck())) continue;
            List<Owned> kit = new ArrayList<>(List.of(t));
            kit.addAll(supports);
            List<RocketKit.EngineInfo> options = flying(c, me, kit, 1, cargo);
            if (options == null) continue;
            // Drop the supports the thruster does without (lighter, cheaper), one by one.
            for (Owned s : supports) {
                List<Owned> less = new ArrayList<>(kit);
                less.remove(s);
                List<RocketKit.EngineInfo> o2 = flying(c, me, less, 1, cargo);
                if (o2 != null && quality(g, o2) <= quality(g, options) + 1e-9) { kit = less; options = o2; }
            }
            RocketKit.EngineInfo e = options.stream().filter(x -> x.engine().idx() == 1).findFirst().orElseThrow();
            alone.add(new Alone(t, kit, e));
            Kit k = price(g, me, kit, options, t.card().id);
            if (k.distance() < best.distance()) best = k;
        }
        // The catalog's ships of owned cards: a thruster with only the supports its chain names flies where it does not with all of them
        // (game of 2026-11-06, seed 31: P1's Hall Effect + Photon Tether Rectenna on the Home Bernal was the catalog's target from Y35, the kit
        // of every support was too heavy, the bot flew the Crew's engine to the end).
        if (RocketCatalog.buys(g, me)) for (RocketCatalog.Ship s : RocketCatalog.ships(this, g, me, params)) {
            List<Owned> kit = ownedKit(s, own);
            if (kit == null || alone.stream().anyMatch(a -> a.kit().equals(kit))) continue;
            List<RocketKit.EngineInfo> options = flying(c, me, kit, 1, cargo);
            if (options == null) continue;
            alone.add(new Alone(kit.get(0), kit, options.stream().filter(x -> x.engine().idx() == 1).findFirst().orElseThrow()));
            Kit k = price(g, me, kit, options, kit.get(0).card().id);
            if (k.distance() < best.distance()) best = k;
        }
        // The pairs: thrifty for the way, strong for the landing.
        List<Alone> thrifty = alone.stream().sorted(Comparator.comparingDouble((Alone a) -> a.engine().fuelPerBurn())).limit(2).toList();
        List<Alone> strong = alone.stream().sorted(Comparator.comparingInt((Alone a) -> -a.engine().net())).limit(2).toList();
        for (Alone a : thrifty) for (Alone b : strong) {
            if (a == b) continue;
            List<Owned> kit = new ArrayList<>(List.of(a.thruster(), b.thruster()));
            for (Alone x : List.of(a, b)) for (Owned o : x.kit()) if (SUPPORTS.contains(o.deck()) && !kit.contains(o)) kit.add(o);
            List<RocketKit.EngineInfo> options = flying(c, me, kit, 2, cargo);
            if (options == null) continue;
            // The strongest of the pair's own thrusters (the cargo may fly too - a robonaut with a triangle - but it is not the kit's engine).
            int n = kit.size();
            int i = options.stream().filter(x -> x.engine().idx() >= 1 && x.engine().idx() <= n).max(Comparator.comparingInt(RocketKit.EngineInfo::net)).orElseThrow().engine().idx();
            Kit k = price(g, me, kit, options, kit.get(i - 1).card().id);
            if (k.distance() < best.distance()) best = k;
        }
        if (m != null) m.put(mk, best);
        return best;
    }

    /** The owned cards of a catalog ship, thruster first (each card matched once: the same id and side, in the Hand or on the map), or null when one is not owned. */
    private static List<Owned> ownedKit(RocketCatalog.Ship s, List<Owned> own) {
        List<Owned> out = new ArrayList<>();
        for (RocketCatalog.Reach r : s.cards()) {
            if (!r.owned()) return null;
            Owned m = null;
            for (Owned o : own) if (!out.contains(o) && o.card().id.equals(r.cardId()) && r.side().equals(o.card().side) && (o.handIdx() >= 0) == (r.where() == RocketCatalog.Where.HAND)) { m = o; break; }
            if (m == null) return null;
            out.add(m);
        }
        return out;
    }

    /** A thruster that flies alone: its kit and its engine. */
    private record Alone(Owned thruster, List<Owned> kit, RocketKit.EngineInfo engine) {}

    /** The thrust options of a kit whose first {@code thrusters} cards all fly (the cards right after the Crew in the hypothetical Rocket, the {@code cargo} aboard), or null. */
    /** The thrust options of the kit with the cargo, on {@code c} (a copy from {@link Sim#asCurrent}), or null when one of its {@code thrusters} does not fly. */
    private static List<RocketKit.EngineInfo> flying(GameState c, int me, List<Owned> kit, int thrusters, List<CardInst> cargo) {
        if (!cargo.isEmpty() && !standsAlone(c, me, kit, thrusters)) return null;
        List<RocketKit.EngineInfo> out = new ArrayList<>();
        for (RocketKit.EngineInfo e : RocketKit.enginesOn(c, me, withCargo(kit, cargo), true)) if (e.net() >= 1) out.add(e);
        for (int i = 1; i <= thrusters; i++) {
            int idx = i;
            if (out.stream().noneMatch(e -> e.engine().idx() == idx)) return null;
        }
        return out;
    }

    /**
     * Are the kit's first {@code thrusters} cards Operational on the kit's own cards and the Crew (the Bank's zone)? The cargo rides along for
     * its Mass only: the factory kit stays at the Site, so a support of its own is not the ship's (change 84, seed 71 P0 Y59-Y69: Dumbo's
     * pulsed generator ran on the factory kit's Photon Tether Rectenna, the ship's own electric generator stayed in the Home Bernal, and
     * every flight after the Factory was the Crew's 8 fuel per Burn).
     */
    static boolean standsAlone(GameState g, int me, List<Owned> kit, int thrusters) {
        Player p = g.players.get(me);
        CardInst crew = RocketKit.crewCard(p);
        List<CardInst> cards = new ArrayList<>();
        if (crew != null) cards.add(crew);
        for (Owned o : kit) cards.add(o.card());
        Cards.Analysis an = Cards.analyze(FactoryKitGoal.afterFirstUse(cards), GameData.get().map.zoneOf(StateOps.bankNode(p)));
        int off = crew != null ? 1 : 0;
        for (int i = 0; i < thrusters && i < kit.size(); i++) if (!Cards.operational(an, i + off)) return false;
        return true;
    }

    private static RocketKit.EngineInfo strongest(List<RocketKit.EngineInfo> options) { return options.stream().max(Comparator.comparingInt(RocketKit.EngineInfo::net)).orElse(null); }

    private static RocketKit.EngineInfo thriftiest(List<RocketKit.EngineInfo> options) { return options.stream().min(Comparator.comparingDouble(RocketKit.EngineInfo::fuelPerBurn)).orElse(null); }

    /** Both parts of the quality of a ship with these thrust options. */
    private double quality(GameState g, List<RocketKit.EngineInfo> options) {
        RocketKit.EngineInfo s = strongest(options), t = thriftiest(options);
        if (params.goodRocket.qModel) { wantedNet(g); double[] q = q(options, 1); return q[0] + q[1]; }
        return (t == null ? cruisePart(NO_ENGINE_FUEL, 0) : cruisePart(t.fuelPerBurn(), t.dry())) + landerPart(s == null ? 0 : s.net(), wantedNet(g));
    }

    private static RocketKit.EngineInfo crewOnly(GameState g, int me) { return RocketKit.bestEngineOf(g, me, List.of()); }

    /** The thrust option of the kit's thruster (the card right after the Crew in the hypothetical Rocket, the {@code cargo} aboard), or null when it does not fly. */
    private static RocketKit.EngineInfo thrusterEngine(GameState g, int me, List<Owned> kit, List<CardInst> cargo) {
        if (!cargo.isEmpty() && !standsAlone(g, me, kit, 1)) return null;
        for (RocketKit.EngineInfo e : RocketKit.enginesOf(g, me, withCargo(kit, cargo))) if (e.engine().idx() == 1 && e.net() >= 1) return e;
        return null;
    }

    private Kit price(GameState g, int me, List<Owned> kit, List<RocketKit.EngineInfo> options, String thrusterId) {
        List<Integer> hand = new ArrayList<>();
        for (Owned o : kit) if (o.handIdx() >= 0) hand.add(o.handIdx());
        int cost = hand.isEmpty() ? 0 : boostQuote(g, me, kit);
        RocketKit.EngineInfo s = strongest(options), t = thriftiest(options);
        double cruise = t == null ? cruisePart(NO_ENGINE_FUEL, 0) : cruisePart(t.fuelPerBurn(), t.dry());
        double lander = landerPart(s == null ? 0 : s.net(), wantedNet(g));
        if (params.goodRocket.qModel) { double[] q = q(options, 1); cruise = q[0]; lander = q[1]; } // Q: time + water, landing
        if (params.goodRocket.upBlackShare > 0 && t != null && t.net() >= params.goodRocket.upBlackMinNet) { // SU-02 (SU-02b: not for a weak cruiser)
            int nb = 0;
            for (Owned o : kit) if ("b".equals(o.card().side)) nb++;
            cruise *= Math.pow(1 - Math.min(1, params.goodRocket.upBlackShare), nb);
        }
        if (kit.stream().anyMatch(o -> pushable(o.card())) && StateOps.hasPowersat(g, g.players.get(me))) { // the push bonus off the cruise, then off the landing
            double b = params.goodRocket.pushBonus, c = Math.min(cruise, b);
            cruise -= c;
            lander = Math.max(0, lander - (b - c));
        }
        double steps = hand.isEmpty() ? 0 : cur.aquas(cost) + cur.turns(1) + params.goodRocket.handStep; // change 86: a Hand card does not fly yet
        double single = singlePart(options);
        return new Kit(kit, s, cruise + lander, cost, !hand.isEmpty(), cruise + lander + single + steps, thrusterId, t, cruise, lander, steps, single);
    }

    /** A thruster with the push symbol: a Powersat pushes it (+1 thrust, solar power out to Neptune). */
    static boolean pushable(CardInst card) {
        if (!THRUSTERS.contains(GameData.get().cards.deckOf(card.id))) return false;
        com.hf4all.game.engine.CardStats st = Cards.stats(card);
        return st.thrust != null && Boolean.TRUE.equals(st.thrust.push);
    }

    /** What boosting the kit's Hand cards costs (quoted on a copy with the imagined cards added to the Hand). */
    private static int boostQuote(GameState g, int me, List<Owned> kit) {
        GameState c = Sim.asCurrent(g, me);
        Player p = c.players.get(me);
        List<Operations.BoostItem> items = new ArrayList<>();
        for (Owned o : kit) {
            if (o.handIdx() < 0) continue;
            int idx = o.handIdx();
            if (idx >= p.hand.size() || !p.hand.get(idx).equals(o.card().id)) { p.hand.add(o.card().id); idx = p.hand.size() - 1; }
            items.add(new Operations.BoostItem(idx, null));
        }
        try {
            return Operations.boostQuote(c, items, BernalStack.hasHome(p), null);
        } catch (RuntimeException e) {
            return 99;
        }
    }

    /** The spectral type of the best kit thruster's Black-Side: the Factory type that ET-produces it (null without a thruster). */
    public String wantedFactoryType(GameState g, int me) {
        Kit k = bestKit(g, me, List.of());
        if (k == null || k.thrusterId() == null) return null;
        CardDb.CardDef def = GameData.get().cards.def(k.thrusterId());
        CardDb.CardSide black = def.b != null ? def.b : def.front();
        return black.spec;
    }

    /**
     * The Glitch dependency of the Rocket and the asks ({@link #asks}). (v2's pull of the first factory by the ET-produced
     * Black-Side went up the DAG: the factory network's site map weighs the wanted type instead.)
     */
    @Override public List<Boost> boosts(GameState g, int me, GoalContext ctx) {
        if (args.containsKey("gw")) return satisfies(g, me, args) || !AcquireCardLeaf.available(g, me, "gw") || !gwUsable(g, me) ? List.of() : List.of(Asks.research(this, params, "gw", false, "research a GW thruster"));
        if (!args.isEmpty()) return satisfies(g, me, args) ? List.of() : asks(g, me);
        List<Boost> out = new ArrayList<>(ownsGlitch() ? Glitches.boost(g, me, this, params, "rocket") : List.of());
        out.addAll(asks(g, me));
        return out;
    }

    /* ---------------------------------------------------------------- card values */

    /** {@code 10 x} how much the card lowers the distance (a card of the best kit, in the Hand or on the map, or one that would improve it); 0 otherwise. */
    @Override public double cardValue(GameState g, int me, String cardId) {
        if (Contracts.isContract(cardId) || !active(g, me)) return 0;
        if (kitBeforeShip(g, me)) return 0;
        if (late(g)) return owned(g, me).stream().anyMatch(o -> o.card().id.equals(cardId)) ? ownCardValue(g, me, cardId) : 0; // SU-03: no research late
        return Math.max(ownCardValue(g, me, cardId), catalogValue(g, me, cardId));
    }

    /** What the catalog's ships make of the card ({@link RocketCatalog#cardValue}), against the current ship. */
    private double catalogValue(GameState g, int me, String cardId) {
        String deck = GameData.get().cards.deckOf(cardId);
        if (!THRUSTERS.contains(deck) && !SUPPORTS.contains(deck)) return 0;
        Kit k = bestKit(g, me, List.of());
        return RocketCatalog.cardValue(this, g, me, cardId, k == null ? noShip(g) : view(k), params);
    }

    private double ownCardValue(GameState g, int me, String cardId) {
        String deck = GameData.get().cards.deckOf(cardId);
        if (!THRUSTERS.contains(deck) && !SUPPORTS.contains(deck)) return 0;
        // Change 206: no value from the target ship as if it were reached (its other cards may never come); the catalog's value counts the card
        // in every ship it is in, by their chances (catalogValue). A card we hold, in a target whose cards are all held (chance 1: a kit boosted
        // to LEO, away from where the Rocket is assembled), is worth that ship's gain - it is ours, so we may plan for it.
        boolean held = owned(g, me).stream().anyMatch(o -> o.card().id.equals(cardId));
        double fromTarget = 0;
        if (held) {
            double now = nowView(g, me);
            for (Target t : targets(g, me))
                if (!t.et() && t.p() >= 1 && (cardId.equals(t.thrusterId()) || t.chain().contains(cardId))) fromTarget = Math.max(fromTarget, now - t.distance());
        }
        Kit with, without;
        if (owned(g, me).stream().anyMatch(o -> o.card().id.equals(cardId))) { // in the Hand or on the map: what losing it costs
            with = bestKit(g, me, List.of());
            without = bestKit(g, me, List.of(), cardId);
        } else {
            with = bestKit(g, me, List.of(cardId));
            without = bestKit(g, me, List.of());
        }
        if (with == null || without == null) return 10 * Math.max(0, fromTarget);
        double drop = view(without) - view(with);
        boolean ownedCard = owned(g, me).stream().anyMatch(o -> o.card().id.equals(cardId));
        Double bw = bestBlackView(g, me, ownedCard ? List.of() : List.of(cardId), null);
        if (bw != null) { // what the card is worth to the Black-Side ship: a card it makes or needs
            Double bwo = ownedCard ? bestBlackView(g, me, List.of(), cardId) : bestBlackView(g, me, List.of(), null);
            double base = Math.min(view(without), bwo == null ? Double.MAX_VALUE : bwo);
            drop = Math.max(drop, base - Math.min(view(with), bw));
        }
        return 10 * Math.max(0, Math.max(drop, fromTarget));
    }

    /* ---------------------------------------------------------------- the asks to the leaves */

    @Override public Set<String> boostsTo() { return EDGES; }

    /**
     * The asks (each a v2 proposal): the target ship's next research (its thruster's deck; once the thruster is owned, its support
     * chain, {@code support-chain[card=thruster]}), the research of each deck whose visible top would improve the current ship, and the kit's boost to
     * the Bank (the Home Bernal when there is one, else LEO) - only to be flown at once (the Rocket free at the Bank: nothing waits for a Pad
     * Explosion), not while the Home Bernal goal is active (a kit in LEO has no fuel once a Home Bernal is anchored, 2B3a; the research goes on),
     * only when it beats the Crew's own engine by {@code goodRocket.switchMargin}, never with a card the factory kit counts on (one kit per
     * card) - or a sale for its money.
     */
    private List<Boost> asks(GameState g, int me) {
        List<Boost> out = new ArrayList<>();
        if (g.current != me || g.move != null || g.pending != null || g.turn.op != null) return out;
        Player p = g.players.get(me);
        Kit now = bestKit(g, me, List.of());
        if (now == null) return out;
        if (late(g)) return blackSideAsks(g, me, now); // SU-03: late, the Black-Side sets only
        Target tg = target(g, me);
        if (tg != null && !tg.et() && tg.plan() == null) {
            if (tg.owned()) out.add(Asks.supportChain(this, params, tg.thrusterId(), "the support chain of the target ship " + tg.text()));
            else if (AcquireCardLeaf.available(g, me, "thruster")) {
                String why = "research " + GameData.get().cards.def(g.decks.get("thruster").get(0)).front().name + " toward the target ship " + tg.text();
                out.add(view(now) - tg.distance() >= params.goodRocket.significantDrop ? Asks.researchClearing(this, params, "thruster", why) : Asks.research(this, params, "thruster", false, why));
            }
        }
        record Offer(String deck, double drop) {}
        List<Offer> offers = new ArrayList<>();
        Double black = bestBlackView(g, me, List.of(), null);
        for (String deck : List.of("thruster", "gw", "generator", "reactor", "radiator")) {
            List<String> d = g.decks.get(deck);
            if (d == null || d.isEmpty() || !SimHooks.visible(g, d.get(0)) || !AcquireCardLeaf.available(g, me, deck)) continue;
            if ("gw".equals(deck) && !gwUsable(g, me)) continue;
            Kit k = bestKit(g, me, List.of(d.get(0)));
            double drop = view(now) - view(k);
            if (black != null) { // a support the Black-Side ship needs (bought for the Rocket, or made at the Factory too)
                Double withTop = bestBlackView(g, me, List.of(d.get(0)), null);
                if (withTop != null) drop = Math.max(drop, Math.min(view(now), black) - withTop);
            }
            if (drop > 1e-9) offers.add(new Offer(deck, drop));
        }
        offers.sort(Comparator.comparingDouble(Offer::drop).reversed());
        for (Offer o : offers) {
            String why = "research " + GameData.get().cards.def(g.decks.get(o.deck()).get(0)).front().name + " for a better rocket";
            out.add(o.drop() >= params.goodRocket.significantDrop ? Asks.researchClearing(this, params, o.deck(), why) : Asks.research(this, params, o.deck(), false, why));
        }
        Set<String> asked = new java.util.HashSet<>();
        for (Boost b : out) if (AcquireCardLeaf.NAME.equals(b.to()) && b.params().get("deck") != null) asked.add(b.params().get("deck"));
        out.addAll(RocketCatalog.asks(this, g, me, view(now), asked, params));
        out.addAll(blackSideAsks(g, me, now));
        out.addAll(richAsks(g, me, now, offers.isEmpty()));
        if (now.inHand() && FactoryNetworkGoal.rocketFree(g, me) && !FactoryNetworkGoal.homeFirst(g, me, ctx) && beatsCrew(g, me, now) && !sharesFactoryKit(g, me, now)) {
            if (AquasLeaf.free(g, me, ctx, this) >= now.boostCost()) { // never the Aquas another goal asked for (change 71: seed 41 P1 Y40, the Bernal's fuel)
                List<String> ids = new ArrayList<>(), names = new ArrayList<>();
                for (int i : now.handIdxs()) { ids.add(p.hand.get(i)); names.add(GameData.get().cards.def(p.hand.get(i)).front().name); }
                out.add(Asks.boost(this, params, ids, BernalStack.hasHome(p) ? "home" : "leo", null, 0, "boost the rocket kit " + names + " for " + now.boostCost()));
            } else {
                out.add(Asks.sale(this, params, "money for the rocket kit"));
            }
        }
        return out;
    }

    /**
     * Cards a Factory of ours can remake on their Black-Side ({@code flips}: Hand cards, or White-Side cards the Rocket flies, decommissioned there
     * first) and the best ship with them; {@code card} is the first thruster of the flips (else the first card), {@code name} their Black-Side names.
     * {@code view} is the ship's view plus a Turn per ET production after the first (one Operation each).
     */
    record BlackSide(String node, String card, String name, Kit kit, List<Owned> flips, double view) {}

    /** At most this many cards remade at one Factory are tried together (every subset up to {@code goodRocket.maxFlips} of the first ones). */
    private static final int MAX_MAKEABLE = 6;

    final List<BlackSide> blackSides(GameState g, int me) { return blackSides(g, me, List.of(), null); }

    /**
     * What the Factories of ours can make of our cards (the user's rule of 2026-11-06): a Hand card, or a card the Rocket flies on its White-Side
     * (decommissioned to the Hand at the Factory, then made into the Rocket, {@link EtProduceLeaf}), alone or together with other cards made there
     * - a Black-Side may need other supports, which may be Black-Sides too. {@code extraIds}: deck cards imagined in the Hand; {@code withoutId}:
     * one owned copy of that card less. A set is kept only when the best ship uses each card of it (a smaller set says the rest).
     */
    final List<BlackSide> blackSides(GameState g, int me, List<String> extraIds, String withoutId) {
        List<BlackSide> out = new ArrayList<>();
        Player p = g.players.get(me);
        List<String> sites = new ArrayList<>();
        for (String id : StateOps.siteIds(g)) {
            com.hf4all.game.model.Site s = g.sites.get(id);
            if (s != null && s.factory && s.claim != null && s.claim == me) sites.add(id);
        }
        if (sites.isEmpty()) return out;
        List<Owned> own = flipBase(g, me, extraIds, withoutId);
        for (String site : sites) {
            List<Owned> makeable = new ArrayList<>();
            for (Owned o : own) if ((remakeable(g, me, o) || loadableHere(g, me, o)) && Operations.etMatches(g, p, site, o.card().id)) makeable.add(o);
            out.addAll(flipSets(g, me, own, site, makeable));
        }
        return out;
    }

    /**
     * The owned cards a target may count on, with {@code extraIds} imagined in the Hand and one copy of {@code withoutId} less. The factory kit's
     * Hand cards count (change 160): a card made into the Rocket flies the kit too, which counts it aboard (its boost is cheaper by it), as
     * {@link #bestKit} already shares a support with the kit. Seed 131 P0 Y30 (2026-11-09): the Rocket stood at its C Factory on Mars with
     * Hall Effect unpowered (its generator went with the industrialization), the kit's Cascade Photovoltaic in the Hand made Buckyball C60
     * there, yet the kit's claim on the card hid it: the Crew's engine flew home at 8 fuel per Burn.
     */
    private List<Owned> flipBase(GameState g, int me, List<String> extraIds, String withoutId) {
        List<Owned> all = owned(g, me);
        List<Owned> own = new ArrayList<>(withoutFactoryKit(g, me, all));
        for (Owned o : all) if (o.handIdx() >= 0 && !own.contains(o)) own.add(o);
        if (withoutId != null) {
            int at = -1;
            for (int i = 0; i < own.size(); i++) if (own.get(i).card().id.equals(withoutId) && (at < 0 || (own.get(i).handIdx() >= 0 && own.get(at).handIdx() < 0))) at = i;
            if (at >= 0) own.remove(at);
        }
        int n = g.players.get(me).hand.size();
        for (String id : extraIds) own.add(new Owned(CardInst.patent(id, "w", 810000 + own.size()), n++, GameData.get().cards.deckOf(id)));
        return own;
    }

    /**
     * A card that can be remade on its Black-Side: in the Hand, or aboard the Rocket on its White-Side. Change 193 (gw-tw-06, seed 92919 loop
     * g24 P0 Y63): never a promoted card (its Purple-Side, a TW): "remake Mini-Mag Orion Z-pinch Fission in the Rocket" decommissioned the
     * Operational Solem Medusa Tugged Orion promoted two years before, and the TW was lost until Y71.
     */
    private static boolean remakeable(GameState g, int me, Owned o) {
        if (GameData.get().cards.def(o.card().id).b == null || "b".equals(o.card().side)) return false;
        if (o.handIdx() >= 0) return true;
        Stack r = g.players.get(me).stacks.rocket;
        return r != null && o.card().uid != null && !com.hf4all.game.engine.Promotion.isPromoted(o.card()) && r.cards.contains(o.card());
    }

    /**
     * SQ-04: a card the Rocket can carry to a Factory to be remade there: {@link #remakeable}, or a White-Side card of our LEO stack or an anchored
     * Bernal (it goes aboard at the Bank before the flight). The D scenario, Y30: Re Solar Moth in the Home Bernal (no Rocket yet) read no D gain,
     * and the type plan went for M on the Hand's Flywheel Compulsator.
     */
    private static boolean remakeableLater(GameState g, int me, Owned o) {
        if (remakeable(g, me, o)) return true;
        if (o.handIdx() >= 0 || GameData.get().cards.def(o.card().id).b == null || "b".equals(o.card().side) || o.card().uid == null
                || com.hf4all.game.engine.Promotion.isPromoted(o.card())) return false;
        Player p = g.players.get(me);
        for (String k : List.of("leo", BernalStack.KALPANA, BernalStack.STANFORD)) {
            Stack s = p.stacks.get(k);
            if (s != null && s.cards.contains(o.card())) return true;
        }
        return false;
    }

    /**
     * Review p8: a White-Side card of our LEO stack or an anchored Bernal on the Rocket's own Space ({@link #remakeableLater}) - a free transfer
     * takes it aboard ({@link ShipTripBuilder}), after which it is a Rocket card like any other. Only there: away from it the card is out of reach
     * until the Rocket is back (the type plan counts it anyway, {@link #blackUpgradeGains}).
     */
    private static boolean loadableHere(GameState g, int me, Owned o) {
        Stack r = g.players.get(me).stacks.rocket;
        if (r == null || r.node == null || o.handIdx() >= 0 || r.cards.contains(o.card()) || !remakeableLater(g, me, o)) return false;
        Stack s = ShipTripBuilder.holder(g, me, o.card().uid);
        return s != null && r.node.equals(s.node);
    }

    /** Every set of up to {@code goodRocket.maxFlips} of the {@code makeable} cards remade at {@code site}, with the best ship that uses them all. */
    private List<BlackSide> flipSets(GameState g, int me, List<Owned> own, String site, List<Owned> makeable) {
        List<BlackSide> out = new ArrayList<>();
        List<Owned> m = makeable.size() > MAX_MAKEABLE ? makeable.subList(0, MAX_MAKEABLE) : makeable;
        for (int mask = 1; mask < 1 << m.size(); mask++) {
            if (Integer.bitCount(mask) > params.goodRocket.maxFlips) continue;
            List<Owned> flips = new ArrayList<>(), with = new ArrayList<>(own);
            Set<Integer> uids = new java.util.HashSet<>();
            for (int i = 0; i < m.size(); i++) {
                if ((mask & 1 << i) == 0) continue;
                Owned o = m.get(i);
                flips.add(o);
                with.remove(o);
                int uid = 830000 + i;
                uids.add(uid);
                with.add(new Owned(CardInst.patent(o.card().id, "b", uid), -1, o.deck()));
            }
            Kit k = bestOf(g, me, with);
            boolean all = usesAll(k, uids);
            if (all) addSet(out, site, flips, k);
            // Review p11: the set is also rated on the cards that fly - the Rocket's, the flips and the map's where the Rocket stands, no White-Side
            // Hand card. The best kit of all may be the Hand's at the Bank (boosted) and leave the flips out, or take a White-Side Hand card,
            // which the pickup and the ship-trip refuse; either way the set itself, which betters the ship the Crew flies, was lost.
            if (!all || k.inHand()) {
                List<Owned> fly = new ArrayList<>(with);
                fly.removeIf(o -> o.handIdx() >= 0);
                Kit kf = bestOf(g, me, fly);
                if (kf != null && !kf.inHand() && usesAll(kf, uids)) addSet(out, site, flips, kf);
            }
        }
        return out;
    }

    private static boolean usesAll(Kit k, Set<Integer> uids) {
        if (k == null) return false;
        Set<Integer> used = new java.util.HashSet<>();
        for (Owned o : k.cards()) if (o.card().uid != null) used.add(o.card().uid);
        return used.containsAll(uids);
    }

    private void addSet(List<BlackSide> out, String site, List<Owned> flips, Kit k) {
        Owned main = flips.stream().filter(o -> THRUSTERS.contains(o.deck())).findFirst().orElse(flips.get(0));
        List<String> names = new ArrayList<>();
        for (Owned o : flips) names.add(Cards.sideStats(o.card().id, "b").name);
        out.add(new BlackSide(site, main.card().id, String.join(" + ", names), k, flips, view(k) + cur.turns(flips.size() - 1)));
    }

    /** The best Black-Side ship's view ({@link #blackSides}), or null when no Factory of ours makes one. */
    private Double bestBlackView(GameState g, int me, List<String> extraIds, String withoutId) {
        Double best = null;
        for (BlackSide b : blackSides(g, me, extraIds, withoutId)) if (best == null || b.view() < best) best = b.view();
        return best;
    }

    /**
     * The spectral type of a Factory we lack whose Black-Sides of our cards would better the ship by {@code goodRocket.significantDrop} or more (the
     * user's rule of 2026-11-06: the site map then pulls hard to that type, {@code factoryNetwork.blackSideTypeBonus}); null when none.
     */
    public String blackUpgradeType(GameState g, int me) {
        String best = null;
        double top = params.goodRocket.upgradeMinVp; // SQ-06
        for (Map.Entry<String, Double> e : blackUpgradeGains(g, me).entrySet())
            if (e.getValue() >= top) { top = e.getValue(); best = e.getKey(); }
        return best;
    }

    /**
     * Per Factory type we lack, the most the ship gains (VP-equivalents, the view's drop) by a set of our cards made there on their Black-Sides
     * ({@link #flipSets}); a type with no such gain is absent. Change 313 (expansion-19, the type plan): {@link TypePlan} reads it. Memoised per position.
     */
    public Map<String, Double> blackUpgradeGains(GameState g, int me) {
        Map<Object, Object> memo = memo();
        Object mk = List.of("blackUpgradeGains", me, RocketKit.stateKey(g, me), g.players.get(me).hand);
        if (memo != null && memo.containsKey(mk)) {
            @SuppressWarnings("unchecked") Map<String, Double> hit = (Map<String, Double>) memo.get(mk);
            return hit;
        }
        Map<String, Double> out = new java.util.LinkedHashMap<>();
        Kit now = bestKit(g, me, List.of());
        if (now != null) {
            List<Owned> own = flipBase(g, me, List.of(), null);
            for (String type : List.of("C", "S", "M", "V", "D", "H")) {
                if (FactoryNetworkGoal.ownsFactory(g, me, type) != null) continue;
                List<Owned> makeable = new ArrayList<>();
                for (Owned o : own) if (remakeableLater(g, me, o) && type.equals(Cards.sideStats(o.card().id, "b").spec)) makeable.add(o);
                double top = 0;
                for (BlackSide b : flipSets(g, me, own, null, makeable)) top = Math.max(top, setWorth(g, now, b)); // SQ-06: VP over the horizon, the whole ship
                if (top > 0) out.put(type, top);
            }
        }
        if (memo != null) memo.put(mk, out);
        return out;
    }

    /**
     * At the Factory where the Rocket stands, the best set of Black-Sides that betters the ship by {@code goodRocket.significantDrop}: one ET
     * production per card of it ({@link RocketPickupGoal} orders the flight there).
     */
    /**
     * SQ-04: the Rocket stands on a Factory of ours where a Black-Side set betters the ship by {@code goodRocket.significantDrop} (its
     * {@link #blackSideAsks}). The D scenario Y39: on the new Hygiea Factory with Photon Heliogyro -> Electric Sail waiting (the cruise distance 1.37
     * -> 0.39), the next Factory's committed plan took the Turn's Operation for a refuel and flew the Rocket off; the upgrade never came.
     */
    public boolean upgradeHere(GameState g, int me) {
        Stack r = g.players.get(me).stacks.rocket;
        if (r == null || r.cards.isEmpty()) return false;
        com.hf4all.game.model.Site st = g.sites.get(r.node);
        if (st == null || !st.factory || st.claim == null || st.claim != me) return false;
        Kit now = bestKit(g, me, List.of());
        return now != null && !blackSideAsks(g, me, now).isEmpty();
    }

    private List<Boost> blackSideAsks(GameState g, int me, Kit now) {
        List<Boost> out = new ArrayList<>();
        Stack r = g.players.get(me).stacks.rocket;
        if (r == null || r.cards.isEmpty()) return out;
        BlackSide best = null;
        double top = Double.NEGATIVE_INFINITY;
        for (BlackSide b : blackSides(g, me)) {
            if (!b.node().equals(r.node) || !worthMaking(g, me, now, b)) continue; // SQ-06: one decision for the whole ship, in VP
            double w = setWorth(g, now, b);
            if (w > top && fliesFrom(g, me, r, b) && makeable(g, me, b)) { best = b; top = w; }
        }
        if (best == null) return out;
        for (Owned o : best.flips()) {
            String name = Cards.sideStats(o.card().id, "b").name;
            out.add(o.handIdx() >= 0
                    ? Asks.to(this, params, EtProduceLeaf.NAME, Map.of("site", best.node(), "card", o.card().id, "into", "rocket"), "ET-produce " + name + " into the Rocket")
                    : Asks.to(this, params, EtProduceLeaf.NAME, Map.of("site", best.node(), "uid", String.valueOf(o.card().uid)), "remake " + name + " in the Rocket"));
        }
        return out;
    }

    /**
     * Change 267 (SS-02): does the Rocket {@code r} fly from where it stands once {@code b} is made into it - its cards (no Crew) with the
     * flips' White-Sides aboard replaced by their Black-Sides and the Hand's added, an engine of net 1 there. The set is rated as a ship at the
     * Bank ({@link #bestOne}) of only the cards it uses, where a solar generator works; on a Factory in the belt, with all it carries, it may have
     * no thrust at all. Seed 28137 g62 P0 Y34: the Rocket dead on Eichsfeldia (its Pulsed Inductive's generator and reactor went with the Y27
     * industrialization) was remade as the Dual-Stage 4-Grid on its Rankine Solar Dynamic - net 0 there - while the Hand's AMTEC made a JTEC
     * H2 Thermoelectric that flew it.
     */
    private static boolean fliesFrom(GameState g, int me, Stack r, BlackSide b) {
        List<CardInst> cards = new ArrayList<>();
        for (CardInst c : r.cards) if (c.crew == null) cards.add(c);
        int uid = 990000;
        for (Owned o : b.flips()) {
            if (o.handIdx() >= 0) { cards.add(CardInst.patent(o.card().id, "b", uid++)); continue; }
            int at = cards.indexOf(o.card());
            if (at >= 0) cards.set(at, CardInst.patent(o.card().id, "b", o.card().uid == null ? uid++ : o.card().uid));
        }
        if (cards.isEmpty()) return false;
        for (RocketKit.EngineInfo e : RocketKit.enginesOfExactly(g, me, cards, r.node)) if (e.net() >= 1) return true;
        // SQ-04: with the Crew aboard its engine flies the remade ship home (makeable, EXP-12, keeps a remake that strands the rest). The D
        // scenario Y39: Photon Heliogyro -> Electric Sail at Hygiea, a sail with no thrust in the belt, was the cruise target and a pickup stop
        // but never asked - the Crew's Rocket flew home past it.
        List<CardInst> withCrew = new ArrayList<>(cards);
        for (CardInst c : r.cards) if (c.crew != null) withCrew.add(c);
        if (withCrew.size() > cards.size())
            for (RocketKit.EngineInfo e : RocketKit.enginesOfExactly(g, me, withCrew, r.node)) if (e.net() >= 1) return true;
        return false;
    }

    /**
     * Change 271 (EXP-12): can the set {@code b} be made into the Rocket where it stands - false only when the Rocket stands on {@code b}'s
     * Factory away from the Bank with the Crew aboard and, the set made (on a copy, as {@link EtProduceLeaf} plays it: a remade card
     * decommissioned to the Hand, each card ET-produced into the Rocket, an Operation each), only the Crew gets home
     * ({@link CrewHomeGoal#onlyCrewGetsHome}) while the whole ship got home before it: the leaf refuses that production (change 167; change
     * 270 makes it where only the Crew got home already), so the set is no target, no ask and no stop there. Seed 1451 g69 P0 Y55-Y61: the Crew's Rocket on the new Factory at Dione kept "ET-produce Pulsed Plasmoid at Dione" as its
     * cruise target, leaving it read as a loss, the leaf never proposed the remake - 7 years there, the next kit waiting. A set at another
     * Factory is read when the Rocket stands there.
     */
    boolean makeable(GameState g, int me, BlackSide b) {
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        if (ctx == null || g.current != me || r == null || !b.node().equals(r.node) || StateOps.bankNode(p).equals(r.node) || r.cards.stream().noneMatch(c -> c.crew != null)) return true;
        List<String> flips = new ArrayList<>();
        for (Owned o : b.flips()) flips.add(o.handIdx() >= 0 ? o.card().id : "u" + o.card().uid);
        Map<Object, Object> m = memo();
        Object mk = List.of("blackMakeable", me, RocketKit.stateKey(g, me), List.copyOf(p.hand), b.node(), flips);
        if (m != null && m.get(mk) instanceof Boolean v) return v;
        boolean out = makeableNow(g, me, b);
        if (m != null) m.put(mk, out);
        return out;
    }

    private boolean makeableNow(GameState g, int me, BlackSide b) {
        if (CrewHomeGoal.onlyCrewGetsHome(g, me, ctx, params)) return true; // change 270 (expansion-11): the leaf makes it where that is so already
        GameState c = Sim.copy(g);
        try {
            for (Owned o : b.flips()) {
                c.turn = com.hf4all.game.model.Turn.fresh(); // one ET production per Operation: the set takes a Turn per card
                Player cp = c.players.get(me);
                int hi = -1;
                if (o.handIdx() >= 0) hi = cp.hand.indexOf(o.card().id);
                else {
                    int at = -1;
                    for (int i = 0; i < cp.stacks.rocket.cards.size(); i++) if (o.card().uid != null && o.card().uid.equals(cp.stacks.rocket.cards.get(i).uid)) at = i;
                    if (at < 0) return true;
                    com.hf4all.game.bot.Cmd d = com.hf4all.game.bot.Cmd.of("actions.voluntaryDecommission", "rocket", at);
                    com.hf4all.game.api.Rpc.call(c, d.cmd(), d.args());
                    hi = cp.hand.size() - 1;
                }
                if (hi < 0) return true;
                com.hf4all.game.bot.Cmd et = com.hf4all.game.bot.Cmd.of("ops.etProduce", b.node(), hi, "rocket", null, null, List.of());
                com.hf4all.game.api.Rpc.call(c, et.cmd(), et.args());
            }
        } catch (RuntimeException e) {
            return true; // the engine refuses a step: the planner's trial reads it
        }
        return !CrewHomeGoal.onlyCrewGetsHome(c, me, ctx, params);
    }

    /** The asks of a rich purse ({@link StrongEngineGoal} makes them): {@code topsUseless}: no deck top betters the ship. */
    protected List<Boost> richAsks(GameState g, int me, Kit now, boolean topsUseless) { return List.of(); }

    /**
     * Can the GW thruster on top of its deck be made at all: a Factory of ours of its spectral type (a GW card enters the map only by ET
     * production there, 1A2a). Researched blindly it is a dead Hand card: GwScenarioChecks (2026-11-04) bought a V-type Levitated Dipole with
     * an H Factory, held it until a Budget Cut took it, and bought again.
     */
    static boolean gwUsable(GameState g, int me) {
        List<String> d = g.decks.get("gw");
        if (d == null || d.isEmpty() || !SimHooks.visible(g, d.get(0))) return false;
        CardDb.CardDef def = GameData.get().cards.def(d.get(0));
        String spec = def.b == null ? null : def.b.spec;
        return spec != null && FactoryNetworkGoal.ownsFactory(g, me, spec) != null;
    }

    /** The kit is better than the Crew's own engine by more than {@code goodRocket.switchMargin}. */
    private boolean beatsCrew(GameState g, int me, Kit kit) {
        return quality(g, RocketKit.enginesOf(g, me, List.of())) - kit.quality() > params.goodRocket.switchMargin;
    }

    /** Does the kit's Hand card belong to the factory kit while the first factory is pursued (one kit per card)? */
    boolean sharesFactoryKit(GameState g, int me, Kit kit) {
        if (ctx == null) return false;
        for (Goal goal : ctx.goals()) {
            if (!(goal instanceof FactoryNetworkGoal fg) || !fg.active(g, me)) continue;
            Set<Integer> theirs = new java.util.HashSet<>();
            for (Owned o : fg.kit(g, me).cards()) if (o.handIdx() >= 0) theirs.add(o.handIdx());
            for (int i : kit.handIdxs()) if (theirs.contains(i)) return true;
        }
        return false;
    }

    /* ---------------------------------------------------------------- the target ship (the chain of stages toward it) */

    /** The marker of a support no visible card provides: a generic card of {@code goodRocket.assumedSupportMass}. */
    static final String GENERIC = "generic:";

    /**
     * A candidate ship: the thruster (owned or the visible top of its deck), its support chain (owned cards, visible deck tops,
     * generic supports), its quality, the cost of the steps still ahead and their sum; {@code et}: the thruster's Black-Side
     * ET-produced at a Factory of its type.
     */
    public record Target(String thrusterId, boolean owned, boolean et, List<String> chain, double quality, double cost, double distance, String text, RocketCatalog.Priced plan, double p) {
        public Target(String thrusterId, boolean owned, boolean et, List<String> chain, double quality, double cost, double distance, String text, double p) {
            this(thrusterId, owned, et, chain, quality, cost, distance, text, null, p);
        }

        /** The expected gain over a current ship at {@code now} (change 206): its gain times the chance of the cards it lacks. */
        public double gain(double now) { return p * Math.max(0, now - distance); }
    }

    /** The thrust a good ship needs: {@link #wantedNet}, or the factory goal's landing (Size + 1 of its best Site) when higher. */
    double targetNet(GameState g, int me) {
        double need = wantedNet(g);
        if (askingFactory) return need; // the factory goal asks this goal back (its wanted type): no loop
        askingFactory = true;
        try {
            if (ctx != null) for (Goal goal : ctx.goals()) if (goal instanceof FactoryNetworkGoal fg && fg.active(g, me)) need = Math.max(need, fg.requiredNet(g, me));
        } finally {
            askingFactory = false;
        }
        return need;
    }

    private boolean askingFactory;

    /**
     * The factory kit's cards as the ship's cargo while the factory network is active: the engine is judged at the Mass it will carry (game H of
     * 2026-11-04, P1: a Re Solar Moth of net 13 on a Dry Mass of 1 was net 1 under the kit of Mass 10, the trip flew on the Crew's 9-fuel Burns
     * and ended one leg short of Hygiea, the kit written off). Empty while the factory goal itself asks this goal (no loop).
     */
    List<CardInst> cargo(GameState g, int me) {
        if (ctx == null || askingFactory) return List.of();
        askingFactory = true;
        try {
            for (Goal goal : ctx.goals()) if (goal instanceof FactoryNetworkGoal fg && fg.active(g, me)) {
                List<CardInst> out = new ArrayList<>();
                for (Owned o : fg.kit(g, me).cards()) out.add(o.card());
                return out;
            }
        } finally {
            askingFactory = false;
        }
        return List.of();
    }

    /** The kit's cards and the cargo it does not already hold (a kit support that is the factory kit's too rides once). */
    private static List<CardInst> withCargo(List<Owned> kit, List<CardInst> cargo) {
        List<CardInst> cards = new ArrayList<>();
        Set<String> ids = new java.util.HashSet<>();
        for (Owned o : kit) { cards.add(o.card()); ids.add(o.card().id); }
        for (CardInst c : cargo) if (!ids.contains(c.id)) cards.add(c);
        return cards;
    }

    /** The Mass of these cards. */
    static int massOf(List<CardInst> cards) {
        int m = 0;
        for (CardInst c : cards) m += Cards.massOf(c);
        return m;
    }

    /** What this goal counts of a ship on one engine, against {@code targetNet}. */
    double quality(RocketKit.EngineInfo e, double targetNet) {
        if (params.goodRocket.qModel) {
            double[] q = e == null ? q(List.of(), 1) : q(e.net(), e.fuelPerBurn(), e.dry());
            return own(q[0], q[1], e == null ? singlePart(0, NO_ENGINE_FUEL) : singlePart(e.net(), e.fuelPerBurn()));
        }
        if (e == null) return own(cruisePart(NO_ENGINE_FUEL, 0), landerPart(0, targetNet), singlePart(0, NO_ENGINE_FUEL));
        return own(cruisePart(e.fuelPerBurn(), e.dry()), landerPart(e.net(), targetNet), singlePart(e.net(), e.fuelPerBurn()));
    }

    /** What this goal counts of a ship with these thrust options, against {@code targetNet} ({@link RocketCatalog}'s ships). */
    double shipQuality(List<RocketKit.EngineInfo> options, double targetNet) {
        RocketKit.EngineInfo s = strongest(options), t = thriftiest(options);
        if (s == null) return quality((RocketKit.EngineInfo) null, targetNet);
        if (params.goodRocket.qModel) { double[] q = q(options, 1); return own(q[0], q[1], singlePart(options)); }
        return own(cruisePart(t.fuelPerBurn(), t.dry()), landerPart(s.net(), targetNet), singlePart(options));
    }

    /** The quality of a ship whose chain is incomplete, estimated from the thruster card (its thrust, fuel per Burn) and the masses. */
    double estimated(CardDb.CardSide side, int dry, double targetNet) {
        if (side.thrust == null) return quality(null, targetNet);
        int net = (int) side.thrust.t + Engines.classMod(com.hf4all.game.engine.FuelTrack.weightClass(com.hf4all.game.engine.FuelTrack.massToStep(dry + 1)).name());
        if (params.goodRocket.qModel) { double[] q = q(net, side.thrust.f, dry); return own(q[0], q[1], singlePart(net, side.thrust.f)); }
        return own(cruisePart(side.thrust.f, dry), landerPart(net, targetNet), singlePart(net, side.thrust.f));
    }

    /** Every candidate ship, best first (memoised per plan). */
    public List<Target> targets(GameState g, int me) {
        if (RocketKit.crew(g, me) == null) return List.of();
        List<String> tops = new ArrayList<>();
        for (String d : List.of("thruster", "gw", "generator", "reactor", "radiator")) {
            List<String> deck = g.decks.get(d);
            tops.add(deck == null || deck.isEmpty() || !SimHooks.visible(g, deck.get(0)) ? "-" : deck.get(0));
        }
        Object mk = List.of("rocketTargets", name(), RocketKit.stateKey(g, me), tops, askingFactory, late(g));
        Map<Object, Object> m = memo();
        if (m != null && m.containsKey(mk)) {
            @SuppressWarnings("unchecked") List<Target> hit = (List<Target>) m.get(mk);
            return hit;
        }
        List<Target> out = computeTargets(g, me);
        if (!late(g)) out.addAll(RocketCatalog.targets(this, g, me, params)); // the ships of every reachable card, the whole decks in order
        double now = nowView(g, me);
        out.sort(Comparator.comparingDouble((Target t) -> -t.gain(now)).thenComparingDouble(Target::distance)); // change 206: by the expected gain
        if (m != null) m.put(mk, out);
        return out;
    }

    private List<Target> computeTargets(GameState g, int me) {
        double net = targetNet(g, me);
        List<Owned> own = withoutFactoryKit(g, me, owned(g, me));
        List<Target> out = new ArrayList<>();
        List<String> thrusters = new ArrayList<>();
        for (Owned o : own) if ("thruster".equals(o.deck())) thrusters.add(o.card().id);
        List<String> td = g.decks.get("thruster");
        String top = td == null || td.isEmpty() || !SimHooks.visible(g, td.get(0)) ? null : td.get(0);
        if (top != null && Operations.bidBlock(g, me, "thruster") == null) thrusters.add(top);
        if (late(g)) thrusters.clear(); // SU-03: late, the ET-production targets only
        for (String t : new java.util.LinkedHashSet<>(thrusters)) {
            boolean owned = own.stream().anyMatch(o -> o.card().id.equals(t));
            boolean isTop = t.equals(top) && !owned;
            out.add(candidate(g, me, own, t, owned, isTop, net));
        }
        // The ET-production variant: Black-Sides of our cards (the Hand's, or the Rocket's own, remade) made at a Factory of ours of their type (blackSides).
        // A target only for what is asked for (blackSideAsks) and on the ship it really gives: a target that asks nothing hides every real purchase below its price. Seed 7 P0 Y50:
        // Electric Sail with no C Factory, 2.24 against 6.44 for the Crew's engine; P1 Y52-Y69: Mag Sail read 0.80 from its card alone, the real ship with it stayed at 1.80, never made.
        Kit now = bestKit(g, me, List.of());
        if (now != null) for (BlackSide b : blackSides(g, me)) {
            if (!worthMaking(g, me, now, b) || !makeable(g, me, b)) continue; // SQ-06: the whole ship's worth in VP
            double q = b.view();
            // Change 160: the ET production there, and the way there from elsewhere - a Rocket that leaves the Factory with the Black-Sides
            // unmade loses the trip back (counted on every goal, GoalPlanner.leavesFactory), so the greedy planner no longer refuels and flies
            // home past them (seed 131 P0 Y30: the refuel scored 0.108, the ET 0.079, and the Rocket never came back).
            Stack rk = g.players.get(me).stacks.rocket;
            double cost = cur.turns(1) + (rk != null && b.node().equals(rk.node) ? 0 : cur.turns(params.goodRocket.etTripTurns));
            out.add(new Target(b.card(), true, true, List.of(), q, cost, q + cost, "ET-produce " + b.name() + " at " + GameData.get().map.name(b.node()), 1)); // our own cards: certain
        }
        return out;
    }

    /**
     * The cards a target ship may count on: not those of the factory kit, which stay at the Factory (one kit per card) - but for a kit card made
     * into the Rocket on its Black-Side (change 160): it was made for the ship (its target asked it, {@link #flipBase}) and flies it until the
     * industrialization takes it back to the Hand; hiding it made the ET production read as a loss of the target it reached.
     */
    List<Owned> withoutFactoryKit(GameState g, int me, List<Owned> own) {
        if (ctx == null) return own;
        Set<String> kit = new java.util.HashSet<>();
        for (Goal goal : ctx.goals()) if (goal instanceof FactoryNetworkGoal fg && fg.active(g, me)) for (Owned o : fg.kit(g, me).cards()) kit.add(o.card().id);
        Stack r = g.players.get(me).stacks.rocket;
        return own.stream().filter(o -> !kit.contains(o.card().id) || o.handIdx() < 0 && "b".equals(o.card().side) && r != null && r.cards.contains(o.card())).toList();
    }

    /** One candidate: its support chain completed from owned cards, then visible deck tops, then generic supports. */
    private Target candidate(GameState g, int me, List<Owned> own, String thrusterId, boolean owned, boolean isTop, double net) {
        Player p = g.players.get(me);
        CardDb db = GameData.get().cards;
        CardInst crew = RocketKit.crewCard(p);
        Owned thruster = owned ? own.stream().filter(o -> o.card().id.equals(thrusterId)).findFirst().orElseThrow()
                : new Owned(CardInst.patent(thrusterId, "w", 820000), 1000, "thruster");
        List<Owned> supports = new ArrayList<>(own.stream().filter(o -> SUPPORTS.contains(o.deck())).toList());
        List<String> chain = new ArrayList<>();
        double cost = owned ? 0 : cur.turns(1) + cur.aquas(params.research.assumedCost);
        int generic = 0;
        String zone = GameData.get().map.zoneOf(StateOps.bankNode(p));
        String lastMissing = null;
        BotParams.Catalog rc = params.rocketCatalog;
        double chance = owned ? 1 : rc.pTop; // change 206: a card not held may not come
        for (int k = 0; k < 4; k++) {
            List<CardInst> cards = new ArrayList<>(List.of(crew, thruster.card()));
            for (Owned s : supports) cards.add(s.card());
            Cards.Analysis an = Cards.analyze(FactoryKitGoal.afterFirstUse(cards), zone);
            if (Cards.operational(an, 1)) break;
            String why = String.join(" ", an.reasons.get(1));
            String d = !an.supported[1] ? (why.contains("reactor") ? "reactor" : why.contains("generator") ? "generator" : "radiator") : "radiator";
            List<String> deck = g.decks.get(d);
            String dt = deck == null || deck.isEmpty() || !SimHooks.visible(g, deck.get(0)) ? null : deck.get(0);
            boolean usable = dt != null && !d.equals(lastMissing) && supports.stream().noneMatch(s -> s.card().id.equals(dt));
            lastMissing = d;
            if (!usable) { // a generic support; the analysis cannot see it, so the chain ends here (the estimate takes over)
                generic++;
                chance *= rc.pGeneric;
                chain.add(GENERIC + d);
                cost += cur.turns(1) + cur.aquas(params.research.assumedCost) + (dt != null ? cur.turns(1) : 0);
                break;
            }
            supports.add(new Owned(CardInst.patent(dt, "w", 821000 + k), 1001 + k, d));
            chain.add(dt);
            chance *= rc.pTop;
            if (!isTop) cost += cur.turns(1) + cur.aquas(params.research.assumedCost); // a top thruster brings its supports as bonus (I2g)
        }
        // The ship: the engine on a copy when the chain is real, else an estimate from the card.
        double q;
        int mass = 0;
        List<Owned> kit = new ArrayList<>(List.of(thruster));
        for (Owned s : supports) if (chain.contains(s.card().id) || s.handIdx() < 1000) kit.add(s);
        List<CardInst> cargo = cargo(g, me);
        if (generic == 0) {
            RocketKit.EngineInfo e = thrusterEngine(g, me, kit, cargo);
            q = e == null ? quality(null, net) : quality(e, net);
        } else {
            for (Owned o : kit) { Integer ms = Cards.stats(o.card()).mass; mass += ms == null ? 0 : ms; }
            q = estimated(db.def(thrusterId).front(), 1 + mass + generic * params.goodRocket.assumedSupportMass + massOf(cargo), net);
        }
        if (pushable(thruster.card()) && StateOps.hasPowersat(g, p)) q = Math.max(0, q - params.goodRocket.pushBonus);
        // The boost of what is not on the map yet (Hand, imagined, generic).
        int quote = generic * params.goodRocket.assumedSupportMass;
        boolean toBoost = generic > 0;
        for (Owned o : kit) if (o.handIdx() >= 0) { Integer ms = Cards.stats(o.card()).mass; quote += ms == null ? 0 : ms; toBoost = true; }
        if (toBoost) cost += cur.turns(1) + cur.aquas(quote) + params.goodRocket.handStep; // the boost's cost; the money in hand is the Aquas leaf's (one owner per cost)
        String name = db.def(thrusterId).front().name;
        List<String> names = new ArrayList<>();
        for (String c : chain) names.add(c.startsWith(GENERIC) ? "a " + c.substring(GENERIC.length()) : db.def(c).front().name);
        return new Target(thrusterId, owned, false, chain, q, cost, q + cost, name + (names.isEmpty() ? "" : " + " + names) + (isTop ? " (deck top)" : ""), chance);
    }

    /** The committed target (real game only; the planner's simulations read it). */
    private String committed;

    /** Stuck: drop the commitment so the best candidate is taken afresh. */
    @Override public boolean retarget(GameState g, int me, GoalContext ctx) {
        boolean had = committed != null;
        committed = null;
        return had;
    }

    /** Keep {@code current} unless {@code best} is better by more than {@code margin}. */
    static Target keep(Target current, Target best, double margin, double now) {
        if (current == null) return best;
        if (best == null) return current;
        return best.gain(now) > current.gain(now) + margin ? best : current;
    }

    /** The target the goal pursues: the committed one while it stays within {@code goodRocket.switchMargin} of the best. */
    public Target target(GameState g, int me) {
        List<Target> all = targets(g, me);
        if (all.isEmpty()) return null;
        Target best = all.get(0);
        Target cur0 = null;
        for (Target t : all) if (t.thrusterId().equals(committed) && !t.et()) { cur0 = t; break; }
        Target pick = keep(cur0, best, params.goodRocket.switchMargin, nowView(g, me)); // by the expected gain (change 206)
        if (g.sim == null) committed = pick.thrusterId(); // the commitment moves only on the real game
        return pick;
    }

    /**
     * Budget Cuts ({@code hand.cutsKeepPlanned}): the card is in the ship this goal pursues - its thruster, support chain or the catalog plan's
     * cards - read as {@link #target} picks it, without moving the commitment.
     */
    public boolean planned(GameState g, int me, String cardId) {
        if (Contracts.isContract(cardId) || !active(g, me)) return false;
        List<Target> all = targets(g, me);
        if (all.isEmpty()) return false;
        Target cur0 = null;
        for (Target t : all) if (t.thrusterId().equals(committed) && !t.et()) { cur0 = t; break; }
        Target pick = keep(cur0, all.get(0), params.goodRocket.switchMargin, nowView(g, me));
        return cardId.equals(pick.thrusterId()) || pick.chain().contains(cardId) || (pick.plan() != null && pick.plan().uses(cardId));
    }

    /** The ids of the kit's cards (for the other goals). */
    public Set<String> kitIds(GameState g, int me) {
        Kit k = bestKit(g, me, List.of());
        Set<String> out = new java.util.HashSet<>();
        if (k != null) for (Owned o : k.cards()) out.add(o.card().id);
        return out;
    }
}
