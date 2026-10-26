package com.hf4all.game.engine;

import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.ContractRec;
import com.hf4all.game.model.ContractsState;
import com.hf4all.game.model.Enterprise;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Pending;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Score;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static com.hf4all.game.engine.RuleError.check;

/**
 * Module 4 - Exodus, Part 1: contracts (4B). The three contract decks (one per ideology pair) and the Exodus deck, the contract auction that
 * ends a Fundraise (bids in years), the timepiece on the Sunspot Cycle, cash advance and finder's fee, contracts as Hand / Stack cards, the
 * fulfillment free action (the destination check itself is Part 2: {@link #destinationMet}), late fees, default and debt repayment, and the
 * endgame scoring of contracts.
 *
 * <p>State: {@code GameState.contracts} (decks, default chit), {@code Player.contract} (the player's one unfulfilled contract with its
 * timepiece: a player has a single timepiece, so never more than one), {@code Player.enterprises} (fulfilled contracts). All null in a game
 * without Module 4. The card of an unfulfilled contract is in {@code Player.hand} (by id) or in a stack; its side and what it carries are in the record.
 */
public final class Contracts {

    private Contracts() {}

    /** The three ordinary decks, by ideology pair. */
    public static final List<String> PAIRS = List.of("authority-equality", "honor-unity", "individuality-freedom");
    /** The id of the Exodus deck (locked until the isobank is founded, Part 5). */
    public static final String EXODUS = "exodus";
    /** The starting bid of a contract auction in years (4B3e). */
    public static final int START_BID = 10;

    private static CardDb db() { return GameData.get().cards; }
    private static Player me(GameState g) { return g.players.get(g.current); }

    public static boolean active(GameState g) { return g.contracts != null; }

    /** Is this card id a contract (ordinary or Exodus)? */
    public static boolean isContract(String id) {
        String d = id == null ? null : db().deckOf(id);
        return "contract".equals(d) || EXODUS.equals(d);
    }

    public static boolean isContractCard(CardInst c) { return c != null && c.crew == null && isContract(c.id); }

    /** The side data of a contract card: "f" blue, "r" gold. */
    public static CardDb.ContractSide side(String id, String side) { return "r".equals(side) ? db().def(id).r : db().def(id).f; }

    /** The deck a contract belongs to: its ideology pair, or "exodus". */
    public static String deckOf(String id) {
        CardDb.CardDef d = db().def(id);
        return EXODUS.equals(db().deckOf(id)) ? EXODUS : d.pair;
    }

    /** The ideologies of a deck's pair ("honor-unity" -> honor, unity); none for the Exodus deck. */
    public static List<String> ideologies(String deck) { return EXODUS.equals(deck) ? List.of() : List.of(deck.split("-")); }

    /** Is this stack card a manned contract (the Humans on Board icon makes it Human, 4B2d)? */
    public static boolean manned(CardInst c) {
        return isContractCard(c) && Boolean.TRUE.equals(side(c.id, c.side).human);
    }

    /** The contract's name on the side the player holds it. */
    public static String name(GameState g, String id) {
        ContractRec r = recOf(g, id);
        return side(id, r != null ? r.side : "f").name;
    }

    /** The record of the player's contract card {@code id}, or null (a contract in a deck, an enterprise). */
    public static ContractRec recOf(GameState g, String id) {
        for (Player p : g.players) if (p.contract != null && p.contract.id.equals(id)) return p.contract;
        return null;
    }

    /** The Hand cards that count against the academia limit: contracts are not patents (4B2a). */
    public static int patentHand(Player p) {
        int n = 0;
        for (String id : p.hand) if (!isContract(id)) n++;
        return n;
    }

    /** The side a contract in {@code deck} is auctioned on: the deck's (blue until the flip, then gold), a face-up Exodus card's own. */
    public static String deckSide(GameState g, String deck, String id) {
        if (EXODUS.equals(deck)) return g.contracts.exodusSides != null && g.contracts.exodusSides.get(id) != null ? g.contracts.exodusSides.get(id) : "f";
        return Boolean.TRUE.equals(g.contracts.gold) ? "r" : "f";
    }

    /* ------------------------------------------------------------------------------------------------ setup */

    /** Module 4 setup (4A5b, 4A5f): the three decks shuffled blue-side up, the Exodus deck shuffled with a random side up, locked. */
    static void setup(GameState g) {
        ContractsState cs = new ContractsState();
        for (String pair : PAIRS) {
            List<String> ids = new ArrayList<>();
            for (CardDb.CardDef c : db().deck("contract")) if (pair.equals(c.pair)) ids.add(c.id);
            cs.decks.put(pair, Dice.shuffle(g, ids));
        }
        List<String> ex = new ArrayList<>();
        for (CardDb.CardDef c : db().deck("exodus")) ex.add(c.id);
        cs.decks.put(EXODUS, Dice.shuffle(g, ex));
        cs.exodusSides = new LinkedHashMap<>();
        for (String id : cs.decks.get(EXODUS)) cs.exodusSides.put(id, Dice.nextInt(g, 2) == 0 ? "f" : "r");
        g.contracts = cs;
    }

