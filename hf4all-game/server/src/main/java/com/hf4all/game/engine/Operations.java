package com.hf4all.game.engine;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Pending;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import com.hf4all.game.model.Turn;
import com.hf4all.game.util.Fmt;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static com.hf4all.game.engine.RuleError.check;
import static com.hf4all.game.engine.StateOps.STACK_NAME;

/**
 * Operations (I), one per turn (ported from the former browser engine). Each
 * {@code xxxOptions} lists what is currently possible; the matching action
 * performs it.
 */
public final class Operations {

    private Operations() {}

    private static GameMap map() { return GameData.get().map; }
    private static CardDb cards() { return GameData.get().cards; }
    private static Player me(GameState g) { return g.players.get(g.current); }

    static void requireOp(GameState g) {
        check(g.gameOver == null, "The game is over.");
        check(g.move == null, "Operations cannot interrupt movement (H1c).");
        check(g.pending == null, "Resolve the pending decision first.");
        check(g.turn.op == null, "You already performed an Operation this turn (D1b).");
    }

    static void done(GameState g, String id) {
        g.turn.op = id;
        GameEvents.emit(g, "Op", g.current).put("op", id);
        g.turn.opDetail = null;
        if ("freeMarket".equals(id)) {
            Player p = g.players.get(g.current);
            if (Colonists.has(g, p, "marketAqua")) { // Grendel (M4): +1 Aqua from the Pool after a Free Market Operation
                p.aquas += 1;
                Dice.log(g, p.name + " takes 1 Aqua from the Pool: Grendel after a Free Market Operation.", p.idx, "good");
            }
        }
    }

    public static int newUid(GameState g) {
        g.uid = (g.uid == null || g.uid == 0 ? 1000 : g.uid) + 1;
        return g.uid;
    }

    private static void payTaxes(GameState g, String what) {
        for (Player p : g.players) {
            if (StateOps.privilegeActive(g, p, "taxes")) {
                p.aquas += 1;
                Dice.log(g, p.name + " collects 1 Aqua in Taxes (" + what + ").", p.idx, null);
            }
        }
    }

    /** Using an opponent's Factory for an On-Site Operation: permission (N6) or a Factory Hijack (Felony, N6a). */
    private static void useOpponentFactory(GameState g, Player p, int ownerIdx, String node, StateOps.Check hijack, String use, String what) {
        Player owner = g.players.get(ownerIdx);
        if (Politics.treatyAt(g, p.idx, node)) { // Freedom To Roam Treaty (O5f), or a Singularity Colocated: the opponent's Factory counts as the player's own, no permission
            Dice.log(g, p.name + " uses " + owner.name + "'s Factory on " + map().name(node) + " for " + what + " (Freedom To Roam Treaty).");
            return;
        }
        check("permission".equals(use) || "hijack".equals(use), Fmt.cap(what) + " at " + owner.name + "'s Factory needs their permission (N6) or a Factory Hijack (Felony).");
        if ("hijack".equals(use)) {
            check(hijack.ok, "Factory Hijack impossible: " + hijack.reason + ".");
            g.turn.felony = true;
            Dice.log(g, "Factory Hijack (Felony): " + p.name + " uses " + owner.name + "'s Factory on " + map().name(node) + " for " + what + ".", null, "bad");
        } else {
            Dice.log(g, owner.name + " permits " + p.name + " to use their Factory on " + map().name(node) + " for " + what + " (N6).");
        }
    }

    private static String freeOutpostKey(Player p) {
        return p.stacks.out1 == null ? "out1" : (p.stacks.out2 == null ? "out2" : null);
    }

    /** Put FTs into an existing colocated stack or a new outpost there. */
    private static String placeFts(GameState g, Player p, String node, String target, int n) { return placeFts(g, p, node, target, n, false); }

    /** {@link #placeFts(GameState, Player, String, String, int)}: isotope FTs (gold beads) when {@code isotope}. */
    private static String placeFts(GameState g, Player p, String node, String target, int n, boolean isotope) {
        if ("new".equals(target)) {
            String k = freeOutpostKey(p);
            check(k != null, "Both Outpost chits are in use.");
            p.stacks.set(k, Stack.at(node));
            target = k;
            Dice.log(g, p.name + " creates " + STACK_NAME.get(k) + " at " + map().name(node) + ".");
        }
        // 2A7d: a factory refuel at a Dirtside may put all the FTs into the Bernal Stack it serves.
        boolean toBernal = BernalStack.isKey(target) && BernalStack.isDirtsideOf(g, p.idx, target, node);
        check(StateOps.STACKS.contains(target) && p.stacks.get(target) != null && (toBernal || node.equals(StateOps.stackNode(p, target))), "Target stack is not here.");
        if (target.equals(FreighterStack.KEY)) FreighterStack.checkLoad(p.stacks.freighter, List.of(), isotope ? 0 : n, isotope ? n : 0); // 1B3a
        if (isotope) StateOps.addIsoFts(p, target, n);
        else StateOps.addFts(p, target, n);
        StateOps.syncFuelDry(p, target);
        return target;
    }

    /* I1 */
    public static void income(GameState g) {
        requireOp(g);
        War.requireNoEarth(g, "Income");
        check(g.assembly == null, "Module 0 replaces Income with the Fundraise Operation.");
        Player p = me(g);
        p.aquas += 1;
        Dice.log(g, p.name + " takes Income: +1 Aqua.");
        done(g, "income");
    }

    /* I2 Research auction */

    /** The academia hand limit (I2a): may player {@code pi} take part in a research auction at all? */
    public static boolean canBid(GameState g, int pi) {
        Player p = g.players.get(pi);
        return Contracts.patentHand(p) < 4 || StateOps.academiaExempt(g, p); // a contract is no patent: it does not count (4B2a)
    }

    /** May player {@code pi} initiate or bid in a research auction for a card of {@code deck} (I2a, 1A4)? */
    public static boolean canBid(GameState g, int pi, String deck) {
        return bidBlock(g, pi, deck) == null;
    }

    /** Card limit group of a patent deck: "Freighter" or "GW/TW" (Module 1, 1A4), "Bernal" (Module 2, 2A7c); null for a deck without a limit. */
    public static String limitName(String deck) {
        if (deck == null) return null;
        return switch (deck) {
            case "freighter" -> "Freighter";
            case "gw" -> "GW/TW";
            case "bernal" -> "Bernal";
            default -> null;
        };
    }

    /** How many cards of a limited deck a player may own: one Freighter and one GW/TW card (1A4), two Bernals (2A7c). */
    public static int limitMax(String deck) { return "bernal".equals(deck) ? 2 : 1; }

    /** "a Freighter card" / "2 Bernal cards": what the limit of {@code deck} allows, for messages. */
    public static String limitText(String deck) {
        return limitMax(deck) == 1 ? "a " + limitName(deck) + " card" : limitMax(deck) + " " + limitName(deck) + " cards";
    }

    /** The rule the limit of {@code deck} comes from, for messages. */
    private static String limitRule(String deck) { return "bernal".equals(deck) ? "2A7c" : "1A4"; }

    /** Does player {@code p} own a card of {@code deck}, in the Hand or in any of their stacks (1A4)? */
    public static boolean ownsFrom(Player p, String deck) { return ownedCount(p, deck) > 0; }

    /** How many cards of {@code deck} player {@code p} owns, in the Hand and in all their stacks. */
    public static int ownedCount(Player p, String deck) {
        int n = 0;
        for (String id : p.hand) if (deck.equals(cards().deckOf(id))) n++;
        for (String key : StateOps.STACKS) {
            Stack s = p.stacks.get(key);
            if (s == null) continue;
            for (CardInst c : s.cards) if (c.crew == null && deck.equals(cards().deckOf(c.id))) n++;
        }
        return n;
    }

    /** The 1A4 card limit: owning a Freighter (GW/TW) card bars a player from auctions for another one. */
    static boolean limitReached(Player p, String deck) {
        return limitName(deck) != null && ownedCount(p, deck) >= limitMax(deck);
    }

    /**
     * Why player {@code pi} may not initiate or bid in a research auction for a card of {@code deck}
     * (short, for the view), or null when they may: the academia hand limit (I2a) and, with Module 1,
     * the one-Freighter / one-GW/TW card limit (1A4).
     */
    public static String bidBlock(GameState g, int pi, String deck) {
        if (!canBid(g, pi)) return "Academia hand limit (I2a): 4+ Hand cards";
        return limitBlock(g.players.get(pi), deck);
    }

    /** The Module card limit alone (1A4, 2A7c): why {@code p} may not gain another card of {@code deck}, or null. */
    public static String limitBlock(Player p, String deck) {
        return limitReached(p, deck) ? "Already owns " + limitText(deck) + " (" + limitRule(deck) + ")" : null;
    }

    /** A solitaire game: one player, research without auctions (Appendix V4c). */
    public static boolean solitaire(GameState g) { return g.players.size() == 1; }

    /** What a solitaire research of {@code deck} takes: the top card and its bonus supports, and the Aquas it costs (V4c). */
    public static final class ResearchOffer {
        public String deck;
        public List<String> cards = new ArrayList<>();
        public int cost;
        /** Solitaire Equality Law "Subsidized Research" (4G3d): the top card and this many bonus supports are free ({@code cost} is then 0); a further one costs {@code extraCost}. Null otherwise. */
        public Integer freeSupports;
        public Integer extraCost;
    }

    /**
     * The solitaire research (Appendix V4c): instead of an auction, take the top card of a patent
     * deck with its bonus supports (I2g) for one Aqua per card taken; with the Marketeer privilege
     * three or more cards cost one Aqua less.
     */
    public static ResearchOffer researchOffer(GameState g, String deck) {
        ResearchOffer o = new ResearchOffer();
        o.deck = deck;
        List<String> d = g.decks.get(deck);
        if (d == null || d.isEmpty()) return o;
        o.cards.add(d.get(0));
        for (String sup : bonusSupportDecks(cards().def(d.get(0)))) {
            List<String> sd = g.decks.get(sup);
            if (sd != null && !sd.isEmpty()) o.cards.add(sd.get(0));
        }
        o.cost = o.cards.size();
        if (o.cards.size() >= 3 && StateOps.privilegeActive(g, me(g), "marketeer")) o.cost--;
        if (subsidized(g)) { o.cost = 0; o.freeSupports = 1; o.extraCost = SUBSIDY_EXTRA; }
        return o;
    }

    /** The support decks a researched card brings its bonus supports from (I2g). */
    private static List<String> bonusSupportDecks(CardDb.CardDef def) {
        CardDb.Req req = def.front().req;
        List<String> bonus = new ArrayList<>();
        if (req != null && req.gen != null && !req.gen.isEmpty()) bonus.add("generator");
        if (req != null && req.reactor != null && !req.reactor.isEmpty()) bonus.add("reactor");
        if (req != null && req.therms != null && req.therms != 0) bonus.add("radiator");
        return bonus;
    }

    /** The research Operation of a solitaire game (Appendix V4c): buy the top card of {@code deck} and its bonus supports. */
    /**
     * Research Grants (O5e, equality) in force for the current player: initiating a research auction becomes paying 1 Aqua for the top card of the
     * deck, without bonus supports (I2g) and ignoring the academia hand limit (I2a); the Module card limits still apply. In a solitaire game the
     * same replaces the research of I2/V4c (1 Aqua in total, one card).
     */
    public static boolean researchGrants(GameState g) { return !Politics.solo(g) && Politics.lawInForce(g, g.current, "equality"); }

    /** Solitaire Equality Law "Subsidized Research" (4G3d) in force: the top card and one bonus support are free, a second support costs 2 Aquas. */
    public static boolean subsidized(GameState g) { return Politics.solo(g) && Politics.lawInForce(g, g.current, "equality"); }

    public static final int SUBSIDY_EXTRA = 2;

    /** Solitaire Individuality Law "Launch Contracts" (4G3c) in force: Boosting is a free action that earns NASA no Aqua. */
    public static boolean launchContracts(GameState g) { return Politics.solo(g) && Politics.lawInForce(g, g.current, "individuality"); }

    private static void grant(GameState g, String deck, String pick) {
        Player p = me(g);
        check(g.decks.get(deck) != null && !g.decks.get(deck).isEmpty(), "That deck is empty.");
        check(!limitReached(p, deck), "You already own " + limitText(deck) + " (in your Hand or a stack): you may not take another (" + limitRule(deck) + ").");
        check(p.aquas >= 1, "A research grant costs 1 Aqua.");
        if (pick != null && !pick.isEmpty()) {
            check(Colonists.has(g, p, "researchSearch"), "Only Renaissance Man can search a deck for the card to take (2C4).");
            check(g.decks.get(deck).contains(pick), "That card is not in the deck.");
            g.decks.get(deck).remove(pick);
            g.decks.get(deck).add(0, pick);
        }
        p.aquas -= 1;
        String id = g.decks.get(deck).remove(0);
        p.hand.add(id);
        Dice.log(g, p.name + " takes " + cards().def(id).front().name + " for 1 Aqua (Research Grants, no auction, no bonus supports).", p.idx, "good");
        g.turn.op = "auction";
        g.turn.opDetail = new Turn.OpDetail(p.idx, 1);
    }

