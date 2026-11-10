package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.goals.leaf.ColonyLeaf;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Colonists;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * colonists-01 (changes 186-188): the Colonist on the Home Bernal rides with the factory kit, an Industrialist's or Prospector's free action
 * is priced at the Site, and a Colonist standing on a bare Factory of ours founds its Colony any year.
 */
class ColonistRidesTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    /** An Industrialist (Malcolm) and an Engineer (Siren Cybernautics), both Human. */
    private static final String MALCOLM = "M2C183", SIREN = "M2C181";

    private static BotParams params(boolean rides) {
        BotParams p = BotParams.defaults();
        p.factoryNetwork.maxFuelTanks = 24; // the fixture's Crew reaches no Site on fewer (CrewlessFactoryTest)
        p.factoryNetwork.colonistRides = rides;
        return p;
    }

    private record Setup(FactoryNetworkGoal goal, GoalPlanner planner) {}

    private static Setup setup(BotParams params) {
        FactoryNetworkGoal goal = new FactoryNetworkGoal(params);
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        planner.begin(List.of(new HomeBernalGoal(params), goal, new GoodRocketGoal(params)));
        return new Setup(goal, planner);
    }

    /** Our Colonists in play replaced by one of card {@code id} in the Home Bernal stack; its card. */
    private static CardInst onlyColonistAtHome(GameState g, int me, String id) {
        Player p = g.players.get(me);
        for (String k : StateOps.STACKS) { Stack s = p.stacks.get(k); if (s != null) s.cards.removeIf(Colonists::isColonist); }
        CardInst c = CardInst.patent(id, "w", Operations.newUid(g));
        p.stacks.get(BernalStack.homeKey(p)).cards.add(c);
        return c;
    }

    /** The working kit from the decks into the Home Bernal stack (the Bank), as White-Sides. */
    private static void kitAtHome(Setup s, GameState g, int me) {
        Player p = g.players.get(me);
        List<CardInst> kit = new ArrayList<>();
        for (String id : FactoryNetworkGoalTest.kitInHand(s.goal(), g, me)) { p.hand.remove(id); kit.add(CardInst.patent(id, "w", Operations.newUid(g))); }
        p.stacks.get(BernalStack.homeKey(p)).cards.addAll(kit);
        p.aquas = 30;
    }

    @Test
    void theColonistAtTheBankRidesWithTheFactoryKit() {
        Setup s = setup(params(true));
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        kitAtHome(s, g, me);
        CardInst malcolm = onlyColonistAtHome(g, me, MALCOLM);
        assertEquals(malcolm.uid, FactoryNetworkGoal.riderAtBank(g, me).uid);
        FactoryKitGoal.Kit kit = s.goal().kit(g, me);
        List<FactoryNetworkGoal.KitShip> ships = FactoryNetworkGoal.kitShips(g, me, kit, s.planner().context());
        assertFalse(ships.isEmpty(), "the kit flies");
        List<FactoryNetworkGoal.KitShip> carrying = ships.stream().filter(k -> k.cargo().contains(malcolm.uid)).toList();
        assertFalse(carrying.isEmpty(), "the Industrialist is cargo");
        for (FactoryNetworkGoal.KitShip k : ships) // change 190: a ship without it only where its mass moves the Dry Mass to another Fuel Strip step
            if (!k.cargo().contains(malcolm.uid))
                assertTrue(carrying.stream().noneMatch(w -> w.crewAboard() == k.crewAboard() && FuelTrack.massToStep(w.ship().dry()) == FuelTrack.massToStep(k.ship().dry())), "a needless second ship");
        assertTrue(s.goal().rides(g, me, "industrialist"));
        List<FactoryNetworkGoal.SiteChoice> sites = s.goal().sites(g, me, kit, null);
        assertFalse(sites.isEmpty(), "a Site with the Colonist aboard");
        assertTrue(sites.get(0).cargo().contains(malcolm.uid), "the flight's plan assembles it");

        Setup off = setup(params(false));
        assertTrue(FactoryNetworkGoal.kitShips(g, me, off.goal().kit(g, me), off.planner().context()).stream().noneMatch(k -> k.cargo().contains(malcolm.uid)), "colonistRides off: it stays home");
        assertFalse(off.goal().rides(g, me, "industrialist"));
    }

    @Test
    void anIndustrialistOnTheClaimMakesTheIndustrializationFree() {
        BotParams params = params(true);
        Setup s = setup(params);
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        kitAtHome(s, g, me);
        CardInst malcolm = onlyColonistAtHome(g, me, MALCOLM);
        String site = "341";
        Site st = StateOps.site(g, site);
        st.claim = me;
        // The kit (and the Crew) into a Rocket on our Claim, the Industrialist still at the Bank.
        Stack home = p.stacks.get(BernalStack.homeKey(p));
        Stack r = Stack.at(site);
        for (CardInst c : new ArrayList<>(home.cards)) if (!BernalStack.isBernalCard(c) && !Colonists.isColonist(c)) { home.cards.remove(c); r.cards.add(c); }
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        FuelTrack.addFuel(r.fuel, 4, "water");
        FactoryNetworkGoal.Assessment without = s.goal().assess(g, me);
        assertEquals(5, without.stage(), without.detail());
        home.cards.remove(malcolm);
        r.cards.add(malcolm);
        StateOps.syncRocketDry(p);
        FactoryNetworkGoal.Assessment with = s.goal().assess(g, me);
        assertEquals(5, with.stage(), with.detail());
        assertEquals(without.price() - new Currency(params).turns(1), with.price(), 1e-9, "the Industrialist's free action saves the Operation (2C1c)");
        g.turn.colonistFree = new ArrayList<>(List.of(malcolm.uid));
        assertEquals(without.price(), s.goal().assess(g, me).price(), 1e-9, "its free action used this Turn: the Operation again");
    }
}
