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

    @Test
    void aColonistOnABareFactoryFoundsTheColonyAnyYearAndTheCrewDoesNot() {
        BotParams params = params(true);
        Setup s = setup(params);
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        g.year = 20; // far before the Crew's window (colonies.years)
        CardInst siren = onlyColonistAtHome(g, me, SIREN);
        String site = "341";
        Site st = StateOps.site(g, site);
        st.claim = me;
        st.factory = true;
        ColoniesGoal colonies = new ColoniesGoal(params);
        colonies.begin(s.planner().context());
        assertFalse(colonies.active(g, me), "the Colonist at home, the Crew's window far: nothing to do");

        // The Crew and the Colonist on the Factory.
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        p.stacks.get(BernalStack.homeKey(p)).cards.remove(siren);
        Stack r = Stack.at(site);
        r.cards.add(crew);
        r.cards.add(siren);
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        assertTrue(colonies.active(g, me), "a founder Colonist stands there (change 188)");
        assertEquals(params.colonies.priority, colonies.importance(g, me), 1e-9);
        assertTrue(colonies.distance(g, me) > 0);
        List<Boost> bs = colonies.boosts(g, me, s.planner().context()).stream().filter(b -> ColonyLeaf.NAME.equals(b.to())).toList();
        assertEquals(1, bs.size(), "boosts: " + bs);
        assertEquals(Map.of("site", site, "founder", "colonist"), bs.get(0).params());
        assertTrue(colonies.boosts(g, me, s.planner().context()).stream().noneMatch(b -> TransportGoal.NAME.equals(b.to())), "no Crew sent for Colonies before its window");

        ColonyLeaf leaf = new ColonyLeaf(Map.of("site", site, "founder", "colonist"), params);
        leaf.begin(s.planner().context());
        assertEquals(0, leaf.distance(g, me), 1e-9);
        List<MacroAction> ps = leaf.propose(g, me, s.planner().context());
        assertEquals(1, ps.size(), "only the Colonist founds it, not the Crew standing there: " + ps);
        assertTrue(ps.get(0).label().endsWith("with a Colonist"), ps.get(0).label());
        assertNotNull(ps.get(0));
    }

    @Test
    void aColonistWorthMoreKeptThanAColonyStaysAndFoundsOnceItIsNot() {
        BotParams params = params(true);
        Setup s = setup(params);
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        g.year = 20;
        CardInst malcolm = onlyColonistAtHome(g, me, MALCOLM);
        String site = "341";
        Site st = StateOps.site(g, site);
        st.claim = me;
        st.factory = true;
        p.stacks.get(BernalStack.homeKey(p)).cards.remove(malcolm);
        Stack r = Stack.at(site);
        r.cards.add(malcolm);
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        ColoniesGoal colonies = new ColoniesGoal(params);
        colonies.begin(s.planner().context());
        assertTrue(ColonistUse.founds(g, me, malcolm, site, params), "no open Claim: the Colony (1 VP) beats keeping it");
        assertTrue(colonies.active(g, me));

        // Six open Claims of ours: its free industrializations save six Operations, more than the Colony is worth (change 189).
        int claims = 0;
        for (com.hf4all.game.data.GameMap.Node n : com.hf4all.game.data.GameData.get().map.sites()) {
            String id = n.id;
            if (claims == 6) break;
            if (id.equals(site)) continue;
            Site o = StateOps.site(g, id);
            if (o.claim != null || o.factory || o.busted) continue;
            o.claim = me;
            claims++;
        }
        assertEquals(6, claims);
        double keep = ColonistUse.keepValue(g, me, malcolm, params);
        assertTrue(keep > ColonistUse.colonyValue(site, params), "keep " + keep);
        assertFalse(ColonistUse.founds(g, me, malcolm, site, params));
        assertFalse(colonies.active(g, me), "the Industrialist is kept: no Colony goal before the Crew's window");
        ColonyLeaf leaf = new ColonyLeaf(Map.of("site", site, "founder", "colonist"), params);
        leaf.begin(s.planner().context());
        assertTrue(leaf.propose(g, me, s.planner().context()).isEmpty(), "the leaf does not found it either");

        // The game's end near: the rate part fades, but the open Claims still count - the Colony waits for them, then comes.
        g.year = 80;
        assertFalse(ColonistUse.founds(g, me, malcolm, site, params));
        for (String id : StateOps.siteIds(g)) { Site o = g.sites.get(id); if (o != null && !id.equals(site) && o.claim != null && o.claim == me && !o.factory) o.claim = null; }
        assertTrue(ColonistUse.founds(g, me, malcolm, site, params));
    }

    @Test
    void aWriteOffNeverDecommissionsAHumanColonist() {
        BotParams params = params(true);
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        CardInst siren = onlyColonistAtHome(g, me, SIREN);
        p.stacks.get(BernalStack.homeKey(p)).cards.remove(siren);
        Stack r = Stack.at("341");
        CardInst other = CardInst.patent(g.decks.get("radiator").get(0), "w", Operations.newUid(g));
        r.cards.add(other);
        r.cards.add(siren);
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        MacroAction a = WriteOff.action(g, me, "rocket", null, "test", true);
        assertNotNull(a, "the radiator still goes");
        @SuppressWarnings("unchecked") List<String> ids = (List<String>) a.evidence().get(com.hf4all.game.bot.GoalPlanner.EV_DISCARDS);
        assertEquals(List.of(other.id), ids, "only the radiator goes back to the Hand, never the Human Colonist (a Felony, 2C2b)");
    }

    /**
     * Change 232 (colonists-02, HUB-03): a Colonist with the noAerobrake icon (Calypso 2 Seed Sail, 2C4) rides with the kit only on routes
     * that enter no aerobrake hazard; the engine ends the leg there. Seed 3327 loop g40 P0: the kit stood at #1184 from Y43 to Y84.
     */
    @Test
    void aColonistThatMayNotAerobrakeKeepsTheKitOffAerobrakeRoutes() {
        Setup s = setup(params(true));
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        kitAtHome(s, g, me);
        CardInst calypso = onlyColonistAtHome(g, me, "M2C180");
        assertTrue(RocketKit.noAerobrake(List.of(calypso)), "Calypso 2 Seed Sail may not aerobrake");
        FactoryKitGoal.Kit kit = s.goal().kit(g, me);
        var ctx = s.planner().context();
        boolean filtered = false;
        for (FactoryNetworkGoal.KitShip k : FactoryNetworkGoal.kitShips(g, me, kit, ctx)) {
            boolean aboard = k.cargo().contains(calypso.uid);
            assertEquals(aboard, k.ship().noAero(), "the flag follows the cargo");
            if (!aboard) continue;
            RocketKit.Ship ship = k.ship();
            int fuel = RocketKit.stepsAfter(ship.fuelSteps(), ship.wetStep(), 24);
            com.hf4all.game.bot.Routes rt = RocketKit.routes(ctx, ship, ship.node(), fuel, g.cyclePos);
            com.hf4all.game.bot.Routes free = RocketKit.routes(ctx, new RocketKit.Ship(ship.key(), ship.node(), ship.engine(), ship.dry(), ship.fuelSteps(), ship.wetStep(), ship.atBank(), ship.engines()), ship.node(), fuel, g.cyclePos);
            for (String node : rt.reachable()) for (com.hf4all.game.bot.RoutePlan r : rt.all(node)) assertFalse(RocketKit.entersAero(r), "an aerobrake route to " + node);
            for (String node : free.reachable()) for (com.hf4all.game.bot.RoutePlan r : free.all(node)) filtered |= RocketKit.entersAero(r);
        }
        assertTrue(filtered, "the fixture's unfiltered routes do aerobrake somewhere");
        for (FactoryNetworkGoal.SiteChoice c : s.goal().sites(g, me, kit, null))
            if (c.cargo().contains(calypso.uid)) assertFalse(RocketKit.entersAero(c.out()), "the kit flies Calypso through an aerobrake to " + c.node());
    }
}
