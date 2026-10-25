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
 * moves with its Freighter card instead of a thrust triangle ({@link Movement#freighterPlan}, 1B4) and is
 * in {@code Movement.CRAFT}; the radiation rules of 1B6e are {@link #failRadCheck}.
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
    public static int load(List<CardInst> cards, int fts, int isoFts) { return load(cards, fts, isoFts, 0); }

    /** {@link #load(List, int, int)} with {@code cubes} Mobile Factories carried, each with the Freighter card's Mass (1B6a). */
    public static int load(List<CardInst> cards, int fts, int isoFts, int cubes) {
        int skip = indexOfCard(cards);
        int m = fts + isoFts;
        for (int i = 0; i < cards.size(); i++) if (i != skip) m += Cards.massOf(cards.get(i));
        if (cubes > 0 && skip >= 0) m += cubes * Cards.massOf(cards.get(skip));
        return m;
    }

    /** The Load used by a stack (cargo against the Freighter card's limit). */
    public static int load(Stack s) { return s == null ? 0 : load(s.cards, s.ftsOr0(), s.isoFtsOr0(), s.cubesOr0()); }

    /** The stack's Mass as a Spacecraft: all its cards and FTs, at least 1 (1Bb, F2a). */
    public static int mass(Stack s) {
        if (s == null) return 1;
        int m = s.allFts();
        for (CardInst c : s.cards) m += Cards.massOf(c);
        int fi = indexOfCard(s.cards);
        if (s.cubesOr0() > 0 && fi >= 0) m += s.cubesOr0() * Cards.massOf(s.cards.get(fi));
        return Math.max(1, m);
    }

    /**
     * The Load Limit (1Bc, 1B3a) would still hold if {@code incoming} cards and {@code fts} / {@code isoFts}
     * joined {@code dst}'s cargo ({@code dst} may be a new, empty stack: then the Freighter card must be
     * among the incoming cards).
     */
    public static void checkLoad(Stack dst, List<CardInst> incoming, int fts, int isoFts) { checkLoad(dst, incoming, fts, isoFts, 0); }

    /** {@link #checkLoad(Stack, List, int, int)} with {@code cubes} more Mobile Factories joining the Cargo (1B6a). */
    public static void checkLoad(Stack dst, List<CardInst> incoming, int fts, int isoFts, int cubes) {
        List<CardInst> all = new ArrayList<>(dst.cards);
        all.addAll(incoming);
        int limit = loadLimit(all);
        int load = load(all, dst.ftsOr0() + fts, dst.isoFtsOr0() + isoFts, dst.cubesOr0() + cubes);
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
        // 1B3b (Modules 1+2): an Anchored Bernal that is not in a Home Orbit is a loading place too - any player's.
        if (node == null || !StateOps.hasModule(g, "m2")) return false;
        for (Player p : g.players) {
            for (String k : BernalStack.KEYS) {
                Stack b = p.stacks.get(k);
                if (BernalStack.isAnchored(b) && node.equals(b.node) && !BernalStack.isHomeOrbit(b.node)) return true;
            }
        }
        return false;
    }

    /** Stats of the Freighter card (the side that is up) in a stack, or null. */
    public static CardStats cardStats(Stack s) {
        if (s == null) return null;
        int i = indexOfCard(s.cards);
        return i < 0 ? null : Cards.stats(s.cards.get(i));
    }

    /**
     * The zone id past which the Freighter card keeps an unpushed stack from moving out ("SOLAR HEATED",
     * the {@code solarLimit} ability: "ceres" / "jupiter"), or null.
     */
    public static String solarLimit(Stack s) {
        CardStats c = cardStats(s);
        return c == null ? null : c.abString("solarLimit");
    }

    /** The {@code landBelow} ability: the stack may land and lift off at Sites smaller than this without factory-assist (0 = none). */
    public static int landBelow(Stack s) {
        CardStats c = cardStats(s);
        return c == null ? 0 : c.abInt("landBelow");
    }

    /**
     * 1B6e: cards of the Freighter Stack at {@code failed} (indices) failed a rad-hardness check (a radiation belt,
     * a solar flare). The Freighter card itself is decommissioned (1B7b: the stack dissolves); a failed
     * card it only carries glitches the whole stack instead - nothing happens if the stack is already glitched.
     * When the Freighter card fails too, the stack is gone and the Cargo is dealt with by {@link #dissolve}.
     * Names of the cards lost go to {@code hits} (a glitch is listed as "(Glitch)"). The caller cleans up the stacks.
     */
    public static void failRadCheck(GameState g, Player p, List<Integer> failed, boolean ablate, String why, List<String> hits) {
        Stack s = p.stacks.freighter;
        if (s == null || failed.isEmpty()) return;
        int fc = indexOfCard(s.cards);
        if (failed.contains(fc)) {
            if (hits != null) hits.add(p.name + ": " + Cards.stats(s.cards.get(fc)).name);
            Actions.decommission(g, p.idx, KEY, fc, Actions.Decom.of(true, ablate, why));
            return;
        }
        List<String> names = new ArrayList<>();
        for (int i : failed) names.add(Cards.stats(s.cards.get(i)).name);
        if (s.glitch) {
            Dice.log(g, p.name + "'s Freighter Stack is already glitched: " + String.join(", ", names) + " (" + why + ") change nothing (1B6e).", p.idx, null);
            return;
        }
        s.glitch = true;
        if (hits != null) hits.add(p.name + ": Freighter Stack glitched (" + String.join(", ", names) + ")");
        Dice.log(g, "Glitch! " + p.name + "'s Freighter Stack suffers a Glitch instead of decommissioning " + String.join(", ", names) + " (" + why + ", 1B6e).", p.idx, "bad");
    }

    /** The first free Outpost slot of the player, or null (E3: two Outpost chits). */
    public static String freeOutpostKey(Player p) {
        return p.stacks.out1 == null ? "out1" : (p.stacks.out2 == null ? "out2" : null);
    }

    private static boolean hasCargo(Stack s) { return s != null && (!s.cards.isEmpty() || s.allFts() > 0 || s.cubesOr0() > 0); }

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
        MobileFactory.bigCubeGone(g, p, s.node); // 1B6c / 1B7a: the big cube may have been the Factory of a Claim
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
        if (s.cubesOr0() > 0) Dice.log(g, s.cubesOr0() + " carried Mobile Factor" + (s.cubesOr0() == 1 ? "y is" : "ies are") + " lost with the stack.", p.idx, null);
        p.stacks.freighter = null;
    }
}
