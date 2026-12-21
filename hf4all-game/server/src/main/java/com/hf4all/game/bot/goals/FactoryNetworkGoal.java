package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.Routes;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.bot.goals.leaf.AquasLeaf;
import com.hf4all.game.bot.goals.leaf.BoostLeaf;
import com.hf4all.game.bot.goals.leaf.ClaimLeaf;
import com.hf4all.game.bot.goals.leaf.EtProduceLeaf;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.bot.goals.leaf.IndustrializeLeaf;
import com.hf4all.game.bot.goals.leaf.RefuelLeaf;
import com.hf4all.game.bot.goals.leaf.RescueLeaf;
import com.hf4all.game.bot.goals.leaf.TransferLeaf;
import com.hf4all.game.bot.goals.leaf.WriteOffLeaf;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.Actions;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.Politics;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import com.hf4all.game.util.Json;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The factory network (BOT-KONCEPCJA-3, section 3, layer 1, section 4; v2's first factory, WNIOSKI 3, 7, 13): a Factory of ours,
 * on the Site the site map wants most ({@link #siteMap}: the body, the reach, the hydration our robonauts handle, the cards of the
 * type we hold, the Powersat, the competition, the safety; the wanted type - the Black-Side of our best thruster - is a weight
 * there). The Factory's VP are not part of the decision.
 * <p>
 * <b>The distance</b> (BOT-KONCEPCJA-3, section 2) is coarse: {@code vp(factoryNetwork.stageValue[stage])} summed over the
 * stages not yet done ({@link #stagesLeft}):
 * <pre>
 *   kit      a working factory kit is owned (the factory-kit goal is satisfied) or is on the map
 *   money    the kit's boost quote is in hand above the reserve, or the kit is boosted
 *   atSite   the kit stands on the chosen Site (with the Crew or without it)
 *   claimed  the Site is ours
 *   built    a Factory of ours stands
 * </pre>
 * A kit with no Site in reach, or a Crew stranded away without the kit, counts every stage (the kit is written off). The cards, the
 * boost, the route, the tanks and the Size Rolls are priced by the capability goals and leaves this goal boosts.
 * <p>
 * <b>The Crew is an engine like any other</b> (E5, I6, I7: a Rocket Stack needs an activated thruster, a prospect an Operational ISRU
 * card, a Factory a robonaut and a refinery; none needs a Human): a weak one, its presence a small bonus. The kit's ship
 * ({@link #kitShips}) is the kit with the good rocket's kit on the map at the Bank, priced both ways: without the Crew, plus
 * {@code vp(crewBonus)} (the Glitch repair, the Colony, the second engine on a heavy Site), and with it (its mass in the routes, its
 * triangle one of the engines). A route may change engines leg by leg. One Rocket flies at a time: the kit waits while the Rocket is
 * away without it.
 * <p>
 * <b>The kit's cards lying in LEO while the Bank stands elsewhere</b> ({@link #leoCards}, {@link LeoCards}) load at no Bank. Both ways of
 * getting them are priced with the whole trip, Site by Site, and the cheaper one flies: the recall (G6: decommissioned to the Hand for
 * free, then one Operation and the Aquas of the boost, the Operation shared with the kit's other Hand cards) and the fetch (the Rocket
 * flies to LEO without them, takes them aboard and flies on: the Turns, water and FINAO of that leg, on one load of tanks).
 * <p>
 * <b>The price</b> ({@link Assessment#price}, the v2 distance) chooses the Site and the asks and is the log's reading: the shares
 * of the stages still ahead ({@link Currency}):
 * <ol>
 *   <li>the kit, an Operational robonaut + refinery pair with its supports (checked on a hypothetical stack of the kit alone):
 *       {@code turns(1) + aquas(assumedCost)} per missing deck, the visible deck tops assumed taken first, {@code turns(1)}
 *       more when a visible top does not fit (the deck is cycled);</li>
 *   <li>the boost of the kit's Hand cards: {@code turns(1)} (to the Home Bernal when there is one, where the Rocket is assembled);
 *       its quote is taken from the purse the trip's money is checked against (stage 3), so boosting only moves Aquas
 *       from one use to the other;</li>
 *   <li>the Site: the best of the {@code factoryNetwork.candidates} free Sites the kit can prospect (the engine's options on the kit standing
 *       there) and land on (Size below the net thrust of the engine that lands), or laser hubs with such a Site in reach:
 *       {@code turns(out) + aquas(tanks + FINAO x Hazards + Aquas short)} {@code + turns(competition.weight)}
 *       with a rival's stack at or next to it; the candidates are cut and ranked by the price of the route
 *       {@code + ProspectOdds price + vp(wantedTypeBonus x (1 - want / the best want))} (the chance of a Claim, the Site's Size and the
 *       type of our cards; {@code factoryNetwork.prospectStake});
 *       the way home (the Crew alone when it is aboard, else the ship) is priced, not required: the cheaper of its tanks and,
 *       where the kit refuels (wherever it can prospect, I6.2), one Operation of refuelling, no fuel kept for the liftoff; elsewhere
 *       {@code vp(noWayHome)} and the liftoff reserve, with less than an even chance of a Claim we can land on only with a way home;
 *       a Claim of ours the ship can land on comes before every other Site;
 *       before the kit is on the map the Site is priced for the kit as it will be (its
 *       Hand cards and the deck tops assumed taken), {@link #FLIGHT_TURNS} Turns, {@code factoryNetwork.maxFuelTanks} tanks (and the Aquas short
 *       of them and the boost) and {@link #EST_TRIES} Size Rolls when no kit
 *       is known yet;</li>
 *   <li>the prospect: {@code turns(1) + turns(expected Operations - 1)}, expected = 1 / the chance of a Claim;</li>
 *   <li>the industrialization: {@code turns(1)}, plus {@code factoryNetwork.cubePenalty} without a free cube.</li>
 * </ol>
 * Inactive without a free cube and in the last {@code factoryNetwork.minYearsLeft} years unless the next Factory's price fits in them (change 179, {@link #fits}). While the Home Bernal goal is active (WNIOSKI 1:
 * the Bernal first) the importance is {@code beforeHomeShare} of its value and the kit's boost waits ({@link #homeFirst}).
 * Every stage still ahead adds {@code cubePenaltyPerMissing x max(0, 3 - free cubes)} to the price. A Factory of any type counts (the wanted
 * type is a bonus in the Site's price, not a condition) and there is no limit but the free cubes: the goal opens again
 * for the next one, its distance and importance times {@code factoryNetwork.nextFactoryShare} per Factory (the drop fading over the last 4 cycles, {@link #nextShare}). The supports aboard our flying Bernal count as Hand cards
 * (anchoring decommissions them to the Hand): anchoring does not move the distance.
 * Importance: {@code factoryNetwork.priority} x {@link #nextShare} (no fade with the years left), x {@code beforeHomeShare} before the Home Bernal. Boosts (each a weighted edge, strengths in {@code dag.edges}): the factory kit of the wanted type, a robonaut
 * for the hydration of the front Site and a ship that lands there, the kit's money, the kit's transport (with an Industrialist
 * of ours at the Bank along), the Claim and the Factory on the Site, the Glitch repair; an Engineer's transport to a Factory
 * with cards to produce ({@link #producePlan}); a Rocket left away without the Crew home again (or written off when it no longer flies).
 * The goal proposes nothing itself.
 */
public final class FactoryNetworkGoal implements Goal {

    public static final String ID = "factory-network";
    /** The ask parameter of a type the GW/TW path needs (change 160): {@code factory-network[type=X, gw=yes]}. */
    public static final String GW_ASK = "gw";
    /** Turns of the flight to a Site assumed before the kit is on the map. */
    public static final int FLIGHT_TURNS = 4;
    /** Size Rolls a prospect is assumed to take before the Site is known. */
    public static final double EST_TRIES = 2;

    /**
     * A Site for the Factory with its price, the routes (out with the kit; back with the Crew alone or the ship, null when the tanks
     * are not worth it), the tanks, the Operations until the first Claim (0: our Claim already), the prospect's term of the rank
     * ({@link ProspectOdds}), whether the Crew flies aboard and the uids of the cards the Rocket takes.
     */
    public record SiteChoice(String node, double score, RoutePlan out, RoutePlan back, int tanks, double tries, double prospect, boolean crewAboard, Set<Integer> cargo, LeoCards leo) {
        SiteChoice(String node, double score, RoutePlan out, RoutePlan back, int tanks, double tries, double prospect, boolean crewAboard, Set<Integer> cargo) {
            this(node, score, out, back, tanks, tries, prospect, crewAboard, cargo, null);
        }
    }

    /** A craft that can carry the kit: the ship, whether the Crew flies aboard, the uids of the cards it takes, how it comes by the kit's cards lying in LEO (null: none lie there). */
    public record KitShip(RocketKit.Ship ship, boolean crewAboard, Set<Integer> cargo, LeoCards leo) {
        public KitShip(RocketKit.Ship ship, boolean crewAboard, Set<Integer> cargo) { this(ship, crewAboard, cargo, null); }
    }

    /**
     * How the kit's cards lying in LEO ({@code uids}) come aboard: {@code recall} to the Hand and boosted for {@code aquas} ({@code op}: one
     * Operation of its own, none when the kit's other Hand cards are boosted with them), or fetched by the Rocket, {@code toLeo} its route
     * there (null: it stands there).
     */
    public record LeoCards(List<Integer> uids, boolean recall, int aquas, boolean op, RoutePlan toLeo) {
        static LeoCards recall(List<Integer> uids, int aquas, boolean op) { return new LeoCards(uids, true, aquas, op, null); }
        static LeoCards fetch(List<Integer> uids, RoutePlan toLeo) { return new LeoCards(uids, false, 0, false, toLeo); }
    }

    /** The start of the reading while no ship can fly the kit. */
    static final String WAITS = "the kit waits for a ship";
    /** The start of the reading while the kit aboard the Rocket has no Site from where it stands and flies home. */
    static final String COMES_HOME = "no Site from here: the kit flies home";
    /** The start of the reading while the kit aboard the Rocket, nothing in reach, stands on a Site that refuels it. */
    static final String REFUELS = "no Site on this fuel: the kit refuels";
    /** The start of the reading while the kit aboard the Rocket, nothing in reach, flies to the nearest Site that refuels it. */
    static final String STOP = "no Site on this fuel: land on ";

    /** Where the goal stands: the stage (1-5), the distance, a reading for the log, the kit and the Site; {@code refuelTurns}: the Turns of a stranded kit's way to fuel enough ({@link #refuelFirst}), and of a made kit's
     * trips, refuels and ET productions before it is aboard ({@link #madeKit}, change 108: seed 109 fix108 P0 Y55, the laser's ET production at Khufu
     * lowered the price, not the distance - the stages left stay the same - so the plan boosted the cards home instead). */
    public record Assessment(int stage, double price, String detail, FactoryKitGoal.Kit kit, SiteChoice site, int refuelTurns) {
        public Assessment(int stage, double price, String detail, FactoryKitGoal.Kit kit, SiteChoice site) { this(stage, price, detail, kit, site, 0); }
    }

    /** The coarse stages of the distance, in order ({@code factoryNetwork.stageValue}). */
    public static final List<String> STAGES = List.of("kit", "money", "atSite", "claimed", "built");
    /** The stage left after a laser's Claim from a hub: the landing on our Claim (a quarter of an atSite, {@link #distance}) before the Factory. */
    static final String LANDING = "landing";

    private final BotParams params;
    private final Currency cur;
    private GoalContext ctx;

    public FactoryNetworkGoal(BotParams params) {
        this.params = params;
        this.cur = new Currency(params);
    }

    @Override public String id() { return ID; }

    /** v2 adapter: layer 1 of the goal DAG (BOT-KONCEPCJA-3, section 8, fragment 1). */
    @Override public int layer() { return STRATEGIC; }

    @Override public void begin(GoalContext ctx) { this.ctx = ctx; }

    private Map<Object, Object> memo() { return ctx == null ? null : ctx.memo(); }

    private static int yearsLeft(GameState g) { return g.config.cycles * 12 - g.year; }

    /** The years a kit already flying needs at least to finish its Factory ({@link #finishing}): a short flight, the prospect, the industrialization. */
    static final int KIT_ABOARD_YEARS = 4;

    /**
     * The Rocket stands on a Claim of ours without a Factory: one Operation from the Factory, so the goal finishes it whatever the years left
     * (seed 29 P1 Y72-Y84, 2026-11-06: the kit landed on our Claim on Vesta with 12 years left, the goal went away at 11, the Rocket stood there
     * to the end of the game). Also a Rocket in a Space with a Claim of ours in reach (the laser's hub): a landing and an Operation away (change 72:
     * seed 43 P1 Y72-Y84, 2026-11-07, the laser claimed Vesta, Unitas and Eichsfeldia from Lagrange 369 with 12 years left; at 11 the goal went
     * away and the stuck-ship goal flew the kit to the busted Kollaa for water). Change 167: also the kit aboard the Rocket away from the Bank with
     * {@link #KIT_ABOARD_YEARS} or more left - it is on its way (seed 23 g09 replay P1 Y72-Y73: the kit left home for Himalia, 2 Turns out, with
     * 12 years left; at 11 the goal went away and the kit ended as a Colony trip's cargo).
     */
    static boolean finishing(GameState g, int me) {
        Stack r = g.players.get(me).stacks.rocket;
        if (yearsLeft(g) <= 0 || r == null) return false;
        if (yearsLeft(g) >= KIT_ABOARD_YEARS && !StateOps.atBank(g.players.get(me), r.node) && kitAboard(g, me)) return true;
        if (ownOpenClaim(g, me, r.node)) return true;
        for (String site : GameData.get().map.adjacentSites(r.node)) if (ownOpenClaim(g, me, site)) return true;
        return false;
    }

    @Override public boolean active(GameState g, int me) {
        if (!com.hf4all.game.engine.BernalStack.hasHome(g.players.get(me))) return false; // no factory network before the Home Bernal is anchored (the user's rule, 2026-11-04)
        if (Politics.cubesFree(g, me) <= 0) return false; // no cube free: freeing one (a delegate, a Factory) is not modelled yet
        return yearsLeft(g) >= params.factoryNetwork.minYearsLeft || finishing(g, me) || fits(g, me);
    }

    /**
     * Change 179 (economy-01): in the last {@code factoryNetwork.minYearsLeft} years the next Factory is still pursued while its Turns ahead
     * ({@link #turnsAhead}: the kit's boost, the flight, the prospect and the industrialization) fit in the Turns left (change 241: this year's
     * through the last year's, the planned Site's route counted), never
     * with fewer than {@code factoryNetwork.minYearsFit} left. 16 seats of the loop games g19-g26 (bot-loop 9149f21-8ac4803): at Y71 nearly every one
     * held a ready kit - its boost money in hand (15-50 Aquas) or a flight of 1-2 Turns to its Site - and the goal went away at Y72, the Aquas
     * piling up to the end (41 per seat at Y84).
     */
    boolean fits(GameState g, int me) {
        int left = yearsLeft(g);
        // Change 242: the kit aboard away from the Bank (on its Site or a laser hub: the prospect and the industrialization ahead) has no year
        // floor - its Turns ahead decide (g46 economy-02 replay: the kit reached Himalia at Y80, the network went away at Y81 and the last three
        // Turns were Fundraises).
        if (left < params.factoryNetwork.minYearsFit && !kitOut(g, me)) return false;
        // The assessment asks other goals that ask whether this goal is active (the good rocket keeps the factory kit's cards): inside it the
        // network counts as active, as it assumes (a StackOverflowError otherwise, replay g25 Y63).
        if (IN_FITS.get()) return true;
        Map<Object, Object> m = memo();
        Object mk = List.of("fits", RocketKit.stateKey(g, me), List.copyOf(g.players.get(me).hand), g.players.get(me).aquas, g.year, g.cyclePos);
        if (m != null && m.get(mk) instanceof Boolean b) return b;
        IN_FITS.set(true);
        SiteChoice[] planned = new SiteChoice[1];
        PLANNED.set(planned);
        boolean out;
        try {
            Assessment a = assess(g, me);
            double home = a.stage() <= 2 ? rocketHome(g, me) / cur.turns(1) : 0;
            out = turnsAhead(a, a.detail().startsWith(MADE) ? null : planned[0], home) <= left + 1; // change 241: this year's Turn through the last year's
        } finally {
            IN_FITS.set(false);
            PLANNED.remove();
        }
        if (m != null) m.put(mk, out);
        return out;
    }

    /**
     * The Turns still ahead of the next Factory ({@link #fits}): a research Turn per missing card (and one to cycle a top), the boost (stages 1-2),
     * the flight (the chosen Site's route, else {@link #FLIGHT_TURNS}), the refuel Turns, the prospect's tries and the industrialization. Not the
     * price read in Turns: the price carries the tanks, the Aquas, the hazards and the Site's score too (a boosted kit 2 Turns from its Site read
     * as 14 Turns).
     */
    static double turnsAhead(Assessment a) { return turnsAhead(a, null, 0); }

    /**
     * Change 241 (economy-02, B008): before the kit is on the map its stage-2 reading names no Site, so the flight counted {@link #FLIGHT_TURNS}
     * and the prospect {@link #EST_TRIES} whatever the Site the boost was priced for - 8 Turns for every kit, so in every seat of rounds 14-17 the
     * network went away at Y76 with a ready kit (g46 P0: an 8-Aquas kit and the Rocket home from Y77; g55 P1, g56 P0, g48 P1 likewise) and the
     * Aquas piled up to the end. {@code planned}: the Site the boost was priced for ({@link #assessNow}), its route and tries counted;
     * {@code homeTurns}: the Rocket's way home first ({@link #rocketHome} read in Turns).
     */
    static double turnsAhead(Assessment a, SiteChoice planned, double homeTurns) {
        double t = 0;
        if (a.stage() <= 1 && a.kit() != null) t += a.kit().missing().size() + (a.kit().cycle() ? 1 : 0);
        if (a.stage() <= 2) t += 1 + homeTurns;
        SiteChoice s = a.site() != null ? a.site() : a.stage() <= 2 ? planned : null;
        if (a.stage() <= 3) t += s != null && s.out() != null ? s.out().turns : FLIGHT_TURNS; // change 242: at its Site (stages 4-5) no flight is ahead
        t += a.refuelTurns();
        t += s != null ? s.tries() : EST_TRIES; // 0 on our Claim: no prospect
        return t + 1;
    }

    /** Re-entry guard of {@link #fits} (per thread: the tests run bots in parallel). */
    private static final ThreadLocal<Boolean> IN_FITS = ThreadLocal.withInitial(() -> false);
    /** The Site the stage-2 boost was priced for, caught for {@link #fits} (change 241); null outside it. */
    private static final ThreadLocal<SiteChoice[]> PLANNED = new ThreadLocal<>();

    /** WNIOSKI 1: the Home Bernal first - while it is pursued its money and Operations come before a factory kit (the research goes on at a low importance). */
    public static boolean homeFirst(GameState g, int me, GoalContext ctx) {
        if (ctx != null) for (Goal goal : ctx.goals()) if (goal instanceof HomeBernalGoal hb && hb.active(g, me) && hb.comesFirst(g)) return true;
        return false;
    }

    /** Re-entry guard of {@link #firstKitWaits} (the assessment asks the rocket goals, whose importance asks this). */
    private static final ThreadLocal<Boolean> IN_FIRST_KIT = ThreadLocal.withInitial(() -> false);

    /**
     * OT-02 (opening-tempo; opening-05's change 292, never merged): the first factory kit waits at home - the Home Bernal anchored, no Factory of
     * ours yet, the network at stage 2 or before (the kit short of a card, or complete and waiting for its boost money) or the boosted kit still
     * at the Bank. A rocket flies nothing
     * without a kit: the rocket goals then count {@code opening.firstKitShare} of their importance and the network asks for no better rocket
     * ({@link #rocketWaitsForKit}), so the kit's missing card and its boost win the Turn and the purse. m1-s60918 P1 Y19 (the Home anchored Y15,
     * the kit lacking a robonaut and a refinery): "research Ablative Plate toward the target ship" 0.326 = good-rocket[fuel=4] +0.408, good-rocket
     * +0.171, eta:next-factory -0.341, against "research a robonaut" 0.217; the robonaut was researched in Y26, the first Factory came in Y41.
     * Read on the decision's state: memoised per plan. False while {@code opening.firstKitShare} is 1 (off).
     */
    public static boolean firstKitWaits(GameState g, int me, GoalContext ctx) {
        if (ctx == null || ctx.params() == null || ctx.params().opening.firstKitShare >= 1 && !ctx.params().opening.sellForRoom) return false;
        if (!BernalStack.hasHome(g.players.get(me)) || factories(g, me) > 0 || IN_FIRST_KIT.get()) return false;
        Map<Object, Object> m = ctx.memo();
        Object mk = List.of("firstKitWaits", me, g.year, g.cyclePos, RocketKit.stateKey(g, me), List.copyOf(g.players.get(me).hand), g.players.get(me).aquas);
        if (m != null && m.get(mk) instanceof Boolean b) return b;
        boolean out = false;
        IN_FIRST_KIT.set(true);
        try {
            for (Goal goal : ctx.goals()) if (goal instanceof FactoryNetworkGoal n) {
                // stage 3 too while the boosted kit still stands at the Bank (its tanks' money): m2-s16148 P1 Y24-Y30, 7-12 tanks short for 7 Turns
                out = n.active(g, me) && (n.assess(g, me).stage() <= 2 || (n.assess(g, me).stage() == 3 && !kitOut(g, me)));
                break;
            }
        } finally {
            IN_FIRST_KIT.set(false);
        }
        if (m != null) m.put(mk, out);
        return out;
    }

    /**
     * OT-02: no better rocket asked while the first kit waits at home and a ship at the Bank flies it (the Crew's own engine does, as a rule) -
     * its tanks and Turns are in the next Factory's ETA. A kit no ship flies keeps the asks: the rocket is then the way to the Factory.
     */
    private boolean rocketWaitsForKit(GameState g, int me, Assessment a) {
        if (params.opening.firstKitShare >= 1 || a.stage() > 2 || !firstKitWaits(g, me, ctx)) return false;
        FactoryKitGoal.Kit kit = a.kit();
        return kit == null || kit.cards().isEmpty() || kitFlies(g, me, kit, ctx);
    }

    @Override public double importance(GameState g, int me) {
        BotParams.FactoryNetwork f = params.factoryNetwork;
        double up = 1;
        // SQ-02 (the user's order of 2026-11-13): the more of our cards a Factory of the plan's type upgrades (makes on their Black-Side), the
        // more the next Factory weighs - seed 11485 P1 (q1): four cards made at M (a pulsed generator 4 -> 1 mass, a 4/3 -> 4/2 nozzle...), yet the
        // ship goals won every Turn and the M Factory came in Y58.
        String pt = f.upgradePull > 0 ? planType(g, me) : null;
        if (pt != null && ownsFactory(g, me, pt) == null) up += Math.min(f.upgradePullCap, f.upgradePull * TypePlan.upgradeable(g, me, pt));
        return f.priority * nextShare(g, me) * (homeFirst(g, me, ctx) ? f.beforeHomeShare : 1) * up; // no fade with the years left (the user's rule of 2026-11-06)
    }

    /** The years over which the next Factory's drop ({@link #nextShare}) fades to none: the last 4 cycles, from the start of the 4th of 7. */
    static final int SHARE_FADE_YEARS = 4 * 12;

    /**
     * The worth of the next Factory against the first: {@code factoryNetwork.nextFactoryShare} per Factory of ours, its drop fading linearly over the
     * last {@link #SHARE_FADE_YEARS} years, by 1/48 a year, to none at the end of the game, where every Factory is worth 1 (the user's rule of 2026-11-06).
     * <pre>
     *   s = share^factories;   nextShare = s + (1 - s) x clamp(1 - yearsLeft / SHARE_FADE_YEARS, 0, 1)
     * </pre>
     */
    double nextShare(GameState g, int me) {
        double s = Math.pow(params.factoryNetwork.nextFactoryShare, factories(g, me));
        double gone = Math.max(0, Math.min(1, 1 - yearsLeft(g) / (double) SHARE_FADE_YEARS));
        return s + (1 - s) * gone;
    }

    /** Our Factories. */
    public static int factories(GameState g, int me) {
        int n = 0;
        for (String id : StateOps.siteIds(g)) {
            Site s = g.sites.get(id);
            if (s != null && s.factory && s.claim != null && s.claim == me) n++;
        }
        return n;
    }

    /**
     * A Factory built: the next one's whole distance opening is not a loss (the built stage scores the Factory). Else (change 115) the loss of a
     * broken made-kit chain, {@link #chainBreak}.
     */
    @Override public double manualScore(GameState before, GameState after, MacroAction a, int me) {
        if (factories(after, me) > factories(before, me)) return Math.min(10, Currency.capped(distance(after, me)));
        return -chainBreak(before, after, a, me);
    }

    /**
     * Change 115: the distance the network loses when an action it is not served by makes its kit made by ET production dearer - the planner
     * counts a goal's loss only for the goals an action serves (the scoring pattern of 2026-11-03), so with change 114 alone breaking the chain
     * still cost nothing. Resume of seed 109 from Y55 on fix114: the Rocket refuelled at Khufu and flew to Vesta for a cruise-engine upgrade
     * (rocket-pickup +0.004) with the laser still to make at Khufu; in Y60 the network boosted the kit instead. Only while the network's
     * assessment is the made kit, the Hand holds a card our Factory makes ({@link com.hf4all.game.bot.goals.leaf.HandHygieneLeaf#etMade}), the
     * action keeps our stacks on our Factories (else {@link com.hf4all.game.bot.GoalPlanner#leavesFactory} counts the loss) and the kit stays at its stage:
     * {@code priceShare x (capped price after - capped price before) x nextShare}, never below 0.
     */
    double chainBreak(GameState before, GameState after, MacroAction a, int me) {
        double share = params.factoryNetwork.priceShare;
        if (share <= 0 || a == null || a.servedIds().contains(ID) || !active(before, me)) return 0;
        if (com.hf4all.game.bot.GoalPlanner.leavesFactory(before, after, me)) return 0; // the planner counts that loss for every goal
        if (com.hf4all.game.bot.goals.leaf.HandHygieneLeaf.etMade(before, me).isEmpty()) return 0;
        Assessment b = assess(before, me);
        if (!b.detail().startsWith(MADE)) return 0;
        Assessment f = assess(after, me);
        if (f.stage() > b.stage()) return 0;
        double cap = cur.vp(params.factoryNetwork.value);
        double loss = share * (Math.min(Math.max(0, f.price()), cap) - Math.min(Math.max(0, b.price()), cap));
        return loss > 0 ? loss * nextShare(after, me) : 0;
    }

    /** The other strategic goals' wishes (BOT-KONCEPCJA-3, fragment 6): the Powersat factor, a Factory type; read from the boosts received. */
    private boolean powersatAsked;
    /** Change 113: the temporary Saturn goal asks ({@code saturn=yes}, {@link SaturnFactoriesGoal}). */
    private boolean saturnAsked;
    private String typeAsked;
    /** Change 160: the type the GW/TW path asks for ({@link #GW_ASK}); it wins over the rocket's own wish. */
    private String gwTypeAsked;

    /** The boosts of the other strategic goals: {@code powersat=yes} (the Powersat goal), {@code type=X} (GW rocket, promotions). */
    @Override public void receive(GameState g, int me, List<Boost> boosts) {
        powersatAsked = false;
        saturnAsked = false;
        typeAsked = null;
        gwTypeAsked = null;
        for (Boost b : boosts) {
            if ("yes".equals(b.params().get(GW_ASK)) && b.params().get("type") != null && gwTypeAsked == null) gwTypeAsked = b.params().get("type");
            if ("yes".equals(b.params().get("powersat"))) powersatAsked = true;
            if ("yes".equals(b.params().get("saturn"))) saturnAsked = true;
            if (b.params().get("type") != null && typeAsked == null) typeAsked = b.params().get("type");
        }
    }

    /** The spectral type wanted: the best thruster's Black-Side, else the most frequent Black-Side type of the cards the rocket goal values, else a type another goal asks for; null = any. */
    public String wantedType(GameState g, int me) {
        // Change 160: the GW's Factory comes first (seed 131 loop g01 P1: Amat-catalyzed Fission-fusion, S, in the Hand Y43-Y64 while the rocket's
        // own wish chose the V and C Sites; the S Factory came by chance in Y64, its GW flew Operational only in Y75 and was never promoted).
        if (gwTypeAsked != null) return gwTypeAsked;
        if (params.factoryNetwork.typePlan) { // change 313: the shared type plan (TypePlan) in place of the rocket's own wish
            String plan = planType(g, me);
            if (plan != null) return plan;
        }
        String own = ownWantedType(g, me);
        return own != null ? own : typeAsked;
    }

    /** Change 313: the type plan's type remembered from the last real Turn (the hysteresis of {@link TypePlan#choose}). */
    private String planKept;

    /** Change 313 (expansion-19): the type plan's Factory type for this position ({@link TypePlan}), the type remembered from the last real Turn kept unless another beats it by planMargin. */
    /** SQ-03: the type plan's score of {@code type} for this position (0 for a type with no open Site). */
    public double typeScore(GameState g, int me, String type) {
        return ctx == null || type == null ? 0 : TypePlan.scores(g, me, ctx, params).getOrDefault(type, 0.0);
    }

    public String planType(GameState g, int me) {
        if (ctx == null) return null;
        Map<String, Double> scores = TypePlan.scores(g, me, ctx, params);
        if (planKept != null && scores.containsKey(planKept) && typeFrozen(g, me)) return planKept; // OT-07
        return TypePlan.choose(scores, planKept, params.factoryNetwork.planMargin);
    }

    /**
     * OT-07 (opening-tempo, {@code opening.freezeType}): the plan's type stands from the first kit card of ours (a robonaut or a refinery in
     * the Hand or on the map, the Home Bernal anchored) to the first Factory, while a Site of it is open. m1 + m2, 24 seats: 2.3 changes of the
     * plan's type a seat between the anchoring and the first Factory, 16 of them with the kit on the map, where 8 moved the ETA back by a Turn
     * or more (m2-s16148 P1 Y24, M -> V: Mars: Arsia Mons caves 2 Turns out with 3 tanks left for Vesta, 4 Turns and 12 tanks, flown in Y31).
     */
    boolean typeFrozen(GameState g, int me) {
        if (!params.opening.freezeType || factories(g, me) > 0) return false;
        Player p = g.players.get(me);
        if (!BernalStack.hasHome(p)) return false;
        com.hf4all.game.data.CardDb db = GameData.get().cards;
        for (String id : p.hand) if (!Contracts.isContract(id) && isKitCard(db.deckOf(id))) return true;
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s != null) for (CardInst c : s.cards) if (c.crew == null && c.id != null && isKitCard(db.deckOf(c.id))) return true;
        }
        return false;
    }

    private static boolean isKitCard(String deck) { return "robonaut".equals(deck) || "refinery".equals(deck); }

    private String ownWantedType(GameState g, int me) {
        if (ctx == null) return null;
        for (Goal goal : ctx.goals()) {
            if (!(goal instanceof GoodRocketGoal rg)) continue;
            String t = rg.params().isEmpty() ? rg.blackUpgradeType(g, me) : null; // a Black-Side upgrade waiting for its Factory type first
            if (t == null) t = rg.wantedFactoryType(g, me);
            if (t != null) return t;
            // Change 296 (prg-03, PRG-03): a tie of the count goes to the type whose cards the goal values more, then to the first type by
            // name - not to the HashMap's order, which follows the cards' order (C and S share a bucket). Seed 47937 g82 P1 Y24-Y27: M, S and
            // C tied at 2 cards each; the Hand's order chose C or S, the kit's price moved 3.93 <-> 5.15, so the sale of a spare card read
            // as factory-network -0.142 and the seat with 2 Aquas and a full Hand did "nothing" two years.
            Map<String, Integer> count = new java.util.HashMap<>();
            Map<String, Double> worth = new java.util.HashMap<>();
            for (GoodRocketGoal.Owned o : GoodRocketGoal.owned(g, me)) {
                double v = rg.cardValue(g, me, o.card().id);
                if (v <= 0) continue;
                CardDb.CardDef def = GameData.get().cards.def(o.card().id);
                CardDb.CardSide black = def.b != null ? def.b : def.front();
                if (black.spec == null) continue;
                count.merge(black.spec, 1, Integer::sum);
                worth.merge(black.spec, v, Double::sum);
            }
            return count.keySet().stream().max(java.util.Comparator.<String>comparingInt(count::get).thenComparingDouble(worth::get)
                    .thenComparing(java.util.Comparator.<String>reverseOrder())).orElse(null);
        }
        return null;
    }

    /** A Factory of ours of type {@code type} (any when null), or null. */
    public static String ownsFactory(GameState g, int me, String type) {
        for (String id : StateOps.siteIds(g)) {
            Site s = g.sites.get(id);
            if (s == null || !s.factory || s.claim == null || s.claim != me) continue;
            GameMap.Node n = GameData.get().map.node(id);
            if (type == null || type.equals(n.spec)) return id;
        }
        return null;
    }

    /** The net thrust the kit's ship needs to land on the best Site (Size + 1), 0 when none is known; memoised per position. */
    public int requiredNet(GameState g, int me) {
        Map<Object, Object> m = memo();
        Object mk = List.of("requiredNet", RocketKit.stateKey(g, me));
        if (m != null && m.containsKey(mk)) return (Integer) m.get(mk);
        Assessment a = assess(g, me);
        int need = a.site() == null ? 0 : GameData.get().map.node(a.site().node()).size + 1;
        if (m != null) m.put(mk, need);
        return need;
    }

    /** The cubes this goal still plans to place: 1 while it is active, else 0. */
    public int plannedCubes(GameState g, int me) { return active(g, me) ? 1 : 0; }

    /** Does a Factory call on the Crew: the first one always, a further one once its kit is owned (for the Colonies: an idle Crew founds one meanwhile). */
    boolean pursuing(GameState g, int me) { return factories(g, me) == 0 || assess(g, me).stage() > 1; }

    /**
     * The coarse distance: {@code vp(stageValue)} summed over {@link #stagesLeft}, plus (change 114) {@code priceShare} x the
     * assessment's price, the cost to go to the Factory, capped at {@code vp(value)} (a missing cube prices the industrialize at
     * {@code cubePenalty}). Seed 109 fix111 P0 Y55: the kit made by ET production at Khufu and the West priced 2.91, its boost 4.4, yet both had
     * the same stages left, so each ET production was worth one Turn and boosting the laser home for room in the Hand broke the chain at no
     * loss (the chain's refuel Turns even made the break a gain). Every stage counts its price, so finishing one never reads as a loss. With priceShare 0 the refuel Turns
     * count as before (change 108).
     */
    @Override public double distance(GameState g, int me) {
        double d = 0;
        for (String stage : stagesLeft(g, me)) d += cur.vp(LANDING.equals(stage) ? params.factoryNetwork.stage("atSite") / 4 : params.factoryNetwork.stage(stage)); // a leg to our Claim: a quarter of the trip
        Assessment a = assess(g, me);
        double share = params.factoryNetwork.priceShare;
        if (share > 0) {
            // Change 167: the Rocket's way home before the next kit (rocketHome, in the price) is counted beside the cap, not under it: with the kit
            // waiting at the Bank the price passed the cap, so no refuel or leg home moved the distance (seed 23 g09 P0 Y54-Y57 on Vesta, price 7-8).
            double home = Math.min(Math.max(0, a.price()), rocketHome(g, me));
            d += share * (Math.min(Math.max(0, a.price()) - home, cur.vp(params.factoryNetwork.value)) + home);
        }
        else d += cur.turns(a.refuelTurns()); // each refuel on the way to a flight counts: one alone changes no stage; so does each Turn of a made kit (change 108)
        return d * nextShare(g, me);
    }

    /** The stages not yet done ({@link #STAGES}), read from the position's assessment. */
    public List<String> stagesLeft(GameState g, int me) {
        Assessment a = assess(g, me);
        if (a.detail().contains("(stranded") || a.detail().startsWith("no Site for the kit")) return STAGES;
        return switch (a.stage()) {
            case 5 -> List.of("built");
            case 4 -> List.of("claimed", "built");
            case 3 -> a.site() != null && a.site().tries() == 0 ? List.of(LANDING, "built") : List.of("atSite", "claimed", "built"); // our Claim already: the landing (a quarter of an atSite) and the Factory
            case 2 -> {
                Player p = g.players.get(me);
                boolean paid = p.aquas - params.economy.reserveAquas >= FactoryKitGoal.quote(g, me, a.kit(), 0, ctx);
                yield paid ? List.of("atSite", "claimed", "built") : List.of("money", "atSite", "claimed", "built");
            }
            default -> STAGES;
        };
    }

    @Override public String status(GameState g, int me) {
        Assessment a = assess(g, me);
        return "stage " + a.stage() + ": " + a.detail() + String.format(java.util.Locale.ROOT, " (price %.2f; distance %.2f, left %s)", a.price(), distance(g, me), stagesLeft(g, me))
                + (params.projects.enabled ? "; next Factory " + eta(g, me).line() : "");
    }

    /** FW-01 (framework A): the next Factory as a project with an ETA in Turns ({@link NextFactory}). */
    public NextFactory.Eta eta(GameState g, int me) { return NextFactory.eta(this, g, me, params, cur, ctx); }

    /**
     * The goal knows its next step and only the purse is short of it (the kit's boost at stage 2; the trip's tanks and FINAO at stage 3),
     * or the boosted kit waits at the Bank for the Rocket: waiting, not stuck - no re-target, no write-off bonus ({@code GoalBot.stuckCheck}).
     */
    @Override public boolean waiting(GameState g, int me) {
        if (!active(g, me)) return false;
        Assessment a = assess(g, me);
        Player p = g.players.get(me);
        int purse = p.aquas - params.economy.reserveAquas;
        if (a.stage() == 2) return a.kit() != null && purse < FactoryKitGoal.quote(g, me, a.kit(), 0, ctx);
        if (a.stage() == 3) {
            if (a.detail().startsWith(WAITS)) return true;
            if (a.site() != null && a.site().out() != null) return purse < a.site().tanks() + a.site().out().hazards * Actions.finaoCost(g, p);
        }
        return false;
    }

    /** The factory kit from the owned cards ({@link FactoryKitGoal#kit}). */
    public FactoryKitGoal.Kit kit(GameState g, int me) { return FactoryKitGoal.kit(g, me, ctx); }

    /* ---------------------------------------------------------------- the stages */


    private double cubeExtra(GameState g, int me, int stagesAhead) {
        return params.factoryNetwork.cubePenaltyPerMissing * Math.max(0, 3 - Politics.cubesFree(g, me)) * stagesAhead;
    }

    /**
     * The industrialization's Operation, none with an Industrialist of ours on {@code node} whose free action is unused (2C1c, change 187: the
     * Industrialist that rode with the kit industrializes the landing Turn, the Operation stays for the prospect).
     */
    private double industrializeShare(GameState g, int me, String node) {
        boolean free = node != null && ColonistUse.freeIndustrialist(g, me, node);
        return (free ? 0 : cur.turns(1)) + (Politics.cubesFree(g, me) <= 0 ? params.factoryNetwork.cubePenalty : 0);
    }

    /** The prospect and the industrialization ahead of the kit on its Site, each one's Operation free with a Colonist of its profession that rides with it (change 187). */
    private double siteShare(GameState g, int me, double tries) { return (rides(g, me, "prospector") ? 0 : cur.turns(1)) + cur.turns(tries - 1) + industrializeRides(g, me); }

    /** {@link #siteShare(GameState, int, double)} for the trip of choice {@code s}: the Colonist at the Bank rides only when its cargo has it (change 190). */
    private double siteShare(GameState g, int me, double tries, SiteChoice s) {
        boolean pro = ridesIn(g, me, "prospector", s), ind = ridesIn(g, me, "industrialist", s);
        return (pro ? 0 : cur.turns(1)) + cur.turns(tries - 1) + (ind ? 0 : cur.turns(1)) + (Politics.cubesFree(g, me) <= 0 ? params.factoryNetwork.cubePenalty : 0);
    }

    /** {@link #rides}, the Bank's Colonist only when choice {@code s} carries it. */
    private boolean ridesIn(GameState g, int me, String profession, SiteChoice s) {
        if (!rides(g, me, profession)) return false;
        Stack r = g.players.get(me).stacks.rocket;
        if (r != null) for (CardInst c : r.cards) if (com.hf4all.game.engine.Colonists.isColonist(c) && profession.equals(Cards.stats(c).profession)) return true;
        CardInst b = riderAtBank(g, me);
        return s == null || s.cargo() == null || b == null || s.cargo().contains(b.uid);
    }

    /** The industrialization ahead of the kit: free with an Industrialist that rides with it ({@link #rides}, change 187). */
    private double industrializeRides(GameState g, int me) {
        return (rides(g, me, "industrialist") ? 0 : cur.turns(1)) + (Politics.cubesFree(g, me) <= 0 ? params.factoryNetwork.cubePenalty : 0);
    }

    /**
     * A Colonist of ours with this profession rides with the kit (change 187): aboard the Rocket, or the kit's rider at the Bank
     * ({@link #riderAtBank}) while the Rocket stands there or is not on the map.
     */
    boolean rides(GameState g, int me, String profession) {
        if (!StateOps.hasModule(g, "m2")) return false;
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        if (r != null) for (CardInst c : r.cards) if (com.hf4all.game.engine.Colonists.isColonist(c) && profession.equals(Cards.stats(c).profession)) return true;
        if (!params.factoryNetwork.colonistRides || (r != null && !StateOps.atBank(p, r.node))) return false;
        CardInst b = riderAtBank(g, me);
        return b != null && profession.equals(Cards.stats(b).profession);
    }

    /** The prospect's tries, one Operation each; the first try is free with a Prospector of ours on {@code node} whose free action is unused (2C1b, change 187). */
    private double prospectShare(GameState g, int me, String node, double tries) {
        return (node != null && ColonistUse.freeProspector(g, me, node) ? 0 : cur.turns(1)) + cur.turns(tries - 1);
    }

    /**
     * The position read stage by stage. While the Crew rides in our flying Bernal, the position is read as the Home Bernal goal
     * will leave it ({@link #anchoredView}): anchoring (or the flight home) does not move this distance (7 P2 Y8-Y10).
     */
    public Assessment assess(GameState g, int me) {
        Assessment a = assessNow(anchoredView(g, me), me);
        Assessment w = glitchedKitWriteOff(g, me, a);
        if (w != null) return w;
        if (a.stage() >= 4 || a.detail().startsWith(MADE)) return a; // the kit at its Site: the prospect and the industrialization are the way on; the kit made where the Rocket stands is aboard, not stranded
        GameState free = deadView(g, me);
        if (free != null) { // change 237: the dead Rocket holds the slot: no better than its write-off and the kit's real trip after it
            String park = StuckShipGoal.gwParkSlot(g, me, ctx);
            double after = assessNow(free, me).price() + deadCost(g, me);
            if (after > a.price()) a = new Assessment(a.stage(), after, a.detail() + " (the dead Rocket: priced as after its " + (park != null ? "park as " + park : "write-off") + ")", a.kit(), a.site());
        }
        GameState home = strandedView(g, me);
        if (home == null) return a;
        // The Crew stranded with the kit: no better than the Crew at the Bank with the kit written off (its write-off is no loss here).
        Assessment b = assessNow(home, me);
        return b.price() > a.price() ? new Assessment(a.stage(), b.price(), a.detail() + " (stranded: priced as from the Bank)", a.kit(), a.site()) : a;
    }

    /**
     * When the Crew's Rocket stands away from the Bank without the kit and with no way home: a copy where the Crew stands in LEO and
     * the Rocket's other cards are in the Hand (the Crew's write-off), else null. With the kit aboard the way home is no condition: the
     * kit flies on to its Site ({@link #priceSites}). A way home after the refuels where it stands, or for the Crew alone with its cargo
     * dropped to the Hand, is a way ({@link #rocketHome} prices it, change 167): read as stranded, each refuel gained the network nothing and
     * only the last one did, so the refuels lost to research and sales on every Turn but that one (seed 23 P0 Y53-Y58 on our Factory at
     * Vesta: 3 refuels in 6 years). Memoised per plan.
     */
    GameState strandedView(GameState g, int me) {
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        Player p = g.players.get(me);
        if (loc == null || !"rocket".equals(loc.key()) || StateOps.atBank(p, loc.node()) || kitAboard(g, me)) return null;
        Map<Object, Object> m = memo();
        Object mk = List.of("strandedView", RocketKit.stateKey(g, me), List.copyOf(p.hand));
        if (m != null && m.containsKey(mk)) { Object v = m.get(mk); return v instanceof GameState s ? s : null; }
        RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
        GameState out = null;
        if (ship == null || RocketKit.returnHome(g, me, ctx, ship) == null && !homeAfterRefuels(g, me, ship)) {
            out = com.hf4all.game.bot.Sim.asCurrent(g, me);
            Player cp = out.players.get(me);
            Stack r = cp.stacks.rocket;
            for (int i = r.cards.size() - 1; i >= 0; i--) {
                CardInst c = r.cards.get(i);
                if (c.crew != null) { cp.stacks.leo.cards.add(c); r.cards.remove(i); }
                else if (!Contracts.isContractCard(c)) { cp.hand.add(c.id); r.cards.remove(i); }
            }
            cp.stacks.rocket = null;
            out.current = g.current;
        }
        if (m != null) m.put(mk, out == null ? "none" : out);
        return out;
    }

    /**
     * Change 237: the Rocket without the Crew away from the Bank, stuck ({@link StuckShipGoal#stuck}) with no engine left or no fuel that lifts it
     * home ({@link StuckShipGoal#marooned}), the kit not aboard: a copy where its cards are in the Hand and the Rocket slot is free (its write-off),
     * else null. While it holds the slot the kit "waits for a ship" priced on the estimate of a trip ({@link #FLIGHT_TURNS}) plus the write-off
     * ({@link #rocketHome}), and the write-off then read the kit's real trip, dearer than the estimate, so it scored as a loss. Seed 28137 g62 P0
     * Y28-Y40: the industrialization took the reactor and generator of the Rocket's Pulsed Inductive on our Factory at Eichsfeldia, the kit
     * waited at the Home Bernal 13 years (waits 6.11, after the write-off or the park 7.23) until the Rocket was parked in Y40. Change 238: the GW
     * Rocket on our Factory ({@link StuckShipGoal#gwParkSlot}) is parked there as an Outpost instead, its cards kept. Memoised per plan.
     */
    GameState deadView(GameState g, int me) {
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        if (r == null || ctx == null || r.cards.isEmpty() || StateOps.atBank(p, r.node) || kitAboard(g, me)) return null;
        if (r.cards.stream().anyMatch(c -> c.crew != null)) return null; // the Crew aboard: strandedView
        Map<Object, Object> m = memo();
        Object mk = List.of("deadView", RocketKit.stateKey(g, me), List.copyOf(p.hand), g.cyclePos);
        if (m != null && m.containsKey(mk)) { Object v = m.get(mk); return v instanceof GameState s ? s : null; }
        GameState out = null;
        // Change 285: the Rocket on its own, a parked Outpost or not (stuck's shield reads the Rocket beside a parked Outpost as its relief
        // ship): seed 83235 g78fix3 P0 Y59-Y71, the kit industrialized on #350 left the Rocket engineless there while the Crew waited in out1
        // at #354; the next kit "waited in the Hand" for 12 years.
        if ((RocketKit.shipOf(g, me, "rocket", ctx) == null || StuckShipGoal.marooned(g, me, ctx, r)) && StuckShipGoal.stuck(g, me, ctx, "rocket", params, false)) {
            out = com.hf4all.game.bot.Sim.asCurrent(g, me);
            Player cp = out.players.get(me);
            String park = StuckShipGoal.gwParkSlot(g, me, ctx);
            if (park != null) { // change 238: the GW Rocket stays on its Factory as an Outpost, the kit's cards to the Hand first
                for (int i = cp.stacks.rocket.cards.size() - 1; i >= 0; i--)
                    if (StuckShipGoal.gwParkDrop(cp.stacks.rocket.cards.get(i))) Actions.voluntaryDecommission(out, "rocket", i);
                Actions.swapRocket(out, park);
            } else {
                for (CardInst c : cp.stacks.rocket.cards) if (!Contracts.isContractCard(c)) cp.hand.add(c.id);
                cp.stacks.rocket = null;
            }
            out.current = g.current;
        }
        if (m != null) m.put(mk, out == null ? "none" : out);
        return out;
    }

    /** Change 335: the kit's stake in a route's stranding, in Turns: the Factory it flies to ({@code factoryNetwork.value}). */
    double kitStake() { return cur.vp(params.factoryNetwork.value) / Math.max(1e-9, cur.turns(1)); }

    /**
     * Change 335 (expansion-23, EXP-15): the crewless kit Rocket away from the Bank with a Glitch (no Human there to repair it, G7) whose flight
     * to its Site costs more than its write-off and the kit made again from the Hand: "no Site for the kit", so the kit goes to the Hand (the
     * write-off ask) and a fresh ship flies it. Read as the distances of the two positions; null when the flight is worth it. Seed 98276 (loop
     * g104 replay x1, 1fde880 + 334) P0 Y49-Y76: the kit at Hohmann #316 with 6 fuel steps, the Nuclear Drill's last engine rad 1/6; every route
     * on (Ceres, Minerva, Hygiea) passed 2-3 flybys, P(strand) 0.56-0.70 priced on the ship's mass, so the network kept Ceres while the planner
     * priced each flyby on the kit's whole stake and never flew it - the kit shuttled to the flare shelter and back for 27 years.
     */
    private Assessment glitchedKitWriteOff(GameState g, int me, Assessment a) {
        if (a.stage() != 3 || a.site() == null || ctx == null) return null;
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        if (r == null || !r.glitch || StateOps.atBank(p, r.node) || !kitAboard(g, me) || r.cards.stream().anyMatch(c -> c.crew != null)) return null;
        Map<Object, Object> m = memo();
        Object mk = List.of("glitchedKitWriteOff", RocketKit.stateKey(g, me), List.copyOf(p.hand), g.cyclePos);
        if (m != null && m.containsKey(mk)) { Object v = m.get(mk); return v instanceof Assessment x ? x : null; }
        GameState v = com.hf4all.game.bot.Sim.asCurrent(g, me);
        Player cp = v.players.get(me);
        for (CardInst c : cp.stacks.rocket.cards) if (!Contracts.isContractCard(c)) cp.hand.add(c.id);
        cp.stacks.rocket = null;
        v.current = g.current;
        double cost = WriteOff.cost(g, me, "rocket", cur, params);
        double after = distance(v, me) / Math.max(1e-9, nextShare(v, me)) + cost;
        double keep = 0;
        for (String st : List.of("atSite", "claimed", "built")) keep += cur.vp(params.factoryNetwork.stage(st));
        keep += params.factoryNetwork.priceShare * Math.min(Math.max(0, a.price()), cur.vp(params.factoryNetwork.value));
        Assessment out = null;
        if (after < keep - 1e-9) {
            double all = 0;
            for (String st : STAGES) all += cur.vp(params.factoryNetwork.stage(st));
            out = new Assessment(3, Math.max(0, (after - all) / Math.max(1e-9, params.factoryNetwork.priceShare)), String.format(java.util.Locale.ROOT,
                    "no Site for the kit worth its flyby stranding (the glitched kit ship: %.2f flown, %.2f written off and made again)", keep, after), a.kit(), null);
        }
        if (m != null) m.put(mk, out == null ? "none" : out);
        return out;
    }

    /** What freeing the slot of the dead Rocket ({@link #deadView}) costs: its write-off, or a Turn for the GW Rocket's park (change 238). */
    private double deadCost(GameState g, int me) {
        return StuckShipGoal.gwParkSlot(g, me, ctx) != null ? cur.turns(1) : WriteOff.cost(g, me, "rocket", cur, params);
    }

    /** The Crew's Rocket gets home after the refuels where it stands, or the Crew alone does with the cargo dropped ({@link #strandedView}). */
    private boolean homeAfterRefuels(GameState g, int me, RocketKit.Ship ship) {
        GameState c = g.current == me ? g : com.hf4all.game.bot.Sim.asCurrent(g, me);
        return RocketKit.afterRefuels(c, me, ctx, ship, List.of(StateOps.bankNode(c.players.get(me)))) != null || CrewHomeGoal.dropped(c, me, ctx, params) != null;
    }

    /**
     * {@code g} when the Crew is not aboard an unanchored Bernal Stack of ours; else a copy where that Bernal anchored (its
     * supports decommissioned to the Hand, the Crew at the new Bank), or - when it cannot anchor where it stands - where the
     * Crew stands in LEO. Memoised per plan.
     */
    GameState anchoredView(GameState g, int me) {
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        Player p = g.players.get(me);
        if (loc == null || !BernalStack.isKey(loc.key())) return g;
        Stack b = p.stacks.get(loc.key());
        if (b == null || BernalStack.isAnchored(b)) return g;
        Map<Object, Object> m = memo();
        Object mk = List.of("anchoredView", RocketKit.stateKey(g, me), List.copyOf(p.hand));
        if (m != null && m.containsKey(mk)) return (GameState) m.get(mk);
        GameState c = com.hf4all.game.bot.Sim.asCurrent(g, me);
        try {
            BernalStack.anchor(c, loc.key(), false);
            c.pending = null;
        } catch (RuntimeException e) {
            c = com.hf4all.game.bot.Sim.asCurrent(g, me);
            Player cp = c.players.get(me);
            StateOps.CrewLoc cl = StateOps.crewLocation(c, cp);
            CardInst crew = cp.stacks.get(cl.key()).cards.remove(cl.idx());
            if (cp.stacks.leo == null) cp.stacks.leo = Stack.at(GameData.get().map.leo);
            cp.stacks.leo.cards.add(crew);
            StateOps.syncFuelDry(cp, cl.key());
        }
        c.turn = com.hf4all.game.model.Turn.fresh();
        c.current = g.current;
        if (m != null) m.put(mk, c);
        return c;
    }

    /**
     * Change 246 (expansion-09, HUB-02 round 17): the Rocket away from the Bank without the kit - a copy with it at the Bank, its fuel what its
     * way home leaves ({@link RocketKit#returnHome}, else after the refuels where it stands), so the kit in the Hand is priced on the ship it
     * will fly on; null when there is no such way (the stranded and the marooned are priced as before). While the Rocket was away no kit
     * ship was priced ({@link #kitShips}: never while it is away), the kit's trip read as the flat estimate, and the real price at the Bank
     * (the tanks after the way home) came out higher: seed 71417 g57 P0 Y52-Y60, the Rocket and the Crew on our Factory on Elara with 13 fuel
     * steps, the kit boostable from Y54; "fly the Crew home" scored -0.09..-0.17 for the network every Turn (3.36 away, 3.9-4.4 at home) and
     * the Rocket stood there 8 years. Memoised per position; a search position stays one.
     */
    GameState homeView(GameState g, int me) {
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        if (r == null || ctx == null || g.current != me || StateOps.atBank(p, r.node) || kitAboard(g, me)) return null;
        Map<Object, Object> m = memo();
        Object mk = List.of("homeView", RocketKit.stateKey(g, me), g.cyclePos);
        if (m != null && m.containsKey(mk)) { Object v = m.get(mk); return v instanceof GameState s ? s : null; }
        GameState out = null;
        RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
        if (ship != null) {
            RoutePlan home = RocketKit.returnHome(g, me, ctx, ship);
            Integer left = home != null ? Integer.valueOf(home.fuelLeft) : null;
            if (left == null) {
                RocketKit.Refuelled rf = RocketKit.afterRefuels(g, me, ctx, ship, List.of(StateOps.bankNode(p)));
                if (rf != null) left = rf.route().fuelLeft;
            }
            if (left != null) {
                GameState c = com.hf4all.game.bot.Sim.copy(g);
                c.sim = g.sim; // only priced, never played
                Stack cr = c.players.get(me).stacks.rocket;
                cr.node = StateOps.bankNode(c.players.get(me));
                // The chit set in fuel steps (addFuel counts masses, and past Wet Mass 32 it throws out of the plan)
                int empty = cr.fuel.wet - com.hf4all.game.engine.FuelTrack.fuelSteps(cr.fuel);
                cr.fuel.wet = Math.min(com.hf4all.game.engine.FuelTrack.MAX_STEP, empty + Math.max(0, left));
                out = c;
            }
        }
        if (m != null) m.put(mk, out == null ? Boolean.FALSE : out);
        return out;
    }

    /**
     * The kit aboard the Rocket away from the Bank, null when it holds none: that kit is the one on its way, whatever better one the cards at home would
     * make. Seed 23 P0 Y32-Y72, 2026-11-05: a Rock Splitter kit in flight, a Neutral Beam boosted to the Home Bernal "for the kit"; the Sites were then
     * read with the laser and its ISRU 2 aboard, the Rocket flew to a laser hub it could not shoot from and stood there for 34 years, a landing the plan
     * took for free refused by the invariant, which reads the real stack.
     */
    private FactoryKitGoal.Kit flyingKit(GameState g, int me) {
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        if (r == null || StateOps.atBank(p, r.node)) return null;
        GameMap map = GameData.get().map;
        FactoryKitGoal.Kit k = FactoryKitGoal.kitIn(g, me, r, map.zoneOf(r.node));
        return k != null ? k : FactoryKitGoal.kitIn(g, me, r, map.zoneOf(StateOps.bankNode(p)));
    }

    /**
     * Change 125: the kit not on the map yet flies only with the Rocket at the Bank ({@link #kitShips}: never while it is away on another trip),
     * so while the Rocket stands away without the kit its way home counts in the kit's price: the route's price in Turns, after the refuels where
     * it stands when it needs them ({@link RocketKit#afterRefuels}, one Turn each); 0 at the Bank or with no Rocket; its write-off ({@link WriteOff#cost})
     * when no engine is left or no fuel lifts it home (change 133, {@link StuckShipGoal#marooned}); 0 with no way otherwise (the stranded view prices that). Seed 103 fix117 P0 Y45-Y50: the Rocket stood on our Factory at Vesta with an empty tank, the kit waited in the Hand
     * ("no ship for the kit at the Bank"), and the refuel (crew-home +0.05) lost to the Hand's boosts for 6 years: the network gained nothing by it.
     */
    double rocketHome(GameState g, int me) {
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        if (r == null || ctx == null || r.node.equals(StateOps.bankNode(p)) || kitAboard(g, me)) return 0;
        // Change 237: the dead Rocket's write-off whoever is current - the planner reads its distances after the Turn, the rival current, and
        // the kit's real trip in the price (assess) passes the cap, so only this part, beside the cap, moves the distance when it is written off.
        if (deadView(g, me) != null) return deadCost(g, me);
        if (g.current != me) return 0;
        if (params.idle.homeBest) { // IP-05 (GT-18): the FT cargo poured into the tank first (a free action)
            GameState poured = RocketKit.ftsPoured(g, me);
            if (poured != null) return rocketHome(poured, me);
        }
        Map<Object, Object> m = memo();
        Object mk = List.of("rocketHome", RocketKit.stateKey(g, me), g.cyclePos);
        if (m != null && m.get(mk) instanceof Double v) return v;
        double out = 0;
        RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
        if (ship != null) {
            RoutePrice price = RoutePrice.of(g, me, ctx, ship, params);
            RoutePlan home = RocketKit.returnHome(g, me, ctx, ship);
            if (home != null) {
                out = cur.turns(price.turns(home));
                if (params.idle.homeBest) { // IP-05 (GT-18): the refuels' way when it is the better one
                    RocketKit.Refuelled rf = RocketKit.afterRefuels(g, me, ctx, ship, List.of(StateOps.bankNode(p)));
                    if (rf != null) out = Math.min(out, cur.turns(rf.refuels() + price.turns(rf.route())));
                }
            } else {
                RocketKit.Refuelled rf = RocketKit.afterRefuels(g, me, ctx, ship, List.of(StateOps.bankNode(p)));
                if (rf != null) out = cur.turns(rf.refuels() + price.turns(rf.route()));
                else { // change 167: the Crew alone, its cargo to the Hand, then the refuels there and the way home (CrewHomeGoal.dropped)
                    CrewHomeGoal.Dropped d = CrewHomeGoal.dropped(g, me, ctx, params);
                    if (d != null) out = cur.turns(d.steps());
                }
            }
        }
        // Change 133: no fuel lifts it home (StuckShipGoal.marooned): its write-off frees the Rocket slot, and that is what the kit waits for. Seed 131
        // fix127 P0 Y55-Y69: the stuck Rocket's write-off scored -0.2 for the network, whose "waits for a ship" priced no way out, for 15 years.
        if (out == 0 && (ship == null || StuckShipGoal.marooned(g, me, ctx, r))) out = WriteOff.cost(g, me, "rocket", cur, params); // no engine left (change 79): the same
        if (m != null) m.put(mk, out);
        return out;
    }

    Assessment assessNow(GameState g, int me) {
        Player p = g.players.get(me);
        String type = wantedType(g, me);
        GameMap map = GameData.get().map;
        String typeText = type == null ? "any type" : "type " + type;
        // The kit aboard the Rocket on a Site - or, with a laser, on any Space with Sites in reach.
        Stack rocket = p.stacks.rocket;
        if (rocket != null && !StateOps.atBank(p, rocket.node) && !RANKED_ONLY.get()) {
            FactoryKitGoal.Kit aboard = FactoryKitGoal.kitIn(g, me, rocket, map.zoneOf(rocket.node));
            if (aboard != null) {
                Site site = g.sites.get(rocket.node);
                if (map.isSite(rocket.node) && site != null && site.claim != null && site.claim == me && !site.factory)
                    return strayStop(g, me, rocket.node, new Assessment(5, industrializeShare(g, me, rocket.node) + cubeExtra(g, me, 1), "industrialize " + map.name(rocket.node), aboard, null));
                ProspectOdds.Reading odds = hereNow(g, me, rocket, aboard);
                if (hubNow(g, me, rocket, aboard, odds)) // the laser: every Site in reach in one Operation
                    return new Assessment(4, prospectShare(g, me, rocket.node, odds.tries()) + (map.isSite(rocket.node) ? 0 : hubLanding(g, me, odds)) + industrializeRides(g, me) + cubeExtra(g, me, 2),
                            "prospect " + odds.targets().size() + " Sites from " + map.name(rocket.node) + " with the laser", aboard, null);
                if (map.isSite(rocket.node) && odds.targets().contains(rocket.node))
                    return strayStop(g, me, rocket.node, new Assessment(4, prospectShare(g, me, rocket.node, odds.tries()) + industrializeRides(g, me) + cubeExtra(g, me, 2), "prospect " + map.name(rocket.node), aboard, null));
            }
        }
        FactoryKitGoal.Kit kit = flyingKit(g, me);
        if (kit == null) kit = kit(g, me);
        double estFlight = cur.turns(FLIGHT_TURNS) + cur.aquas(params.factoryNetwork.maxFuelTanks);
        double tail = siteShare(g, me, EST_TRIES);
        if (kit.onMap()) {
            Assessment on = onMapNow(g, me, kit, type, typeText, estFlight, tail);
            // Change 100: the kit aboard bettered at a Factory of ours (a lower ISRU, or an ability of its own) when that is cheaper than flying it as it is.
            Assessment made = kitAboard(g, me) ? madeKit(g, me) : null;
            return made != null && made.price() < on.price() ? made : on;
        }
        // Before the kit is on the map: the Site priced with the kit as it will be (Hand and imagined deck tops) and the boost still
        // to pay counted in the trip's money (once: boosting then moves Aquas from one use to the other), else the estimate.
        int quote = FactoryKitGoal.quote(g, me, kit, kit.complete() ? 0 : FactoryKitGoal.CARD_COST * kit.missing().size(), ctx);
        double ahead = estFlight + tail + cur.fullAquas(Math.max(0, quote + params.factoryNetwork.maxFuelTanks + params.economy.reserveAquas - p.aquas));
        SiteChoice planned = null;
        if (!kit.cards().isEmpty()) {
            GameState home = homeView(g, me); // change 246: the Rocket away, the kit's trip priced from the Bank it comes home to
            planned = bestSite(home != null ? home : g, me, kit, type, quote);
            SiteChoice[] caught = PLANNED.get();
            if (caught != null && caught[0] == null) caught[0] = planned;
            if (planned != null) ahead = planned.score() + siteShare(g, me, planned.tries(), planned);
        }
        ahead += rocketHome(g, me);
        Assessment boosted;
        if (kit.complete()) {
            boosted = new Assessment(2, cur.turns(1) + ahead + cubeExtra(g, me, 4),
                    "boost the kit " + FactoryKitGoal.names(kit) + " for " + quote + " (" + typeText + ")", kit, planned != null && planned.leo() != null ? planned : null);
        } else {
            double research = 0;
            for (int i = 0; i < kit.missing().size(); i++) research += cur.turns(1) + cur.aquas(params.research.assumedCost);
            if (kit.cycle()) research += cur.turns(1);
            boosted = new Assessment(1, research + cur.turns(1) + ahead + cubeExtra(g, me, 5),
                    "missing " + kit.missing() + (kit.cycle() ? " (cycle a useless top)" : "") + ", " + typeText, kit, null);
        }
        Assessment made = madeKit(g, me);
        return made != null && made.price() < boosted.price() ? made : boosted;
    }

    /** OT-22: {@link #assessNow} read without its "kit aboard on a Site" stages (the Site rank's reading, {@link #strayStop}). */
    private static final ThreadLocal<Boolean> RANKED_ONLY = ThreadLocal.withInitial(() -> false);

    /**
     * OT-22 ({@code factoryNetwork.strayStopRanked}): {@code here}, the stage of the kit aboard on Site {@code node} (prospect it, or
     * industrialize our Claim), unless the Site is of a type we own while {@code fewTypesPenalty} applies and the Site rank's reading - the
     * flight under way, else the best Site - flies the kit on to a Site of a type we lack: then that reading. A stop on the way (a flare
     * shelter, a hub) is no target of its own.
     */
    private Assessment strayStop(GameState g, int me, String node, Assessment here) {
        BotParams.FactoryNetwork f = params.factoryNetwork;
        if (!f.strayStopRanked || f.fewTypesPenalty <= 0 || ownedTypes(g, me) >= f.fewTypes) return here;
        GameMap map = GameData.get().map;
        String spec = map.node(node) == null ? null : map.node(node).spec;
        if (spec == null || ownsFactory(g, me, spec) == null) return here;
        Assessment ranked;
        RANKED_ONLY.set(true);
        try {
            ranked = assessNow(g, me);
        } finally {
            RANKED_ONLY.set(false);
        }
        if (ranked == null || ranked.stage() != 3 || ranked.site() == null || node.equals(ranked.site().node())) return here;
        GameMap.Node to = map.node(ranked.site().node());
        if (to == null || to.spec == null || ownsFactory(g, me, to.spec) != null) return here; // another Site of a type of ours: this one as before
        return ranked;
    }

    /** The kit on the map: in LEO, at the Bank or aboard the Rocket (the stage-3 reading of {@link #assessNow}). */
    private Assessment onMapNow(GameState g, int me, FactoryKitGoal.Kit kit, String type, String typeText, double estFlight, double tail) {
        GameMap map = GameData.get().map;
        if (!kitFlies(g, me, kit, ctx) && fetchShips(g, me, kit).isEmpty()) // the Rocket is away (another trip) or nothing at the Bank flies: the kit waits there
            return new Assessment(3, cur.turns(2) + estFlight + tail + cubeExtra(g, me, 3) + rocketHome(g, me), WAITS + " (" + typeText + ")", kit, null);
        SiteChoice s = rememberedSite(g, me, kit); // the flight under way continues on the route it was chosen on
        if (s == null) s = bestSite(g, me, kit, type);
        if (s == null && !rocketFree(g, me) && !kitAboard(g, me)) // the kit's cards lie in LEO and the Rocket, away, has no trip through them: it comes home first
            return new Assessment(3, cur.turns(2) + estFlight + tail + cubeExtra(g, me, 3) + rocketHome(g, me), WAITS + " (" + typeText + ")", kit, null);
        Assessment forClaim = refuelForClaim(g, me, kit, s, typeText); // before the way home, and before a Site in reach: our Claim needs only the fuel
        if (forClaim != null) return forClaim;
        if (s == null && kitComesHome(g, me)) { // no Site from here, but the way home is there: the Bank's fuel opens the map again
            Assessment flat = new Assessment(3, cur.turns(2) + estFlight + tail + cubeExtra(g, me, 3), COMES_HOME + " (" + typeText + ")", kit, null);
            if (!params.idle.homePriced) return flat;
            // IP-06 (idle.homePriced): the way home priced as the flight there plus the network's reading at the Bank with the kit aboard, and
            // the refuel where it stands priced beside it - the cheaper is the reading. j1-s53921 replay on master 41303652 (r4, Y56-Y65): the
            // GW Rocket promoted at our iso Factory on Badenia with the kit aboard and 3 fuel; the flat COMES_HOME read cheaper than the Bank's
            // reading after the flight, "the factory kit home" scored -0.22 (eta:next-factory -0.135) and the Rocket stood there 10 years.
            HomeView hv = comesHomeView(g, me);
            Assessment best = flat;
            if (hv != null) {
                Assessment there = assessNow(hv.at(), me);
                best = new Assessment(3, cur.turns(hv.turns()) + there.price(), COMES_HOME + " (" + typeText + ", home in " + String.format(java.util.Locale.ROOT, "%.0f", hv.turns()) + ", then " + there.detail() + ")", kit, null);
            }
            Assessment refuel = refuelFirst(g, me, kit, type, estFlight + tail + cubeExtra(g, me, 3), typeText);
            return refuel != null && refuel.price() < best.price() ? refuel : best;
        }
        if (s == null) { // no way on and no way home on this fuel: a Site that refuels the kit opens the map again, a Busted one too (I6.5)
            Assessment refuel = refuelFirst(g, me, kit, type, estFlight + tail + cubeExtra(g, me, 3), typeText);
            if (refuel != null) return refuel;
        }
        if (s == null) { // no Site in reach: the kit is written off (decommissioned to the Hand) and boosted again
            double w = kitWriteOff(kit);
            return new Assessment(3, w + estFlight + tail + cubeExtra(g, me, 3), "no Site for the kit (" + typeText + "): write-off " + String.format(java.util.Locale.ROOT, "%.2f", w), kit, null);
        }
        if (s.leo() != null && s.leo().recall()) // the kit is as good as in the Hand: decommissioned for free, the boost ahead
            return new Assessment(2, s.score() + siteShare(g, me, s.tries(), s) + cubeExtra(g, me, 4),
                    "recall the kit's cards from LEO and boost them for " + s.leo().aquas() + " (" + typeText + ")", kit, s);
        List<String> targets = hubs.get(s.node());
        String what = targets != null ? "laser: " + targets.size() + " Sites in reach" : s.tries() == 0 ? "our Claim" : map.node(s.node()).spec + ", Size " + map.node(s.node()).size;
        boolean unload = s.cargo() != null && !leanExtras(g, me, kitCargo(s, kit)).isEmpty();
        return new Assessment(3, s.score() + siteShare(g, me, s.tries(), s) + cubeExtra(g, me, 3) + (unload ? cur.turns(UNLOAD_TURNS) : 0),
                "fly the kit to " + map.name(s.node()) + " (" + what + ", " + typeText + ", out " + s.out().turns + " Turns, " + s.tanks() + " tanks" + (unload ? ", the Rocket unloaded first" : "") + ")", kit, s);
}

    /** The detail of the kit made on its Black-Sides at our Factory where the Rocket stands ({@link #madeKit}). */
    static final String MADE = "make the kit at our Factory";

    /**
     * The kit made on its Black-Sides at our Factory (change 98, the user's push of 2026-11-08 for ET production): with the Rocket elsewhere the
     * Turn to set out and the safest route there, then the Turns of its ET productions ({@link FactoryKitGoal#etKits}, one Operation each, an Engineer there makes one more) plus the way on from
     * there, read on a copy with the cards made into the Rocket (the kit aboard: the flight to its Site). Seed 75 P0 Y40 (fix86): the D Factory
     * on Icarion just built, its D robonaut and D refinery back in the Hand, the Rocket on it - the network priced only the boost from home
     * ("stranded: priced as from the Bank"), so the first of the two ET productions gained it nothing and the kit was boosted again 4 years later.
     * Null when no Factory of ours makes such a kit. Memoised per plan.
     */
    private Assessment madeKit(GameState g, int me) { return madeKit(g, me, true); }

    /**
     * The first step of the made kit ({@link #madeKit}): the Hand cards made at our Factory on {@code node} into the Rocket, and the Rocket's
     * route there (null when it stands on it). Change 98: with the kit's robonaut made at one Factory and its refinery at another, the network
     * asks this first step itself (the kit goal sees only a kit one Factory makes); {@code own} also for a kit aboard bettered (change 100: the
     * kit goal, satisfied by the kit on the map, asks nothing). {@code from}: a support the made kit lacks taken aboard first at the Bank (change
     * 100) - {@code hand} boosted into the Rocket, else the key of our stack there it is transferred from ({@code uid}).
     */
    record MadeStep(String node, List<String> cards, RoutePlan route, boolean own, String from, Integer uid) {
        MadeStep(String node, List<String> cards, RoutePlan route, boolean own) { this(node, cards, route, own, null, null); }
    }

    /** The Rocket's way to our Factory on {@code node}: the Turn to set out and the safest route there (the route null when it stands on it); null when none. */
    private record Trip(double turns, RoutePlan route, int n) {} // n: the whole Turns (change 108: the made kit's distance counts them)

    private Trip trip(GameState g, int me, String node) {
        Stack r = g.players.get(me).stacks.rocket;
        if (node.equals(r.node)) return new Trip(0, null, 0);
        // Change 110: a Rocket that moved this Turn sets out again next Turn (the Turn to set out is in the price) - no "no trip", or a Rocket
        // leaving the Factory where the made kit's first card waits read the made kit gone and its distance lower (seed 109 fix110 P0 Y56).
        RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
        Routes rt = ship == null ? null : RocketKit.routesTo(ctx, ship, ship.node(), ship.fuelSteps(), g.cyclePos, node);
        RoutePlan route = rt == null ? null : RoutePrice.of(g, me, ctx, ship, params).best(rt, node);
        if (route != null) {
            double n = 1 + RoutePrice.of(g, me, ctx, ship, params).turns(route);
            return new Trip(cur.turns(n), route, (int) Math.ceil(n));
        }
        // Change 107: no way on the fuel aboard, the Rocket on a Site that refuels it - its refuels first (one Operation each), then the way there.
        // Seed 109 P0 Y55 (fix106): the laser made at Khufu with 0 fuel aboard, the refinery's Factory on Vesta read as no trip, the made kit never priced.
        if (ship == null || !GameData.get().map.isSite(r.node) || !Operations.refuelsOn(g, g.players.get(me), r, r.node)) return null; // no ship (no engine aboard): no trip
        RocketKit.Refuelled rf = refuels(g, me, ship, List.of(node));
        if (rf == null) return null;
        double n = rf.refuels() + 1 + RoutePrice.of(g, me, ctx, ship, params).turns(rf.route());
        return new Trip(cur.turns(n), rf.route(), (int) Math.ceil(n));
    }

    /**
     * A copy with the Rocket at {@code node} (the route's fuel burnt) and these Hand cards made into it on their Black-Sides; null when the cards
     * would push the Wet Mass past 32 (F3a: seed 107 fix103 Y60, the copy threw out of the planner and ended the game).
     */
    private static GameState madeAt(GameState g, int me, String node, RoutePlan route, List<Integer> handIdxs) {
        GameState c = Sim.asCurrent(g, me);
        Player cp = c.players.get(me);
        if (route != null) { // the fuel left at the end of the route (the refuels before it included: change 107)
            cp.stacks.rocket.node = node;
            if (cp.stacks.rocket.fuel != null) cp.stacks.rocket.fuel.wet = com.hf4all.game.engine.FuelTrack.massToStep(cp.stacks.rocket.fuel.dry) + route.fuelLeft;
        }
        List<Integer> idxs = new ArrayList<>(handIdxs);
        idxs.sort(Comparator.reverseOrder());
        for (int i : idxs) {
            String id = cp.hand.remove(i);
            cp.stacks.rocket.cards.add(CardInst.patent(id, "b", Operations.newUid(c)));
        }
        try {
            StateOps.syncRocketDry(cp);
        } catch (com.hf4all.game.engine.RuleError e) {
            return null;
        }
        return c;
    }

    /** The first step of {@link #madeKit} in this position, or null. */
    MadeStep madeStep(GameState g, int me) {
        if (madeKit(g, me) == null) return null;
        Map<Object, Object> m = memo();
        Object v = m == null ? null : m.get(List.of("madeStep", madeKey(g, me, true)));
        return v instanceof MadeStep s ? s : null;
    }

    /**
     * IP-02 ({@code idle.etaMade}): the made kit of {@link #madeKit} as the next Factory's ETA reads it - {@code trip} the whole Turns of the
     * Rocket's way to the Factory (the Turn to set out counted), {@code ops} the ET productions there (one Operation each; a support boosted
     * aboard at the Bank one), {@code at} the position with the cards made into the Rocket (the way on is read from there).
     */
    record MadeView(int trip, int ops, GameState at) {}

    /** IP-02: the chosen made kit's {@link MadeView} in this position, or null (no made kit, or no memo). */
    MadeView madeView(GameState g, int me) {
        if (madeKit(g, me) == null) return null;
        Map<Object, Object> m = memo();
        Object v = m == null ? null : m.get(List.of("madeView", madeKey(g, me, true)));
        return v instanceof MadeView s ? s : null;
    }

    private static Object madeKey(GameState g, int me, boolean chain) {
        return List.of("madeKit", RocketKit.stateKey(g, me), List.copyOf(g.players.get(me).hand), g.cyclePos, chain);
    }

    /** Change 99: {@code vp(factoryNetwork.etAbilityBonus)} per special ability only the Black-Side of a card made has ({@link FactoryKitGoal#blackOnlyAbilities}). */
    private double abilityBonus(List<String> made) {
        int n = 0;
        for (String id : made) n += FactoryKitGoal.blackOnlyAbilities(id);
        return cur.vp(params.factoryNetwork.etAbilityBonus * n);
    }

    /** A support the made kit may take aboard at the Bank: a Hand card ({@code from} null, its boost quote) or a card of our stack there. */
    private record Support(String id, int handIdx, int quote, String from, Integer uid) {}

    /** The supports of ours a made kit may take aboard where the Rocket stands at the Bank (change 100): not the Home Bernal's, at most {@link #MAX_SUPPORTS}. */
    private static List<Support> supports(GameState g, int me) {
        Player p = g.players.get(me);
        CardDb db = GameData.get().cards;
        Set<String> bernal = BernalKit.reserved(g, me);
        List<Support> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        boolean toHome = BernalStack.hasHome(p);
        for (int i = 0; i < p.hand.size() && out.size() < MAX_SUPPORTS; i++) {
            String id = p.hand.get(i);
            if (Contracts.isContract(id) || !FactoryKitGoal.SUPPORTS.contains(db.deckOf(id)) || bernal.contains(id) || !seen.add(id)) continue;
            int quote;
            try {
                quote = Operations.boostQuote(Sim.asCurrent(g, me), List.of(new Operations.BoostItem(i, null)), toHome, null);
            } catch (RuntimeException e) {
                continue;
            }
            if (quote > p.aquas) continue;
            out.add(new Support(id, i, quote, null, null));
        }
        String node = p.stacks.rocket.node;
        String home = BernalStack.homeKey(p); // null while the Home Bernal is unanchored (a HomeLab trip): seed 28649 Y75 threw "No stack null"
        for (String k : home == null ? List.of("leo") : List.of("leo", home)) {
            Stack st = p.stacks.get(k);
            if (st == null || !node.equals(st.node)) continue;
            for (CardInst c : st.cards)
                if (out.size() < MAX_SUPPORTS && c.crew == null && c.uid != null && FactoryKitGoal.SUPPORTS.contains(db.deckOf(c.id)) && !Contracts.isContractCard(c) && seen.add(c.id))
                    out.add(new Support(c.id, -1, 0, k, c.uid));
        }
        return out;
    }

    static final int MAX_SUPPORTS = 4;

    /** {@code chain}: also the kit whose robonaut or refinery one Factory of ours makes and the rest another (one hop, change 98). */
    private Assessment madeKit(GameState g, int me, boolean chain) {
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        if (r == null) return null;
        Map<Object, Object> m = memo();
        Object mk = madeKey(g, me, chain);
        if (m != null && m.containsKey(mk)) { Object v = m.get(mk); return v instanceof Assessment a ? a : null; }
        Assessment out = null;
        MadeStep step = null;
        MadeView view = null; // IP-02: the chosen made kit's trip, ET productions and the position after them
        Set<String> whole = new HashSet<>();
        boolean upgrade = FactoryKitGoal.kitIn(g, me, r, GameData.get().map.zoneOf(StateOps.bankNode(p))) != null; // change 100: the kit aboard bettered
        for (FactoryKitGoal.EtKit e : FactoryKitGoal.etKits(g, me, ctx)) {
            whole.add(e.node());
            Trip t = trip(g, me, e.node());
            if (t == null) continue;
            List<Integer> idxs = new ArrayList<>();
            List<String> ids = new ArrayList<>();
            for (GoodRocketGoal.Owned o : e.flips()) { idxs.add(o.handIdx()); ids.add(o.card().id); }
            GameState at = madeAt(g, me, e.node(), t.route(), idxs);
            if (at == null) continue;
            Assessment on = assessNow(at, me);
            if (on.stage() < 3 && !on.detail().startsWith(MADE)) continue; // the made kit flies nowhere from here (bettered once more: change 100)
            double price = t.turns() + cur.turns(e.ops()) + on.price() - abilityBonus(ids);
            if (out == null || price < out.price()) {
                out = new Assessment(2, price, MADE + " " + GameData.get().map.name(e.node()) + " (" + e.ops() + " ET productions), then " + on.detail(), e.kit(), null, t.n() + e.ops() + on.refuelTurns());
                step = new MadeStep(e.node(), ids, t.route(), upgrade);
                view = new MadeView(t.n(), e.ops(), at);
            }
        }
        if (chain && !upgrade) for (String site : FreighterGoal.factories(g, me)) {
            if (whole.contains(site)) continue;
            // The kit's robonaut or refinery this Factory makes (one per deck the Rocket does not carry yet); the other Factory makes the rest.
            Set<String> aboard = new HashSet<>();
            for (CardInst c : r.cards) aboard.add(GameData.get().cards.deckOf(c.id));
            List<Integer> idxs = new ArrayList<>();
            List<String> ids = new ArrayList<>(), decks = new ArrayList<>();
            for (int i = 0; i < p.hand.size(); i++) {
                String id = p.hand.get(i), deck = GameData.get().cards.deckOf(id);
                if (!"robonaut".equals(deck) && !"refinery".equals(deck) || aboard.contains(deck) || decks.contains(deck)) continue;
                if (GameData.get().cards.def(id).b == null || !Operations.etMatches(g, p, site, id)) continue;
                idxs.add(i);
                ids.add(id);
                decks.add(deck);
            }
            if (idxs.isEmpty()) continue;
            Trip t = trip(g, me, site);
            if (t == null) continue;
            // Change 106: with the supports of the Hand this Factory makes too (a made robonaut's Therms or generator; seed 109 P0 Y55).
            List<Integer> withSup = new ArrayList<>(idxs);
            List<String> idsSup = new ArrayList<>(ids);
            for (int i = 0; i < p.hand.size(); i++) {
                String id = p.hand.get(i);
                if (withSup.contains(i) || Contracts.isContract(id) || !FactoryKitGoal.SUPPORTS.contains(GameData.get().cards.deckOf(id))) continue;
                if (GameData.get().cards.def(id).b == null || !Operations.etMatches(g, p, site, id) || BernalKit.reserved(g, me).contains(id)) continue;
                withSup.add(i);
                idsSup.add(id);
            }
            for (List<Integer> made : withSup.size() > idxs.size() ? List.of(idxs, withSup) : List.of(idxs)) {
                List<String> madeIds = made == idxs ? ids : idsSup;
                GameState at = madeAt(g, me, site, t.route(), made);
                Assessment next = at == null ? null : madeKit(at, me, false);
                if (next == null) continue;
                int per = 1 + ColonistUse.engineersAt(g, me, site);
                int ops = (made.size() + per - 1) / per;
                double price = t.turns() + cur.turns(ops) + next.price() - abilityBonus(madeIds);
                if (out == null || price < out.price()) {
                    out = new Assessment(2, price, MADE + " " + GameData.get().map.name(site) + " (" + ops + " ET productions) and " + next.detail().substring(MADE.length() + 1), next.kit(), null, t.n() + ops + next.refuelTurns());
                    step = new MadeStep(site, madeIds, t.route(), true);
                    view = new MadeView(t.n(), ops, at);
                }
            }
        }
        boolean makes = false; // a Hand robonaut or refinery a Factory of ours makes: else no support helps
        for (String id : p.hand) {
            String deck = GameData.get().cards.deckOf(id);
            if (("robonaut".equals(deck) || "refinery".equals(deck)) && FactoryKitGoal.makeable(g, me, id)) { makes = true; break; }
        }
        if (chain && !upgrade && makes && StateOps.atBank(p, r.node)) for (Support su : supports(g, me)) {
            // Change 100: a support the made kit lacks, aboard first - from the Hand (boosted into the Rocket at the Bank) or from our stack there.
            GameState c = Sim.asCurrent(g, me);
            Player cp = c.players.get(me);
            if (su.from() == null) {
                cp.hand.remove(su.handIdx());
                cp.stacks.rocket.cards.add(CardInst.patent(su.id(), "w", Operations.newUid(c)));
                cp.aquas -= su.quote();
            } else {
                Stack from = cp.stacks.get(su.from());
                CardInst card = from.cards.stream().filter(x -> su.uid().equals(x.uid)).findFirst().orElse(null);
                if (card == null) continue;
                from.cards.remove(card);
                cp.stacks.rocket.cards.add(card);
            }
            try {
                StateOps.syncRocketDry(cp);
            } catch (com.hf4all.game.engine.RuleError e) {
                continue; // past a Wet Mass of 32 (F3a)
            }
            Assessment next = madeKit(c, me, false);
            if (next == null) continue;
            double price = (su.from() == null ? cur.turns(1) + cur.aquas(su.quote()) : 0) + next.price();
            if (out == null || price < out.price()) {
                String name = GameData.get().cards.def(su.id()).front().name;
                out = new Assessment(2, price, MADE + " " + GameData.get().map.name(r.node) + " (" + name + (su.from() == null ? " boosted" : " transferred") + " aboard) and " + next.detail().substring(MADE.length() + 1), next.kit(), null, (su.from() == null ? 1 : 0) + next.refuelTurns());
                step = new MadeStep(r.node, List.of(su.id()), null, true, su.from() == null ? "hand" : su.from(), su.uid());
                view = new MadeView(0, su.from() == null ? 1 : 0, c);
            }
        }
        if (m != null) {
            m.put(mk, out == null ? "none" : out);
            if (step != null) m.put(List.of("madeStep", mk), step);
            if (view != null) m.put(List.of("madeView", mk), view);
        }
        return out;
    }

    /**
     * The Site the kit is already flying to: the remembered rest of the Rocket's route ({@link GoalContext#remembered}: a flight
     * continues on the route it was chosen on) while the Rocket carries the kit away from the Bank and the route still ends on a
     * Site the kit can claim and its landing engine can land on. Priced by the rest of the route from here ({@link RoutePrice}); the
     * way home was priced at the launch and is not re-judged mid-flight (the way home with the tanks of the launch, null here).
     * Without it a fresh search from the first leg's end (the tanks already bought, {@code tanksFor} -1 away from the Bank) found no
     * Site, the goal fell back to every stage and the planner never flew the kit (seed 7 P2 Y48-Y71: "fly the factory kit to Hygiea
     * -0.009 = factory-network -0.458 + transport +0.449", 24 Turns at the Bank with 25-47 Aquas). Null when none applies.
     */
    SiteChoice rememberedSite(GameState g, int me, FactoryKitGoal.Kit kit) {
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        if (ctx == null || r == null || StateOps.atBank(p, r.node) || !kitAboard(g, me)) return null;
        RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
        if (ship == null) return null;
        RoutePlan rest = ctx.remembered("rocket", r.node, com.hf4all.game.engine.FuelTrack.fuelSteps(r.fuel), GoalContext.cardsOf(r), g.cyclePos, null, false);
        if (rest == null || rest.movingLegs().isEmpty()) return null;
        GameMap.Node n = GameData.get().map.node(rest.end);
        if (n == null || Operations.isLuna(rest.end)) return null;
        Site st = g.sites.get(rest.end);
        boolean ownClaim = n.isSite() && st != null && st.claim != null && st.claim == me && !st.factory;
        ProspectOdds planned = ProspectOdds.planned(g, me, kit, r.cards);
        ProspectOdds.Reading odds = ownClaim ? ProspectOdds.ownClaim(n) : planned.read(rest.end, landingsFrom(g, ship, rest.end, rest, planned));
        boolean site = !ownClaim && n.isSite() && odds.targets().contains(rest.end);
        boolean hub = raygun(kit) && !ownClaim && isHub(g, me, rest.end, odds.targets(), site);
        double after = 0; // change 268: the step after a hub reached with no landing on the fuel left
        if (raygun(kit) && !ownClaim && !site && (!hub || odds.q() <= 0)) {
            ProspectOdds.Reading wide = planned.read(rest.end, byThrust(ship));
            Double step = isHub(g, me, rest.end, wide.targets(), false) && wide.q() > 0 ? stepAfterHub(g, me, rest, wide) : null;
            if (step != null) { hub = true; odds = wide; after = step; }
        }
        if (!ownClaim && !site && !hub) return null;
        if ((ownClaim || site) && ship.landing(rest).net() <= n.size) return null;
        if (!RocketKit.stopsSafely(g, me, ship, rest, params)) return null; // change 120: a landing on the way the invariant refuses, the fresh search decides
        if (hub && odds.q() <= 0) return null; // the fresh search decides
        if (hub) hubs.put(rest.end, odds.targets());
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        boolean crewAboard = loc != null && "rocket".equals(loc.key());
        double base = crewAboard ? 0 : cur.vp(params.factoryNetwork.crewBonus);
        double price = cur.turns(RoutePrice.of(g, me, ctx, ship, params).withStake(kitStake()).turns(rest)) + after; // change 335: the flight under way too
        price += duplicatePenalty(g, me, hub && odds.best() != null ? odds.best() : rest.end);
        if (!ownClaim) price += newTypeRisk(g, me, hub && odds.best() != null ? odds.best() : rest.end, odds.tries()); // OT-18
        return new SiteChoice(rest.end, base + price, rest, null, 0, ownClaim ? 0 : odds.tries(), odds.price(cur, params.factoryNetwork.prospectStake), crewAboard, Set.of());
    }

    /**
     * Change 268 (expansion-10): the remembered flight ends on a laser hub with no landing on the fuel it leaves - the landing after the prospect needs a
     * refuel first (an ISRU Site in reach, or our Claim's own water). On a copy with the Rocket at the hub, the fuel the route leaves and the best target
     * claimed, stage 3 reads that step: its price when it flies on to the Claim or refuels for it, null when it would wait, fly home or write the kit
     * off. Seed 1451 g69 P0 Y45-Y50: the route to Lagrange #646 (Helene, Dione) read Q 0 on its 0 fuel steps there, the fresh search chose
     * #642 / #623 / Mimas / #646 / #637 year by year, the flight off the remembered route paid its switch (-0.164) and the kit crawled to Saturn
     * in 6 years; at #646 it prospected, refuelled on Helene and built Dione (Y54). Memoised per position.
     */
    Double stepAfterHub(GameState g, int me, RoutePlan rest, ProspectOdds.Reading odds) {
        if (odds.best() == null) return null;
        Map<Object, Object> m = memo();
        Object mk = List.of("stepAfterHub", RocketKit.stateKey(g, me), claimsSignature(g), rest.end, rest.fuelLeft, odds.best());
        if (m != null && m.containsKey(mk)) { Object v = m.get(mk); return v instanceof Double d ? d : null; }
        GameState c = com.hf4all.game.bot.Sim.copy(g);
        c.sim = g.sim; // only priced, never played
        Stack cr = c.players.get(me).stacks.rocket;
        cr.node = rest.end;
        int empty = cr.fuel.wet - com.hf4all.game.engine.FuelTrack.fuelSteps(cr.fuel);
        cr.fuel.wet = Math.min(com.hf4all.game.engine.FuelTrack.MAX_STEP, empty + Math.max(0, rest.fuelLeft));
        Site st = c.sites.get(odds.best());
        if (st == null) { st = new Site(); c.sites.put(odds.best(), st); }
        st.claim = me;
        st.busted = false;
        Double out = null;
        Assessment a = assessNow(c, me);
        String d = a.detail();
        boolean onward = a.stage() == 3 && !d.startsWith(WAITS) && !d.startsWith(COMES_HOME) && !d.startsWith("no Site for the kit") && !(d.startsWith(REFUELS) && d.contains("the way home"));
        if (onward) out = Math.max(cur.turns(1), a.price());
        if (m != null) m.put(mk, out == null ? Boolean.FALSE : out);
        return out;
    }

    /** The kit aboard the Rocket, away from the Bank, with a way home for the whole stack. */
    /** IP-06: the Rocket with the kit at the Bank after its way home ({@code turns} the route's price in Turns, {@code at} the copy there). */
    record HomeView(double turns, GameState at) {}

    /** IP-06 ({@code idle.homePriced}): the kit's way home of {@link #kitComesHome} played on a copy (the Rocket at the Bank, the route's fuel spent); null without one. */
    HomeView comesHomeView(GameState g, int me) {
        if (!kitComesHome(g, me)) return null;
        Map<Object, Object> m = memo();
        Object mk = List.of("comesHomeView", RocketKit.stateKey(g, me), g.cyclePos);
        if (m != null && m.containsKey(mk)) { Object v = m.get(mk); return v instanceof HomeView h ? h : null; }
        HomeView out = null;
        RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
        RoutePlan home = ship == null ? null : RocketKit.returnHome(g, me, ctx, ship);
        if (home != null) {
            GameState c = com.hf4all.game.bot.Sim.copy(g);
            c.sim = g.sim; // only priced, never played
            Stack cr = c.players.get(me).stacks.rocket;
            cr.node = StateOps.bankNode(c.players.get(me));
            int empty = cr.fuel.wet - com.hf4all.game.engine.FuelTrack.fuelSteps(cr.fuel);
            cr.fuel.wet = Math.min(com.hf4all.game.engine.FuelTrack.MAX_STEP, empty + Math.max(0, home.fuelLeft));
            out = new HomeView(RoutePrice.of(g, me, ctx, ship, params).turns(home), c);
        }
        if (m != null) m.put(mk, out == null ? "none" : out);
        return out;
    }

    private boolean kitComesHome(GameState g, int me) {
        Player p = g.players.get(me);
        if (p.stacks.rocket == null || StateOps.atBank(p, p.stacks.rocket.node) || !kitAboard(g, me)) return false;
        RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
        if (ship == null) return false;
        RoutePlan home = RocketKit.returnHome(g, me, ctx, ship);
        // IP-04 (idle.homeSafe): the way home the flight leaf would fly - it refuses a route that does not land safely (FW-06: a ship on its
        // GW alone keeps the isotopes to fly the way back unless it ends at our iso-standard Factory). j1-s53921 P0 Y48-Y80: the GW Rocket with
        // the kit at Lysithea on its last 2 isotope steps, "no Site from here: the kit flies home" (1 Turn on the afterburn) while the transport's
        // flight to the Bank found no route; the refuel at our iso Factory read as no gain, 32 years of sales and Fundraises.
        if (home != null && params.idle.homeSafe && !RocketKit.landsSafely(g, me, ship, home, params)) return false;
        return home != null;
    }

    /** The Rocket as the ship of a kit away from the Bank that can take more fuel; null when it is not. */
    private RocketKit.Ship kitShipForFuel(GameState g, int me) {
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        if (r == null || StateOps.atBank(p, r.node) || !kitAboard(g, me)) return null;
        RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
        return ship != null && RocketKit.takesFuel(ship) ? ship : null;
    }

    private boolean refuelsHere(GameState g, int me) {
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        return GameData.get().map.isSite(r.node) && Operations.refuelsOn(g, p, r, r.node);
    }

    private boolean crewAboard(GameState g, int me) {
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        return loc != null && "rocket".equals(loc.key());
    }

    /** The refuels where the kit stands that open the way to one of {@code to}; a state of our Turn, as the refuel options are read for the current player. */
    private RocketKit.Refuelled refuels(GameState g, int me, RocketKit.Ship ship, List<String> to) {
        return RocketKit.afterRefuels(g.current == me ? g : Sim.asCurrent(g, me), me, ctx, ship, to);
    }

    /**
     * The kit stands on a Site that refuels it and a Claim of ours is out of reach on this fuel: it refuels, Turn after Turn, until it flies there. Seed 7 P1 Y60: Eichsfeldia gives 2 steps
     * a refuel, Vesta takes 5; after the first one a Size 1 Site was in reach and the kit would have left the Claim behind. Null when {@code s} is our Claim, or none opens within {@link RocketKit#MAX_REFUELS}.
     */
    private Assessment refuelForClaim(GameState g, int me, FactoryKitGoal.Kit kit, SiteChoice s, String typeText) {
        RocketKit.Ship ship = kitShipForFuel(g, me);
        if (ship == null || !refuelsHere(g, me) || (s != null && ownOpenClaim(g, me, s.node()))) return null;
        List<String> claims = new ArrayList<>();
        for (Map.Entry<String, Site> e : g.sites.entrySet()) if (ownOpenClaim(g, me, e.getKey()) && !e.getValue().busted && kreutzPenalty(g, e.getKey()) == 0) claims.add(e.getKey()); // change 171
        RocketKit.Refuelled r = claims.isEmpty() ? null : refuels(g, me, ship, claims);
        if (r == null) return null;
        GameMap map = GameData.get().map;
        // change 158: what the flight stage after the refuels prices too (bestSite's score), so the refuel lowers the distance: seed 139 fix141
        // P1 Y65-Y73 stood on Minerva, our C Factory, refuels to the Claim on Ceres priced 1.75 and the flight after them 4.33 (the C
        // duplicate in Minerva's zone, change 155): the refuel never won, the kit was written off in Y74
        double turns = cur.turns(r.refuels() + RoutePrice.of(g, me, ctx, ship, params).turns(r.route()))
                + (crewAboard(g, me) ? 0 : cur.vp(params.factoryNetwork.crewBonus)) + duplicatePenalty(g, me, r.route().end);
        double price = turns + industrializeRides(g, me) + cubeExtra(g, me, 3);
        // Change 240 (HUB-09): no cheaper than the refuels' Turns plus the position after them, played on a copy - that is what the refuel
        // leads to, so each refuel saves its Turn. Seed 14375 g74 P0 Y33-Y84: "1 refuel, then our Claim on Ceres" read 0.50 on Minerva, after
        // the ISRU refuel "fly the kit to Ceres (out 1 Turns)" read 0.50 too, the refuel scored 0.000 every Turn and the kit never flew.
        GameState c = Sim.asCurrent(g, me);
        boolean done = true;
        for (int n = 0; n < r.refuels() && done; n++) done = refuelOnce(c, me);
        if (done) {
            Assessment next = assessNow(c, me);
            if (next.stage() == 3 && !next.detail().startsWith(REFUELS)) price = Math.max(price, cur.turns(r.refuels()) + next.price());
        }
        return new Assessment(3, price, REFUELS + " on " + map.name(ship.node()) + ", " + r.refuels() + " refuels from our Claim on " + map.name(r.route().end) + " (" + typeText + ")",
                kit, new SiteChoice(r.route().end, turns, null, null, 0, 0, 0, crewAboard(g, me), Set.of()), r.refuels());
    }

    /**
     * The kit aboard the Rocket with no way on and no way home: {@code REFUELS} on a Site that refuels it, when that opens the way home, else the flight to the nearest such Site
     * ({@link RocketKit#refuelStop}), when the refuels there open a way. {@code ahead} is the estimate of the way on from the Bank. Null when neither is possible: the write-off.
     */
    private Assessment refuelFirst(GameState g, int me, FactoryKitGoal.Kit kit, String type, double ahead, String typeText) {
        RocketKit.Ship ship = kitShipForFuel(g, me);
        if (ship == null) return null;
        GameMap map = GameData.get().map;
        RoutePrice price = RoutePrice.of(g, me, ctx, ship, params);
        if (refuelsHere(g, me)) {
            RocketKit.Refuelled r = refuels(g, me, ship, List.of(StateOps.bankNode(g.players.get(me))));
            Assessment home = r == null ? null : new Assessment(3, cur.turns(r.refuels() + price.turns(r.route())) + ahead, REFUELS + " on " + map.name(ship.node()) + ", " + r.refuels() + " refuels from the way home (" + typeText + ")", kit, null, r.refuels());
            Assessment site = refuelToSite(g, me, kit, type, ship, typeText);
            // Change 239 (SS-03): a Site after the refuels is the reading - after them the kit has a Site in reach and the position reads the
            // flight there, never the way home with the estimate of the way out from the Bank (cheaper on paper: 2.28 against 2.48 in seed
            // 73125 g67 P1 Y66), so the refuel itself read as no gain (2.28 -> 2.275).
            if (site != null || home != null || !params.idle.homeSafe) return site != null ? site : home;
            // IP-04 (idle.homeSafe): the refuel here gives the ship nothing it burns (water for a ship on its GW alone: kept as FTs) - the stop
            // that refuels it is read instead (our iso-standard Factory a flight away). j1-s53921 P0: Lysithea refuels water, Badenia isotopes.
        }
        RoutePlan stop = RocketKit.refuelStop(g, me, ctx, ship);
        if (stop == null) return null;
        GameState there = Sim.asCurrent(g, me); // the same reading from the stop: its refuels are what the flight buys
        Stack t = there.players.get(me).stacks.rocket;
        t.node = stop.end;
        t.fuel.wet = com.hf4all.game.engine.FuelTrack.massToStep(t.fuel.dry) + stop.fuelLeft;
        Assessment next = assessNow(there, me);
        // IP-04 (idle.homeSafe): from the stop a Site in reach is a way on too (the isotope refuel at our iso Factory read there)
        boolean onward = params.idle.homeSafe && next.stage() == 3 && next.site() != null;
        if (!next.detail().startsWith(REFUELS) && !onward) return null;
        double out = cur.turns(price.turns(stop));
        SiteChoice c = new SiteChoice(stop.end, out, stop, null, 0, next.site() == null ? EST_TRIES : 0, 0, crewAboard(g, me), Set.of());
        return new Assessment(3, out + next.price(), STOP + map.name(stop.end) + " to refuel (" + typeText + ", out " + stop.turns + " Turns)", kit, c, stop.turns + next.refuelTurns());
    }

    /**
     * Change 107: the refuels where the kit stands after which a Site is in reach from here (one Operation each, then the flight there), the
     * fewest that find one; null when none within {@link RocketKit#MAX_REFUELS}. Seed 109 P0 Y55 (fix106): the laser kit made at our Vesta
     * Factory read only "2 refuels from the way home" and the flight out again, the made kit priced dearer than a fresh boost.
     */
    /**
     * Change 240: {@code c} (a copy, our Turn) after one refuel where the Rocket stands, played as RefuelLeaf plays it - the option with the most
     * FTs that adds Fuel, its FTs into Fuel of the grade they leave ({@link RocketKit#gradeAfterRefuel}), a fresh Turn first. False when there is
     * none or the engine refuses it (change 235: past Wet Mass 32).
     */
    private static boolean refuelOnce(GameState c, int me) {
        c.turn = com.hf4all.game.model.Turn.fresh();
        c.move = null;
        Stack t = c.players.get(me).stacks.rocket;
        if (t == null) return false;
        List<Operations.RefuelOpt> opts = Operations.refuelOptions(c);
        int idx = -1;
        for (int i = 0; i < opts.size(); i++) {
            Operations.RefuelOpt o = opts.get(i);
            if ("rocket".equals(o.key) && o.fts > 0 && RocketKit.gradeAfterRefuel(t, o) != null && (idx < 0 || o.fts > opts.get(idx).fts)) idx = i;
        }
        if (idx < 0) return false;
        String grade = RocketKit.gradeAfterRefuel(t, opts.get(idx));
        try {
            Operations.refuel(c, idx, "rocket", false, null);
            t = c.players.get(me).stacks.rocket;
            int fts = "isotope".equals(grade) ? t.isoFtsOr0() : t.ftsOr0();
            if (fts > 0) Actions.ftToFuel(c, fts, grade, "rocket");
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private Assessment refuelToSite(GameState g, int me, FactoryKitGoal.Kit kit, String type, RocketKit.Ship ship, String typeText) {
        // Change 239 (SS-03): the refuels played on a copy as RefuelLeaf plays them (the option with the most FTs that adds Fuel, its FTs into
        // Fuel of the grade they leave, RocketKit.gradeAfterRefuel), so the Site read here is the one the position after them reads. The Fuel
        // Strip set by hand kept the tank's grade: the Factory's water read as isotopes for the GW (seed 73125 g67 P1 Y64-Y76).
        GameState c = Sim.asCurrent(g, me);
        int last = ship.fuelSteps();
        for (int n = 1, max = RocketKit.maxRefuels(params); n <= max; n++) {
            if (!refuelOnce(c, me)) return null;
            Stack t = c.players.get(me).stacks.rocket;
            int steps = t == null || t.fuel == null ? 0 : com.hf4all.game.engine.FuelTrack.fuelSteps(t.fuel);
            if (steps <= last) return null; // the Strip is full
            last = steps;
            SiteChoice s = bestSite(c, me, kit, type);
            if (s == null) continue;
            return new Assessment(3, cur.turns(n) + s.score() + siteShare(g, me, s.tries(), s) + cubeExtra(g, me, 3),
                    REFUELS + " on " + GameData.get().map.name(ship.node()) + ", " + n + " refuels, then fly the kit to " + GameData.get().map.name(s.node()) + " (" + typeText + ")", kit, null, n);
        }
        return null;
    }

    /** The kit given up and boosted again: {@code turns(2) + aquas(its boost cost)} (WriteOff without the Crew: it flies home). */
    private double kitWriteOff(FactoryKitGoal.Kit kit) {
        int mass = 0;
        for (GoodRocketGoal.Owned o : kit.cards()) mass += Cards.massOf(o.card());
        return cur.turns(2) + cur.aquas(mass);
    }

    /* ---------------------------------------------------------------- the laser: many Sites from one Space (2026-11-04) */

    /** Does the kit prospect with a raygun (a laser robonaut: every Site in reach of its Space in one Operation, I6a)? */
    static boolean raygun(FactoryKitGoal.Kit kit) {
        for (GoodRocketGoal.Owned o : kit.cards()) {
            var st = Cards.stats(o.card());
            if ("robonaut".equals(o.deck()) && st.isru != null && "raygun".equals(st.isru.k)) return true;
        }
        return false;
    }

    /**
     * The Sites a ship reaching {@code node} by {@code plan} can still land on with the fuel it has left (the laser's Claim needs the Factory
     * next): the V of the others is 0. Game L of 2026-11-04, P0: a kit parked at Hohmann 454 with one fuel step could claim three Sites
     * and land on none, so the simulation saw the write-off behind every prospect and the kit stood there for the rest of the game.
     */
    private java.util.function.Predicate<GameMap.Node> landingsFrom(GameState g, RocketKit.Ship ship, String node, RoutePlan plan, ProspectOdds prospect) {
        return t -> t.id.equals(node) || hopFuel(g, ship, node, plan, t, prospect) >= 0; // the plan has landed here, or a leg takes it there
    }

    /** The fuel of the landing on {@code t} from {@code node}, reached by {@code plan}, with what it must keep; -1 when the fuel left does not do. */
    private int hopFuel(GameState g, RocketKit.Ship ship, String node, RoutePlan plan, GameMap.Node t, ProspectOdds prospect) {
        Routes rt = RocketKit.routesTo(ctx, ship, node, plan.fuelLeft, g.cyclePos + plan.turns, t.id); // memoised; none for a Site alone
        if (rt == null) return -1;
        int best = -1;
        for (RoutePlan c : rt.all(t.id)) {
            int keep = landingReserve(ship, c, t, prospect);
            if (ship.landing(c).net() > t.size && c.fuelLeft >= keep && (best < 0 || c.fuelSpent + keep < best)) best = c.fuelSpent + keep;
        }
        return best;
    }

    /**
     * The prospect of the Rocket from where it stands, with the kit it holds: the Site it stands on, or (change 227) one a leg on the fuel
     * aboard lands it on, keeping its liftoff reserve ({@link #landsFromHere}); without a route planner an engine beating the Size.
     */
    private ProspectOdds.Reading hereNow(GameState g, int me, Stack rocket, FactoryKitGoal.Kit aboard) {
        RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
        java.util.function.Predicate<GameMap.Node> lands = ship == null ? t -> true : ctx == null ? byThrust(ship) : landsFromHere(g, me, ship, rocket, aboard);
        return ProspectOdds.now(g, me, rocket, aboard).read(rocket.node, lands);
    }

    /**
     * Change 227 (expansion-06, HUB-02): the Sites the Rocket can land on from where it stands on the fuel aboard - the one it stands on, or
     * one a route lands it on with the thrust and the liftoff reserve (WNIOSKI 5), as {@link #landingsFrom} reads a hub the trip reaches. Seed
     * 50103 g45 P0 Y65-Y72: the laser kit, on its way to Lagrange #354, ended a Turn on Radiation Belt #95 with 5 fuel steps; Luna (Shackleton,
     * Size 9) in its reach read as a sure Size 6 by thrust alone, so the network asked for that prospect only, and the plan scored it -0.37 to
     * -0.58 every Turn (with the Claim no landing on Luna on that fuel, the kit's next Site a flight away); the kit stood there 8 years.
     */
    private java.util.function.Predicate<GameMap.Node> landsFromHere(GameState g, int me, RocketKit.Ship ship, Stack rocket, FactoryKitGoal.Kit aboard) {
        ProspectOdds reserve = ProspectOdds.now(g, me, rocket, aboard); // its own copy: needsNoReserve moves the probe's stack
        java.util.function.Predicate<GameMap.Node> thrust = byThrust(ship);
        return t -> {
            if (t.id.equals(rocket.node)) return true;
            if (!thrust.test(t)) return false;
            Routes rt = RocketKit.routesTo(ctx, ship, rocket.node, ship.fuelSteps(), g.cyclePos, t.id);
            if (rt == null) return false;
            for (RoutePlan c : rt.all(t.id)) if (ship.landing(c).net() > t.size && c.fuelLeft >= landingReserve(ship, c, t, reserve)) return true;
            return false;
        };
    }

    /**
     * Change 234 (expansion-07, HUB-02): the landing after a laser's prospect from a Space that is no Site - the leg to its best target
     * as our Claim, priced as stage 3 prices it once the Claim is there (a Turn at least; one way, the {@code noWayHome} of a landing that
     * strands the Crew), as {@link #priceShip} priced it for the trip to the hub. Seed 50103 g51 P0 Y51-Y80: the kit at Lagrange #1061 with 0
     * fuel steps read its prospect of the Jupiter Sites at 0.62 with the landing a bare Turn; with a Claim the one-way landing priced 2.30, the
     * distance rose 2.03 -> 3.10, the plan scored the prospect -0.22 every Turn and the kit stood there 30 years. Memoised per position.
     */
    private double hubLanding(GameState g, int me, ProspectOdds.Reading odds) {
        double turn = cur.turns(1);
        if (odds.best() == null) return turn;
        Map<Object, Object> m = memo();
        Object mk = List.of("hubLanding", RocketKit.stateKey(g, me), claimsSignature(g), odds.best());
        if (m != null && m.containsKey(mk)) return (Double) m.get(mk);
        GameState c = com.hf4all.game.bot.Sim.copy(g);
        c.sim = g.sim; // a search position stays one (Sim.copy drops the transient hooks; change 226 reads them); only priced, never played
        Site s = c.sites.get(odds.best());
        if (s == null) { s = new Site(); c.sites.put(odds.best(), s); }
        s.claim = me;
        s.busted = false;
        double out = turn;
        Assessment a = assessNow(c, me);
        if (a.stage() == 3 && a.site() != null && odds.best().equals(a.site().node())) out = Math.max(turn, a.site().score());
        if (m != null) m.put(mk, out);
        return out;
    }

    /** The Sites an engine of the ship beats the Size of. */
    public static java.util.function.Predicate<GameMap.Node> byThrust(RocketKit.Ship ship) {
        return t -> {
            for (com.hf4all.game.bot.Engines.Handle h : ship.engines()) if (h.net() > t.size) return true;
            return false;
        };
    }

    /**
     * Stop and fire the laser here, now? A hub with what the formula calls as good as a sure Size 6 (Q at least 1), or the end of the flight:
     * a Q below 1 was chosen as a destination, not as a stop on the way (three Size-1 Sites passed on the way are no reason to Bust them).
     */
    private boolean hubNow(GameState g, int me, Stack rocket, FactoryKitGoal.Kit aboard, ProspectOdds.Reading odds) {
        GameMap map = GameData.get().map;
        boolean site = map.isSite(rocket.node) && odds.targets().contains(rocket.node);
        if (!raygun(aboard) || !isHub(g, me, rocket.node, odds.targets(), site)) return false;
        if (odds.q() <= 0) return false; // change 227: a hub the Rocket cannot leave for its Claim is no hub (priceShip's reading)
        if (odds.q() >= 1 - 1e-9 || ctx == null) return true;
        RoutePlan rest = ctx.remembered("rocket", rocket.node, com.hf4all.game.engine.FuelTrack.fuelSteps(rocket.fuel), GoalContext.cardsOf(rocket), g.cyclePos, null, false);
        return rest == null || rest.movingLegs().isEmpty();
    }

    /**
     * Is {@code node} a laser hub now: one of the map's ({@link GameMap#raygunHubs}), with a Site the kit can prospect beyond the one it may stand
     * on ({@code site}). How much it is worth is the formula's ({@link ProspectOdds}): from Lagrange 384 the Koronis cluster at ISRU 0 is ten
     * Sites, Karin at ISRU 2 three Size-1 Sites.
     */
    static boolean isHub(GameState g, int me, String node, List<String> targets, boolean site) {
        return GameData.get().map.raygunHubs().containsKey(node) && !targets.isEmpty() && !(site && targets.size() == 1) && !hasOpenClaim(g, me); // a Claim of ours waits for its Factory first
    }

    /** Is {@code node} a Site we claimed and have not industrialized? */
    static boolean ownOpenClaim(GameState g, int me, String node) {
        Site s = g.sites.get(node);
        return s != null && s.claim != null && s.claim == me && !s.factory && GameData.get().map.isSite(node);
    }

    /** Do we hold a Claim without a Factory (the laser's harvest, or any other): the Factory comes before the next cluster. */
    static boolean hasOpenClaim(GameState g, int me) {
        for (Site s : g.sites.values()) if (s != null && s.claim != null && s.claim == me && !s.factory && !s.busted) return true;
        return false;
    }

    /** The biggest of the targets (the Factory's Site, the ask's). */
    static String biggest(List<String> targets) {
        String best = null;
        for (String id : targets) if (best == null || GameData.get().map.node(id).size > GameData.get().map.node(best).size) best = id;
        return best;
    }

    /** The laser hubs priced in this plan: the Space and the Sites in its reach (for the want of a Space that is no Site). */
    private final Map<String, List<String>> hubs = new java.util.HashMap<>();

    /** The want of a candidate: a Site's own, a laser hub's the most wanted of its targets. */
    private double wantOf(Map<String, Double> want, String node) {
        List<String> targets = hubs.get(node);
        if (targets == null) return want.getOrDefault(node, 0.0);
        double w = 0;
        for (String id : targets) w = Math.max(w, want.getOrDefault(id, 0.0));
        return w;
    }

    /** A Site the kit can prospect: no Claim, not busted, Hydration at least the robonaut's ISRU; Luna only as the 1st Player. */
    public static boolean claimable(GameState g, int me, String node, int isru) {
        GameMap.Node n = GameData.get().map.node(node);
        if (n == null || !n.isSite()) return false;
        Site site = g.sites.get(node);
        if (site != null && (site.claim != null || site.busted)) return false;
        if (Operations.isLuna(node) && g.firstPlayer != me) return false;
        return Operations.siteWater(g, g.players.get(me), node) >= isru;
    }

    /* ---------------------------------------------------------------- the Site */

    /** Sites a stuck goal gave up (re-target), by the year: a ban expires after {@code factoryNetwork.banTurns} years (a Site is not lost for good). */
    private final Map<String, Integer> banned = new java.util.HashMap<>();

    /** Is the Site under a ban now ({@link #retarget})? */
    /** FW-10: Sites left out of the choice while an alternative project plan is built (GoalBot's expected-ETA choice of a Factory plan). */
    public static final ThreadLocal<Set<String>> EXCLUDED = new ThreadLocal<>();

    /** FW-10: ban Site {@code node} from now (the committed plan goes to another Site), as a retarget does. */
    public void ban(GameState g, String node) { banned.put(node, g.year); if (ctx != null) ctx.memo().clear(); }

    boolean banned(GameState g, String node) {
        Set<String> ex = EXCLUDED.get();
        if (ex != null && ex.contains(node)) return true;
        Integer since = banned.get(node);
        return since != null && g.year - since < params.factoryNetwork.banTurns;
    }

    /** Stuck: give up the chosen Site and price the next one. */
    @Override public boolean retarget(GameState g, int me, GoalContext ctx) {
        Assessment a = assess(g, me);
        if (a.site() == null) return false;
        banned.put(a.site().node(), g.year);
        if (ctx != null) ctx.memo().clear();
        return true;
    }

    /**
     * The best Site for the kit from where it is: the {@code factoryNetwork.candidates} nearest prospectable Sites it can land on, on the
     * cheapest ship for each; ranked by the stage-3 price plus the expected tries.
     */
    public SiteChoice bestSite(GameState g, int me, FactoryKitGoal.Kit kit, String type) { return bestSite(g, me, kit, type, 0); }

    /** {@code pending}: Aquas the kit's boost still takes from the purse before the trip. */
    public SiteChoice bestSite(GameState g, int me, FactoryKitGoal.Kit kit, String type, int pending) {
        List<SiteChoice> all = new ArrayList<>(sites(g, me, kit, type, pending));
        all.removeIf(x -> banned(g, x.node()));
        return all.isEmpty() ? null : all.get(0);
    }

    /** Every priced Site, best first. */
    public List<SiteChoice> sites(GameState g, int me, FactoryKitGoal.Kit kit, String type) { return sites(g, me, kit, type, 0); }

    /** Every priced Site, best first, with {@code pending} Aquas of the boost still to pay (memoised per plan). */
    public List<SiteChoice> sites(GameState g, int me, FactoryKitGoal.Kit kit, String type, int pending) {
        List<String> sig = new ArrayList<>();
        for (GoodRocketGoal.Owned o : kit.cards()) sig.add(o.card().id);
        StringBuilder others = new StringBuilder();
        for (Player q : g.players) if (q.idx != me) for (String k : StateOps.STACKS) if (q.stacks.get(k) != null) others.append(StateOps.stackNode(q, k)).append(',');
        Object mk = List.of("factorySites", me, sig, com.hf4all.game.model.StateCopy.fingerprint(g.players.get(me).stacks).hashCode(), g.cyclePos, String.valueOf(type),
                g.players.get(me).aquas, pending, claimsSignature(g), others.toString(), skipsCrewless(g, me));
        Map<Object, Object> m = memo();
        if (m != null && m.containsKey(mk)) {
            @SuppressWarnings("unchecked") List<SiteChoice> hit = (List<SiteChoice>) m.get(mk);
            return hit;
        }
        List<SiteChoice> out = priceSites(g, me, kit, type, pending);
        if (m != null) m.put(mk, out);
        return out;
    }

    static String claimsSignature(GameState g) {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, Site> e : g.sites.entrySet()) if (e.getValue().claim != null || e.getValue().busted) b.append(e.getKey()).append(',');
        return b.toString();
    }

    /**
     * Change 226 (expansion-05; the user's approval of 2026-11-11 to speed up priceSites): seats whose last real pricing ({@code g.sim} null)
     * with a crewed and a crewless kit ship both priced chose a crewless one ({@link #skipsCrewless}).
     */
    private final Map<Integer, Boolean> crewlessChosen = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Change 226: in the planner's search ({@code g.sim} set) the crewless kit ships are not priced once a crewed one priced a Site, unless
     * the seat's last real pricing chose a crewless one ({@code factoryNetwork.crewlessInSearch} prices them always). The real position
     * prices every ship. Seed 3327 g37 replay Y24-Y36: priceSites took 95% of the route searches' CPU, 97% of it in the search; the crewless
     * ships (the Crew's triangle and the Colonist's left out: a lighter, weaker ship) took 63% and were the cheapest for the top Site in 14
     * of 412 pricings, all in the search, by 0.05 VP (median; 0.88 at most) - at the real positions they ranked about vp(crewBonus) behind.
     */
    private boolean skipsCrewless(GameState g, int me) {
        return g.sim != null && !params.factoryNetwork.crewlessInSearch && !crewlessChosen.getOrDefault(me, false);
    }

    /** Every Site priced on every ship ({@link #kitShips}), the cheapest ship for each Site, best first. */
    private List<SiteChoice> priceSites(GameState g, int me, FactoryKitGoal.Kit kit, String type, int pending) {
        Map<String, Double> domeWant = siteMap(g, me, type);
        Map<String, SiteChoice> cheapest = new java.util.LinkedHashMap<>();
        Map<String, SiteChoice> recalled = new java.util.HashMap<>(), fetched = new java.util.HashMap<>(); // the two ways to the kit's cards in LEO, for the log
        List<KitShip> ships = new ArrayList<>(kitShips(g, me, kit, ctx));
        ships.addAll(fetchShips(g, me, kit));
        java.util.function.BinaryOperator<SiteChoice> cheaper = (a, b) -> b.score() + b.prospect() + misses(b) - riderCredit(g, me, b) < a.score() + a.prospect() + misses(a) - riderCredit(g, me, a) ? b : a; // a ship that lands on more of a hub's Sites may be worth its price
        boolean skip = skipsCrewless(g, me), crewed = false, crewless = false, crewedPriced = false;
        for (KitShip ship : ships) {
            if (ship.crewAboard()) crewed = true; else crewless = true;
            if (skip && !ship.crewAboard() && crewedPriced) continue; // change 226: a crewed ship priced a Site
            List<SiteChoice> priced = priceShip(g, me, kit, ship, domeWant, pending);
            if (ship.crewAboard() && !priced.isEmpty()) crewedPriced = true;
            for (SiteChoice c : priced) {
                cheapest.merge(c.node(), c, cheaper);
                if (c.leo() != null) (c.leo().recall() ? recalled : fetched).merge(c.node(), c, cheaper);
            }
        }
        // Luna is prospected by the 1st Player only (I6.1) and the baton moves every year (Module 0): no trip is planned for it (game 2 of 2026-11-04: P1 flew
        // its kit to Luna on a plan made while it held the baton, passed the baton the same year, and wrote the whole kit off there). A kit standing on Luna
        // while we hold the baton still prospects it ({@link #assessNow}, stage 4).
        cheapest.keySet().removeIf(Operations::isLuna);
        List<SiteChoice> out = new ArrayList<>(cheapest.values());
        Map<String, Double> want = withinDomeWindow(g, me, type, domeWant, out);
        boolean bothKinds = crewed && crewless;
        double top = 1e-9;
        for (SiteChoice c : out) top = Math.max(top, wantOf(want, c.node()) * claimChance(c.tries()));
        // The choice: the price, the prospect ({@link ProspectOdds}) and the want - a less wanted Site ranks as if it cost up to vp(wantedTypeBonus) more (the price stays its own).
        double topWant = top, bonus = rankBonus(g, me, out.stream().map(SiteChoice::node).toList());
        // A Claim of ours the ship can land on comes first, as the laser's next cluster waits for it (isHub): game L of 2026-11-04 had three a leg away, its two
        // Hazards priced as 8 Turns of FINAO (the route price), and flew for Mars; that made the prospect itself a loss, the kit never fired.
        out.sort(Comparator.comparingInt((SiteChoice c) -> claimFirst(g, me, c.node(), ownOpenClaim(g, me, c.node())) ? 0 : 1).thenComparingDouble(c -> c.score() + c.prospect() + misses(c) - riderCredit(g, me, c) + wantPenalty(g, me, want, topWant, bonus, c.node(), claimChance(c.tries()))
                + firstMiss(g, me, claimChanceOf(g, me, c)))); // OT-05: the first Factory's Size Roll
        if (g.sim == null && bothKinds) crewlessChosen.put(me, !out.isEmpty() && !out.get(0).crewAboard()); // change 226: the real position's choice
        if (!out.isEmpty() && out.get(0).leo() != null && ctx != null && ctx.log() != null && g.sim == null) {
            SiteChoice first = out.get(0), r = recalled.get(first.node()), f = fetched.get(first.node());
            ctx.log().note(g, me, ID + ": the kit's cards in LEO, to " + GameData.get().map.name(first.node()) + ": recall " + (r == null ? "no" : String.format(java.util.Locale.ROOT, "%.2f (%d Aquas)", r.score(), r.leo().aquas()))
                    + ", fetch " + (f == null ? "no" : String.format(java.util.Locale.ROOT, "%.2f (%d Turns to LEO, %d tanks)", f.score(), f.leo().toLeo() == null ? 0 : f.leo().toLeo().turns, f.tanks())));
        }
        return out;
    }

    /**
     * DP-02 (the user's rule of 2026-11-18: a Bernal dome's Site is wanted for the next Factory only where that Factory is feasible within a
     * sensible window of time): the site map's pull to such a Site ({@code dirtside.pathSiteWant}) counts only for a priced Site whose price -
     * the trip's Turns, the prospect, the misses - is within {@code dirtside.pathSiteTurns} Turns of the cheapest priced Site's; every other
     * Site keeps its plain want. Round d1 (the pull on every Site, from our first Factory on): 2.6 Factories per seat against 3.2 in the
     * paired base games, most of the loss in seats where the second Bernal's path did nothing.
     */
    private Map<String, Double> withinDomeWindow(GameState g, int me, String type, Map<String, Double> domeWant, List<SiteChoice> priced) {
        if (!params.dirtside.pathEnabled || params.dirtside.pathSiteWant <= 0 || params.dirtside.pathSiteTurns < 0 || priced.isEmpty()) return domeWant;
        Map<String, Double> plain = siteMap(g, me, type, false);
        if (plain.equals(domeWant)) return domeWant;
        double best = Double.MAX_VALUE;
        for (SiteChoice c : priced) best = Math.min(best, c.score() + c.prospect() + misses(c));
        Map<String, Double> out = new java.util.LinkedHashMap<>(plain);
        for (SiteChoice c : priced)
            if (c.score() + c.prospect() + misses(c) <= best + cur.turns(params.dirtside.pathSiteTurns) + 1e-9) out.put(c.node(), wantOf(domeWant, c.node()));
        return out;
    }

    /** A less wanted Site's penalty in the rank. A Claim we hold pays none: its Factory is two Turns away, a better-typed one a whole trip (the laser's harvest, 2026-11-04). */
    private double wantPenalty(GameState g, int me, Map<String, Double> want, double topWant, double bonus, String node, double chance) {
        return kreutzPenalty(g, node) + (ownOpenClaim(g, me, node) ? 0 : cur.vp(bonus * (1 - wantOf(want, node) * chance / topWant)));
    }

    /**
     * Change 171 (expansion-02; the user's rule of 2026-11-10: the lowest weight, a huge penalty for its effect): the Kreutz Sungrazer's rank
     * pays vp({@link Sungrazer#PENALTY}) while a perihelion comes before the game's end, a Claim of ours there included - so it is
     * the kit's Site only when no other is in reach. Seed 95254 loop g25 P1 (8ac4803): Factories made there at Y53 and Y64 (a sure prospect)
     * melted at the yellow ends of Y54 and Y66, each time with the Crew's Rocket; Factories 1-2-1-2-1, 29 VP.
     */
    double kreutzPenalty(GameState g, String node) {
        return cur.vp(Sungrazer.penalty(g, node));
    }

    /** A Claim of ours the kit lands on first, the Kreutz Sungrazer's not while it melts before the end (change 171). */
    private boolean claimFirst(GameState g, int me, String node, boolean ownClaim) { return ownClaim && kreutzPenalty(g, node) == 0; }

    /**
     * The chance of a Claim from the Operations a Site's reading takes ({@code ProspectOdds.Reading.tries}, 0 for a Claim of ours): the want of a
     * Site's type counts only with its Claim (change 161). Seed 139 P0 Y36-Y37 (g08, 2026-11-09): the kit's D pull (its robonaut and refinery made
     * on their Black-Sides with no supports, 8) ranked Icarion, Size 1, a Claim at 1 in 6, as 7 VP better than Nestor next to it; the roll was a 5,
     * the kit went to Nestor (C) and no card of ours had a C Black-Side worth making - no ET production in 84 years.
     */
    /** FW-10: the chance that the prospect claims the Site, as the ranking reads it (1 / the expected Size Rolls). */
    public static double claimChanceOf(SiteChoice c) { return c == null ? 1 : claimChance(c.tries()); }

    /**
     * FW-10b: the chance the prospect at {@code c} claims it, Bust included - the Site's own Size Roll from there ({@link ProspectOdds#chances}, 1
     * for one that cannot fail, our Claim 1); a laser hub (no Site) by the ranking's 1 / tries. The tries alone read 1 for one Size Roll, so a
     * Site that may go Bust read as sure (g84 P0 Y66: Helene, Bust in Y74, no expected-ETA choice made).
     */
    public static double claimChanceOf(GameState g, int me, SiteChoice c) {
        if (c == null) return 1;
        GameMap.Node n = GameData.get().map.node(c.node());
        Site st = g.sites.get(c.node());
        if (st != null && st.claim != null && st.claim == me) return 1;
        if (n == null || !n.isSite()) return claimChance(c.tries());
        Double ch = ProspectOdds.chances(g, me, c.node(), List.of(c.node()), false).get(c.node());
        return ch == null ? claimChance(c.tries()) : Math.min(claimChance(c.tries()), ch);
    }

    /** FW-10c: the chance a prospect at Site {@code node} claims it ({@link #claimChanceOf(GameState, int, SiteChoice)} without the ranking's tries). */
    public static double claimChanceAt(GameState g, int me, String node) {
        if (node == null) return 1;
        GameMap.Node n = GameData.get().map.node(node);
        Site st = g.sites.get(node);
        if (st != null && st.claim != null && st.claim == me) return 1;
        if (n == null || !n.isSite()) return 1;
        Double ch = ProspectOdds.chances(g, me, node, List.of(node), false).get(node);
        return ch == null ? 1 : Math.min(1, ch);
    }

    private static double claimChance(double tries) { return tries <= 1e-9 ? 1 : Math.min(1, 1 / tries); }

    /**
     * The most a less wanted Site's rank loses: the wanted type's bonus, or the kit's Black-Side pull when larger (change 66: seed 37 of 2026-11-06,
     * P1's refinery made on its Black-Side at a D Factory; the pull raised the D Sites' want, but a penalty of wantedTypeBonus 1 never outranked a nearer C Site).
     */
    double rankBonus(GameState g, int me) { return rankBonus(g, me, null); }

    /**
     * The rank bonus among these candidates (null = any): only a pulled type that some candidate's Site has counts (RaygunClusterTest, 2026-11-07: the
     * refinery's pull to M, with no M Site in reach, scaled every penalty up fourfold and turned the laser from the Koronis cluster's 10 Sites to 5 near Vesta).
     */
    double rankBonus(GameState g, int me, java.util.Collection<String> nodes) {
        Set<String> types = null;
        if (nodes != null) {
            types = new HashSet<>();
            for (String node : nodes) for (String id : hubs.getOrDefault(node, List.of(node))) {
                GameMap.Node n = GameData.get().map.node(id);
                if (n != null && n.spec != null) types.add(n.spec);
            }
        }
        double pull = 0;
        for (Map.Entry<String, Double> e : FactoryKitGoal.blackTypePull(g, me, ctx, params.factoryNetwork.kitBlackTypeBonus).entrySet())
            if (types == null || types.contains(e.getKey())) pull = Math.max(pull, e.getValue());
        if (saturnAsked) { // change 113: a Saturn Site among the candidates ranks the others down by up to RANK_BONUS
            boolean saturn = nodes == null;
            if (nodes != null) for (String node : nodes) for (String id : hubs.getOrDefault(node, List.of(node))) if (SaturnFactoriesGoal.SITES.contains(id)) saturn = true;
            if (saturn) pull = Math.max(pull, SaturnFactoriesGoal.RANK_BONUS);
        }
        return Math.max(typeBonus(g, me, wantedType(g, me)), pull) * firstSiteShare(g, me);
    }

    /**
     * OT-05 (opening-tempo): {@code opening.firstSiteTypeShare} while we own no Factory, else 1 - the first Factory goes to the near, sure Site.
     * The wanted type's bonus ({@code blackSideTypeBonus} 4 VP for the type plan's type) is 20 Turns in the Site rank: m1-s47360 P0 and
     * m1-s60918 P0 flew their first kit to Rhea (V, 6 Turns out), m1-s95390 P0 to Mimas (S, 5 Turns), m1-s60918 P1 to Callisto (V, 6 Turns,
     * 11 tanks) with Mars 2-3 Turns out; m2-s15077 P1 turned from Mars: Arsia Mons caves (Size 10, a Turn out) to Hertha and Lutetia (M, Size 3),
     * missed both Size Rolls and built its first Factory in Y49, 15 years after the kit's boost.
     */
    /**
     * OT-05: the first Factory's Size Roll in the Site rank - {@code turns(opening.firstMissTurns x (1 - the claim chance))} while we own no
     * Factory (0: off). A miss leaves the kit on a Busted Site far from the Bank: m2-s15077 P1 missed Hertha (Y37) and Lutetia (Y44), both Size 3,
     * refuelled four Turns between them and built in Y49; the a1 probe of seed 60918 P0 (the type's bonus alone lowered) flew to Comet Encke
     * (Size 1, 2 Turns out, no tanks to pay) in Y25, rolled a 4, refuelled Y31-Y35 and built on Mars in Y39.
     */
    double firstMiss(GameState g, int me, double chance) {
        double t = params.opening.firstMissTurns;
        return t > 0 && factories(g, me) == 0 ? cur.turns(t * Math.max(0, 1 - chance)) : 0;
    }

    /** OT-05: while we own no Factory and {@code opening.firstMissTurns} is on, a sure Site is never left for one with a Size Roll. */
    public boolean firstFactorySure(GameState g, int me) { return params.opening.firstMissTurns > 0 && factories(g, me) == 0; }

    public double firstSiteShare(GameState g, int me) {
        double s = params.opening.firstSiteTypeShare;
        return s < 1 && factories(g, me) == 0 ? Math.max(0, s) : 1;
    }

    /** The wanted type's bonus: {@code blackSideTypeBonus} for the type of a Black-Side upgrade ({@link GoodRocketGoal#blackUpgradeType}), else {@code wantedTypeBonus}. */
    private double typeBonus(GameState g, int me, String type) {
        if (type != null && type.equals(gwTypeAsked)) return params.factoryNetwork.blackSideTypeBonus; // change 160: the GW's type pulls as a Black-Side upgrade
        // Change 313: the type plan's type pulls as a Black-Side upgrade too - it is chosen by what that Factory makes on Black-Sides (TypePlan)
        if (type != null && params.factoryNetwork.typePlan && ctx != null && type.equals(planType(g, me))) return params.factoryNetwork.blackSideTypeBonus;
        return type != null && type.equals(blackUpgradeType(g, me)) ? params.factoryNetwork.blackSideTypeBonus : params.factoryNetwork.wantedTypeBonus;
    }

    /** The rocket goal's {@link GoodRocketGoal#blackUpgradeType}, or null. */
    private String blackUpgradeType(GameState g, int me) {
        if (ctx != null) for (Goal goal : ctx.goals()) if (goal instanceof GoodRocketGoal rg && rg.params().isEmpty()) return rg.blackUpgradeType(g, me);
        return null;
    }

    /** The nearest Sites this ship can fly the kit to, priced: see the class comment. */
    private List<SiteChoice> priceShip(GameState g, int me, FactoryKitGoal.Kit kit, KitShip kitShip, Map<String, Double> want, int pending) {
        RocketKit.Ship ship = kitShip.ship();
        Player p = g.players.get(me);
        GameMap map = GameData.get().map;
        LeoCards leo = kitShip.leo();
        RoutePlan toLeo = leo == null ? null : leo.toLeo();
        int toLeoFuel = toLeo != null && ship.atBank() ? toLeo.fuelSpent : 0; // the fetch flies on one load of tanks
        int fuel = ship.atBank() ? RocketKit.stepsAfter(ship.fuelSteps(), ship.wetStep(), tankCap(p)) - toLeoFuel : ship.fuelSteps();
        Routes rt = RocketKit.routes(ctx, ship, ship.node(), fuel, g.cyclePos + (toLeo == null ? 0 : toLeo.turns));
        if (rt == null) return List.of();
        record Cand(String node, RoutePlan plan, ProspectOdds.Reading odds) {}
        List<CardInst> aboard = new ArrayList<>(rocketKitAtBank(g, me, ctx));
        for (GoodRocketGoal.Owned o : kit.cards()) aboard.add(o.card());
        RoutePrice price = RoutePrice.of(g, me, ctx, ship, params).with(aboard).withStake(kitStake()); // change 335
        List<Cand> cands = new ArrayList<>();
        boolean laser = raygun(kit);
        Set<String> ownClaims = new HashSet<>();
        ProspectOdds prospect = ProspectOdds.planned(g, me, kit, aboard);
        java.util.function.Predicate<GameMap.Node> byThrust = byThrust(ship);
        for (String node : rt.reachable()) {
            GameMap.Node n = map.node(node);
            if (n == null || (!n.isSite() && !(laser && map.raygunHubs().containsKey(node)))) continue;
            Site st = g.sites.get(node);
            boolean ownClaim = n.isSite() && st != null && st.claim != null && st.claim == me && !st.factory; // ours already: land and industrialize
            ProspectOdds.Reading odds = ownClaim ? ProspectOdds.ownClaim(n) : prospect.read(node, byThrust);
            boolean site = !ownClaim && n.isSite() && odds.targets().contains(node);
            boolean hub = laser && !ownClaim && isHub(g, me, node, odds.targets(), site) && odds.q() > 0; // the laser: Sites in reach, one of them to land on, from a Space that may need no landing
            if (!ownClaim && !hub && (!site || n.size >= ship.engine().net())) continue;
            boolean lands = n.isSite() && (ownClaim || site); // a hub that is a Site is prospected from its surface
            RoutePlan plan = null;
            for (RoutePlan c : rt.all(node)) { // the engine that lands has the thrust and keeps what the invariant asks (WNIOSKI 5); the way home is priced below
                if (lands && (ship.landing(c).net() <= n.size || c.fuelLeft < landingReserve(ship, c, n, prospect))) continue;
                if (!RocketKit.stopsSafely(g, me, ship, c, params)) continue; // change 120: no landing on the way below the liftoff reserve
                if (!GoalContext.legsOpen(c, g.cyclePos + (toLeo == null ? 0 : toLeo.turns))) continue; // change 162: no later leg over a gate its season shuts
                if (plan == null || price.order().compare(c, plan) < 0) plan = c;
            }
            if (plan == null) continue;
            cands.add(new Cand(node, plan, odds));
            if (ownClaim) ownClaims.add(node);
            if (hub) hubs.put(node, odds.targets()); else hubs.remove(node);
        }
        cands.removeIf(c -> wantOf(want, c.node()) <= 0);
        double stake = params.factoryNetwork.prospectStake;
        double topWant = cands.stream().mapToDouble(c -> wantOf(want, c.node()) * claimChance(ownClaims.contains(c.node()) ? 0 : c.odds().tries())).max().orElse(1), bonus = rankBonus(g, me, cands.stream().map(Cand::node).toList());
        cands.sort(Comparator.comparingInt((Cand c) -> claimFirst(g, me, c.node(), ownClaims.contains(c.node())) ? 0 : 1).thenComparingDouble(c -> cur.turns(price.turns(c.plan())) + c.odds().price(cur, stake) + wantPenalty(g, me, want, topWant, bonus, c.node(), claimChance(ownClaims.contains(c.node()) ? 0 : c.odds().tries()))
                + firstMiss(g, me, claimChance(ownClaims.contains(c.node()) ? 0 : c.odds().tries())))); // our Claims, then the rank, so a far cluster and a well-typed Site get priced
        int finao = Actions.finaoCost(g, p);
        int purse = p.aquas - params.economy.reserveAquas - pending - (leo != null && leo.recall() ? leo.aquas() : 0); // negative when even the boost is not paid for
        RocketKit.EngineInfo crewOnly = kitShip.crewAboard() ? RocketKit.crewOnly(g, me, ctx) : null;
        RocketKit.Ship homeShip = crewOnly != null ? new RocketKit.Ship("rocket", ship.node(), crewOnly.engine(), crewOnly.dry(), 0, 0, false) : ship;
        List<SiteChoice> out = new ArrayList<>();
        for (Cand c : cands) {
            if (out.size() >= params.factoryNetwork.candidates) break; // the hubs the fuel strands do not count
            GameMap.Node n = map.node(c.node());
            List<String> targets = hubs.get(c.node());
            ProspectOdds.Reading odds = c.odds();
            double base = leo != null && leo.recall() ? cur.aquas(leo.aquas()) + (leo.op() ? cur.turns(1) : 0) : 0;
            if (targets != null) { // the laser hub: the landing on the claimed Site a Turn more; the formula read again on the fuel left at the hub
                odds = prospect.read(c.node(), landingsFrom(g, ship, c.node(), c.plan(), prospect));
                if (odds.q() <= 0) continue; // a hub the ship cannot leave for its Claim is no hub
                base += cur.turns(1);
            }
            if (rivalNear(g, me, c.node())) base += cur.turns(1) * params.competition.weight;
            if (!kitShip.crewAboard()) base += cur.vp(params.factoryNetwork.crewBonus);
            int hazardMoney = finao * (c.plan().hazards + (toLeo == null ? 0 : toLeo.hazards));
            // With the way home in the tanks.
            Routes home = RocketKit.routesTo(ctx, homeShip, c.node(), c.plan().fuelLeft, g.cyclePos + c.plan().turns, StateOps.bankNode(p));
            RoutePlan back = home == null ? null : price.best(home, StateOps.bankNode(p));
            int stops = Math.min(1 << 20, RocketKit.stopsFuel(g, me, ship, c.plan(), params)); // change 135: the landings on the way keep their liftoff reserve with the tanks loaded
            int withBack = back == null ? -1 : tanksFor(p, ship, toLeoFuel + Math.max(stops, c.plan().fuelSpent + back.fuelSpent));
            // Without it: what the landing takes. A laser hub in open Space: the leg to its best target as well. Where the ship refuels (I6.2: wherever it can prospect, a Bust or not)
            // that is all, and the way home is one Operation of refuelling; elsewhere the liftoff reserve, and less than an even chance of a Claim to land on strands it.
            GameMap.Node landOn = targets != null ? map.node(odds.best()) : n;
            boolean refuels = prospect.needsNoReserve(landOn.id);
            int landing = targets != null && !n.isSite() ? hopFuel(g, ship, c.node(), c.plan(), landOn, prospect) : landingReserve(ship, c.plan(), landOn, prospect);
            int oneWay = !refuels && odds.pLand() < 0.5 - 1e-9 ? -1 : tanksFor(p, ship, toLeoFuel + Math.max(stops, c.plan().fuelSpent + Math.max(0, landing)));
            boolean mustLand = targets == null || n.isSite();
            if (mustLand && withBack >= 0 && !landsLoaded(ship, c.plan(), withBack, n.size)) withBack = -1;
            if (mustLand && oneWay >= 0 && !landsLoaded(ship, c.plan(), oneWay, n.size)) oneWay = -1;
            double priceBack = withBack < 0 ? Double.POSITIVE_INFINITY : base + cur.turns(price.turns(toLeo, c.plan(), back)) + shortOf(withBack + hazardMoney, purse);
            double priceOneWay = oneWay < 0 ? Double.POSITIVE_INFINITY : base + cur.turns(price.turns(toLeo, c.plan())) + shortOf(oneWay + hazardMoney, purse) + (refuels ? cur.turns(1) : cur.vp(params.factoryNetwork.noWayHome));
            if (Double.isInfinite(priceBack) && Double.isInfinite(priceOneWay)) continue;
            boolean returns = priceBack <= priceOneWay;
            double tries = ownClaims.contains(c.node()) ? 0 : odds.tries();
            out.add(new SiteChoice(c.node(), Math.min(priceBack, priceOneWay) + duplicatePenalty(g, me, landOn.id) + newTypeRisk(g, me, landOn.id, tries), c.plan(), returns ? back : null, returns ? withBack : oneWay, tries, odds.price(cur, stake), kitShip.crewAboard(), kitShip.cargo(), leo));
        }
        return out;
    }

    /** {@link #missPrice} of a Site choice, by its tries and its outbound route: a term of the rank only (the sort and the merge of the ships), never of the price. */
    double misses(SiteChoice c) { return missPrice(c.tries(), c.out()); }

    /**
     * Change 218 (opening-02): the expected misses of a Site's Size Rolls, each a trip like {@code plan} to another Site (a miss Busts this one):
     * {@code turns(factoryNetwork.missTrips x (tries - 1) x the plan's Turns)}; 0 for our Claim or a Site that cannot fail. The odds' term and the
     * stage price's Size Rolls (one Turn per try, as if on the spot) left a Size 1 Site 2 Turns out ahead of a sure one 5 Turns out: seed 92919 P1
     * prospected Mjolnir (Y29) and Nyx (Y43), both Size 1, both missed; its first Claim came in Y51 with the Rocket out since Y28. Only the rank:
     * in the price it made a finished kit dearer than an unfinished one (no Site term at stage 1; MadeKitTest.aSupportFromTheHandJoinsTheMadeKit).
     */

    double missPrice(double tries, RoutePlan plan) {
        return tries <= 1 || plan == null ? 0 : cur.turns(params.factoryNetwork.missTrips * (tries - 1) * Math.max(1, plan.turns));
    }

    /**
     * OT-17 ({@code opening.kitFinaoHold}): the kit's flight to its Site holds its tanks and FINAO in the purse - a hard ask, as the flight
     * after an unload has - so no boost for room in the Hand ({@code AquasLeaf.free}) leaves its next leg short (w2-s31844 P1 Y36-Y37).
     */
    private void holdKitFlight(List<Boost> out, GameState g, int me, Player p, Assessment a) {
        if (!params.opening.kitFinaoHold || a.site() == null || a.site().out() == null) return;
        int need = a.site().tanks() + a.site().out().hazards * Actions.finaoCost(g, p);
        if (need > 0) out.add(Asks.aquas(this, params, need + params.economy.reserveAquas, g.year, need + " Aquas of tanks and FINAO for the kit's flight"));
    }

    /** Heliocentric zones from one of our Factories of the same type at which a new Factory costs no {@link #duplicatePenalty} any more. */
    static final int DUPLICATE_ZONES = 3;

    /**
     * Change 102 (the user's rule of 2026-11-08): a Factory of a type we already own, priced {@code vp(factoryNetwork.duplicateTypePenalty)} more on
     * top of what the VP track says - in full in the same heliocentric zone as our Factory of that type, falling linearly with the zones between them,
     * none {@link #DUPLICATE_ZONES} zones away or more; the nearest such Factory counts.
     */
    double duplicatePenalty(GameState g, int me, String node) {
        GameMap map = GameData.get().map;
        GameMap.Node n = node == null ? null : map.node(node);
        if (n == null || n.spec == null || (params.factoryNetwork.duplicateTypePenalty <= 0 && params.factoryNetwork.fewTypesPenalty <= 0)) return 0;
        com.hf4all.game.data.Rules rules = GameData.get().rules;
        int z = rules.zoneIndex(map.zoneOf(node));
        double share = 0;
        for (String f : FreighterGoal.factories(g, me)) {
            if (!n.spec.equals(map.node(f).spec)) continue;
            int d = Math.abs(rules.zoneIndex(map.zoneOf(f)) - z);
            share = Math.max(share, Math.max(0, 1 - d / (double) DUPLICATE_ZONES));
        }
        double pen = params.factoryNetwork.duplicateTypePenalty * share;
        // OT-16 (the user's rule of 2026-11-19): a type we own costs fewTypesPenalty, whatever the zone, until our Factories have fewTypes types
        // (x2-s43147 P0: C C C V, "a very bad game" - the repeated Factories make no new Black-Sides)
        if (params.factoryNetwork.fewTypesPenalty > 0 && ownsFactory(g, me, n.spec) != null && ownedTypes(g, me) < params.factoryNetwork.fewTypes)
            pen = Math.max(pen, params.factoryNetwork.fewTypesPenalty);
        return cur.vp(pen);
    }

    /**
     * OT-18 ({@code factoryNetwork.fewTypesByChance}): a Site of a type we lack, while {@link #duplicatePenalty}'s fewTypesPenalty applies,
     * costs {@code (1 - p)} of that penalty, {@code p} the claim chance of its {@code tries} - its gain over a type we own is {@code p x} the
     * penalty (a sure Site the whole penalty, a comet at p 0.17 a sixth of it). 0 for our Claim or a Site that cannot fail.
     */
    double newTypeRisk(GameState g, int me, String node, double tries) {
        if (!params.factoryNetwork.fewTypesByChance || params.factoryNetwork.fewTypesPenalty <= 0 || tries <= 1 + 1e-9) return 0;
        GameMap.Node n = node == null ? null : GameData.get().map.node(node);
        if (n == null || n.spec == null || !TypePlan.TYPES.contains(n.spec) || ownsFactory(g, me, n.spec) != null || ownedTypes(g, me) >= params.factoryNetwork.fewTypes) return 0;
        return cur.vp(params.factoryNetwork.fewTypesPenalty) * (1 - claimChance(tries));
    }

    /** OT-16: the number of different spectral types of our Factories. */
    public static int ownedTypes(GameState g, int me) {
        int n = 0;
        for (String t : TypePlan.TYPES) if (ownsFactory(g, me, t) != null) n++;
        return n;
    }

    /**
     * The engine that lands on the end of {@code r} still beats Size {@code size} with {@code tanks} loaded at the Bank: the tanks can
     * cost a weight class the engine read on an almost empty ship does not show (seed 11 P0 Y27: net 11 at the Bank, 10 with its 10 tanks,
     * so Mars was out of reach after the first leg and the kit was written off).
     */
    private static boolean landsLoaded(RocketKit.Ship ship, RoutePlan r, int tanks, int size) {
        if (!ship.atBank() || tanks <= 0) return true;
        int read = ship.fuelSteps() > 0 ? ship.wetStep() : com.hf4all.game.engine.FuelTrack.massToStep(ship.wetMass() + 1);
        int loaded = com.hf4all.game.engine.FuelTrack.massToStep(Math.min(com.hf4all.game.engine.FuelTrack.MAX_MASS, ship.wetMass() + tanks));
        int change = com.hf4all.game.engine.FuelTrack.weightClass(loaded).mod() - com.hf4all.game.engine.FuelTrack.weightClass(read).mod();
        return ship.landing(r).net() + change > size;
    }

    /** The fuel the kit's ship keeps on landing at the end of {@code r} (the invariant, WNIOSKI 5): none where it refuels. */
    private int landingReserve(RocketKit.Ship ship, RoutePlan r, GameMap.Node n, ProspectOdds prospect) {
        return prospect.needsNoReserve(n.id) ? 0 : RocketKit.liftoffReserve(ship, r, n, params);
    }

    /** The tanks the ship needs for {@code steps} fuel steps, -1 when it cannot have them. */
    private int tanksFor(Player p, RocketKit.Ship ship, int steps) {
        if (steps <= ship.fuelSteps()) return 0;
        if (!ship.atBank()) return -1;
        int tanks = RocketKit.tanksFor(ship.dry(), ship.wetMass(), steps);
        return tanks > tankCap(p) ? -1 : tanks;
    }

    /**
     * The tanks a trip may load: {@code factoryNetwork.maxFuelTanks}, one and a half or twice that when the purse pays for them (bands, so the
     * route search is not redone with every Aqua). Seed 11 P0 Y35-Y72: 83 Aquas, every Site barred by the 15 steps of 12 tanks.
     */
    private int tankCap(Player p) {
        int cap = params.factoryNetwork.maxFuelTanks, purse = p.aquas - params.economy.reserveAquas;
        return purse >= 2 * cap ? 2 * cap : purse >= cap + cap / 2 ? cap + cap / 2 : cap;
    }

    /** The Aquas of the trip beyond the purse (the trip itself is in the route's price). */
    private double shortOf(int aquas, int purse) { return cur.fullAquas(Math.max(0, aquas - purse)); }

    /* ---------------------------------------------------------------- the site map (spec section 4) */

    /** The inner zones a Powersat beams into (the site map's {@code wPowersat} factor). */
    public static final Set<String> POWERSAT_ZONES = Set.of("mercury", "venus", "earth");

    /** The Sites the Powersat factor raises (the inner zones), for the Powersat goal. */
    public static List<String> powersatSites() {
        List<String> out = new ArrayList<>();
        for (GameMap.Node n : GameData.get().map.sites()) if (POWERSAT_ZONES.contains(n.z)) out.add(n.id);
        return out;
    }

    /** The zones beyond the belt: wanted only as the good rocket's reach grows. */
    static final Set<String> FAR = Set.of("jupiter", "saturn", "uranus", "neptune");

    /**
     * The site map {@code Site -> want} (spec section 4), memoised per plan: for every Site free for us (no rival Claim, not busted,
     * Luna only as the 1st Player), the product
     * <pre>
     *   wType[body] x wSpec[the Site's type] x (1 + wantedTypeBonus for the wanted type)
     *   x zone      far zones: wZone + (1 - wZone) x min(1, best net / goodRocket.targetNet), else 1
     *   x hydration with a robonaut of ours: 1 + wHydration (x2 operational) when the Site's water reaches its ISRU, else 1 / (1 + wHydration)
         *   x powersat  1 + wPowersat in the inner zones with the Powersat privilege, or when the Powersat goal asks (factory-network[powersat=yes])
     *   x push      1 + wPushSite on a push Site (its Factory gives the Powersat Ability) with a thruster of ours that can be pushed
     *   x kit type  1 + factoryNetwork.kitBlackTypeBonus per kit robonaut or refinery whose Black-Side a Factory of the Site's type (one we lack) makes,
     *               doubled for a Black-Side that needs no supports ({@link FactoryKitGoal#blackTypePull})
     *   x rivals    1 / (1 + wCompetition) with a rival's stack at or next to it
     * </pre>
     * sorted by want, highest first. The Size and our cards of the Site's type are the prospect's ({@link ProspectOdds}). The Kreutz Sungrazer
     * has the lowest want of all (change 171, the user's rule of 2026-11-10): a thousandth of the least wanted other Site; its rank pays
     * {@link #kreutzPenalty} on top.
     */
    public Map<String, Double> siteMap(GameState g, int me) { return siteMap(g, me, wantedType(g, me)); }

    /** The site map with {@code type} as the wanted type (null: none). */
    public Map<String, Double> siteMap(GameState g, int me, String type) { return siteMap(g, me, type, true); }

    /** {@link #siteMap(GameState, int, String)}; {@code dome} false: without DP-02's pull to a Bernal dome's Site (the plain want, {@link #priceSites}). */
    Map<String, Double> siteMap(GameState g, int me, String type, boolean dome) {
        Player p = g.players.get(me);
        Map<Object, Object> m = memo();
        StringBuilder others = new StringBuilder();
        for (Player q : g.players) if (q.idx != me) for (String k : StateOps.STACKS) if (q.stacks.get(k) != null) others.append(StateOps.stackNode(q, k)).append(',');
        // DP-02: the second Bernal's pull to a Site of a Bernal's dome reads the Bernal deck and the years left (dirtside.pathEnabled)
        DirtsideBernalGoal dirt = null;
        if (dome && params.dirtside.pathEnabled && params.dirtside.pathSiteWant > 0 && ctx != null) for (Goal goal : ctx.goals()) if (goal instanceof DirtsideBernalGoal d) dirt = d;
        Object mk = List.of("siteMap", me, String.valueOf(type) + "/" + gwTypeAsked, claimsSignature(g), List.copyOf(p.hand), com.hf4all.game.model.StateCopy.fingerprint(p.stacks).hashCode(), others.toString(), g.firstPlayer, String.valueOf(p.powersat), powersatAsked, saturnAsked, Sungrazer.factoryLasts(g),
                dirt == null ? "" : g.year + "/" + g.decks.getOrDefault("bernal", List.of()));
        if (m != null && m.containsKey(mk)) {
            @SuppressWarnings("unchecked") Map<String, Double> hit = (Map<String, Double>) m.get(mk);
            return hit;
        }
        BotParams.SiteMap w = params.siteMap;
        double bonus = typeBonus(g, me, type);
        // Change 336 (expansion-24): the type plan owns the type. Its score already holds the kit's Black-Side pull and each type's Site ease, so under
        // the plan the site map drops its own type weights (wSpec, the kit's pull) and keeps the wanted type's bonus. Seed 94458 (g114, round 36) P0:
        // T* M from Y20 to the end, yet V Sites ranked 8x an M Site's type weight (wSpec V 2 / M 0.5, kit pull V 4 / M 2 against the bonus 4): its
        // Factories were V, C, V, C, never M. For every wanted type alike, so the wanted type's Sites are always wanted more than under another type.
        boolean planOwns = params.factoryNetwork.typePlan && ctx != null;
        boolean pushEngine = GoodRocketGoal.owned(g, me).stream().anyMatch(o -> GoodRocketGoal.pushable(o.card()));
        Map<String, Double> kitPull = FactoryKitGoal.blackTypePull(g, me, ctx, params.factoryNetwork.kitBlackTypeBonus);
        GameMap map = GameData.get().map;
        List<CardInst> robos = RobonautGoal.robonauts(g, me, 99);
        String zoneHome = map.zoneOf(StateOps.bankNode(p));
        List<CardInst> sup = SupportChainGoal.ownedSupports(g, me);
        int bestIsru = 99;
        boolean operational = false;
        for (CardInst r : robos) {
            int isru = Cards.stats(r).isru == null ? 99 : Cards.stats(r).isru.r;
            boolean works = SupportChainGoal.missing(r, sup, zoneHome) == null;
            if (isru < bestIsru || (isru == bestIsru && works)) { bestIsru = isru; operational = works; }
        }
        int net = 0;
        if (ctx != null) for (Goal goal : ctx.goals()) if (goal instanceof GoodRocketGoal rg && rg.params().isEmpty()) net = rg.bestNet(g, me);
        Set<String> elevatorEnds = new HashSet<>();
        if (StateOps.hasModule(g, "m1")) {
            for (com.hf4all.game.data.Rules.Elevator e : com.hf4all.game.engine.Elevators.all()) {
                if (e.module() == null && !com.hf4all.game.engine.Elevators.built(g, e.id())) {
                    if (e.a() != null) elevatorEnds.add(e.a());
                    if (e.b() != null) elevatorEnds.add(e.b());
                }
            }
        }
        List<CardDb.Dome> neededPromoDomes = new ArrayList<>();
        if (StateOps.hasModule(g, "m1") || StateOps.hasModule(g, "m2")) {
            for (CardInst pc : PromotionsGoal.promotable(g, me)) {
                CardDb.Dome d = com.hf4all.game.engine.Promotion.domeOf(pc);
                if (d != null && PromotionsGoal.ownPlace(g, me, d) == null && PromotionsGoal.domeFactories(g, me, d).isEmpty()) {
                    neededPromoDomes.add(d);
                }
            }
        }
        List<Map.Entry<String, Double>> rows = new ArrayList<>();
        for (GameMap.Node n : map.sites()) {
            Site site = g.sites.get(n.id);
            if (site != null && (site.busted || (site.claim != null && site.claim != me))) continue;
            if (Operations.isLuna(n.id) && g.firstPlayer != me) continue;
            String body = n.name == null ? "" : n.name.split(":")[0].trim().toLowerCase(java.util.Locale.ROOT);
            double v = w.wType.getOrDefault(body, 1.0) * (n.spec == null || planOwns ? 1 : w.wSpec.getOrDefault(n.spec, 1.0)) * (type != null && type.equals(n.spec) ? 1 + bonus : 1);
            if (FAR.contains(n.z)) v *= w.wZone + (1 - w.wZone) * Math.min(1, net / (double) Math.max(1, params.goodRocket.targetNet));
            if (bestIsru < 99) v *= Operations.siteWater(g, p, n.id) >= bestIsru ? 1 + w.wHydration * (operational ? 2 : 1) : 1 / (1 + w.wHydration);
            if ((Boolean.TRUE.equals(p.powersat) || powersatAsked) && POWERSAT_ZONES.contains(n.z)) v *= 1 + w.wPowersat;
            if (pushEngine && n.push) v *= 1 + w.wPushSite;
            if (n.spec != null && !planOwns) v *= 1 + kitPull.getOrDefault(n.spec, 0.0);
            if (saturnAsked) v *= 1 + SaturnFactoriesGoal.siteBonus(g, me, n.id); // change 113
            if (dirt != null) v *= 1 + params.dirtside.pathSiteWant * DirtsidePath.siteShare(dirt, g, me, n, params); // DP-02
            else if (params.dirtside.value >= 8.0 && (gwTypeAsked == null || gwTypeAsked.equals(n.spec))) v *= 1 + DirtsideBernalGoal.siteAnchorageBonus(g, me, n);
            if (elevatorEnds.contains(n.id)) v *= 1.75;
            if (!neededPromoDomes.isEmpty() && neededPromoDomes.stream().anyMatch(d -> com.hf4all.game.engine.Promotion.colonyKind(d, n) != null)) v *= 2.5;
            if (rivalNear(g, me, n.id)) v /= 1 + w.wCompetition;
            rows.add(Map.entry(n.id, v));
        }
        String kreutz = Sungrazer.node(); // change 171: the lowest want of all - it melts its Factory and the ship there at each perihelion
        double least = rows.stream().filter(e -> !e.getKey().equals(kreutz)).mapToDouble(Map.Entry::getValue).filter(x -> x > 0).min().orElse(1);
        rows.replaceAll(e -> e.getKey().equals(kreutz) ? Map.entry(kreutz, least * 1e-3) : e);
        rows.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
        Map<String, Double> out = new java.util.LinkedHashMap<>();
        for (Map.Entry<String, Double> e : rows) out.put(e.getKey(), e.getValue());
        if (m != null) m.put(mk, out);
        return out;
    }

    /**
     * The production plan (spec section 5.3): per Factory of ours, the Hand cards it could ET-produce; an Engineer there makes one
     * extra a Turn, so {@code n} cards take {@code ceil(n / (1 + engineers))} Operations. Returns the Operations an Engineer more
     * would save per Factory.
     */
    public static Map<String, Integer> producePlan(GameState g, int me) {
        Map<String, Integer> out = new java.util.LinkedHashMap<>();
        if (g.current != me) return out;
        for (Operations.EtOpt o : Operations.etOptions(g)) {
            if (o.owner != null || o.cards.isEmpty()) continue;
            int n = o.cards.size(), e = ColonistUse.engineersAt(g, me, o.node);
            int saved = (int) (Math.ceil(n / (double) (1 + e)) - Math.ceil(n / (double) (2 + e)));
            if (saved > 0) out.put(o.node, saved);
        }
        return out;
    }

    /** A rival's stack at the Site or on a Space next to it (the competition feature). */
    private static boolean rivalNear(GameState g, int me, String node) {
        Set<String> near = new HashSet<>(GameData.get().map.adj(node));
        near.add(node);
        for (Player q : g.players) {
            if (q.idx == me) continue;
            for (String k : StateOps.STACKS) if (q.stacks.get(k) != null && near.contains(StateOps.stackNode(q, k))) return true;
        }
        return false;
    }

    /**
     * The craft that can carry the kit: the Rocket holding it away from the Bank, as it is; at the Bank (one Rocket: never while it is away
     * on another trip) the kit with the good rocket's kit on the map there and what the Rocket holds, with the Crew when it stands
     * there and without it when that flies. Empty when nothing flies. With the kit's cards lying in LEO ({@link #leoCards}) these are the
     * ships of their recall, none when the kit would not be whole in the Hand; the ships that fetch them are {@link #fetchShips}.
     */
    public static List<KitShip> kitShips(GameState g, int me, FactoryKitGoal.Kit kit, GoalContext ctx) {
        boolean rides = ctx == null || ctx.params() == null || ctx.params().factoryNetwork.colonistRides;
        CardInst rider = rides ? riderAtBank(g, me) : null;
        List<KitShip> without = kitShips(g, me, kit, ctx, null);
        if (rider == null) return without;
        List<KitShip> with = kitShips(g, me, kit, ctx, rider);
        if (with.isEmpty()) return without;
        // Change 190: a ship without the Colonist too, priced against its credit ({@link #riderCredit}): the crewless one when the Colonist's
        // mass moves the Dry Mass to another step of the Fuel Strip (else the routes are the same: one search, the ship with it), and any whose
        // like the Colonist's mass grounds. The crewless one only: a variant per ship cost g24 (seed 92919) 39% more route searches, same game.
        List<KitShip> out = new ArrayList<>(with);
        for (KitShip w : without) {
            KitShip like = with.stream().filter(x -> x.crewAboard() == w.crewAboard()).findFirst().orElse(null);
            if (like == null || (!w.crewAboard() && com.hf4all.game.engine.FuelTrack.massToStep(like.ship().dry()) != com.hf4all.game.engine.FuelTrack.massToStep(w.ship().dry()))) out.add(w);
        }
        return out;
    }

    /**
     * Change 190: what the Colonist riding with the kit from the Bank ({@link #riderAtBank}) saves on this trip, the credit of a kit ship
     * that carries it against one that leaves it home: an Industrialist's free industrialization and a Prospector's free prospect, one
     * Operation each (2C1b/c), a Miner's extra refuel on a refuelling Site half one (2C1a); an Engineer's ET cards are priced where it
     * works. 0 when the choice does not carry it.
     */
    double riderCredit(GameState g, int me, SiteChoice c) {
        CardInst rider = params.factoryNetwork.colonistRides ? riderAtBank(g, me) : null;
        if (rider == null || c.cargo() == null || !c.cargo().contains(rider.uid)) return 0;
        return switch (String.valueOf(Cards.stats(rider).profession)) {
            case "industrialist", "prospector" -> cur.turns(1);
            case "miner" -> cur.turns(0.5);
            default -> 0;
        };
    }

    /**
     * Change 186 (colonists-01): the Colonist that rides with the factory kit from the Bank - a Human Colonist of ours standing there (the Home
     * Bernal stack, or LEO with the Bank there), an Industrialist first (its free industrialization, 2C1c), then a Prospector (its free prospect,
     * 2C1b), then any (the Colony it founds on the new Factory, G3: the dome, its delegate and the exomigration's, and a fresh Colonist at
     * the Bank for the next kit, 2A6). In 29 loop games every seat kept its one Colonist on the Home Bernal for ~60 years (301 of 310
     * snapshots). Null when none stands at the Bank.
     */
    public static CardInst riderAtBank(GameState g, int me) {
        if (!StateOps.hasModule(g, "m2")) return null;
        Player p = g.players.get(me);
        String bank = StateOps.bankNode(p);
        CardInst best = null;
        int bestRank = Integer.MAX_VALUE;
        for (com.hf4all.game.engine.Colonists.Held h : com.hf4all.game.engine.Colonists.inPlay(p)) {
            if ("rocket".equals(h.key()) || !bank.equals(StateOps.stackNode(p, h.key())) || !com.hf4all.game.engine.Colonists.isHuman(g, h.card())) continue;
            String prof = Cards.stats(h.card()).profession;
            int rank = "industrialist".equals(prof) ? 0 : "prospector".equals(prof) ? 1 : 2;
            if (rank < bestRank) { bestRank = rank; best = h.card(); }
        }
        return best;
    }

    /** {@link #kitShips(GameState, int, FactoryKitGoal.Kit, GoalContext)} with {@code rider} (a Colonist at the Bank, or null) in the cargo. */
    private static List<KitShip> kitShips(GameState g, int me, FactoryKitGoal.Kit kit, GoalContext ctx, CardInst rider) {
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        String bank = StateOps.bankNode(p);
        if (r != null && !r.node.equals(bank)) {
            if (!kitAboard(g, me)) return List.of();
            RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
            return ship == null ? List.of() : List.of(new KitShip(ship, loc != null && "rocket".equals(loc.key()), Set.of()));
        }
        Map<Integer, CardInst> cards = new java.util.LinkedHashMap<>();
        if (r != null) for (CardInst c : r.cards) if (c.crew == null) cards.put(c.uid, c);
        for (GoodRocketGoal.Owned o : kit.cards()) cards.putIfAbsent(o.card().uid, o.card());
        for (CardInst c : rocketKitAtBank(g, me, ctx)) cards.putIfAbsent(c.uid, c);
        for (CardInst c : sharedRocketKit(g, me, kit, ctx)) cards.putIfAbsent(c.uid, c); // IP-01 (idle.kitShipShared)
        if (rider != null) cards.putIfAbsent(rider.uid, rider);
        List<CardInst> list = new ArrayList<>(cards.values());
        Set<Integer> cargo = new HashSet<>();
        for (CardInst c : list) if (c.uid != null) cargo.add(c.uid);
        com.hf4all.game.model.Fuel fuel = r == null ? null : r.fuel;
        List<Integer> lying = leoCards(g, me, kit);
        LeoCards recall = null;
        if (!lying.isEmpty()) {
            Integer aquas = FactoryKitGoal.recallQuote(g, me, kit, lying, ctx);
            if (aquas == null) return List.of();
            recall = LeoCards.recall(lying, aquas, !kit.inHand());
        }
        List<KitShip> out = shipsAtBank(g, me, ctx, list, cargo, recall);
        // Change 273 (expansion-11): the Rocket's whole load grounds the kit (F2a: Dry Mass over the limit, every engine refused) - the ship
        // flies lean: the kit, the good rocket's kit and the Colonists, the Rocket's other cards unloaded at the Bank first ({@link #leanExtras}).
        // Seed 26883 g70 P0 Y56-Y75: the Rocket home with its last trip's 8 cards, the type M kit and the good rocket's kit on the Home Bernal,
        // Dry Mass 25 over 23 - "the kit waits for a ship" 20 years; gw-tw's g66 P1 Y62-Y84 (B050) the same with the GW aboard, 30 over 23.
        if (out.isEmpty() && r != null && stowKey(g, me) != null) {
            Map<Integer, CardInst> lean = new java.util.LinkedHashMap<>();
            for (CardInst c : r.cards) if (c.crew == null && com.hf4all.game.engine.Colonists.isColonist(c)) lean.put(c.uid, c);
            for (GoodRocketGoal.Owned o : kit.cards()) lean.putIfAbsent(o.card().uid, o.card());
            for (CardInst c : rocketKitAtBank(g, me, ctx)) lean.putIfAbsent(c.uid, c);
            if (rider != null) lean.putIfAbsent(rider.uid, rider);
            if (lean.size() < list.size()) {
                List<CardInst> few = new ArrayList<>(lean.values());
                Set<Integer> fewCargo = new HashSet<>();
                for (CardInst c : few) if (c.uid != null) fewCargo.add(c.uid);
                out = shipsAtBank(g, me, ctx, few, fewCargo, recall);
            }
        }
        return out;
    }

    /** The kit ships at the Bank of these {@code cards}: with the Crew when it stands there, and without it. */
    private static List<KitShip> shipsAtBank(GameState g, int me, GoalContext ctx, List<CardInst> list, Set<Integer> cargo, LeoCards recall) {
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        String bank = StateOps.bankNode(p);
        com.hf4all.game.model.Fuel fuel = r == null ? null : r.fuel;
        List<KitShip> out = new ArrayList<>();
        if (loc != null && bank.equals(loc.node())) {
            RocketKit.Ship with = RocketKit.shipAt(bank, enginesOf(g, me, list, true, ctx), fuel, r == null ? 0 : r.isoFtsOr0());
            if (with != null) out.add(new KitShip(with.carrying(list), true, cargo, recall)); // change 232: no aerobrake with a Colonist that may not (2C4)
        }
        RocketKit.Ship without = RocketKit.shipAt(bank, enginesOf(g, me, list, false, ctx), fuel, r == null ? 0 : r.isoFtsOr0());
        if (without != null) out.add(new KitShip(without.carrying(list), false, cargo, recall));
        return out;
    }

    /**
     * Change 273: the stack at the Bank that takes the cards a lean kit ship leaves (a transfer, G1): the Home Bernal standing there, else
     * our LEO Stack with the Bank in LEO; null when none (the Rocket keeps its whole load).
     */
    static String stowKey(GameState g, int me) {
        Player p = g.players.get(me);
        String bank = StateOps.bankNode(p), home = BernalStack.homeKey(p);
        if (home != null && bank.equals(StateOps.stackNode(p, home))) return home;
        return p.stacks.leo != null && bank.equals(p.stacks.leo.node) ? "leo" : null;
    }

    /**
     * Change 273: the price of the unload still ahead of a lean kit ship, in Turns. The unload is a free action, but priced at 0 it gains the
     * network nothing (the flight after it is priced already) and the planner never takes it: gw-tw's g66 P1 from Y72, "fly the kit to Fortuna
     * (out 2 Turns)" Y73-Y84 with "unload 5 card(s)" at 0.000 every Turn, the Rocket never left the Bank.
     */
    static final double UNLOAD_TURNS = 0.5;

    /** The uids the kit ship of choice {@code s} flies with: its cargo and the kit's cards (the flight's assembly, {@link #boosts}). */
    private static Set<Integer> kitCargo(SiteChoice s, FactoryKitGoal.Kit kit) {
        Set<Integer> uids = new HashSet<>(s.cargo());
        for (GoodRocketGoal.Owned o : kit.cards()) if (o.card().uid != null) uids.add(o.card().uid);
        return uids;
    }

    /** Change 273: the uids of the cards in the Rocket at the Bank that the kit ship's cargo {@code uids} leaves there (none away from the Bank). */
    static List<Integer> leanExtras(GameState g, int me, Set<Integer> uids) {
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        List<Integer> out = new ArrayList<>();
        if (r == null || !r.node.equals(StateOps.bankNode(p)) || BernalStack.holdsCard(r)) return out;
        for (CardInst c : r.cards) {
            if (c.crew != null || c.uid == null || BernalStack.isBernalCard(c) || uids.contains(c.uid)) continue;
            out.add(c.uid);
        }
        return out;
    }

    /**
     * The uids of the kit's cards lying in LEO while the Bank stands elsewhere (2B3a): the transfer needs them on one Space, so no ship
     * at the Bank loads them. Seed 7 P1 of 2026-11-04: a robonaut boosted at Y7 for room in the Hand, the Bank moved at Y12; the kit counted
     * it, the Rocket flew without it, and the seat stood from Y36 to Y60 with 61 Aquas. Empty with the Bank in LEO or a kit aboard.
     */
    public static List<Integer> leoCards(GameState g, int me, FactoryKitGoal.Kit kit) {
        Player p = g.players.get(me);
        Stack leo = p.stacks.leo;
        if (leo == null || !kit.complete() || GameData.get().map.leo.equals(StateOps.bankNode(p)) || kitAboard(g, me)) return List.of();
        List<Integer> out = new ArrayList<>();
        for (GoodRocketGoal.Owned o : kit.cards())
            if (o.handIdx() < 0 && leo.cards.stream().anyMatch(c -> c.uid != null && c.uid.equals(o.card().uid))) out.add(o.card().uid);
        return out;
    }

    /**
     * The ships that fetch the kit's cards from LEO: the kit without them flies there, takes them aboard and flies on. From the Bank (with
     * the Crew and without it) on one load of tanks; a Rocket away, on its way there or standing there, as it is, when what it holds and
     * what lies there make the kit. Each ship is read at LEO with all the cards; none when nothing flies without them.
     */
    private List<KitShip> fetchShips(GameState g, int me, FactoryKitGoal.Kit kit) {
        List<Integer> lying = leoCards(g, me, kit);
        if (lying.isEmpty()) return List.of();
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        String bank = StateOps.bankNode(p), leo = GameData.get().map.leo;
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        List<CardInst> there = new ArrayList<>();
        for (CardInst c : p.stacks.leo.cards) if (c.uid != null && lying.contains(c.uid)) there.add(c);
        Map<Integer, CardInst> cards = new java.util.LinkedHashMap<>();
        if (r != null) for (CardInst c : r.cards) if (c.crew == null) cards.put(c.uid, c);
        if (r != null && !r.node.equals(bank)) {
            Stack whole = Stack.at(r.node); // not the kit as read now: with the cards moved it may prefer a like card left at the Bank
            whole.cards.addAll(r.cards);
            whole.cards.addAll(there);
            if (!kitIn(g, me, whole, r.node)) return List.of();
            RocketKit.Ship now = RocketKit.shipOf(g, me, "rocket", ctx);
            if (now == null) return List.of();
            RoutePlan toLeo = leo.equals(r.node) ? null : routeToLeo(g, me, now, r.node, now.fuelSteps(), cards.values());
            if (toLeo == null && !leo.equals(r.node)) return List.of();
            boolean crew = loc != null && "rocket".equals(loc.key());
            List<CardInst> all = new ArrayList<>(cards.values());
            all.addAll(there);
            RocketKit.Ship read = RocketKit.shipAt(leo, enginesOf(g, me, all, crew, ctx), r.fuel);
            if (read == null) return List.of();
            int steps = Math.max(0, read.fuelSteps() - (toLeo == null ? 0 : toLeo.fuelSpent));
            RocketKit.Ship at = new RocketKit.Ship(null, leo, read.engine(), read.dry(), steps, com.hf4all.game.engine.FuelTrack.massToStep(read.dry()) + steps, false, read.engines());
            return List.of(new KitShip(at, crew, cargoOf(all), LeoCards.fetch(lying, toLeo)));
        }
        for (GoodRocketGoal.Owned o : kit.cards()) if (!lying.contains(o.card().uid)) cards.putIfAbsent(o.card().uid, o.card());
        for (CardInst c : rocketKitAtBank(g, me, ctx)) cards.putIfAbsent(c.uid, c);
        List<CardInst> flying = new ArrayList<>(cards.values());
        List<CardInst> all = new ArrayList<>(flying);
        all.addAll(there);
        com.hf4all.game.model.Fuel fuel = r == null ? null : r.fuel;
        List<KitShip> out = new ArrayList<>();
        for (boolean crew : new boolean[] {true, false}) {
            if (crew && (loc == null || !bank.equals(loc.node()))) continue;
            RocketKit.Ship ship = RocketKit.shipAt(bank, enginesOf(g, me, flying, crew, ctx), fuel, r == null ? 0 : r.isoFtsOr0());
            if (ship == null) continue;
            RoutePlan toLeo = routeToLeo(g, me, ship, bank, RocketKit.stepsAfter(ship.fuelSteps(), ship.wetStep(), tankCap(p)), flying);
            RocketKit.Ship at = toLeo == null ? null : RocketKit.shipAt(leo, enginesOf(g, me, all, crew, ctx), fuel);
            if (at != null) out.add(new KitShip(at, crew, cargoOf(all), LeoCards.fetch(lying, toLeo)));
        }
        return out;
    }

    /** The cheapest route of {@code ship} to LEO ({@link RoutePrice}), null when none. */
    private RoutePlan routeToLeo(GameState g, int me, RocketKit.Ship ship, String from, int fuel, java.util.Collection<CardInst> cards) {
        Routes rt = RocketKit.routes(ctx, ship, from, fuel, g.cyclePos);
        return rt == null ? null : RoutePrice.of(g, me, ctx, ship, params).with(cards).best(rt, GameData.get().map.leo);
    }

    private static Set<Integer> cargoOf(List<CardInst> cards) {
        Set<Integer> out = new HashSet<>();
        for (CardInst c : cards) if (c.uid != null) out.add(c.uid);
        return out;
    }

    /** The thrust options of the hypothetical Rocket (memoised per plan). */
    private static List<RocketKit.EngineInfo> enginesOf(GameState g, int me, List<CardInst> cards, boolean crew, GoalContext ctx) {
        Object mk = List.of("kitEngines", me, com.hf4all.game.model.StateCopy.fingerprint(cards), crew, StateOps.bankNode(g.players.get(me)));
        Map<Object, Object> m = ctx == null ? null : ctx.memo();
        if (m != null && m.containsKey(mk)) {
            @SuppressWarnings("unchecked") List<RocketKit.EngineInfo> hit = (List<RocketKit.EngineInfo>) m.get(mk);
            return hit;
        }
        List<RocketKit.EngineInfo> out = RocketKit.fountainsHeavy(RocketKit.enginesOf(g, me, cards, crew), cards, ctx); // OT-20
        if (m != null) m.put(mk, out);
        return out;
    }

    /** The cards of the best kit made of the good rocket's cards on the map at the Bank, whatever better waits in the Hand (none while its best ship is the Crew's own engine). */
    private static List<CardInst> rocketKitAtBank(GameState g, int me, GoalContext ctx) {
        List<CardInst> out = new ArrayList<>();
        if (ctx == null) return out;
        Player p = g.players.get(me);
        String bank = StateOps.bankNode(p);
        for (Goal goal : ctx.goals()) {
            if (!(goal instanceof GoodRocketGoal rg) || !rg.params().isEmpty()) continue;
            GoodRocketGoal.Kit k = rg.bestKitOnMap(g, me);
            if (k == null || k.thrusterId() == null) return out;
            for (GoodRocketGoal.Owned o : k.cards()) {
                for (String key : StateOps.STACKS) {
                    Stack s = p.stacks.get(key);
                    if (s == null || !bank.equals(StateOps.stackNode(p, key))) continue;
                    for (CardInst c : s.cards) if (c.uid != null && c.uid.equals(o.card().uid)) out.add(c);
                }
            }
            return out;
        }
        return out;
    }

    /**
     * IP-01 ({@code idle.kitShipShared}): the cards at the Bank of the good rocket's best kit whose Hand cards are all the factory kit's - the
     * boost of the factory kit brings them up anyway, so its thruster on the Home Bernal flies the kit. The rocket kit's own boost is refused
     * as sharing the factory kit's card ({@code GoodRocketGoal.sharesFactoryKit}) and {@link #rocketKitAtBank} reads only a ship of the cards
     * at the Bank: with neither the kit waited for a ship that one boost makes (f1-s12230 P1 Y57-Y66, Pebble Bed Fission the reactor of both).
     * Empty when the switch is off, no such kit, or it needs a Hand card the factory kit leaves.
     */
    static List<CardInst> sharedRocketKit(GameState g, int me, FactoryKitGoal.Kit kit, GoalContext ctx) {
        if (ctx == null || ctx.params() == null || !ctx.params().idle.kitShipShared || kit == null) return List.of();
        Player p = g.players.get(me);
        Set<Integer> theirs = new HashSet<>();
        for (GoodRocketGoal.Owned o : kit.cards()) if (o.handIdx() >= 0) theirs.add(o.handIdx());
        if (theirs.isEmpty()) return List.of();
        String bank = StateOps.bankNode(p);
        for (Goal goal : ctx.goals()) {
            if (!(goal instanceof GoodRocketGoal rg) || !rg.params().isEmpty()) continue;
            GoodRocketGoal.Kit k = rg.bestKit(g, me, List.of());
            if (k == null || k.thrusterId() == null || !k.inHand() || k.handIdxs().isEmpty() || !theirs.containsAll(k.handIdxs())) return List.of();
            List<CardInst> out = new ArrayList<>();
            for (GoodRocketGoal.Owned o : k.cards()) {
                if (o.handIdx() >= 0) continue;
                for (String key : StateOps.STACKS) {
                    Stack s = p.stacks.get(key);
                    if (s == null || !bank.equals(StateOps.stackNode(p, key))) continue;
                    for (CardInst c : s.cards) if (c.uid != null && c.uid.equals(o.card().uid)) out.add(c);
                }
            }
            return out;
        }
        return List.of();
    }

    /* ---------------------------------------------------------------- the asks to the leaves */

    /**
     * Change 264 (HUB-07): the Hand card a refit of the Rocket's engine makes at a Factory of ours ({@link FactoryKitGoal#refitHeld}).
     * Change 282 (exp-06, EXP-06): and the Hand cards a complete kit (stage 2: only its boost is left) cannot do without
     * ({@link FactoryKitGoal#kitHeld}). Seed 71417 g57 P0 Y28: the type-S kit 1 Aqua short of its boost for 20; the research-barred sale took
     * its radiator (SS / NaK Pumped Loop) for a rocket research (cruise-engine +0.186 against the kit's -0.097), the kit went back to stage 1
     * and stood complete again only in Y33-Y34, 14 Aquas short; the first Factory came in Y44.
     */
    @Override public Set<String> reservedCards(GameState g, int me) {
        Set<String> refit = FactoryKitGoal.refitHeld(g, me, ctx);
        if (!active(g, me)) return refit;
        Set<String> kit = FactoryKitGoal.kitHeld(g, me, ctx);
        if (kit.isEmpty()) return refit;
        Set<String> out = new java.util.HashSet<>(refit);
        out.addAll(kit);
        return out;
    }

    @Override public Set<String> boostsTo() {
        return Set.of(RefuelLeaf.NAME, FactoryKitGoal.NAME, TransportGoal.NAME, WriteOffLeaf.NAME, ClaimLeaf.NAME, IndustrializeLeaf.NAME, EtProduceLeaf.NAME, FlightLeaf.NAME,
                RobonautGoal.NAME, GoodRocketGoal.NAME, AquasLeaf.NAME, GlitchRepairGoal.ID, BoostLeaf.NAME, TransferLeaf.NAME, CrewHomeGoal.ID, RescueLeaf.NAME);
    }

    /**
     * The dependency on the Glitch repair ({@link Glitches#boost}) and the asks of the stage (each the v2 proposal it replaces):
     * a refuel where the Rocket stands away from the Bank (a Site's fuel for the kit's flight); (1-2) the factory kit of
     * the wanted type ({@link FactoryKitGoal}), with its boost's money ({@code aquas[amount]}; not while the Home Bernal comes first);
     * (3) the write-off of the kit's cards with no Site for it, the kit's transport to the Site (assembled into the Rocket, with the Crew or
     * without it, and the tanks loaded at the Bank first, {@link TransportGoal}); (4) the Claim of the Site the Rocket stands on; (5) the
     * Factory there; a Rocket left away without the Crew home again, the Crew's and the next kit's only Rocket.
     */
    @Override public List<Boost> boosts(GameState g, int me, GoalContext c) {
        List<Boost> out = new ArrayList<>(Glitches.boost(g, me, this, params, "rocket"));
        if (g.current != me || g.move != null || g.pending != null) return out;
        Player p = g.players.get(me);
        Assessment a = assess(g, me);
        StateOps.CrewLoc cl = RocketKit.crew(g, me);
        Stack rocket = p.stacks.rocket;
        String rocketNode = rocket == null ? null : rocket.node;
        if (rocket != null && !StateOps.atBank(p, rocket.node)) out.add(Asks.refuel(this, params, "rocket", Map.of(), "a Site's fuel for the kit's flight"));
        switch (a.stage()) {
            case 1, 2 -> {
                String type = wantedType(g, me);
                out.add(Asks.factoryKit(this, params, type == null ? "any" : type, "the factory kit"));
                if (a.detail().startsWith(MADE)) { // change 98: the kit's ET productions are the kit goal's asks; no boost money, no trip home
                    MadeStep st = madeStep(g, me);
                    if (st != null && st.own()) { // the first of two Factories, or the kit aboard bettered: the kit goal asks nothing of it
                        String at = GameData.get().map.name(st.node());
                        String sname = GameData.get().cards.def(st.cards().get(0)).front().name;
                        if ("hand".equals(st.from())) // change 100: the support the made kit lacks, boosted into the Rocket at the Bank
                            out.add(Asks.to(this, params, BoostLeaf.NAME, BoostLeaf.args(st.cards(), BernalStack.hasHome(p) ? "home" : "leo", "rocket"), "boost " + sname + " into the Rocket for the made kit"));
                        else if (st.from() != null)
                            out.add(Asks.to(this, params, TransferLeaf.NAME, TransferLeaf.args(st.from(), "rocket", List.of(st.uid())), sname + " aboard the Rocket for the made kit"));
                        else if (st.route() == null) {
                            for (String id : st.cards())
                                out.add(Asks.to(this, params, EtProduceLeaf.NAME, Map.of("site", st.node(), "card", id, "into", "rocket"), "ET-produce " + Cards.sideStats(id, "b").name + " into the Rocket for the factory kit"));
                        } else if (!StateOps.hasMoved(g, "rocket")) { // the route on the fuel aboard; one after refuels is the refuel ask's first (change 107)
                            RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
                            if (ship != null && st.route().fuelSpent <= ship.fuelSteps()) out.add(Asks.flight(this, params, "rocket", st.node(), null, FlightLeaf.Plan.of(st.route(), CrewHomeGoal.tanks(g, me, ship, st.route()), null), "fly the Rocket to the Factory at " + at + " to make the factory kit"));
                        }
                    }
                    out.addAll(frontAsks(g, me));
                    break;
                }
                if (a.stage() == 2 && !homeFirst(g, me, ctx)) out.add(Asks.aquas(this, params, FactoryKitGoal.quote(g, me, a.kit(), 0, ctx), g.year, "the factory kit's boost"));
                if (a.site() != null && a.site().leo() != null && a.site().leo().recall() && p.aquas - params.economy.reserveAquas < a.site().leo().aquas()) // the recall itself is the kit goal's to ask
                    out.add(Asks.aquas(this, params, a.site().leo().aquas(), g.year, "the boost of the kit's cards recalled from LEO"));
                if (a.stage() == 2 && !rocketFree(g, me)) // the kit waits in the Hand: the transport brings the Rocket home first
                    out.add(Asks.transport(this, params, TransportGoal.args("kit", "rocket", StateOps.bankNode(p), null), null, "the factory kit waits for the Rocket"));
                out.addAll(frontAsks(g, me));
            }
            case 3 -> {
                if (a.detail().startsWith(COMES_HOME)) out.add(Asks.transport(this, params, TransportGoal.args("kit", "rocket", StateOps.bankNode(p), null), null, "the factory kit home: no Site from here"));
                else if (a.site() == null && !a.detail().startsWith(REFUELS) && rocket != null && FactoryKitGoal.kitIn(g, me, rocket, GameData.get().map.zoneOf(rocket.node)) != null) out.add(Asks.writeOff(this, params, "rocket", false, "no Site for the kit"));
                // Change 288 (economy-03, EXP-09): the boosted kit waiting for a ship keeps its next leg's tanks in the purse - a soft ask (priced, never a
                // block), the same maxFuelTanks the waiting price reads. Seed 83235 g78 P1 Y49-Y51: the Rocket off to Hygiea, the kit's 11 Aquas to Dione
                // asked for no more; a boost for room in the Hand took 5 and the second Bernal 10, and the kit waited years for the money.
                if (a.detail().startsWith(WAITS))
                    out.add(Asks.aquasSoft(this, params, params.factoryNetwork.maxFuelTanks + params.economy.reserveAquas, g.year, "the waiting kit's next leg (" + params.factoryNetwork.maxFuelTanks + " tanks)"));
                if (!rocketFree(g, me) && a.detail().startsWith(WAITS)) { // the rendezvous: the boosted kit waits at the Bank for the Rocket
                    out.add(Asks.transport(this, params, TransportGoal.args("kit", "rocket", StateOps.bankNode(p), null), null, "the factory kit waits for the Rocket at the Bank"));
                    if (kitWaited(g) > params.transport.maxWaitTurns && !rocketWayHome(g, me)) out.addAll(kitWriteOffs(g, me, a.kit()));
                }
                if (a.site() == null) break;
                LeoCards leo = a.site().leo();
                if (leo != null) out.add(Asks.factoryKit(this, params, wantedType(g, me) == null ? "any" : wantedType(g, me), "the factory kit's cards in LEO"));
                if (leo != null && leo.toLeo() == null) break; // the Rocket stands in LEO: the cards aboard, the kit goal's to ask
                if (StateOps.hasMoved(g, "rocket") || a.site().out() == null || (rocket != null && BernalStack.holdsCard(rocket))) {
                    // OT-17: after this Turn's leg the Operation still comes - each decision reads the asks afresh, and the hold of the
                    // flight ask below is gone once the Rocket has moved (w2-s31844 P1: the room boost after the Y36 leg)
                    if (a.site().out() != null && !(rocket != null && BernalStack.holdsCard(rocket))) holdKitFlight(out, g, me, p, a);
                    break;
                }
                Set<Integer> uids = new HashSet<>(a.site().cargo());
                for (GoodRocketGoal.Owned o : a.kit().cards()) if (o.card().uid != null) uids.add(o.card().uid);
                boolean leaveCrew = !a.site().crewAboard();
                if (leo != null) { // the cheaper way to the kit's cards in LEO: the Rocket fetches them, with the tanks of the whole trip
                    FlightLeaf.Plan fetch = FlightLeaf.Plan.of(leo.toLeo(), a.site().tanks(), x -> x.uid != null && uids.contains(x.uid)).leaving(leaveCrew);
                    out.add(Asks.transport(this, params, TransportGoal.args("ship", "rocket", GameData.get().map.leo, null), TransportGoal.Plan.flight(fetch), "fetch the factory kit's cards from LEO"));
                    break;
                }
                List<Integer> extras = leanExtras(g, me, uids); // change 273: the lean ship leaves the Rocket's other cards at the Bank first
                String stow = extras.isEmpty() ? null : stowKey(g, me);
                if (stow != null) {
                    out.add(Asks.to(this, params, TransferLeaf.NAME, TransferLeaf.args("rocket", stow, extras), "unload " + extras.size() + " card(s) the kit ship leaves at the Bank"));
                    // the flight's tanks and FINAO held in the purse meanwhile: no transport is asked before the unload (economy, g70 Y61: a
                    // room-in-the-Hand boost took 8 of 12 Aquas, then "the leg needs 7 tanks, the Bank pays for 4")
                    int need = a.site().tanks() + a.site().out().hazards * Actions.finaoCost(g, p);
                    if (need > 0) out.add(Asks.aquas(this, params, need + params.economy.reserveAquas, g.year, need + " Aquas of tanks and FINAO for the kit's flight after the unload"));
                    break;
                }
                FlightLeaf.Plan plan = FlightLeaf.Plan.of(a.site().out(), a.site().tanks(), x -> x.uid != null && uids.contains(x.uid)).leaving(leaveCrew);
                out.add(Asks.transport(this, params, TransportGoal.args("kit", "rocket", a.site().node(), null), TransportGoal.Plan.flight(plan), "fly the factory kit to " + GameData.get().map.name(a.site().node()) + (leaveCrew ? " without the Crew" : "")));
                holdKitFlight(out, g, me, p, a); // OT-17
                // Change 186: the Colonist at the Bank is in the kit's cargo ({@link #riderAtBank}). The separate ask for the Industrialist's flight
                // (spec section 5.2) never flew it: the flight leaf takes the first plan it is given (the kit's, without it), and its transport read the
                // Rocket's arrival as the Industrialist's (572 such boosts in 29 loop games, the Industrialist never left the Home Bernal).
            }
            case 4 -> {
                Stack rk = g.players.get(me).stacks.rocket;
                FactoryKitGoal.Kit aboard = rk == null || rocketNode == null ? null : FactoryKitGoal.kitIn(g, me, rk, GameData.get().map.zoneOf(rocketNode));
                ProspectOdds.Reading odds = aboard == null ? null : hereNow(g, me, rk, aboard);
                if (aboard != null && hubNow(g, me, rk, aboard, odds))
                    out.add(Asks.claim(this, params, "rocket", biggest(odds.targets()), "prospect " + odds.targets().size() + " Sites from " + GameData.get().map.name(rocketNode) + " with the laser"));
                else if (rocketNode != null && GameData.get().map.isSite(rocketNode)) out.add(Asks.claim(this, params, "rocket", rocketNode, "prospect " + GameData.get().map.name(rocketNode) + " for the Factory"));
            }
            case 5 -> {
                if (rocketNode != null) out.add(Asks.industrialize(this, params, rocketNode, "industrialize " + GameData.get().map.name(rocketNode)));
            }
            default -> { }
        }
        if (a.stage() <= 1) out.addAll(rocketHome(g, me, cl));
        // Change 237: the dead Rocket holds the slot the boosted kit waits for: the network asks its write-off (the stuck-ship goal's same
        // write-off[stack=rocket]), or the planner counts only the write-off's losses to the rocket goals, never the network's gain.
        else if (deadView(g, me) != null) {
            String park = StuckShipGoal.gwParkSlot(g, me, ctx); // change 238: the GW Rocket is parked (stuck-ship's same outpost ask)
            out.add(park != null ? Asks.to(this, params, RescueLeaf.NAME, StuckShipGoal.gwParkArgs(park), "the dead GW Rocket holds the Rocket slot the kit waits for: park it as " + park)
                    : Asks.writeOff(this, params, "rocket", true, "the dead Rocket holds the Rocket slot the kit waits for"));
        }
        out.addAll(engineerAsks(g, me));
        // The standing good rocket: for the trips (stages 1-3); with the kit on its Site the network needs the Claim and the Factory, not a better ship
        // (2026-11-04: with the cruise part's water term a thruster research outscored a 50% prospect of the kit standing on a Size-3 Site).
        if (a.stage() <= 3 && !rocketWaitsForKit(g, me, a)) out.add(Asks.to(this, params, GoodRocketGoal.NAME, Map.of(), "a better rocket for the network")); // OT-02: none while the first kit waits at home
        return out;
    }

    /**
     * A Rocket left away without the Crew and without a kit (it brought a kit to a Factory): home, or written off when it no longer flies; with
     * the Crew aboard and no kit, {@code crew-home} (change 169). A relief ship is the stuck-ship goal's.
     */
    private List<Boost> rocketHome(GameState g, int me, StateOps.CrewLoc crew) {
        Player p = g.players.get(me);
        Stack rocket = p.stacks.rocket;
        if (rocket == null || StateOps.bankNode(p).equals(rocket.node) || RocketKit.inOutpost(crew)) return List.of();
        // Change 162: the Crew aboard, no kit with it - the Crew home for the next kit. crew-home is created only by the boosts, and with the kit
        // short of cards (stage 1) no transport asked for it (seed 87247 g23 P1 Y43-Y56: the Crew's Rocket on our Factory at Karin A with a 1-Turn
        // way home and 23 fuel steps, "the kit waits in the Hand" for a ship for 14 years, 1 Factory all game).
        if (crew != null && "rocket".equals(crew.key()))
            return kitWithCrew(g, me) ? List.of() : List.of(Asks.to(this, params, CrewHomeGoal.ID, Map.of(), "the Crew home from " + GameData.get().map.name(rocket.node) + " for the next kit"));
        if (RocketKit.shipOf(g, me, "rocket", ctx) == null) return List.of(Asks.writeOff(this, params, "rocket", false, "the Rocket no longer flies"));
        return List.of(Asks.transport(this, params, TransportGoal.args("ship", "rocket", StateOps.bankNode(p), null), null, "the Rocket home from " + GameData.get().map.name(rocket.node)));
    }

    /**
     * The front Sites of the map ({@code factoryNetwork.targets} of them): one robonaut that prospects all of them (its ISRU at most
     * the driest one's hydration) and one ship that lands on all of them (net above the largest Size). One instance each: a
     * capability serving the whole front is asked once, so its research is not counted once per Site.
     */
    private List<Boost> frontAsks(GameState g, int me) {
        List<Boost> out = new ArrayList<>();
        int n = 0, isru = Integer.MAX_VALUE, net = 0;
        List<String> names = new ArrayList<>();
        for (String site : siteMap(g, me).keySet()) {
            if (n++ >= params.factoryNetwork.targets) break;
            isru = Math.min(isru, Math.max(1, Operations.siteWater(g, g.players.get(me), site)));
            net = Math.max(net, GameData.get().map.node(site).size + 1);
            names.add(GameData.get().map.name(site));
        }
        if (names.isEmpty()) return out;
        out.add(Asks.to(this, params, RobonautGoal.NAME, Map.of("isru", String.valueOf(isru)), "a robonaut for " + String.join(", ", names)));
        if (rocketWaitsForKit(g, me, assess(g, me))) return out; // OT-02: the first kit's cards before a better ship for the front
        out.add(Asks.to(this, params, GoodRocketGoal.NAME, Map.of("net", String.valueOf(net)), "a ship that lands on " + String.join(", ", names)));
        out.add(Asks.to(this, params, GoodRocketGoal.NAME, Map.of("fuel", String.valueOf(params.goodRocket.thriftyFuel)), "a thrifty engine for the trips to " + String.join(", ", names)));
        return out;
    }

    /** Is the Crew on the player's Bank node ({@link StateOps#bankNode}: the anchored Home Bernal, else LEO)? */
    public static boolean crewAtBankNode(GameState g, int me) {
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        return loc != null && StateOps.bankNode(g.players.get(me)).equals(loc.node());
    }

    /** The Rocket is free for a new trip: not on the map, or at the Bank node. One Rocket flies at a time. */
    public static boolean rocketFree(GameState g, int me) {
        Player p = g.players.get(me);
        return p.stacks.rocket == null || StateOps.bankNode(p).equals(p.stacks.rocket.node);
    }

    /** The kit aboard the Rocket away from the Bank (change 242: {@link #fits}). */
    static boolean kitOut(GameState g, int me) {
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        return r != null && !StateOps.atBank(p, r.node) && kitAboard(g, me);
    }

    /** Does the Rocket carry the factory kit (its pair Operational there), with the Crew or without it? */
    public static boolean kitAboard(GameState g, int me) {
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        return r != null && kitIn(g, me, r, r.node);
    }

    /**
     * The kit's pair in stack {@code s} standing at {@code node}: Operational there, or where it was boosted (the Bank's zone) - in transit
     * through the Neptune zone a Solar-Powered kit is dark (J3a) but still aboard. On a Site the Site's zone decides ({@link #assessNow}: the
     * prospect and the Factory need the pair Operational there).
     */
    static boolean kitIn(GameState g, int me, Stack s, String node) {
        GameMap map = GameData.get().map;
        if (FactoryKitGoal.kitIn(g, me, s, map.zoneOf(node)) != null) return true;
        String bank = map.zoneOf(StateOps.bankNode(g.players.get(me)));
        return bank != null && !bank.equals(map.zoneOf(node)) && FactoryKitGoal.kitIn(g, me, s, bank) != null;
    }

    /** Can a ship fly the kit now ({@link #kitShips})? */
    public static boolean kitFlies(GameState g, int me, FactoryKitGoal.Kit kit, GoalContext ctx) { return !kitShips(g, me, kit, ctx).isEmpty(); }

    /**
     * Does the Crew's Rocket carry the factory kit (its pair Operational there, {@link FactoryKitGoal#kitIn})? Then the kit flies with
     * the Crew wherever it stands - the rendezvous at the Bank is over (7 P1 Y30-Y37: after the first leg the transport waited for
     * the Crew to come home, with the Crew aboard).
     */
    public static boolean kitWithCrew(GameState g, int me) {
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        return loc != null && "rocket".equals(loc.key()) && kitIn(g, me, g.players.get(me).stacks.rocket, loc.node());
    }

    /** The year a boosted kit started to wait at the Bank for the Crew (real Turns only, {@link #realTurn}), or null. */
    private Integer kitWaitSince;

    /** Count the real Turns a boosted kit waits at the Bank with no ship (the transport's {@code maxWaitTurns}). */
    @Override public void realTurn(GameState g, int me) {
        if (params.factoryNetwork.typePlan && ctx != null) { // change 313: the plan's type moves on real Turns only
            String was = planKept;
            planKept = planType(g, me);
            if (!java.util.Objects.equals(was, planKept) && ctx.log() != null && g.sim == null)
                ctx.log().note(g, me, ID + ": type plan " + was + " -> " + planKept + " " + TypePlan.scores(g, me, ctx, params) + " |" + TypePlan.why(g, me, ctx, params));
        }
        boolean waits = active(g, me) && assess(g, me).detail().startsWith(WAITS);
        if (!waits) kitWaitSince = null;
        else if (kitWaitSince == null) kitWaitSince = g.year;
    }

    /** Real Turns (years) the kit has waited, 0 when it does not. */
    int kitWaited(GameState g) { return kitWaitSince == null ? 0 : g.year - kitWaitSince; }

    /**
     * Change 198: can the Rocket away come home - a route on the fuel aboard, or one after its refuels where it stands ({@link RocketKit#afterRefuels})?
     * While it can, the kit boosted at the Bank waits there for it: the write-off to the Hand would only throw its boost away (seed 37553 g28 P1
     * Y43-Y66: the Crew's Rocket on our Factory at #626 with a refuel and a 5-Turn way home, the kit's cards on the Home Bernal written off to the
     * Hand after 3 Turns in Y52 and Y64, boosted again "for room in the Hand" in Y55, Y59 and Y65; 1 Factory all game). Memoised per position.
     */
    boolean rocketWayHome(GameState g, int me) {
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        if (r == null || ctx == null) return false;
        if (StateOps.bankNode(p).equals(r.node)) return true;
        Map<Object, Object> m = memo();
        Object mk = List.of("rocketWayHome", me, RocketKit.stateKey(g, me), g.cyclePos);
        if (m != null && m.get(mk) instanceof Boolean b) return b;
        RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
        boolean out = false;
        if (ship != null) {
            GameState c = g.current == me ? g : com.hf4all.game.bot.Sim.asCurrent(g, me);
            out = RocketKit.returnHome(c, me, ctx, ship) != null || RocketKit.afterRefuels(c, me, ctx, ship, List.of(StateOps.bankNode(p))) != null
                    || CrewHomeGoal.dropped(c, me, ctx, params) != null; // change 167: the Crew alone, its cargo dropped, comes home too
        }
        if (m != null) m.put(mk, out);
        return out;
    }

    /** The write-off of the waiting kit's cards to the Hand (free decommissions), one ask per stack holding them. */
    private List<Boost> kitWriteOffs(GameState g, int me, FactoryKitGoal.Kit kit) {
        List<Boost> out = new ArrayList<>();
        Player p = g.players.get(me);
        Set<Integer> uids = new HashSet<>();
        if (kit != null) for (GoodRocketGoal.Owned o : kit.cards()) if (o.card().uid != null) uids.add(o.card().uid);
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null) continue;
            List<Integer> here = new ArrayList<>();
            Set<Integer> gw = GwRocketGoal.gwChain(s); // change 195: never the chain of an Operational GW/TW
            for (CardInst c : s.cards) if (c.uid != null && uids.contains(c.uid) && !gw.contains(c.uid)) here.add(c.uid);
            if (!here.isEmpty()) out.add(Asks.writeOffCards(this, params, k, here, "the kit waited " + kitWaited(g) + " Turns for a ship"));
        }
        return out;
    }

    /** An Industrialist of ours (its uid) on {@code node} not aboard the Rocket, or null. */
    static Integer industrialistAt(GameState g, int me, String node) {
        Player p = g.players.get(me);
        for (com.hf4all.game.engine.Colonists.Held h : com.hf4all.game.engine.Colonists.inPlay(p))
            if ("industrialist".equals(Cards.stats(h.card()).profession) && !"rocket".equals(h.key()) && node.equals(StateOps.stackNode(p, h.key()))) return h.card().uid;
        return null;
    }

    /**
     * Spec section 5.3: an Engineer of ours aboard the Rocket flies to the Factory whose planned cards it would speed up most, when
     * the Operations it saves outweigh the transport (a Turn of flight assumed).
     */
    private List<Boost> engineerAsks(GameState g, int me) {
        List<Boost> out = new ArrayList<>();
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        if (r == null || r.cards.stream().noneMatch(c -> com.hf4all.game.engine.Colonists.isColonist(c) && "engineer".equals(Cards.stats(c).profession))) return out;
        String best = null;
        int saved = 0;
        for (Map.Entry<String, Integer> e : producePlan(g, me).entrySet()) if (e.getValue() > saved && !e.getKey().equals(r.node)) { saved = e.getValue(); best = e.getKey(); }
        if (best != null && cur.turns(saved) > cur.turns(1))
            out.add(Asks.transport(this, params, TransportGoal.args("colonist:engineer", "rocket", best, null), null, "the Engineer to " + GameData.get().map.name(best) + " (" + saved + " Operations saved)"));
        return out;
    }

    /* ---------------------------------------------------------------- card values */

    /** A robonaut / refinery the planned kit counts on (or of a deck it misses) 30, a support 15, while the goal is active and the kit is not on the map (x {@code beforeHomeShare} before the Home Bernal). */
    @Override public double cardValue(GameState g, int me, String cardId) {
        if (Contracts.isContract(cardId) || !active(g, me)) return 0;
        String deck = GameData.get().cards.deckOf(cardId);
        if (!FactoryKitGoal.kitDeck(deck)) return 0;
        FactoryKitGoal.Kit kit = kit(g, me);
        if (kit.onMap()) return 0;
        boolean inKit = FactoryKitGoal.countsOn(kit, g, me, cardId);
        boolean wanted = kit.missing().contains(deck);
        // OT-03 (opening.sellForRoom, before our first Factory): a Hand card of a deck the kit still misses did not fill the gap - unless the
        // planned pair names it, it is spare (sold, not boosted for room at double cost). f1-s96047 P1 Y18-Y32: "missing [generator] (cycle a
        // useless top)", the cycled generators and their bonus supports counted as wanted and went up "for room" for 19 and 9 Aquas.
        if (wanted && params.opening.sellForRoom && factories(g, me) == 0 && g.players.get(me).hand.contains(cardId)
                && kit.cards().stream().noneMatch(o -> o.card().id.equals(cardId))) return 0;
        // Change 208: a Hand card a kit made at a Factory of ours takes (its Black-Side made into the Rocket) is the kit's too - with a whole kit on
        // its White-Sides in the Hand it counted nothing and the hand hygiene could sell the card that makes the kit needing no supports.
        if (!inKit && !wanted) for (FactoryKitGoal.EtKit e : FactoryKitGoal.etKits(g, me, ctx))
            for (GoodRocketGoal.Owned o : e.flips()) if (o.card().id.equals(cardId)) { inKit = true; break; }
        if (!inKit && !wanted) return 0;
        double value = "robonaut".equals(deck) || "refinery".equals(deck) ? 30 : 15;
        return homeFirst(g, me, ctx) ? value * params.factoryNetwork.beforeHomeShare : value;
    }
}