    /** War grants (glossary, War): during a War a research auction is replaced by taking the top card of any patent deck for nothing, without bonus supports. */
    private static void warGrant(GameState g, String deck, String pick) {
        Player p = me(g);
        check(canBid(g, p.idx), "Academia hand limit: you hold 4+ cards (I2a). Discard first.");
        check(g.decks.get(deck) != null && !g.decks.get(deck).isEmpty(), "That deck is empty.");
        check(!limitReached(p, deck), "You already own " + limitText(deck) + " (in your Hand or a stack): you may not take another (" + limitRule(deck) + ").");
        if (pick != null && !pick.isEmpty()) {
            check(Colonists.has(g, p, "researchSearch"), "Only Renaissance Man can search a deck for the card to take (2C4).");
            check(g.decks.get(deck).contains(pick), "That card is not in the deck.");
            g.decks.get(deck).remove(pick);
            g.decks.get(deck).add(0, pick);
        }
        String id = g.decks.get(deck).remove(0);
        p.hand.add(id);
        Dice.log(g, p.name + " takes " + cards().def(id).front().name + " in a war grant (War of Independence: no auction, no bonus supports).", p.idx, "good");
        g.turn.op = "auction";
        g.turn.opDetail = new Turn.OpDetail(p.idx, 0);
    }

    public static void research(GameState g, String deck) { research(g, deck, null); }

    /** {@code supports}: under Subsidized Research the bonus support decks to take (at most two; the second costs 2 Aquas); null = the first one only. */
    public static void research(GameState g, String deck, List<String> supports) {
        requireOp(g);
        check(solitaire(g), "Research without an auction is the solitaire rule.");
        Player p = me(g);
        if (g.war != null) { warGrant(g, deck, null); return; }
        if (researchGrants(g)) { grant(g, deck, null); return; }
        check(canBid(g, p.idx), "Academia hand limit: you hold 4+ cards (I2a). Discard first.");
        check(g.decks.get(deck) != null && !g.decks.get(deck).isEmpty(), "That deck is empty.");
        check(!limitReached(p, deck), "You already own " + limitText(deck) + " (in your Hand or a stack): you may not research another (" + limitRule(deck) + ").");
        ResearchOffer o = researchOffer(g, deck);
        if (subsidized(g)) { // 4G3d: the top card and one bonus support for free; 2 Aquas for a second one
            List<String> wanted = supports == null ? null : new ArrayList<>(supports);
            List<String> chosen = new ArrayList<>();
            for (int i = 1; i < o.cards.size(); i++) {
                String sd = cards().deckOf(o.cards.get(i));
                if (wanted == null ? chosen.isEmpty() : wanted.contains(sd)) chosen.add(o.cards.get(i));
            }
            check(wanted == null || chosen.size() == wanted.size(), "That bonus support is not offered.");
            check(chosen.size() <= 2, "Subsidized Research takes at most two bonus supports.");
            List<String> all = new ArrayList<>(o.cards);
            o.cards.clear();
            o.cards.add(all.get(0));
            o.cards.addAll(chosen);
            o.cost = chosen.size() == 2 ? SUBSIDY_EXTRA : 0;
        }
        check(p.aquas >= o.cost, "This research costs " + o.cost + " Aqua" + (o.cost == 1 ? "" : "s") + " (one per card taken); you have " + p.aquas + ".");
        p.aquas -= o.cost;
        g.decks.get(deck).remove(0);
        p.hand.add(o.cards.get(0));
        Dice.log(g, p.name + " researches " + cards().def(o.cards.get(0)).front().name + " for " + o.cost + " Aqua" + (o.cost == 1 ? "" : "s") + ".", p.idx, "good");
        for (int i = 1; i < o.cards.size(); i++) {
            String id = o.cards.get(i);
            g.decks.get(cards().deckOf(id)).remove(0);
            p.hand.add(id);
            Dice.log(g, p.name + " also takes the bonus support " + cards().def(id).front().name + " (I2g).", p.idx, null);
        }
        g.turn.op = "auction";
        g.turn.opDetail = new Turn.OpDetail(p.idx, o.cost);
    }

    public static void startAuction(GameState g, String deck) { startAuction(g, deck, null); }

    /** {@code pick}: the card to auction chosen from the whole deck (Renaissance Man, 2C4); null = the top card. */
    public static void startAuction(GameState g, String deck, String pick) { startAuction(g, deck, pick, null); }

    /**
     * {@code cycle}: Insight (4B2f): the patent decks whose top card goes to the bottom first, one per Insight Ability the player has, before they choose
     * the deck whose top card is auctioned; inactive during Research Grants and in a War grant.
     */
    public static void startAuction(GameState g, String deck, String pick, List<String> cycle) {
        requireOp(g);
        check(!solitaire(g), "A solitaire game has no research auctions: research takes the top card for one Aqua per card.");
        Player p = me(g);
        if (g.war != null) { warGrant(g, deck, pick); return; }
        if (researchGrants(g)) { grant(g, deck, pick); return; }
        check(canBid(g, p.idx), "Academia hand limit: you hold 4+ cards (I2a). Discard first.");
        if (cycle != null && !cycle.isEmpty()) {
            check(cycle.size() <= Contracts.insight(g, p), "Insight lets you cycle " + Contracts.insight(g, p) + " deck" + (Contracts.insight(g, p) == 1 ? "" : "s") + " before the auction.");
            for (String d : cycle) {
                check(g.decks.get(d) != null && !g.decks.get(d).isEmpty(), "That deck cannot be cycled.");
                g.decks.get(d).add(g.decks.get(d).remove(0));
                Dice.log(g, p.name + " uses Insight: the top card of the " + limitNameOrDeck(d) + " deck goes to the bottom.", p.idx, null);
            }
        }
        check(g.decks.get(deck) != null && !g.decks.get(deck).isEmpty(), "That deck is empty.");
        check(!limitReached(p, deck), "You already own " + limitText(deck) + " (in your Hand or a stack): you may not start a research auction for another (" + limitRule(deck) + ").");
        if (pick != null && !pick.isEmpty()) {
            check(Colonists.has(g, p, "researchSearch"), "Only Renaissance Man can search a deck for the card to auction (2C4).");
            check(g.decks.get(deck).contains(pick), "That card is not in the deck.");
            g.decks.get(deck).remove(pick);
            g.decks.get(deck).add(0, pick);
            Dice.log(g, p.name + " searches the " + limitName(deck) + " deck (Renaissance Man) and picks " + cards().def(pick).front().name + ".", p.idx, null);
        }
        String card = g.decks.get(deck).get(0);
        g.pending = Pending.auction(deck, card, p.idx);
        g.turn.op = "auction";
        Dice.log(g, p.name + " opens a Research Auction for " + cards().def(card).front().name + ".");
    }

    private static String limitNameOrDeck(String deck) { String n = limitName(deck); return n != null ? n : deck; }

    /** bids: player index -> bid (absent = not bidding). tieWinner: picked by the initiator when needed. */
    public static void resolveAuction(GameState g, Map<Integer, Double> bids, Integer tieWinner) {
        Pending pd = g.pending;
        check(pd != null && "auction".equals(pd.type), "No auction running.");
        int init = pd.initiator;
        Map<Integer, Integer> valid = new LinkedHashMap<>();
        List<Integer> keys = new ArrayList<>(bids.keySet());
        keys.sort(Integer::compare);
        for (int pi : keys) {
            Double v = bids.get(pi);
            if (v == null || v.isNaN()) continue;
            check(pi >= 0 && pi < g.players.size(), "No such player.");
            check(canBid(g, pi), g.players.get(pi).name + " exceeds the academia hand limit and cannot bid.");
            check(!limitReached(g.players.get(pi), pd.deck), g.players.get(pi).name + " already owns " + limitText(pd.deck) + " and cannot take part in this research auction (" + limitRule(pd.deck) + ").");
            check(v >= 0 && v <= Isobank.funds(g, g.players.get(pi)), g.players.get(pi).name + " cannot bid " + Fmt.js(v) + " Aquas.");
            valid.put(pi, (int) Math.floor(v));
        }
        check(valid.get(init) != null, "The initiator must make the first bid (0 or more).");
        int high = Integer.MIN_VALUE;
        for (int v : valid.values()) high = Math.max(high, v);
        List<Integer> tied = new ArrayList<>();
        for (Map.Entry<Integer, Integer> e : valid.entrySet()) if (e.getValue() == high) tied.add(e.getKey());
        int winner;
        if (tied.size() == 1) winner = tied.get(0);
        else if (tied.contains(init) && tied.stream().noneMatch(k -> k != init && StateOps.privilegeActive(g, g.players.get(k), "marketeer"))) winner = init;
        else {
            List<Integer> mk = new ArrayList<>();
            for (int k : tied) if (StateOps.privilegeActive(g, g.players.get(k), "marketeer")) mk.add(k);
            if (mk.size() == 1) winner = mk.get(0);
            else {
                check(tieWinner != null && tied.contains(tieWinner), "Tie: the initiator chooses the winner.");
                winner = tieWinner;
            }
        }
        Player w = g.players.get(winner);
        Isobank.pay(g, w, winner != init ? g.players.get(init) : null, (int) high); // Aquas first, then Isotopes at the Bank (4D1)
        g.decks.get(pd.deck).remove(0);
        w.hand.add(pd.card);
        CardDb.CardDef def = cards().def(pd.card);
        Dice.log(g, w.name + " wins " + def.front().name + " for " + high + " Aqua" + (high == 1 ? "" : "s") +
                (winner != init ? " (paid to " + g.players.get(init).name + ")" : "") + ".", winner, "good");
        // I2g bonus supports
        for (String d : bonusSupportDecks(def)) {
            if (!g.decks.get(d).isEmpty()) {
                String id = g.decks.get(d).remove(0);
                w.hand.add(id);
                Dice.log(g, w.name + " also takes the bonus support " + cards().def(id).front().name + " (I2g).", winner, null);
            }
        }
        g.pending = null;
        g.turn.opDetail = new Turn.OpDetail(winner, high);
    }

    /* I3 Free market */
    public static void sellHand(GameState g, int handIdx) { sellHand(g, handIdx, -1); }

    /** Artificial Consciousness Future: sell any number of Hand cards (3 Aquas each) in one Free Market Operation. */
    public static void sellMany(GameState g, List<Integer> idxs) {
        requireOp(g);
        War.requireNoEarth(g, "Free Market");
        Player p = me(g);
        check(Futures.has(g, p, "freeMarketAny"), "Selling any number of cards is the Artificial Consciousness Future.");
        check(idxs != null && !idxs.isEmpty() && idxs.stream().distinct().count() == idxs.size(), "Pick the Hand cards to sell.");
        for (int i : idxs) {
            check(i >= 0 && i < p.hand.size(), "No such card.");
            String why = freeMarketBlock(cards().def(p.hand.get(i)));
            check(why == null, why);
        }
        List<String> ids = new ArrayList<>();
        for (int i : idxs) ids.add(p.hand.get(i));
        idxs.stream().sorted((a, b) -> b - a).forEach(i -> p.hand.remove((int) i));
        int each = 3 * (Colonists.has(g, p, "marketDouble") ? 2 : 1);
        for (String id : ids) StateOps.returnToDeck(g, id);
        p.aquas += each * ids.size();
        Dice.log(g, p.name + " sells " + ids.size() + " cards on the Free Market for " + each * ids.size() + " Aquas (Artificial Consciousness).");
        done(g, "freeMarket");
    }

