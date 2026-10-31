package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.goals.leaf.AcquireCardLeaf;
import com.hf4all.game.bot.goals.leaf.AnchorLeaf;
import com.hf4all.game.bot.goals.leaf.AquasLeaf;
import com.hf4all.game.bot.goals.leaf.BoostLeaf;
import com.hf4all.game.bot.goals.leaf.ClaimLeaf;
import com.hf4all.game.bot.goals.leaf.ColonyLeaf;
import com.hf4all.game.bot.goals.leaf.CubesLeaf;
import com.hf4all.game.bot.goals.leaf.DiscardCardLeaf;
import com.hf4all.game.bot.goals.leaf.ElevatorLeaf;
import com.hf4all.game.bot.goals.leaf.EtProduceLeaf;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.bot.goals.leaf.IndustrializeLeaf;
import com.hf4all.game.bot.goals.leaf.PromoteLeaf;
import com.hf4all.game.bot.goals.leaf.RefuelLeaf;
import com.hf4all.game.bot.goals.leaf.WriteOffLeaf;

import java.util.List;

/** The goal sets of the {@code GoalBot} (BOT-KONCEPCJA-2, section 1; BOT-KONCEPCJA-3, section 6); more goals join as they are implemented. */
public final class Goals {

    private Goals() {}

    /**
     * The standard set: the Home Bernal, hand hygiene, a better rocket, claims and glory, the first factory, the Crew home, Glitch
     * repair, the flare, the endgame, the Dirtside Bernal, Futures, and the standing money leaf ({@link AquasLeaf}).
     */
    public static List<Goal> standard(BotParams params) {
        return List.of(new HomeBernalGoal(params), new HandHygieneGoal(params), new RocketGoal(params), new ClaimsGloryGoal(params),
                new FactoryGoal(params), new CrewHomeGoal(params), new GlitchRepairGoal(params), new FlareGoal(params), new EndgameGoal(params),
                new DirtsideBernalGoal(params), new FuturesGoal(params), new AquasLeaf(params));
    }

    /** The factories of the leaves (BOT-KONCEPCJA-3, section 3, layer 3): the eight of fragment 2 and the seven Operations on the spot. */
    public static List<GoalFactory> leaves(BotParams params) {
        return List.of(AcquireCardLeaf.factory(params), AquasLeaf.factory(params), BoostLeaf.factory(params), FlightLeaf.factory(params),
                RefuelLeaf.factory(params), DiscardCardLeaf.factory(params), CubesLeaf.factory(params), WriteOffLeaf.factory(params),
                AnchorLeaf.factory(params), ClaimLeaf.factory(params), IndustrializeLeaf.factory(params), ColonyLeaf.factory(params),
                PromoteLeaf.factory(params), ElevatorLeaf.factory(params), EtProduceLeaf.factory(params));
    }

    /** Register the leaves' factories with the planner's registry (the bot does it; tests that plan with v2 goals too). */
    public static void registerLeaves(GoalPlanner planner, BotParams params) {
        for (GoalFactory f : leaves(params)) planner.registry().register(f);
    }
}