    /** The first isostandard was established (1Cb): the three ordinary decks flip, the bottom card on top, to their gold-side (4B1b). */
    static void isostandardEstablished(GameState g) {
        if (g.contracts == null || Boolean.TRUE.equals(g.contracts.gold)) return;
        g.contracts.gold = true;
        for (String pair : PAIRS) java.util.Collections.reverse(g.contracts.decks.get(pair));
        Dice.log(g, "The first isostandard is established: the contract decks flip to their more ambitious gold-side (isotope upheaval).", null, "event");
    }

    /** Inspiration (K2a): the top card of every contract deck goes to the bottom; the Exodus deck only once it is active (4B1a). */
    static void inspiration(GameState g) {
        if (g.contracts == null) return;
        for (var e : g.contracts.decks.entrySet()) {
            if (EXODUS.equals(e.getKey()) && !Boolean.TRUE.equals(g.contracts.exodusOpen)) continue;
            List<String> d = e.getValue();
            if (!d.isEmpty()) d.add(d.remove(0));
        }
    }

    /** A contract card leaves play for good: to the bottom of its deck (the glossary's Discard). */
    static void discard(GameState g, String id) {
        g.contracts.decks.get(deckOf(id)).add(id);
    }

    /* ------------------------------------------------------------------------------------------------ the auction (4B3) */

    /** The last year of the game: the final Seniority Disk is taken when this year ends. */
    static int lastYear(GameState g) { return g.config.cycles * 12; }

    /** The starting bid in years: 10, or the years left if fewer; never past the end of the game (4B3e). */
    public static int startBid(GameState g) { return Math.max(0, Math.min(START_BID, lastYear(g) - g.year)); }

    public static boolean holdsChit(GameState g, int pi) { return g.contracts != null && g.contracts.defaultHolder != null && g.contracts.defaultHolder == pi; }

    /** The Ideologies whose Law is the Active Law now for contract auctions: the star's, and with the UN General Assembly the others with 2+ delegates (4B3c); a lobbied Law does not count. */
    public static List<String> auctionLaws(GameState g) {
        List<String> out = new ArrayList<>();
        if (g.assembly == null) return out;
        for (String id : Politics.ids()) {
            if (Politics.lawActive(g, id) || (Politics.lawActive(g, "unity") && !"unity".equals(id) && Politics.count(g, id) >= 2)) out.add(id);
        }
        return out;
    }

    /** Does the player have a fulfilled contract with the keyword Ability {@code kw} ("connections", "bailout", ...)? Abilities stack with several copies. */
    public static int has(GameState g, Player p, String kw) {
        int n = 0;
        if (p.enterprises != null) for (Enterprise e : p.enterprises) if (kw.equals(side(e.id, e.side).kw)) n++;
        return n;
    }

    /** Why the player cannot take a contract auction step now, or null. */
    public static String stepBlock(GameState g, Player p) {
        if (g.contracts == null) return "Module 4 (Exodus) is not in play.";
        if (g.gameOver != null) return "The game is over.";
        if (g.move != null) return "Not during movement.";
        if (!"fundraise".equals(g.turn.op)) return "A contract auction is the last step of a Fundraise.";
        if (Boolean.TRUE.equals(g.turn.contractDone)) return "The contract auction of this Fundraise is over.";
        if (g.pending != null) return "Resolve the pending decision first.";
        if (g.anarchy || g.war != null) return "Contract auctions cannot be held during " + (g.war != null ? "War" : "Anarchy") + ".";
        if (p.contract != null) return "Your timepiece is already on the Sunspot Cycle: fulfill or pay off your contract first.";
        return null;
    }

    /** Why the deck cannot be chosen now (it must share an ideology with an Active Law; Exodus once active), or null. */
    public static String deckBlock(GameState g, Player p, String deck) {
        List<String> d = g.contracts.decks.get(deck);
        if (d == null) return "No such contract deck.";
        if (d.isEmpty()) return "That deck is empty.";
        if (EXODUS.equals(deck)) return Boolean.TRUE.equals(g.contracts.exodusOpen) ? null : "The Exodus deck is locked until the isobank is founded.";
        List<String> laws = auctionLaws(g);
        for (String id : ideologies(deck)) if (laws.contains(id)) return null;
        if (has(g, p, "connections") > 0) for (String id : ideologies(deck)) if (Politics.count(g, id, p.idx) > 0) return null; // Connections: any deck where you have a delegate (4B2f)
        List<String> names = new ArrayList<>();
        for (String id : ideologies(deck)) names.add(GameData.get().rules.ideology(id).name());
        return laws.isEmpty() ? "No Law is the Active Law: nothing matches centrist." : "The Active Law is not " + String.join(" or ", names) + ".";
    }

