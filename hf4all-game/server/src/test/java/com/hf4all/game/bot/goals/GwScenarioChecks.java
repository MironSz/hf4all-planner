package com.hf4all.game.bot.goals;

import com.hf4all.game.TestSupport;
import com.hf4all.game.api.Pendings;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.BotPlayer;
import com.hf4all.game.bot.DecisionLog;
import com.hf4all.game.bot.GoalBot;
import com.hf4all.game.bot.InProcessChannel;
import com.hf4all.game.bot.InProcessRoutePlanner;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Promotion;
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

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Two GW thruster scenarios (2026-11-04), the bot playing a position for a few years: does it buy the GW thruster on top of the deck,
 * make it at its H Factory and bring the supports the deck tops offer; and does it promote a GW thruster it holds at an H Colony and
 * bring the promoted side's supports? Outside {@code mvn test} by its name (a failure is a finding about the bot, not a broken build):
 * <pre>
 *   mvn -o test -Dtest=GwScenarioChecks
 * </pre>
 * The H Factory stands on Luna: Aristarchus plateau (114), the only H Site near Earth that is not a synodic comet (Phaethon is a
 * Yellow synodic); its Size 9 landing takes the Crew's engine.
 */
class GwScenarioChecks {

    @BeforeAll
    static void data() { TestSupport.data(); }

    /** The defaults with the B weights of the 2026-11-04 games. */
    private static BotParams params() {
        BotParams p = BotParams.defaults();
        p.handHygiene.boostBonus = 0.3;
        p.aquas.priority = 0.4;
        return p;
    }

    static final String LUNA_H = "114";
    static final String VISTA = "M1W159"; // VISTA D-T Inertial Fusion: H, net 9, 0.25 isotope per Burn, needs a pulsed generator + 2 therms; promoted: pulsed + 3 therms
    static final String PULSED_INDUCTIVE = "CT055"; // thrust 4, 2 fuel per Burn, needs a pulsed generator
    static final String FLYWHEEL = "CG111"; // pulsed + electric generator, no requirement, Mass 4
    static final String HEAT_PIPE = "CD098"; // radiator, 3 therms, Mass 2

    /** Two seats, the Home Bernal anchored at 91, an H Factory on Luna, 30 Aquas, the Hand empty. */
    static GameState base() {
        GameState g = StateOps.newGame(11, 7, List.of(new StateOps.PlayerConfig("A", "CW", 0), new StateOps.PlayerConfig("B", "CY", 0)), List.of("m0", "m1", "m2"), false, true);
        int me = g.current;
        HomeFixtures.anchorHome(g, me);
        Player p = g.players.get(me);
        p.hand.clear();
        Site luna = StateOps.site(g, LUNA_H);
        luna.claim = me;
        luna.factory = true;
        return g;
    }

    /** The Crew and the given patents (white sides, or the GW's black side) in a Rocket at the Bank with {@code fuel} steps; the cards leave their decks. */
    static Stack rocket(GameState g, int me, int fuel, String... ids) {
        Player p = g.players.get(me);
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        CardInst crew = p.stacks.get(loc.key()).cards.remove(loc.idx());
        Stack r = Stack.at(StateOps.bankNode(p));
        r.cards.add(crew);
        int uid = 960000;
        for (String id : ids) {
            String deck = GameData.get().cards.deckOf(id);
            g.decks.get(deck).remove(id);
            r.cards.add(CardInst.patent(id, "gw".equals(deck) ? "b" : "w", uid++));
        }
        p.stacks.rocket = r;
        StateOps.syncRocketDry(p);
        if (fuel > 0) FuelTrack.addFuel(r.fuel, fuel, "water");
        return r;
    }

    static void onTop(GameState g, String deck, String id) {
        List<String> d = g.decks.get(deck);
        d.remove(id);
        d.add(0, id);
    }

    /** The bots play from the position until {@code years} have passed; the log of what seat 0 did. */
    private static DecisionLog play(GameState g, int years) {
        BotParams params = params();
        InProcessChannel channel = new InProcessChannel(g);
        DecisionLog log = new DecisionLog(false);
        List<BotPlayer> bots = new ArrayList<>();
        for (int i = 0; i < g.players.size(); i++) bots.add(new GoalBot(i, params, new InProcessRoutePlanner(params), log));
        int until = g.year + years;
        int acts = 0, idle = 0;
        while (channel.state().gameOver == null && channel.state().year < until && acts < 600) {
            GameState s = channel.state();
            int seat = s.pending != null ? Pendings.seat(s) : s.current;
            int before = channel.commands();
            bots.get(seat).act(channel);
            acts++;
            if (channel.commands() == before) { if (++idle > 3) throw new IllegalStateException("no progress in year " + channel.state().year + ", seat " + seat); } else idle = 0;
        }
        STATE = channel.state();
        return log;
    }

