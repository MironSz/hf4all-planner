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
import com.hf4all.game.bot.goals.leaf.ClaimLeaf;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.bot.goals.leaf.IndustrializeLeaf;
import com.hf4all.game.bot.goals.leaf.RefuelLeaf;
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
 *   atSite   the kit and the Crew stand on the chosen Site
 *   claimed  the Site is ours
 *   built    a Factory of ours stands
 * </pre>
 * A Crew stranded with the kit, or a kit with no Site in reach, counts every stage (the kit is written off). The cards, the
 * boost, the route, the tanks and the Size Rolls are priced by the capability goals and leaves this goal boosts.
 * <p>
 * <b>The price</b> ({@link Assessment#price}, the v2 distance) chooses the Site and the asks and is the log's reading: the shares
 * of the stages still ahead ({@link Currency}):
 * <ol>
 *   <li>the kit, an Operational robonaut + refinery pair with its supports (checked on a hypothetical stack with the Crew):
 *       {@code turns(1) + aquas(assumedCost)} per missing deck, the visible deck tops assumed taken first, {@code turns(1)}
 *       more when a visible top does not fit (the deck is cycled);</li>
 *   <li>the boost of the kit's Hand cards: {@code turns(1)} (to the Home Bernal when there is one, so the Crew and the kit meet
 *       there); its quote is taken from the purse the trip's money is checked against (stage 3), so boosting only moves Aquas
 *       from one use to the other;</li>
 *   <li>the Site: the best of the {@code factoryNetwork.candidates} nearest free Sites the kit can prospect (Hydration at least the
 *       robonaut's ISRU) and land on (Size below the kit ship's net thrust), from which the Crew alone can get home with the
 *       fuel left: {@code turns(out) + aquas(tanks + FINAO x Hazards + Aquas short) + turns(smallSizePenalty)} below
 *       {@code minSize} {@code + turns(competition.weight)}; the nearest candidates are priced and ranked by
 *       the price {@code + vp(wantedTypeBonus x (1 - want / the best want))};
 *       a Site of Size 2 or less only when the Crew alone still gets home from it, and none once one of our prospects Busted
 *       (re-targeting does not walk through the small Sites)
 *       with a rival's stack at or next to it; before the kit is on the map the Site is priced for the kit as it will be (its
 *       Hand cards and the deck tops assumed taken), {@link #FLIGHT_TURNS} Turns, {@code factoryNetwork.maxFuelTanks} tanks (and the Aquas short
 *       of them and the boost) and {@link #EST_TRIES} Size Rolls when no kit
 *       is known yet;</li>
 *   <li>the prospect: {@code turns(1) + turns(expected Size Rolls - 1)}, expected = 6 / Size (the Site choice ranks by it too);</li>
 *   <li>the industrialization: {@code turns(1)}, plus {@code factoryNetwork.cubePenalty} without a free cube.</li>
 * </ol>
 * Inactive while the Home Bernal goal is active (WNIOSKI 1: the Bernal first; it also keeps the Crew home in its stages 3-5),
 * without the Crew, without a free cube, and in the last {@code factoryNetwork.minYearsLeft} years.
 * Every stage still ahead adds {@code cubePenaltyPerMissing x max(0, 3 - free cubes)} to the price. {@code factoryNetwork.maxFactories}
 * Factories of any type owned = 0 (the wanted type is a bonus in the Site's price, not a condition); before that the goal opens again
 * for the next one, its distance and importance times {@code factoryNetwork.nextFactoryShare} per Factory. The supports aboard our flying Bernal count as Hand cards
 * (anchoring decommissions them to the Hand): anchoring does not move the distance.
 * Importance: {@code factoryNetwork.priority} x 1 while more than {@code fullYearsLeft} years are left, falling linearly to 0 at
 * {@code minYearsLeft}. Boosts (each a weighted edge, strengths in {@code dag.edges}): the factory kit of the wanted type, a robonaut
 * for the hydration of the front Site and a ship that lands there, the kit's money, the kit's transport (with an Industrialist
 * of ours at the Crew's Bank along), the Claim and the Factory on the Site, the Glitch repair; an Engineer's transport to a Factory
 * with cards to produce ({@link #producePlan}). The goal proposes nothing itself.
 */
public final class FactoryNetworkGoal implements Goal {

    public static final String ID = "factory-network";
    /** Turns of the flight to a Site assumed before the kit is on the map. */
    public static final int FLIGHT_TURNS = 4;
    /** Size Rolls a prospect is assumed to take before the Site is known. */
    public static final double EST_TRIES = 2;

    /** A Site for the Factory with its price, the routes (out with the kit, back with the Crew alone) and the tanks. */
    public record SiteChoice(String node, double score, RoutePlan out, RoutePlan back, int tanks, double tries) {}

    /** Where the goal stands: the stage (1-5, 0 done), the distance, a reading for the log, the kit and the Site. */
    public record Assessment(int stage, double price, String detail, FactoryKitGoal.Kit kit, SiteChoice site) {}

    /** The coarse stages of the distance, in order ({@code factoryNetwork.stageValue}). */
    public static final List<String> STAGES = List.of("kit", "money", "atSite", "claimed", "built");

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

    @Override public boolean active(GameState g, int me) {
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        if (loc == null || yearsLeft(g) < params.factoryNetwork.minYearsLeft) return false;
        if (Politics.cubesFree(g, me) <= 0) return false; // no cube free: freeing one (a delegate, a Factory) is not modelled yet
        Player p = g.players.get(me);
        boolean away = !StateOps.bankNode(p).equals(loc.node());
        if (!away && ctx != null) for (Goal goal : ctx.goals()) {
            // WNIOSKI 1: the Home Bernal first - its money and Operations are not shared with a factory kit while it is pursued.
            if (goal instanceof HomeBernalGoal hb && hb.active(g, me)) return false;
        }
        return true;
    }

    @Override public double importance(GameState g, int me) {
        BotParams.FactoryNetwork f = params.factoryNetwork;
        int left = yearsLeft(g);
        double t = left >= f.fullYearsLeft ? 1 : Math.max(0, (left - f.minYearsLeft) / (double) Math.max(1, f.fullYearsLeft - f.minYearsLeft));
        return f.priority * t * nextShare(g, me);
    }

    /** {@code factoryNetwork.nextFactoryShare} per Factory of ours: the worth of the next one against the first. */
    private double nextShare(GameState g, int me) { return Math.pow(params.factoryNetwork.nextFactoryShare, factories(g, me)); }

    /** Our Factories. */
    static int factories(GameState g, int me) {
        int n = 0;
        for (String id : StateOps.siteIds(g)) {
            Site s = g.sites.get(id);
            if (s != null && s.factory && s.claim != null && s.claim == me) n++;
        }
        return n;
    }

    /** A Factory built: the next one's whole distance opening is not a loss (the built stage scores the Factory). */
    @Override public double manualScore(GameState before, GameState after, MacroAction a, int me) {
        return factories(after, me) > factories(before, me) ? Math.min(10, Currency.capped(distance(after, me))) : 0;
    }

    /** The other strategic goals' wishes (BOT-KONCEPCJA-3, fragment 6): the Powersat factor, a Factory type; read from the boosts received. */
    private boolean powersatAsked;
    private String typeAsked;

    /** The boosts of the other strategic goals: {@code powersat=yes} (the Powersat goal), {@code type=X} (GW rocket, promotions). */
    @Override public void receive(GameState g, int me, List<Boost> boosts) {
        powersatAsked = false;
        typeAsked = null;
        for (Boost b : boosts) {
            if ("yes".equals(b.params().get("powersat"))) powersatAsked = true;
            if (b.params().get("type") != null && typeAsked == null) typeAsked = b.params().get("type");
        }
    }

    /** The spectral type wanted: the best thruster's Black-Side, else the most frequent Black-Side type of the cards the rocket goal values, else a type another goal asks for; null = any. */
    public String wantedType(GameState g, int me) {
        String own = ownWantedType(g, me);
        return own != null ? own : typeAsked;
    }

    private String ownWantedType(GameState g, int me) {
        if (ctx == null) return null;
        for (Goal goal : ctx.goals()) {
            if (!(goal instanceof GoodRocketGoal rg)) continue;
            String t = rg.wantedFactoryType(g, me);
            if (t != null) return t;
            Map<String, Integer> count = new java.util.HashMap<>();
            for (GoodRocketGoal.Owned o : GoodRocketGoal.owned(g, me)) {
                if (rg.cardValue(g, me, o.card().id) <= 0) continue;
                CardDb.CardDef def = GameData.get().cards.def(o.card().id);
                CardDb.CardSide black = def.b != null ? def.b : def.front();
                if (black.spec != null) count.merge(black.spec, 1, Integer::sum);
            }
            return count.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null);
        }
        return null;
    }

    /** A Factory of ours of type {@code type} (any when null), or null. */
    static String ownsFactory(GameState g, int me, String type) {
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

    /** The cubes this goal still plans to place: 1 while a Factory is pursued and not built, else 0. */
    public int plannedCubes(GameState g, int me) {
        if (!active(g, me)) return 0;
        return assess(g, me).stage() == 0 ? 0 : 1;
    }

    /** The coarse distance: {@code vp(stageValue)} summed over {@link #stagesLeft}. */
    @Override public double distance(GameState g, int me) {
        double d = 0;
        for (String stage : stagesLeft(g, me)) d += cur.vp(params.factoryNetwork.stage(stage));
        return d * nextShare(g, me);
    }

    /** The stages not yet done ({@link #STAGES}), read from the position's assessment. */
    public List<String> stagesLeft(GameState g, int me) {
        Assessment a = assess(g, me);
        if (a.detail().contains("(stranded") || a.detail().startsWith("no Site for the kit")) return a.stage() == 0 ? List.of() : STAGES;
        return switch (a.stage()) {
            case 0 -> List.of();
            case 5 -> List.of("built");
            case 4 -> List.of("claimed", "built");
            case 3 -> List.of("atSite", "claimed", "built");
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
        return "stage " + a.stage() + ": " + a.detail() + String.format(java.util.Locale.ROOT, " (price %.2f; distance %.2f, left %s)", a.price(), distance(g, me), stagesLeft(g, me));
    }

    /** The factory kit from the owned cards ({@link FactoryKitGoal#kit}). */
    public FactoryKitGoal.Kit kit(GameState g, int me) { return FactoryKitGoal.kit(g, me, ctx); }

    /* ---------------------------------------------------------------- the stages */


    private double cubeExtra(GameState g, int me, int stagesAhead) {
        return params.factoryNetwork.cubePenaltyPerMissing * Math.max(0, 3 - Politics.cubesFree(g, me)) * stagesAhead;
    }

    private double industrializeShare(GameState g, int me) { return cur.turns(1) + (Politics.cubesFree(g, me) <= 0 ? params.factoryNetwork.cubePenalty : 0); }

    private double prospectShare(double tries) { return cur.turns(1) + cur.turns(tries - 1); }

    /**
     * The position read stage by stage. While the Crew rides in our flying Bernal, the position is read as the Home Bernal goal
     * will leave it ({@link #anchoredView}): anchoring (or the flight home) does not move this distance (7 P2 Y8-Y10).
     */
    public Assessment assess(GameState g, int me) {
        Assessment a = assessNow(anchoredView(g, me), me);
        if (a.stage() >= 4) return a; // the kit at its Site: the prospect and the industrialization are the way on
        GameState home = strandedView(g, me);
        if (home == null) return a;
        // The Crew stranded with the kit: no better than the Crew at the Bank with the kit written off (its write-off is no loss here).
        Assessment b = assessNow(home, me);
        return b.price() > a.price() ? new Assessment(a.stage(), b.price(), a.detail() + " (stranded: priced as from the Bank)", a.kit(), a.site()) : a;
    }

    /**
     * When the Crew's Rocket stands away from the Bank with no way home: a copy where the Crew stands in LEO and the Rocket's
     * other cards are in the Hand (the Crew's and the kit's write-off), else null. Memoised per plan.
     */
    GameState strandedView(GameState g, int me) {
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        Player p = g.players.get(me);
        if (loc == null || !"rocket".equals(loc.key()) || StateOps.atBank(p, loc.node())) return null;
        Map<Object, Object> m = memo();
        Object mk = List.of("strandedView", RocketKit.stateKey(g, me), List.copyOf(p.hand));
        if (m != null && m.containsKey(mk)) { Object v = m.get(mk); return v instanceof GameState s ? s : null; }
        RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
        GameState out = null;
        if (ship == null || RocketKit.returnHome(g, me, ctx, ship) == null) {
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

    private Assessment assessNow(GameState g, int me) {
        Player p = g.players.get(me);
        String type = wantedType(g, me);
        String done = ownsFactory(g, me, null); // any type counts
        if (done != null && factories(g, me) >= params.factoryNetwork.maxFactories) return new Assessment(0, 0, "a Factory at " + GameData.get().map.name(done), null, null);
        GameMap map = GameData.get().map;
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        if (loc == null) return new Assessment(-1, cur.turns(params.planner.horizon), "no Crew", null, null);
        String typeText = type == null ? "any type" : "type " + type;
        // The kit aboard the Crew's Rocket on a Site.
        if ("rocket".equals(loc.key()) && map.isSite(loc.node())) {
            FactoryKitGoal.Kit aboard = FactoryKitGoal.kitIn(g, me, p.stacks.rocket, map.zoneOf(loc.node()));
            if (aboard != null) {
                Site site = g.sites.get(loc.node());
                if (site != null && site.claim != null && site.claim == me && !site.factory)
                    return new Assessment(5, industrializeShare(g, me) + cubeExtra(g, me, 1), "industrialize " + map.name(loc.node()), aboard, null);
                if (claimable(g, me, loc.node(), aboard.isru())) {
                    double tries = tries(loc.node());
                    return new Assessment(4, prospectShare(tries) + industrializeShare(g, me) + cubeExtra(g, me, 2), "prospect " + map.name(loc.node()), aboard, null);
                }
            }
        }
        FactoryKitGoal.Kit kit = kit(g, me);
        double estFlight = cur.turns(FLIGHT_TURNS) + cur.aquas(params.factoryNetwork.maxFuelTanks);
        double tail = prospectShare(EST_TRIES) + industrializeShare(g, me);
        if (kit.onMap()) {
            if (kitShip(g, me, kit) == null) // the Crew is away (another trip): the kit waits for it at the Bank
                return new Assessment(3, cur.turns(2) + estFlight + tail + cubeExtra(g, me, 3), "the kit waits for the Crew (" + typeText + ")", kit, null);
            SiteChoice s = bestSite(g, me, kit, type);
            if (s == null) { // no Site in reach: the kit is written off (decommissioned to the Hand) and boosted again
                double w = kitWriteOff(kit);
                return new Assessment(3, w + estFlight + tail + cubeExtra(g, me, 3), "no Site for the kit (" + typeText + "): write-off " + String.format(java.util.Locale.ROOT, "%.2f", w), kit, null);
            }
            return new Assessment(3, s.score() + prospectShare(s.tries()) + industrializeShare(g, me) + cubeExtra(g, me, 3),
                    "fly the kit to " + map.name(s.node()) + " (" + map.node(s.node()).spec + ", Size " + map.node(s.node()).size + ", " + typeText + ", out " + s.out().turns + " Turns, " + s.tanks() + " tanks)", kit, s);
        }
        // Before the kit is on the map: the Site priced with the kit as it will be (Hand and imagined deck tops) and the boost still
        // to pay counted in the trip's money (once: boosting then moves Aquas from one use to the other), else the estimate.
        int quote = FactoryKitGoal.quote(g, me, kit, kit.complete() ? 0 : FactoryKitGoal.CARD_COST * kit.missing().size(), ctx);
        double ahead = estFlight + tail + cur.aquas(Math.max(0, quote + params.factoryNetwork.maxFuelTanks + params.economy.reserveAquas - p.aquas));
        if (!kit.cards().isEmpty()) {
            SiteChoice s = bestSite(g, me, kit, type, quote);
            if (s != null) ahead = s.score() + prospectShare(s.tries()) + industrializeShare(g, me);
        }
        if (kit.complete()) {
            return new Assessment(2, cur.turns(1) + ahead + cubeExtra(g, me, 4),
                    "boost the kit " + FactoryKitGoal.names(kit) + " for " + quote + " (" + typeText + ")", kit, null);
        }
        double research = 0;
        for (int i = 0; i < kit.missing().size(); i++) research += cur.turns(1) + cur.aquas(params.research.assumedCost);
        if (kit.cycle()) research += cur.turns(1);
        return new Assessment(1, research + cur.turns(1) + ahead + cubeExtra(g, me, 5),
                "missing " + kit.missing() + (kit.cycle() ? " (cycle a useless top)" : "") + ", " + typeText, kit, null);
    }

    /** The kit given up and boosted again: {@code turns(2) + aquas(its boost cost)} (WriteOff without the Crew: it flies home). */
    private double kitWriteOff(FactoryKitGoal.Kit kit) {
        int mass = 0;
        for (GoodRocketGoal.Owned o : kit.cards()) mass += Cards.massOf(o.card());
        return cur.turns(2) + cur.aquas(mass);
    }

    private static double tries(String node) {
        int size = Math.max(1, GameData.get().map.node(node).size);
        return size >= 6 ? 1 : 6.0 / size;
    }

    /** A Site the kit can prospect: no Claim, not busted, Hydration at least the robonaut's ISRU; Luna only as the 1st Player. */
    private static boolean claimable(GameState g, int me, String node, int isru) {
        GameMap.Node n = GameData.get().map.node(node);
        if (n == null || !n.isSite()) return false;
        Site site = g.sites.get(node);
        if (site != null && (site.claim != null || site.busted)) return false;
        if (Operations.isLuna(node) && g.firstPlayer != me) return false;
        return Operations.siteWater(g, g.players.get(me), node) >= isru;
    }

    /* ---------------------------------------------------------------- the Site */

    /** Sites a stuck goal gave up (re-target). */
    private final java.util.Set<String> banned = new java.util.HashSet<>();

    /** Stuck: give up the chosen Site and price the next one. */
    @Override public boolean retarget(GameState g, int me, GoalContext ctx) {
        Assessment a = assess(g, me);
        if (a.site() == null) return false;
        banned.add(a.site().node());
        if (ctx != null) ctx.memo().clear();
        return true;
    }

    /**
     * The best Site for the kit from where it is: the {@code factoryNetwork.candidates} nearest prospectable Sites it can land on, each
     * with the Crew alone able to get home from there with the fuel left; ranked by the stage-3 price plus the expected tries.
     */
    public SiteChoice bestSite(GameState g, int me, FactoryKitGoal.Kit kit, String type) { return bestSite(g, me, kit, type, 0); }

    /** {@code pending}: Aquas the kit's boost still takes from the purse before the trip. */
    public SiteChoice bestSite(GameState g, int me, FactoryKitGoal.Kit kit, String type, int pending) {
        List<SiteChoice> all = new ArrayList<>(sites(g, me, kit, type, pending));
        all.removeIf(x -> banned.contains(x.node()));
        return all.isEmpty() ? null : all.get(0);
    }

    /** Every priced Site, best first. */
    public List<SiteChoice> sites(GameState g, int me, FactoryKitGoal.Kit kit, String type) { return sites(g, me, kit, type, 0); }

    /** Every priced Site, best first, with {@code pending} Aquas of the boost still to pay (memoised per plan). */
    public List<SiteChoice> sites(GameState g, int me, FactoryKitGoal.Kit kit, String type, int pending) {
        List<String> sig = new ArrayList<>();
        for (GoodRocketGoal.Owned o : kit.cards()) sig.add(o.card().id);
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        Stack rocket = g.players.get(me).stacks.rocket;
        StringBuilder others = new StringBuilder();
        for (Player q : g.players) if (q.idx != me) for (String k : StateOps.STACKS) if (q.stacks.get(k) != null) others.append(StateOps.stackNode(q, k)).append(',');
        Object mk = List.of("factorySites", me, sig, String.valueOf(loc), rocket == null ? "-" : Json.write(rocket.fuel), g.cyclePos, String.valueOf(type),
                g.players.get(me).aquas, pending, claimsSignature(g), others.toString());
        Map<Object, Object> m = memo();
        if (m != null && m.containsKey(mk)) {
            @SuppressWarnings("unchecked") List<SiteChoice> hit = (List<SiteChoice>) m.get(mk);
            return hit;
        }
        List<SiteChoice> out = priceSites(g, me, kit, type, pending);
        if (m != null) m.put(mk, out);
        return out;
    }

    private static String claimsSignature(GameState g) {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, Site> e : g.sites.entrySet()) if (e.getValue().claim != null || e.getValue().busted) b.append(e.getKey()).append(',');
        return b.toString();
    }

    private List<SiteChoice> priceSites(GameState g, int me, FactoryKitGoal.Kit kit, String type, int pending) {
        RocketKit.Ship ship = kitShip(g, me, kit);
        RocketKit.EngineInfo crewOnly = RocketKit.crewOnly(g, me, ctx);
        if (ship == null || crewOnly == null) return List.of();
        Player p = g.players.get(me);
        GameMap map = GameData.get().map;
        int fuel = ship.atBank() ? RocketKit.stepsAfter(ship.fuelSteps(), ship.wetStep(), params.factoryNetwork.maxFuelTanks) : ship.fuelSteps();
        Routes rt = RocketKit.routes(ctx, ship, ship.node(), fuel, g.cyclePos);
        if (rt == null) return List.of();
        int landingReserve = (int) Math.ceil(ship.engine().fuelCons() - 1e-9) * params.landing.minBurnsReserve;
        record Cand(String node, RoutePlan plan) {}
        List<Cand> cands = new ArrayList<>();
        boolean busted = bustedOnce(g, me);
        for (String node : rt.reachable()) {
            GameMap.Node n = map.node(node);
            if (n == null || !n.isSite() || !claimable(g, me, node, kit.isru()) || n.size >= ship.engine().net()) continue;
            if (busted && n.size <= SMALL_SIZE) continue; // a Bust taught us: no walk through the other small Sites
            RoutePlan plan = null;
            for (RoutePlan c : rt.all(node)) { // the landing keeps the liftoff reserve of the invariant (WNIOSKI 5); the way home is checked below
                if (c.fuelLeft < landingReserve) continue;
                if (plan == null || Routes.SAFEST_FASTEST.compare(c, plan) < 0) plan = c;
            }
            if (plan != null) cands.add(new Cand(node, plan));
        }
        Map<String, Double> want = siteMap(g, me, type);
        cands.removeIf(c -> want.getOrDefault(c.node(), 0.0) <= 0);
        cands.sort(Comparator.comparingInt((Cand c) -> c.plan().turns).thenComparingInt(c -> c.plan().hazards)); // the priced set does not depend on the wanted type
        int finao = Actions.finaoCost(g, p);
        int purse = p.aquas - params.economy.reserveAquas - pending; // negative when even the boost is not paid for
        RocketKit.Ship crewShip = new RocketKit.Ship("rocket", ship.node(), crewOnly.engine(), crewOnly.dry(), 0, 0, false);
        List<SiteChoice> out = new ArrayList<>();
        List<Cand> front = cands.subList(0, Math.min(cands.size(), params.factoryNetwork.candidates));
        double top = 1e-9;
        for (Cand c : front) top = Math.max(top, want.getOrDefault(c.node(), 0.0));
        for (Cand c : front) {
            Routes home = RocketKit.routes(ctx, crewShip, c.node(), c.plan().fuelLeft, g.cyclePos + c.plan().turns);
            if (home == null) continue;
            RoutePlan back = null;
            for (String node : List.of(StateOps.bankNode(p), map.leo)) {
                RoutePlan r = home.best(node);
                if (r != null && (back == null || Routes.SAFEST_FASTEST.compare(r, back) < 0)) back = r;
            }
            if (back == null) continue;
            int spent = c.plan().fuelSpent + back.fuelSpent;
            int tanks = 0;
            if (spent > ship.fuelSteps()) {
                if (!ship.atBank()) continue;
                tanks = RocketKit.tanksFor(ship.dry(), ship.wetMass(), spent);
                if (tanks > params.factoryNetwork.maxFuelTanks) continue;
            }
            int money = tanks + finao * c.plan().hazards;
            GameMap.Node n = map.node(c.node());
            double score = cur.turns(c.plan().turns) + cur.aquas(money + Math.max(0, money - purse));
            if (n.size < params.factoryNetwork.minSize) score += cur.turns(params.factoryNetwork.smallSizePenalty);
            if (rivalNear(g, me, c.node())) score += cur.turns(1) * params.competition.weight;
            double tries = tries(c.node());
            out.add(new SiteChoice(c.node(), score, c.plan(), back, tanks, tries));
        }
        // The choice: the price and the want - a less wanted Site ranks as if it cost up to vp(wantedTypeBonus) more (the price stays its own).
        double topWant = top;
        out.sort(Comparator.comparingDouble((SiteChoice c) -> c.score() + cur.turns(c.tries() - 1) + cur.vp(params.factoryNetwork.wantedTypeBonus * (1 - want.getOrDefault(c.node(), 0.0) / topWant))));
        return out;
    }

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
     *   wType[body] x (1 + wantedTypeBonus for the wanted type)
     *   x zone      far zones: wZone + (1 - wZone) x min(1, best net / goodRocket.targetNet), else 1
     *   x hydration with a robonaut of ours: 1 + wHydration (x2 operational) when the Site's water reaches its ISRU, else 1 / (1 + wHydration)
     *   x cards     1 + wCards x our cards whose Black-Side has the Site's type
     *   x powersat  1 + wPowersat in the inner zones with the Powersat privilege, or when the Powersat goal asks (factory-network[powersat=yes])
     *   x rivals    1 / (1 + wCompetition) with a rival's stack at or next to it
     *   x safety    wSafety for Size 2 or less
     * </pre>
     * sorted by want, highest first.
     */
    public Map<String, Double> siteMap(GameState g, int me) { return siteMap(g, me, wantedType(g, me)); }

    /** The site map with {@code type} as the wanted type (null: none). */
    public Map<String, Double> siteMap(GameState g, int me, String type) {
        Player p = g.players.get(me);
        Map<Object, Object> m = memo();
        StringBuilder others = new StringBuilder();
        for (Player q : g.players) if (q.idx != me) for (String k : StateOps.STACKS) if (q.stacks.get(k) != null) others.append(StateOps.stackNode(q, k)).append(',');
        Object mk = List.of("siteMap", me, String.valueOf(type), claimsSignature(g), List.copyOf(p.hand), Json.write(p.stacks).hashCode(), others.toString(), g.firstPlayer, String.valueOf(p.powersat), powersatAsked);
        if (m != null && m.containsKey(mk)) {
            @SuppressWarnings("unchecked") Map<String, Double> hit = (Map<String, Double>) m.get(mk);
            return hit;
        }
        BotParams.SiteMap w = params.siteMap;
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
        Map<String, Integer> specCards = new java.util.HashMap<>();
        List<String> ours = new ArrayList<>(p.hand);
        for (String k : StateOps.STACKS) { Stack st = p.stacks.get(k); if (st != null) for (CardInst c : st.cards) if (c.crew == null) ours.add(c.id); }
        for (String id : ours) {
            CardDb.CardDef def = GameData.get().cards.def(id);
            if (def != null && def.b != null && def.b.spec != null && !Contracts.isContract(id)) specCards.merge(def.b.spec, 1, Integer::sum);
        }
        List<Map.Entry<String, Double>> rows = new ArrayList<>();
        for (GameMap.Node n : map.sites()) {
            Site site = g.sites.get(n.id);
            if (site != null && (site.busted || (site.claim != null && site.claim != me))) continue;
            if (Operations.isLuna(n.id) && g.firstPlayer != me) continue;
            String body = n.name == null ? "" : n.name.split(":")[0].trim().toLowerCase(java.util.Locale.ROOT);
            double v = w.wType.getOrDefault(body, 1.0) * (type != null && type.equals(n.spec) ? 1 + params.factoryNetwork.wantedTypeBonus : 1);
            if (FAR.contains(n.z)) v *= w.wZone + (1 - w.wZone) * Math.min(1, net / (double) Math.max(1, params.goodRocket.targetNet));
            if (bestIsru < 99) v *= Operations.siteWater(g, p, n.id) >= bestIsru ? 1 + w.wHydration * (operational ? 2 : 1) : 1 / (1 + w.wHydration);
            v *= 1 + w.wCards * specCards.getOrDefault(n.spec, 0);
            if ((Boolean.TRUE.equals(p.powersat) || powersatAsked) && POWERSAT_ZONES.contains(n.z)) v *= 1 + w.wPowersat;
            if (rivalNear(g, me, n.id)) v /= 1 + w.wCompetition;
            if (n.size <= SMALL_SIZE) v *= w.wSafety;
            rows.add(Map.entry(n.id, v));
        }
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
    public Map<String, Integer> producePlan(GameState g, int me) {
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

    /** Sites of this Size or less are targets only with a sure way back, and none after a Bust. */
    static final int SMALL_SIZE = 2;

    /** Has a prospect of ours Busted a Site (a Site marked busted that our Human visited)? */
    static boolean bustedOnce(GameState g, int me) {
        for (Site s : g.sites.values()) if (s != null && s.busted && s.visited != null && s.visited.contains(me)) return true;
        return false;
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

    /** The craft that would carry the kit: the Crew's Rocket holding it, or the Rocket the Crew and the kit's cards make at the Bank. */
    private RocketKit.Ship kitShip(GameState g, int me, FactoryKitGoal.Kit kit) {
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        if (loc == null) return null;
        Player p = g.players.get(me);
        if ("rocket".equals(loc.key()) && FactoryKitGoal.kitIn(g, me, p.stacks.rocket, GameData.get().map.zoneOf(loc.node())) != null) return RocketKit.shipOf(g, me, "rocket", ctx);
        if (!StateOps.bankNode(p).equals(loc.node())) return null;
        List<CardInst> cards = new ArrayList<>();
        for (GoodRocketGoal.Owned o : kit.cards()) cards.add(o.card());
        Object mk = List.of("kitShip", me, Json.write(cards));
        Map<Object, Object> m = memo();
        RocketKit.EngineInfo e;
        if (m != null && m.containsKey(mk)) e = (RocketKit.EngineInfo) m.get(mk);
        else {
            e = RocketKit.bestEngineOf(g, me, cards);
            if (m != null) m.put(mk, e);
        }
        if (e == null) return null;
        return new RocketKit.Ship(null, loc.node(), e.engine(), e.dry(), 0, com.hf4all.game.engine.FuelTrack.massToStep(e.dry()), true);
    }

    /* ---------------------------------------------------------------- the asks to the leaves */

    @Override public Set<String> boostsTo() {
        return Set.of(RefuelLeaf.NAME, FactoryKitGoal.NAME, TransportGoal.NAME, WriteOffLeaf.NAME, ClaimLeaf.NAME, IndustrializeLeaf.NAME,
                RobonautGoal.NAME, GoodRocketGoal.NAME, AquasLeaf.NAME, GlitchRepairGoal.ID);
    }

    /**
     * The dependency on the Glitch repair ({@link Glitches#boost}) and the asks of the stage (each the v2 proposal it replaces):
     * a refuel where the Crew's Rocket stands away from the Bank (a Site's fuel for the kit's flight); (1-2) the factory kit of
     * the wanted type ({@link FactoryKitGoal}), with its boost's money ({@code aquas[amount]}); (3) the write-off of the kit's cards
     * with no Site for it, the kit's transport to the Site (assembled into the Crew's Rocket and the tanks loaded at the Bank
     * first, {@link TransportGoal}); (4) the Claim of the Site the Crew stands on; (5) the
     * Factory there.
     */
    @Override public List<Boost> boosts(GameState g, int me, GoalContext c) {
        List<Boost> out = new ArrayList<>(Glitches.boost(g, me, this, params, "rocket"));
        if (g.current != me || g.move != null || g.pending != null) return out;
        Player p = g.players.get(me);
        Assessment a = assess(g, me);
        StateOps.CrewLoc cl = RocketKit.crew(g, me);
        if (cl != null && "rocket".equals(cl.key()) && !StateOps.atBank(p, cl.node())) out.add(Asks.refuel(this, params, "rocket", Map.of(), "a Site's fuel for the kit's flight"));
        switch (a.stage()) {
            case 1, 2 -> {
                String type = wantedType(g, me);
                out.add(Asks.factoryKit(this, params, type == null ? "any" : type, "the factory kit"));
                if (a.stage() == 2) out.add(Asks.aquas(this, params, FactoryKitGoal.quote(g, me, a.kit(), 0, ctx), g.year, "the factory kit's boost"));
                if (a.stage() == 2 && !crewAtBankNode(g, me)) // the kit waits in the Hand: the transport brings the Crew home first
                    out.add(Asks.transport(this, params, TransportGoal.args("kit", "rocket", StateOps.bankNode(p), null), null, "the factory kit waits for the Crew"));
                out.addAll(frontAsks(g, me));
            }
            case 3 -> {
                if (a.site() == null && FactoryKitGoal.kitIn(g, me, p.stacks.rocket, GameData.get().map.zoneOf(cl.node())) != null) out.add(Asks.writeOff(this, params, "rocket", false, "no Site for the kit"));
                if (!crewAtBankNode(g, me) && a.detail().startsWith("the kit waits for the Crew")) { // the rendezvous: the boosted kit waits at the Bank for the Crew
                    out.add(Asks.transport(this, params, TransportGoal.args("kit", "rocket", StateOps.bankNode(p), null), null, "the factory kit waits for the Crew at the Bank"));
                    if (kitWaited(g) > params.transport.maxWaitTurns) out.addAll(kitWriteOffs(g, me, a.kit()));
                }
                if (a.site() == null || StateOps.hasMoved(g, "rocket") || a.site().out() == null) break;
                Set<Integer> uids = new HashSet<>();
                for (GoodRocketGoal.Owned o : a.kit().cards()) if (o.card().uid != null) uids.add(o.card().uid);
                FlightLeaf.Plan plan = FlightLeaf.Plan.of(a.site().out(), a.site().tanks(), x -> x.uid != null && uids.contains(x.uid));
                out.add(Asks.transport(this, params, TransportGoal.args("kit", "rocket", a.site().node(), null), TransportGoal.Plan.flight(plan), "fly the factory kit to " + GameData.get().map.name(a.site().node())));
                Integer ind = industrialistAt(g, me, cl.node());
                if (ind != null) { // spec section 5.2: the Industrialist along (its free industrialization)
                    FlightLeaf.Plan along = FlightLeaf.Plan.of(a.site().out(), a.site().tanks(), x -> x.uid != null && (uids.contains(x.uid) || ind.equals(x.uid)));
                    out.add(Asks.transport(this, params, TransportGoal.args("colonist:industrialist", "rocket", a.site().node(), null), TransportGoal.Plan.flight(along),
                            "fly the factory kit and the Industrialist to " + GameData.get().map.name(a.site().node())));
                }
            }
            case 4 -> {
                if (cl != null && GameData.get().map.isSite(cl.node())) out.add(Asks.claim(this, params, cl.key(), cl.node(), "prospect " + GameData.get().map.name(cl.node()) + " for the Factory"));
            }
            case 5 -> {
                if (cl != null) out.add(Asks.industrialize(this, params, cl.node(), "industrialize " + GameData.get().map.name(cl.node())));
            }
            default -> { }
        }
        out.addAll(engineerAsks(g, me));
        out.add(Asks.to(this, params, GoodRocketGoal.NAME, Map.of(), "a better rocket for the network")); // the standing good rocket (no longer listed)
        return out;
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
        out.add(Asks.to(this, params, GoodRocketGoal.NAME, Map.of("net", String.valueOf(net)), "a ship that lands on " + String.join(", ", names)));
        return out;
    }

    /** Is the Crew on the player's Bank node ({@link StateOps#bankNode}: the anchored Home Bernal, else LEO)? */
    public static boolean crewAtBankNode(GameState g, int me) {
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        return loc != null && StateOps.bankNode(g.players.get(me)).equals(loc.node());
    }

    /**
     * Does the Crew's Rocket carry the factory kit (its pair Operational there, {@link FactoryKitGoal#kitIn})? Then the kit flies with
     * the Crew wherever it stands - the rendezvous at the Bank is over (7 P1 Y30-Y37: after the first leg the transport waited for
     * the Crew to come home, with the Crew aboard).
     */
    public static boolean kitWithCrew(GameState g, int me) {
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        return loc != null && "rocket".equals(loc.key())
                && FactoryKitGoal.kitIn(g, me, g.players.get(me).stacks.rocket, GameData.get().map.zoneOf(loc.node())) != null;
    }

    /** The year a boosted kit started to wait at the Bank for the Crew (real Turns only, {@link #realTurn}), or null. */
    private Integer kitWaitSince;

    /** Count the real Turns a boosted kit waits at the Bank with the Crew away (the transport's {@code maxWaitTurns}). */
    @Override public void realTurn(GameState g, int me) {
        boolean waits = active(g, me) && assess(g, me).detail().startsWith("the kit waits for the Crew");
        if (!waits) kitWaitSince = null;
        else if (kitWaitSince == null) kitWaitSince = g.year;
    }

    /** Real Turns (years) the kit has waited, 0 when it does not. */
    int kitWaited(GameState g) { return kitWaitSince == null ? 0 : g.year - kitWaitSince; }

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
            for (CardInst c : s.cards) if (c.uid != null && uids.contains(c.uid)) here.add(c.uid);
            if (!here.isEmpty()) out.add(Asks.writeOffCards(this, params, k, here, "the kit waited " + kitWaited(g) + " Turns for the Crew"));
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

    /** A robonaut / refinery of the planned kit (or of a deck it misses) 30, a support 15, while the goal is active and the kit is not on the map. */
    @Override public double cardValue(GameState g, int me, String cardId) {
        if (Contracts.isContract(cardId) || !active(g, me)) return 0;
        String deck = GameData.get().cards.deckOf(cardId);
        if (!FactoryKitGoal.kitDeck(deck)) return 0;
        FactoryKitGoal.Kit kit = kit(g, me);
        if (kit.onMap() || assess(g, me).stage() == 0) return 0;
        boolean inKit = kit.cards().stream().anyMatch(o -> o.card().id.equals(cardId));
        boolean wanted = kit.missing().contains(deck);
        if (!inKit && !wanted) return 0;
        return "robonaut".equals(deck) || "refinery".equals(deck) ? 30 : 15;
    }
}
