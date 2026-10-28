package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Goal;

import java.util.List;

/** The goal sets of the {@code GoalBot} (BOT-KONCEPCJA-2, section 1); more goals join as they are implemented. */
public final class Goals {

    private Goals() {}

    /** The standard set: the Home Bernal, hand hygiene, a better rocket, claims and glory, the first factory, the Crew home, Glitch repair, the flare, the endgame, the Dirtside Bernal, Futures, money. */
    public static List<Goal> standard(BotParams params) {
        return List.of(new HomeBernalGoal(params), new HandHygieneGoal(params), new RocketGoal(params), new ClaimsGloryGoal(params),
                new FactoryGoal(params), new CrewHomeGoal(params), new GlitchRepairGoal(params), new FlareGoal(params), new EndgameGoal(params),
                new DirtsideBernalGoal(params), new FuturesGoal(params), new AquasGoal(params));
    }
}