    /** One contract deck for the client: its top card (open, so the table can examine it), the side it shows and whether this player may choose it now. */
    public record DeckView(String deck, int count, String top, String side, boolean manned, boolean ok, String why) {}

    /** What the current player may do at the contract auction step; null when there is no step (not in a Fundraise, or Module 4 is off). */
    public record StepView(boolean ok, String why, String reviewed, int startBid, List<DeckView> decks) {}

    public static StepView step(GameState g) {
        if (g.contracts == null) return null;
        Player p = me(g);
        String why = stepBlock(g, p);
        List<DeckView> decks = new ArrayList<>();
        List<String> order = new ArrayList<>(PAIRS);
        order.add(EXODUS);
        for (String deck : order) {
            List<String> d = g.contracts.decks.get(deck);
            String top = d.isEmpty() ? null : d.get(0);
            String side = top == null ? null : deckSide(g, deck, top);
            boolean manned = top != null && Boolean.TRUE.equals(side(top, side).human);
            String dw = why != null ? why : deckBlock(g, p, deck);
            if (dw == null && g.turn.contractDeck != null && !g.turn.contractDeck.equals(deck)) dw = "You reviewed the " + g.turn.contractDeck + " deck.";
            decks.add(new DeckView(deck, d.size(), top, side, manned, dw == null, dw));
        }
        return new StepView(why == null, why, g.turn.contractDeck, startBid(g), decks);
    }

    /** Proposal Review (4B3d): discard the top card of the chosen deck to its bottom, once, before deciding to auction. */
    public static void discardTop(GameState g, String deck) {
        Actions.requireFree(g);
        Player p = me(g);
        String why = stepBlock(g, p);
        check(why == null, why);
        why = deckBlock(g, p, deck);
        check(why == null, why);
        check(g.turn.contractDeck == null, "You already reviewed a deck this Fundraise.");
        List<String> d = g.contracts.decks.get(deck);
        String top = d.remove(0);
        d.add(top);
        g.turn.contractDeck = deck;
        Dice.log(g, p.name + " reviews the " + deckName(deck) + " contracts and discards " + side(top, deckSide(g, deck, top)).name + " to the bottom of the deck.", p.idx, null);
    }

    /** Abandon the contract auction: the Fundraise is over. */
    public static void abandon(GameState g) {
        Actions.requireFree(g);
        Player p = me(g);
        check(g.contracts != null, "Module 4 (Exodus) is not in play.");
        check("fundraise".equals(g.turn.op) && !Boolean.TRUE.equals(g.turn.contractDone), "There is no contract auction step to give up.");
        g.turn.contractDone = true;
        Dice.log(g, p.name + " does not auction a contract.", p.idx, null);
    }

    /** Initiate the auction for the top card of {@code deck} (4B3f): bidding opens at the starting bid, in years. */
    public static void startAuction(GameState g, String deck) {
        Actions.requireFree(g);
        Player p = me(g);
        String why = stepBlock(g, p);
        check(why == null, why);
        why = deckBlock(g, p, deck);
        check(why == null, why);
        check(g.turn.contractDeck == null || g.turn.contractDeck.equals(deck), "You reviewed the " + g.turn.contractDeck + " deck: auction its top card, or give up.");
        String top = g.contracts.decks.get(deck).get(0);
        String side = deckSide(g, deck, top);
        CardDb.ContractSide cs = side(top, side);
        check(!(Boolean.TRUE.equals(cs.human) && holdsChit(g, p.idx)), "You hold the default chit: you cannot initiate an auction for a manned contract.");
        g.pending = Pending.contractAuction(deck, top, p.idx, startBid(g));
        Dice.log(g, p.name + " opens a contract auction for " + cs.name + ": bids in years, starting at " + startBid(g) + ".", p.idx, null);
    }

    /** Why this player may not bid on the pending contract auction's card, or null: an available timepiece, and no manned contract with the default chit (4B3b). */
    public static String bidBlock(GameState g, Player p, String cardId, String side) {
        if (p.contract != null) return "Their timepiece is on the Sunspot Cycle";
        if (Boolean.TRUE.equals(side(cardId, side).human) && holdsChit(g, p.idx)) return "The default chit bars bids on a manned contract";
        return null;
    }

