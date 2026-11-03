package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Rpc;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.goals.leaf.AcquireCardLeaf;
import com.hf4all.game.bot.goals.leaf.ColonyLeaf;
import com.hf4all.game.bot.goals.leaf.CubesLeaf;
import com.hf4all.game.bot.goals.leaf.RocketFigureLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.Politics;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Layer 1, the strategic goals (BOT-KONCEPCJA-3, sections 3-5): the factory network's site map and its boosts, and the importance,
 * distance and boosts of the Home Bernal, the Colonies, the endgame and politics.
 */
class StrategicTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private static final BotParams PARAMS = BotParams.defaults();
    static { PARAMS.factoryNetwork.maxFuelTanks = 24; } // this fixture's Rocket reaches no Site on fewer
    private static final Currency CUR = new Currency(PARAMS);
    /** An Industrialist Colonist (2C1). */
    private static final String MALCOLM = "M2C183";

    /** The goals begun in one planner (their context: routes, memo, the goal list). */
    private static void begin(BotParams params, Goal... goals) {
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        planner.begin(List.of(goals));
    }

    private static String body(String site) {
        String n = GameData.get().map.node(site).name;
        return n == null ? "" : n.split(":")[0].trim().toLowerCase(Locale.ROOT);
    }

    private static List<Boost> to(List<Boost> boosts, String target) { return boosts.stream().filter(b -> b.to().equals(target)).toList(); }

    /* ---------------------------------------------------------------- the site map */

    @Test
    void theSiteMapRanksMarsCeresVestaFirstAtTheStart() {
        FactoryNetworkGoal goal = FactoryNetworkGoalTest.goal();
        GameState g = FactoryNetworkGoalTest.home();
        Map<String, Double> map = goal.siteMap(g, g.current);
        assertFalse(map.isEmpty());
        List<String> top = new ArrayList<>(map.keySet()).subList(0, 3);
        for (String s : top) assertTrue(Set.of("mars", "ceres", "vesta").contains(body(s)), "the front of the map: " + top.stream().map(StrategicTest::body).toList());
    }

    @Test
    void aRobonautWithIsru3RaisesTheSitesWithHydration3() {
        FactoryNetworkGoal goal = FactoryNetworkGoalTest.goal();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        Map<String, Double> before = Map.copyOf(goal.siteMap(g, me, null));
        String robo = null;
        for (String id : g.decks.get("robonaut")) {
            var st = Cards.stats(CardInst.patent(id, "w", 1));
            if (st.isru != null && st.isru.r == 3) { robo = id; break; }
        }
        assertNotNull(robo, "a robonaut with ISRU 3");
        g.decks.get("robonaut").remove(robo);
        p.hand.add(robo);
        Map<String, Double> after = goal.siteMap(g, me, null);
        int wet = 0, dry = 0;
        for (Map.Entry<String, Double> e : after.entrySet()) {
            double was = before.get(e.getKey());
            if (Operations.siteWater(g, p, e.getKey()) >= 3) { wet++; assertTrue(e.getValue() > was, e.getKey() + " raised"); }
            else { dry++; assertTrue(e.getValue() < was, e.getKey() + " lowered"); }
        }
        assertTrue(wet > 0 && dry > 0, wet + " wet, " + dry + " dry");
    }

    @Test
    void aRivalClaimOrStackLowersASite() {
        FactoryNetworkGoal goal = FactoryNetworkGoalTest.goal();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current, rival = (me + 1) % g.players.size();
        List<String> sites = new ArrayList<>(goal.siteMap(g, me, null).keySet());
        String claimed = sites.get(0), visited = sites.get(1);
        double was = goal.siteMap(g, me, null).get(visited);
        StateOps.site(g, claimed).claim = rival;
        Stack s = Stack.at(visited);
        g.players.get(rival).stacks.rocket = s;
        Map<String, Double> after = goal.siteMap(g, me, null);
        assertFalse(after.containsKey(claimed), "a rival's Claim takes the Site off the map");
        assertEquals(was / (1 + PARAMS.siteMap.wCompetition), after.get(visited), 1e-9, "a rival's stack there lowers it");
    }

    @Test
    void theNetworkFliesTheIndustrialistAlongWhenOneIsInPlay() {
        FactoryNetworkGoal goal = FactoryNetworkGoalTest.goal();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        Player p = g.players.get(me);
        FactoryNetworkGoalTest.kitInHand(goal, g, me);
        List<Map<String, Integer>> items = new ArrayList<>();
        for (int i = 0; i < p.hand.size(); i++) items.add(Map.of("handIdx", i));
        p.aquas = 40;
        Rpc.call(g, "ops.boost", Cmd.of("ops.boost", items, null, true).args());
        p.aquas = 30;
        g.turn = com.hf4all.game.model.Turn.fresh();
        assertEquals(3, goal.assess(g, me).stage(), goal.assess(g, me).detail());
        String cargo = "colonist:industrialist";
        assertTrue(to(goal.boosts(g, me, null), TransportGoal.NAME).stream().noneMatch(b -> cargo.equals(b.params().get("cargo"))), "no Industrialist, no transport");
        Stack home = p.stacks.get(StateOps.crewLocation(g, p).key());
        CardInst ind = CardInst.patent(MALCOLM, "w", Operations.newUid(g));
        home.cards.add(ind);
        List<Boost> ts = to(goal.boosts(g, me, null), TransportGoal.NAME);
        assertTrue(ts.stream().anyMatch(b -> "kit".equals(b.params().get("cargo"))), "the kit's transport: " + ts);
        Boost along = ts.stream().filter(b -> cargo.equals(b.params().get("cargo"))).findFirst().orElseThrow(() -> new AssertionError("the Industrialist's transport: " + ts));
        assertEquals(Boost.Strength.HIGH, along.strength());
        assertEquals(goal.assess(g, me).site().node(), along.params().get("to"));
    }

    @Test
    void theNetworkAsksOneGoodRocketAndOneRobonautForItsFront() {
        FactoryNetworkGoal goal = FactoryNetworkGoalTest.goal();
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        assertTrue(goal.active(g, me));
        List<Boost> bs = goal.boosts(g, me, null);
        assertEquals(1, to(bs, FactoryKitGoal.NAME).size(), "the kit: " + bs);
        assertEquals(1, to(bs, RobonautGoal.NAME).size(), "one robonaut for the front Sites: " + bs);
        List<Boost> ships = to(bs, GoodRocketGoal.NAME).stream().filter(b -> b.params().containsKey("net")).toList();
        assertEquals(1, ships.size(), "one ship for the front Sites: " + bs);
        assertTrue(to(bs, GoodRocketGoal.NAME).stream().anyMatch(b -> b.params().isEmpty()), "the standing good rocket: " + bs);
        int net = 0;
        for (String s : new ArrayList<>(goal.siteMap(g, me).keySet()).subList(0, PARAMS.factoryNetwork.targets)) net = Math.max(net, GameData.get().map.node(s).size + 1);
        assertEquals(String.valueOf(net), ships.get(0).params().get("net"));
        for (Boost b : ships) assertEquals(Boost.Strength.HIGH, b.strength());
    }

    /* ---------------------------------------------------------------- the other strategic goals */

    @Test
    void theHomeBernalBoostsItsKitAtTheStart() {
        HomeBernalGoal hb = new HomeBernalGoal(PARAMS);
        begin(PARAMS, hb);
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        assertTrue(hb.active(g, me));
        assertEquals(PARAMS.homeBernal.priority, hb.importance(g, me), 1e-9);
        double none = hb.distance(g, me);
        assertTrue(none > 0);
        Player p = g.players.get(me);
        p.hand.removeIf(id -> "bernal".equals(GameData.get().cards.deckOf(id)));
        List<Boost> bs = hb.boosts(g, me, null);
        assertTrue(to(bs, AcquireCardLeaf.NAME).stream().anyMatch(b -> "bernal".equals(b.params().get("deck"))), "first the Bernal card: " + bs);
        String bernal = g.decks.get("bernal").get(0);
        g.decks.get("bernal").remove(bernal);
        p.hand.add(bernal);
        bs = hb.boosts(g, me, null);
        assertEquals(bernal, to(bs, BernalKitGoal.NAME).get(0).params().get("card"), "then its bundle: " + bs);
        for (Boost b : to(bs, BernalKitGoal.NAME)) assertEquals(Boost.Strength.HIGH, b.strength());
        g.year = PARAMS.homeBernal.abandonAfterYear;
        assertEquals(PARAMS.homeBernal.priority * PARAMS.homeBernal.importanceAtAbandon, hb.importance(g, me), 1e-9, "it fades with time");
    }

    @Test
    void theHomeBernalKitIsOneStageAndAnotherCardMovesNothing() {
        HomeBernalGoal hb = new HomeBernalGoal(PARAMS);
        begin(PARAMS, hb);
        GameState g = HomeBernalGoalTest.game();
        int me = g.current;
        Player p = g.players.get(me);
        BernalKit.Bundle b = ClaimsGloryGoalTest.bundleInHand(g, me);
        p.aquas = 0; // the money stage stays open
        List<String> kit = new ArrayList<>(p.hand);
        assertNotNull(hb.kit().bundle(g, me), "a bundle that flies home: " + b.names());
        double owned = hb.distance(g, me);
        assertEquals(List.of("money", "atOrbit", "anchored"), hb.stagesLeft(g, me));
        // Without its supports the Bernal card alone is no kit: exactly the kit stage more.
        p.hand.removeIf(id -> !"bernal".equals(GameData.get().cards.deckOf(id)));
        double none = hb.distance(g, me);
        assertEquals(CUR.vp(PARAMS.homeBernal.stage("kit")), none - owned, 1e-9);
        // One more card (a spare thruster) delivers no stage.
        p.hand.clear();
        p.hand.addAll(kit);
        String spare = g.decks.get("thruster").remove(0);
        p.hand.add(spare);
        assertEquals(owned, hb.distance(g, me), 1e-9, "a card more is the capability goals' to price");
        // The money in hand closes its stage.
        p.aquas = 99;
        assertEquals(owned - CUR.vp(PARAMS.homeBernal.stage("money")), hb.distance(g, me), 1e-9);
    }

    @Test
    void theStrategicDistancesAreTheirStageTables() {
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        FactoryNetworkGoal fn = FactoryNetworkGoalTest.goal();
        assertEquals(FactoryNetworkGoal.STAGES, fn.stagesLeft(g, me), "no kit yet");
        double all = 0;
        for (double v : PARAMS.factoryNetwork.stageValue.values()) all += v;
        assertEquals(CUR.vp(all), fn.distance(g, me), 1e-9);
        ClaimsGloryGoal cg = new ClaimsGloryGoal(PARAMS);
        begin(PARAMS, cg);
        ClaimsGloryGoal.Target t = cg.chase(g, me);
        assertNotNull(t, "a target for the Crew");
        assertEquals(List.of("reach", "score"), cg.stagesLeft(g, me));
        assertEquals(CUR.vp(PARAMS.claimsGlory.stage("reach") + PARAMS.claimsGlory.stage("score")), cg.distance(g, me), 1e-9, "the VP is in the importance alone: " + t.describe());
        assertEquals(PARAMS.claimsGlory.priority * t.vp(), cg.importance(g, me), 1e-9, t.describe());
        List<ClaimsGloryGoal.Target> targets = cg.targets(g, me);
        for (int i = 1; i < targets.size(); i++)
            assertTrue(targets.get(i - 1).distance() - CUR.vp(targets.get(i - 1).vp()) <= targets.get(i).distance() - CUR.vp(targets.get(i).vp()), "the best after its price first: " + targets);
    }

    @Test
    void theColoniesComeWithABareFactoryInTheLastYears() {
        ColoniesGoal goal = new ColoniesGoal(PARAMS);
        begin(PARAMS, goal);
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        String site = null;
        for (GameMap.Node n : GameData.get().map.sites()) if (n.size > 2) { site = n.id; break; }
        Site s = StateOps.site(g, site);
        s.claim = me;
        s.factory = true;
        int end = g.config.cycles * 12;
        g.year = end - PARAMS.colonies.years - 1;
        assertFalse(goal.active(g, me), "not before the window");
        g.year = end - PARAMS.colonies.years;
        assertTrue(goal.active(g, me));
        double early = goal.importance(g, me);
        g.year = end;
        assertEquals(PARAMS.colonies.priority, goal.importance(g, me), 1e-9);
        assertTrue(early < goal.importance(g, me));
        assertTrue(goal.distance(g, me) >= CUR.vp(ColoniesGoal.colonyVp(site)), "the Colony's VP");
        List<Boost> bs = goal.boosts(g, me, null);
        assertEquals(site, to(bs, ColonyLeaf.NAME).get(0).params().get("site"), "the Colony: " + bs);
        s.colony = true;
        assertFalse(goal.active(g, me), "nothing left once founded");
    }

    @Test
    void theEndgameBoostsTheConversionsAndTheRocketFigure() {
        EndgameGoal goal = new EndgameGoal(PARAMS);
        begin(PARAMS, goal);
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        int end = g.config.cycles * 12;
        g.year = end - PARAMS.endgame.years - 1;
        assertFalse(goal.active(g, me));
        g.year = end - PARAMS.endgame.years;
        assertTrue(goal.active(g, me));
        assertEquals(PARAMS.endgame.priority / PARAMS.endgame.years, goal.importance(g, me), 1e-9);
        List<Boost> bs = goal.boosts(g, me, null);
        for (String t : List.of(ClaimsGloryGoal.ID, ColoniesGoal.ID, DirtsideBernalGoal.ID)) assertEquals(1, to(bs, t).size(), t + ": " + bs);
        assertTrue(to(bs, RocketFigureLeaf.NAME).isEmpty(), "no Rocket figure before the last year");
        g.year = end;
        g.players.get(me).stacks.rocket = null;
        assertEquals(PARAMS.endgame.priority, goal.importance(g, me), 1e-9);
        assertTrue(goal.distance(g, me) >= CUR.vp(1), "the Rocket figure's VP");
        assertEquals(1, to(goal.boosts(g, me, null), RocketFigureLeaf.NAME).size());
    }

    @Test
    void politicsAsksForADelegateWhileOurIdeologyTrails() {
        BotParams params = BotParams.defaults();
        PoliticsGoal goal = new PoliticsGoal(params);
        begin(params, goal);
        GameState g = FactoryNetworkGoalTest.home();
        int me = g.current;
        assertFalse(goal.active(g, me), "off by default (priority 0)");
        params.politics.priority = 2;
        params.politics.minFreeCubesForDelegate = 0;
        assertTrue(goal.active(g, me));
        assertEquals(2, goal.importance(g, me), 1e-9);
        String ours = Politics.factionIdeology(g.players.get(me));
        String other = Politics.ids().stream().filter(i -> !i.equals(ours)).findFirst().orElseThrow();
        for (int[] d : g.assembly.delegates.values()) java.util.Arrays.fill(d, 0);
        assertEquals(0, goal.distance(g, me), 1e-9);
        assertTrue(goal.boosts(g, me, null).isEmpty());
        g.assembly.delegates.get(other)[(me + 1) % g.players.size()] = 2;
        assertEquals(CUR.turns(2), goal.distance(g, me), 1e-9);
        List<Boost> bs = to(goal.boosts(g, me, null), CubesLeaf.NAME);
        assertEquals(1, bs.size());
        assertEquals(String.valueOf(Politics.delegates(g, me) + 1), bs.get(0).params().get("n"));
    }

    /** The planner reads the distance of every goal, active or not: a game without Module 0 has no assembly. */
    @Test
    void politicsHasNoDistanceWithoutModule0() {
        BotParams params = BotParams.defaults();
        PoliticsGoal goal = new PoliticsGoal(params);
        begin(params, goal);
        GameState g = StateOps.newGame(7, 7, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)), null);
        int me = g.current;
        assertFalse(goal.active(g, me));
        assertEquals(0, goal.distance(g, me), 1e-9);
        assertTrue(goal.status(g, me).contains("0"), goal.status(g, me));
    }
}
