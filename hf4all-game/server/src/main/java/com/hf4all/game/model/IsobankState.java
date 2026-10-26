package com.hf4all.game.model;

/**
 * Module 4 (4D): isotope monetization and the isobank ({@code GameState.isobank}); null until the first monetization (the isobank is founded at once), so no
 * other game carries it. The starship chit lies under the Factory cube or the Bernal that caused it; the seven isovaults of the starship stack placard are
 * {@link #vaults} (one per player colour) and {@link #speculator}.
 */
public final class IsobankState {
    /** "factory" (the chit under a Factory cube), "bernal" (an Anchored Bernal, whose owner is the isobanker), or null when it was lost (no Dirtside left, 4D2h). */
    public String kind;
    /** The Space of the starship chit: the Factory's Site, or the Bernal's Space. */
    public String node;
    /** The owner of the Factory cube while the isobank is a Factory. */
    public Integer cube;
    /** The isobanker (4D2): the owner of the isobank Bernal; kept for good once held (4D2g), except as 4D2f / 4D2h move it. */
    public Integer banker;
    /** The Bernal's stack key (of {@link #banker}) while the isobank is a Bernal. */
    public String key;
    /** Isotopes (gold beads) in the isovault of each player's colour. */
    public int[] vaults;
    /** Isotopes in the speculator's isovault (FINAO payments, 4D1c). */
    public int speculator;

    public IsobankState() {}

    public IsobankState(int players) { vaults = new int[players]; }
}
