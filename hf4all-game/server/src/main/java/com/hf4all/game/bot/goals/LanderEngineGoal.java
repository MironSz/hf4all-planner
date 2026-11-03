package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.BotParams;

/**
 * A strong engine for the landing ({@code lander-engine}, listed from the start): it lands on Sites and need not fly the whole route. It
 * reads the lander part of the good ship ({@link GoodRocketGoal}): the net thrust of its strongest engine against the wanted net, above 6
 * at the start of the game and moving toward 17, its fuel per Burn no matter. It answers for the Rocket's Glitch.
 */
public final class LanderEngineGoal extends GoodRocketGoal {

    public static final String ID = "lander-engine";

    private final BotParams params;

    public LanderEngineGoal(BotParams params) {
        super(params);
        this.params = params;
    }

    @Override public String name() { return ID; }

    @Override protected double own(double cruise, double lander) { return lander; }

    @Override protected double stepShare() { return 0.5; }

    @Override protected double priority() { return params.goodRocket.landerPriority; }
}
