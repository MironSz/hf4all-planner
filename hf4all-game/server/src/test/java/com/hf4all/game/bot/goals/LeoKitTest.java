package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalPlanner;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.bot.goals.leaf.TransferLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change 85: cards lying in LEO while the Bank stands elsewhere are no ship the Crew flies, but the Rocket can fetch them. Seed 71 fix84 P0: De Laval
 * Nozzle and Rubbia Thin Film Fission Hohlraum boosted to LEO at Y12 for room in the Hand, the Bank moved to the Home Bernal at Y25, and from then to
 * Y84 the rocket goals counted "De Laval Nozzle net 13 fuel/burn 2" as the ship flown while every flight was the Crew's 8 fuel per Burn.
 */
class LeoKitTest {

    private static final BotParams PARAMS = BotParams.defaults();

    @BeforeAll
    static void data() { TestSupport.data(); }

    private record Fixture(GameState g, int me, GoodRocketGoal rocket, RocketPickupGoal pickup, GoalPlanner planner) {}

    /** The Rocket with the Crew alone at the Bank (the Home Bernal), a working De Laval kit in the LEO stack. */
    private static Fixture fixture() {
        GoodRocketGoal rocket = new GoodRocketGoal(PARAMS);
        RocketPickupGoal pickup = new RocketPickupGoal(PARAMS);
        GoalPlanner planner = new GoalPlanner(PARAMS, new InProcessRoutePlanner(PARAMS), null, null);
        Goals.registerFactories(planner, PARAMS);
        planner.begin(List.of(new HomeBernalGoal(PARAMS), rocket, pickup)); // no factory network: no cargo, the De Laval kit flies light
        GameState g = Fragment7Test.kitRocketAtHome(Fragment7Test.setup(), 8);
        int me = g.current;
        Player p = g.players.get(me);
        p.stacks.rocket.cards.removeIf(c -> c.crew == null);
        StateOps.syncRocketDry(p);
        Stack leo = p.stacks.leo != null ? p.stacks.leo : (p.stacks.leo = Stack.at(GameData.get().map.leo));
        leo.cards.add(CardInst.patent("CT046", "w", 990701)); // De Laval Nozzle: a stationary or burst reactor
        leo.cards.add(CardInst.patent("CX088", "w", 990702)); // Rubbia Thin Film Fission Hohlraum: stationary, 1 Therm
        leo.cards.add(CardInst.patent("CD092", "w", 990703)); // Bubble Membrane: a radiator
        return new Fixture(g, me, rocket, pickup, planner);
    }

    private static boolean has(GoodRocketGoal.Kit k, String id) { return k != null && k.cards().stream().anyMatch(o -> id.equals(o.card().id)); }

    @Test
    void theLeoKitIsNoShipFlownButAStopOfThePickup() {
        Fixture f = fixture();
        Player p = f.g().players.get(f.me());
        assertNotEquals(GameData.get().map.leo, StateOps.bankNode(p), "the Bank stands at the Home Bernal");
        assertFalse(has(f.rocket().bestKitOnMap(f.g(), f.me()), "CT046"), "nothing assembles the LEO cards at the Bank");
        GoodRocketGoal.Kit withLeo = f.rocket().bestKitWithLeo(f.g(), f.me());
        assertTrue(has(withLeo, "CT046"), "the Rocket's and LEO's cards together: " + withLeo);
        String status = f.pickup().status(f.g(), f.me());
        assertNotNull(status, "a stop for the LEO cards");
        assertTrue(status.contains("in LEO"), status);
        assertTrue(f.pickup().importance(f.g(), f.me()) > 0);
    }

    @Test
    void atLeoTheRocketTakesTheKitAboard() {
        Fixture f = fixture();
        Player p = f.g().players.get(f.me());
        p.stacks.rocket.node = GameData.get().map.leo;
        List<Boost> bs = f.pickup().boosts(f.g(), f.me(), f.planner().context());
        Boost t = bs.stream().filter(b -> TransferLeaf.NAME.equals(b.to())).findFirst().orElseThrow(() -> new AssertionError("the hand-over: " + bs));
        assertTrue(t.params().get("cards").contains("990701"), "De Laval aboard: " + t.params());
    }

    /** Change 86: the same kit in the Hand is at least {@code goodRocket.handStep} farther than aboard: its boost is worth a share of the upgrade. */
    @Test
    void aKitInTheHandIsAStepAwayFromTheShip() {
        Fixture f = fixture();
        Player p = f.g().players.get(f.me());
        Stack leo = p.stacks.leo;
        List<CardInst> cards = List.copyOf(leo.cards);
        leo.cards.clear();
        for (CardInst c : cards) p.hand.add(c.id);
        GoodRocketGoal.Kit inHand = f.rocket().bestKit(f.g(), f.me(), List.of());
        assertTrue(has(inHand, "CT046") && inHand.inHand(), "the Hand kit: " + inHand);
        for (CardInst c : cards) p.hand.remove(c.id);
        p.stacks.rocket.cards.addAll(cards);
        StateOps.syncRocketDry(p);
        GoodRocketGoal.Kit aboard = f.rocket().bestKit(f.g(), f.me(), List.of());
        assertTrue(has(aboard, "CT046") && !aboard.inHand(), "the kit aboard: " + aboard);
        assertTrue(inHand.distance() - aboard.distance() >= PARAMS.goodRocket.handStep - 1e-9, inHand.distance() + " vs " + aboard.distance());
    }
}