    /**
     * I3: sell one Hand card for 3 Aquas; with the Free Trade Act in force (O5a) {@code second} (a different Hand card index, or -1) makes it
     * two cards for 5 Aquas in total.
     */
    public static void sellHand(GameState g, int handIdx, int second) {
        requireOp(g);
        War.requireNoEarth(g, "Free Market");
        Player p = me(g);
        if (second >= 0) {
            check(Politics.lawInForce(g, p.idx, "freedom"), "Selling two cards is the Free Trade Act (O5a): it is not in force for you.");
            check(handIdx >= 0 && handIdx < p.hand.size() && second < p.hand.size() && second != handIdx, "Pick two different Hand cards.");
            for (int i : new int[] {handIdx, second}) {
                String why = freeMarketBlock(cards().def(p.hand.get(i)));
                check(why == null, why);
            }
            String a = p.hand.get(handIdx), b = p.hand.get(second);
            p.hand.remove(Math.max(handIdx, second));
            p.hand.remove(Math.min(handIdx, second));
            StateOps.returnToDeck(g, a);
            StateOps.returnToDeck(g, b);
            int total = 5 * (Colonists.has(g, p, "marketDouble") ? 2 : 1);
            p.aquas += total;
            Dice.log(g, p.name + " sells " + cards().def(a).front().name + " and " + cards().def(b).front().name + " on the Free Market for " + total + " Aquas (Free Trade Act).");
            done(g, "freeMarket");
            return;
        }
        check(handIdx >= 0 && handIdx < p.hand.size(), "No such card.");
        String why = freeMarketBlock(cards().def(p.hand.get(handIdx)));
        check(why == null, why);
        String id = p.hand.remove(handIdx);
        StateOps.returnToDeck(g, id);
        int price = 3 * (Colonists.has(g, p, "marketDouble") ? 2 : 1); // Kaluga Naniteers (2C4): doubled
        p.aquas += price;
        Dice.log(g, p.name + " sells " + cards().def(id).front().name + " on the Free Market for " + price + " Aquas.");
        done(g, "freeMarket");
    }

    /**
     * Solitaire Freedom Law "Free Trade Act II" (4G3h): one Free Market Operation sells two cards, each a Hand card ("h:INDEX") or a Black-Side card in the Bank
     * ("b:STACK:INDEX"). Two Hand cards fetch 5 Aquas together (as the Free Trade Act); a Black-Side card fetches its stock price, a Hand card 3.
     */
    public static void sellTwo(GameState g, String a, String b) {
        requireOp(g);
        War.requireNoEarth(g, "Free Market");
        Player p = me(g);
        check(Politics.solo(g) && Politics.lawInForce(g, p.idx, "freedom"), "Selling two cards including Black-Side ones is Free Trade Act II (4G3h): it is not in force.");
        check(a != null && b != null && !a.equals(b), "Pick two different cards.");
        List<Integer> hand = new ArrayList<>();
        List<String[]> black = new ArrayList<>();
        for (String r : new String[] {a, b}) {
            String[] x = r.split(":");
            if (x[0].equals("h") && x.length == 2) hand.add(Integer.parseInt(x[1]));
            else if (x[0].equals("b") && x.length == 3) black.add(x);
            else check(false, "Unknown card reference " + r + ".");
        }
        if (black.isEmpty()) { sellHand(g, hand.get(0), hand.get(1)); return; }
        int total = 0;
        for (int i : hand) {
            check(i >= 0 && i < p.hand.size(), "No such Hand card.");
            String why = freeMarketBlock(cards().def(p.hand.get(i)));
            check(why == null, why);
        }
        black.sort((x, y) -> x[1].equals(y[1]) ? Integer.parseInt(y[2]) - Integer.parseInt(x[2]) : x[1].compareTo(y[1]));
        List<String> names = new ArrayList<>();
        int mult = Colonists.has(g, p, "marketDouble") ? 2 : 1;
        List<CardInst> blackCards = new ArrayList<>();
        for (String[] x : black) {
            Stack s = StateOps.STACKS.contains(x[1]) ? p.stacks.get(x[1]) : null;
            check(s != null && StateOps.atBank(p, StateOps.stackNode(p, x[1])), "Only cards in your Bank (your stacks in LEO) can be sold (I3b).");
            int idx = Integer.parseInt(x[2]);
            check(idx >= 0 && idx < s.cards.size(), "No such card.");
            CardInst c = s.cards.get(idx);
            check(!Promotion.isPromoted(c), "A promoted (Purple-Side) card cannot be sold on the Free Market (1A5d).");
            check(blackSalePrice(g, c) != null, "Only Black-Side cards (not type ANY) in LEO can be sold at stock price.");
            blackCards.add(c);
        }
        for (CardInst c : blackCards) total += blackSalePrice(g, c) * mult;
        List<String> handIds = new ArrayList<>();
        for (int i : hand) { handIds.add(p.hand.get(i)); total += 3 * mult; }
        hand.stream().sorted((x, y) -> y - x).forEach(i -> p.hand.remove((int) i));
        for (String id : handIds) { StateOps.returnToDeck(g, id); names.add(cards().def(id).front().name); }
        for (String[] x : black) {
            Stack s = p.stacks.get(x[1]);
            CardInst c = s.cards.remove(Integer.parseInt(x[2]));
            p.hand.add(c.id);
            names.add("Black-Side " + Cards.stats(c).name);
            StateOps.syncFuelDry(p, x[1]);
        }
        p.aquas += total;
        Dice.log(g, p.name + " sells " + String.join(" and ", names) + " on the Free Market for " + total + " Aquas (Free Trade Act II).");
        done(g, "freeMarket");
        StateOps.cleanupStacks(g, p);
    }

    /** Why a Hand card cannot be sold on the Free Market (I3b), or null. */
    public static String freeMarketBlock(CardDb.CardDef def) {
        // A Human Colonist never enters a Hand (2C2b); a Robot Colonist sells like a patent card and goes to the bottom of the queue.
        if (!(def.b != null || def.w != null && !CardDb.isColonistDeck(cards().deckOf(def.id)))) return def.front().name + " cannot be sold on the Free Market.";
        if (def.b != null && "ANY".equals(def.b.spec)) return def.front().name + " has Spectral Type ANY: it cannot be sold on the Free Market (I3b, 1B1a).";
        return null;
    }

    public static Integer blackSalePrice(GameState g, CardInst card) {
        CardStats s = Cards.stats(card);
        if (card.crew != null || !"b".equals(card.side) || "ANY".equals(s.spec)) return null;
        return StateOps.stockPrice(g, s.spec);
    }

    public static void sellBlack(GameState g, int leoIdx) { sellBlack(g, "leo", leoIdx); }

    /** I3b: sell a Black-Side card from any of your stacks in your Bank (LEO), e.g. a Rocket parked there. */
    public static void sellBlack(GameState g, String key, int idx) {
        requireOp(g);
        War.requireNoEarth(g, "Free Market");
        Player p = me(g);
        Stack s = StateOps.STACKS.contains(key) ? p.stacks.get(key) : null;
        check(s != null && StateOps.atBank(p, StateOps.stackNode(p, key)), "Only cards in your Bank (your stacks in LEO) can be sold (I3b).");
        check(idx >= 0 && idx < s.cards.size(), "No such card.");
        CardInst c = s.cards.get(idx);
        check(!Promotion.isPromoted(c), "A promoted (Purple-Side) card cannot be sold on the Free Market (1A5d).");
        Integer price = blackSalePrice(g, c);
        check(price != null, "Only Black-Side cards (not type ANY) in LEO can be sold at stock price.");
        s.cards.remove(idx);
        p.hand.add(c.id);
        if (Colonists.has(g, p, "marketDouble")) price *= 2;
        p.aquas += price;
        StateOps.syncFuelDry(p, key);
        Dice.log(g, p.name + " sells the Black-Side " + Cards.stats(c).name + " for " + price + " Aquas (stock price).", null, "good");
        done(g, "freeMarket");
        StateOps.cleanupStacks(g, p);
    }

    /* I4 Boost */
    public static final class BoostItem {
        public int handIdx;
        public String orient;
        public BoostItem() {}
        public BoostItem(int handIdx, String orient) { this.handIdx = handIdx; this.orient = orient; }
    }

    /** Freighter and GW/TW cards are researched like patents but enter the map only via ET production (1A2a). */
    public static boolean entersViaEt(String cardId) {
        String deck = cards().deckOf(cardId);
        return "gw".equals(deck) || "freighter".equals(deck) || CardDb.isColonistDeck(deck); // a Bernal is boosted like any patent card; a Robot Colonist enters via ET production (2C2)
    }

    /** 2C4 (New Attica Secessionists): boost costs are doubled for all the opponents of a player who has that Colonist in play. */
    public static int boostFactor(GameState g, Player p) { return Colonists.hasOpponent(g, p, "boostDouble") ? 2 : 1; }

    public static int boostCost(GameState g, List<BoostItem> items) {
        Player p = me(g);
        int sum = 0;
        for (BoostItem it : items) {
            check(it.handIdx >= 0 && it.handIdx < p.hand.size(), "No such Hand card.");
            String id = p.hand.get(it.handIdx);
            check(!entersViaEt(id), cards().def(id).front().name + " is a " + (limitName(cards().deckOf(id)) == null ? "Colonist" : limitName(cards().deckOf(id))) + " card: it enters the map only via ET production, never by Boost (1A2a).");
            CardStats s = Cards.sideStats(id, Contracts.isContract(id) ? Contracts.sideOf(g, id) : "w"); // a contract is boosted on the side it was won on (4B2b)
            sum += "radiator".equals(s.deck) && "light".equals(it.orient) ? s.light.mass : s.massOr0();
        }
        return sum;
    }

    /**
     * What boosting {@code items} (Hand cards of the current player) would cost now, in Aquas: the Mass, doubled for a boost to the Home Bernal ({@code toHome}, 2B3e) unless
     * an Ability or the permission of the GEO Elevator's owner ({@code use} "permission") waives it, 2 per Mass to a BEO Bernal ({@code use} "beo:KEY"), times the opponents'
     * New Attica factor (2C4). The same figure {@link #boost} charges; the API query {@code ops.boostCost}.
     */
    public static int boostQuote(GameState g, List<BoostItem> items, boolean toHome, String use) {
        Player p = me(g);
        if (use != null && use.startsWith("beo:")) return 2 * boostCost(g, items) * boostFactor(g, p);
        // Lofstrom Loop (Home) / GEO Elevator (Home, in GEO) boost to the Home Bernal without doubling (2B4f, 2B4i).
        boolean noDouble = BernalAbilities.has(g, p, "homeBoost") || BernalAbilities.has(g, p, "geoBoost") || Elevators.geoBoostPermitted(g, p, "permission".equals(use));
        int cost = boostCost(g, items) * (toHome && !noDouble ? BernalStack.HOME_BOOST_FACTOR : 1) * boostFactor(g, p);
        if (toHome && !noDouble && Colonists.has(g, p, "contractHomeBoost")) { // Transplaneteers (M4): contracts go to the Home Bernal without doubling
            List<BoostItem> contracts = new ArrayList<>(), others = new ArrayList<>();
            for (BoostItem it : items) (Contracts.isContract(p.hand.get(it.handIdx)) ? contracts : others).add(it);
            cost = (others.isEmpty() ? 0 : boostCost(g, others) * BernalStack.HOME_BOOST_FACTOR + 0) * boostFactor(g, p) + (contracts.isEmpty() ? 0 : boostCost(g, contracts)) * boostFactor(g, p);
        }
        return cost;
    }

    public static void boost(GameState g, List<BoostItem> items) { boost(g, items, null); }

    /**
     * Boost (I4). A boosted Bernal card (Module 2, 2B1) arrives in LEO as a new Bernal Stack on a free Bernal Figure ({@code figure}
     * "kalpana"/"stanford", default the first free one); the generators, reactors and radiators boosted in the same batch join it as its
     * supports. With both Figures already on the map the Bernal card goes to the LEO stack as Cargo.
     */
    public static void boost(GameState g, List<BoostItem> items, String figure) { boost(g, items, figure, false); }

    /**
     * {@link #boost(GameState, List, String)}; with {@code toHome} (2B3e) the cards go straight to the player's Home Bernal Stack instead of LEO
     * at double the boost cost, needing no Fuel and no Belt Roll. A Bernal card is boosted to LEO, never to the Home Bernal (it forms its own
     * stack, or is built at the Home Bernal for 10 Aquas, 2A7c).
     */
    public static void boost(GameState g, List<BoostItem> items, String figure, boolean toHome) { boost(g, items, figure, toHome, null); }