    /**
     * Resolve the auction. {@code bids}: player -> final bid in years (absent = not bidding); the initiator opens at the starting bid, and everyone
     * bids the same or lower (4B3f). The lowest bid wins (0 allowed). Ties: the initiator wins a tie they are in; otherwise they choose;
     * the Marketeer privilege always wins ties (4B3g). The winner places the timepiece that many years ahead, takes the cash advance from the
     * Pool and the card into the Hand; if someone else won, the initiator takes 1 Aqua of that advance as finder's fee (4B3h, 4B3i).
     */
    public static void resolveAuction(GameState g, Map<Integer, Double> bids, Integer tieWinner) {
        Pending pd = g.pending;
        check(pd != null && "contractAuction".equals(pd.type), "No contract auction running.");
        int init = pd.initiator;
        int start = pd.amount;
        String side = deckSide(g, pd.deck, pd.card);
        CardDb.ContractSide cs = side(pd.card, side);
        Map<Integer, Integer> valid = new LinkedHashMap<>();
        List<Integer> keys = new ArrayList<>(bids.keySet());
        keys.sort(Integer::compare);
        for (int pi : keys) {
            Double v = bids.get(pi);
            if (v == null || v.isNaN()) continue;
            check(pi >= 0 && pi < g.players.size(), "No such player.");
            Player q = g.players.get(pi);
            String why = bidBlock(g, q, pd.card, side);
            check(why == null, q.name + " cannot bid: " + why + ".");
            check(v >= 0 && v <= start, q.name + " cannot bid " + v.intValue() + " years: the bid is at most " + start + " (the same or lower than the opening bid).");
            valid.put(pi, (int) Math.floor(v));
        }
        valid.putIfAbsent(init, start); // the initiator opens at the starting bid
        int low = Integer.MAX_VALUE;
        for (int v : valid.values()) low = Math.min(low, v);
        List<Integer> tied = new ArrayList<>();
        for (var e : valid.entrySet()) if (e.getValue() == low) tied.add(e.getKey());
        int winner;
        List<Integer> mk = new ArrayList<>();
        for (int k : tied) if (StateOps.privilegeActive(g, g.players.get(k), "marketeer")) mk.add(k);
        if (tied.size() == 1) winner = tied.get(0);
        else if (tied.contains(init) && mk.stream().noneMatch(k -> k != init)) winner = init;
        else if (mk.size() == 1) winner = mk.get(0);
        else {
            check(tieWinner != null && tied.contains(tieWinner), "Tie: the initiator chooses the winner.");
            winner = tieWinner;
        }
        Player w = g.players.get(winner), in = g.players.get(init);
        List<String> deck = g.contracts.decks.get(pd.deck);
        check(!deck.isEmpty() && deck.get(0).equals(pd.card), "The top card of the deck changed.");
        deck.remove(0);
        g.pending = null;
        g.turn.contractDone = true;
        ContractRec rec = new ContractRec();
        rec.id = pd.card;
        rec.side = side;
        rec.deadline = g.year + low;
        w.contract = rec;
        w.hand.add(pd.card);
        int fee = winner != init ? 1 : 0;
        w.aquas += cs.adv - fee;
        in.aquas += fee;
        Dice.log(g, w.name + " wins " + cs.name + " with a bid of " + low + " year" + (low == 1 ? "" : "s") + ": the timepiece goes to year " + rec.deadline + " and the " + cs.adv + " Aqua advance " +
                (fee > 0 ? "is paid (1 of it to " + in.name + " as finder's fee)" : "is paid") + ".", winner, "good");
    }

    /* ------------------------------------------------------------------------------------------------ cards in play (4B2) */

    /** A contract card was boosted into the map (4B4a): it has been boosted now. Returns the side it is on. */
    static String boosted(GameState g, Player p, String id) {
        ContractRec r = p.contract != null && p.contract.id.equals(id) ? p.contract : null;
        check(r != null, name(g, id) + " is not one of your contracts.");
        check(!r.isDefault(), name(g, id) + " is a default contract: it can never be boosted again.");
        r.boosted = true;
        return r.side;
    }

    /** The stats a Hand contract is shown with (its side). */
    public static String sideOf(GameState g, String id) {
        ContractRec r = recOf(g, id);
        return r != null ? r.side : "f";
    }

