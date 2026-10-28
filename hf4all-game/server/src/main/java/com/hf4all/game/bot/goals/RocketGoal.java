package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.BernalStack;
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
 * A better rocket (WNIOSKI 7): one reusable ship with net thrust 9 or more and a low fuel cost per Burn. The quality of a ship
 * (a thrust option of the Crew's Rocket with a kit of cards) in {@link Currency} units, the one definition the goal uses:
 * <pre>
 *   quality = max(0, targetNet - net) x wNet + fuel per Burn x wFuel + Dry Mass x wMass      (rad-hardness ignored for now)
 * </pre>
 * The distance is the best quality the player could assemble from the cards they own (Hand, the Rocket, LEO and the Home
 * stack; the Crew's own engine counts), plus for the kit's cards still in the Hand {@code aquas(boost cost) + turns(1)}.
 * It falls when a better thruster or a needed support is acquired, and when the kit is boosted. Unknown deck cards add
 * nothing. Importance: {@code rocket.priority} x a factor of 1 that falls linearly to 0 over {@code rocket.fadeYears} as
 * {@code yearsLeft} approaches {@code rocket.minYearsLeft}.
 */
public final class RocketGoal implements Goal {

    public static final String ID = "better-rocket";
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
    private GoalContext ctx;

    public RocketGoal(BotParams params) {
        this.params = params;
        this.cur = new Currency(params);
    }

    @Override public String id() { return ID; }

    @Override public void begin(GoalContext ctx) { this.ctx = ctx; }

    private Map<Object, Object> memo() { return ctx == null ? null : ctx.memo(); }

    private static int yearsLeft(GameState g) { return g.config.cycles * 12 - g.year; }

    @Override public boolean active(GameState g, int me) {
        if (yearsLeft(g) < params.rocket.minYearsLeft || RocketKit.crew(g, me) == null) return false;
        for (String d : THRUSTERS) if (g.decks.get(d) != null && !g.decks.get(d).isEmpty()) return true;
        return false;
    }

    @Override public double importance(GameState g, int me) {
        double f = (yearsLeft(g) - params.rocket.minYearsLeft) / (double) Math.max(1, params.rocket.fadeYears);
        return params.rocket.priority * Math.max(0, Math.min(1, f));
    }

    /** The quality of one thrust option (see the class comment). */
    public double quality(RocketKit.EngineInfo e) {
        if (e == null) return params.rocket.targetNet * params.rocket.wNet + NO_ENGINE_FUEL * params.rocket.wFuel;
        return Math.max(0, params.rocket.targetNet - e.net()) * params.rocket.wNet + e.fuelPerBurn() * params.rocket.wFuel + e.dry() * params.rocket.wMass;
    }

    @Override public double distance(GameState g, int me) { return raw(g, me) + Glitches.penalty(g, me, cur, params, "rocket"); }

    /** The distance without the Glitch penalty of the stacks the goal relies on ({@link Glitches}). */
    double raw(GameState g, int me) {
        Kit k = bestKit(g, me, List.of());
        return k == null ? quality(null) : k.distance();
    }

    @Override public String status(GameState g, int me) {
        Kit k = bestKit(g, me, List.of());
        if (k == null) return null;
        String name = k.thrusterId() == null ? "the Crew's engine" : GameData.get().cards.def(k.thrusterId()).front().name;
        return String.format(java.util.Locale.ROOT, "best ship %s net %d fuel/burn %.2f dry %d%s (distance %.2f)", name, k.engine().net(), k.engine().fuelPerBurn(),
                k.engine().dry(), k.inHand() ? ", kit in the Hand (boost " + k.boostCost() + ")" : "", k.distance());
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

    @Override public Map<String, Double> boosts(GameState g, int me) {
        return Glitches.merge(Map.of("first-factory", params.rocket.factoryBoost), Glitches.boost(g, me, () -> importance(g, me), params, "rocket"));
    }

    /* ---------------------------------------------------------------- card values */

    /** {@code 10 x} how much the card lowers the distance (a card of the best kit, or one that would improve it); 0 otherwise. */
    @Override public double cardValue(GameState g, int me, String cardId) {
        if (Contracts.isContract(cardId) || !active(g, me)) return 0;
        String deck = GameData.get().cards.deckOf(cardId);
        if (!THRUSTERS.contains(deck) && !SUPPORTS.contains(deck)) return 0;
        Player p = g.players.get(me);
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

    /* ---------------------------------------------------------------- proposals */

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        if (g.current != me || g.move != null || g.pending != null || g.turn.op != null) return out;
        Player p = g.players.get(me);
        Kit now = bestKit(g, me, List.of());
        if (now == null) return out;
        // Research the deck whose visible top card would improve the ship most.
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
        for (Offer o : offers) {
            String name = GameData.get().cards.def(g.decks.get(o.deck()).get(0)).front().name;
            out.add(MacroAction.of("research " + name + " for a better rocket", this, Cmd.of("ops.startAuction", o.deck())));
        }
        // Boost the kit's Hand cards to LEO.
        if (now.inHand()) {
            if (p.aquas >= now.boostCost()) {
                List<Map<String, Integer>> items = new ArrayList<>();
                List<String> names = new ArrayList<>();
                for (int i : now.handIdxs()) { items.add(Map.of("handIdx", i)); names.add(GameData.get().cards.def(p.hand.get(i)).front().name); }
                out.add(MacroAction.of("boost the rocket kit " + names + " for " + now.boostCost(), this, Cmd.of("ops.boost", items)));
            } else {
                int idx = HomeBernalGoal.spareCard(g, me, ctx);
                if (idx >= 0) out.add(MacroAction.of("sell " + GameData.get().cards.def(p.hand.get(idx)).front().name + " (money for the rocket kit)", this, Cmd.of("ops.sellHand", idx)));
            }
        }
        return out.size() > ctx.maxProposals() ? new ArrayList<>(out.subList(0, ctx.maxProposals())) : out;
    }

    /** The ids of the kit's cards (for the other goals). */
    public Set<String> kitIds(GameState g, int me) {
        Kit k = bestKit(g, me, List.of());
        Set<String> out = new java.util.HashSet<>();
        if (k != null) for (Owned o : k.cards()) out.add(o.card().id);
        return out;
    }
}
