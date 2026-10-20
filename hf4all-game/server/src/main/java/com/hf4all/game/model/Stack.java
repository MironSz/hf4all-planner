package com.hf4all.game.model;

import java.util.ArrayList;
import java.util.List;

/**
 * A stack of cards on a playmat slot. LEO has neither {@code node} nor
 * {@code fts} (its FTs are the player's Aquas); only the Rocket has a Fuel Strip.
 */
public final class Stack {
    public String node;
    public List<CardInst> cards = new ArrayList<>();
    /** Water FTs (blue beads). */
    public Integer fts;
    /**
     * Isotope FTs (gold beads, F4, 1C1c): null when the stack has none (always null in a core
     * game). Each has Mass 1 like a water FT; the player's iso-standard says their type.
     */
    public Integer isoFts;
    public Fuel fuel;
    public boolean glitch;
    /** Engines built for this stack as a Rocket (null when none); they travel with the stack. */
    public List<Engine> engines;

    public Stack() {}

    /** A new Rocket / Outpost on a Space (E2c); the Rocket starts with no Fuel Strip state. */
    public static Stack at(String node) {
        Stack s = new Stack();
        s.node = node;
        s.fts = 0;
        return s;
    }

    public int ftsOr0() { return fts == null ? 0 : fts; }

    public int isoFtsOr0() { return isoFts == null ? 0 : isoFts; }

    /** Water and isotope FTs together: the beads that weigh on the stack (F2). */
    public int allFts() { return ftsOr0() + isoFtsOr0(); }

    /** Set the isotope FTs; zero is stored as null so a core game's state never carries the field. */
    public void setIsoFts(int n) { isoFts = n > 0 ? n : null; }

    /** All FTs of the stack are lost (hazard, comet, emptied stack). */
    public void loseFts() {
        fts = 0;
        isoFts = null;
    }
}
