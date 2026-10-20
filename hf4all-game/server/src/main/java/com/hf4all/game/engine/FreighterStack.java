package com.hf4all.game.engine;

import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;

import static com.hf4all.game.engine.RuleError.check;

/**
 * The Freighter Stack of Module 1 (1B): a Spacecraft stack shown on the map by the player's big cube,
 * in its own slot of the playmat ({@code Player.Stacks.freighter}, stack key {@value #KEY}).
 *
 * <p>It must contain the player's Freighter card (1B2); with no Freighter card the stack is dissolved
 * ({@link #dissolve}): the cube returns to the Reserves and the Cargo becomes an Outpost (E6) or is
 * decommissioned. It tracks no Fuel (1B3: {@code fuel} stays null), has a minimum Mass of 1 (1Bb, F2a),
 * and carries at most the Freighter card's Load-limit (1Bc, 1B3a) of cards, FTs (blue and gold, Mass 1
 * each) and, later, Mobile Factories - not counting the Freighter card itself. A Freighter with
 * "Factory loading only" adds cards to its stack only at a Factory (1B3b). The Freighter's movement
 * is a later part of Module 1 (it is not yet in {@code Movement.CRAFT}).
 */
public final class FreighterStack {

    private FreighterStack() {}

    /** The stack key of the Freighter slot. */
    public static final String KEY = "freighter";

    private static GameMap map() { return GameData.get().map; }

    /** Is this stack card a Freighter card (either side)? */
    public static boolean isFreighterCard(CardInst c) {
        return c != null && c.crew == null && "freighter".equals(GameData.get().cards.deckOf(c.id));
    }

    /** Index of the Freighter card in a card list, or -1. */
    public static int indexOfCard(List<CardInst> cards) {
        for (int i = 0; i < cards.size(); i++) if (isFreighterCard(cards.get(i))) return i;
        return -1;
    }

    /** Does the stack hold a Freighter card? A Freighter Stack must (1B2). */
    public static boolean holdsCard(Stack s) { return s != null && indexOfCard(s.cards) >= 0; }

    /** The Load-limit given by the Freighter card among {@code cards} (its Black- or Purple-Side, whichever is up), 0 if none. */
    public static int loadLimit(List<CardInst> cards) {
        int i = indexOfCard(cards);
        return i < 0 ? 0 : Cards.stats(cards.get(i)).freighterLoad();
    }

    /** "Factory loading only" (1B3b) of the Freighter card among {@code cards}. */
    public static boolean factoryOnly(List<CardInst> cards) {
        int i = indexOfCard(cards);
        return i >= 0 && Cards.stats(cards.get(i)).factoryOnly();
    }

    /**
     * The Mass carried against the Load-limit (1B3a): every card but the Freighter card itself,
     * plus the FTs, blue and gold (Mass 1 each). Mobile Factories join here later (1B6).
     */
    public static int load(List<CardInst> cards, int fts, int isoFts) {
        int skip = indexOfCard(cards);
        int m = fts + isoFts;
        for (int i = 0; i < cards.size(); i++) if (i != skip) m += Cards.massOf(cards.get(i));
        return m;
    }

    /** The Load used by a stack (cargo against the Freighter card's limit). */
    public static int load(Stack s) { return s == null ? 0 : load(s.cards, s.ftsOr0(), s.isoFtsOr0()); }

    /** The stack's Mass as a Spacecraft: all its cards and FTs, at least 1 (1Bb, F2a). */
    public static int mass(Stack s) {
        if (s == null) return 1;
        int m = s.allFts();
        for (CardInst c : s.cards) m += Cards.massOf(c);
        return Math.max(1, m);
    }

    /**
     * The Load Limit (1Bc, 1B3a) would still hold if {@code incoming} cards and {@code fts} / {@code isoFts}
     * joined {@code dst}'s cargo ({@code dst} may be a new, empty stack: then the Freighter card must be
     * among the incoming cards).
     */
    public static void checkLoad(Stack dst, List<CardInst> incoming, int fts, int isoFts) {
        List<CardInst> all = new ArrayList<>(dst.cards);
        all.addAll(incoming);
        int limit = loadLimit(all);
        int load = load(all, dst.ftsOr0() + fts, dst.isoFtsOr0() + isoFts);
        check(load <= limit, "Load limit exceeded: the Freighter Stack could carry " + limit + " Mass, this would make " + load + " (1B3a).");
    }

