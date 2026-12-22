package com.hf4all.game.bot.portfolio;

/**
 * Compact, self-contained configuration for the Portfolio Executive MPC bot.
 * All economic, risk, hysteresis, and phase parameters live here (~30 interpretable knobs).
 */
public final class PortfolioConfig {

    // --- Valuation / Currency (all in VP-equivalents) ---
    public double vpPerTurnEarly = 0.45;
    public double vpPerTurnMid = 0.65;
    public double vpPerTurnLate = 0.90;

    public double aquaVpLow = 0.55;         // marginal VP of 1 Aqua when purse is thin
    public double aquaVpFloor = 0.08;       // floor when purse is flush (still prefers cheaper routes)
    public int aquaLowThreshold = 6;
    public int aquaHighThreshold = 20;
    public int aquaHomeLowThreshold = 4;
    public int aquaHomeHighThreshold = 14;
    public int aquaFadeYears = 16;          // last N years: free Aquas fade toward endShare
    public double aquaFadeEndShare = 0.15;

    // --- Commitment, Hysteresis & Stall Guard ---
    public double commitBonusShare = 0.25;  // challenger must beat committed primary ROI by +25%
    public int maxStallTurns = 4;           // turns without milestone advance before dropping project
    public int blacklistTurns = 4;          // cooldown after dropping a stalled project
    public int planHorizonTurns = 14;       // max turns a project builder simulates forward

    // --- Strategic Priorities & Gates ---
    public double homeBernalValue = 16.0;   // Home Bernal: 9+ direct VP + privilege + +1 Aqua/turn + colonist
    public int homeBernalMaxYear = 36;      // still built later, but factory can run alongside after this
    public double factoryBaseCapValue = 6.0;// option value of a new Factory beyond stock VP
    public double duplicateTypePenalty = 4.0;
    public double dirtsideLabBonus = 6.0;
    public double gwBaseValue = 12.0;
    public double twPromoValue = 14.0;
    public double freighterValue = 7.0;
    public double implantNewKindVp = 2.5;
    public double colonistValue = 3.5;
    public double gloryBonusVp = 2.5;

    // --- Gates ---
    public int futuresFromYear = 48;        // gate heavy Future planning until late game with GW
    public boolean futuresNeedGw = true;
    public int endgameYears = 10;           // switch into VP harvest regime
    public int minFreeCubesForDelegate = 3; // reserve cubes for Factories

    // --- Risk & Safety ---
    public double riskWeight = 1.0;
    public double maxBeltLossP = 0.34;      // reject routes with >33% belt card-loss risk (Home Bernal stricter)
    public double maxHomeBernalBeltP = 0.17;
    public int flareSafeRad = 5;
    public int minLiftoffReserveBurns = 1;

    // --- Contracts ---
    public boolean contractAfterHome = true;
    public int contractSafetyMargin = 1;    // extra years buffer over computed route turns
    public double contractDefaultPenaltyVp = 6.0;
    public int maxFuelTanksAtBank = 12;

    // --- Research & Auctions ---
    public int maxBidOwn = 2;
    public int maxBidRival = 1;
    public int maxBidRich = 6;
    public double richBidShare = 0.25;
    public int researchReserveAquas = 4;

    // --- Planner Budgets ---
    public int maxRouteTurns = 6;
    public int topSitesToConsider = 10;
    public int maxPiggybackParents = 4;

    public static PortfolioConfig defaults() { return new PortfolioConfig(); }
}
