package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.GoalRegistry;
import com.hf4all.game.bot.goals.leaf.AcquireCardLeaf;
import com.hf4all.game.bot.goals.leaf.AnchorLeaf;
import com.hf4all.game.bot.goals.leaf.AquasLeaf;
import com.hf4all.game.bot.goals.leaf.BoostLeaf;
import com.hf4all.game.bot.goals.leaf.BuildBernalLeaf;
import com.hf4all.game.bot.goals.leaf.ClaimLeaf;
import com.hf4all.game.bot.goals.leaf.ColonyLeaf;
import com.hf4all.game.bot.goals.leaf.CubesLeaf;
import com.hf4all.game.bot.goals.leaf.DiscardCardLeaf;
import com.hf4all.game.bot.goals.leaf.ElevatorLeaf;
import com.hf4all.game.bot.goals.leaf.EtProduceLeaf;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.bot.goals.leaf.FutureAttemptLeaf;
import com.hf4all.game.bot.goals.leaf.HandHygieneLeaf;
import com.hf4all.game.bot.goals.leaf.IndustrializeLeaf;
import com.hf4all.game.bot.goals.leaf.PromoteLeaf;
import com.hf4all.game.bot.goals.leaf.RefuelLeaf;
import com.hf4all.game.bot.goals.leaf.RescueLeaf;
import com.hf4all.game.bot.goals.leaf.RocketFigureLeaf;
import com.hf4all.game.bot.goals.leaf.TransferLeaf;
import com.hf4all.game.bot.goals.leaf.WriteOffLeaf;

import java.util.List;

/** The goal sets of the {@code GoalBot} (BOT-KONCEPCJA-2, section 1; BOT-KONCEPCJA-3, section 6); more goals join as they are implemented. */
public final class Goals {

    private Goals() {}

    /**
     * The standard set (BOT-KONCEPCJA-3, section 8.6): the layer-1 goals - the Home Bernal, the factory network,
     * the endgame, the Dirtside Bernal, Futures, the Colonies, politics, the freighter, the elevator, Powersat, the GW rocket, the
     * promotions - the standing good rocket (it works from the start, by its own importance), and the standing leaves of money
     * ({@link AquasLeaf}) and room in the Hand ({@link HandHygieneLeaf}). Everything else is created by the boosts
     * ({@link #registerFactories}).
     */
    public static List<Goal> standard(BotParams params) {
        return List.of(new HomeBernalGoal(params), new FactoryNetworkGoal(params), new EndgameGoal(params),
                new DirtsideBernalGoal(params), new FuturesGoal(params), new ColoniesGoal(params), new PoliticsGoal(params), new FreighterGoal(params),
                new ElevatorGoal(params), new PowersatGoal(params), new ClaimTourGoal(params), new GwRocketGoal(params), new PromotionsGoal(params), new SaturnFactoriesGoal(params), new CruiseEngineGoal(params), new LanderEngineGoal(params), new StrongEngineGoal(params), new RocketPickupGoal(params), new ContractGoal(params), new com.hf4all.game.bot.goals.leaf.ImplantLeaf(params), new com.hf4all.game.bot.goals.leaf.ContractOpenLeaf(params), new AquasLeaf(params), new HandHygieneLeaf(params),
                new StuckShipGoal("rocket", params), new StuckShipGoal(com.hf4all.game.engine.BernalStack.KALPANA, params),
                new StuckShipGoal(com.hf4all.game.engine.BernalStack.STANFORD, params));
    }

    /** The factories of the leaves (BOT-KONCEPCJA-3, section 3, layer 3): the eight of fragment 2 and the seven Operations on the spot. */
    public static List<GoalFactory> leaves(BotParams params) {
        return List.of(AcquireCardLeaf.factory(params), AquasLeaf.factory(params), BoostLeaf.factory(params), FlightLeaf.factory(params),
                RefuelLeaf.factory(params), DiscardCardLeaf.factory(params), CubesLeaf.factory(params), WriteOffLeaf.factory(params),
                AnchorLeaf.factory(params), ClaimLeaf.factory(params), IndustrializeLeaf.factory(params), ColonyLeaf.factory(params),
                PromoteLeaf.factory(params), ElevatorLeaf.factory(params), EtProduceLeaf.factory(params), TransferLeaf.factory(params), com.hf4all.game.bot.goals.leaf.ShipSwapLeaf.factory(params),
                BuildBernalLeaf.factory(params), RocketFigureLeaf.factory(params), FutureAttemptLeaf.factory(params),
                RescueLeaf.factory(params), com.hf4all.game.bot.goals.leaf.ContractStepLeaf.factory(params));
    }

    /** The factories of the capability goals (BOT-KONCEPCJA-3, section 3, layer 2). */
    public static List<GoalFactory> capabilities(BotParams params) {
        return List.of(SupportChainGoal.factory(params), GoodRocketGoal.factory(params), FactoryKitGoal.factory(params), RobonautGoal.factory(params),
                BernalKitGoal.factory(params), TransportGoal.factory(params), CrewHomeGoal.factory(params), GlitchRepairGoal.factory(params),
                IsotopesGoal.factory(params));
    }

    /**
     * Register the factories of the leaves and the capability goals with the planner's registry, and the standing good rocket as a
     * helper the goals consult when a goal set does not list it (its card values, its reach and type: {@link GoalPlanner#setHelpers});
     * the bot does it, tests too.
     */
    public static void registerFactories(GoalPlanner planner, BotParams params) {
        registerFactories(planner.registry(), params);
        planner.setHelpers(List.of(new GoodRocketGoal(params)));
    }

    /** Registers all leaf and capability factories onto {@code registry}. */
    public static void registerFactories(GoalRegistry registry, BotParams params) {
        for (GoalFactory f : leaves(params)) registry.register(f);
        for (GoalFactory f : capabilities(params)) registry.register(f);
    }
}