    /**
     * {@code use} "permission": the owner of the GEO Elevator Bernal lets a Home Bernal at GEO boost at no doubling while the GEO Space Elevator stands (2B4i);
     * "beo:KEY": Offworld Replicators (M4) boost white-side patents to the Anchored BEO Bernal {@code KEY} for 2 Aquas per Mass.
     */
    public static void boost(GameState g, List<BoostItem> items, String figure, boolean toHome, String use) {
        boolean launch = launchContracts(g);
        if (launch) Actions.requireFree(g); else requireOp(g);
        War.requireNoEarth(g, "Boost");
        Player p = me(g);
        check(items != null && !items.isEmpty(), "Select Hand cards to boost.");
        if (use != null && use.startsWith("beo:")) { boostBeo(g, p, items, use.substring(4)); return; }
        String homeKey = toHome ? BernalStack.homeKey(p) : null;
        check(!toHome || homeKey != null, "You have no Home Bernal to boost to (2B3e).");
        if (toHome) for (BoostItem it : items) check(it.handIdx >= 0 && it.handIdx < p.hand.size() && !"bernal".equals(cards().deckOf(p.hand.get(it.handIdx))),
                "A Bernal card is boosted to LEO, or constructed at the Home Bernal for " + BernalStack.BUILD_COST + " Aquas (2A7c).");
        Stack dest = toHome ? p.stacks.get(homeKey) : p.stacks.leo;
        int cost = boostQuote(g, items, toHome, use);
        check(p.aquas >= cost, "Boosting costs " + cost + " Aquas; you have " + p.aquas + ".");
        p.aquas -= cost;
        List<String> names = new ArrayList<>();
        List<String> boosted = new ArrayList<>();
        List<BoostItem> sorted = new ArrayList<>(items);
        sorted.sort((a, b) -> b.handIdx - a.handIdx);
        boolean hasBernal = false;
        for (BoostItem it : sorted) if ("bernal".equals(cards().deckOf(p.hand.get(it.handIdx)))) hasBernal = true;
        String fig = hasBernal ? BernalStack.pickFigure(p, figure) : null;
        Stack bs = null;
        if (fig != null) {
            bs = Stack.at(map().leo);
            p.stacks.set(fig, bs);
            Dice.log(g, p.name + " creates a " + BernalStack.figureName(fig) + " Bernal Stack in LEO (2B1).");
        }
        for (BoostItem it : sorted) {
            String id = p.hand.remove(it.handIdx);
            CardInst inst = CardInst.patent(id, Contracts.isContract(id) ? Contracts.boosted(g, p, id) : "w", newUid(g)); // Module 4: a contract keeps its side and counts as boosted (4B4a)
            String deck = cards().deckOf(id);
            if ("radiator".equals(deck)) inst.orient = "light".equals(it.orient) ? "light" : "heavy";
            boolean joins = bs != null && ("bernal".equals(deck) || "generator".equals(deck) || "reactor".equals(deck) || "radiator".equals(deck));
            (joins ? bs : dest).cards.add(inst);
            boosted.add(id);
            names.add(Contracts.isContract(id) ? Contracts.name(g, id) : cards().def(id).front().name);
        }
        if (bs != null) StateOps.syncFuelDry(p, fig);
        if (toHome) StateOps.syncFuelDry(p, homeKey);
        GameEvents.emit(g, "Boost", p.idx).put("cards", boosted).put("cost", cost).put("figure", fig).put("toHome", toHome ? Boolean.TRUE : null);
        Dice.log(g, p.name + " boosts " + String.join(", ", names) + (toHome ? " to the Home Bernal" : " to LEO") + " for " + cost + " Aquas" + (toHome ? " (double cost, 2B3e)" : "") + (launch ? " (Launch Contracts: a free action)" : "") + ".");
        if (launch) return; // 4G3c: a free action, no Operation and no Launch Fees for NASA
        for (Player o : g.players) {
            if (StateOps.privilegeActive(g, o, "launchFees")) {
                o.aquas += 1;
                Dice.log(g, o.name + " collects 1 Aqua in Launch Fees.", o.idx, null);
            }
        }
        done(g, "boost");
    }

    /** Offworld Replicators (M4): boost white-side patents straight to an Anchored BEO Bernal (anchored away from the Home Orbits) for 2 Aquas per Mass. */
    private static void boostBeo(GameState g, Player p, List<BoostItem> items, String key) {
        check(Colonists.has(g, p, "boostBeoBernal"), "Only Offworld Replicators boost to a BEO Bernal.");
        Stack dest = BernalStack.isKey(key) ? p.stacks.get(key) : null;
        check(dest != null && BernalStack.isAnchored(dest) && !BernalStack.isHomeOrbit(dest.node), "Pick one of your Anchored Bernals away from the Home Orbits.");
        int mass = 0;
        for (BoostItem it : items) {
            check(it.handIdx >= 0 && it.handIdx < p.hand.size(), "No such Hand card.");
            String id = p.hand.get(it.handIdx);
            check(!entersViaEt(id) && !Contracts.isContract(id) && !"bernal".equals(cards().deckOf(id)), cards().def(id).front().name + " cannot be boosted to a BEO Bernal: Offworld Replicators boost white-side patents.");
        }
        mass = boostCost(g, items);
        int cost = 2 * mass * boostFactor(g, p);
        check(p.aquas >= cost, "Boosting costs " + cost + " Aquas; you have " + p.aquas + ".");
        p.aquas -= cost;
        List<BoostItem> sorted = new ArrayList<>(items);
        sorted.sort((a, b) -> b.handIdx - a.handIdx);
        List<String> names = new ArrayList<>();
        for (BoostItem it : sorted) {
            String id = p.hand.remove(it.handIdx);
            CardInst inst = CardInst.patent(id, "w", newUid(g));
            if ("radiator".equals(cards().deckOf(id))) inst.orient = "light".equals(it.orient) ? "light" : "heavy";
            dest.cards.add(inst);
            names.add(cards().def(id).front().name);
        }
        StateOps.syncFuelDry(p, key);
        Dice.log(g, p.name + " boosts " + String.join(", ", names) + " to the BEO Bernal on " + map().name(dest.node) + " for " + cost + " Aquas, 2 per Mass (Offworld Replicators).");
        if (launchContracts(g)) return; // 4G3c
        for (Player o : g.players) {
            if (StateOps.privilegeActive(g, o, "launchFees")) {
                o.aquas += 1;
                Dice.log(g, o.name + " collects 1 Aqua in Launch Fees.", o.idx, null);
            }
        }
        done(g, "boost");
    }

    /* I5 Site refuel */
    public static final class RefuelOpt {
        public String kind;
        public String key;
        public Integer idx;
        public String node;
        /** FTs the refuel yields: the refuels done together x the amount of one refuel. */
        public int fts;
        /** "isotope" for a factory refuel into gold FTs (1C1); null = water FTs. */
        public String grade;
        /** Refuels done together (1 + every effect that doubles or adds a refuel); null = 1. */
        public Integer refuels;
        /** Module 4: the engine chit's extra FTs, and whether the 4A8 cap cut the yield; null otherwise. */
        public Integer bonus;
        public Boolean capped;
        public String label;
        public Integer owner;
        public StateOps.Check hijack;
    }

    /** FTs of one factory refuel (I5b) and of one isotope factory refuel (1C1a). */
    static final int FACTORY_REFUEL_FTS = 7, ISOTOPE_REFUEL_FTS = 1;

    /**
     * Refuel modifiers are additive (user ruling 2026-10-20, from later errata): every effect that "doubles
     * the refuel" (Scavenging, Dharma Refuel's ISRU x2) or gives a free extra refuel counts as one more refuel
     * done together, so refuels = 1 + the number of modifiers and the yield = refuels x one refuel
     * (7 / 14 / 21 water at a Factory, 1 / 2 / 3 isotope), never multiplied together.
     */
    static int refuelCount(List<String> mods) { return 1 + mods.size(); }

    /** Futures (Mini-Black Hole, Fusion Candle, Protium Fusion, Antimatter): each one "doubles all isotope refuel" = one more refuel alongside (additive, so two of them give 3). */
    private static void futureIsotope(GameState g, Player p, List<String> mods) {
        for (int i = Futures.count(g, p, "doubleIsotope"); i > 0; i--) mods.add("Future");
    }

    /**
     * The yield of a refuel: {@code per} FTs x the refuels done together (additive, see above); then, with the augmentations (Module 4, 4C3), the engine chit's +1 isotope /
     * +2 Aquas, applied after every other modification (4A7h); and with Module 4 (4A8) the doubling Abilities and privileges are capped: 14 FTs of water or 4 isotope
     * FTs for the whole Operation (the rule sentence of 4A8, as the user ruled; the Miner's extra refuel is no doubling).
     */
    private static void setYield(GameState g, Player p, RefuelOpt o, int per, List<String> mods, String node, boolean iso) {
        int refuels = refuelCount(mods);
        int fts = refuels * per;
        int bonus = 0;
        if (Augmentations.on(g)) bonus = iso ? Augmentations.engineIsotope(g, p, node) : Augmentations.engineAquas(g, p, node);
        fts += bonus;
        if (g.contracts != null && mods.stream().anyMatch(m -> !"Miner".equals(m))) {
            int cap = iso ? Augmentations.ISOTOPE_CAP : Augmentations.WATER_CAP;
            if (fts > cap) { fts = cap; o.capped = true; }
        }
        o.fts = fts;
        if (bonus > 0) o.bonus = bonus;
        if (refuels > 1) o.refuels = refuels;
    }

    /** "; engine +2 Aquas; capped at 14 (4A8)" for the end of a label. */
    private static String yieldNote(RefuelOpt o, boolean iso) {
        return (o.bonus != null ? "; engine +" + o.bonus + (iso ? " isotope" : " Aquas") : "") + (Boolean.TRUE.equals(o.capped) ? "; capped at " + (iso ? Augmentations.ISOTOPE_CAP : Augmentations.WATER_CAP) + " (4A8)" : "");
    }

    /** "; 2 refuels: Scavenging, Dharma" (empty for one refuel), for the end of a label. */
    private static String refuelsNote(List<String> mods) {
        return mods.isEmpty() ? "" : "; " + refuelCount(mods) + " refuels: " + String.join(", ", mods);
    }

    /**
     * Could stack {@code s} of {@code p} refuel on Site {@code node} once there, wherever it stands now (the bot's reading of a landing):
     * an Operational ISRU card with its ISRU at most the Hydration (I5a, the prospect's own condition, I6.2; a Bust changes nothing, I6.5),
     * or a Factory of ours (I5b).
     */
    public static boolean refuelsOn(GameState g, Player p, Stack s, String node) {
        GameMap.Node N = map().node(node);
        if (N == null || !N.t.equals("site")) return false;
        Site site = g.sites.get(node);
        if (site != null && site.factory && site.claim != null && site.claim == p.idx) return true;
        Cards.Analysis an = Cards.analyze(s.cards, N.z);
        int water = siteWater(g, p, node) + Augmentations.hydration(g, p, node);
        for (int i = 0; i < an.st.size(); i++)
            if (an.st.get(i).isru != null && Cards.operational(an, i) && isruAt(g, p, node, an, i).r <= water) return true;
        return false;
    }