    /**
     * Factory loading only (1B3b): a Freighter with that text adds cards to its stack only at a Factory.
     * Cards other than the Freighter card itself are meant; FTs are not restricted, nor is removing cards.
     * MODULE 2 HOOK: an Anchored Bernal that is not in its Home Orbit also counts as a loading place
     * (extend {@link #loadingPlace}).
     */
    public static void checkFactoryLoading(GameState g, List<CardInst> stackCards, List<CardInst> incoming, String node) {
        if (incoming.stream().noneMatch(c -> !isFreighterCard(c))) return;
        List<CardInst> all = new ArrayList<>(stackCards);
        all.addAll(incoming);
        if (!factoryOnly(all)) return;
        check(loadingPlace(g, node), "Factory loading only (1B3b): this Freighter adds cards to its stack only at a Factory.");
    }

    /** Is {@code node} a place where a "Factory loading only" Freighter may take cards on: any Factory (1B3b)? */
    public static boolean loadingPlace(GameState g, String node) {
        Site s = node == null ? null : g.sites.get(node);
        if (s != null && s.factory) return true;
        // MODULE 2 HOOK (1B3b): an Anchored Bernal that is not in its Home Orbit is a loading place too.
        return false;
    }

    /** The first free Outpost slot of the player, or null (E3: two Outpost chits). */
    public static String freeOutpostKey(Player p) {
        return p.stacks.out1 == null ? "out1" : (p.stacks.out2 == null ? "out2" : null);
    }

    private static boolean hasCargo(Stack s) { return s != null && (!s.cards.isEmpty() || s.allFts() > 0); }

    /**
     * Taking the Freighter card out of the Freighter Stack dissolves it (1B2): Cargo left behind needs a
     * free Outpost slot (E6, {@code slotsTaken} of them are about to be used by the same action) - refuse
     * a voluntary action that would otherwise lose it.
     */
    public static void checkCanRelease(Player p, Stack freighter, List<CardInst> leaving, int ftsLeaving, int isoLeaving, int slotsTaken) {
        if (freighter == null || leaving.stream().noneMatch(FreighterStack::isFreighterCard)) return;
        int remaining = freighter.cards.size() - leaving.size() + freighter.allFts() - ftsLeaving - isoLeaving;
        if (remaining <= 0) return;
        int free = (p.stacks.out1 == null ? 1 : 0) + (p.stacks.out2 == null ? 1 : 0);
        check(free - slotsTaken >= 1, "Taking the Freighter card out dissolves the Freighter Stack: its other Cargo needs a free Outpost slot (E6), or move it out first (1B2).");
    }

    /**
     * 1B2 / 1B7: a Freighter Stack with no Freighter card (it left as Cargo, was decommissioned, was lost to
     * an event) is dissolved: the big cube returns to the Reserves and what is left becomes an Outpost
     * (E6) when a slot is free, else it is decommissioned (cards to the Hand, FTs lost). Called from
     * {@link StateOps#cleanupStacks}.
     */
    public static void dissolve(GameState g, Player p) {
        Stack s = p.stacks.freighter;
        if (s == null || holdsCard(s)) return;
        p.stacks.freighter = null;
        if (!hasCargo(s)) {
            Dice.log(g, p.name + "'s Freighter Stack has no Freighter card: the big cube returns to the Reserves.", p.idx, null);
            return;
        }
        String k = freeOutpostKey(p);
        if (k != null) {
            s.fuel = null;
            s.engines = null;
            p.stacks.set(k, s);
            Dice.log(g, p.name + "'s Freighter Stack has no Freighter card: the big cube returns to the Reserves and its Cargo becomes " + StateOps.STACK_NAME.get(k) + " (1B7, E6).", p.idx, null);
            return;
        }
        Dice.log(g, p.name + "'s Freighter Stack has no Freighter card and no Outpost chit is free: its Cargo is decommissioned (1B7).", p.idx, "bad");
        p.stacks.freighter = s; // decommission works through the slot
        for (int i = s.cards.size() - 1; i >= 0; i--) Actions.decommission(g, p.idx, KEY, i, Actions.Decom.of(false, false, "Freighter Stack dissolved"));
        if (s.ftsOr0() > 0) Dice.log(g, s.fts + " FTs are lost with the stack.", p.idx, null);
        if (s.isoFtsOr0() > 0) Dice.log(g, s.isoFts + " isotope FTs are lost with the stack.", p.idx, null);
        p.stacks.freighter = null;
    }
}
