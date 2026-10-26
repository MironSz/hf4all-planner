package com.hf4all.game.model;

/** Victory point breakdown of one player (M2); in final scores also player and Aquas. */
public final class Score {
    public Integer player;
    public Integer aquas;
    public int claims;
    public int factories;
    public int colonies;
    public int rocket;
    public int stock;
    public int colonyBonus;
    public int glory;
    public int heroism;
    /** Module 1 (1E2): Mobile Factory cubes (and the big cube) that are not the Factory of a Claim: token VP, no stock VP; null when none. */
    public Integer mobile;
    /** Module 1 (1B9d): the stock VP gained because Space Elevators double the stock price of connected Factories (already in {@code stock}); null when none. */
    public Integer elevator;
    /** Module 2 (2B4): VP from Bernal abilities (+2 per Dirtside of a promoted Climate Control / Tourism Bernal, +1 per Colony dome of the Cancer Lab); null when none. */
    public Integer bernal;
    /** Module 2 (M2a, M2b): the token VP of the Bernals (already in {@code tokens}) - 1 per Bernal Figure in play, 2 per Colony dome on a Bernal; null when none. */
    public Integer bernalTokens;
    /** Module 2 (2B5, M2b): the dirtside hydration VP - an Anchored Home Bernal 6, any other Anchored Bernal the Hydration of all the Sites holding its Dirtside Factories; null when none. */
    public Integer hydration;
    /** Module 0 (M2a, O2a): the delegates in the Assembly, 1 token VP each (already in {@code tokens}); null without Module 0. */
    public Integer delegates;
    /** Module 0 (M2c, O7): the politics VP by the Active Law (skipped in Anarchy) - at game end by the final Law, during the game a projection by the current one (already in {@code total}); null without Module 0. */
    public Integer politics;
    /** Module 0: the Ideology whose Law {@link #politics} was counted by (the Active Law), null when Anarchy skips it or without Module 0. */
    public String politicsLaw;
    /** Futures (M2b): the VP of the orange stars that count now; null without Futures. */
    public Integer futures;
    /** Futures: the stars the player has, with the VP each scores now (0 for an Endgame star that is cancelled); null without Futures. */
    public java.util.List<StarScore> stars;
    /** Module 4 (4E2b): the VP of the fulfilled contracts (already in {@code total}); null without Module 4. */
    public Integer contracts;
    /** Module 4 (4E2c): minus the Aquas still owed on the unfulfilled contract (twice the advance if never boosted); 0 or negative, already in {@code total}; null without Module 4. */
    public Integer unfulfilled;
    /** Module 4 (4E2d): minus 3 (blue) or 6 (gold) for the default chit, if the player ends up holding it; 0 otherwise; null without Module 4. */
    public Integer defaultChit;
    /** Module 4 (4E4): Project Exodus scoring - rank VP + medallions + augmentations (already in {@code total}); null when no starshot scores. */
    public Integer exodus;
    public Integer exodusRank;
    public Integer exodusMedals;
    public Integer exodusAug;
    public int tokens;

    public static final class StarScore {
        public String future;
        public String card;
        public int vp;
        public boolean endgame;
        public boolean active;
    }
    public int total;
}