    public static List<RefuelOpt> refuelOptions(GameState g) {
        Player p = me(g);
        List<RefuelOpt> out = new ArrayList<>();
        for (String key : StateOps.STACKS) {
            Stack s = p.stacks.get(key);
            if (s == null || key.equals("leo")) continue;
            String node = StateOps.stackNode(p, key);
            GameMap.Node N = map().node(node);
            Cards.Analysis an = Cards.analyze(s.cards, N.z);
            if (N.t.equals("site")) {
                int water = siteWater(g, p, node) + Augmentations.hydration(g, p, node); // goo chit: +1 Hydration to Colocated Sites (4C3)
                JsonElement scav = colocatedAbility(g, p, node, "scavenging");
                for (int i = 0; i < an.st.size(); i++) {
                    CardStats st = an.st.get(i);
                    if (st.isru == null || !Cards.operational(an, i)) continue;
                    int isru = isruAt(g, p, node, an, i).r;
                    if (isru > water) continue;
                    boolean dharma = "crew".equals(st.deck) && s.cards.get(i).glory != null && StateOps.privilegeActive(g, p, "dharmaRefuel");
                    List<String> mods = new ArrayList<>();
                    if (dharma) mods.add("Dharma");
                    if (scav != null) mods.add("Scavenging");
                    for (int m = Colonists.colocated(g, p, node, "miner"); m > 0; m--) mods.add("Miner"); // 2C1a
                    RefuelOpt o = new RefuelOpt();
                    o.kind = "isru";
                    o.key = key;
                    o.idx = i;
                    o.node = node;
                    setYield(g, p, o, 1 + water - isru, mods, node, false);
                    o.label = "ISRU refuel with " + st.name + " (ISRU " + isru + ", hydration " + water + refuelsNote(mods) + yieldNote(o, false) + ")";
                    out.add(o);
                }
                Site site = g.sites.get(node);
                if (site != null && site.factory && site.claim != null) {
                    // SCAVENGING counts as one more refuel of a Factory's too.
                    List<String> base = new ArrayList<>();
                    if (scav != null) base.add("Scavenging");
                    for (int m = Colonists.colocated(g, p, node, "miner"); m > 0; m--) base.add("Miner"); // 2C1a: one extra refuel per Colocated miner
                    for (boolean iso : new boolean[]{false, true}) {
                        if (iso && !isotopeSite(g, p, N)) continue;
                        List<String> mods = new ArrayList<>(base);
                        if (iso && Colonists.has(g, p, "doubleIsotope")) mods.add("Alchemist"); // 2C4: double isotope refuel = one more refuel
                        if (iso) futureIsotope(g, p, mods);
                        RefuelOpt o = new RefuelOpt();
                        o.kind = "factory";
                        o.key = key;
                        o.node = node;
                        setYield(g, p, o, iso ? ISOTOPE_REFUEL_FTS : FACTORY_REFUEL_FTS, mods, node, iso);
                        if (iso) o.grade = "isotope";
                        String what = o.fts + (iso ? (o.fts == 1 ? " isotope FT" : " isotope FTs") : " water FTs") + refuelsNote(mods) + yieldNote(o, iso);
                        o.label = (iso ? "Isotope factory refuel (" : "Factory refuel (") + what + ")";
                        if (site.claim != p.idx) {
                            o.owner = site.claim;
                            o.hijack = StateOps.felonyAt(g, p, node, false);
                            o.label = (iso ? "Isotope factory refuel at " : "Factory refuel at ") + g.players.get(site.claim).name + "'s Factory (" + what + ")";
                        }
                        out.add(o);
                    }
                }
            }
            if ("aero".equals(N.haz)) {
                int ae = -1;
                for (int i = 0; i < an.st.size(); i++) if (an.st.get(i).ab("airEater") && Cards.operational(an, i)) { ae = i; break; }
                if (ae >= 0 || Contracts.has(g, p, "airEater") > 0) { // the Refueling Trawler gives the Air-eater to any Stack
                    double cons = 5;
                    for (CardStats x : an.st) if (x.thrust != null) cons = Math.min(cons, x.thrust.f);
                    // Five minus fuel consumption, dropping the fraction (I5c example: 1/2 -> 5 FTs).
                    int fts = Math.max(0, 5 - (int) Math.floor(cons));
                    if (fts > 0) {
                        RefuelOpt o = new RefuelOpt();
                        o.kind = "airEater";
                        o.key = key;
                        o.node = node;
                        o.fts = fts;
                        o.label = "Air-Eater scoop (" + fts + " FTs, Hazard Roll)";
                        out.add(o);
                    }
                }
            }
        }
        // 1C1 (Modules 1+2): an isotope factory refuel may take place at the player's Anchored Bernal that has a Dirtside Factory of theirs of the iso-standard type.
        if (StateOps.hasModule(g, "m1") && StateOps.hasModule(g, "m2")) {
            for (String bk : BernalStack.KEYS) {
                Stack b = p.stacks.get(bk);
                if (!BernalStack.isAnchored(b) || BernalStack.isHomeOrbit(b.node)) continue;
                for (BernalStack.Dirtside d : BernalStack.dirtsidesOf(g, p.idx, bk)) {
                    Site ds = g.sites.get(d.site());
                    if (ds == null || ds.claim == null || ds.claim != p.idx || !isotopeSite(g, p, map().node(d.site()))) continue;
                    List<String> mods = new ArrayList<>();
                    for (int m = Colonists.colocated(g, p, d.site(), "miner"); m > 0; m--) mods.add("Miner"); // 2C1a: miners at the Bernal count too
                    if (Colonists.has(g, p, "doubleIsotope")) mods.add("Alchemist");
                    futureIsotope(g, p, mods);
                    RefuelOpt o = new RefuelOpt();
                    o.kind = "factory";
                    o.key = bk;
                    o.node = d.site();
                    o.grade = "isotope";
                    setYield(g, p, o, ISOTOPE_REFUEL_FTS, mods, d.site(), true);
                    o.label = "Isotope factory refuel at the Dirtside " + map().name(d.site()) + " into the " + STACK_NAME.get(bk) + " (" + Fmt.plural(o.fts, "isotope FT") + refuelsNote(mods) + yieldNote(o, true) + ")";
                    out.add(o);
                }
            }
        }
        // A Factory needs no stack of yours on its Site: its FTs can start a new Outpost there
        // (I5b, E6c "Fuel Outpost"), like ET production (I8). Hijacking still needs your Human.
        for (String id : freeOutpostKey(p) == null ? List.<String>of() : StateOps.siteIds(g)) {
            Site site = g.sites.get(id);
            if (!site.factory || site.claim == null || !StateOps.ownStackKeysAt(p, id).isEmpty()) continue;
            for (boolean iso : new boolean[]{false, true}) {
                if (iso && !isotopeSite(g, p, map().node(id))) continue;
                RefuelOpt o = new RefuelOpt();
                o.kind = "factory";
                o.node = id;
                List<String> mods = new ArrayList<>();
                for (int m = Colonists.colocated(g, p, id, "miner"); m > 0; m--) mods.add("Miner");
                if (iso && Colonists.has(g, p, "doubleIsotope")) mods.add("Alchemist");
                if (iso) futureIsotope(g, p, mods);
                setYield(g, p, o, iso ? ISOTOPE_REFUEL_FTS : FACTORY_REFUEL_FTS, mods, id, iso);
                if (iso) o.grade = "isotope";
                String what = o.fts + (iso ? " isotope FT" : " water FTs") + yieldNote(o, iso);
                o.label = (iso ? "Isotope factory refuel (" : "Factory refuel (") + what + ") into a new Outpost";
                if (site.claim != p.idx) {
                    o.owner = site.claim;
                    o.hijack = StateOps.felonyAt(g, p, id, false);
                    o.label = (iso ? "Isotope factory refuel at " : "Factory refuel at ") + g.players.get(site.claim).name + "'s Factory (" + what + ") into a new Outpost";
                }
                out.add(o);
            }
        }
        return out;
    }

    /** 1C1: a factory refuel gives isotope only at a Site whose spectral type is the player's iso-standard (1C-b). */
    /** A Factory refuel on {@code node} makes isotope FTs for {@code p} (a Factory there, of p's iso-standard or with the Iso-Exchange; change 304). */
    public static boolean isotopeRefuelOn(GameState g, Player p, String node) {
        GameMap.Node n = map().node(node);
        Site site = g.sites.get(node);
        return n != null && site != null && site.factory && site.claim != null && isotopeSite(g, p, n);
    }

    private static boolean isotopeSite(GameState g, Player p, GameMap.Node site) {
        return p.isoStd != null && (p.isoStd.equals(site.spec) || Contracts.has(g, p, "isotopeAnyFactory") > 0); // Iso-Exchange: your isostandard at any Factory
    }

    /** use: "permission" | "hijack" when refuelling at an opponent's Factory. */
    public static void refuel(GameState g, int optIndex, String target, boolean finao, String use) { refuel(g, optIndex, target, finao, use, false); }

    /** The Refueling Trawler (4B2f): an Air-eater refuel as a free action, once a Turn. */
    public static void airEaterFree(GameState g, int optIndex, String target, boolean finao) {
        Actions.requireFree(g);
        check(g.contracts != null && Contracts.has(g, me(g), "airEater") > 0, "Air-eater refueling as a free action is the Refueling Trawler contract's Ability.");
        check(!Boolean.TRUE.equals(g.turn.airEater), "The free Air-eater refuel is once a Turn.");
        List<RefuelOpt> opts = refuelOptions(g);
        check(optIndex >= 0 && optIndex < opts.size() && "airEater".equals(opts.get(optIndex).kind), "That is not an Air-eater refuel.");
        g.turn.airEater = true;
        refuel(g, optIndex, target, finao, null, true);
    }

    private static void refuel(GameState g, int optIndex, String target, boolean finao, String use, boolean free) {
        if (!free) requireOp(g);
        Player p = me(g);
        boolean bankMove = target != null && target.endsWith("+bank"); // LIC Scan: the client asks for 1 Isotope to the Bank
        if (bankMove) target = target.substring(0, target.length() - 5);
        List<RefuelOpt> opts = refuelOptions(g);
        check(optIndex >= 0 && optIndex < opts.size(), "That refuel is not possible.");
        RefuelOpt opt = opts.get(optIndex);
        if (opt.owner != null) useOpponentFactory(g, p, opt.owner, opt.node, opt.hijack, use, "factory refuel");
        if (!free) done(g, "refuel");
        Integer cardUid = opt.idx != null ? p.stacks.get(opt.key).cards.get(opt.idx).uid : null;
        if (opt.key != null) {
            Actions.glitchRoll(g, p.idx, opt.key, "site refuel");
            StateOps.cleanupStacks(g, p);
            if (p.stacks.get(opt.key) == null) return;
        }
        if (cardUid != null && indexOfUid(p.stacks.get(opt.key), cardUid) < 0) {
            Dice.log(g, "The Glitch knocked out the refuelling card: the operation fails.", null, "bad");
            return;
        }
        if (opt.kind.equals("airEater")) {
            if (Actions.hazardRoll(g, p.idx, opt.key, finao, "air-eater").lost()) return;
            Stack st = p.stacks.get(opt.key);
            Cards.Analysis an = Cards.analyze(st.cards, map().zoneOf(opt.node));
            for (int i = 0; i < an.st.size(); i++) if (an.st.get(i).ab("airEater") && Cards.operational(an, i)) { cardUid = st.cards.get(i).uid; break; }
        }
        if (cardUid != null) coolUsedCard(g, p, opt.key, cardUid);
        boolean iso = "isotope".equals(opt.grade);
        String t = placeFts(g, p, opt.node, target == null || target.isEmpty() ? (opt.key != null ? opt.key : "new") : target, opt.fts, iso);
        Dice.log(g, p.name + ": " + opt.label + " -> " + (iso ? Fmt.plural(opt.fts, "isotope FT") : opt.fts + " FTs") + " into " + STACK_NAME.get(t) + ".", null, "good");
        int bonus = "factory".equals(opt.kind) && !"leo".equals(t) ? Contracts.has(g, p, "isotopeRefuel") : 0; // Isotope Fueling Station: 1 Isotope more after a factory refuel
        if (bonus > 0 && p.isoStd != null) {
            StateOps.addIsoFts(p, t, bonus);
            StateOps.syncFuelDry(p, t);
            Dice.log(g, p.name + " gains " + bonus + " Isotope at that Factory (Isotope Fueling Station).", p.idx, "good");
        }
        if (iso && "factory".equals(opt.kind) && Isobank.enabled(g) && !Isobank.on(g)) Isobank.monetizeFactory(g, p, opt.node, t); // 4D1a: the first Isotope produced
        if (iso && "factory".equals(opt.kind) && Isobank.on(g) && StateOps.stackIsoFts(p, t) > 0 && Futures.has(g, p, "licScan") && bankMove) { // LIC Scan Future: 1 of them to your Bank
            StateOps.addIsoFts(p, t, -1);
            StateOps.syncFuelDry(p, t);
            Isobank.addBank(p, 1);
            Dice.log(g, p.name + " moves 1 of the Isotopes to their Bank (LIC Scan).", p.idx, "good");
        }
    }

    private static int indexOfUid(Stack s, int uid) {
        if (s != null) for (int i = 0; i < s.cards.size(); i++) if (s.cards.get(i).uid != null && s.cards.get(i).uid == uid) return i;
        return -1;
    }

    /** The card used by an Operation takes the cooling of its support chain (J4b): Heatsink Fountains may flip. */
    private static void coolUsedCard(GameState g, Player p, String key, int uid) {
        Stack s = p.stacks.get(key);
        int i = indexOfUid(s, uid);
        if (i < 0) return;
        Cards.Analysis an = Cards.analyze(s.cards, map().zoneOf(StateOps.stackNode(p, key)));
        Actions.useCooling(g, p, key, Cards.chainTherms(an, Cards.chain(an, i, null)), 0, false);
    }

    /* I6 Prospect */
    private static final Pattern LUNA = Pattern.compile("^Luna", Pattern.CASE_INSENSITIVE);
    private static final Pattern AEROSTAT = Pattern.compile("aerostat", Pattern.CASE_INSENSITIVE);

    public static boolean isLuna(String id) { String n = map().node(id).name; return LUNA.matcher(n == null ? "" : n).find(); }

    public static boolean isAerostat(String id) { String n = map().node(id).name; return AEROSTAT.matcher(n == null ? "" : n).find(); }

    private static boolean hasPushOpt(GameState g, Player p) { return StateOps.hasPowersat(g, p); }

    /** The ability value of an Operational card with ability `key` in the player's stacks at node, or null. */
    public static JsonElement colocatedAbility(GameState g, Player p, String node, String key) {
        for (String k : StateOps.ownStackKeysAt(p, node)) {
            Cards.Analysis an = Cards.analyze(p.stacks.get(k).cards, map().zoneOf(node));
            for (int i = 0; i < an.st.size(); i++) {
                if (an.st.get(i).ab(key) && Cards.operational(an, i)) return an.st.get(i).abValue(key);
            }
        }
        return null;
    }