    private static GameState STATE;

    private static boolean owns(GameState g, int me, String id) {
        Player p = g.players.get(me);
        if (p.hand.contains(id)) return true;
        for (String k : StateOps.STACKS) { Stack s = p.stacks.get(k); if (s != null) for (CardInst c : s.cards) if (id.equals(c.id)) return true; }
        return false;
    }

    private static CardInst onMap(GameState g, int me, String id) {
        Player p = g.players.get(me);
        for (String k : StateOps.STACKS) { Stack s = p.stacks.get(k); if (s != null) for (CardInst c : s.cards) if (id.equals(c.id)) return c; }
        return null;
    }

    private static String where(GameState g, int me, String id) {
        Player p = g.players.get(me);
        if (p.hand.contains(id)) return "Hand";
        for (String k : StateOps.STACKS) { Stack s = p.stacks.get(k); if (s != null) for (CardInst c : s.cards) if (id.equals(c.id)) return k + "@" + s.node + " side " + c.side; }
        return "nowhere";
    }

    /** The log lines of seat 0 that tell the story: statuses of the rocket goals, researches, boosts, productions, promotions, flights. */
    private static String story(DecisionLog log, int me) {
        String P = "P" + me;
        StringBuilder sb = new StringBuilder();
        for (String line : log.text().split("\\R")) {
            boolean head = line.startsWith("== ") && line.contains(" " + P + " seat");
            boolean act = line.contains(P + " " + P + " > ") && !line.contains("events.endTurn") && !line.contains("politics.");
            boolean note = line.contains(P + " " + P + ": ") && (line.contains("gw-rocket") || line.contains("cruise-engine") || line.contains("lander-engine") || line.contains("promotions") || line.contains("isotopes") || line.contains("stuck") || line.contains("plan invalidated"));
            if (head || act || note) sb.append(line.length() > 240 ? line.substring(0, 240) : line).append('\n');
        }
        return sb.toString();
    }

    /**
     * Scenario 1: a modest Rocket (Pulsed Inductive, thrust 4, 2 fuel per Burn, on a Flywheel Compulsator) at the Bank, the VISTA on top of the
     * GW deck, the radiator it needs on top of its deck. Does the bot buy the VISTA, make it at the Luna Factory and bring the radiator?
     */
    @Test
    void theBotBuysTheGwThrusterMakesItAtItsHFactoryAndBringsItsSupports() {
        GameState g = base();
        int me = g.current;
        rocket(g, me, 12, PULSED_INDUCTIVE, FLYWHEEL);
        onTop(g, "gw", VISTA);
        onTop(g, "radiator", HEAT_PIPE);
        DecisionLog log = play(g, 10);
        GameState end = STATE;
        String story = story(log, me);
        System.out.println("=== scenario 1: the story of seat 0\n" + story);
        System.out.println("VISTA: " + where(end, me, VISTA) + "; Heat Pipe: " + where(end, me, HEAT_PIPE) + "; Aquas " + end.players.get(me).aquas + "; year " + end.year);
        assertTrue(owns(end, me, VISTA), "the VISTA was bought:\n" + story);
        assertTrue(onMap(end, me, VISTA) != null, "the VISTA was made at the Factory (it left the Hand):\n" + story);
        assertTrue(owns(end, me, HEAT_PIPE), "the radiator it needs was bought:\n" + story);
    }

    /**
     * Scenario 2: the VISTA already in the Rocket at the Bank (with its pulsed generator, without a radiator), an H Colony on Luna where it
     * promotes, the radiator both sides need on top of its deck. Does the bot promote it there and bring the radiator?
     */
    @Test
    void theBotPromotesItsGwThrusterAtTheHColonyAndBringsThePromotedSidesSupports() {
        GameState g = base();
        int me = g.current;
        StateOps.site(g, LUNA_H).colony = true;
        rocket(g, me, 12, VISTA, FLYWHEEL);
        onTop(g, "radiator", HEAT_PIPE);
        DecisionLog log = play(g, 10);
        GameState end = STATE;
        String story = story(log, me);
        System.out.println("=== scenario 2: the story of seat 0\n" + story);
        CardInst vista = onMap(end, me, VISTA);
        System.out.println("VISTA: " + where(end, me, VISTA) + " promoted " + Promotion.isPromoted(vista) + "; Heat Pipe: " + where(end, me, HEAT_PIPE) + "; Aquas " + end.players.get(me).aquas + "; year " + end.year);
        assertTrue(vista != null && Promotion.isPromoted(vista), "the VISTA was promoted at the Luna Colony:\n" + story);
        assertTrue(owns(end, me, HEAT_PIPE), "the radiator the promoted side needs was bought:\n" + story);
    }
}
