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
import com.hf4all.game.bot.goals.leaf.BoostLeaf;
import com.hf4all.game.bot.goals.leaf.DiscardCardLeaf;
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
 * WNIOSKI 7). The standing instance (no parameters, in the goal list with its own importance until the strategic goals boost it)
 * is v2's better rocket: one reusable ship with net thrust 9 or more and a low fuel cost per Burn. The quality of a ship
 * (a thrust option of the Crew's Rocket with a kit of cards) in {@link Currency} units, the one definition the goal uses:
 * <pre>
 *   quality = max(0, targetNet - net) x wNet + fuel per Burn x wFuel + Dry Mass x wMass      (rad-hardness ignored for now)
 * </pre>
 * The distance is the best quality the player could assemble from the cards they own (Hand, the Rocket, LEO and the Home
 * stack; the Crew's own engine counts), plus for the kit's cards still in the Hand {@code aquas(boost cost) + turns(1)}.
 * It falls when a better thruster or a needed support is acquired, and when the kit is boosted. Unknown deck cards add
 * nothing. Importance: {@code goodRocket.priority} x a factor of 1 that falls linearly to 0 over {@code goodRocket.fadeYears} as
 * {@code yearsLeft} approaches {@code goodRocket.minYearsLeft}. An instance boosted with parameters ({@code net}: the net thrust a
 * booster needs, the Crew's own engine as the baseline; {@code mass}: a cargo's Mass - satisfied while the Crew's ship flies,
 * its weight class is not checked yet) has no importance of its own: {@code distance = max(0, N - best net) x wNet}, or turns(1)
 * for a mass, 0 when satisfied. Boosts: the research ({@code acquire-card}), the support chain of the target thruster when it is
 * owned ({@code support-chain}), the kit's boost ({@code boost}) or a sale for its money.
 */
public final class GoodRocketGoal implements Goal {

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

    /** The best ship from owned cards: the kit (thruster + supports, empty = the Crew's own engine), its engine and price. */
    public record Kit(List<Owned> cards, RocketKit.EngineInfo engine, double quality, int boostCost, boolean inHand, double distance, String thrusterId) {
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

    private static final Set<String> EDGES = Set.of(AcquireCardLeaf.NAME, BoostLeaf.NAME, DiscardCardLeaf.NAME, SupportChainGoal.NAME);

    @Override public String id() { return GoalId.of(NAME, args).toString(); }
    @Override public String name() { return NAME; }
    @Override public Map<String, String> params() { return args; }

    /** Layer 2 of the goal DAG (BOT-KONCEPCJA-3, section 3). */
    @Override public int layer() { return CAPABILITY; }

    /** The best net thrust we can fly: the best ship from the owned cards, the Crew's own engine as the baseline. */
    int bestNet(GameState g, int me) {
        RocketKit.EngineInfo crew = crewOnly(g, me);
        Kit k = bestKit(g, me, List.of());
        return Math.max(crew == null ? 0 : crew.net(), k == null || k.engine() == null ? 0 : k.engine().net());
    }

    @Override public boolean satisfies(GameState g, int me, Map<String, String> p) {
        if ("yes".equals(p.get("gw"))) return ownsGw(g, me);
        if (p.containsKey("net")) return bestNet(g, me) >= Integer.parseInt(p.get("net"));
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

    private static int yearsLeft(GameState g) { return g.config.cycles * 12 - g.year; }

    @Override public boolean active(GameState g, int me) {
        if (!args.isEmpty()) return RocketKit.crew(g, me) != null;
        if (yearsLeft(g) < params.goodRocket.minYearsLeft || RocketKit.crew(g, me) == null) return false;
        for (String d : THRUSTERS) if (g.decks.get(d) != null && !g.decks.get(d).isEmpty()) return true;
        return false;
    }

    @Override public double importance(GameState g, int me) {
        if (!args.isEmpty()) return 0;
        double f = (yearsLeft(g) - params.goodRocket.minYearsLeft) / (double) Math.max(1, params.goodRocket.fadeYears);
        return params.goodRocket.priority * Math.max(0, Math.min(1, f));
    }

    /** The quality of one thrust option (see the class comment). */
    public double quality(RocketKit.EngineInfo e) {
        if (e == null) return params.goodRocket.targetNet * params.goodRocket.wNet + NO_ENGINE_FUEL * params.goodRocket.wFuel;
        return Math.max(0, params.goodRocket.targetNet - e.net()) * params.goodRocket.wNet + e.fuelPerBurn() * params.goodRocket.wFuel + e.dry() * params.goodRocket.wMass;
    }

    @Override public double distance(GameState g, int me) {
        if (!args.isEmpty()) {
            if (satisfies(g, me, args)) return 0;
            if (args.containsKey("gw")) return cur.card(1, params.research.assumedCost); // a GW thruster to research
            return args.containsKey("net") ? Math.max(0, Integer.parseInt(args.get("net")) - bestNet(g, me)) * params.goodRocket.wNet : cur.turns(1);
        }
        return raw(g, me) + Glitches.penalty(g, me, cur, params, "rocket");
    }

    /** The distance without the Glitch penalty: the better of the current ship and the target ship with its steps ahead. */
    double raw(GameState g, int me) {
        Kit k = bestKit(g, me, List.of());
        double now = k == null ? quality(null) : k.distance();
        Target t = target(g, me);
        return t == null ? now : Math.min(now, t.distance());
    }

    @Override public String status(GameState g, int me) {
        Kit k = bestKit(g, me, List.of());
        if (k == null) return null;
        String name = k.thrusterId() == null ? "the Crew's engine" : GameData.get().cards.def(k.thrusterId()).front().name;
        Target t = target(g, me);
        return String.format(java.util.Locale.ROOT, "best ship %s net %d fuel/burn %.2f dry %d%s (%.2f); target %s (quality %.2f + steps %.2f) (distance %.2f)", name, k.engine().net(), k.engine().fuelPerBurn(),
                k.engine().dry(), k.inHand() ? ", kit in the Hand (boost " + k.boostCost() + ")" : "", k.distance(),
                t == null ? "none" : t.text(), t == null ? 0 : t.quality(), t == null ? 0 : t.cost(), raw(g, me));
    }

    /* ---------------------------------------------------------------- the best kit */

    /** The cards that could go into the Rocket: patents of the thruster and support decks in the Hand and in the stacks at hand. */
    static List<Owned> owned(GameState g, int me) {
        Player p = g.players.get(me);
        CardDb db = GameData.get().cards;
        List<Owned> out = new ArrayList<>();
        for (int i = 0; i < p.hand.size(); i++) {
            String id = p.hand.get(i);
            if (Contracts.isContract(id)) continue;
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
     * The best kit from the owned cards plus {@code extraIds} (deck cards imagined in the Hand), minus nothing. Memoised by the
     * cards. Null when the Crew is lost.
     */
    public Kit bestKit(GameState g, int me, List<String> extraIds) {
        return bestKit(g, me, extraIds, null);
    }

    private Kit bestKit(GameState g, int me, List<String> extraIds, String withoutHandId) {
        if (RocketKit.crew(g, me) == null) return null;
        List<Owned> own = new ArrayList<>(owned(g, me));
        if (withoutHandId != null) for (int i = 0; i < own.size(); i++) if (own.get(i).handIdx() >= 0 && own.get(i).card().id.equals(withoutHandId)) { own.remove(i); break; }
        CardDb db = GameData.get().cards;
        int n = g.players.get(me).hand.size();
        for (String id : extraIds) own.add(new Owned(CardInst.patent(id, "w", 810000 + own.size()), n++, db.deckOf(id)));
        List<String> sig = new ArrayList<>();
        for (Owned o : own) sig.add(o.card().id + (o.handIdx() >= 0 ? "@h" + o.handIdx() : "@s")); // the Hand index too: the kit keeps indices
        Object mk = List.of("rocketKit", me, sig, StateOps.bankNode(g.players.get(me)));
        Map<Object, Object> m = memo();
        if (m != null && m.containsKey(mk)) return (Kit) m.get(mk);
        Kit best = price(g, me, List.of(), crewOnly(g, me), null);
        List<Owned> supports = own.stream().filter(o -> SUPPORTS.contains(o.deck())).toList();
        for (Owned t : own) {
            if (!THRUSTERS.contains(t.deck())) continue;
            List<Owned> kit = new ArrayList<>(List.of(t));
            kit.addAll(supports);
            RocketKit.EngineInfo e = thrusterEngine(g, me, kit);
            if (e == null) continue;
            // Drop the supports the thruster does without (lighter, cheaper), one by one.
            for (Owned s : supports) {
                List<Owned> less = new ArrayList<>(kit);
                less.remove(s);
                RocketKit.EngineInfo e2 = thrusterEngine(g, me, less);
                if (e2 != null && quality(e2) <= quality(e) + 1e-9) { kit = less; e = e2; }
            }
            Kit k = price(g, me, kit, e, t.card().id);
            if (best == null || k.distance() < best.distance()) best = k;
        }
        if (m != null) m.put(mk, best);
        return best;
    }

    private static RocketKit.EngineInfo crewOnly(GameState g, int me) { return RocketKit.bestEngineOf(g, me, List.of()); }

    /** The thrust option of the kit's thruster (the card right after the Crew in the hypothetical Rocket), or null when it does not fly. */
    private static RocketKit.EngineInfo thrusterEngine(GameState g, int me, List<Owned> kit) {
        List<CardInst> cards = new ArrayList<>();
        for (Owned o : kit) cards.add(o.card());
        for (RocketKit.EngineInfo e : RocketKit.enginesOf(g, me, cards)) if (e.engine().idx() == 1 && e.net() >= 1) return e;
        return null;
    }

    private Kit price(GameState g, int me, List<Owned> kit, RocketKit.EngineInfo e, String thrusterId) {
        List<Integer> hand = new ArrayList<>();
        for (Owned o : kit) if (o.handIdx() >= 0) hand.add(o.handIdx());
        int cost = hand.isEmpty() ? 0 : boostQuote(g, me, kit);
        double d = quality(e) + (hand.isEmpty() ? 0 : cur.aquas(cost) + cur.turns(1));
        return new Kit(kit, e, quality(e), cost, !hand.isEmpty(), d, thrusterId);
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
            return Operations.boostQuote(c, items, false, null);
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
        if (args.containsKey("gw")) return satisfies(g, me, args) || !AcquireCardLeaf.researchable(g, me, "gw") ? List.of() : List.of(Asks.research(this, params, "gw", false, "research a GW thruster"));
        if (!args.isEmpty()) return satisfies(g, me, args) ? List.of() : asks(g, me);
        List<Boost> out = new ArrayList<>(Glitches.boost(g, me, this, params, "rocket"));
        out.addAll(asks(g, me));
        return out;
    }

    /* ---------------------------------------------------------------- card values */

    /** {@code 10 x} how much the card lowers the distance (a card of the best kit, or one that would improve it); 0 otherwise. */
    @Override public double cardValue(GameState g, int me, String cardId) {
        if (Contracts.isContract(cardId) || !active(g, me)) return 0;
        String deck = GameData.get().cards.deckOf(cardId);
        if (!THRUSTERS.contains(deck) && !SUPPORTS.contains(deck)) return 0;
        Player p = g.players.get(me);
        Target t = target(g, me);
        if (t != null && !t.et() && (t.thrusterId().equals(cardId) || t.chain().contains(cardId))) {
            Kit k = bestKit(g, me, List.of());
            double now = k == null ? quality(null) : k.distance();
            double drop = now - t.distance();
            if (drop > 0) return 10 * drop; // the target's thruster and its chain: what reaching the target gains
        }
        Kit with, without;
        if (p.hand.contains(cardId)) {
            with = bestKit(g, me, List.of());
            without = bestKit(g, me, List.of(), cardId);
        } else {
            with = bestKit(g, me, List.of(cardId));
            without = bestKit(g, me, List.of());
        }
        if (with == null || without == null) return 0;
        return 10 * Math.max(0, without.distance() - with.distance());
    }

    /* ---------------------------------------------------------------- the asks to the leaves */

    @Override public Set<String> boostsTo() { return EDGES; }

    /**
     * The asks (each a v2 proposal): the target ship's next research (its thruster's deck; once the thruster is owned, its support
     * chain, {@code support-chain[card=thruster]}), the research of each deck whose visible top would improve the current ship, and the kit's boost to
     * LEO - only to be flown at once (the Crew at the Bank: nothing waits in LEO for a Pad Explosion), only when it beats the
     * Crew's own engine by {@code goodRocket.switchMargin}, never with a card the factory kit counts on (one kit per card) - or a sale
     * for its money.
     */
    private List<Boost> asks(GameState g, int me) {
        List<Boost> out = new ArrayList<>();
        if (g.current != me || g.move != null || g.pending != null || g.turn.op != null) return out;
        Player p = g.players.get(me);
        Kit now = bestKit(g, me, List.of());
        if (now == null) return out;
        Target tg = target(g, me);
        if (tg != null && !tg.et()) {
            if (tg.owned()) out.add(Asks.supportChain(this, params, tg.thrusterId(), "the support chain of the target ship " + tg.text()));
            else if (AcquireCardLeaf.researchable(g, me, "thruster"))
                out.add(Asks.research(this, params, "thruster", false, "research " + GameData.get().cards.def(g.decks.get("thruster").get(0)).front().name + " toward the target ship " + tg.text()));
        }
        record Offer(String deck, double drop) {}
        List<Offer> offers = new ArrayList<>();
        for (String deck : List.of("thruster", "gw", "generator", "reactor", "radiator")) {
            List<String> d = g.decks.get(deck);
            if (d == null || d.isEmpty() || !SimHooks.visible(g, d.get(0)) || Operations.bidBlock(g, me, deck) != null) continue;
            Kit k = bestKit(g, me, List.of(d.get(0)));
            double drop = now.distance() - k.distance();
            if (drop > 1e-9) offers.add(new Offer(deck, drop));
        }
        offers.sort(Comparator.comparingDouble(Offer::drop).reversed());
        for (Offer o : offers) out.add(Asks.research(this, params, o.deck(), false, "research " + GameData.get().cards.def(g.decks.get(o.deck()).get(0)).front().name + " for a better rocket"));
        if (now.inHand() && crewAtBank(g, me) && beatsCrew(g, me, now) && !sharesFactoryKit(g, me, now)) {
            if (p.aquas >= now.boostCost()) {
                List<String> ids = new ArrayList<>(), names = new ArrayList<>();
                for (int i : now.handIdxs()) { ids.add(p.hand.get(i)); names.add(GameData.get().cards.def(p.hand.get(i)).front().name); }
                out.add(Asks.boost(this, params, ids, "leo", null, 0, "boost the rocket kit " + names + " for " + now.boostCost()));
            } else {
                out.add(Asks.sale(this, params, "money for the rocket kit"));
            }
        }
        return out;
    }

    /** The Crew stands at the Bank (it collects what is boosted the same Turn). */
    static boolean crewAtBank(GameState g, int me) {
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        return loc != null && StateOps.atBank(g.players.get(me), loc.node());
    }

    /** The kit is better than the Crew's own engine by more than {@code goodRocket.switchMargin}. */
    private boolean beatsCrew(GameState g, int me, Kit kit) {
        RocketKit.EngineInfo crew = crewOnly(g, me);
        if (crew == null) return true;
        return quality(crew) - kit.quality() > params.goodRocket.switchMargin;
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
    public record Target(String thrusterId, boolean owned, boolean et, List<String> chain, double quality, double cost, double distance, String text) {}

    /** The thrust a good ship needs: {@code goodRocket.targetNet}, or the factory goal's landing (Size + 1 of its best Site) when higher. */
    int targetNet(GameState g, int me) {
        int need = params.goodRocket.targetNet;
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

    /** {@link #quality} against {@code targetNet}. */
    double quality(RocketKit.EngineInfo e, int targetNet) {
        if (e == null) return targetNet * params.goodRocket.wNet + NO_ENGINE_FUEL * params.goodRocket.wFuel;
        return Math.max(0, targetNet - e.net()) * params.goodRocket.wNet + e.fuelPerBurn() * params.goodRocket.wFuel + e.dry() * params.goodRocket.wMass;
    }

    /** The quality of a ship whose chain is incomplete, estimated from the thruster card (its thrust, fuel per Burn) and the masses. */
    double estimated(CardDb.CardSide side, int dry, int targetNet) {
        if (side.thrust == null) return quality(null, targetNet);
        int net = (int) side.thrust.t + Engines.classMod(com.hf4all.game.engine.FuelTrack.weightClass(com.hf4all.game.engine.FuelTrack.massToStep(dry + 1)).name());
        return Math.max(0, targetNet - net) * params.goodRocket.wNet + side.thrust.f * params.goodRocket.wFuel + dry * params.goodRocket.wMass;
    }

    /** Every candidate ship, best first (memoised per plan). */
    public List<Target> targets(GameState g, int me) {
        if (RocketKit.crew(g, me) == null) return List.of();
        List<String> tops = new ArrayList<>();
        for (String d : List.of("thruster", "gw", "generator", "reactor", "radiator")) {
            List<String> deck = g.decks.get(d);
            tops.add(deck == null || deck.isEmpty() || !SimHooks.visible(g, deck.get(0)) ? "-" : deck.get(0));
        }
        Object mk = List.of("rocketTargets", RocketKit.stateKey(g, me), tops, askingFactory);
        Map<Object, Object> m = memo();
        if (m != null && m.containsKey(mk)) {
            @SuppressWarnings("unchecked") List<Target> hit = (List<Target>) m.get(mk);
            return hit;
        }
        List<Target> out = computeTargets(g, me);
        out.sort(Comparator.comparingDouble(Target::distance));
        if (m != null) m.put(mk, out);
        return out;
    }

    private List<Target> computeTargets(GameState g, int me) {
        Player p = g.players.get(me);
        CardDb db = GameData.get().cards;
        int net = targetNet(g, me);
        List<Owned> own = owned(g, me);
        List<Target> out = new ArrayList<>();
        List<String> thrusters = new ArrayList<>();
        for (Owned o : own) if ("thruster".equals(o.deck())) thrusters.add(o.card().id);
        List<String> td = g.decks.get("thruster");
        String top = td == null || td.isEmpty() || !SimHooks.visible(g, td.get(0)) ? null : td.get(0);
        if (top != null && Operations.bidBlock(g, me, "thruster") == null) thrusters.add(top);
        for (String t : new java.util.LinkedHashSet<>(thrusters)) {
            boolean owned = own.stream().anyMatch(o -> o.card().id.equals(t));
            boolean isTop = t.equals(top) && !owned;
            out.add(candidate(g, me, own, t, owned, isTop, net));
        }
        // The ET-production variant: an owned thruster's Black-Side, made at a Factory of its type.
        for (Owned o : own) {
            if (!"thruster".equals(o.deck())) continue;
            CardDb.CardDef def = db.def(o.card().id);
            if (def.b == null || def.b.thrust == null) continue;
            int dry = 1 + (def.b.mass == null ? 0 : def.b.mass);
            double q = estimated(def.b, dry, net);
            String factory = FactoryNetworkGoal.ownsFactory(g, me, def.b.spec);
            double cost = factory == null ? cur.turns(params.planner.horizon) : cur.turns(1) + cur.turns(2); // no Factory of the type yet: beyond the horizon
            out.add(new Target(o.card().id, true, true, List.of(), q, cost, q + cost, "ET-produce " + def.b.name + " at a " + def.b.spec + " Factory"));
        }
        return out;
    }

    /** One candidate: its support chain completed from owned cards, then visible deck tops, then generic supports. */
    private Target candidate(GameState g, int me, List<Owned> own, String thrusterId, boolean owned, boolean isTop, int net) {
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
        for (int k = 0; k < 4; k++) {
            List<CardInst> cards = new ArrayList<>(List.of(crew, thruster.card()));
            for (Owned s : supports) cards.add(s.card());
            Cards.Analysis an = Cards.analyze(cards, zone);
            if (Cards.operational(an, 1)) break;
            String why = String.join(" ", an.reasons.get(1));
            String d = !an.supported[1] ? (why.contains("reactor") ? "reactor" : why.contains("generator") ? "generator" : "radiator") : "radiator";
            List<String> deck = g.decks.get(d);
            String dt = deck == null || deck.isEmpty() || !SimHooks.visible(g, deck.get(0)) ? null : deck.get(0);
            boolean usable = dt != null && !d.equals(lastMissing) && supports.stream().noneMatch(s -> s.card().id.equals(dt));
            lastMissing = d;
            if (!usable) { // a generic support; the analysis cannot see it, so the chain ends here (the estimate takes over)
                generic++;
                chain.add(GENERIC + d);
                cost += cur.turns(1) + cur.aquas(params.research.assumedCost) + (dt != null ? cur.turns(1) : 0);
                break;
            }
            supports.add(new Owned(CardInst.patent(dt, "w", 821000 + k), 1001 + k, d));
            chain.add(dt);
            if (!isTop) cost += cur.turns(1) + cur.aquas(params.research.assumedCost); // a top thruster brings its supports as bonus (I2g)
        }
        // The ship: the engine on a copy when the chain is real, else an estimate from the card.
        double q;
        int mass = 0;
        List<Owned> kit = new ArrayList<>(List.of(thruster));
        for (Owned s : supports) if (chain.contains(s.card().id) || s.handIdx() < 1000) kit.add(s);
        if (generic == 0) {
            RocketKit.EngineInfo e = thrusterEngine(g, me, kit);
            q = e == null ? quality(null, net) : quality(e, net);
        } else {
            for (Owned o : kit) { Integer ms = Cards.stats(o.card()).mass; mass += ms == null ? 0 : ms; }
            q = estimated(db.def(thrusterId).front(), 1 + mass + generic * params.goodRocket.assumedSupportMass, net);
        }
        // The boost of what is not on the map yet (Hand, imagined, generic).
        int quote = generic * params.goodRocket.assumedSupportMass;
        boolean toBoost = generic > 0;
        for (Owned o : kit) if (o.handIdx() >= 0) { Integer ms = Cards.stats(o.card()).mass; quote += ms == null ? 0 : ms; toBoost = true; }
        if (toBoost) cost += cur.turns(1) + cur.aquas(quote); // the boost's cost; the money in hand is the Aquas leaf's (one owner per cost)
        String name = db.def(thrusterId).front().name;
        List<String> names = new ArrayList<>();
        for (String c : chain) names.add(c.startsWith(GENERIC) ? "a " + c.substring(GENERIC.length()) : db.def(c).front().name);
        return new Target(thrusterId, owned, false, chain, q, cost, q + cost, name + (names.isEmpty() ? "" : " + " + names) + (isTop ? " (deck top)" : ""));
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
    static Target keep(Target current, Target best, double margin) {
        if (current == null) return best;
        if (best == null) return current;
        return best.distance() < current.distance() - margin ? best : current;
    }

    /** The target the goal pursues: the committed one while it stays within {@code goodRocket.switchMargin} of the best. */
    public Target target(GameState g, int me) {
        List<Target> all = targets(g, me);
        if (all.isEmpty()) return null;
        Target best = all.get(0);
        Target cur0 = null;
        for (Target t : all) if (t.thrusterId().equals(committed) && !t.et()) { cur0 = t; break; }
        Target pick = keep(cur0, best, params.goodRocket.switchMargin);
        if (g.sim == null) committed = pick.thrusterId(); // the commitment moves only on the real game
        return pick;
    }

    /** The ids of the kit's cards (for the other goals). */
    public Set<String> kitIds(GameState g, int me) {
        Kit k = bestKit(g, me, List.of());
        Set<String> out = new java.util.HashSet<>();
        if (k != null) for (Owned o : k.cards()) out.add(o.card().id);
        return out;
    }
}
