package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.BotParams;

/**
 * A thrifty engine for the way ({@code cruise-engine}, listed from the start): fly a Turn or three longer on little water. It reads the
 * cruise part of the good ship ({@link GoodRocketGoal}): the fuel per Burn of its thriftiest engine, below {@code goodRocket.thriftyFuel}
 * and as near zero as it gets, its thrust no matter, and the ship's Dry Mass.
 */
public final class CruiseEngineGoal extends GoodRocketGoal {

    public static final String ID = "cruise-engine";

    private final BotParams params;

    public CruiseEngineGoal(BotParams params) {
        super(params);
        this.params = params;
    }

    @Override public String name() { return ID; }

    @Override protected double own(double cruise, double lander) { return cruise; }

    @Override protected double stepShare() { return 0.5; }

    @Override protected double priority() { return params.goodRocket.cruisePriority; }

    @Override protected boolean ownsGlitch() { return false; }
}
