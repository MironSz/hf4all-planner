package com.hf4all.game.bot.goals.leaf;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.GoalId;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A card to get, the leaf {@code acquire-card[deck=D, card=ID | not=ID | feature=F, cycle=yes]} (BOT-KONCEPCJA-3, section 3): the research
 * of deck {@code D} (an auction opened at 0; the bonus supports of the researched card come with it, I2g). {@code card}: only
 * when that card shows on top; {@code not}: never when that card shows on top; {@code feature}: only a top that has the feature
 * ({@link #matches}: {@code isru<=N}, {@code therms>=N}, {@code spec=X}, {@code sail}); {@code cycle}: the top is useless to the booster
 * and is researched to be sold (the deck is cycled to the next card). The bids in auctions opened by rivals stay with the
 * decision tables ({@code OutOfTurn}).
 * <pre>
 *   distance = card(1 Turn, research.assumedCost) while the card is missing (a {@code card}: not owned; a deck: no card of it
 *              more in the Hand and our stacks than when the boost came), 0 once it is there
 * </pre>
 * The Hand limit before Budget Cuts (WNIOSKI 12): a research to sell (the cycle) is proposed only when its cards can all be
 * sold, one a Turn, before the next yellow-season Event Roll ({@link #saleResearches}). {@code clear}: the research is worth discarding useless
 * Hand cards for when the Academia limit bars it ({@link #toDiscard}).
 */
public final class AcquireCardLeaf extends Leaf {

    public static final String NAME = "acquire-card";
    /** The argument of a research that may discard useless Hand cards. */
    public static final String CLEAR = "clear";

    /** The deck's cards in our Hand and stacks when the position's boosts arrived. */
    private int baseline;

    public AcquireCardLeaf(Map<String, String> args, BotParams params) { super(NAME, args, params); }

    private static final Set<String> EDGES = Set.of(HandHygieneLeaf.NAME);

    public static GoalFactory factory(BotParams params) { return factory(NAME, EDGES, p -> p, p -> new AcquireCardLeaf(p, params)); }

    private String deck() { return arg("deck", null); }

    @Override public boolean active(GameState g, int me) { return g.decks.get(deck()) != null; }

    @Override public Set<String> boostsTo() { return EDGES; }

    /** A research the academia limit blocks asks for room in the Hand (the limit gone, no boost: {@code hand-hygiene} is inactive). */
    @Override public List<Boost> boosts(GameState g, int me, GoalContext ctx) {
        return Operations.canBid(g, me) ? List.of() : List.of(Boost.of(GoalId.of(name(), params()), HandHygieneLeaf.NAME, Map.of(), params.dag.strength(NAME, HandHygieneLeaf.NAME), "research of the " + deck() + " deck"));
    }

    @Override public void receive(GameState g, int me, List<com.hf4all.game.bot.Boost> boosts) {
        super.receive(g, me, boosts);
        baseline = owned(g, me, deck(), arg("feature", null));
    }

    @Override public boolean satisfies(GameState g, int me, Map<String, String> p) {
        String card = p.get("card");
        return card != null && owns(g, me, card);
    }

    @Override public double distance(GameState g, int me) {
        String card = arg("card", null);
        boolean got = card != null ? owns(g, me, card) : owned(g, me, deck(), arg("feature", null)) > baseline;
        return got ? 0 : cur.card(1, params.research.assumedCost);
    }

    /** Is the card in our Hand or one of our stacks? */
    static boolean owns(GameState g, int me, String cardId) {
        Player p = g.players.get(me);
        if (p.hand.contains(cardId)) return true;
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s != null) for (CardInst c : s.cards) if (cardId.equals(c.id)) return true;
        }
        return false;
    }

    /** The cards of {@code deck} (with {@code feature}, null = any) in our Hand and stacks. */
    static int owned(GameState g, int me, String deck, String feature) {
        Player p = g.players.get(me);
        CardDb db = GameData.get().cards;
        int n = 0;
        for (String id : p.hand) if (!Contracts.isContract(id) && deck.equals(db.deckOf(id)) && matches(g, me, id, feature)) n++;
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s != null) for (CardInst c : s.cards) if (c.crew == null && deck.equals(db.deckOf(c.id)) && (matches(g, me, c.id, feature) || blackIsru(c, feature))) n++;
        }
        return n;
    }

    @Override public String status(GameState g, int me) {
        List<String> d = g.decks.get(deck());
        return "deck " + deck() + (d == null || d.isEmpty() ? " empty" : ", top " + GameData.get().cards.def(d.get(0)).front().name);
    }

    /* ---------------------------------------------------------------- proposals */

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        String deck = deck();
        if (opFree(g, me) && "yes".equals(arg(CLEAR, null)) && !Operations.canBid(g, me) && available(g, me, deck)) {
            List<String> gone = toDiscard(g, me, ctx, params);
            if (gone != null) out.add(clearAndResearch(g, deck, gone));
            return tagAll(out);
        }
        if (!opFree(g, me) || !researchable(g, me, deck)) return out;
        String top = g.decks.get(deck).get(0);
        String card = arg("card", null);
        if (card != null && !card.equals(top)) return out;
        if (top.equals(arg("not", null))) return out;
        boolean cycleAsked = "yes".equals(arg("cycle", null));
        if (!cycleAsked && !matches(g, me, top, arg("feature", null))) return out;
        boolean cycle = "yes".equals(arg("cycle", null));
        // Change 145: a cycle checks only that the research is allowed and its top sellable, not the Hand before Budget Cuts. Budget Cuts (K2f)
        // discards one card of our choice: the cycled card is that card, the deck moved on anyway (seed 131 P0 Y58-Y66, fix132 2026-11-09:
        // "cycle the GW deck" scored 0.08 against the refuel's 0.05 each year, yet three spare patents in the Hand barred it until Y66).
        // The GW deck only: for every deck (fix133, seed 131) the reactor deck was cycled for the Home Bernal in Y2 instead of a sale, the
        // opening went another way and P0's Bernal stood at LEO from Y10 to Y58 (17 VP against 48).
        // OT-04 (opening-tempo): with a Home Bernal the cycle of any deck is free of that limit too (opening.etaMoney). The cycled cards are
        // spare: Budget Cuts take one of them instead of a kit card. m1-s95390 P0 Y25-Y36, three kit cards in the Hand: "cycle the reactor
        // deck" was no candidate in 8 of 11 Turns (3 patents + 2 cards - the Turns before the yellow Event Roll > 1), the reactor came in Y36.
        boolean anyDeck = com.hf4all.game.engine.Isotope.DECK.equals(deck) || (params.opening.etaMoney && com.hf4all.game.engine.BernalStack.hasHome(g.players.get(me)));
        if (cycle && saleResearches(g, me, params, !anyDeck).stream().noneMatch(r -> r.deck().equals(deck))) return out;
        // The hand limit before Budget Cuts (WNIOSKI 12, v2's hand hygiene as a filter): no research right before the yellow Event
        // Roll that leaves more patents in the Hand than hand.maxCardsYellowEven.
        // OT-13 (opening.cutsResearch, before our first Factory): not the research - Budget Cuts take one card of our choice, so with a card in the
        // Hand or a bonus support coming the research leaves one card more after them (h3-s96047 P1 Y27 and Y29, "missing [refinery]" with
        // 30-34 Aquas and two cards in the Hand: a Fundraise each time, the refinery researched in Y30).
        boolean cutsFree = params.opening.cutsResearch && com.hf4all.game.bot.goals.FactoryNetworkGoal.factories(g, me) == 0;
        if (!cycle && !cutsFree && turnsBeforeBudgetCuts(g) == 0 && Contracts.patentHand(g.players.get(me)) + 1 + bonusCards(g, top) > params.hand.maxCardsYellowEven && !shieldsABernal(g, me)) return out;
        String name = GameData.get().cards.def(top).front().name;
        out.add(research(this, deck, label(cycle ? "cycle the " + deck + " deck (research " + name + " to sell)" : "research " + name)));
        return tagAll(out);
    }

    /**
     * The feature registry (null = any card): {@code isru<=N} the ISRU reading (a robonaut, the White-Side), {@code therms>=N}
     * the Therms a card sheds (a radiator), {@code spec=X} the Black-Side spectral type (the Factory type that makes it).
     */
    /** A stack card on its Black-Side with an ISRU reading {@code isru<=N} meets (change 100). */
    private static boolean blackIsru(CardInst c, String feature) {
        if (feature == null || !feature.startsWith("isru<=") || !"b".equals(c.side)) return false;
        com.hf4all.game.engine.CardStats b = com.hf4all.game.engine.Cards.stats(c);
        return b.isru != null && b.isru.r <= Integer.parseInt(feature.substring(6));
    }

    /** {@link #matches(String, String)}, with {@code isru<=N} also met by the Black-Side ISRU of a card a Factory of ours makes (change 100). */
    public static boolean matches(GameState g, int me, String cardId, String feature) {
        if (matches(cardId, feature)) return true;
        if (feature == null || !feature.startsWith("isru<=") || !com.hf4all.game.bot.goals.FactoryKitGoal.makeable(g, me, cardId)) return false;
        com.hf4all.game.engine.CardStats b = com.hf4all.game.engine.Cards.sideStats(cardId, "b");
        return b.isru != null && b.isru.r <= Integer.parseInt(feature.substring(6));
    }

    public static boolean matches(String cardId, String feature) {
        if (feature == null) return true;
        com.hf4all.game.engine.CardStats w = com.hf4all.game.engine.Cards.stats(com.hf4all.game.bot.goals.FactoryKitGoal.afterFirstUse(CardInst.patent(cardId, "w", 0))); // a fountain at its 1 Therm
        if (feature.startsWith("isru<=")) return w.isru != null && w.isru.r <= Integer.parseInt(feature.substring(6));
        if (feature.startsWith("therms>=")) return w.therms != null && w.therms >= Integer.parseInt(feature.substring(8));
        if (feature.equals("sail")) return com.hf4all.game.bot.goals.ClaimTourGoal.isSail(w); // change 103: a thruster that flies with no Fuel
        if (feature.startsWith("spec=")) {
            CardDb.CardDef def = GameData.get().cards.def(cardId);
            return def.b != null && feature.substring(5).equals(def.b.spec);
        }
        throw new IllegalArgumentException("Unknown card feature " + feature);
    }

    /**
     * The useless Hand cards to discard so that the Academia limit (I2a) lets a research through, or null when the purse or the Hand does not allow it
     * (the user's rule, 2026-11-05: {@code goodRocket.discards(aquas)} of them, cards no goal values).
     */
    static List<String> toDiscard(GameState g, int me, GoalContext ctx, BotParams params) {
        Player p = g.players.get(me);
        int over = Contracts.patentHand(p) - 3;
        List<Integer> spare = AquasLeaf.spareCards(g, me, ctx);
        if (over <= 0 || over > params.goodRocket.discards(p.aquas) || over > spare.size()) return null;
        List<String> out = new ArrayList<>();
        for (int i = 0; i < over; i++) out.add(p.hand.get(spare.get(i)));
        return out;
    }

    /** The discards (free actions) and the research of {@code deck}. */
    private MacroAction clearAndResearch(GameState g, String deck, List<String> gone) {
        List<String> names = new ArrayList<>();
        for (String id : gone) names.add(GameData.get().cards.def(id).front().name);
        String label = label("discard " + names + " and research " + GameData.get().cards.def(g.decks.get(deck).get(0)).front().name);
        return new MacroAction(label, this, ops -> {
            for (String id : gone) {
                int i = ops.state().players.get(ops.me()).hand.indexOf(id);
                if (i < 0 || !ops.exec(Cmd.of("actions.discardHand", i))) return false;
            }
            return ops.exec(Cmd.of("ops.startAuction", deck).labeled(label));
        }, (gg, pi) -> {
            if (gg.turn.op != null) return "the Operation is used";
            if (!gg.players.get(pi).hand.containsAll(gone)) return "the cards left the Hand";
            return available(gg, pi, deck) ? null : "cannot research " + deck;
        }, Map.of(GoalPlanner.EV_RESEARCH, true, GoalPlanner.EV_DISCARDS, List.copyOf(gone)));
    }

    /** The research of {@code deck}: valid while the Operation is free and the deck researchable; marked for the never-wait rule. */
    static MacroAction research(Goal source, String deck, String label) {
        Cmd c = Cmd.of("ops.startAuction", deck);
        return new MacroAction(label, source, ops -> ops.exec(c.labeled(label)), (g, pi) -> {
            if (g.turn.op != null) return "the Operation is used";
            return researchable(g, pi, deck) ? null : "cannot research " + deck + ": " + Operations.bidBlock(g, pi, deck);
        }, Map.of(GoalPlanner.EV_RESEARCH, true));
    }

    /** The deck has a card and we may research it (the academia limit, the Module card limits). */
    public static boolean researchable(GameState g, int me, String deck) {
        return deck != null && g.decks.get(deck) != null && !g.decks.get(deck).isEmpty() && Operations.bidBlock(g, me, deck) == null;
    }

    /**
     * The deck is worth asking for, the academia limit aside: the goal that asks keeps its demand while the Hand is full, and the
     * blocked research boosts {@code hand-hygiene}. The leaf itself proposes only what is {@link #researchable}.
     */
    public static boolean available(GameState g, int me, String deck) {
        return deck != null && g.decks.get(deck) != null && !g.decks.get(deck).isEmpty() && Operations.limitBlock(g.players.get(me), deck) == null;
    }

    /* ---------------------------------------------------------------- the research to sell and the Hand limit */

    /**
     * Our Turns after this one before the next yellow-season Event Roll (Budget Cuts), one a year: 0 when next year's space
     * has it, -1 when none comes within the cycle.
     */
    public static int turnsBeforeBudgetCuts(GameState g) {
        var rules = GameData.get().rules;
        for (int d = 1; d <= 12; d++) {
            int pos = (g.cyclePos + d) % 12;
            if (rules.cycle.get(pos).event() && "yellow".equals(rules.seasonAt(pos))) return d - 1;
        }
        return -1;
    }

    /**
     * Opening-01: a Bernal card alone in the Hand before a yellow Event Roll is the card Budget Cuts (K2f, one card of our choice) take. A research then
     * adds the card that goes instead: the hand limit before Budget Cuts lets it through (seed 139 P0 Y2-Y4: the bonus generator sold for the Bernal's
     * money, the research barred by the limit, L3 Lofstrom Loop Microgravity lost to the Budget Cut in Y4 and a worse Bernal researched again; the Home
     * Bernal anchored in Y30).
     */
    static boolean shieldsABernal(GameState g, int me) {
        Player p = g.players.get(me);
        if (Contracts.patentHand(p) != 1) return false;
        for (String id : p.hand) if (!Contracts.isContract(id) && "bernal".equals(GameData.get().cards.deckOf(id))) return true;
        return false;
    }

    /** A deck whose top a research to sell may take: its top card and the bonus supports it brings (I2g). */
    public record SaleResearch(String deck, String top, int cards) {}

    /**
     * The decks whose research brings cards to sell, the most cards first: the top card must be sellable on the Free Market and
     * the research allowed. Before a yellow-season Event Roll (Budget Cuts) the Hand must be down to {@code hand.maxCardsYellowEven}
     * by our last Turn before it: none whose cards could not all be sold in the Turns left (one sale a Turn).
     */
    public static List<SaleResearch> saleResearches(GameState g, int me, BotParams params) { return saleResearches(g, me, params, true); }

    /** {@link #saleResearches(GameState, int, BotParams)}; {@code budgetCuts} false: without the Hand limit before Budget Cuts (a cycle, change 145). */
    public static List<SaleResearch> saleResearches(GameState g, int me, BotParams params, boolean budgetCuts) {
        List<SaleResearch> out = new ArrayList<>();
        Player p = g.players.get(me);
        CardDb db = GameData.get().cards;
        // OT-13 (opening.cutsResearch, before our first Factory): no Hand limit before Budget Cuts here either - the cut takes one card of our
        // choice, and a researched spare is that card (hand.cutsKeepPlanned keeps the Bernal's bundle). Rounds w1 + j2: 36 Fundraises in the Home
        // Bernal's stage 3 (the bundle known, 7 Aquas short on average), 27 of them in the yellow season with 2-3 cards in the Hand.
        if (params.opening.cutsResearch && com.hf4all.game.bot.goals.FactoryNetworkGoal.factories(g, me) == 0) budgetCuts = false;
        for (String d : StateOps.patentDecks(g)) {
            List<String> deck = g.decks.get(d);
            if (deck == null || deck.isEmpty() || Operations.bidBlock(g, me, d) != null) continue;
            String top = deck.get(0);
            if (Operations.freeMarketBlock(db.def(top)) != null) continue;
            int cards = 1 + bonusCards(g, top);
            int turns = turnsBeforeBudgetCuts(g); // our Turns after this one before the roll
            if (budgetCuts && turns >= 0 && Contracts.patentHand(p) + cards - turns > params.hand.maxCardsYellowEven && !(turns == 0 && shieldsABernal(g, me))) continue;
            out.add(new SaleResearch(d, top, cards));
        }
        out.sort(Comparator.comparingInt(SaleResearch::cards).reversed());
        return out;
    }

    /** The bonus supports a researched card brings (I2g): one from each support deck its requirements name, while it has cards. */
    static int bonusCards(GameState g, String cardId) {
        CardDb.CardSide f = GameData.get().cards.def(cardId).front();
        int n = 0;
        if (f.req != null && f.req.gen != null && !f.req.gen.isEmpty() && g.decks.get("generator") != null && !g.decks.get("generator").isEmpty()) n++;
        if (f.req != null && f.req.reactor != null && !f.req.reactor.isEmpty() && g.decks.get("reactor") != null && !g.decks.get("reactor").isEmpty()) n++;
        return n;
    }

    /**
     * "Research to sell": open a research auction for the top of a deck (opening bid 0) to sell the card and its bonus supports
     * on later Turns (a sale is an Operation too, D1b). Marked as a research ({@link GoalPlanner#EV_RESEARCH}) for the planner's
     * never-wait rule. At most {@code max}, the most cards first.
     */
    public static List<MacroAction> researchToSell(Goal source, GameState g, int me, BotParams params, int max) {
        List<MacroAction> out = new ArrayList<>();
        if (!opFree(g, me)) return out;
        for (SaleResearch r : saleResearches(g, me, params)) {
            if (out.size() >= max) break;
            String name = GameData.get().cards.def(r.top()).front().name;
            String label = "research " + name + " to sell (" + r.cards() + (r.cards() == 1 ? " card" : " cards") + ")";
            out.add(MacroAction.of(label, source, Cmd.of("ops.startAuction", r.deck()).labeled(label).withEvidence(GoalPlanner.EV_RESEARCH, true)));
        }
        return out;
    }
}