    /** Where the player's contract card is: the stack key and index, or null when it is in the Hand. */
    public static StateOps.CrewLoc locate(Player p, String id) {
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null) continue;
            for (int i = 0; i < s.cards.size(); i++) if (id.equals(s.cards.get(i).id) && s.cards.get(i).crew == null) return new StateOps.CrewLoc(p.idx, k, i, StateOps.stackNode(p, k));
        }
        return null;
    }

    /** The contract card left a stack by decommission (Actions.decommission): back to the Hand; a manned one is a default contract (4B5d, 4B6a). */
    static void decommissioned(GameState g, Player p, CardInst card) {
        p.hand.add(card.id);
        ContractRec r = p.contract != null && p.contract.id.equals(card.id) ? p.contract : null;
        CardDb.ContractSide cs = side(card.id, card.side);
        if (r != null && Boolean.TRUE.equals(cs.human) && !r.isDefault()) {
            r.defaulted = true;
            Dice.log(g, p.name + "'s manned contract " + cs.name + " is lost: it is a default contract (in the Hand, never fulfilled; it keeps its Aquas).", p.idx, "bad");
        } else Dice.log(g, p.name + ": " + cs.name + " returns to the Hand (a second chance to boost it).", p.idx, null);
    }

    /** Give the contract card of {@code a} with its timepiece to {@code b} (N, 4B2g): {@code b} needs a free timepiece; the late fee Aquas stay on the card. */
    static void transfer(GameState g, int from, int to, String id) {
        Player a = g.players.get(from), b = g.players.get(to);
        check(a.contract != null && a.contract.id.equals(id), name(g, id) + " is not an unfulfilled contract of " + a.name + ".");
        check(b.contract == null, b.name + " has no free timepiece for another contract.");
        b.contract = a.contract;
        a.contract = null;
        Dice.log(g, "Deal: " + a.name + " hands " + b.name + " the contract " + side(id, b.contract.side).name + "; the timepieces swap" +
                (b.contract.paid > 0 ? " and the " + b.contract.paid + " Aqua" + (b.contract.paid == 1 ? "" : "s") + " paid on it go with it" : "") + ".", from, null);
    }

    /* ------------------------------------------------------------------------------------------------ late penalties (4B5) and default (4B6) */

    /** Cash advance of the contract, as the debt basis: the advance, twice that if it was never boosted (4B5e). */
    public static int owed(ContractRec r) { return side(r.id, r.side).adv * (r.wasBoosted() ? 1 : 2); }

    /** What is still owed on the contract toward its advance (never negative). */
    public static int debt(ContractRec r) { return Math.max(0, owed(r) - r.paid); }

    /** The Sunspot Cube moved on: every timepiece it has left flips to deadbeat (4A6a, 4B5a). Called when the new year has begun. */
    static void yearAdvanced(GameState g) {
        if (g.contracts == null) return;
        List<Integer> lobby = new ArrayList<>();
        for (int pi : StateOps.order(g)) {
            Player p = g.players.get(pi);
            ContractRec r = p.contract;
            if (r == null || r.isLate() || r.deadline >= g.year) continue;
            r.late = true;
            Dice.log(g, p.name + "'s timepiece for " + side(r.id, r.side).name + " flips to its deadbeat side: the contract is late (late fee " + side(r.id, r.side).late + " a Turn).", pi, "bad");
            if (Politics.lawActive(g, Politics.CENTRIST)) {
                r.insured = true;
                Dice.log(g, "Mishap Insurance is the Active Law: the first late fee of " + p.name + " is paid from the Pool.", pi, "good");
            } else if (!Politics.lawActive(g, "unity") && Politics.count(g, Politics.CENTRIST, pi) > 0 && (g.war != null || p.aquas >= 1) && !War.independent(g, pi)) lobby.add(pi);
        }
        if (!lobby.isEmpty()) {
            Dice.log(g, "Mishap Insurance may be lobbied for the late contract (pay 1 Aqua and discard a delegate in centrist): " + names(g, lobby) + " decide.", null, "event");
            Politics.setPendingFirst(g, Pending.contractInsure(lobby));
        }
    }

    private static String names(GameState g, List<Integer> pis) {
        List<String> n = new ArrayList<>();
        for (int pi : pis) n.add(g.players.get(pi).name);
        return String.join(", ", n);
    }

    /** The player at the head of the insurance queue lobbies Mishap Insurance for their late contract (1 Aqua and a centrist delegate), or declines. */
    public static void resolveInsurance(GameState g, boolean accept) {
        Pending pd = g.pending;
        check(pd != null && "contractInsure".equals(pd.type), "No insurance choice pending.");
        int pi = pd.queue.get(0);
        Player p = g.players.get(pi);
        if (accept) {
            check(g.war != null || p.aquas >= 1, "Lobbying costs 1 Aqua.");
            check(Politics.count(g, Politics.CENTRIST, pi) > 0, "You have no delegate in centrist.");
            check(p.contract != null && p.contract.isLate(), "You have no late contract.");
            if (g.war == null) p.aquas -= 1;
            Politics.removeDelegate(g, pi, Politics.CENTRIST);
            p.contract.insured = true;
            g.assembly.retally = true;
            Dice.log(g, p.name + " lobbies Mishap Insurance: pays 1 Aqua and discards a delegate in centrist; the first late fee comes from the Pool.", pi, null);
        } else Dice.log(g, p.name + " does not lobby Mishap Insurance.", pi, null);
        pd.queue.remove(0);
        if (pd.queue.isEmpty()) {
            g.pending = null;
            if (Boolean.TRUE.equals(g.assembly.retally)) { g.assembly.retally = null; Politics.tally(g, g.firstPlayer, false); }
        }
    }

    /** The start of {@code p}'s Turn, after Bernal profits (4B5b): the late fee of a late or default contract may be paid. */
    static void turnStart(GameState g, Player p) {
        if (g.contracts == null || p.contract == null || !(p.contract.isLate() || p.contract.isDefault())) return;
        if (g.pending != null || g.assembly != null && g.assembly.queue != null && !g.assembly.queue.isEmpty()) {
            Politics.queueMarker(g, p.idx);
            return;
        }
        evaluateLate(g, p.idx);
    }

    /** The late fee decision of player {@code pi} comes up (now, or when the decisions before it are done). */
    static void evaluateLate(GameState g, int pi) {
        Player p = g.players.get(pi);
        ContractRec r = p.contract;
        if (r == null || !(r.isLate() || r.isDefault())) return;
        CardDb.ContractSide cs = side(r.id, r.side);
        int debt = debt(r);
        if (Boolean.TRUE.equals(r.insured) && !r.isDefault()) {
            r.insured = null;
            int pay = Math.min(cs.late, debt);
            r.paid += pay;
            Dice.log(g, "Mishap Insurance pays the first late fee of " + p.name + " for " + cs.name + ": " + pay + " Aqua" + (pay == 1 ? "" : "s") + " from the Pool.", pi, "good");
            if (debt(r) == 0) repaid(g, p);
            return;
        }
        int fee = Math.min(cs.late, debt);
        int max = Math.min(fee, p.aquas);
        if (max <= 0) {
            if (!r.isDefault()) makeDefault(g, p, "cannot pay the late fee");
            return;
        }
        g.pending = Pending.contractLate(pi, r.id, fee, max);
        Dice.log(g, p.name + " must pay the late fee of " + fee + " Aqua" + (fee == 1 ? "" : "s") + " for " + cs.name + (r.isDefault() ? " (a default contract: paying it off is optional)" : " or default") + ".", pi, null);
    }

    /** The player pays {@code amount} (0..max) of the late fee onto the contract; short of the full fee, a late contract defaults (4B5b, 4B5d). */
    public static void resolveLate(GameState g, int amount) {
        Pending pd = g.pending;
        check(pd != null && "contractLate".equals(pd.type), "No late fee pending.");
        Player p = g.players.get(pd.queue.get(0));
        ContractRec r = p.contract;
        check(amount >= 0 && amount <= pd.max, "Pay between 0 and " + pd.max + " Aquas (no overpayments).");
        g.pending = null;
        if (amount > 0) {
            p.aquas -= amount;
            r.paid += amount;
            Dice.log(g, p.name + " pays " + amount + " Aqua" + (amount == 1 ? "" : "s") + " on " + side(r.id, r.side).name + " (" + r.paid + " of " + owed(r) + " paid).", p.idx, null);
        }
        if (debt(r) == 0) { repaid(g, p); return; }
        if (!r.isDefault() && amount < pd.amount) makeDefault(g, p, "did not pay the whole late fee");
    }

    /** Claim the default chit (4B6): taken from wherever it is, blue or gold by the contract (an Exodus contract always gold). */
    static void claimChit(GameState g, int pi, String contractId, String side) {
        String face = EXODUS.equals(deckOf(contractId)) || "r".equals(side) ? "r" : "f";
        g.contracts.defaultHolder = pi;
        g.contracts.defaultSide = face;
        Dice.log(g, g.players.get(pi).name + " takes the default chit (" + ("r".equals(face) ? "gold-side, -6 VP" : "blue-side, -3 VP") + ").", pi, "bad");
    }

    /** The contract fails: into the Hand horizontally, keeping its Aquas, never to be fulfilled; the chit is claimed (4B5d). */
    static void makeDefault(GameState g, Player p, String why) {
        ContractRec r = p.contract;
        StateOps.CrewLoc at = locate(p, r.id);
        if (at != null) {
            p.stacks.get(at.key()).cards.remove(at.idx());
            p.hand.add(r.id);
            StateOps.cleanupStacks(g, p);
        }
        r.defaulted = true;
        Dice.log(g, p.name + " " + why + ": " + side(r.id, r.side).name + " is a default contract now (in the Hand, never fulfilled; its " + r.paid + " Aqua" + (r.paid == 1 ? "" : "s") + " stay on it).", p.idx, "bad");
        claimChit(g, p.idx, r.id, r.side);
    }

    /** The payments reached the cash advance (twice if never boosted): the contract is Discarded, the timepiece returns, the chit is claimed (4B5e, 4B6). */
    static void repaid(GameState g, Player p) {
        ContractRec r = p.contract;
        StateOps.CrewLoc at = locate(p, r.id);
        if (at != null) {
            p.stacks.get(at.key()).cards.remove(at.idx());
            StateOps.cleanupStacks(g, p);
        } else p.hand.remove(r.id);
        p.contract = null;
        discard(g, r.id);
        Dice.log(g, p.name + " has paid off " + side(r.id, r.side).name + ": the contract and its payments are discarded and the timepiece comes back.", p.idx, null);
        claimChit(g, p.idx, r.id, r.side);
    }

    /* ------------------------------------------------------------------------------------------------ fulfillment (4B4) */

    /** The destination of one contract side as the rules code sees it: steps to announce, the "& return" and the "enter" (pass through) conditions (4B4b-d). */
    public record Dest(int steps, boolean ret, boolean enter) {}

    private static final Pattern THEN = Pattern.compile(",\\s*then\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern RETURN = Pattern.compile("(&|\\band\\b)\\s*return", Pattern.CASE_INSENSITIVE);

    public static Dest dest(CardDb.ContractSide cs) {
        String t = cs.dest == null ? "" : cs.dest;
        int steps = 1;
        var m = THEN.matcher(t);
        while (m.find()) steps++;
        return new Dest(steps, RETURN.matcher(t).find(), t.toLowerCase(java.util.Locale.ROOT).startsWith("enter"));
    }

    /** The result of a destination check: reached or not, and why not. */
    public record Met(boolean met, String why) {}

    /**
     * Is destination step {@code step} (0-based) of the contract met by the stack {@code stackKey} of {@code p} now? Part 2 implements the
     * destinations; until then a step is met only for a contract in {@code GameState.forcedDestinations} (a test hook).
     */
    public static Met destinationMet(GameState g, Player p, ContractRec rec, String stackKey, int step) {
        if (g.forcedDestinations != null && g.forcedDestinations.contains(rec.id)) return new Met(true, null);
        return new Met(false, "Checking the destination of " + side(rec.id, rec.side).name + " is not part of the game yet.");
    }

    /** A contract of the player in a stack, and whether it can be fulfilled (announced) now - for the client. */
    public record FulfillOpt(String key, int idx, String id, int step, int steps, boolean ret, boolean reached, boolean ok, String why) {}

    public static List<FulfillOpt> fulfillOptions(GameState g, Player p) {
        List<FulfillOpt> out = new ArrayList<>();
        if (g.contracts == null || p.contract == null) return out;
        ContractRec r = p.contract;
        StateOps.CrewLoc at = locate(p, r.id);
        if (at == null) return out;
        CardDb.ContractSide cs = side(r.id, r.side);
        Dest d = dest(cs);
        String why = fulfillBlock(g, p, r, at.key());
        out.add(new FulfillOpt(at.key(), at.idx(), r.id, r.stepsDone(), d.steps(), d.ret(), Boolean.TRUE.equals(r.reached), why == null, why));
        return out;
    }

    private static String fulfillBlock(GameState g, Player p, ContractRec r, String key) {
        if (g.gameOver != null) return "The game is over.";
        if (g.move != null) return "Not during movement.";
        if (g.pending != null) return "Resolve the pending decision first.";
        if (r.isDefault()) return "A default contract can never be fulfilled.";
        Dest d = dest(side(r.id, r.side));
        if (Boolean.TRUE.equals(r.reached) || r.stepsDone() >= d.steps()) {
            if (!StateOps.atBank(p, StateOps.stackNode(p, key))) return "Bring the contract back to your Bank or LEO to fulfill it.";
            return null;
        }
        Met m = destinationMet(g, p, r, key, r.stepsDone());
        return m.met() ? null : m.why();
    }

    /**
     * Contract fulfillment (4B4), a free action: announce the next destination step of the contract in stack {@code key} at {@code idx}; the last
     * one (after the "return" to the Bank or LEO if the destination says so) fulfills it. Every announcement is a Glitch Trigger (4B4e).
     */
    public static void fulfill(GameState g, String key, int idx) {
        Actions.requireFree(g);
        check(g.contracts != null, "Module 4 (Exodus) is not in play.");
        Player p = me(g);
        CardInst card = StateOps.cardAt(p, key, idx);
        check(Contracts.isContractCard(card), "That is not a contract card.");
        ContractRec r = p.contract;
        check(r != null && r.id.equals(card.id), "That is not your contract.");
        check(!r.isDefault(), "A default contract can never be fulfilled.");
        Stack s = p.stacks.get(key);
        if (s.glitch) { // Glitch Trigger before the free action: it may destroy the contract or what the destination needs (4B4e)
            Actions.glitchRoll(g, p.idx, key, "contract fulfillment");
            StateOps.cleanupStacks(g, p);
            StateOps.CrewLoc now = locate(p, r.id);
            if (now == null || !now.key().equals(key)) { Dice.log(g, p.name + " lost the contract to the Glitch.", p.idx, "bad"); return; }
            key = now.key();
            idx = now.idx();
        }
        CardDb.ContractSide cs = side(r.id, r.side);
        Dest d = dest(cs);
        String node = StateOps.stackNode(p, key);
        if (r.stepsDone() < d.steps() && !Boolean.TRUE.equals(r.reached)) {
            Met m = destinationMet(g, p, r, key, r.stepsDone());
            check(m.met(), m.why());
            r.step = r.stepsDone() + 1;
            if (r.stepsDone() < d.steps()) {
                Dice.log(g, p.name + " announces step " + r.stepsDone() + " of " + d.steps() + " of " + cs.name + " at " + GameData.get().map.name(node) + ".", p.idx, null);
                return;
            }
            if (d.ret()) {
                r.reached = true;
                Dice.log(g, p.name + " has reached the destination of " + cs.name + ": it must come back to the Bank or LEO to be fulfilled.", p.idx, null);
                return;
            }
        } else check(StateOps.atBank(p, node), "Bring the contract back to your Bank or LEO to fulfill it.");
        complete(g, p, r, key, idx, node);
    }

    /** The contract is fulfilled: out of the stack, into the enterprises, timepiece back, late fee Aquas discarded (4B4f). */
    private static void complete(GameState g, Player p, ContractRec r, String key, int idx, String node) {
        CardDb.ContractSide cs = side(r.id, r.side);
        p.stacks.get(key).cards.remove(idx);
        whenFulfilling(g, p, cs, node);
        if (p.enterprises == null) p.enterprises = new ArrayList<>();
        p.enterprises.add(new Enterprise(r.id, r.side));
        p.contract = null;
        Dice.log(g, p.name + " fulfills " + cs.name + (r.isLate() ? " (late)" : "") + ": " + cs.vp + " VP, " + (cs.ability != null ? "Ability " + cs.ability + " " : "") +
                "and the timepiece is back" + (r.paid > 0 ? "; the " + r.paid + " Aqua" + (r.paid == 1 ? "" : "s") + " of late fees are discarded" : "") + ".", p.idx, "good");
        StateOps.cleanupStacks(g, p);
    }

    /**
     * The "When Fulfilling" effects (4B4f), enacted after the card left the stack, before it is added to the enterprises, at the location the
     * stack was at. Part 2 implements them.
     */
    static void whenFulfilling(GameState g, Player p, CardDb.ContractSide cs, String node) {
        // Part 2
    }

    /* ------------------------------------------------------------------------------------------------ scoring (4E2) */

    /** The default chit at the end of the game: unfulfilled contracts are Discarded one by one by increasing debt, each claiming the chit, so the most indebted holds it last (4E2c). */
    public record Chit(Integer holder, String side) {}

    public static Chit endChit(GameState g) {
        Integer holder = g.contracts.defaultHolder;
        String face = g.contracts.defaultSide;
        List<Player> debtors = new ArrayList<>();
        for (Player p : g.players) if (p.contract != null) debtors.add(p);
        List<Integer> order = StateOps.order(g);
        debtors.sort((a, b) -> debt(a.contract) != debt(b.contract) ? Integer.compare(debt(a.contract), debt(b.contract)) : Integer.compare(order.indexOf(a.idx), order.indexOf(b.idx)));
        for (Player p : debtors) {
            holder = p.idx;
            face = EXODUS.equals(deckOf(p.contract.id)) || "r".equals(p.contract.side) ? "r" : "f";
        }
        return new Chit(holder, face);
    }

    /** Contract VP of a player into the score (4E2b-d): fulfilled contracts, minus the debt of the unfulfilled one, minus the default chit if held. */
    static void score(GameState g, int pi, Score b) {
        if (g.contracts == null) return;
        Player p = g.players.get(pi);
        int vp = 0;
        if (p.enterprises != null) for (Enterprise e : p.enterprises) vp += side(e.id, e.side).vp;
        int owe = p.contract != null ? debt(p.contract) : 0;
        Chit chit = endChit(g);
        int chitVp = chit.holder() != null && chit.holder() == pi ? ("r".equals(chit.side()) ? -6 : -3) : 0;
        b.contracts = vp;
        b.unfulfilled = -owe;
        b.defaultChit = chitVp;
        b.total += vp - owe + chitVp;
    }

    private static String deckName(String deck) {
        return switch (deck) {
            case "authority-equality" -> "equality-authority";
            case EXODUS -> "Exodus";
            default -> deck;
        };
    }
}
