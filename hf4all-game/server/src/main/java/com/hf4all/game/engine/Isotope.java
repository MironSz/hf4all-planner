package com.hf4all.game.engine;

import com.hf4all.game.data.GameData;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

/**
 * Isotope fuel of Module 1 (F4, 1C, 1C1): the player's iso-standard and the isotope grade names.
 *
 * <p>FTs are water (blue) or isotope (gold, {@code Stack.isoFts}). A player can produce isotope
 * FTs only once a GW/TW thruster of theirs is in space (1C-b); the spectral type of that card
 * (its Black-Side {@code spec}, the same on both sides, 1C3) is their iso-standard, the one type
 * of isotope fuel they produce, carry and warehouse (1C1c). The iso-standard changes only when a
 * new GW/TW card comes into space after the old one is lost or sold; the isotope FTs the player
 * holds then count as the new type, so no type is kept per FT.
 */
public final class Isotope {

    private Isotope() {}

    /** The patent deck of the GW/TW thrusters. */
    public static final String DECK = "gw";

    /** Is this stack card a GW/TW thruster (either side)? */
    public static boolean isGw(CardInst c) {
        return c != null && c.crew == null && DECK.equals(GameData.get().cards.deckOf(c.id));
    }

    /** The spectral type of a GW/TW card: its Black-Side type (the Purple-Side shows none, 1C3). */
    public static String specOf(CardInst c) { return Cards.sideStats(c.id, "b").spec; }

    /** A GW/TW thruster the player has in space (in any of their stacks), or null. */
    public static CardInst gwInSpace(Player p) {
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null) continue;
            for (CardInst c : s.cards) if (isGw(c)) return c;
        }
        return null;
    }

    /**
     * 1C-b: a GW/TW card has entered space for the player (ET produced, or received in a stack
     * transfer): its spectral type becomes their iso-standard. Nothing changes while they have
     * no such card, so the standard survives the card being lost.
     */
    public static void sync(GameState g, Player p) {
        CardInst gw = gwInSpace(p);
        if (gw == null) return;
        String spec = specOf(gw);
        if (spec == null || spec.equals(p.isoStd)) return;
        boolean first = p.isoStd == null;
        p.isoStd = spec;
        if (first) Contracts.isostandardEstablished(g); // Module 4: the contract decks flip to gold (4B1b)
        Dice.log(g, p.name + (first ? " establishes" : " changes") + " their iso-standard: " + typeName(spec) +
                " isotope fuel, from " + Cards.stats(gw).name + " (1C-b).", p.idx, "good");
    }

    /** "H (Helium-3)": a spectral type with its name. */
    public static String typeName(String spec) {
        String name = GameData.get().rules.spectralTypes.get(spec);
        return name == null ? String.valueOf(spec) : spec + " (" + name + ")";
    }

    /** "Isotope" -> gold: how messages call the colour of a fuel grade's Wet Mass chit / beads (F4a). */
    public static String colour(String grade) {
        if (grade == null) return "";
        return switch (grade) {
            case "dirt" -> "gray";
            case "water" -> "blue";
            case "isotope" -> "gold";
            default -> grade;
        };
    }

    /**
     * Why a thruster cannot burn on the Wet Mass chit it has (F4c): an Isotope thruster needs gold Fuel
     * (1C, 1C1b); a core thruster keeps the core game's wording.
     */
    public static String gradeNeeded(String thrusterGrade) {
        return "isotope".equals(thrusterGrade) ? "an Isotope thruster needs gold Fuel (F4c)" : "fuel grade too low for this thruster (F4c)";
    }

    /** Why a thruster cannot afterburn on the Wet Mass chit it has (F4c). */
    public static String afterburnGradeNeeded(String thrusterGrade) {
        return "isotope".equals(thrusterGrade) ? "an Isotope thruster needs gold Fuel to afterburn (F4c)" : "fuel grade too low to afterburn";
    }
}
