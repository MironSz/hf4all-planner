package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.Sim;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Opening-tempo (2026-11-17): the opening's switches of {@code BotParams.Opening}, each off by default. OT-02 the first kit before a better
 * rocket, OT-03 a sale before a boost for room, OT-04 the next Factory's ETA reads the sales and the cycle of a useless top, OT-05 the first
 * Factory's Site by the way there, OT-06 the Home Bernal's belt flight waits out the red season, OT-09 a part of the kit
 * goes up when the income is blocked. (OT-01, no contract before the Home Bernal: {@code bot.OpeningContractTest}.)
 */
class OpeningTempoTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    private record Bot(GoalPlanner planner, List<Goal> goals, FactoryNetworkGoal net) {}

    /** The loop games' parameters (the plan framework on), as {@code loop-games/merged/merged.json} sets them. */
    private static BotParams base() {
        BotParams p = BotParams.defaults();
        p.projects.enabled = true;
        p.projects.gw.enabled = true;
        p.projects.commit.enabled = true;
        return p;
    }

    private static Bot bot(BotParams params) {
        GoalPlanner planner = new GoalPlanner(params, new InProcessRoutePlanner(params), null, null);
        Goals.registerFactories(planner, params);
        List<Goal> goals = Goals.standard(params);
        planner.begin(goals);
        FactoryNetworkGoal net = null;
        for (Goal x : goals) if (x instanceof FactoryNetworkGoal fn) net = fn;
        return new Bot(planner, goals, net);
    }

    private static GameState fixture(String name, int me) {
        return Sim.asCurrent(Json.read(TestSupport.fixture(name).toString(), GameState.class), me);
    }

    private static double rocketImportance(Bot b, GameState g, int me) {
        double sum = 0;
        for (Goal x : b.goals) if (x instanceof CruiseEngineGoal || x instanceof LanderEngineGoal || x instanceof StrongEngineGoal) sum += x.importance(g, me);
        return sum;
    }

    private static List<String> rocketAsks(Bot b, GameState g, int me) {
        List<String> out = new ArrayList<>();
        for (Boost x : b.net.boosts(g, me, b.planner.context())) if (GoodRocketGoal.NAME.equals(x.to())) out.add(x.params().toString());
        return out;
    }

    private static List<GoalPlanner.Scored> candidates(Bot b, GameState g, int me) {
        GoalPlanner.Plan plan = b.planner.plan(g, me, b.goals, null, 1);
        return plan.turns().get(0).decisions().get(0).candidates();
    }

    /* ---------------------------------------------------------------- OT-02 */

    /** loop g82-s47937 Y25, P0: the Home Bernal anchored, no Factory, the kit short of cards (stage 1). */
    @Test
    void theFirstKitComesBeforeABetterRocket() {
        int me = 0;
        String name = "g82-s47937-y25.json";
        Bot plain = bot(base());
        GameState g = fixture(name, me);
        assertEquals(0, FactoryNetworkGoal.factories(g, me));
        assertTrue(plain.net.assess(g, me).stage() <= 2, plain.net.assess(g, me).detail());
        assertFalse(FactoryNetworkGoal.firstKitWaits(g, me, plain.planner.context()), "off by default");
        double full = rocketImportance(plain, g, me);
        assertTrue(full > 0, "the rocket goals are on");
        assertFalse(rocketAsks(plain, g, me).isEmpty(), "the network asks for a better rocket (as before)");

        BotParams p = base();
        p.opening.firstKitShare = 0.25;
        Bot on = bot(p);
        GameState g1 = fixture(name, me);
        assertTrue(FactoryNetworkGoal.firstKitWaits(g1, me, on.planner.context()), "the first kit waits at home");
        assertEquals(0.25 * full, rocketImportance(on, g1, me), 1e-9, "the rocket goals count the share");
        assertTrue(rocketAsks(on, g1, me).isEmpty(), "no better rocket asked while a ship flies the kit: " + rocketAsks(on, g1, me));
    }

    /** loop g94-s54290 Y48, P1: Factories of ours - nothing changes. */
    @Test
    void withAFactoryTheRocketGoalsCountAsBefore() {
        int me = 1;
        String name = "g94-s54290-y48.json";
        GameState g = fixture(name, me);
        assertTrue(FactoryNetworkGoal.factories(g, me) > 0);
        Bot plain = bot(base());
        BotParams p = base();
        p.opening.firstKitShare = 0.25;
        p.opening.sellForRoom = true;
        p.opening.firstSiteTypeShare = 0.25;
        Bot on = bot(p);
        GameState g1 = fixture(name, me);
        assertFalse(FactoryNetworkGoal.firstKitWaits(g1, me, on.planner.context()));
        assertEquals(rocketImportance(plain, g, me), rocketImportance(on, g1, me), 1e-9);
        assertEquals(rocketAsks(plain, g, me), rocketAsks(on, g1, me));
        assertEquals(1.0, on.net.firstSiteShare(g1, me), 1e-12, "the Site rank's type bonus is whole again");
    }

    /* ---------------------------------------------------------------- OT-03 */

    /** loop g82-s47937 Y25, P0: 5 patents in the Hand, researches barred - a boost for room is offered as before, with the switch only the sales. */
    @Test
    void aSpareCardsSaleMakesTheRoomWhileTheFirstKitWaits() {
        int me = 0;
        String name = "g82-s47937-y25.json";
        List<String> plain = new ArrayList<>();
        for (GoalPlanner.Scored s : candidates(bot(base()), fixture(name, me), me)) plain.add(s.action().label());
        System.out.println("OT-03 plain: " + plain);
        BotParams p = base();
        p.opening.sellForRoom = true;
        List<String> on = new ArrayList<>();
        for (GoalPlanner.Scored s : candidates(bot(p), fixture(name, me), me)) on.add(s.action().label());
        System.out.println("OT-03 on: " + on);
        assertTrue(plain.stream().anyMatch(l -> l.contains("room in the Hand")), "a boost for room is a candidate (as before): " + plain);
        assertTrue(on.stream().noneMatch(l -> l.contains("room in the Hand")), "no boost for room with a spare card to sell: " + on);
        assertTrue(on.stream().anyMatch(l -> l.startsWith("sell hand")), "the sale is: " + on);
    }

    /**
     * f1-s82717 Y24, P0 (opening-tempo's first full round): the Home Bernal anchored in Y18, "missing [robonaut, refinery]", four supports in
     * the Hand (the academia limit bars the research), each counted on by a kit that has no robonaut yet, 15 Aquas. The game fundraised
     * Y22-Y29 and researched the robonaut in Y30: the only way to the room was the boost of all four to the Home Bernal at double cost.
     * With the switch the sale of the least valued card is a second way to the room.
     */
    @Test
    void theLeastValuedCardIsSoldForRoomBesideTheBoost() {
        int me = 0;
        String name = "ot-s82717-y24.json";
        List<GoalPlanner.Scored> was = candidates(bot(base()), fixture(name, me), me);
        assertTrue(labelled(was, "room in the Hand") != null, "the boost for room is a candidate (as before)");
        assertTrue(labelled(was, "sell hand") == null, "and no sale is: " + was.stream().map(x -> x.action().label()).toList());
        assertTrue(was.get(0).action().label().contains("room in the Hand"), "the Turn goes to the boost for room: " + was.get(0).action().label());

        BotParams p = base();
        p.opening.sellForRoom = true;
        List<GoalPlanner.Scored> now = candidates(bot(p), fixture(name, me), me);
        GoalPlanner.Scored sale = labelled(now, "least valued: research barred");
        assertTrue(sale != null, "OT-03: the least valued card's sale is offered: " + now.stream().map(x -> x.action().label()).toList());
        // alone the sale loses to a Fundraise: the rocket goals count the sold support as a ship card lost (f1 / g2-s12230 P1: 18 years of
        // Fundraise with opening.firstKitShare 0.25); with the first kit wholly before a better rocket (firstKitShare 0) it is the Turn's best
        assertTrue(sale.score() < labelled(now, "fundraise").score(), "alone it loses to a Fundraise: " + sale.contributions());
        p.opening.firstKitShare = 0;
        List<GoalPlanner.Scored> first = candidates(bot(p), fixture(name, me), me);
        assertEquals(sale.action().label(), first.get(0).action().label(), "with firstKitShare 0 the sale is the Turn's best: " + first.stream().map(x -> x.action().label()).toList());
        assertTrue(first.get(0).score() > labelled(first, "fundraise").score());
    }

    /**
     * m1-s95390 Y28, P0: the kit lacks a reactor and the reactor deck's top is useless to it. That card in the Hand (the cycle made) is a card
     * of a deck the kit misses: it counted as wanted (15), so it was boosted for room instead of sold; with the switch it is spare.
     */
    @Test
    void aCycledCardOfAMissingDeckIsSpare() {
        int me = 0;
        String name = "ot-s95390-y28.json";
        Bot plain = bot(base());
        GameState g = fixture(name, me);
        String top = g.decks.get("reactor").get(0);
        GameState held = with(name, me, top);
        assertTrue(plain.net.assess(held, me).kit().missing().contains("reactor"), "the top does not fill the gap: " + plain.net.assess(held, me).detail());
        assertTrue(plain.net.cardValue(held, me, top) > 0, "as before it counts as a wanted card");

        BotParams p = base();
        p.opening.sellForRoom = true;
        Bot on = bot(p);
        GameState held1 = with(name, me, top);
        assertEquals(0.0, on.net.cardValue(held1, me, top), 1e-12, "OT-03: in the Hand it is spare");
        assertTrue(on.net.cardValue(fixture(name, me), me, top) > 0, "on the deck it is still a card of a wanted deck (the research's bid)");
        for (String id : fixture(name, me).players.get(me).hand)
            assertEquals(plain.net.cardValue(fixture(name, me), me, id), on.net.cardValue(fixture(name, me), me, id), 1e-12, "the kit's own cards keep their value: " + id);
    }

    /* ---------------------------------------------------------------- OT-04 */

    private static GoalPlanner.Scored labelled(List<GoalPlanner.Scored> cands, String part) {
        for (GoalPlanner.Scored s : cands) if (s.action().label().contains(part)) return s;
        return null;
    }

    private static double eta(GoalPlanner.Scored s) { return s.contributions().getOrDefault(GoalPlanner.PROJECT_NEXT_FACTORY, 0.0); }

    /**
     * m1-s95390 Y28, P0 (the game replayed from its Y24 dump): the Home Bernal anchored in Y22, the kit lacks a reactor and the reactor deck's top
     * is useless to it, 11 Aquas, 3 patents. The game fundraised Y27-Y29 and researched the reactor in Y36: the cycle of the deck read as a loss
     * of two Turns of the next Factory (the research left as it was, its two cards in the Hand as room) against the Fundraise's one.
     */
    @Test
    void theCycleOfAUselessTopIsNoLossOfTheNextFactory() {
        int me = 0;
        String name = "ot-s95390-y28.json";
        Bot plain = bot(base());
        GameState g = fixture(name, me);
        FactoryNetworkGoal.Assessment a = plain.net.assess(g, me);
        assertEquals(1, a.stage(), a.detail());
        assertTrue(a.kit().cycle(), "a useless top to cycle: " + a.detail());
        List<GoalPlanner.Scored> was = candidates(plain, g, me);
        // as before the cycle is no candidate at all: 3 patents + its 2 cards, less the Turns before the yellow Event Roll, pass hand.maxCardsYellowEven
        assertTrue(labelled(was, "cycle the reactor deck") == null, "no cycle before Budget Cuts (as before): " + was.stream().map(x -> x.action().label()).toList());
        assertTrue(labelled(was, "fundraise") != null);

        BotParams p = base();
        p.opening.etaMoney = true;
        Bot on = bot(p);
        GameState g1 = fixture(name, me);
        List<GoalPlanner.Scored> now = candidates(on, g1, me);
        GoalPlanner.Scored cycle1 = labelled(now, "cycle the reactor deck"), fund1 = labelled(now, "fundraise");
        assertTrue(cycle1 != null && fund1 != null, "OT-04: the cycle is a candidate with a Home Bernal: " + now.stream().map(x -> x.action().label()).toList());
        assertTrue(eta(cycle1) > eta(fund1) + 1e-9, "the cycle is a step of the next Factory, the Fundraise a Turn lost: " + eta(cycle1) + " vs " + eta(fund1));
        assertTrue(eta(cycle1) >= -1e-9, "the cycle is no loss: " + eta(cycle1));
        assertTrue(cycle1.score() > fund1.score(), "and it outscores the Fundraise: " + cycle1.score() + " vs " + fund1.score());
    }

    /** The money Operations of the next Factory's ETA: the room's sales pay first, then the spare cards, then {@code projects.aquasPerOp} an Operation. */
    @Test
    void theRoomsSalesAreTheKitsMoney() {
        int me = 0;
        BotParams p = base();
        p.opening.etaMoney = true;
        Bot on = bot(p);
        GameState g = fixture("ot-s95390-y28.json", me);
        int spare = com.hf4all.game.bot.goals.leaf.AquasLeaf.spareCount(g, me, on.planner.context());
        assertEquals(0, NextFactory.moneyOps(g, me, p, on.planner.context(), 6, 2)[0], "two sales for room raise 6 Aquas");
        assertEquals(0, NextFactory.moneyOps(g, me, p, on.planner.context(), 0, 0)[0]);
        int ops = NextFactory.moneyOps(g, me, p, on.planner.context(), 9, 0)[0];
        int sells = Math.min(spare, 3);
        assertEquals(sells + (int) Math.ceil((9 - 3 * sells) / p.projects.aquasPerOp), ops, "the spare cards' sales first (" + spare + " spare), then aquasPerOp an Operation");
    }

    /* ---------------------------------------------------------------- OT-08 */

    /** The position with the Hand cards {@code ids} added (taken off their decks). */
    private static GameState with(String name, int me, String... ids) {
        GameState c = fixture(name, me);
        for (String id : ids) { c.players.get(me).hand.add(id); for (List<String> d : c.decks.values()) d.remove(id); }
        return c;
    }

    /**
     * The a1 probe of seed 60918 at Y22, P1 (opening-tempo's first variant, replayed from its Y18 dump): the kit lacks a refinery, Foamglass
     * Sintering (CF077) is the refinery deck's top and its research brings the generator Catalyzed Fission Scintillator (CG110) as a bonus
     * support. With the refinery alone the kit is complete; with the generator beside it the kit read "missing [radiator]" (the pair must
     * work with every support of ours), so the research of the kit's last card read as a loss and was not made for nine years.
     */
    @Test
    void anUnsupportedSupportBesideTheKitDoesNotUnmakeIt() {
        int me = 1;
        String name = "ot-s60918-y22.json";
        Bot plain = bot(base());
        GameState g = fixture(name, me);
        assertEquals(1, plain.net.assess(g, me).stage(), plain.net.assess(g, me).detail());
        assertEquals(List.of("refinery"), plain.net.assess(g, me).kit().missing());
        assertTrue(FactoryKitGoal.kit(with(name, me, "CF077"), me, plain.planner.context()).complete(), "the refinery alone completes the kit");
        FactoryKitGoal.Kit broken = FactoryKitGoal.kit(with(name, me, "CF077", "CG110"), me, plain.planner.context());
        assertFalse(broken.complete(), "as before its bonus generator unmakes it: " + broken.missing());
        GoalPlanner.Scored was = labelled(candidates(plain, g, me), "research Foamglass Sintering for the factory kit");
        assertTrue(was != null && eta(was) < -1e-9, "and the research of the kit's last card costs the next Factory Turns: " + (was == null ? null : was.contributions()));

        BotParams p = base();
        p.opening.kitSubset = true;
        Bot on = bot(p);
        FactoryKitGoal.Kit whole = FactoryKitGoal.kit(with(name, me, "CF077", "CG110"), me, on.planner.context());
        assertTrue(whole.complete(), "OT-08: the kit leaves the unsupported generator in the Hand: " + whole.missing());
        assertTrue(FactoryKitGoal.names(whole).contains("Foamglass Sintering") && !FactoryKitGoal.names(whole).contains("Catalyzed Fission Scintillator"), FactoryKitGoal.names(whole));
        List<GoalPlanner.Scored> now = candidates(on, fixture(name, me), me);
        GoalPlanner.Scored made = labelled(now, "research Foamglass Sintering for the factory kit");
        assertTrue(made != null && eta(made) >= -1e-9, "the research of the kit's last card is no loss of the next Factory: " + (made == null ? null : made.contributions()));
        assertTrue(made.score() > labelled(now, "fundraise").score(), "and it outscores a Fundraise");

        // with the first kit before a better rocket (OT-02) it is the Turn's best
        p = base();
        p.opening.kitSubset = true;
        p.opening.firstKitShare = 0.25;
        List<GoalPlanner.Scored> both = candidates(bot(p), fixture(name, me), me);
        assertEquals("research Foamglass Sintering for the factory kit", both.get(0).action().label(), both.stream().map(x -> x.action().label()).toList().toString());
    }

    /* ---------------------------------------------------------------- OT-05 */

    @Test
    void theFirstFactorysSiteRankCountsTheTypeLess() {
        int me = 0;
        String name = "g82-s47937-y25.json";
        Bot plain = bot(base());
        GameState g = fixture(name, me);
        assertEquals(1.0, plain.net.firstSiteShare(g, me), 1e-12, "off by default");
        double bonus = plain.net.rankBonus(g, me);
        assertTrue(bonus > 0);
        BotParams p = base();
        p.opening.firstSiteTypeShare = 0.25;
        Bot on = bot(p);
        GameState g1 = fixture(name, me);
        assertEquals(0.25, on.net.firstSiteShare(g1, me), 1e-12);
        assertEquals(0.25 * bonus, on.net.rankBonus(g1, me), 1e-9, "the wanted type's bonus in the Site rank");
    }

    /* ---------------------------------------------------------------- OT-06 */

    private static HomeBernalGoal home(Bot b) {
        for (Goal x : b.goals) if (x instanceof HomeBernalGoal h) return h;
        throw new IllegalStateException("no Home Bernal goal");
    }

    /**
     * f1-s82717 Y20, P1: the Bernal at LEO, its only Home Orbit behind a radiation belt, the red season (the Belt Roll +2): flown at a loss
     * chance of 0.50 it lost its reactor at the belt and was anchored in Y38; two years earlier and two years later the chance is 0.17.
     */
    @Test
    void theHomeBernalWaitsOutTheRedSeasonAtABelt() {
        int me = 1;
        String name = "ot-s82717-y20.json";
        GameState g = fixture(name, me);
        assertEquals("red", StateOps.season(g).toLowerCase(java.util.Locale.ROOT));
        HomeBernalGoal.Assessment was = home(bot(base())).assess(g, me);
        assertEquals(4, was.stage(), was.detail());
        assertTrue(was.detail().startsWith("fly ") && was.detail().contains("belt loss p=0.50"), "as before it flies in the red season: " + was.detail());

        BotParams p = base();
        p.opening.beltCalm = true;
        Bot on = bot(p);
        GameState g1 = fixture(name, me);
        HomeBernalGoal.Assessment a = home(on).assess(g1, me);
        assertEquals(4, a.stage(), a.detail());
        assertTrue(a.detail().startsWith("waiting") && a.detail().contains("red season") && a.detail().contains("p=0.50 now, 0.17 after"), "OT-06: it waits: " + a.detail());
        g1.players.get(me).aquas = 0;
        assertTrue(home(on).boosts(g1, me, on.planner.context()).stream().anyMatch(x -> com.hf4all.game.bot.goals.leaf.AquasLeaf.NAME.equals(x.to())),
                "and gathers the tanks' Aquas meanwhile");

        GameState calm = fixture(name, me);
        for (int c = 0; c < 12 && "red".equalsIgnoreCase(StateOps.season(calm)); c++) calm.cyclePos = c;
        assertFalse("red".equalsIgnoreCase(StateOps.season(calm)));
        HomeBernalGoal.Assessment b = home(bot(p)).assess(calm, me);
        assertTrue(b.detail().startsWith("fly "), "outside the red season it flies: " + b.detail());
    }

    /* ---------------------------------------------------------------- OT-09 */

    /**
     * j1-s53921 Y18, P1 (the joint round): the complete kit of four cards in the Hand (the academia limit: no research), 15 of its 20 Aquas, the
     * Honor Law in force and no glory (a Fundraise pays nothing, so none is proposed), no spare card. The game did nothing Y16-Y22 at an Aqua
     * a year and boosted the kit in Y23. With the switch the blocked income is in the ETA at what it pays: the boost of three of the kit's
     * cards (their Aquas are the kit's anyway) opens the research to sell.
     */
    @Test
    void aPartOfTheKitIsBoostedWhenTheIncomeIsBlocked() {
        int me = 1;
        String name = "ot-s53921-y18.json";
        BotParams p = base();
        p.opening.etaMoney = true;
        p.opening.sellForRoom = true;
        p.opening.firstKitShare = 0; // the first kit before a better rocket: no rocket research asks for the room
        GameState g = fixture(name, me);
        assertFalse(com.hf4all.game.engine.Operations.canBid(g, me), "the academia limit");
        assertEquals(0, com.hf4all.game.engine.Politics.fundraiseIncome(g, me), "a Fundraise pays nothing");
        List<GoalPlanner.Scored> was = candidates(bot(p), g, me);
        assertEquals("nothing", was.get(0).action().label(), "as before the Turn does nothing: " + was.stream().map(x -> x.action().label()).toList());
        GoalPlanner.Scored room = labelled(was, "room in the Hand");
        assertTrue(room != null && eta(room) <= eta(was.get(0)) + 1e-9, "the boost of a part of the kit read as no gain of the next Factory");

        p.opening.kitInParts = true;
        Bot on = bot(p);
        GameState g1 = fixture(name, me);
        assertEquals(1.0, NextFactory.blockedIncome(g1, me, p, 0), 1e-12, "the Home Bernal's profit alone");
        assertTrue(Double.isInfinite(NextFactory.blockedIncome(g1, me, p, 1)), "a sale that leaves three patents opens the research");
        List<GoalPlanner.Scored> now = candidates(on, g1, me);
        assertTrue(now.get(0).action().label().contains("room in the Hand"), "OT-09: the kit goes up in parts: " + now.stream().map(x -> x.action().label()).toList());
        assertTrue(eta(now.get(0)) > 0, "the room for a research to sell is a gain of the next Factory: " + now.get(0).contributions());
    }

    /* ---------------------------------------------------------------- OT-10, OT-11 */

    /** The package's switches the replays k1 were played with (the joint round's opening). */
    private static BotParams package2() {
        BotParams p = base();
        p.opening.etaMoney = true;
        p.opening.sellForRoom = true;
        p.opening.firstKitShare = 0;
        p.opening.kitSubset = true;
        return p;
    }

    /**
     * k1-s32352 Y29, P1 (the joint round's seed replayed with package 2): "missing [refinery, reactor]", 3 patents, 45 Aquas. A research of
     * either deck leaves 5 patents - two sales before the other research - and the purse needs no sale: the research read as a Turn lost
     * against a Fundraise (the room counted only after it), the seat fundraised and cycled Y15-Y44. With the switch the room before every
     * research is in the ETA from the start.
     */
    @Test
    void aResearchOfAKitCardIsAStepWhenTheNextOneNeedsRoom() {
        int me = 1;
        String name = "ot-s32352-y29.json";
        List<GoalPlanner.Scored> was = candidates(bot(package2()), fixture(name, me), me);
        GoalPlanner.Scored research = labelled(was, "the reactor deck"), fund = labelled(was, "fundraise");
        assertTrue(research != null && fund != null, was.stream().map(x -> x.action().label()).toList().toString());
        assertTrue(eta(research) < eta(fund) - 1e-9, "as before the research of a missing deck reads as a loss beside a Fundraise: " + research.contributions());
        assertEquals("fundraise", was.get(0).action().label(), "and the Turn fundraises");

        BotParams p = package2();
        p.opening.etaRoom = true;
        List<GoalPlanner.Scored> now = candidates(bot(p), fixture(name, me), me);
        research = labelled(now, "the reactor deck");
        fund = labelled(now, "fundraise");
        assertTrue(eta(research) > eta(fund) + 1e-9, "OT-10: the research is a step toward the next Factory: " + research.contributions());
        assertTrue(now.get(0).action().label().contains("the reactor deck"), "and the Turn's best: " + now.stream().map(x -> x.action().label()).toList());
    }

    /**
     * k1-s53020 Y36, P0: the kit aboard the Rocket at Lagrange #369 after a missed prospect, no fuel, "no Site on this fuel: land on Eichsfeldia
     * to refuel (out 1 Turns)". The flight there read as a loss of the next Factory (after the landing the way on is the estimate, before it
     * only the stop's own Turn): the Rocket stood there Y32-Y44.
     */
    @Test
    void theFlightToARefuellingStopIsAStep() {
        int me = 0;
        String name = "ot-s53020-y36.json";
        Bot plain = bot(package2());
        GameState g = fixture(name, me);
        assertTrue(plain.net.assess(g, me).detail().startsWith(FactoryNetworkGoal.STOP), plain.net.assess(g, me).detail());
        List<GoalPlanner.Scored> was = moves(plain, g, me);
        GoalPlanner.Scored fly = labelled(was, "fly the factory kit"), stay = labelled(was, "nothing");
        assertTrue(fly != null && stay != null, was.stream().map(x -> x.action().label()).toList().toString());
        assertTrue(eta(fly) < eta(stay) - 1e-9, "as before the flight to the stop reads as a loss: " + fly.contributions());
        assertEquals("nothing", was.get(0).action().label(), "and the Rocket stays");

        BotParams p = package2();
        p.opening.etaStop = true;
        List<GoalPlanner.Scored> now = moves(bot(p), fixture(name, me), me);
        assertTrue(now.get(0).action().label().startsWith("fly the factory kit"), "OT-11: the Rocket flies to its stop: " + now.stream().map(x -> x.action().label()).toList());
        assertTrue(eta(now.get(0)) > eta(labelled(now, "nothing")) + 1e-9, now.get(0).contributions().toString());
    }

    /** The candidates of the Turn's move decision (the Operation's decision comes first). */
    private static List<GoalPlanner.Scored> moves(Bot b, GameState g, int me) {
        GoalPlanner.Plan plan = b.planner.plan(g, me, b.goals, null, 1);
        List<GoalPlanner.Decision> ds = plan.turns().get(0).decisions();
        List<GoalPlanner.Scored> out = ds.get(ds.size() - 1).candidates();
        for (GoalPlanner.Decision d : ds) if (d.candidates().stream().anyMatch(x -> x.action().label().startsWith("fly "))) out = d.candidates(); // the last one that flies
        return out;
    }

    /* ---------------------------------------------------------------- OT-12 */

    /**
     * j1-s32352 Y18, P0, with the robonaut it researched that year in the Hand (Free Electron Laser, CB066): its kit lacks a refinery, a
     * generator and more ("cycle a useless top", no kit in sight), while the next robonaut on the deck, Tungsten Resistojet, makes a kit with
     * the refinery on its deck. The game researched it "to sell" in Y20 and built in Y25; the replay k1 did not and cycled the reactor and
     * generator decks until Y38.
     */
    @Test
    void theKitIsPlannedFromTheRobonautOnTheDeckToo() {
        int me = 0;
        String name = "ot-s32352-y18.json", laser = "CB066";
        Bot plain = bot(package2());
        GameState g = with(name, me, laser);
        FactoryKitGoal.Kit was = FactoryKitGoal.kit(g, me, plain.planner.context());
        assertTrue(was.cards().isEmpty() && was.cycle() && !was.missing().contains("robonaut"), "as before only the owned robonaut's kit is planned: " + was.missing());

        BotParams p = package2();
        p.opening.kitOtherTop = true;
        Bot on = bot(p);
        GameState g1 = with(name, me, laser);
        FactoryKitGoal.Kit kit = FactoryKitGoal.kit(g1, me, on.planner.context());
        assertEquals(List.of("robonaut", "refinery"), kit.missing(), "OT-12: the robonaut on the deck and a refinery: " + FactoryKitGoal.names(kit));
        assertFalse(kit.cycle());
        assertTrue(FactoryKitGoal.names(kit).contains("Tungsten Resistojet"), FactoryKitGoal.names(kit));
        List<GoalPlanner.Scored> now = candidates(on, g1, me);
        assertTrue(labelled(now, "research Tungsten Resistojet for the factory kit") != null, "its research is asked as a card: " + now.stream().map(x -> x.action().label()).toList());
    }

    /* ---------------------------------------------------------------- OT-17 */

    /**
     * w2-s31844 Y36, P1: the kit aboard the Rocket at the Home Bernal, "fly the kit to Mars: Arsia Mons caves (C, Size 10, out 2 Turns, 0
     * tanks)", a sure Claim, the route with a hazard at Space 337. The plan of Y34 boosted cards for room in the Hand in Y36, and its Y37 leg
     * to Arsia Mons was refused - "FINAO for the leg 72 -> 341 (1 hazards x 4) is not in the purse 1" - so it flew the kit to Bennu (p 0.17,
     * Bust in Y39) and the first Factory came in Y55. With OT-17 the flight holds its FINAO in the purse, as the flight after an unload does.
     */
    @Test
    void theKitsFlightHoldsItsFinaoInThePurse() {
        int me = 1;
        String name = "ot-s31844-y36.json";
        Bot plain = bot(base());
        GameState g = fixture(name, me);
        FactoryNetworkGoal.Assessment a = plain.net.assess(g, me);
        assertEquals(3, a.stage(), a.detail());
        assertEquals("Mars: Arsia Mons caves", com.hf4all.game.data.GameData.get().map.name(a.site().node()), a.detail());
        int hazards = a.site().out().hazards;
        assertTrue(hazards > 0, "the route to Arsia Mons has a hazard on it");
        assertTrue(holds(plain, g, me).isEmpty(), "as before the flight holds no Aquas");

        BotParams p = base();
        p.opening.kitFinaoHold = true;
        Bot on = bot(p);
        GameState g1 = fixture(name, me);
        List<Boost> hold = holds(on, g1, me);
        assertEquals(1, hold.size(), "OT-17: one hold for the flight");
        int need = a.site().tanks() + hazards * com.hf4all.game.engine.Actions.finaoCost(g1, g1.players.get(me));
        assertEquals(String.valueOf(need + p.economy.reserveAquas), hold.get(0).params().get("amount"), hold.get(0).note());
        assertFalse(com.hf4all.game.bot.goals.leaf.AquasLeaf.SOFT.equals(hold.get(0).params().get("hold")), "a hard hold: no boost for room spends it");
        // after this Turn's leg the Operation still comes, and each decision reads the asks afresh: the hold stays (the k1-s31844 replay of
        // a65cfdea kept the Bennu plan - the room boost came after the Y36 leg, when the flight ask was no longer made)
        GameState moved = fixture(name, me);
        moved.turn.moved = true;
        assertEquals(3, on.net.assess(moved, me).stage(), on.net.assess(moved, me).detail());
        List<Boost> after = holds(on, moved, me);
        assertEquals(1, after.size(), "OT-17: the hold after the Rocket's leg too");
        assertEquals(hold.get(0).params().get("amount"), after.get(0).params().get("amount"));
        assertTrue(holds(plain, moved, me).isEmpty(), "as before none");
    }

    /** The factory network's Aquas asks for the kit's flight (OT-17). */
    private static List<Boost> holds(Bot b, GameState g, int me) {
        List<Boost> out = new ArrayList<>();
        for (Boost x : b.net.boosts(g, me, b.planner.context()))
            if (com.hf4all.game.bot.goals.leaf.AquasLeaf.NAME.equals(x.to()) && x.note() != null && x.note().endsWith("FINAO for the kit's flight")) out.add(x);
        return out;
    }

    /* ---------------------------------------------------------------- OT-19 */

    /**
     * j3-s55997 P0 Y11 (OPN-07): Tourism Cycler and Rubbia Thin Film Fission Hohlraum at LEO, a generator short, P1's Home Bernal on Lagrange
     * Burn #91 since Y9. The game boosted Photon Tether Rectenna (CG109) into the Bernal - "net 1 empty, net 0 at weight class Tug with 8
     * tanks: no free Home Orbit in reach" (#80 free, out of its reach) - wrote the stack off in Y15, rebuilt it with the same generator and
     * anchored only in Y26. The position is the Y12 dump with the Rectenna back in the Hand. With OT-19 no generator of the Hand that reaches no
     * free Home Orbit goes up while another of the deck does: the deck is researched.
     */
    @Test
    void aSupportThatReachesNoFreeHomeOrbitIsNotBoostedIntoTheBernalAtLeo() {
        int me = 0;
        GameState g = beforeY11Boost(me);
        HomeBernalGoal plain = home(bot(base()));
        HomeBernalGoal.Assessment was = plain.assess(g, me);
        assertEquals(-1, was.stage(), was.detail());
        assertTrue(was.detail().startsWith("boost a generator into the Bernal at LEO"), "as before a generator goes up: " + was.detail());
        String key = was.key();
        List<String> home = new ArrayList<>();
        for (com.hf4all.game.data.CardDb.CardDef d : com.hf4all.game.data.GameData.get().cards.deck("generator"))
            if (d.id != null && plain.reachesHome(g, me, key, null, d.id)) home.add(d.id);
        assertFalse(plain.reachesHome(g, me, key, null, "CG109"), "the Rectenna reaches no free Home Orbit");
        assertFalse(home.isEmpty(), "some generator of the deck takes the Bernal home");

        BotParams p = base();
        p.opening.homeSupportReaches = true;
        HomeBernalGoal on = home(bot(p));
        GameState g1 = beforeY11Boost(me);
        int hi = on.homeSupportInHand(g1, me, "generator", key);
        assertTrue(hi >= 0 && !home.contains(g1.players.get(me).hand.get(hi)), "no generator of the Hand takes it home: " + g1.players.get(me).hand + " vs " + home);
        assertEquals(HomeBernalGoal.Heavy.RESEARCH, on.reachVerdict(g1, me, "generator", key, g1.players.get(me).hand.get(hi)));
        HomeBernalGoal.Assessment now = on.assess(g1, me);
        assertTrue(now.detail().startsWith("research a generator for the Bernal at LEO"), "OT-19: the deck is researched: " + now.detail());
        // one that takes it home in the Hand is boosted as before
        GameState g2 = beforeY11Boost(me);
        g2.players.get(me).hand.add(home.get(0));
        for (List<String> d : g2.decks.values()) d.remove(home.get(0));
        assertTrue(on.assess(g2, me).detail().startsWith("boost a generator into the Bernal at LEO"), on.assess(g2, me).detail());
    }

    /* ---------------------------------------------------------------- OT-20 */

    /**
     * j3-s46365 P0 Y27: the factory kit in the Home Bernal at #80 - Malcolm, Cat Fusion Z-pinch Torch, Li Heatsink Fountain (heavy, Mass 3; light
     * Mass 2), Supercritical Drying and the Lyman Alpha Trap the Turn's boost put there. The plan read the Rocket it assembles at Dry Mass 7 (the
     * fountain on its light side) and loaded 4 tanks for the 8 fuel steps to Mars: north pole; the engine's Rocket was Dry Mass 8 with 7 steps.
     * With OT-20 the assembled Rocket weighs what the engine makes of it.
     */
    @Test
    void theAssembledKitWeighsAnUnusedFountainHeavy() {
        int me = 0;
        GameState g = afterY27Boost(me);
        java.util.Set<String> kit = java.util.Set.of("M2C183", "CB057", "CD102", "CF079", "CX085");
        java.util.function.Predicate<com.hf4all.game.model.CardInst> want = c -> kit.contains(c.id);

        GameState real = afterY27Boost(me);
        List<Integer> idx = new ArrayList<>();
        List<com.hf4all.game.model.CardInst> k = real.players.get(me).stacks.get("kalpana").cards;
        for (int i = 0; i < k.size(); i++) if (k.get(i).crew != null || kit.contains(k.get(i).id)) idx.add(i);
        com.hf4all.game.api.Rpc.call(real, "actions.transfer", com.google.gson.JsonParser.parseString("[\"kalpana\", \"rocket\", " + idx + ", 0, 0]").getAsJsonArray());
        int dry = real.players.get(me).stacks.rocket.fuel.dry;
        assertEquals(8, dry, "the engine's Rocket: the fountain flies heavy");

        Bot off = bot(base());
        RocketKit.Ship was = RocketKit.assembled(g, me, want, false, off.planner.context());
        assertEquals(dry - 1, was.dry(), "as before: the fountain read on its light side");

        BotParams p = base();
        p.opening.fountainDry = true;
        Bot on = bot(p);
        RocketKit.Ship now = RocketKit.assembled(afterY27Boost(me), me, want, false, on.planner.context());
        assertEquals(dry, now.dry(), "OT-20: the Dry Mass the engine gives it");
        assertEquals(was.engine().spec(), now.engine().spec(), "the same engine");
        assertTrue(RocketKit.tanksFor(now.dry(), now.dry(), 8) > RocketKit.tanksFor(was.dry(), was.dry(), 8), "more tanks for the same 8 fuel steps");
    }

    /* ---------------------------------------------------------------- OT-22 */

    /**
     * j4-s73278 P0 Y45 (Factories C, V): the kit on its way to Europa: Conamara chaos (S) stopped at the flare shelter Churyumov-Gerasimenko (C);
     * "kit aboard on a Site" read the stop as the next stage - its free prospect (p 0.17) and the industrialization made a second C. With OT-22
     * a Site of a type of ours is no target of its own while the big penalty applies: the network's stage is the flight on to the rank's Site.
     */
    @Test
    void aStopOnASiteOfATypeOfOursIsNoTargetBeforeFourTypes() {
        int me = 0;
        String cg = "1058";
        var map = com.hf4all.game.data.GameData.get().map;
        assertEquals("C", map.node(cg).spec);
        BotParams p = base();
        p.factoryNetwork.fewTypesPenalty = 10;
        GameState g = atShelter(me, cg);
        assertEquals(2, FactoryNetworkGoal.ownedTypes(g, me));
        assertTrue(FactoryNetworkGoal.ownsFactory(g, me, "C") != null);
        FactoryNetworkGoal.Assessment was = bot(p).net.assess(g, me);
        assertEquals(4, was.stage(), was.detail());
        assertEquals("prospect " + map.name(cg), was.detail(), "as before: the stop is prospected");

        BotParams q = base();
        q.factoryNetwork.fewTypesPenalty = 10;
        q.factoryNetwork.strayStopRanked = true;
        FactoryNetworkGoal.Assessment now = bot(q).net.assess(atShelter(me, cg), me);
        assertEquals(3, now.stage(), now.detail());
        assertTrue(now.site() != null && !cg.equals(now.site().node()), now.detail());
        String to = map.node(now.site().node()).spec;
        assertTrue(to != null && FactoryNetworkGoal.ownsFactory(g, me, to) == null, "OT-22: on to a type we lack: " + now.detail());

        BotParams r = base(); // the flag alone, no big penalty: as before
        r.factoryNetwork.strayStopRanked = true;
        assertEquals(4, bot(r).net.assess(atShelter(me, cg), me).stage());
    }

    /** j4-s73278 at the start of Y45 with P0's Rocket (the kit aboard) moved to {@code node}, where the Turn's leg ended. */
    private static GameState atShelter(int me, String node) {
        GameState g = fixture("ot-s73278-y45.json", me);
        g.players.get(me).stacks.rocket.node = node;
        return g;
    }

    /** j3-s46365 at the start of Y27 with the Lyman Alpha Trap (CX085) of P0's Hand boosted into the Home Bernal, as the Turn's first Operation did. */
    private static GameState afterY27Boost(int me) {
        GameState g = fixture("ot-s46365-y27.json", me);
        com.hf4all.game.model.Player q = g.players.get(me);
        q.hand.remove("CX085");
        q.stacks.get("kalpana").cards.add(com.hf4all.game.model.CardInst.patent("CX085", "w", 1025));
        return g;
    }

    /** j3-s55997 at Y12 with the Rectenna the Y11 boost put into the Bernal back in P0's Hand. */
    private static GameState beforeY11Boost(int me) {
        GameState g = fixture("ot-s55997-y12.json", me);
        com.hf4all.game.model.Player q = g.players.get(me);
        q.stacks.get("kalpana").cards.removeIf(x -> "CG109".equals(x.id));
        StateOps.syncFuelDry(q, "kalpana");
        q.hand.add("CG109");
        return g;
    }

    /* ---------------------------------------------------------------- OT-23 */

    /**
     * j5-s89026 P1 Y12: the Bernal (M2B170, CD092, CX082) at LEO a generator short since Y6, five patents in the Hand - the academia limit bars
     * the research ("1 researches blocked"). The goal asked only for the barred research: Fundraise every Turn Y11-Y29, the stack written off in
     * Y30, Home Y34, first Factory Y48. With OT-23 the research's price counts the sales it waits for, and a sale is asked.
     */
    @Test
    void theBernalAtLeoAsksForTheRoomOfItsResearch() {
        int me = 1;
        String name = "ot-s89026-y12.json";
        GameState g = fixture(name, me);
        assertEquals(5, com.hf4all.game.engine.Contracts.patentHand(g.players.get(me)));
        assertFalse(com.hf4all.game.engine.Operations.canBid(g, me), "the academia limit bars the research");
        Bot plain = bot(leo());
        HomeBernalGoal.Assessment was = home(plain).assess(g, me);
        assertEquals(-1, was.stage(), was.detail());
        assertEquals("research a generator for the Bernal at LEO", was.detail(), "as before");
        assertFalse(home(plain).boosts(g, me, plain.planner.context()).stream().anyMatch(x -> com.hf4all.game.bot.goals.leaf.DiscardCardLeaf.NAME.equals(x.to())),
                "as before no sale is asked");

        BotParams p = leo();
        p.opening.leoRoomSale = true;
        Bot on = bot(p);
        GameState g1 = fixture(name, me);
        HomeBernalGoal.Assessment now = home(on).assess(g1, me);
        assertEquals(-1, now.stage(), now.detail());
        assertTrue(now.detail().contains("2 sale(s) for the academia limit first"), now.detail());
        assertTrue(now.price() > was.price() + 1e-9, "the sales cost Turns: " + now.price() + " vs " + was.price());
        List<String> sold = saleAsks(home(on), on, g1, me);
        assertEquals(1, sold.size(), "OT-23: a sale opens the research: " + sold);
        assertTrue(g1.players.get(me).hand.contains(sold.get(0)), "a card of the Hand by name: " + sold);
        // o1-s89026 Y11: Magnetocaloric Refrigerator (a radiator the stack needs) was asked and scored home-bernal -0.37; the card asked is
        // one whose sale is a stage done
        assertEquals("generator", com.hf4all.game.data.GameData.get().cards.deckOf(sold.get(0)), "a generator OT-19 does not take, not a radiator: " + sold);
        assertTrue(home(on).distance(g1, me) > home(plain).distance(fixture(name, me), me) + 1e-9, "the two sales are stages of their own");
        GameState g3 = fixture(name, me);
        g3.players.get(me).hand.remove(sold.get(0));
        assertTrue(home(on).distance(g3, me) < home(on).distance(g1, me) - 1e-9, "the sale asked is a stage done");
        GameState g4 = fixture(name, me);
        g4.players.get(me).hand.remove("CD099");
        assertTrue(home(on).distance(g4, me) > home(on).distance(g3, me) + 1e-9, "Magnetocaloric Refrigerator's sale gains less");
        // one sale less to go: the price falls - the plan's gain of the sale
        GameState g2 = fixture(name, me);
        g2.players.get(me).hand.remove(0);
        HomeBernalGoal.Assessment one = home(on).assess(g2, me);
        assertTrue(one.detail().contains("1 sale(s)") && one.price() < now.price() - 1e-9, one.detail() + " " + one.price());
        // under the limit: as before
        g2.players.get(me).hand.remove(0);
        assertTrue(com.hf4all.game.engine.Operations.canBid(g2, me));
        HomeBernalGoal.Assessment free = home(on).assess(g2, me);
        assertEquals("research a generator for the Bernal at LEO", free.detail());
        assertEquals(home(plain).assess(g2, me).price(), free.price(), 1e-9);
    }

    /** The loop games' Bernal at LEO: OT-19 (opening.homeSupportReaches, a hub flag) on - no generator of the Hand takes it home, the deck is researched. */
    private static BotParams leo() {
        BotParams p = base();
        p.opening.homeSupportReaches = true;
        return p;
    }

    private static List<String> saleAsks(HomeBernalGoal h, Bot b, GameState g, int me) {
        List<String> out = new ArrayList<>();
        for (Boost x : h.boosts(g, me, b.planner.context())) if (com.hf4all.game.bot.goals.leaf.DiscardCardLeaf.NAME.equals(x.to())) out.add(x.params().get("card"));
        return out;
    }

    /**
     * GT-29 (gw-to-tw k10-s52292 P1 Y12): L3 Lofstrom Loop alone at LEO a generator short, the Hand Solar Stirling, Steel / Pb-Bi Pumped Loop
     * (a radiator), Radioisotope Stirling, Marx Capacitor Bank and Rankine Solar Dynamic - the academia limit bars the research, Fundraise
     * Y9-Y70, no Factory. The one sale the game tried was the radiator. With OT-23 the sale asked is a card the Bernal does not need.
     */
    @Test
    void theBernalAtLeoSellsACardItDoesNotNeed() {
        int me = 1;
        String name = "ot-s52292-y12.json";
        BotParams p = leo();
        p.opening.leoRoomSale = true;
        Bot on = bot(p);
        GameState g = fixture(name, me);
        HomeBernalGoal.Assessment a = home(on).assess(g, me);
        assertEquals(-1, a.stage(), a.detail());
        assertTrue(a.detail().startsWith("research a generator for the Bernal at LEO") && a.detail().contains("2 sale(s)"), a.detail());
        List<String> sold = saleAsks(home(on), on, g, me);
        assertEquals(1, sold.size(), sold.toString());
        assertTrue(g.players.get(me).hand.contains(sold.get(0)), sold.toString());
        assertEquals("generator", com.hf4all.game.data.GameData.get().cards.deckOf(sold.get(0)), "one of the four generators, not the radiator: " + sold);
        Bot off = bot(leo());
        assertTrue(saleAsks(home(off), off, fixture(name, me), me).isEmpty(), "off: no sale asked");
    }
}