    /**
     * The effective ISRU rating of card i of a stack at node: Colocated (any of the player's
     * stacks on that Space) DIVINING NUBOTS -1 and, at an Aerostat Site, SCOOP -2 (I6.1).
     */
    static Cards.IsruInfo isruAt(GameState g, Player p, String node, Cards.Analysis an, int i) {
        boolean assay = colocatedAbility(g, p, node, "assay") != null;
        int scoop = 0;
        if (isAerostat(node)) {
            JsonElement v = colocatedAbility(g, p, node, "scoopIsru");
            if (v != null && v.isJsonPrimitive()) scoop = Math.min(0, v.getAsInt());
        }
        Cards.IsruInfo info = Cards.isru(an, i, hasPushOpt(g, p), assay, scoop);
        if (info != null && "robonaut".equals(an.st.get(i).deck)) info.r = Math.max(0, info.r - Contracts.has(g, p, "robonautIsru")); // Warden Proving Ground: your robonauts are -1 ISRU
        return info;
    }

    /**
     * Site Hydration, raised by an Operational SCOOP (Atmospheric Scoop): it makes the
     * Aerostat Sites Colocated with it or Adjacent to its Space Hydration 2.
     */
    public static int siteWater(GameState g, Player p, String siteId) {
        GameMap.Node T = map().node(siteId);
        int w = T.water;
        if (isAerostat(siteId)) {
            for (String k : StateOps.STACKS) {
                if (p.stacks.get(k) == null) continue;
                String x = StateOps.stackNode(p, k);
                if (x == null || !(x.equals(siteId) || map().adjacentSites(x).contains(siteId))) continue;
                JsonElement v = colocatedAbility(g, p, x, "scoopHydration");
                if (v != null && v.isJsonPrimitive() && v.getAsDouble() != 0) { w = Math.max(w, v.getAsInt()); break; }
            }
        }
        return w;
    }

    /** Sum of size-roll modifiers from Colocated abilities (Thorium Breeder, Foamed Nickel, Comet Lichen, Superlens). */
    public static int sizeRollMod(GameState g, Player p, String node, String siteId, boolean raygun) {
        int mod = 0;
        String spec = map().node(siteId).spec;
        for (String k : StateOps.ownStackKeysAt(p, node)) {
            Cards.Analysis an = Cards.analyze(p.stacks.get(k).cards, map().zoneOf(node));
            for (int i = 0; i < an.st.size(); i++) {
                JsonElement sr = an.st.get(i).abValue("sizeRoll");
                if (sr == null || !sr.isJsonObject() || !Cards.operational(an, i)) continue;
                JsonObject o = sr.getAsJsonObject();
                if (o.has("spec") && !o.get("spec").isJsonNull() && !o.get("spec").getAsString().equals(spec)) continue;
                if (o.has("raygun") && o.get("raygun").getAsBoolean() && !raygun) continue;
                mod += o.get("mod").getAsInt();
            }
        }
        return mod + Colonists.sizeRollMod(g, p, node, siteId); // 2C4: promoted Colonists
    }

    public static final class ProspectOpt {
        public String key;
        public int idx;
        public String node;
        public int isru;
        public String kind;
        public List<String> kinds;
        public boolean raygun;
        public String name;
        public List<String> targets;
        /** The card has a Nanites re-roll (I6a); set only when true. */
        public Boolean reroll;
    }

    /** A Site whose Size Roll cannot fail (I6: Size 6 and above, the Kreutz Sungrazer). */
    public static boolean sureProspect(GameMap.Node t) { return t.size >= 6 || "Kreutz Sungrazer".equals(t.name); }

    /** The effective ISRU of card i on a stack of {@code cards} alone, on no Space yet (a kit being planned): its own assay card, the push option, the contract. */
    public static int isruOnStack(GameState g, Player p, List<CardInst> cards, String zone, int i) {
        Cards.Analysis an = Cards.analyze(cards, zone);
        boolean assay = false;
        for (int k = 0; k < an.st.size(); k++) if (an.st.get(k).ab("assay") && Cards.operational(an, k)) assay = true;
        Cards.IsruInfo info = Cards.isru(an, i, hasPushOpt(g, p), assay, 0);
        if (info == null) return 99;
        return "robonaut".equals(an.st.get(i).deck) ? Math.max(0, info.r - Contracts.has(g, p, "robonautIsru")) : info.r;
    }

    public static List<ProspectOpt> prospectOptions(GameState g) {
        return prospectOptions(g, me(g), StateOps.STACKS);
    }

    /** The options of one stack of {@code p}, the player's turn or not (the bot's reading of a stack it plans to fly there). */
    public static List<ProspectOpt> prospectOptions(GameState g, Player p, String key) {
        return prospectOptions(g, p, List.of(key));
    }

    private static List<ProspectOpt> prospectOptions(GameState g, Player p, Iterable<String> keys) {
        List<ProspectOpt> out = new ArrayList<>();
        for (String key : keys) {
            Stack s = p.stacks.get(key);
            if (s == null || key.equals("leo")) continue;
            String node = StateOps.stackNode(p, key);
            GameMap.Node N = map().node(node);
            Cards.Analysis an = Cards.analyze(s.cards, N.z);
            for (int i = 0; i < an.st.size(); i++) {
                CardStats st = an.st.get(i);
                if (st.isru == null || !Cards.operational(an, i)) continue;
                Cards.IsruInfo isru = isruAt(g, p, node, an, i);
                boolean raygun = isru.kinds.contains("raygun");
                List<String> targets = new ArrayList<>();
                if (N.t.equals("site")) targets.add(node);
                if (raygun) {
                    // Opaque atmospheres: an Atmospheric Site is prospected at range zero only (I6a).
                    for (String id : map().adjacentSites(node)) {
                        if (!map().node(id).atmo) targets.add(id);
                    }
                }
                List<String> ok = new ArrayList<>();
                for (String id : targets) {
                    Site site = g.sites.get(id);
                    int rr = isru.r - (map().node(id).name != null && map().node(id).name.startsWith("Mercury") ? Contracts.has(g, p, "isruMercury") : 0); // Closest Planet: -1 ISRU when prospecting Mercury
                    if (!(site != null && (site.claim != null || site.busted)) && Math.max(0, rr) <= siteWater(g, p, id) + (id.equals(node) ? Augmentations.hydration(g, p, node) : 0)) ok.add(id); // goo chit: +1 Hydration at the Colocated Site
                }
                if (!ok.isEmpty()) {
                    ProspectOpt o = new ProspectOpt();
                    o.key = key;
                    o.idx = i;
                    o.node = node;
                    o.isru = isru.r;
                    o.kind = isru.k;
                    o.kinds = isru.kinds;
                    o.raygun = raygun;
                    o.name = st.name;
                    o.targets = ok;
                    if (st.ab("reroll")) o.reroll = true;
                    out.add(o);
                }
            }
        }
        return out;
    }

    public static void prospect(GameState g, int optIndex, List<String> siteIds, boolean lunaPermission) {
        prospect(g, optIndex, siteIds, lunaPermission, null, null);
    }

    /**
     * vacate: your unindustrialized Claims whose disks may be moved, in this order, when you
     * have no disk left for a success (I6.4). rerollFirst: the Sites the Nanites re-roll
     * should go to first among the failures (I6a: all rolls first, then one failure is
     * re-rolled); by default the failed Site with the best odds.
     */
    public static void prospect(GameState g, int optIndex, List<String> siteIds, boolean lunaPermission, List<String> vacate, List<String> rerollFirst) {
        prospect(g, optIndex, siteIds, lunaPermission, vacate, rerollFirst, false);
    }

    /** {@code free}: a Prospector Colonist Colocated with the stack prospects as its once-per-Turn free action (2C1b): the Operation stays unused. */
    public static void prospect(GameState g, int optIndex, List<String> siteIds, boolean lunaPermission, List<String> vacate, List<String> rerollFirst, boolean free) {
        if (free) Actions.requireFree(g); else requireOp(g);
        Player p = me(g);
        List<ProspectOpt> opts = prospectOptions(g);
        check(optIndex >= 0 && optIndex < opts.size(), "That prospect is not possible.");
        ProspectOpt opt = opts.get(optIndex);
        List<String> ids = new ArrayList<>();
        if (siteIds != null) for (String id : siteIds) if (opt.targets.contains(id)) ids.add(id);
        check(!ids.isEmpty(), "Choose a Site to prospect.");
        if (!opt.raygun) ids = new ArrayList<>(ids.subList(0, 1));
        boolean lunaFelony = false;
        for (String id : ids) {
            if (isLuna(id) && g.firstPlayer != p.idx && !lunaPermission && !Contracts.lunaFree(g, p)) {
                // Without permission this is a Felony (glossary: Claim Jump): your Human on the Site, no enemy Human.
                check(StateOps.canFelony(g, p), "Prospecting Luna requires the 1st Player's permission (I6.1).");
                StateOps.Check f = StateOps.felonyAt(g, p, id, false);
                check(f.ok, "Prospecting Luna without the 1st Player's permission is a Felony: " + f.reason + ".");
                lunaFelony = true;
            }
        }
        if (free) Colonists.useFree(g, p, opt.node, "prospector", "a prospect");
        else done(g, "prospect");
        if (lunaFelony) {
            g.turn.felony = true;
            Dice.log(g, "Felony: " + p.name + " prospects Luna without the 1st Player's permission.", null, "bad");
        }
        int uid = p.stacks.get(opt.key).cards.get(opt.idx).uid;
        Actions.glitchRoll(g, p.idx, opt.key, "prospect");
        StateOps.cleanupStacks(g, p);
        Stack s = p.stacks.get(opt.key);
        CardInst card = null;
        if (s != null) for (CardInst c : s.cards) if (c.uid != null && c.uid == uid) { card = c; break; }
        if (card == null) {
            Dice.log(g, "The Glitch knocked out the prospecting card: the operation fails.", null, "bad");
            return;
        }
        coolUsedCard(g, p, opt.key, uid);
        boolean opReroll = Cards.stats(card).ab("reroll");
        List<String> disks = new ArrayList<>(vacate == null ? List.of() : vacate);
        List<String> failed = new ArrayList<>();
        boolean blink = opt.raygun && StateOps.privilegeActive(g, p, "blinkTelescope");
        boolean buggy = opt.kinds != null && opt.kinds.contains("buggy");
        for (int n = 0; n < ids.size(); n++) {
            String id = ids.get(n);
            GameMap.Node T = map().node(id);
            Site site = StateOps.site(g, id);
            int mod = sizeRollMod(g, p, opt.node, id, opt.raygun);
            String modTxt = mod != 0 ? " (" + (mod > 0 ? "+" : "") + mod + ")" : "";
            boolean ok;
            if (sureProspect(T)) {
                ok = true;
                Dice.log(g, map().name(id) + ": Size " + T.size + " - automatic success.");
            } else {
                ok = Dice.d6(g, "Size Roll " + map().name(id) + " (need <= " + T.size + ")" + modTxt, p.idx) + mod <= T.size;
                if (!ok && buggy) ok = Dice.d6(g, "Buggy re-roll " + map().name(id) + modTxt, p.idx) + mod <= T.size;
                if (!ok && blink && n == 0) { blink = false; ok = Dice.d6(g, "Blink Telescope re-roll" + modTxt, p.idx) + mod <= T.size; }
            }
            if (!ok && opReroll) { failed.add(id); continue; } // the Nanites re-roll is chosen after all rolls
            settleProspect(g, p, id, ok, disks);
        }
        if (!failed.isEmpty()) {
            String target = null;
            if (rerollFirst != null) for (String id : rerollFirst) if (failed.contains(id)) { target = id; break; }
            if (target == null) {
                int best = Integer.MIN_VALUE;
                for (String id : failed) {
                    int odds = map().node(id).size - sizeRollMod(g, p, opt.node, id, opt.raygun);
                    if (odds > best) { best = odds; target = id; }
                }
            }
            GameMap.Node T = map().node(target);
            int mod = sizeRollMod(g, p, opt.node, target, opt.raygun);
            String modTxt = mod != 0 ? " (" + (mod > 0 ? "+" : "") + mod + ")" : "";
            boolean ok = Dice.d6(g, "Nanites re-roll " + map().name(target) + modTxt, p.idx) + mod <= T.size;
            for (String id : failed) settleProspect(g, p, id, id.equals(target) && ok, disks);
        }
    }

    /** I6.4 / I6.5: a Claim (moving a disk from `disks` if none is left) or a Busted Site. */
    static void settleProspect(GameState g, Player p, String id, boolean ok, List<String> disks) {
        Site site = StateOps.site(g, id);
        if (!ok) {
            site.busted = true;
            Dice.log(g, map().name(id) + " is Busted.", null, "bad");
            return;
        }
        if (StateOps.claimDisksUsed(g, p.idx) >= 9) {
            String from = null;
            while (from == null && !disks.isEmpty()) {
                String v = disks.remove(0);
                Site vs = g.sites.get(v);
                if (vs != null && vs.claim != null && vs.claim == p.idx && !vs.factory && !v.equals(id)) from = v;
            }
            if (from == null) {
                Dice.log(g, "No Claim disks left: success wasted (free a disk first).", null, "bad");
                return;
            }
            g.sites.get(from).claim = null;
            Dice.log(g, p.name + " moves a Claim disk from " + map().name(from) + " (I6.4).");
        }
        site.claim = p.idx;
        Dice.log(g, p.name + " claims " + map().name(id) + "!", null, "good");
        payTaxes(g, "new Claim");
    }

