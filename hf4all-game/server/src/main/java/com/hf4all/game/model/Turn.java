package com.hf4all.game.model;

import java.util.List;

/** Per-turn bookkeeping ({@code G.turn}), reset when a player's turn begins. */
public final class Turn {
    /** Operation done this turn (operation id) or null. */
    public String op;
    /** The Rocket has moved this Turn (H1b); other Spacecraft are in {@link #movedCraft}. */
    public boolean moved;
    /**
     * Stack keys of the other Spacecraft that moved this Turn (1A3, H1b); null until one does.
     * Use {@code StateOps.hasMoved} / {@code markMoved}, which keep the Rocket in {@link #moved}.
     */
    public List<String> movedCraft;
    /**
     * Ids ({@code CardInst.uid}) of the cards that moved this Turn in a Spacecraft (H1b: no component moves twice);
     * kept only in a Module 1 game, where cargo can change Spacecraft, and null until one moves.
     */
    public List<Integer> movedCards;
    /**
     * Module 2 (2B2d): the key of the Bernal Stack ("kalpana" / "stanford") that was activated this Turn - only one Bernal Stack
     * per player may activate and use its Fuel Strip in a Turn; null until one does (always in a core game).
     */
    public String bernal;
    /** Module 2 (2C1b, 2C1c): uids of the Prospector / Industrialist Colonists that already used their once-per-Turn free action this Turn; null until one does. */
    public List<Integer> colonistFree;
    /** Module 0 (O4): the Ideology whose Law the player lobbied this Turn (it is in force for them until the Turn ends); null until they lobby. */
    public String lobbied;
    /** Futures: the once-per-Turn free actions a completed Future gave that were used this Turn ("homestead", "seti"); null until one is. */
    public java.util.List<String> futureFree;
    /** Module 4 (4B3): the Proposal Review of this Turn's contract auction step - the deck whose top card was discarded; null until then. */
    public String contractDeck;
    /** Module 4 (4B3): the contract auction step after a Fundraise is over (started and resolved, or abandoned); null until then. */
    public Boolean contractDone;
    public boolean mooncable;
    public boolean crewDirt;
    public boolean felony;
    public boolean murder;
    public int glitchRepairs;
    public OpDetail opDetail;
    /** Site where this turn's landing put the first Humans (glory may be taken). */
    public String gloryEligible;

    public static Turn fresh() { return new Turn(); }

    public static final class OpDetail {
        public int won;
        public int price;
        public OpDetail() {}
        public OpDetail(int won, int price) { this.won = won; this.price = price; }
    }
}
