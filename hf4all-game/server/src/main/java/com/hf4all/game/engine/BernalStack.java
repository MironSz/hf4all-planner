package com.hf4all.game.engine;

import com.hf4all.game.data.GameData;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;

import static com.hf4all.game.engine.RuleError.check;

/**
 * Bernal Stacks (Module 2, 2B, 2B1, 2B2): a Bernal card with a Bernal Figure - Kalpana (a finned sphere) or Stanford (a torus), mechanically
 * identical - forms a Spacecraft stack of its own, in the slot {@code Player.Stacks.kalpana} / {@code stanford} (stack keys {@value #KALPANA} /
 * {@value #STANFORD}). It must contain its Bernal card (2B1); with none it is dissolved like a Freighter Stack ({@link #dissolve}): the Figure
 * goes back to the Reserves and the Cargo becomes an Outpost (E6) or is decommissioned. A Bernal card may also be carried as Cargo in any other
 * stack (2B1b, 2B2e: no limit).
 *
 * <p>A Bernal Stack moves like a Rocket ({@link Movement}, craft key = the stack key): the Bernal's thrust triangle (3 > 3, dirt, pushable) with
 * the supports in the stack, or another thruster of the stack, on its own Fuel Strip. Every Bernal Stack is a dirt rocket: any FTs loaded
 * into it become dirt Fuel (F4d). Only ONE Bernal Stack of a player may activate and use its Fuel Strip in a Turn (2B2d, {@code Turn.bernal}).
 *
 * <p>Fuel Strip (interpretation of G2b / 2B2d): a Bernal that is not used for movement keeps no Fuel. At the end of its owner's Turn the Fuel
 * Strip of every Bernal Stack that did not move that Turn is emptied ({@link #forfeitUnused}); when the Bernal card becomes Cargo (the stack
 * dissolves) the Fuel is lost with it. So Fuel is loaded and used in the same Turn; what a Bernal that moved has left stays for the next.
 */
public final class BernalStack {

    private BernalStack() {}

    public static final String KALPANA = "kalpana";
    public static final String STANFORD = "stanford";
    /** The two Bernal Figures, in the order a free one is picked by default. */
    public static final List<String> KEYS = List.of(KALPANA, STANFORD);

    public static boolean isKey(String key) { return KALPANA.equals(key) || STANFORD.equals(key); }

    /** Is this stack card a Bernal card (either side)? */
    public static boolean isBernalCard(CardInst c) {
        return c != null && c.crew == null && "bernal".equals(GameData.get().cards.deckOf(c.id));
    }

    /** Index of the first Bernal card in a card list, or -1. */
    public static int indexOfCard(List<CardInst> cards) {
        for (int i = 0; i < cards.size(); i++) if (isBernalCard(cards.get(i))) return i;
        return -1;
    }

    public static boolean holdsCard(Stack s) { return s != null && indexOfCard(s.cards) >= 0; }

    /** The Bernal Figures the player has not placed. */
    public static List<String> freeFigures(Player p) {
        List<String> out = new ArrayList<>();
        for (String k : KEYS) if (p.stacks.get(k) == null) out.add(k);
        return out;
    }

    /** Name of a figure for messages: "Kalpana" / "Stanford". */
    public static String figureName(String key) { return KALPANA.equals(key) ? "Kalpana" : "Stanford"; }

    /**
     * The figure for a new Bernal Stack: {@code wanted} when given (it must be free), else the first free one; null when both are in use
     * (the Bernal card then travels as Cargo, 2B1b).
     */
    public static String pickFigure(Player p, String wanted) {
        List<String> free = freeFigures(p);
        if (wanted != null && !wanted.isEmpty()) {
            check(isKey(wanted), "Pick the Kalpana or the Stanford Bernal Figure (2B).");
            check(free.contains(wanted), "Your " + figureName(wanted) + " Figure is already on the map (2B).");
            return wanted;
        }
        return free.isEmpty() ? null : free.get(0);
    }

    /**
     * 2B1 / 2B2d: Fuel of a Bernal Stack that did not move this Turn is forfeited at the end of its owner's Turn (see the class comment).
     */
    public static void forfeitUnused(GameState g, Player p) {
        for (String k : KEYS) {
            Stack s = p.stacks.get(k);
            if (s == null || s.fuel == null || StateOps.hasMoved(g, k)) continue;
            if (FuelTrack.fuelSteps(s.fuel) > 0) Dice.log(g, p.name + "'s " + figureName(k) + " Bernal did not move this Turn: its Fuel is forfeited (2B2d).", p.idx, null);
            s.fuel = null;
        }
    }

    private static boolean hasCargo(Stack s) { return s != null && (!s.cards.isEmpty() || s.allFts() > 0 || s.cubesOr0() > 0); }

    /**
     * A Bernal Stack with no Bernal card (it left as Cargo, was decommissioned, was lost to an event) is dissolved: the Figure returns to the
     * Reserves, its Fuel is lost, and what is left becomes an Outpost (E6) when a slot is free, else it is decommissioned (cards to the Hand,
     * FTs lost). Called from {@link StateOps#cleanupStacks}.
     */
    public static void dissolve(GameState g, Player p) {
        for (String key : KEYS) {
            Stack s = p.stacks.get(key);
            if (s == null || holdsCard(s)) continue;
            p.stacks.set(key, null);
            s.fuel = null;
            s.engines = null;
            if (!hasCargo(s)) {
                Dice.log(g, p.name + "'s " + figureName(key) + " Bernal Stack has no Bernal card: the Figure returns to the Reserves.", p.idx, null);
                continue;
            }
            String k = FreighterStack.freeOutpostKey(p);
            if (k != null) {
                p.stacks.set(k, s);
                Dice.log(g, p.name + "'s " + figureName(key) + " Bernal Stack has no Bernal card: the Figure returns to the Reserves and its Cargo becomes " + StateOps.STACK_NAME.get(k) + " (2B1, E6).", p.idx, null);
                continue;
            }
            Dice.log(g, p.name + "'s " + figureName(key) + " Bernal Stack has no Bernal card and no Outpost chit is free: its Cargo is decommissioned (2B1).", p.idx, "bad");
            p.stacks.set(key, s); // decommission works through the slot
            for (int i = s.cards.size() - 1; i >= 0; i--) Actions.decommission(g, p.idx, key, i, Actions.Decom.of(false, false, "Bernal Stack dissolved"));
            if (s.ftsOr0() > 0) Dice.log(g, s.fts + " FTs are lost with the stack.", p.idx, null);
            if (s.isoFtsOr0() > 0) Dice.log(g, s.isoFts + " isotope FTs are lost with the stack.", p.idx, null);
            p.stacks.set(key, null);
        }
    }
}