    /* MINE REVIVAL (Termite Nest, a card Operation) */

    public static final class MineRevivalOpt {
        public String key;
        public String node;
        /** Zombie Wanderers (M4): the uid of the promoted Colonist that is decommissioned to do it; null for a Termite Nest. */
        public Integer zombie;
    }

    /** Busted Sites of Size 2+ where one of the player's stacks holds an Operational Termite Nest. */
    public static List<MineRevivalOpt> mineRevivalOptions(GameState g) {
        Player p = me(g);
        List<MineRevivalOpt> out = new ArrayList<>();
        for (String key : StateOps.STACKS) {
            Stack s = p.stacks.get(key);
            if (s == null || key.equals("leo")) continue;
            String node = StateOps.stackNode(p, key);
            GameMap.Node N = map().node(node);
            Site site = g.sites.get(node);
            if (N == null || !N.isSite() || N.size < 2 || site == null || !site.busted) continue;
            if (out.stream().anyMatch(o -> o.node.equals(node))) continue;
            Cards.Analysis an = Cards.analyze(s.cards, N.z);
            for (int i = 0; i < an.st.size(); i++) {
                if (an.st.get(i).ab("mineRevival") && Cards.operational(an, i)) {
                    MineRevivalOpt o = new MineRevivalOpt();
                    o.key = key;
                    o.node = node;
                    out.add(o);
                    break;
                }
            }
            if (StateOps.hasModule(g, "m4")) { // Zombie Wanderers (M4): a promoted one Colocated, decommissioned for the same effect
                for (Colonists.Held h : Colonists.inPlay(p)) {
                    if (!h.key().equals(key) || !Colonists.hasKey(h.card(), "zombieClaim")) continue;
                    MineRevivalOpt o = new MineRevivalOpt();
                    o.key = key;
                    o.node = node;
                    o.zombie = h.card().uid;
                    out.add(o);
                }
            }
        }
        return out;
    }

    /**
     * MINE REVIVAL: as the Operation, remove the busted disk from a Colocated Site of Size 2+
     * and place your Claim there (moving a disk from {@code vacate} when none is left, I6.4).
     */
    public static void mineRevival(GameState g, int optIndex, List<String> vacate) {
        requireOp(g);
        Player p = me(g);
        List<MineRevivalOpt> opts = mineRevivalOptions(g);
        check(optIndex >= 0 && optIndex < opts.size(), "Mine Revival needs an Operational Termite Nest (or a promoted Zombie Wanderers) on a Busted Site of Size 2+.");
        MineRevivalOpt o = opts.get(optIndex);
        List<String> disks = new ArrayList<>(vacate == null ? List.of() : vacate);
        boolean diskFree = StateOps.claimDisksUsed(g, p.idx) < 9 || disks.stream().anyMatch(v -> {
            Site vs = g.sites.get(v);
            return vs != null && vs.claim != null && vs.claim == p.idx && !vs.factory;
        });
        check(diskFree, "No Claim disk left: take one from an unindustrialized Claim of yours (I6.4).");
        done(g, "mineRevival");
        StateOps.site(g, o.node).busted = false;
        if (o.zombie != null) {
            Dice.log(g, p.name + "'s Zombie Wanderers are decommissioned to revive the busted mine on " + map().name(o.node) + ".", null, "good");
            Colonists.Held z = Colonists.find(p, o.zombie);
            if (z != null) Actions.decommission(g, p.idx, z.key(), z.idx(), Actions.Decom.of(false, false, "zombie wanderers"));
        } else Dice.log(g, p.name + "'s Termite Nest revives the busted mine on " + map().name(o.node) + " (MINE REVIVAL).", null, "good");
        settleProspect(g, p, o.node, true, disks);
        if (o.zombie != null) StateOps.cleanupStacks(g, p);
    }

    /* I7 Industrialize */
    public static final class IndustrializeOpt {
        public String key;
        public String node;
        public List<Integer> robos;
        public List<Integer> refs;
        public List<Integer> arcology;
        public Cards.Analysis an;
        /** JELLYBOTS: a Colocated Operational Solid Flame makes this industrialization a free action (null otherwise: wire format). */
        public Boolean free;
    }

    public static List<IndustrializeOpt> industrializeOptions(GameState g) {
        Player p = me(g);
        List<IndustrializeOpt> out = new ArrayList<>();
        for (String key : StateOps.STACKS) {
            Stack s = p.stacks.get(key);
            if (s == null || key.equals("leo")) continue;
            String node = StateOps.stackNode(p, key);
            Site site = g.sites.get(node);
            if (site == null || site.claim == null || site.claim != p.idx || site.factory) continue;
            Cards.Analysis an = Cards.analyze(forIndustrialization(s.cards), map().zoneOf(node));
            List<Integer> robos = new ArrayList<>(), refs = new ArrayList<>();
            for (int i = 0; i < an.st.size(); i++) {
                if (!an.supported[i]) continue;
                if ("robonaut".equals(an.st.get(i).deck)) robos.add(i);
                if ("refinery".equals(an.st.get(i).deck)) refs.add(i);
            }
            // ARCOLOGY (Solar Carbotherm): no robonaut needed in the Mercury, Venus and Earth zones.
            boolean inner = List.of("mercury", "venus", "earth").contains(map().zoneOf(node));
            List<Integer> arcology = new ArrayList<>();
            if (inner) for (int i : refs) if (an.st.get(i).ab("arcology")) arcology.add(i);
            if (!refs.isEmpty() && (!robos.isEmpty() || !arcology.isEmpty())) {
                IndustrializeOpt o = new IndustrializeOpt();
                o.key = key;
                o.node = node;
                o.robos = robos;
                o.refs = refs;
                o.arcology = arcology;
                o.an = an;
                if (colocatedAbility(g, p, node, "jellybots") != null || Colonists.freeUnused(g, p, node, "industrialist") != null) o.free = true; // jellybots, or a Colocated Industrialist (2C1c)
                out.add(o);
            }
        }
        return out;
    }

    /**
     * The stack as industrialization sees it: cards that "cannot be used during
     * industrialization" (Magnetoshell Plasma Parachute) support nothing there.
     */
    static List<CardInst> forIndustrialization(List<CardInst> cards) {
        if (cards.stream().noneMatch(c -> Cards.stats(c).ab("noIndustrialize"))) return cards;
        List<CardInst> out = new ArrayList<>();
        for (CardInst c : cards) {
            if (!Cards.stats(c).ab("noIndustrialize")) { out.add(c); continue; }
            CardInst x = com.hf4all.game.util.Json.read(com.hf4all.game.util.Json.write(c), CardInst.class);
            x.nonOp = true;
            out.add(x);
        }
        return out;
    }

    public static void industrialize(GameState g, int optIndex, Integer robo, int ref) { industrialize(g, optIndex, robo, ref, null); }

    /**
     * I7 with the supports the player picked ({@code choice}: "k:type" -> card index, as for an engine, J1c): those of the robonaut's and the
     * refinery's chains are decommissioned; an unpicked slot takes the automatic provider.
     */
    public static void industrialize(GameState g, int optIndex, Integer robo, int ref, Map<String, Integer> choice) {
        Player p = me(g);
        List<IndustrializeOpt> opts = industrializeOptions(g);
        IndustrializeOpt opt = optIndex >= 0 && optIndex < opts.size() ? opts.get(optIndex) : null;
        // JELLYBOTS: Colocated industrialization is a free action (it does not use the Operation).
        boolean free = opt != null && Boolean.TRUE.equals(opt.free);
        if (free) Actions.requireFree(g);
        else requireOp(g);
        boolean noRobo = robo == null || robo < 0;
        check(opt != null && opt.refs.contains(ref) && (noRobo ? opt.arcology.contains(ref) : opt.robos.contains(robo)),
                "Pick an Operational robonaut and refinery" + (opt != null && !opt.arcology.isEmpty() ? " (or an ARCOLOGY refinery alone)" : "") + ".");
        List<Integer> used = new ArrayList<>();
        for (int card : noRobo ? List.of(ref) : List.of(robo, ref)) {
            Cards.ChainResult cr = Cards.chainSlots(opt.an, card, null, choice);
            for (Cards.Slot sl : cr.slots) check(!sl.invalid, "That card cannot support " + opt.an.st.get(sl.k).name + " (J1c).");
            used.addAll(cr.chain);
        }
        int cubes = Politics.cubesInUse(g, p.idx); // Factory cubes (Module 1: Mobile Factories and carried cubes too); with Module 0 also delegates and the Sunspot Cube
        check(cubes < Politics.CUBES, Politics.active(g) ? "All 7 cubes (Factories, delegates, Sunspot Cube) are in use (I7f): discard a delegate or a Factory first (G6a, not a colonized Factory)."
                : "All 7 Factory cubes are in use (I7f): discard one first (G6a, not a colonized Factory).");
        if (free) {
            if (colocatedAbility(g, p, opt.node, "jellybots") != null) Dice.log(g, p.name + "'s Solid Flame jellybots industrialize as a free action (JELLYBOTS).");
            else Colonists.useFree(g, p, opt.node, "industrialist", "an industrialization");
        } else done(g, "industrialize");
        Stack s = p.stacks.get(opt.key);
        java.util.Set<Integer> uids = new java.util.HashSet<>();
        for (int i : used) uids.add(s.cards.get(i).uid);
        Integer robUid = noRobo ? null : s.cards.get(robo).uid;
        int refUid = s.cards.get(ref).uid;
        CardStats refStats = opt.an.st.get(ref);
        Actions.glitchRoll(g, p.idx, opt.key, "industrialize");
        Stack s2 = p.stacks.get(opt.key);
        boolean robLost = !noRobo && (s2 == null || s2.cards.stream().noneMatch(c -> c.uid != null && c.uid.equals(robUid)));
        boolean refLost = s2 == null || s2.cards.stream().noneMatch(c -> c.uid != null && c.uid == refUid);
        if (s2 == null || robLost || refLost) {
            Dice.log(g, "The Glitch destroyed the equipment: industrialization fails.", null, "bad");
            GameEvents.emit(g, "Industrialize", p.idx).put("site", opt.node).put("spec", map().node(opt.node).spec).put("free", free).put("ok", false);
            StateOps.cleanupStacks(g, p);
            return;
        }
        boolean onBoard = false; // 2C3a: a Colonist's on-board reactor / generator used as a support is consumed and forms a Colony
        for (int i = s2.cards.size() - 1; i >= 0; i--) {
            CardInst c = s2.cards.get(i);
            if (c.uid != null && uids.contains(c.uid) && c.crew == null && !"radiator".equals(cards().deckOf(c.id))) {
                if (Colonists.isColonist(c)) onBoard = true;
                Actions.decommission(g, p.idx, opt.key, i, Actions.Decom.of(false, false, "industrialized"));
            }
        }
        Site site = g.sites.get(opt.node);
        site.factory = true;
        if (onBoard && !site.colony) {
            site.colony = true;
            Contracts.colonyBuilt(g, opt.node);
            Dice.log(g, p.name + "'s Colonist is consumed as an on-board support: a Colony dome is placed on " + map().name(opt.node) + " (2C3a).", p.idx, "good");
        }
        GameMap.Node N = map().node(opt.node);
        String spec = N.spec;
        GameEvents.emit(g, "Industrialize", p.idx).put("site", opt.node).put("spec", spec).put("free", free).put("ok", true);
        GameEvents.emit(g, "FactoryBuilt", p.idx).put("site", opt.node).put("spec", spec).put("how", "industrialize");
        Dice.log(g, p.name + " builds a Factory on " + map().name(opt.node) + " (" + spec + " stock price now " + StateOps.stockPrice(g, spec) + ").", null, "good");
        // POWER GIRDLE (non-atmospheric Size 8+) / IONOSAT (Atmospheric): permanent Powersat privilege.
        String ps = refStats.abString("powersatOnIndustrialize");
        if (("size8".equals(ps) && !N.atmo && N.size >= 8) || ("atmo".equals(ps) && N.atmo)) {
            p.powersat = true;
            Dice.log(g, p.name + " permanently gains the Powersat faction privilege.", null, "good");
        }
        payTaxes(g, "new Factory");
        StateOps.cleanupStacks(g, p);
    }

    /* I8 ET production */
    public static final class EtCard {
        public String cid;
        public int i;
        /** A card in one of the player's stacks ({@link EtOpt#stackCards}): the stack and its index there; null for a Hand card. */
        public String key;
        public Integer idx;
        public EtCard() {}
        public EtCard(String cid, int i) { this.cid = cid; this.i = i; }
    }

