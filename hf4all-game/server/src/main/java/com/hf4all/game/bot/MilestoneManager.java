package com.hf4all.game.bot;

import com.hf4all.game.bot.goals.DirtsideBernalGoal;
import com.hf4all.game.bot.goals.ElevatorGoal;
import com.hf4all.game.bot.goals.FreighterGoal;
import com.hf4all.game.bot.goals.FuturesGoal;
import com.hf4all.game.bot.goals.GwRocketGoal;
import com.hf4all.game.bot.goals.PromotionsGoal;
import com.hf4all.game.bot.goals.RocketPickupGoal;
import com.hf4all.game.bot.goals.SaturnFactoriesGoal;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;

/**
 * Evaluates strategic progression milestones for a seat and gates heavy late-game
 * goal proposals until prerequisite infrastructure is established.
 */
public final class MilestoneManager {

    private MilestoneManager() {}

    /** Point-in-time strategic milestone snapshot for one player. */
    public record Snapshot(
            boolean homeBernal,
            boolean firstFactory,
            boolean stableEconomy,
            boolean lateTech,
            boolean endgame,
            int factories,
            int claims,
            int colonies,
            boolean hasGwOrFreighter,
            boolean hasSecondBernal) {

        /** Whether pursuing GW/TW rocket goals makes strategic sense now. */
        public boolean allowGwPlanning() { return firstFactory; }

        /** Whether pursuing Freighter logistics makes strategic sense now. */
        public boolean allowFreighterPlanning() { return firstFactory; }

        /** Whether a Dirtside Bernal should be pursued now. */
        public boolean allowDirtsideBernal() { return homeBernal && firstFactory; }

        /** Whether Futures attempts should be actively planned now. */
        public boolean allowFuturesPlanning() { return firstFactory || lateTech || endgame; }

        /** Whether Colony founding / Homesteading should be prioritized. */
        public boolean preferColonies() { return endgame || factories >= 2; }

        /**
         * Returns whether a Layer-1 goal should be active in {@link MissionGenerator},
         * preventing premature expensive route searches before prerequisite milestones.
         */
        public boolean allowGoal(String goalId) {
            if (goalId == null) return true;
            return switch (goalId) {
                case GwRocketGoal.ID -> allowGwPlanning();
                case FreighterGoal.ID -> allowFreighterPlanning();
                case DirtsideBernalGoal.ID -> allowDirtsideBernal();
                case FuturesGoal.ID -> allowFuturesPlanning();
                case SaturnFactoriesGoal.ID -> firstFactory;
                case com.hf4all.game.bot.goals.ClaimTourGoal.ID -> homeBernal;
                case PromotionsGoal.ID -> firstFactory;
                case ElevatorGoal.ID -> firstFactory;
                case RocketPickupGoal.ID -> homeBernal;
                default -> true;
            };
        }
    }

    /** Computes the milestone snapshot for seat {@code me} without mutating {@code g}. */
    public static Snapshot evaluate(GameState g, int me) {
        Player p = g.players.get(me);
        boolean homeBernal = BernalStack.hasHome(p);
        int factories = 0, claims = 0, colonies = 0;
        for (String id : StateOps.siteIds(g)) {
            Site s = g.sites.get(id);
            if (s == null || s.claim == null || s.claim != me) continue;
            claims++;
            if (s.factory) factories++;
            if (s.colony) colonies++;
        }
        boolean firstFactory = factories >= 1;
        boolean stableEconomy = (homeBernal && p.aquas >= 6) || firstFactory;
        boolean hasGwOrFreighter = p.stacks.freighter != null || hasLateTechCards(p);
        boolean hasSecondBernal = countBernals(p) >= 2;
        boolean endgame = PhaseManager.isEndgame(g);
        return new Snapshot(homeBernal, firstFactory, stableEconomy, hasGwOrFreighter, endgame,
                factories, claims, colonies, hasGwOrFreighter, hasSecondBernal);
    }

    private static int countBernals(Player p) {
        int count = 0;
        for (String id : p.hand) if ("bernal".equals(GameData.get().cards.deckOf(id))) count++;
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null) continue;
            for (CardInst c : s.cards) if (BernalStack.isBernalCard(c)) count++;
        }
        return count;
    }

    private static boolean hasLateTechCards(Player p) {
        for (String id : p.hand) {
            String deck = GameData.get().cards.deckOf(id);
            if ("gw".equals(deck) || "freighter".equals(deck)) return true;
        }
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null) continue;
            for (CardInst c : s.cards) {
                if ("p".equals(c.side)) return true;
                String deck = GameData.get().cards.deckOf(c.id);
                if ("gw".equals(deck) || "freighter".equals(deck)) return true;
            }
        }
        return false;
    }
}
