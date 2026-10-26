package com.hf4all.game.model;

/**
 * The one unfulfilled contract of a player ({@code Player.contract}, 4B): a player has a single timepiece, so at most one contract that is won
 * and not yet fulfilled or paid off. The card itself is in the Hand ({@code Player.hand}, by id) or in one of the player's stacks (a
 * {@link CardInst} with this id); this record keeps what the card carries: its side, deadline (the timepiece), the late fee Aquas placed on it.
 */
public final class ContractRec {
    public String id;
    /** The side the contract was won on and keeps for the rest of the game: "f" blue, "r" gold. */
    public String side;
    /** The year the timepiece stands on: the contract is late once the Sunspot Cube leaves that year. */
    public int deadline;
    /** The timepiece shows the deadbeat side (4B5a). Null while on time. */
    public Boolean late;
    /** Aquas paid on the contract (late fees, 4B5b); they are kept when it defaults and counted against the advance. */
    public int paid;
    /** The contract has been boosted into the map at least once; a contract never boosted costs twice the advance to repay (4B5e). Null before. */
    public Boolean boosted;
    /** A default contract (4B5d, 4B6): in the Hand horizontally, can never be fulfilled, its abilities are locked. Null otherwise. */
    public Boolean defaulted;
    /** Mishap Insurance was in force (or lobbied) when the timepiece flipped: the first late fee is paid from the Pool (4B5b). Null otherwise. */
    public Boolean insured;
    /** Destination steps already announced (4B4d); null = none. */
    public Integer step;
    /** The destination(s) are reached: the contract must now come back to the Bank or LEO ("return", 4B4c). Null otherwise. */
    public Boolean reached;

    /** The Spaces where the steps announced so far were met (a later step may have to be a different Site, or a liftoff from the first); null = none. */
    public java.util.List<String> at;

    public boolean isLate() { return Boolean.TRUE.equals(late); }
    public boolean isDefault() { return Boolean.TRUE.equals(defaulted); }
    public boolean wasBoosted() { return Boolean.TRUE.equals(boosted); }
    public int stepsDone() { return step == null ? 0 : step; }
}
