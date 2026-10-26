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
    /**
     * Module 4: the Spaces each Spacecraft entered this Turn, by stack key, in order, the Space it started on first (so "enter ..." destinations of contracts
     * can be checked after the move ended); null until one moves.
     */
    public java.util.Map<String, List<String>> path;
    /** Module 4: the stacks that made a Hazard Roll this Turn (FINAO is none); null until one does. */
    public List<String> hazRoll;
    /** Module 4: the stack keys whose Hazard was ignored this Turn by an ability limited to once a Turn; null until one is. */
    public List<String> hiUsed;
    /** Module 4: the tophat contract already paid a Hazard this Turn (4B2e); null until then. */
    public Boolean tophat;
    /** Module 4: the Transport ability was used this Turn (one destination a Turn); null until then. */
    public Boolean transport;
    /** Module 4: the free Air-eater refuel of the Refueling Trawler was used this Turn; null until then. */
    public Boolean airEater;
    /** Module 4 (4D1d): the Blue/Gold exchange of this Turn was used; and the Rival Isobank exchange (4B2f); null until then. */
    public Boolean exchanged;
    public Boolean rivalExchanged;
    /** Module 4 (4C2a): the players who owned a BEO Colony when this Turn began (they may exomigrate from the spaceborn queue); null outside Module 4. */
    public List<Integer> beo;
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