    public static final class EtOpt {
        public String node;
        public String spec;
        public List<EtCard> cards;
        /**
         * Cards of the player's stacks (anywhere) that could be produced here once voluntarily decommissioned to the Hand (G6, a free action):
         * the client sends actions.voluntaryDecommission then this Operation in one step. No Humans, Colonists, contracts, Bernals or Freighters.
         */
        public List<EtCard> stackCards;
        /** Module 2 (2C1d): the Engineer Colonists present at the Factory (or its Bernal) - one extra card each in the same Operation. */
        public int engineers;
        public Integer owner;
        public StateOps.Check hijack;
    }

    public static List<EtOpt> etOptions(GameState g) {
        Player p = me(g);
        List<EtOpt> own = new ArrayList<>(), other = new ArrayList<>();
        for (String id : StateOps.siteIds(g)) {
            Site site = g.sites.get(id);
            if (!site.factory || site.claim == null) continue;
            String spec = map().node(id).spec;
            List<EtCard> list = new ArrayList<>();
            for (int i = 0; i < p.hand.size(); i++) if (etMatches(g, p, id, p.hand.get(i))) list.add(new EtCard(p.hand.get(i), i));
            List<EtCard> fromStacks = new ArrayList<>();
            for (String key : StateOps.STACKS) {
                Stack s = p.stacks.get(key);
                if (s == null) continue;
                for (int i = 0; i < s.cards.size(); i++) {
                    CardInst c = s.cards.get(i);
                    String deck = cards().deckOf(c.id);
                    if (c.crew != null || Colonists.isColonist(c) || Contracts.isContractCard(c) || "bernal".equals(deck) || "freighter".equals(deck) || !etMatches(g, p, id, c.id)) continue;
                    EtCard x = new EtCard(c.id, -1);
                    x.key = key;
                    x.idx = i;
                    fromStacks.add(x);
                }
            }
            EtOpt o = new EtOpt();
            o.node = id;
            o.spec = spec;
            o.cards = list;
            o.stackCards = fromStacks;
            o.engineers = StateOps.hasModule(g, "m2") ? Colonists.colocated(g, p, id, "engineer") : 0;
            if (site.claim != p.idx) {
                o.owner = site.claim;
                o.hijack = StateOps.felonyAt(g, p, id, false);
                other.add(o);
            } else own.add(o);
        }
        own.addAll(other);
        return own;
    }

    /** Can the Factory on Site {@code siteId} make card {@code cardId} on its Black-Side for {@code p} (I8a): the spectral types match. */
    public static boolean etMatches(GameState g, Player p, String siteId, String cardId) {
        if (cards().def(cardId).b == null) return false; // a Bernal has no Black-Side: it is boosted, not ET produced
        String spec = map().node(siteId).spec;
        CardStats b = Cards.sideStats(cardId, "b");
        return spec.equals(b.spec) || "ANY".equals(b.spec) || ("C".equals(b.spec) && (Colonists.has(g, p, "cTypeEt") || Augmentations.cTypeEt(g, p, siteId))); // Blue Goo (2C4): C-type anywhere
    }

    /** use: "permission" | "hijack" when producing at an opponent's Factory. */
    public static void etProduce(GameState g, String node, int handIdx, String target, String orient, String use) { etProduce(g, node, handIdx, target, orient, use, null); }

    /**
     * {@link #etProduce(GameState, String, int, String, String, String)} with Engineers (2C1d): each engineer Colonist present at the Factory
     * (or at the Bernal it is a Dirtside of) makes one extra card of the Factory's spectral type from the Hand in the same Operation
     * ({@code extra}: their Hand indices, at most one per engineer). A Robot Colonist produced here lives against the limit (2C2):
     * it needs an Anchored Bernal and another Colonist is discarded when the limit is exceeded.
     */
    public static void etProduce(GameState g, String node, int handIdx, String target, String orient, String use, List<Integer> extra) {
        requireOp(g);
        Player p = me(g);
        EtOpt opt = null;
        for (EtOpt o : etOptions(g)) if (o.node.equals(node)) { opt = o; break; }
        check(opt != null, "There is no Factory there.");
        check(opt.cards.stream().anyMatch(x -> x.i == handIdx), "That card does not match the Factory's spectral type (I8a).");
        if (opt.owner != null) useOpponentFactory(g, p, opt.owner, opt.node, opt.hijack, use, "ET production");
        String id = p.hand.get(handIdx);
        List<String> extraIds = new ArrayList<>();
        if (extra != null && !extra.isEmpty()) {
            check(extra.size() <= Colonists.colocated(g, p, node, "engineer"), "Each extra card needs an Engineer Colonist present at the Factory or its Bernal (2C1d).");
            for (int ei : new java.util.LinkedHashSet<>(extra)) {
                check(ei != handIdx && opt.cards.stream().anyMatch(x -> x.i == ei), "An extra card must match the Factory's spectral type (2C1d).");
                extraIds.add(p.hand.get(ei));
            }
        }
        boolean colonist = Colonists.isColonist(CardInst.patent(id, "b", 0));
        if (colonist) check(Colonists.limit(g, p) >= 1, "A Robot Colonist needs an Anchored Bernal to live in (2C2).");
        boolean viaBernal = false;
        if (FreighterStack.KEY.equals(target) && p.stacks.freighter == null) {
            // 1Ba / I8: a produced Freighter card may start a new Freighter Stack at the Factory.
            check("freighter".equals(cards().deckOf(id)), "Only your Freighter card can start a Freighter Stack (1B2).");
            p.stacks.freighter = Stack.at(node);
            Dice.log(g, p.name + " creates a new Freighter Stack at " + map().name(node) + ".");
        } else if (target != null && target.startsWith("new:")) {
            // 2A7e: an ET production at a Dirtside Factory may put the product in a new Outpost at the Bernal Stack.
            String bk = target.substring(4);
            check(BernalStack.isKey(bk) && BernalStack.isDirtsideOf(g, p.idx, bk, node), "That Factory is not a Dirtside of your Bernal.");
            String k = freeOutpostKey(p);
            check(k != null, "Both Outposts are in use: pick an existing stack.");
            p.stacks.set(k, Stack.at(p.stacks.get(bk).node));
            target = k;
            viaBernal = true;
        } else if (target == null || target.isEmpty() || target.equals("new")) {
            String k = freeOutpostKey(p);
            check(k != null, "Both Outposts are in use: pick an existing stack at the Factory.");
            p.stacks.set(k, Stack.at(node));
            target = k;
        }
        // 2A7e: or into the Bernal Stack itself.
        if (target != null && BernalStack.isKey(target) && BernalStack.isDirtsideOf(g, p.idx, target, node)) viaBernal = true;
        check(StateOps.STACKS.contains(target) && p.stacks.get(target) != null && (viaBernal || node.equals(StateOps.stackNode(p, target))), "Target stack is not at the Factory.");
        p.hand.remove(handIdx);
        CardInst inst = CardInst.patent(id, "b", newUid(g));
        if ("radiator".equals(cards().deckOf(id))) inst.orient = "light".equals(orient) ? "light" : "heavy";
        if (target.equals(FreighterStack.KEY)) {
            FreighterStack.checkFactoryLoading(g, p.stacks.freighter.cards, List.of(inst), node); // 1B3b: always met at a Factory
            FreighterStack.checkLoad(p.stacks.freighter, List.of(inst), 0, 0);                   // 1B3a
        }
        if ((target.equals("rocket") || target.equals(FreighterStack.KEY)) && p.stacks.get(target).glitch) {
            // The card comes into play in an Outpost (I8); moving it into the glitched Rocket (or Freighter Stack)
            // is a cargo transfer, a Glitch Trigger (G1h).
            Actions.glitchRoll(g, p.idx, target, "cargo transfer");
            if (p.stacks.get(target) == null) {
                String k = freeOutpostKey(p);
                if (k == null) {
                    p.hand.add(id);
                    Dice.log(g, "The " + STACK_NAME.get(target) + " was lost to the Glitch and no Outpost chit is free: " + Cards.stats(inst).name + " stays in the Hand.", null, "bad");
                    done(g, "etProduction");
                    return;
                }
                p.stacks.set(k, Stack.at(node));
                target = k;
            }
        }
        p.stacks.get(target).cards.add(inst);
        StateOps.syncFuelDry(p, target);
        Dice.log(g, p.name + " ET-produces " + Cards.stats(inst).name + " (Black-Side) on " + map().name(node) + ".", null, "good");
        GameEvents.emit(g, "EtProduce", p.idx).put("site", node).put("spec", map().node(node).spec).put("card", inst.id).put("deck", cards().deckOf(inst.id))
                .put("side", inst.side).put("uid", inst.uid).put("stack", target).put("owner", opt.owner).put("extra", extraIds.isEmpty() ? null : extraIds);
        for (String xid : extraIds) { // 2C1d: one extra card per engineer
            int hi = p.hand.indexOf(xid);
            if (hi < 0) continue;
            p.hand.remove(hi);
            CardInst x = CardInst.patent(xid, "b", newUid(g));
            if ("radiator".equals(cards().deckOf(xid))) x.orient = "heavy";
            p.stacks.get(target).cards.add(x);
            Dice.log(g, "An Engineer makes an extra " + Cards.stats(x).name + " (Black-Side) (2C1d).", p.idx, "good");
            colonist |= Colonists.isColonist(x);
        }
        StateOps.syncFuelDry(p, target);
        if (colonist) Colonists.downsize(g, p, inst.uid, List.of()); // 2C2: a Robot Colonist lives against the limit
        Isotope.sync(g, p); // a GW thruster in space sets the iso-standard (1C-b)
        done(g, "etProduction");
    }

    /* I9 Delivery */
    public static int deliveryCost(String node) {
        return 2 * map().zonesFromEarth(node) + (map().node(node).size >= 7 ? 1 : 0);
    }

    public static final class DeliveryOpt {
        public String key;
        public int idx;
        public String node;
        public int cost;
        public boolean affordable;
        public String name;
    }

    /** The Delivery Operation is not used with Module 1 (1A8). */
    public static final String DELIVERY_NOT_USED = "The delivery operation is not used with Module 1 (1A8).";

    public static List<DeliveryOpt> deliveryOptions(GameState g) {
        List<DeliveryOpt> out = new ArrayList<>();
        if (StateOps.hasModule(g, "m1")) return out;
        Player p = me(g);
        for (String key : StateOps.STACKS) {
            Stack s = p.stacks.get(key);
            if (s == null || key.equals("leo")) continue;
            String node = StateOps.stackNode(p, key);
            Site site = g.sites.get(node);
            if (site == null || !site.factory) continue;
            int cost = deliveryCost(node);
            for (int i = 0; i < s.cards.size(); i++) {
                CardInst c = s.cards.get(i);
                if ("b".equals(c.side) && c.crew == null) {
                    DeliveryOpt o = new DeliveryOpt();
                    o.key = key;
                    o.idx = i;
                    o.node = node;
                    o.cost = cost;
                    o.affordable = s.ftsOr0() >= cost;
                    o.name = Cards.stats(c).name;
                    out.add(o);
                }
            }
        }
        return out;
    }

    public static void deliver(GameState g, int optIndex) {
        check(!StateOps.hasModule(g, "m1"), DELIVERY_NOT_USED);
        requireOp(g);
        War.requireNoEarth(g, "Delivery");
        Player p = me(g);
        List<DeliveryOpt> opts = deliveryOptions(g);
        DeliveryOpt opt = optIndex >= 0 && optIndex < opts.size() ? opts.get(optIndex) : null;
        check(opt != null && opt.affordable, "Delivery needs " + (opt != null ? String.valueOf(opt.cost) : "?") + " FTs in the same stack.");
        done(g, "delivery");
        int uid = p.stacks.get(opt.key).cards.get(opt.idx).uid;
        Actions.glitchRoll(g, p.idx, opt.key, "delivery");
        Stack s = p.stacks.get(opt.key);
        int i = -1;
        if (s != null) for (int j = 0; j < s.cards.size(); j++) if (s.cards.get(j).uid != null && s.cards.get(j).uid == uid) { i = j; break; }
        if (i < 0) {
            Dice.log(g, "The card was lost to the Glitch: nothing delivered.", null, "bad");
            StateOps.cleanupStacks(g, p);
            return;
        }
        check(s.ftsOr0() >= opt.cost, "Not enough FTs after the Glitch.");
        s.fts -= opt.cost;
        CardInst card = s.cards.remove(i);
        p.stacks.leo.cards.add(card);
        StateOps.syncFuelDry(p, opt.key);
        Dice.log(g, p.name + " delivers " + Cards.stats(card).name + " to LEO for " + opt.cost + " FTs.", null, "good");
        StateOps.cleanupStacks(g, p);
    }
}
