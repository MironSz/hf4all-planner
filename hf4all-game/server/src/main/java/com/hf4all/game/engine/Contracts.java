package com.hf4all.game.engine;

import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.ContractRec;
import com.hf4all.game.model.ContractsState;
import com.hf4all.game.model.Enterprise;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.MoveState;
import com.hf4all.game.model.Pending;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Score;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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

    /**
     * The contract cards taken out of a game without the isobank ({@code config.noIsobank}, the user's ruling: contracts that have to do with the isobank leave the game;
     * a card goes with both its sides): Cyborg Transhumans, Spaceborn Political Rally and Refugees (destination "Isobank", Refugees also hits the isobanker) and the
     * Exodus contract Rival Isobank.
     */
    public static final java.util.Set<String> NO_ISOBANK_OUT = java.util.Set.of("M4N247", "M4N249", "M4N250", "M4N254");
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
            for (CardDb.CardDef c : db().deck("contract")) if (pair.equals(c.pair) && !(Isobank.noIsobank(g) && NO_ISOBANK_OUT.contains(c.id))) ids.add(c.id);
            cs.decks.put(pair, Dice.shuffle(g, ids));
        }
        List<String> ex = new ArrayList<>();
        for (CardDb.CardDef c : db().deck("exodus")) if (!(Isobank.noIsobank(g) && NO_ISOBANK_OUT.contains(c.id))) ex.add(c.id);
        cs.decks.put(EXODUS, Dice.shuffle(g, ex));
        cs.exodusSides = new LinkedHashMap<>();
        for (String id : cs.decks.get(EXODUS)) cs.exodusSides.put(id, Dice.nextInt(g, 2) == 0 ? "f" : "r");
        g.contracts = cs;
    }

    /** The first isostandard was established (1Cb): the three ordinary decks flip, the bottom card on top, to their gold-side (4B1b). */
    static void isostandardEstablished(GameState g) {
        if (g.contracts == null || Boolean.TRUE.equals(g.contracts.gold)) return;
        if (!(StateOps.hasModule(g, "m1") && StateOps.hasModule(g, "m2"))) return; // the gold-side is a blue-font rule: Modules 1 and 2 (4A1)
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
            if (Politics.lawActive(g, id) || (!Politics.solo(g) && Politics.lawActive(g, "unity") && !"unity".equals(id) && Politics.count(g, id) >= 2)) out.add(id);
        }
        return out;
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
        if (Futures.has(g, p, "anyContractDeck")) return null; // the Exonet Future: any contract deck when fundraising
        List<String> laws = auctionLaws(g);
        for (String id : ideologies(deck)) if (laws.contains(id)) return null;
        if (has(g, p, "connections") > 0) for (String id : ideologies(deck)) if (Politics.count(g, id, p.idx) > 0) return null; // Connections: any deck where you have a delegate (4B2f)
        List<String> names = new ArrayList<>();
        for (String id : ideologies(deck)) names.add(GameData.get().rules.ideology(id).name());
        return laws.isEmpty() ? "No Law is the Active Law: nothing matches centrist." : "The Active Law is not " + String.join(" or ", names) + ".";
    }

    /** One contract deck for the client: its top card (open, so the table can examine it), the side it shows and whether this player may choose it now ({@code auctionBlock}: why its top card cannot be auctioned by them although the deck can be chosen). */
    public record DeckView(String deck, int count, String top, String side, boolean manned, boolean ok, String why, String auctionBlock) {}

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
            if (dw == null && manned && holdsChit(g, p.idx)) dw = "You hold the default chit: you cannot initiate an auction for a manned contract (4B3b)."; // the top card may still be discarded (Proposal Review)
            String ab = manned && holdsChit(g, p.idx) ? "You hold the default chit: you cannot initiate an auction for a manned contract." : null; // the deck may still be reviewed (its top card discarded)
            decks.add(new DeckView(deck, d.size(), top, side, manned, dw == null, dw, ab));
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

    /** Solitaire contracts have a flat 6 years to fulfill (4G1). */
    public static final int SOLO_YEARS = 6;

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
        if (Operations.solitaire(g)) { // 4G1: no bidding - the contract is acquired and has a flat 6 years to fulfill (never past the end of the game)
            Dice.log(g, p.name + " takes " + cs.name + ": no bidding in a solitaire game, a flat " + Math.min(SOLO_YEARS, startBid(g)) + " years to fulfill (4G1).", p.idx, null);
            resolveAuction(g, Map.of(p.idx, (double) Math.min(SOLO_YEARS, startBid(g))), null);
            return;
        }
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
        GameEvents.emit(g, "Contract", winner).put("what", "won").put("card", rec.id).put("name", cs.name).put("bid", low).put("deadline", rec.deadline).put("advance", cs.adv);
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
            GameEvents.emit(g, "Contract", p.idx).put("what", "default").put("card", r.id).put("why", "manned contract lost");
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
            GameEvents.emit(g, "Contract", pi).put("what", "late").put("card", r.id);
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
            StateOps.syncFuelDry(p, at.key()); // the card's Mass leaves the stack (F2b)
            p.hand.add(r.id);
            StateOps.cleanupStacks(g, p);
        }
        r.defaulted = true;
        GameEvents.emit(g, "Contract", p.idx).put("what", "default").put("card", r.id).put("why", why);
        Dice.log(g, p.name + " " + why + ": " + side(r.id, r.side).name + " is a default contract now (in the Hand, never fulfilled; its " + r.paid + " Aqua" + (r.paid == 1 ? "" : "s") + " stay on it).", p.idx, "bad");
        claimChit(g, p.idx, r.id, r.side);
    }

    /** The payments reached the cash advance (twice if never boosted): the contract is Discarded, the timepiece returns, the chit is claimed (4B5e, 4B6). */
    static void repaid(GameState g, Player p) {
        ContractRec r = p.contract;
        StateOps.CrewLoc at = locate(p, r.id);
        if (at != null) {
            p.stacks.get(at.key()).cards.remove(at.idx());
            StateOps.syncFuelDry(p, at.key()); // the card's Mass leaves the stack (F2b)
            StateOps.cleanupStacks(g, p);
        } else p.hand.remove(r.id);
        p.contract = null;
        discard(g, r.id);
        GameEvents.emit(g, "Contract", p.idx).put("what", "paidOff").put("card", r.id);
        Dice.log(g, p.name + " has paid off " + side(r.id, r.side).name + ": the contract and its payments are discarded and the timepiece comes back.", p.idx, null);
        claimChit(g, p.idx, r.id, r.side);
    }

    /* ------------------------------------------------------------------------------------------------ fulfillment (4B4) */

    /** The destination of one contract side: its steps (in the words of the card), and whether it ends with "& return" (4B4c). */
    public record Dest(int steps, boolean ret, List<String> texts) {}

    public static Dest dest(String id, String side) {
        Destinations.Def d = Destinations.of(id, side);
        List<String> t = new ArrayList<>();
        for (Destinations.Step s : d.steps()) t.add(s.text());
        return new Dest(d.steps().size(), d.ret(), t);
    }

    /** The result of a destination check: reached or not, and why not. */
    public record Met(boolean met, String why) {}

    /** The Spaces the Stack entered this Turn, the Space it started on first; just its own Space when it did not move. */
    static List<String> entered(GameState g, String key) {
        List<String> e = g.turn.path == null ? null : g.turn.path.get(key);
        return e == null ? List.of() : e;
    }

    /** The Turn path of a craft that moved is kept by the movement step (4B4b "enter" needs it after the move ended). */
    static void recordEntered(GameState g, String key, List<String> path) {
        if (g.contracts == null) return;
        if (g.turn.path == null) g.turn.path = new java.util.LinkedHashMap<>();
        g.turn.path.put(key, new ArrayList<>(path));
    }

    /**
     * Is destination step {@code step} (0-based) of the contract met by the Stack {@code stackKey} of {@code p} now? The Stack must stand at the place, or - for
     * an "enter" step - have entered it this Turn; see {@link Destinations}. A contract in {@code GameState.forcedDestinations} meets every step (a test hook).
     */
    public static Met destinationMet(GameState g, Player p, ContractRec rec, String stackKey, int step) {
        if (g.forcedDestinations != null && g.forcedDestinations.contains(rec.id)) return new Met(true, null);
        Destinations.Def d = Destinations.of(rec.id, rec.side);
        if (step >= d.steps().size()) return new Met(true, null);
        Stack s = p.stacks.get(stackKey);
        if (s == null) return new Met(false, "The contract is not in a stack.");
        Destinations.Ctx c = new Destinations.Ctx(g, p, rec, stackKey, s, StateOps.stackNode(p, stackKey), entered(g, stackKey));
        return d.steps().get(step).check().test(c);
    }

    /** A contract of the player in a stack, and whether it can be fulfilled (announced) now - for the client. */
    public record FulfillOpt(String key, int idx, String id, int step, int steps, boolean ret, boolean reached, boolean ok, String why, List<String> texts) {}

    public static List<FulfillOpt> fulfillOptions(GameState g, Player p) {
        List<FulfillOpt> out = new ArrayList<>();
        if (g.contracts == null || p.contract == null) return out;
        ContractRec r = p.contract;
        StateOps.CrewLoc at = locate(p, r.id);
        if (at == null) return out;
        Dest d = dest(r.id, r.side);
        String why = fulfillBlock(g, p, r, at.key());
        out.add(new FulfillOpt(at.key(), at.idx(), r.id, r.stepsDone(), d.steps(), d.ret(), Boolean.TRUE.equals(r.reached), why == null, why, d.texts()));
        return out;
    }

    private static String fulfillBlock(GameState g, Player p, ContractRec r, String key) {
        if (g.gameOver != null) return "The game is over.";
        if (g.move != null) return "Not during movement.";
        if (g.pending != null) return "Resolve the pending decision first.";
        if (r.isDefault()) return "A default contract can never be fulfilled.";
        Dest d = dest(r.id, r.side);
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
        Dest d = dest(r.id, r.side);
        String node = StateOps.stackNode(p, key);
        if (r.stepsDone() < d.steps() && !Boolean.TRUE.equals(r.reached)) {
            Met m = destinationMet(g, p, r, key, r.stepsDone());
            check(m.met(), m.why());
            if (r.at == null) r.at = new ArrayList<>();
            r.at.add(node);
            r.step = r.stepsDone() + 1;
            if (r.stepsDone() < d.steps()) {
                Dice.log(g, p.name + " announces step " + r.stepsDone() + " of " + d.steps() + " of " + cs.name + " (" + d.texts().get(r.stepsDone() - 1) + ") at " + GameData.get().map.name(node) + ".", p.idx, null);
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

    /** The contract is fulfilled: out of the stack, "When Fulfilling" effects, into the enterprises, timepiece back, late fee Aquas discarded (4B4f). */
    private static void complete(GameState g, Player p, ContractRec r, String key, int idx, String node) {
        CardDb.ContractSide cs = side(r.id, r.side);
        p.stacks.get(key).cards.remove(idx);
        StateOps.syncFuelDry(p, key); // the card's Mass leaves the stack (F2b)
        GameEvents.emit(g, "Contract", p.idx).put("what", "fulfilled").put("card", r.id).put("name", cs.name).put("vp", cs.vp).put("late", r.isLate());
        Dice.log(g, p.name + " fulfills " + cs.name + (r.isLate() ? " (late)" : "") + ": " + cs.vp + " VP, " + (cs.ability != null ? "Ability " + cs.ability + " " : "") +
                "and the timepiece is back" + (r.paid > 0 ? "; the " + r.paid + " Aqua" + (r.paid == 1 ? "" : "s") + " of late fees are discarded" : "") + ".", p.idx, "good");
        p.contract = null;
        whenFulfilling(g, p, r, cs, key, node);
        if (p.enterprises == null) p.enterprises = new ArrayList<>();
        p.enterprises.add(new Enterprise(r.id, r.side));
        StateOps.cleanupStacks(g, p);
    }

    /**
     * The "When Fulfilling" effects (4B4f), enacted as free actions after the card left the stack, before it joins the enterprises. "Colocated" is the
     * Space and stack the contract was at when the fulfillment began. The Exodus contracts that give Isotopes at the Bank wait for the isobank (Part 5).
     */
    static void whenFulfilling(GameState g, Player p, ContractRec r, CardDb.ContractSide cs, String key, String node) {
        if (cs.when == null) return;
        String k = r.id + r.side;
        GameMap.Node N = GameData.get().map.node(node);
        switch (k) {
            case "M4N220r" -> gain(g, p, 20, cs);
            case "M4N224f" -> gain(g, p, 8, cs);
            case "M4N224r" -> gain(g, p, 4, cs);
            case "M4N225r" -> { // flip one of your glory chits face-up: a chit that scored low (a Crew that died with it) shows its full VP
                Player.Glory best = null;
                for (Player.Glory gl : p.glories) {
                    int full = GameData.get().rules.zone(gl.zone).gloryVp();
                    if (gl.vp < full && (best == null || full - gl.vp > GameData.get().rules.zone(best.zone).gloryVp() - best.vp)) best = gl;
                }
                if (best != null) {
                    best.vp = GameData.get().rules.zone(best.zone).gloryVp();
                    Dice.log(g, p.name + " flips the " + GameData.get().rules.zone(best.zone).name() + " glory chit face-up: " + best.vp + " VP.", p.idx, "good");
                } else Dice.log(g, p.name + " has no glory chit to flip.", p.idx, null);
            }
            case "M4N226r" -> {
                if (Destinations.unexplored(g, node) && StateOps.claimDisksUsed(g, p.idx) < 9) {
                    StateOps.site(g, node).claim = p.idx;
                    Dice.log(g, p.name + " places a Claim on " + GameData.get().map.name(node) + " (Bee-Zed was unexplored).", p.idx, "good");
                }
            }
            case "M4N229r" -> {
                for (String id : List.of("114", "115")) {
                    Site st = g.sites.get(id);
                    if (st == null || st.claim == null) continue;
                    int tokens = (st.factory && !Boolean.TRUE.equals(st.big) ? 1 : 0) + (st.colony ? 1 : 0);
                    if (tokens == 0) continue;
                    if (st.factory && !Boolean.TRUE.equals(st.big)) { GameEvents.factoryLost(g, id, "contract"); st.factory = false; }
                    st.colony = false;
                    g.players.get(st.claim).aquas += 8 * tokens;
                    Dice.log(g, "On " + GameData.get().map.name(id) + " " + tokens + " token" + (tokens == 1 ? " is" : "s are") + " discarded: " + g.players.get(st.claim).name + " receives " + 8 * tokens + " Aquas.", st.claim, null);
                }
            }
            case "M4N232r" -> {
                Stack s = p.stacks.get(key);
                if (s != null) {
                    Cards.Analysis an = Cards.analyze(s.cards, N.z);
                    int gw = -1;
                    for (int i = 0; i < s.cards.size(); i++) if (Isotope.isGw(s.cards.get(i)) && Cards.operational(an, i)) { gw = i; break; }
                    if (gw >= 0) {
                        List<Integer> gone = new ArrayList<>(Cards.chain(an, gw, null));
                        gone.sort((a, b) -> b - a);
                        for (int i : gone) Actions.decommission(g, p.idx, key, i, Actions.Decom.of(false, false, "Daedalus Starship Research"));
                    }
                }
                gain(g, p, 12, cs);
            }
            case "M4N236f" -> {
                Site st = StateOps.site(g, node);
                st.busted = false;
                boolean ok = N.size >= 6 || Dice.d6(g, "Beehive prospecting " + GameData.get().map.name(node) + " (need <= " + N.size + ")", p.idx) <= N.size;
                if (!ok) ok = Dice.d6(g, "Beehive re-roll " + GameData.get().map.name(node), p.idx) <= N.size;
                Operations.settleProspect(g, p, node, ok, new ArrayList<>());
            }
            case "M4N237f" -> {
                StateOps.site(g, node).busted = true;
                Dice.log(g, GameData.get().map.name(node) + " is Busted (Planetary Protection).", p.idx, "bad");
                if (g.assembly != null && Politics.cubesFree(g, p.idx) > 0) g.pending = Pending.contractDelegates(p.idx, 2);
            }
            case "M4N244r" -> {
                if (StateOps.hasModule(g, "m1")) {
                    for (var e : GameData.get().rules.elevators) {
                        if (e.module() == null && !Elevators.built(g, e.id()) && (e.a().equals(node) || e.b().equals(node))) { Elevators.buildFree(g, p, e.id()); break; }
                    }
                }
            }
            case "M4N250f" -> {
                Site st = g.sites.get(node);
                if (st != null && st.colony && st.claim != null) {
                    Player o = g.players.get(st.claim);
                    if (patentHand(o) > 0 && !budgetImmune(g, o)) {
                        Dice.log(g, o.name + " suffers immediate budget cuts (Fugitive).", o.idx, "bad");
                        g.pending = Pending.budgetCuts(new ArrayList<>(List.of(o.idx)));
                    } else Dice.log(g, o.name + " is immune to the budget cuts (or has no patent card).", o.idx, null);
                }
            }
            // ---- Exodus contracts (4B1c): Isotopes at the Bank / at this Site, and what else they give
            case "M4N253f", "M4N254f", "M4N255f", "M4N257f", "M4N256f", "M4N257r", "M4N253r", "M4N254r", "M4N255r", "M4N256r", "M4N258f", "M4N258r" -> exodusEffect(g, p, k, key, node, cs);
            case "M4N251r" -> { // Chipjack: a "target" augmented Colonist (an opponent's) Colocated; its owner discards 8 Aquas or it moves to LEO
                Player owner = null;
                CardInst target = null;
                int best = 0;
                for (Player q : g.players) {
                    if (q == p) continue;
                    for (Colonists.Held h : Augmentations.colonistsAt(q, node)) {
                        int n = Augmentations.of(h.card()).size();
                        if (n > best) { best = n; target = h.card(); owner = q; }
                    }
                }
                if (target != null && g.pending == null) {
                    Dice.log(g, p.name + "'s Chipjack targets " + owner.name + "'s augmented " + Cards.stats(target).name + ": " + owner.name + " discards 8 Aquas or it moves to LEO.", owner.idx, "bad");
                    g.pending = Pending.contractChipjack(owner.idx, target.uid, 8);
                }
            }
            case "M4N251f" -> {
                Site st = g.sites.get(node);
                if (st != null && st.colony && st.claim != null) g.pending = Pending.contractColonyTax(st.claim, node, 4);
            }
            case "M4N247r" -> { // Cyborg Transhumans: decommission a Colocated augmented Colonist of yours
                List<String> uids = new ArrayList<>();
                for (Colonists.Held h : Augmentations.colonistsAt(p, node)) if (Augmentations.augmented(h.card())) uids.add(String.valueOf(h.card().uid));
                if (!uids.isEmpty() && g.pending == null) { Pending pd = pendingOf("contractDiscard", p.idx, uids); pd.max = 1; g.pending = pd; }
            }
            case "M4N249r" -> { // Spaceborn Political Rally: exomigrate to the isobank, then discard a different Colonist
                Integer fresh = key != null && p.stacks.get(key) != null ? Colonists.exomigrateInto(g, p, key) : null;
                List<String> uids = new ArrayList<>();
                for (Colonists.Held h : Colonists.inPlay(p)) if (fresh == null || h.card().uid != fresh.intValue()) uids.add(String.valueOf(h.card().uid));
                if (fresh != null && !uids.isEmpty() && g.pending == null) { Pending pd = pendingOf("contractDiscard", p.idx, uids); pd.max = 1; g.pending = pd; }
            }
            case "M4N250r" -> { // Refugees: the isobanker suffers immediate budget cuts
                Integer bi = g.isobank == null ? null : g.isobank.banker;
                if (bi != null) {
                    Player o = g.players.get(bi);
                    if (patentHand(o) > 0 && !budgetImmune(g, o) && g.pending == null) {
                        Dice.log(g, o.name + " suffers immediate budget cuts (Refugees).", o.idx, "bad");
                        g.pending = Pending.budgetCuts(new ArrayList<>(List.of(o.idx)));
                    } else Dice.log(g, o.name + " is immune to the budget cuts (or has no patent card).", o.idx, null);
                }
            }
            default -> { /* Exodus effects (Isotopes at the Bank, Bernal swaps, delegates) and the augmented-Colonist ones come with the isobank and the augmentations */ }
        }
    }

    /** The "Gain 3 Isotopes at your Bank / at this Site" of the Exodus contracts (4B4f, 4D1) and their extras: delegates, Bernal swap, a Colonist discarded, a Promotion or a Mobile Factory. */
    private static void exodusEffect(GameState g, Player p, String k, String key, String node, CardDb.ContractSide cs) {
        boolean bank = cs.when.contains("at your Bank");
        if (bank || key == null || p.stacks.get(key) == null) {
            Isobank.addBank(p, 3);
            Dice.log(g, p.name + " gains 3 Isotopes at their Bank (" + cs.name + ").", p.idx, "good");
        } else {
            StateOps.addIsoFts(p, key, 3);
            StateOps.syncFuelDry(p, key);
            Dice.log(g, p.name + " gains 3 Isotopes at " + GameData.get().map.name(node) + " (" + cs.name + ").", p.idx, "good");
        }
        switch (k) {
            case "M4N255r" -> { if (g.assembly != null && Politics.cubesFree(g, p.idx) > 0 && g.pending == null) g.pending = Pending.contractDelegates(p.idx, 2); }
            case "M4N256f" -> {
                if (BernalStack.KEYS.stream().filter(bk -> BernalStack.indexOfCard(p.stacks.get(bk) == null ? List.of() : p.stacks.get(bk).cards) >= 0).count() == 2 && g.pending == null) g.pending = pendingOf("contractSwap", p.idx, List.of());
            }
            case "M4N256r" -> {
                List<String> uids = new ArrayList<>();
                for (Colonists.Held h : Colonists.inPlay(p)) uids.add(String.valueOf(h.card().uid));
                if (!uids.isEmpty() && g.pending == null) g.pending = pendingOf("contractDiscard", p.idx, uids);
            }
            case "M4N257r" -> {
                List<String> opts = new ArrayList<>();
                if (p.stacks.freighter != null && FreighterStack.indexOfCard(p.stacks.freighter.cards) >= 0 && !Promotion.isPromoted(p.stacks.freighter.cards.get(FreighterStack.indexOfCard(p.stacks.freighter.cards)))) opts.add("promote");
                if (StateOps.hasModule(g, "m1") && MobileFactory.active(g, p) && Politics.cubesInUse(g, p.idx) < Politics.CUBES) opts.add("mobile");
                if (!opts.isEmpty() && g.pending == null) g.pending = pendingOf("contractWarden", p.idx, opts);
            }
            default -> { }
        }
    }

    private static Pending pendingOf(String type, int pi, List<String> options) {
        Pending pd = new Pending();
        pd.type = type;
        pd.queue = new ArrayList<>(List.of(pi));
        pd.stacks = new ArrayList<>(options);
        return pd;
    }

    /** Life Support Reconfig Team: swap your two Anchored non-Home Bernal cards between their stacks (or not). */
    public static void resolveSwap(GameState g, boolean yes) {
        Pending pd = g.pending;
        check(pd != null && "contractSwap".equals(pd.type), "No Bernal swap pending.");
        Player p = g.players.get(pd.queue.get(0));
        g.pending = null;
        if (!yes) return;
        List<String> ks = new ArrayList<>();
        for (String bk : BernalStack.KEYS) if (p.stacks.get(bk) != null && BernalStack.indexOfCard(p.stacks.get(bk).cards) >= 0) ks.add(bk);
        if (ks.size() != 2) return;
        Stack a = p.stacks.get(ks.get(0)), b = p.stacks.get(ks.get(1));
        int ia = BernalStack.indexOfCard(a.cards), ib = BernalStack.indexOfCard(b.cards);
        CardInst ca = a.cards.get(ia), cb = b.cards.get(ib);
        a.cards.set(ia, cb);
        b.cards.set(ib, ca);
        Dice.log(g, p.name + " swaps their two Bernal cards between the Bernal Stacks (Life Support Reconfig Team).", p.idx, "good");
        StateOps.cleanupStacks(g, p);
    }

    /** Life Support Test Protocol: discard one of your Colonists (not a Felony: it goes to its queue and exomigration follows), or none. */
    public static void resolveDiscard(GameState g, String uid) {
        Pending pd = g.pending;
        check(pd != null && "contractDiscard".equals(pd.type), "No Colonist choice pending.");
        Player p = g.players.get(pd.queue.get(0));
        check(pd.max == null || uid != null && !uid.isBlank(), "You must choose a Colonist to discard.");
        check(uid == null || uid.isBlank() || pd.stacks.contains(uid), "Choose one of your Colonists, or none.");
        g.pending = null;
        if (uid == null || uid.isBlank()) return;
        Colonists.Held h = Colonists.find(p, Integer.parseInt(uid));
        if (h == null) return;
        Dice.log(g, p.name + " discards " + Cards.stats(h.card()).name + " (Life Support Test Protocol; not a Felony).", p.idx, null);
        Actions.decommission(g, p.idx, h.key(), h.idx(), Actions.Decom.of(false, false, "Life Support Test Protocol"));
        StateOps.cleanupStacks(g, p);
    }

    /** Warden Proving Ground: Promote your Freighter, or gain a Mobile Factory at your Bank. */
    public static void resolveWarden(GameState g, String choice) {
        Pending pd = g.pending;
        check(pd != null && "contractWarden".equals(pd.type), "No Warden Proving Ground choice pending.");
        Player p = g.players.get(pd.queue.get(0));
        check(choice != null && pd.stacks.contains(choice), "Choose to Promote your Freighter or to gain a Mobile Factory.");
        g.pending = null;
        if ("promote".equals(choice)) {
            Stack s = p.stacks.freighter;
            CardInst c = s.cards.get(FreighterStack.indexOfCard(s.cards));
            c.side = "p";
            Dice.log(g, p.name + " Promotes their Freighter " + Cards.stats(c).name + " (Warden Proving Ground).", p.idx, "good");
        } else {
            String node = StateOps.bankNode(p);
            MobileFactory.newEntry(g, p, node);
            Dice.log(g, p.name + " gains a Mobile Factory at their Bank (Warden Proving Ground).", p.idx, "good");
        }
        StateOps.cleanupStacks(g, p);
    }

    private static void gain(GameState g, Player p, int n, CardDb.ContractSide cs) {
        p.aquas += n;
        Dice.log(g, p.name + " gains " + n + " Aquas (" + cs.name + ").", p.idx, "good");
    }

    /** Planetary Protection: place up to two delegates into one Ideology (cubes permitting), then a vote tally. */
    public static void resolveDelegates(GameState g, String ideology) {
        Pending pd = g.pending;
        check(pd != null && "contractDelegates".equals(pd.type), "No delegate placement pending.");
        int pi = pd.queue.get(0);
        Player p = g.players.get(pi);
        check(ideology == null || ideology.isBlank() || Politics.isIdeology(ideology), "No such Ideology.");
        g.pending = null;
        if (ideology == null || ideology.isBlank()) { Dice.log(g, p.name + " places no delegates.", pi, null); return; }
        int n = Math.min(pd.amount, Politics.cubesFree(g, pi));
        for (int i = 0; i < n; i++) Politics.addDelegate(g, pi, ideology);
        Dice.log(g, p.name + " places " + n + " delegate" + (n == 1 ? "" : "s") + " into " + GameData.get().rules.ideology(ideology).name() + ".", pi, null);
        if (n > 0) Politics.tally(g, pi, false);
    }

    /** Chipjack: the owner of the target Colonist discards 8 Aquas, or the Colonist moves to their LEO (their Bank stack, with its chits). */
    public static void resolveChipjack(GameState g, boolean pay) {
        Pending pd = g.pending;
        check(pd != null && "contractChipjack".equals(pd.type), "No Chipjack choice pending.");
        Player o = g.players.get(pd.queue.get(0));
        if (pay) check(o.aquas >= pd.amount, o.name + " has only " + o.aquas + " Aquas.");
        g.pending = null;
        if (pay) {
            o.aquas -= pd.amount;
            Dice.log(g, o.name + " discards " + pd.amount + " Aquas to keep the Colonist where it is (Chipjack).", o.idx, null);
            return;
        }
        Colonists.Held h = Colonists.find(o, pd.max);
        if (h == null) return;
        CardInst c = o.stacks.get(h.key()).cards.remove(h.idx());
        StateOps.bankStack(o).cards.add(c);
        Dice.log(g, o.name + "'s " + Cards.stats(c).name + " moves to " + (BernalStack.hasHome(o) ? "the Home Bernal" : "LEO") + " (Chipjack).", o.idx, "bad");
        StateOps.syncFuelDry(o, h.key());
        StateOps.cleanupStacks(g, o);
    }

    /** Drug Smuggling: the owner of the Colony discards 4 Aquas, or the Colony. */
    public static void resolveColonyTax(GameState g, boolean pay) {
        Pending pd = g.pending;
        check(pd != null && "contractColonyTax".equals(pd.type), "No Colony choice pending.");
        Player o = g.players.get(pd.queue.get(0));
        String site = pd.stacks.get(0);
        if (pay) check(o.aquas >= pd.amount, o.name + " has only " + o.aquas + " Aquas.");
        g.pending = null;
        if (pay) {
            o.aquas -= pd.amount;
            Dice.log(g, o.name + " discards " + pd.amount + " Aquas to keep the Colony on " + GameData.get().map.name(site) + ".", o.idx, null);
        } else {
            g.sites.get(site).colony = false;
            Dice.log(g, o.name + " discards the Colony on " + GameData.get().map.name(site) + ".", o.idx, "bad");
        }
    }

    /* ------------------------------------------------------------------------------------------------ fulfilled Abilities (4B2f) and icons (4B2e) */

    /** The non-keyword Abilities by card side; the keyword ones are the {@code kw} of the data. Each key is asked by the rule it changes. */
    private static final Map<String, String> AB = Map.ofEntries(
            Map.entry("M4N217f", "hiIndustrialized"), Map.entry("M4N219f", "lunaFree"), Map.entry("M4N219r", "aeroVenus"), Map.entry("M4N220f", "isruMercury"),
            Map.entry("M4N221f", "aeroLeo"), Map.entry("M4N223r", "fundraiseAqua"), Map.entry("M4N225r", "gloryVp"), Map.entry("M4N229r", "lunaFree"),
            Map.entry("M4N233f", "rocketplane"), Map.entry("M4N234f", "beltBonus1"), Map.entry("M4N234r", "beltBonus2"), Map.entry("M4N235r", "subColonyAquas"),
            Map.entry("M4N236r", "hiRing"), Map.entry("M4N239f", "hiSpin"), Map.entry("M4N239r", "hiRing"), Map.entry("M4N243f", "murderOk"),
            Map.entry("M4N244f", "landerNormalElevator"), Map.entry("M4N245r", "airEater"), Map.entry("M4N247f", "hiOutburstIce"), Map.entry("M4N232f", "negotiable"),
            Map.entry("M4N253f", "isotopeAero"), Map.entry("M4N253r", "isotopeRefuel"), Map.entry("M4N254f", "isotopeAnyFactory"), Map.entry("M4N255f", "gwPivot"),
            Map.entry("M4N256f", "bernalColonistLimit"), Map.entry("M4N257f", "beltImmune"), Map.entry("M4N257r", "robonautIsru"), Map.entry("M4N258r", "extraColonist"), Map.entry("M4N258f", "deepFreeze"),
            Map.entry("M4N251r", "implantColonies"), Map.entry("M4N256r", "implantFree"),
            Map.entry("M4N254r", "rivalExchange"), Map.entry("M4N255r", "claimDelegates"));

    /** The Abilities that wait for rules of later parts: implants (augmentations), the isobank and its isovaults, claim-disk delegates, the Exomigration queue. */
    private static final Map<String, String> DEFERRED = Map.ofEntries(
            Map.entry("M4N236r", "the Mobile Factory part is not in force yet"));

    /** The Ability key of a card side (see {@code AB}), or null when it has none (a keyword Ability, none, or one that waits for later parts). */
    public static String abilityKey(String id, String side) { return AB.get(id + side); }

    /** The sides whose "When Fulfilling" effect is implemented; the others wait for the isobank (Exodus Isotopes) or the augmentations. */
    private static final java.util.Set<String> WHEN_DONE = java.util.Set.of("M4N220r", "M4N224f", "M4N224r", "M4N225r", "M4N226r", "M4N229r", "M4N232r", "M4N236f",
            "M4N237f", "M4N244r", "M4N250f", "M4N251f", "M4N251r",
            "M4N253f", "M4N253r", "M4N254f", "M4N254r", "M4N255f", "M4N255r", "M4N256f", "M4N256r", "M4N257f", "M4N257r", "M4N258f", "M4N258r", "M4N247r", "M4N249r", "M4N250r");

    /** Does this side's "When Fulfilling" effect work yet? (True also for a side without one.) */
    public static boolean whenImplemented(String id, String side) { return side(id, side).when == null || WHEN_DONE.contains(id + side); }

    /** Why a fulfilled Ability is not (fully) in force yet, or null. */
    public static String deferred(String id, String side) { return DEFERRED.get(id + side); }

    /** How many fulfilled contracts of the player have the Ability {@code key} (a keyword or one of the Ability keys); copies stack (4B2f). */
    public static int has(GameState g, Player p, String key) {
        int n = 0;
        if (p.enterprises != null) for (Enterprise e : p.enterprises) if (key.equals(side(e.id, e.side).kw) || key.equals(AB.get(e.id + e.side))) n++;
        return n;
    }

    /** Does a Stack of the player carry a contract that has not been fulfilled, with its card in a stack (the icons act before fulfillment, 4B2e)? */
    private static CardDb.ContractSide inStack(Player p, String stackKey) {
        ContractRec r = p.contract;
        if (r == null || r.isDefault()) return null;
        StateOps.CrewLoc at = locate(p, r.id);
        if (at == null || (stackKey != null && !stackKey.equals(at.key()))) return null;
        return side(r.id, r.side);
    }

    /** The tophat icon (4B2e): the stack {@code stackKey} carries the tophat contract and has not used its free Hazard this Turn. */
    public static boolean tophatReady(GameState g, Player p, String stackKey) {
        CardDb.ContractSide cs = inStack(p, stackKey);
        return cs != null && cs.tophat && !Boolean.TRUE.equals(g.turn.tophat);
    }

    /** The felony icon (4B2e): the player has a felony contract in a stack, so its Stack may commit Felonies at any time. */
    public static boolean felonyIcon(Player p) {
        CardDb.ContractSide cs = inStack(p, null);
        return cs != null && cs.felony;
    }

    /** Secured (4B2f): in Anarchy the player is immune to other players' Felonies. */
    public static boolean felonyImmune(GameState g, int pi) { return g.anarchy && g.contracts != null && has(g, g.players.get(pi), "secured") > 0 || Futures.has(g, g.players.get(pi), "felonyImmune"); } // Secured; the Avatar Future (M4)

    /** Insight (4B2f): the patent decks the player may cycle before a research auction (one per copy); none during Research Grants. */
    public static int insight(GameState g, Player p) { return Operations.researchGrants(g) ? 0 : has(g, p, "insight") + (Colonists.has(g, p, "insight") ? 1 : 0); } // Apex Algorithms (M4) has Insight too

    /** Bailout (4B2f): immune to budget cuts. */
    public static boolean budgetImmune(GameState g, Player p) { return g.contracts != null && has(g, p, "bailout") > 0; }

    /** Does the player have the Abilities that let Murder/Suicide be done without Felonies being allowed (Rescue Team)? */
    public static boolean murderAllowed(GameState g, Player p) { return g.contracts != null && has(g, p, "murderOk") > 0; }

    /** Luna needs nobody's permission to prospect (Artemis, Goldilocks Luna Terraform). */
    public static boolean lunaFree(GameState g, Player p) { return g.contracts != null && has(g, p, "lunaFree") > 0; }

    /** Tsiolkovsky Elevator Lab: factory-assisted landings and liftoffs at Elevator Sites treat lander burns as normal Burn Spaces. */
    public static boolean landerNormalAt(GameState g, Player p, String site) { return g.contracts != null && has(g, p, "landerNormalElevator") > 0 && Destinations.elevatorSite(site); }

    /**
     * Hazard Ignore and Aerobrake Ignore (4B2f): the words of the Ability that lets the Spacecraft enter this Hazard without a roll, or null. Crash Hazards are
     * matched by the words in quotes against their printed description ({@link Hazards}); a hazard ignored "once a Turn" per Spacecraft is flagged in {@code once}.
     */
    public static String hazardIgnored(GameState g, Player p, GameMap.Node B, String craft, boolean[] once) {
        if (g.contracts == null || p.enterprises == null || B == null || B.haz == null) return null;
        boolean crash = Hazards.crash(B);
        if (crash) {
            if (has(g, p, "hiRing") > 0 && Hazards.matches(B.id, "ring")) return "ring";
            if (has(g, p, "hiSpin") > 0 && Hazards.matches(B.id, "spin")) return "spin";
            if (has(g, p, "hiOutburstIce") > 0 && (Hazards.matches(B.id, "outburst") || Hazards.matches(B.id, "ice"))) return "outburst, ice";
            if (has(g, p, "hiIndustrialized") > 0 && (g.turn.hiUsed == null || !g.turn.hiUsed.contains(craft))) {
                for (String s : GameData.get().map.adjacentSites(B.id)) {
                    Site st = g.sites.get(s);
                    if (st != null && st.factory) { once[0] = true; return "adjacent to an industrialized Site"; }
                }
            }
        } else if (Hazards.aerobrake(B)) {
            if (has(g, p, "aeroVenus") > 0 && "venus".equals(B.z)) return "Venus zone";
            if (has(g, p, "aeroLeo") > 0 && Hazards.leadsToLeo(B.id)) return "leading to LEO";
        }
        return null;
    }

    /** Bonus Burns a Radiation Belt gives this move by Plasma Intrusion Laboratory / Triggered Decay Positrons (once / twice per Spacecraft per Turn): 1 while some are left. */
    public static int beltBonus(GameState g, Player p, MoveState m) {
        if (g.contracts == null) return 0;
        int limit = has(g, p, "beltBonus1") + 2 * has(g, p, "beltBonus2");
        return limit > (m.beltBonus == null ? 0 : m.beltBonus) ? 1 : 0;
    }

    /** The Hazard ignored once a Turn is used (step of the movement). */
    static void markIgnored(GameState g, String craft) {
        if (g.turn.hiUsed == null) g.turn.hiUsed = new ArrayList<>();
        if (!g.turn.hiUsed.contains(craft)) g.turn.hiUsed.add(craft);
    }

    /** Shielded (4B2f): minus 2 to Belt and CME Rolls for each copy; Shielded by Radiation Shield Prototype: immune to them. */
    public static int shieldedBy(GameState g, Player p) {
        if (g.contracts == null) return 0;
        return has(g, p, "beltImmune") > 0 ? 99 : 2 * has(g, p, "shielded");
    }

    /** Transport (4B2f): the Spaces a cargo transfer reaches from {@code node}: along a buggy road, or between a Dirtside and its Bernal. */
    public static String transport(GameState g, Player p, String fromNode, String toNode) {
        check(g.contracts != null && has(g, p, "transport") > 0, "Transport is the Ability of a fulfilled contract.");
        check(!Boolean.TRUE.equals(g.turn.transport), "Transport serves one destination a Turn.");
        boolean link = Destinations.road(fromNode, toNode);
        if (!link) {
            for (BernalStack.Dirtside d : BernalStack.dirtsides(g)) {
                if (d.pi() != p.idx || p.stacks.get(d.key()) == null) continue;
                String bn = p.stacks.get(d.key()).node;
                if (d.site().equals(fromNode) && bn.equals(toNode) || d.site().equals(toNode) && bn.equals(fromNode)) link = true;
            }
        }
        check(link, "Transport moves cargo along a buggy road, or between a Dirtside and its Bernal.");
        g.turn.transport = true;
        return toNode;
    }

    /** Where Transport can take cargo from {@code node}: the Sites a buggy road reaches and the Bernal / Dirtside partners. */
    public static List<String> transportTargets(GameState g, Player p, String node) {
        List<String> out = new ArrayList<>(Destinations.roadsFrom(node));
        for (BernalStack.Dirtside d : BernalStack.dirtsides(g)) {
            if (d.pi() != p.idx || p.stacks.get(d.key()) == null) continue;
            String bn = p.stacks.get(d.key()).node;
            if (d.site().equals(node) && !out.contains(bn)) out.add(bn);
            if (bn.equals(node) && !out.contains(d.site())) out.add(d.site());
        }
        return out;
    }

    /** Is there an augmented Colonist in the stack? Augmentations come with Part 4; until then no Colonist is augmented. */
    public static boolean augmentedColonist(GameState g, Player p, Stack stack) {
        if (stack == null) return false;
        for (CardInst c : stack.cards) if (Colonists.isColonist(c) && Augmentations.augmented(c)) return true;
        return false;
    }

    /** Has the player completed a gold-side (4B1b) or an Exodus (4B1c) contract: one of their enterprises is on its gold side, or from the Exodus deck (4C7e)? */
    public static boolean hasGoldOrExodus(Player p) {
        if (p.enterprises != null) for (Enterprise e : p.enterprises) if ("r".equals(e.side) || EXODUS.equals(deckOf(e.id))) return true;
        return false;
    }

    /** A Colony was built on {@code site}: every player with Topographic Ocean gains 4 Aquas per copy when it is a Submarine Site. */
    static void colonyBuilt(GameState g, String site) {
        if (g.contracts == null || !GameData.get().map.node(site).sub) return;
        for (Player q : g.players) {
            int n = has(g, q, "subColonyAquas");
            if (n > 0) { q.aquas += 4 * n; Dice.log(g, q.name + " gains " + 4 * n + " Aquas: a Colony was built on a Submarine Site (Topographic Ocean).", q.idx, "good"); }
        }
    }

    /** The Atmospheric Iso-Refinery: a GW/TW thruster that ends its move on an Aerobrake Hazard gives its Stack 1 Isotope. */
    static void afterMove(GameState g, Player p, String craft, String node) {
        if (g.contracts == null || has(g, p, "isotopeAero") == 0) return;
        Stack s = p.stacks.get(craft);
        if (s == null || !Hazards.aerobrake(GameData.get().map.node(node))) return;
        for (CardInst c : s.cards) {
            if (Isotope.isGw(c)) {
                StateOps.addIsoFts(p, craft, has(g, p, "isotopeAero"));
                StateOps.syncFuelDry(p, craft);
                Dice.log(g, p.name + "'s Stack gains " + has(g, p, "isotopeAero") + " Isotope (Atmospheric Iso-Refinery).", p.idx, "good");
                return;
            }
        }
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

    /* ------------------------------------------------------------------------------------------------ enterprises: partners and the portfolio (4B8) */

    /** The partner delegates (cubes) the player has on enterprises of any player (4B8a); they count as delegates for the cube limit and the score (4B8b). */
    public static int partnerDelegates(GameState g, int pi) {
        int n = 0;
        for (Player q : g.players) if (q.enterprises != null) for (Enterprise e : q.enterprises) if (e.partners != null) for (int x : e.partners) if (x == pi) n++;
        return n;
    }

    /** The cubes {@code "partner:OWNER:INDEX"} of the player's partner delegates, for the places that discard a cube to make room (I7f, 4B8). */
    public static List<String> partnerRefs(GameState g, int pi) {
        List<String> out = new ArrayList<>();
        for (Player q : g.players) {
            if (q.enterprises == null) continue;
            for (int i = 0; i < q.enterprises.size(); i++) {
                Enterprise e = q.enterprises.get(i);
                if (e.partners != null && e.partners.contains(pi)) out.add("partner:" + q.idx + ":" + i);
            }
        }
        return out;
    }

    /** An enterprise of an opponent that a delegate of the player could be placed on, for the Fundraise dialog. */
    public record PartnerOpt(int owner, int index, String card, String side, String name, List<String> icons, boolean placed) {}

    /** Partner enterprises exist only in a game with Modules 1 and 2 (the blue-font rules of 4B8) and Module 0, whose Fundraise places the delegate. */
    public static boolean partnersOn(GameState g) {
        return g.contracts != null && g.assembly != null && StateOps.hasModule(g, "m1") && StateOps.hasModule(g, "m2");
    }

    /** The opponents' enterprises (4B8a), with whether the player has a partner delegate there already. */
    public static List<PartnerOpt> partnerOptions(GameState g, int pi) {
        List<PartnerOpt> out = new ArrayList<>();
        if (!partnersOn(g)) return out;
        for (Player q : g.players) {
            if (q.idx == pi || q.enterprises == null) continue;
            for (int i = 0; i < q.enterprises.size(); i++) {
                Enterprise e = q.enterprises.get(i);
                CardDb.ContractSide cs = side(e.id, e.side);
                out.add(new PartnerOpt(q.idx, i, e.id, e.side, cs.name, cs.icons == null ? List.of() : cs.icons, e.partners != null && e.partners.contains(pi)));
            }
        }
        return out;
    }

    private static Enterprise enterpriseRef(GameState g, String ref) {
        String[] part = ref == null ? new String[0] : ref.split(":");
        check(part.length == 2, "Choose an enterprise.");
        int owner, index;
        try { owner = Integer.parseInt(part[0]); index = Integer.parseInt(part[1]); } catch (NumberFormatException ex) { throw new RuleError("Choose an enterprise."); }
        check(owner >= 0 && owner < g.players.size(), "No such player.");
        List<Enterprise> es = g.players.get(owner).enterprises;
        check(es != null && index >= 0 && index < es.size(), "No such enterprise.");
        return es.get(index);
    }

    /** May the player put a delegate on the enterprise {@code "owner:index"}: an opponent's, with the owner's negotiated permission (4B8b)? */
    static void checkPartner(GameState g, Player p, String ref, boolean permission) {
        check(partnersOn(g), "Partner enterprises are a rule of Modules 1 & 2 played with Module 4 (4B8).");
        Enterprise e = enterpriseRef(g, ref);
        int owner = Integer.parseInt(ref.split(":")[0]);
        check(owner != p.idx, "A partner delegate goes on an opponent's enterprise (4B8a).");
        check(e.partners == null || !e.partners.contains(p.idx), "You have a partner delegate on that enterprise already.");
        check(permission, g.players.get(owner).name + " must give their permission (a negotiated privilege, 4B8b): tick the box once they agree.");
    }

    /** Place the player's delegate on the enterprise (4B8a): a partner enterprise; its cybernetics join the player's portfolio (4B8d). */
    static void placePartner(GameState g, Player p, String ref) {
        Enterprise e = enterpriseRef(g, ref);
        int owner = Integer.parseInt(ref.split(":")[0]);
        if (e.partners == null) e.partners = new ArrayList<>();
        e.partners.add(p.idx);
        Dice.log(g, p.name + " places a delegate on " + g.players.get(owner).name + "'s enterprise " + side(e.id, e.side).name + ": a partner enterprise (4B8a).", p.idx, "good");
    }

    /** Take the player's partner delegate off the enterprise {@code "owner:index"} (the cube returns to the Reserve). */
    static void removePartner(GameState g, int pi, String ref) {
        Enterprise e = enterpriseRef(g, ref);
        check(e.partners != null && e.partners.remove((Integer) pi), "You have no partner delegate on that enterprise.");
        if (e.partners.isEmpty()) e.partners = null;
    }

    /** Has the player completed an Exodus contract (it is among their enterprises)? */
    public static boolean hasExodusEnterprise(Player p) {
        if (p.enterprises != null) for (Enterprise e : p.enterprises) if (EXODUS.equals(deckOf(e.id))) return true;
        return false;
    }

    /** The portfolio (4B8d): the cybernetics icons of the player's enterprises and of the partner enterprises they have a delegate on. */
    public static java.util.Set<String> portfolio(GameState g, Player p) {
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        for (Player q : g.players) {
            if (q.enterprises == null) continue;
            for (Enterprise e : q.enterprises) {
                if (q != p && (e.partners == null || !e.partners.contains(p.idx))) continue;
                List<String> icons = side(e.id, e.side).icons;
                if (icons != null) out.addAll(icons);
            }
        }
        return out;
    }

    /** War outbreak (4B7a): the partner delegates on enemy enterprises are discarded - an Independent's and a Loyalist's enterprises are enemies. */
    static void dissolveEnemyPartners(GameState g) {
        if (g.war == null) return;
        for (Player q : g.players) {
            if (q.enterprises == null) continue;
            for (Enterprise e : q.enterprises) {
                if (e.partners == null) continue;
                boolean any = e.partners.removeIf(x -> War.independent(g, x) != War.independent(g, q.idx));
                if (any) Dice.log(g, "War: partner delegates on " + q.name + "'s enterprise " + side(e.id, e.side).name + " are discarded (4B7a).", q.idx, null);
                if (e.partners.isEmpty()) e.partners = null;
            }
        }
    }

    /** Contract VP of a player into the score (4E2b-d): fulfilled contracts, minus the debt of the unfulfilled one, minus the default chit if held. */
    static void score(GameState g, int pi, Score b) {
        if (g.contracts == null) return;
        Player p = g.players.get(pi);
        int vp = 0;
        if (p.enterprises != null) for (Enterprise e : p.enterprises) vp += side(e.id, e.side).vp;
        vp += has(g, p, "gloryVp") * Politics.gloryChits(g, pi); // Extreme Sports: +1 VP per glory chit
        int owe = p.contract != null ? debt(p.contract) : 0;
        Chit chit = endChit(g);
        int chitVp = chit.holder() != null && chit.holder() == pi ? ("r".equals(chit.side()) ? -6 : -3) : 0;
        vp += Isobank.medallionVp(g, pi); // the isobanker medallion (4E2e)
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
