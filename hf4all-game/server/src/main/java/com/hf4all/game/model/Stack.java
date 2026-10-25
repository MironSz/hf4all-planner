package com.hf4all.game.model;

import java.util.ArrayList;
import java.util.List;

/**
 * A stack of cards on a playmat slot. LEO has neither {@code node} nor
 * {@code fts} (its FTs are the player's Aquas); only the Rocket has a Fuel Strip.
 */
public class Stack {
    public String node;
    public List<CardInst> cards = new ArrayList<>();
    /** Water FTs (blue beads). */
    public Integer fts;
    /**
     * Isotope FTs (gold beads, F4, 1C1c): null when the stack has none (always null in a core
     * game). Each has Mass 1 like a water FT; the player's iso-standard says their type.
     */
    public Integer isoFts;
    /**
     * Module 1 (1B6a): the Mobile Factory cubes (small cubes) carried as Cargo, each with the Mass of the
     * promoted Freighter card; null when none (always null in a core game). Use {@link #cubesOr0}.
     */
    public Integer cubes;
    public Fuel fuel;
    public boolean glitch;
    /**
     * Module 2 (2A5): set on a Bernal Stack that is Anchored - a Colony dome stands on its figure. The value is the anchoring sequence
     * number (from {@code GameState.uid}), which orders who got a Factory as a Dirtside first (2Ba). Null when not anchored, always in a core game.
     */
    public Integer anchored;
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

    public int cubesOr0() { return cubes == null ? 0 : cubes; }

    /** Set the carried Mobile Factory cubes; zero is stored as null so a core game's state never carries the field. */
    public void setCubes(int n) { cubes = n > 0 ? n : null; }

    /** Water and isotope FTs together: the beads that weigh on the stack (F2). */
    public int allFts() { return ftsOr0() + isoFtsOr0(); }

    /** Set the isotope FTs; zero is stored as null so a core game's state never carries the field. */
    public void setIsoFts(int n) { isoFts = n > 0 ? n : null; }

    /** All FTs of the stack are lost (hazard, comet, emptied stack); so are the Mobile Factory cubes it carried. */
    public void loseFts() {
        fts = 0;
        isoFts = null;
        cubes = null;
    }
}
