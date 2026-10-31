package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.DecisionLog;
import com.hf4all.game.bot.Engines;
import com.hf4all.game.bot.Flight;
import com.hf4all.game.bot.GameOps;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.Routes;
import com.hf4all.game.bot.Sim;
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
import com.hf4all.game.model.SimHooks;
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
 * The first Factory under ET production (BOT-KONCEPCJA-2 section 1, WNIOSKI 3, 7, 13): a Factory of the spectral type we
 * need - the Black-Side of our best thruster ({@link RocketGoal#wantedFactoryType}) - or of any type (a refuel base). The
 * Factory's VP are not part of the decision. The distance sums the shares of the stages still ahead ({@link Currency}):
 * <ol>
 *   <li>the kit, an Operational robonaut + refinery pair with its supports (checked on a hypothetical stack with the Crew):
 *       {@code turns(1) + aquas(assumedCost)} per missing deck, the visible deck tops assumed taken first, {@code turns(1)}
 *       more when a visible top does not fit (the deck is cycled);</li>
 *   <li>the boost of the kit's Hand cards: {@code turns(1)} (to the Home Bernal when there is one, so the Crew and the kit meet
 *       there); its quote is taken from the purse the trip's money is checked against (stage 3), so boosting only moves Aquas
 *       from one use to the other;</li>
 *   <li>the Site: the best of the {@code factory.candidates} nearest free Sites the kit can prospect (Hydration at least the
 *       robonaut's ISRU) and land on (Size below the kit ship's net thrust), from which the Crew alone can get home with the
 *       fuel left: {@code turns(out) + aquas(tanks + FINAO x Hazards + Aquas short) + vp(wantedTypeBonus)} for another
 *       type than the wanted one {@code + turns(smallSizePenalty)} below {@code minSize} {@code + turns(competition.weight)};
 *       a Site of Size 2 or less only when the Crew alone still gets home from it, and none once one of our prospects Busted
 *       (re-targeting does not walk through the small Sites)
 *       with a rival's stack at or next to it; before the kit is on the map the Site is priced for the kit as it will be (its
 *       Hand cards and the deck tops assumed taken), {@link #FLIGHT_TURNS} Turns, {@code factory.maxFuelTanks} tanks (and the Aquas short
 *       of them and the boost) and {@link #EST_TRIES} Size Rolls when no kit
 *       is known yet;</li>
 *   <li>the prospect: {@code turns(1) + turns(expected Size Rolls - 1)}, expected = 6 / Size (the Site choice ranks by it too);</li>
 *   <li>the industrialization: {@code turns(1)}, plus {@code factory.cubePenalty} without a free cube.</li>
 * </ol>
 * Inactive while the Home Bernal goal is active (WNIOSKI 1: the Bernal first; it also keeps the Crew home in its stages 3-5),
 * without the Crew, without a free cube, and in the last {@code factory.minYearsLeft} years.
 * Every stage still ahead adds {@code cubePenaltyPerMissing x max(0, 3 - free cubes)}. A Factory of any type owned = 0 (the
 * wanted type is a bonus in the Site's price, not a condition). The supports aboard our flying Bernal count as Hand cards
 * (anchoring decommissions them to the Hand): anchoring does not move the distance.
 * Importance: {@code factory.priority} x 1 while more than {@code fullYearsLeft} years are left, falling linearly to 0 at
 * {@code minYearsLeft} (plus the boost of the rocket goal, added by the planner).
 */
public final class FactoryGoal implements Goal {

    public static final String ID = "first-factory";
    static final List<String> SUPPORTS = List.of("generator", "reactor", "radiator");
    /** Turns of the flight to a Site assumed before the kit is on the map. */
    public static final int FLIGHT_TURNS = 4;
    /** Size Rolls a prospect is assumed to take before the Site is known. */
    public static final double EST_TRIES = 2;
    /** Aquas a missing kit card is assumed to add to the boost. */
    public static final int CARD_COST = 3;

    /** The kit: its cards (as owned or imagined), whether it is complete, the decks still missing, a cycle needed, the robonaut's ISRU. */
    public record Kit(List<RocketGoal.Owned> cards, boolean complete, List<String> missing, boolean cycle, int isru) {
        boolean inHand() { return cards.stream().anyMatch(o -> o.handIdx() >= 0); }
        boolean onMap() { return complete && cards.stream().noneMatch(o -> o.handIdx() >= 0); }
    }

    /** A Site for the Factory with its price, the routes (out with the kit, back with the Crew alone) and the tanks. */
    public record SiteChoice(String node, double score, RoutePlan out, RoutePlan back, int tanks, double tries) {}

    /** Where the goal stands: the stage (1-5, 0 done), the distance, a reading for the log, the kit and the Site. */
    public record Assessment(int stage, double distance, String detail, Kit kit, SiteChoice site) {}

    private final BotParams params;
    private final Currency cur;
    private GoalContext ctx;

    public FactoryGoal(BotParams params) {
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
        if (loc == null || yearsLeft(g) < params.factory.minYearsLeft) return false;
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
        BotParams.Factory f = params.factory;
        int left = yearsLeft(g);
        double t = left >= f.fullYearsLeft ? 1 : Math.max(0, (left - f.minYearsLeft) / (double) Math.max(1, f.fullYearsLeft - f.minYearsLeft));
        return f.priority * t;
    }

    /** The spectral type wanted: the best thruster's Black-Side, else the most frequent Black-Side type of the cards the rocket goal values; null = any. */
    public String wantedType(GameState g, int me) {
        if (ctx == null) return null;
        for (Goal goal : ctx.goals()) {
            if (!(goal instanceof RocketGoal rg)) continue;
            String t = rg.wantedFactoryType(g, me);
            if (t != null) return t;
            Map<String, Integer> count = new java.util.HashMap<>();
            for (RocketGoal.Owned o : RocketGoal.owned(g, me)) {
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

    /** The Aquas the kit's boost waits for (stage 2), 0 otherwise. */
    @Override public int aquasShort(GameState g, int me) {
        if (!active(g, me)) return 0;
        Assessment a = assess(g, me);
        if (a.stage() != 2 || a.kit() == null) return 0;
        return Math.max(0, quote(g, me, a.kit(), 0) - g.players.get(me).aquas);
    }

    /** The cubes this goal still plans to place: 1 while a Factory is pursued and not built, else 0. */
    public int plannedCubes(GameState g, int me) {
        if (!active(g, me)) return 0;
        return assess(g, me).stage() == 0 ? 0 : 1;
    }

    @Override public double distance(GameState g, int me) { return raw(g, me) + Glitches.penalty(g, me, cur, params, "rocket"); }

    /** The dependency on the Glitch repair for the stacks this goal relies on ({@link Glitches#boost}). */
    @Override public List<Boost> boosts(GameState g, int me, GoalContext ctx) { return Glitches.boost(g, me, this, () -> importance(g, me), params, "rocket"); }

    /** The distance without the Glitch penalty of the stacks the goal relies on ({@link Glitches}). */
    double raw(GameState g, int me) { return assess(g, me).distance(); }

    @Override public String status(GameState g, int me) {
        Assessment a = assess(g, me);
        return "stage " + a.stage() + ": " + a.detail() + String.format(java.util.Locale.ROOT, " (distance %.2f)", a.distance());
    }

    /* ---------------------------------------------------------------- the kit */

    /** The robonauts, refineries and supports the player owns (Hand, the Rocket, LEO, an anchored Bernal's stack). */
    static List<RocketGoal.Owned> owned(GameState g, int me) {
        Player p = g.players.get(me);
        CardDb db = GameData.get().cards;
        List<RocketGoal.Owned> out = new ArrayList<>();
        for (int i = 0; i < p.hand.size(); i++) {
            String id = p.hand.get(i);
            if (Contracts.isContract(id)) continue;
            String deck = db.deckOf(id);
            if (kitDeck(deck)) out.add(new RocketGoal.Owned(CardInst.patent(id, "w", 700000 + i), i, deck));
        }
        int virtual = p.hand.size(); // the flying Bernal's supports: Hand cards to be (anchoring decommissions them to the Hand)
        for (String k : List.of(BernalStack.KALPANA, BernalStack.STANFORD)) {
            Stack s = p.stacks.get(k);
            if (s == null || BernalStack.isAnchored(s)) continue;
            for (CardInst c : s.cards) {
                if (c.crew != null || BernalStack.isBernalCard(c) || Contracts.isContractCard(c)) continue;
                String deck = db.deckOf(c.id);
                if (kitDeck(deck)) out.add(new RocketGoal.Owned(CardInst.patent(c.id, "w", 700000 + virtual), virtual++, deck));
            }
        }
        for (String k : List.of("rocket", "leo", BernalStack.KALPANA, BernalStack.STANFORD)) {
            Stack s = p.stacks.get(k);
            if (s == null || (BernalStack.isKey(k) && !BernalStack.isAnchored(s))) continue;
            for (CardInst c : s.cards) {
                if (c.crew != null || BernalStack.isBernalCard(c) || Contracts.isContractCard(c)) continue;
                String deck = db.deckOf(c.id);
                if (kitDeck(deck)) out.add(new RocketGoal.Owned(c, -1, deck));
            }
        }
        return out;
    }

    private static boolean kitDeck(String deck) { return "robonaut".equals(deck) || "refinery".equals(deck) || SUPPORTS.contains(deck); }

    /** The kit from the owned cards (the visible deck tops assumed taken when the kit is incomplete); memoised per plan. */
    public Kit kit(GameState g, int me) {
        List<RocketGoal.Owned> own = owned(g, me);
        List<String> sig = new ArrayList<>();
        for (RocketGoal.Owned o : own) sig.add(o.card().id + (o.handIdx() >= 0 ? "@h" + o.handIdx() : "@s" + o.card().uid));
        List<String> tops = new ArrayList<>();
        for (String d : List.of("robonaut", "refinery", "generator", "reactor", "radiator")) {
            List<String> deck = g.decks.get(d);
            tops.add(deck == null || deck.isEmpty() || !SimHooks.visible(g, deck.get(0)) ? "-" : deck.get(0));
        }
        Object mk = List.of("factoryKit", me, sig, tops);
        Map<Object, Object> m = memo();
        if (m != null && m.containsKey(mk)) return (Kit) m.get(mk);
        Kit k = planKit(g, me, own);
        if (m != null) m.put(mk, k);
        return k;
    }

    private Kit planKit(GameState g, int me, List<RocketGoal.Owned> own) {
        CardInst crew = RocketKit.crewCard(g.players.get(me));
        if (crew == null) return new Kit(List.of(), false, List.of("robonaut", "refinery"), false, 99);
        String zone = GameData.get().map.zoneOf(StateOps.bankNode(g.players.get(me)));
        Kit best = pair(crew, own, zone);
        if (best != null) return best;
        List<RocketGoal.Owned> h = new ArrayList<>(own);
        List<String> missing = new ArrayList<>();
        boolean cycle = false;
        for (int k = 0; k < 4; k++) {
            String d = missingDeck(crew, h, zone);
            if (!missing.isEmpty() && missing.get(missing.size() - 1).equals(d)) { cycle = missing.size() == 1; break; } // the top taken did not help
            missing.add(d);
            List<String> deck = g.decks.get(d);
            if (deck == null || deck.isEmpty() || !SimHooks.visible(g, deck.get(0))) break;
            String top = deck.get(0);
            if (h.stream().anyMatch(o -> o.card().id.equals(top))) break;
            h.add(new RocketGoal.Owned(CardInst.patent(top, "w", 710000 + k), 1000 + k, d));
            Kit kit = pair(crew, h, zone);
            if (kit != null) return new Kit(kit.cards(), false, missing, cycle, kit.isru());
        }
        return new Kit(List.of(), false, missing, cycle, 99);
    }

    /** The best Operational robonaut + refinery pair (lowest ISRU, then fewest cards), with the supports it needs; null when none. */
    private static Kit pair(CardInst crew, List<RocketGoal.Owned> own, String zone) {
        List<RocketGoal.Owned> robos = own.stream().filter(o -> "robonaut".equals(o.deck())).toList();
        List<RocketGoal.Owned> refs = own.stream().filter(o -> "refinery".equals(o.deck())).toList();
        List<RocketGoal.Owned> sups = own.stream().filter(o -> SUPPORTS.contains(o.deck())).toList();
        Kit best = null;
        for (RocketGoal.Owned r : robos) for (RocketGoal.Owned f : refs) {
            List<RocketGoal.Owned> kit = new ArrayList<>(List.of(r, f));
            kit.addAll(sups);
            if (!works(crew, kit, zone)) continue;
            for (RocketGoal.Owned s : sups) {
                List<RocketGoal.Owned> less = new ArrayList<>(kit);
                less.remove(s);
                if (works(crew, less, zone)) kit = less;
            }
            int isru = Cards.stats(r.card()).isru == null ? 99 : Cards.stats(r.card()).isru.r;
            Kit k = new Kit(kit, true, List.of(), false, isru);
            if (best == null || isru < best.isru() || (isru == best.isru() && kit.size() < best.cards().size())) best = k;
        }
        return best;
    }

    /** The robonaut (index 1 after the Crew) Operational and the refinery (index 2) supported, on a stack with the Crew. */
    private static boolean works(CardInst crew, List<RocketGoal.Owned> kit, String zone) {
        List<CardInst> cards = new ArrayList<>();
        cards.add(crew);
        for (RocketGoal.Owned o : kit) cards.add(o.card());
        Cards.Analysis an = Cards.analyze(cards, zone);
        if (!Cards.operational(an, 1) || !an.supported[2]) return false;
        // Industrialization as the engine sees it (Operations.forIndustrialization): a card with ab:noIndustrialize supports nothing then.
        List<CardInst> ind = new ArrayList<>();
        for (CardInst c : cards) {
            if (!Cards.stats(c).ab("noIndustrialize")) { ind.add(c); continue; }
            CardInst x = com.hf4all.game.util.Json.read(com.hf4all.game.util.Json.write(c), CardInst.class);
            x.nonOp = true;
            ind.add(x);
        }
        Cards.Analysis ai = Cards.analyze(ind, zone);
        return ai.supported[1] && ai.supported[2];
    }

    /**
     * The dry run before the boost: the Crew and the kit in a Rocket on a Site of ours (the Claim synthesized on a simulation
     * copy); true when {@code Operations.industrializeOptions} offers the industrialization there.
     */
    static boolean industrializes(GameState g, int me, Kit kit) {
        try {
            GameState c = com.hf4all.game.bot.Sim.asCurrent(g, me);
            Player p = c.players.get(me);
            String site = null;
            for (GameMap.Node n : GameData.get().map.sites()) { Site st = c.sites.get(n.id); if (st == null || (st.claim == null && !st.factory)) { site = n.id; break; } }
            if (site == null) return true;
            Site st = StateOps.site(c, site);
            st.claim = me;
            st.factory = false;
            Stack r = Stack.at(site);
            CardInst crew = RocketKit.crewCard(p);
            if (crew != null) r.cards.add(com.hf4all.game.util.Json.read(com.hf4all.game.util.Json.write(crew), CardInst.class));
            for (RocketGoal.Owned o : kit.cards()) r.cards.add(com.hf4all.game.util.Json.read(com.hf4all.game.util.Json.write(o.card()), CardInst.class));
            p.stacks.rocket = r;
            for (Operations.IndustrializeOpt o : Operations.industrializeOptions(c)) if (o.node.equals(site) && !o.robos.isEmpty() && !o.refs.isEmpty()) return true;
            return false;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** The deck the kit needs next: a robonaut, a refinery, or the support its pair lacks. */
    private static String missingDeck(CardInst crew, List<RocketGoal.Owned> own, String zone) {
        RocketGoal.Owned r = own.stream().filter(o -> "robonaut".equals(o.deck())).findFirst().orElse(null);
        if (r == null) return "robonaut";
        RocketGoal.Owned f = own.stream().filter(o -> "refinery".equals(o.deck())).findFirst().orElse(null);
        if (f == null) return "refinery";
        List<CardInst> cards = new ArrayList<>(List.of(crew, r.card(), f.card()));
        for (RocketGoal.Owned o : own) if (SUPPORTS.contains(o.deck())) cards.add(o.card());
        Cards.Analysis an = Cards.analyze(cards, zone);
        String why = (an.supported[1] ? "" : String.join(" ", an.reasons.get(1))) + " " + (an.supported[2] ? "" : String.join(" ", an.reasons.get(2)));
        if (why.contains("reactor")) return "reactor";
        if (why.contains("generator")) return "generator";
        if (an.supported[1] && an.supported[2]) return "radiator"; // supported but short of Therms
        return "generator";
    }

    /* ---------------------------------------------------------------- the stages */


    private double cubeExtra(GameState g, int me, int stagesAhead) {
        return params.factory.cubePenaltyPerMissing * Math.max(0, 3 - Politics.cubesFree(g, me)) * stagesAhead;
    }

    private double industrializeShare(GameState g, int me) { return cur.turns(1) + (Politics.cubesFree(g, me) <= 0 ? params.factory.cubePenalty : 0); }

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
        return b.distance() > a.distance() ? new Assessment(a.stage(), b.distance(), a.detail() + " (stranded: priced as from the Bank)", a.kit(), a.site()) : a;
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
        String done = ownsFactory(g, me, null); // any type completes the goal
        if (done != null) return new Assessment(0, 0, "a Factory at " + GameData.get().map.name(done), null, null);
        GameMap map = GameData.get().map;
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        if (loc == null) return new Assessment(-1, cur.turns(params.planner.horizon), "no Crew", null, null);
        String typeText = type == null ? "any type" : "type " + type;
        // The kit aboard the Crew's Rocket on a Site.
        if ("rocket".equals(loc.key()) && map.isSite(loc.node())) {
            Kit aboard = kitIn(g, me, p.stacks.rocket, map.zoneOf(loc.node()));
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
        Kit kit = kit(g, me);
        double estFlight = cur.turns(FLIGHT_TURNS) + cur.aquas(params.factory.maxFuelTanks);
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
        int quote = quote(g, me, kit, kit.complete() ? 0 : CARD_COST * kit.missing().size());
        double ahead = estFlight + tail + cur.aquas(Math.max(0, quote + params.factory.maxFuelTanks + params.economy.reserveAquas - p.aquas));
        if (!kit.cards().isEmpty()) {
            SiteChoice s = bestSite(g, me, kit, type, quote);
            if (s != null) ahead = s.score() + prospectShare(s.tries()) + industrializeShare(g, me);
        }
        if (kit.complete()) {
            return new Assessment(2, cur.turns(1) + ahead + cubeExtra(g, me, 4),
                    "boost the kit " + names(kit) + " for " + quote + " (" + typeText + ")", kit, null);
        }
        double research = 0;
        for (int i = 0; i < kit.missing().size(); i++) research += cur.turns(1) + cur.aquas(params.research.assumedCost);
        if (kit.cycle()) research += cur.turns(1);
        return new Assessment(1, research + cur.turns(1) + ahead + cubeExtra(g, me, 5),
                "missing " + kit.missing() + (kit.cycle() ? " (cycle a useless top)" : "") + ", " + typeText, kit, null);
    }

    /** The kit given up and boosted again: {@code turns(2) + aquas(its boost cost)} (WriteOff without the Crew: it flies home). */
    private double kitWriteOff(Kit kit) {
        int mass = 0;
        for (RocketGoal.Owned o : kit.cards()) mass += Cards.massOf(o.card());
        return cur.turns(2) + cur.aquas(mass);
    }

    private static String names(Kit kit) {
        List<String> out = new ArrayList<>();
        for (RocketGoal.Owned o : kit.cards()) out.add(GameData.get().cards.def(o.card().id).front().name);
        return out.toString();
    }

    private static double tries(String node) {
        int size = Math.max(1, GameData.get().map.node(node).size);
        return size >= 6 ? 1 : 6.0 / size;
    }

    /** The kit's pair Operational in this stack (with the Crew there), or null. */
    private static Kit kitIn(GameState g, int me, Stack s, String zone) {
        if (s == null) return null;
        CardDb db = GameData.get().cards;
        List<RocketGoal.Owned> own = new ArrayList<>();
        CardInst crew = null;
        for (CardInst c : s.cards) {
            if (c.crew != null) { crew = c; continue; }
            String deck = db.deckOf(c.id);
            if (kitDeck(deck)) own.add(new RocketGoal.Owned(c, -1, deck));
        }
        if (crew == null) crew = RocketKit.crewCard(g.players.get(me));
        return crew == null ? null : pair(crew, own, zone);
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

    /** What boosting the kit's Hand cards costs (to the Home Bernal when there is one), plus {@code extra}. */
    private int quote(GameState g, int me, Kit kit, int extra) {
        List<Integer> idxs = new ArrayList<>();
        for (RocketGoal.Owned o : kit.cards()) if (o.handIdx() >= 0 && o.handIdx() < g.players.get(me).hand.size()) idxs.add(o.handIdx());
        if (idxs.isEmpty()) return extra;
        boolean toHome = BernalStack.hasHome(g.players.get(me));
        Object mk = List.of("factoryQuote", me, idxs, List.copyOf(g.players.get(me).hand), toHome);
        Map<Object, Object> m = memo();
        if (m != null && m.containsKey(mk)) return (Integer) m.get(mk) + extra;
        int cost;
        try {
            GameState c = Sim.asCurrent(g, me);
            List<Operations.BoostItem> items = new ArrayList<>();
            for (int i : idxs) items.add(new Operations.BoostItem(i, null));
            cost = Operations.boostQuote(c, items, toHome, null);
        } catch (RuntimeException e) {
            cost = CARD_COST * idxs.size();
        }
        if (m != null) m.put(mk, cost);
        return cost + extra;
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
     * The best Site for the kit from where it is: the {@code factory.candidates} nearest prospectable Sites it can land on, each
     * with the Crew alone able to get home from there with the fuel left; ranked by the stage-3 price plus the expected tries.
     */
    public SiteChoice bestSite(GameState g, int me, Kit kit, String type) { return bestSite(g, me, kit, type, 0); }

    /** {@code pending}: Aquas the kit's boost still takes from the purse before the trip. */
    public SiteChoice bestSite(GameState g, int me, Kit kit, String type, int pending) {
        List<SiteChoice> all = new ArrayList<>(sites(g, me, kit, type, pending));
        all.removeIf(x -> banned.contains(x.node()));
        return all.isEmpty() ? null : all.get(0);
    }

    /** Every priced Site, best first. */
    public List<SiteChoice> sites(GameState g, int me, Kit kit, String type) { return sites(g, me, kit, type, 0); }

    /** Every priced Site, best first, with {@code pending} Aquas of the boost still to pay (memoised per plan). */
    public List<SiteChoice> sites(GameState g, int me, Kit kit, String type, int pending) {
        List<String> sig = new ArrayList<>();
        for (RocketGoal.Owned o : kit.cards()) sig.add(o.card().id);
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

    private List<SiteChoice> priceSites(GameState g, int me, Kit kit, String type, int pending) {
        RocketKit.Ship ship = kitShip(g, me, kit);
        RocketKit.EngineInfo crewOnly = RocketKit.crewOnly(g, me, ctx);
        if (ship == null || crewOnly == null) return List.of();
        Player p = g.players.get(me);
        GameMap map = GameData.get().map;
        int fuel = ship.atBank() ? RocketKit.stepsAfter(ship.fuelSteps(), ship.wetStep(), params.factory.maxFuelTanks) : ship.fuelSteps();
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
        cands.sort(Comparator.comparingInt((Cand c) -> c.plan().turns).thenComparingInt(c -> c.plan().hazards));
        int finao = Actions.finaoCost(g, p);
        int purse = p.aquas - params.economy.reserveAquas - pending; // negative when even the boost is not paid for
        RocketKit.Ship crewShip = new RocketKit.Ship("rocket", ship.node(), crewOnly.engine(), crewOnly.dry(), 0, 0, false);
        List<SiteChoice> out = new ArrayList<>();
        for (Cand c : cands.subList(0, Math.min(cands.size(), params.factory.candidates))) {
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
                if (tanks > params.factory.maxFuelTanks) continue;
            }
            int money = tanks + finao * c.plan().hazards;
            GameMap.Node n = map.node(c.node());
            double score = cur.turns(c.plan().turns) + cur.aquas(money + Math.max(0, money - purse));
            if (type != null && !type.equals(n.spec)) score += cur.vp(params.factory.wantedTypeBonus);
            if (n.size < params.factory.minSize) score += cur.turns(params.factory.smallSizePenalty);
            if (rivalNear(g, me, c.node())) score += cur.turns(1) * params.competition.weight;
            double tries = tries(c.node());
            out.add(new SiteChoice(c.node(), score, c.plan(), back, tanks, tries));
        }
        out.sort(Comparator.comparingDouble((SiteChoice s) -> s.score() + cur.turns(s.tries() - 1)));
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
    private RocketKit.Ship kitShip(GameState g, int me, Kit kit) {
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        if (loc == null) return null;
        Player p = g.players.get(me);
        if ("rocket".equals(loc.key()) && kitIn(g, me, p.stacks.rocket, GameData.get().map.zoneOf(loc.node())) != null) return RocketKit.shipOf(g, me, "rocket", ctx);
        if (!StateOps.bankNode(p).equals(loc.node())) return null;
        List<CardInst> cards = new ArrayList<>();
        for (RocketGoal.Owned o : kit.cards()) cards.add(o.card());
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

    /* ---------------------------------------------------------------- proposals */

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        if (g.current != me || g.move != null || g.pending != null) return out;
        Player p = g.players.get(me);
        boolean opFree = g.turn.op == null;
        Assessment a = assess(g, me);
        GameMap map = GameData.get().map;
        StateOps.CrewLoc cl = RocketKit.crew(g, me);
        if (cl != null && "rocket".equals(cl.key()) && !StateOps.atBank(p, cl.node())) out.addAll(RocketKit.refuels(this, g, me)); // a Site's fuel for the kit's flight
        switch (a.stage()) {
            case 1 -> {
                String d = a.kit().missing().isEmpty() ? null : a.kit().missing().get(0);
                if (opFree && d != null && g.decks.get(d) != null && !g.decks.get(d).isEmpty() && Operations.bidBlock(g, me, d) == null
                        && (!a.kit().cycle() || Contracts.patentHand(p) < 3)) {
                    String top = BernalKit.topName(g, d);
                    out.add(MacroAction.of((a.kit().cycle() ? "cycle the " + d + " deck (research " : "research ") + top + (a.kit().cycle() ? " to sell)" : " for the factory kit"), this, Cmd.of("ops.startAuction", d).withEvidence(com.hf4all.game.bot.GoalPlanner.EV_RESEARCH, true)));
                }
            }
            case 2 -> {
                List<Integer> idxs = new ArrayList<>();
                for (RocketGoal.Owned o : a.kit().cards()) if (o.handIdx() >= 0) idxs.add(o.handIdx());
                int quote = quote(g, me, a.kit(), 0);
                boolean toHome = BernalStack.hasHome(p);
                boolean inHandNow = idxs.stream().allMatch(i -> i < p.hand.size()); // the flying Bernal's supports reach the Hand at its anchoring
                if (!inHandNow) {
                    // wait for the Bernal's anchoring
                } else if (!RocketKit.crewCanCollect(g, me, ctx) || (!toHome && !RocketGoal.crewAtBank(g, me))) { // nothing waits in LEO for a Pad Explosion
                    if (ctx.log() != null && g.sim == null) ctx.log().note(g, me, ID + ": the Crew cannot reach a Bank: the kit is not boosted");
                } else if (!industrializes(g, me, a.kit())) {
                    if (ctx.log() != null && g.sim == null) ctx.log().note(g, me, ID + ": the kit " + names(a.kit()) + " would not industrialize (dry run): not boosted");
                } else if (opFree && p.aquas >= quote) {
                    List<Map<String, Integer>> items = new ArrayList<>();
                    for (int i : idxs) items.add(Map.of("handIdx", i));
                    out.add(MacroAction.of("boost the factory kit " + names(a.kit()) + (toHome ? " to the Home Bernal" : " to LEO") + " for " + quote, this,
                            toHome ? Cmd.of("ops.boost", items, null, true) : Cmd.of("ops.boost", items)));
                } else if (opFree) {
                    int idx = HomeBernalGoal.spareCard(g, me, ctx);
                    if (idx >= 0) out.add(MacroAction.of("sell " + GameData.get().cards.def(p.hand.get(idx)).front().name + " (money for the factory kit)", this, Cmd.of("ops.sellHand", idx)));
                }
            }
            case 3 -> {
                if (a.site() == null && kitIn(g, me, p.stacks.rocket, GameData.get().map.zoneOf(RocketKit.crew(g, me).node())) != null) {
                    MacroAction w = WriteOff.action(g, me, "rocket", this, "no Site for the kit", false);
                    if (w != null) out.add(w);
                }
                if (a.site() == null || (StateOps.hasMoved(g, "rocket"))) break;
                String node = a.site().node();
                String from = RocketKit.crew(g, me).node();
                out.add(new MacroAction("fly the factory kit to " + map.name(node), this, ops -> go(ops, node), (gg, pi) -> {
                    StateOps.CrewLoc l = RocketKit.crew(gg, pi);
                    if (l == null || !l.node().equals(from)) return "the Crew is not at " + from;
                    if (StateOps.hasMoved(gg, "rocket")) return "the Rocket moved this Turn";
                    return null;
                }, null));
            }
            case 4 -> {
                Cmd c = prospectCmd(g, me);
                if (c != null) out.add(MacroAction.of("prospect " + map.name(RocketKit.crew(g, me).node()) + " for the Factory", this, c));
            }
            case 5 -> {
                Cmd c = industrializeCmd(g, me);
                if (c != null) out.add(MacroAction.of("industrialize " + map.name(RocketKit.crew(g, me).node()), this, c));
            }
            default -> { }
        }
        return out;
    }

    /** Assemble the Crew and the kit into the Rocket, load the tanks, fly the next leg to the Site, prospect on arrival. */
    boolean go(GameOps ops, String node) {
        int me = ops.me();
        DecisionLog log = ctx == null ? null : ctx.log();
        boolean did = false;
        GameState g = ops.state();
        Kit kit = kit(g, me);
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        if (loc == null) return false;
        if (!"rocket".equals(loc.key()) || kitIn(g, me, g.players.get(me).stacks.rocket, GameData.get().map.zoneOf(loc.node())) == null) {
            Set<Integer> uids = new HashSet<>();
            for (RocketGoal.Owned o : kit.cards()) if (o.card().uid != null) uids.add(o.card().uid);
            if (!RocketKit.assemble(ops, c -> c.uid != null && uids.contains(c.uid))) return false;
            did = true;
        }
        g = ops.state();
        Kit aboard = kitIn(g, me, g.players.get(me).stacks.rocket, GameData.get().map.zoneOf(RocketKit.crew(g, me).node()));
        if (aboard == null) return did;
        SiteChoice s = null;
        for (SiteChoice x : sites(g, me, aboard, wantedType(g, me))) if (x.node().equals(node)) { s = x; break; }
        if (s == null) return did;
        RocketKit.Ship ship = RocketKit.shipOf(g, me, "rocket", ctx);
        if (ship == null) return did;
        Player p = g.players.get(me);
        if (s.tanks() > 0 && ship.atBank()) {
            if (p.aquas - params.economy.reserveAquas < s.tanks()) {
                if (log != null && g.sim == null) log.note(g, me, ID + ": the trip to " + GameData.get().map.name(node) + " needs " + s.tanks() + " tanks, the Bank pays for " + (p.aquas - params.economy.reserveAquas));
                return did;
            }
            if (!RocketKit.loadFuel(ops, "rocket", s.tanks())) return did;
            did = true;
        }
        Flight.Outcome res = RocketKit.flyTo(ops, ctx, "rocket", s.out(), ship.engine());
        if (log != null && ops.state().sim == null) log.note(ops.state(), me, ID + ": flight " + res + " toward " + GameData.get().map.name(node));
        if (res == Flight.Outcome.NOT_STARTED) return did;
        Cmd prospect = prospectCmd(ops.state(), me);
        if (prospect != null) ops.exec(prospect.labeled("prospect for the Factory"));
        return true;
    }

    /** The prospect of the Site the Crew's Rocket stands on with the best ISRU of the stack, or null. */
    private Cmd prospectCmd(GameState g, int me) {
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        if (loc == null || g.turn.op != null || !GameData.get().map.isSite(loc.node()) || g.move != null) return null;
        if (Operations.isLuna(loc.node()) && g.firstPlayer != me) return null;
        List<Operations.ProspectOpt> opts = Operations.prospectOptions(g);
        int best = -1;
        for (int i = 0; i < opts.size(); i++) {
            Operations.ProspectOpt o = opts.get(i);
            if (!o.targets.contains(loc.node())) continue;
            if (best < 0 || o.isru < opts.get(best).isru) best = i;
        }
        return best < 0 ? null : Cmd.of("ops.prospect", best, List.of(loc.node()), false);
    }

    /**
     * The industrialization at the Crew's Site: the option there and a robonaut / refinery pair (card indices in the stack) whose
     * support chains do not take the generator or reactor the Rocket's engine needs when the Crew's own engine cannot fly it home.
     */
    private Cmd industrializeCmd(GameState g, int me) {
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        if (loc == null || g.turn.op != null || g.move != null) return null;
        List<Operations.IndustrializeOpt> opts = Operations.industrializeOptions(g);
        boolean crewFlies = RocketKit.crewOnly(g, me, ctx) != null;
        for (int i = 0; i < opts.size(); i++) {
            Operations.IndustrializeOpt o = opts.get(i);
            if (!o.node.equals(loc.node())) continue;
            Set<Integer> engineChain = new HashSet<>();
            if (!crewFlies) {
                Engines.Handle e = RocketKit.bestEngine(g, me, o.key, ctx);
                if (e != null) engineChain.addAll(Cards.chain(o.an, e.idx(), null));
            }
            for (int r : o.robos) for (int f : o.refs) {
                Set<Integer> used = new HashSet<>(Cards.chain(o.an, r, null));
                used.addAll(Cards.chain(o.an, f, null));
                boolean clash = false;
                for (int u : used) if (engineChain.contains(u) && !"radiator".equals(o.an.st.get(u).deck)) clash = true;
                if (!clash) return Cmd.of("ops.industrialize", i, r, f);
            }
        }
        return null;
    }

    /* ---------------------------------------------------------------- card values */

    /** A robonaut / refinery of the planned kit (or of a deck it misses) 30, a support 15, while the goal is active and the kit is not on the map. */
    @Override public double cardValue(GameState g, int me, String cardId) {
        if (Contracts.isContract(cardId) || !active(g, me)) return 0;
        String deck = GameData.get().cards.deckOf(cardId);
        if (!kitDeck(deck)) return 0;
        Kit kit = kit(g, me);
        if (kit.onMap() || assess(g, me).stage() == 0) return 0;
        boolean inKit = kit.cards().stream().anyMatch(o -> o.card().id.equals(cardId));
        boolean wanted = kit.missing().contains(deck);
        if (!inKit && !wanted) return 0;
        return "robonaut".equals(deck) || "refinery".equals(deck) ? 30 : 15;
    }
}
