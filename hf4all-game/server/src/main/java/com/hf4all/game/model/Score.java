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
    public int tokens;
    public int total;
}
