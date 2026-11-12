package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.bot.goals.leaf.EtProduceLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 264 (HUB-07, option 2 held to its end): the Hand card a refit makes into the Rocket after the industrialization is held - while the
 * planned kit shares the Rocket's engine and a Claim of ours makes it, and after the Factory stands while the Rocket on it has no working
 * thruster - and the rocket goal makes it there.
 */
class KitRefitTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final String DE_LAVAL = "CT046", DD_FUSION = "CX087", KUCK = "CB060", BASALT = "CF073", PEBBLE = "CX080", MINI_MAG = "CX083", AMTEC = "CG104";

    /** KitOwnSupportsTest's Rocket (De Laval on the D-D reactor), the Hand's Kuck + Basalt + Mini-Mag, Pebble Bed on top: the kit shares the reactor. */
    private static GameState game() {
        GameState g = Fragment7Test.kitRocketAtHome(Fragment7Test.setup(), 8);
        int me = g.current;
        Player p = g.players.get(me);
        p.stacks.rocket.cards.removeIf(c -> c.crew == null);
        p.hand.clear();
        if (p.stacks.leo != null) p.stacks.leo.cards.clear();
        for (String id : List.of(DE_LAVAL, DD_FUSION, KUCK, BASALT, PEBBLE, MINI_MAG)) for (List<String> d : g.decks.values()) d.remove(id);
        p.stacks.rocket.cards.add(CardInst.patent(DE_LAVAL, "w", 990801));
        p.stacks.rocket.cards.add(CardInst.patent(DD_FUSION, "w", 990802));
        StateOps.syncRocketDry(p);
        p.hand.addAll(List.of(KUCK, BASALT, MINI_MAG));
        g.decks.get("reactor").add(0, PEBBLE);
        return g;
    }

    private static String claim(GameState g, int me, String spec) {
        for (var n : GameData.get().map.sites())
            if (spec.equals(n.spec) && !Operations.isLuna(n.id) && StateOps.site(g, n.id).claim == null) {
                StateOps.site(g, n.id).claim = me;
                return n.id;
            }
        throw new AssertionError("no free " + spec + " Site");
    }

    @Test
    void theRefitCardIsHeldWhileTheKitSharesTheEngine() {
        GameState g = game();
        int me = g.current;
        assertEquals(Set.of(), FactoryKitGoal.refitHeld(g, me, null), "no Claim of a C-type: nothing to hold");
        claim(g, me, "C");
        assertEquals(Set.of(MINI_MAG), FactoryKitGoal.refitHeld(g, me, null), "the Mini-Mag the C-type Claim's Factory makes into the Rocket");
        BotParams params = BotParams.defaults();
        FactoryNetworkGoal goal = new FactoryNetworkGoal(params);
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        planner.begin(List.of(new HomeBernalGoal(params), goal, new GoodRocketGoal(params)));
        assertTrue(planner.context().reservedCards(g, me).contains(MINI_MAG), "the network holds it: never sold");
    }

    /** After the industrialization: the Factory on the Claim, the kit's cards (the D-D reactor too) in it, the crewless Rocket there on De Laval alone. */
    @Test
    void onTheFactoryTheDeadRocketsRefitIsHeldAndMadeIntoIt() {
        GameState g = game();
        int me = g.current;
        Player p = g.players.get(me);
        String site = claim(g, me, "C");
        StateOps.site(g, site).factory = true;
        p.hand.removeAll(List.of(KUCK, BASALT));
        p.stacks.rocket.cards.removeIf(c -> DD_FUSION.equals(c.id));
        // The kit flew without the Crew (expansion's Himalia report): the Crew waits at the Bank. With the Crew aboard, its engine brings the
        // whole ship home before the refit and only itself after it (the Mini-Mag's Mass): EtProduceLeaf refuses that (change 167, 271).
        String bank = StateOps.bankNode(p);
        com.hf4all.game.model.Stack home = null;
        for (String k : StateOps.STACKS) {
            com.hf4all.game.model.Stack s = p.stacks.get(k);
            if (!"rocket".equals(k) && s != null && bank.equals(StateOps.stackNode(p, k))) { home = s; break; }
        }
        org.junit.jupiter.api.Assertions.assertNotNull(home);
        List<CardInst> crew = p.stacks.rocket.cards.stream().filter(c -> c.crew != null).toList();
        p.stacks.rocket.cards.removeAll(crew);
        home.cards.addAll(crew);
        p.stacks.rocket.node = site;
        StateOps.syncRocketDry(p);
        assertEquals(Set.of(MINI_MAG), FactoryKitGoal.refitHeld(g, me, null), "the Rocket dead on our Factory: the Mini-Mag that works De Laval again is held");
        BotParams params = BotParams.defaults();
        GoodRocketGoal rocket = new GoodRocketGoal(params);
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        planner.begin(List.of(new HomeBernalGoal(params), new FactoryNetworkGoal(params), rocket));
        List<Boost> asks = rocket.boosts(g, me, planner.context());
        assertTrue(asks.stream().anyMatch(b -> EtProduceLeaf.NAME.equals(b.to()) && MINI_MAG.equals(b.params().get("card")) && "rocket".equals(b.params().get("into"))),
                "the rocket goal makes it into the Rocket: " + asks.stream().map(Boost::note).toList());
    }

    /**
     * Seed 28137 g62 P0 Y30 (DeadRocketSlotTest's fixture): the Y27 industrialization on Eichsfeldia (C) took the Pulsed Inductive's In-core
     * Thermionic and Pebble Bed; the Hand's AMTEC Thermoelectric makes a JTEC H2 Thermoelectric (C, pulsed) that flies it from there - the refit
     * is held. The Dual-Stage 4-Grid remade on the Rankine Solar Dynamic (what the rocket goal asked in the game, SS-02) does not fly there.
     */
    @Test
    void theG62DeadRocketsRefitIsTheHandsAmtec() {
        int me = 0;
        GameState g = Sim.asCurrent(Json.read(TestSupport.fixture("g62-s28137-y30.json").toString(), GameState.class), me);
        Player p = g.players.get(me);
        assertTrue(p.hand.contains(AMTEC));
        assertEquals(Set.of(AMTEC), FactoryKitGoal.refitHeld(g, me, null));
        List<CardInst> remade = new java.util.ArrayList<>();
        for (CardInst c : p.stacks.rocket.cards) if (c.crew == null) remade.add("CT055".equals(c.id) ? CardInst.patent(c.id, "b", c.uid) : c);
        assertTrue(com.hf4all.game.bot.goals.RocketKit.enginesOfExactly(g, me, remade, p.stacks.rocket.node).stream().noneMatch(e -> e.net() >= 1),
                "the Dual-Stage 4-Grid remade with the solar Rankine has no thrust on Eichsfeldia (SS-02)");
    }

    /**
     * Change 267 (SS-02): on the g62 Y30 fixture the rocket goal asked to remake the Dual-Stage 4-Grid alone on the solar Rankine - net 0 on
     * Eichsfeldia (the game's Y34 ask). Now the set it asks flies from there with all the Rocket carries.
     */
    @Test
    void theG62RocketGoalMakesASetThatFliesFromEichsfeldia() {
        BotParams params = BotParams.defaults();
        int me = 0;
        GameState g = Sim.asCurrent(Json.read(TestSupport.fixture("g62-s28137-y30.json").toString(), GameState.class), me);
        GoodRocketGoal rocket = new GoodRocketGoal(params);
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        planner.begin(List.of(new HomeBernalGoal(params), new FactoryNetworkGoal(params), rocket, new StuckShipGoal("rocket", params)));
        List<Boost> et = rocket.boosts(g, me, planner.context()).stream().filter(b -> EtProduceLeaf.NAME.equals(b.to())).toList();
        List<String> notes = et.stream().map(Boost::note).toList();
        assertTrue(!et.isEmpty(), "a refit is asked");
        Player p = g.players.get(me);
        List<CardInst> ship = new java.util.ArrayList<>();
        for (CardInst c : p.stacks.rocket.cards) {
            if (c.crew != null) continue;
            boolean remade = et.stream().anyMatch(b -> String.valueOf(c.uid).equals(b.params().get("uid")));
            ship.add(remade ? CardInst.patent(c.id, "b", c.uid) : c);
        }
        int uid = 990950;
        for (Boost b : et) if (b.params().get("card") != null) ship.add(CardInst.patent(b.params().get("card"), "b", uid++));
        assertTrue(com.hf4all.game.bot.goals.RocketKit.enginesOfExactly(g, me, ship, p.stacks.rocket.node).stream().anyMatch(e -> e.net() >= 1),
                "the set asked flies from Eichsfeldia: " + notes);
        List<CardInst> dualAlone = new java.util.ArrayList<>();
        for (CardInst c : p.stacks.rocket.cards) if (c.crew == null) dualAlone.add("CT055".equals(c.id) ? CardInst.patent(c.id, "b", c.uid) : c);
        assertTrue(com.hf4all.game.bot.goals.RocketKit.enginesOfExactly(g, me, dualAlone, p.stacks.rocket.node).stream().noneMatch(e -> e.net() >= 1),
                "the game's ask, the Dual-Stage alone, does not");
    }
}
