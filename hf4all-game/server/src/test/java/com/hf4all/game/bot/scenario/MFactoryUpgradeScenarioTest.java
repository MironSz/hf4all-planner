package com.hf4all.game.bot.scenario;

import com.hf4all.game.Main;
import com.hf4all.game.api.Pendings;
import com.hf4all.game.bot.*;
import com.hf4all.game.bot.goals.RocketKit;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.*;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Scenario (the user's request of 2026-11-13, ship-quality session): the bot holds many cards a Factory of type M makes better on their
 * Black-Side, a working factory kit and its Home Bernal - does it, within the years given,
 * <ol>
 *   <li>assemble some Rocket that reaches an M Site,</li>
 *   <li>fly there and build the Factory,</li>
 *   <li>upgrade its Rocket at the new Factory (a ship card - thruster, generator, reactor, radiator - made on its M Black-Side into it)?</li>
 * </ol>
 * Fixture {@code scenario-m-upgrade-y30.json}: seed 11485 at Y30 (the q1 game), P1 United Nations Cosmonauts to move. Home Bernal kalpana at the
 * Bank with the kit (Kuck Mosquito robonaut, CVD Molding refinery, reactors), the thrusters Dumbo 6/5 and Pulsed Inductive 4/2, Monatomic Plug
 * Nozzle, Rubbia Thin Film Fission Hohlraum; Flywheel Compulsator in the Hand - four cards with an M Black-Side (Superconducting Adductor, mass
 * 4 -> 1; Vortex Confined Nozzle 4/3 -> 4/2; Positronium Bottle; Carbonyl Volatilization). M Sites in reach: Lutetia (Size 3, "out 3 Turns, 5
 * tanks" in the q1 log at Y29) and Hertha; neither claimed. P1's Aquas raised from 2 to 20, enough for the tanks. P0 is a dummy that only
 * Fundraises (FundraiseBot).
 * <p>Feasibility, counted before: Y30 the Rocket assembled from the Home Bernal at the Bank and fuelled (5 tanks), 3 Turns out (~Y33), the
 * prospect and the industrialization (~Y34, the industrialization a free action), the refinery back in the Hand and Flywheel Compulsator made on
 * their M Black-Sides into the Rocket (one Operation each, ~Y35-Y36). About 6-7 years; the run gives it until Y{@value #UNTIL} for a Bust or a
 * season gate.
 * <p>First run (2026-11-13, a9b0a0d + SQ-02, the framework's plans): Rocket Y30 (Dumbo + the kit from the Home Bernal), Lutetia Y32, the M
 * Factory Y32, then only the kit's refinery remade (Carbonyl Volatilization, "a better factory kit"); Flywheel Compulsator stayed in the Hand -
 * its Superconducting Adductor (mass 4 -> 1) was never asked (its gain per flying Turn below goodRocket.significantDrop), and the factory-up plan
 * was not found in 14 Turns (250 s). The ship improved only in Y38, by the Pulsed Inductive cards fetched from the Home Bernal. Step 3 fails.
 * <p>Slow (a GoalBot plays ~15 years): runs only with {@code -Dscenario=true}; {@code -Dscenario.base=true} plays the bot without the Q model and
 * SQ-02 for comparison. The log and a year-by-year report go to {@code target/scenario/m-upgrade[-base]/}.
 */
class MFactoryUpgradeScenarioTest {

    static final int ME = 1, UNTIL = 45;

    @Test
    void theBotFliesTheKitToAnMSiteBuildsTheFactoryAndUpgradesItsRocketThere() throws Exception {
        Assumptions.assumeTrue(Boolean.getBoolean("scenario"), "a slow scenario: -Dscenario=true");
        boolean base = Boolean.getBoolean("scenario.base");
        GameData.load(Main.gameRoot());
        GameState g0 = Json.read(Files.readString(Path.of("src/test/resources/fixtures/scenario-m-upgrade-y30.json")), GameState.class);
        BotParams params = BotParams.defaults();
        if (!base) {
            params.goodRocket.qModel = true;
            params.goodRocket.qPerTurn = true;
            params.factoryNetwork.upgradePull = 0.25;
            params.factoryNetwork.planOrdinal = true;
            params.projects.enabled = true;
            params.projects.gw.enabled = true;
            params.projects.commit.enabled = true;
        }
        Path out = Path.of("target/scenario/m-upgrade" + (base ? "-base" : ""));
        Files.createDirectories(out);
        InProcessChannel channel = new InProcessChannel(g0);
        DecisionLog log = new DecisionLog(false);
        List<BotPlayer> bots = new ArrayList<>();
        for (int i = 0; i < g0.players.size(); i++) {
            GoalBot b = new GoalBot(i, params, new InProcessRoutePlanner(params), log);
            bots.add(i == ME ? b : new FundraiseBot(i, b));
        }
        Integer rocketYear = null, atMYear = null, factoryYear = null, upgradeYear = null;
        StringBuilder report = new StringBuilder();
        int lastYear = -1, acts = 0, idle = 0;
        try {
            while (channel.state().gameOver == null && channel.state().year <= UNTIL && acts < 200_000) {
                GameState s = channel.state();
                if (s.year != lastYear && s.pending == null && s.move == null) {
                    lastYear = s.year;
                    Player p = s.players.get(ME);
                    Stack r = p.stacks.rocket;
                    report.append(String.format("Y%02d aquas=%d rocket=%s factories(M)=%d upgrades(M)=%d%n", s.year, p.aquas,
                            r == null ? "-" : r.node + " " + names(r), mFactories(s), mUpgrades(s)));
                }
                if (rocketYear == null && flies(s)) rocketYear = s.year;
                if (atMYear == null && atMSite(s)) atMYear = s.year;
                if (factoryYear == null && mFactories(s) > 0) factoryYear = s.year;
                if (upgradeYear == null && factoryYear != null && mUpgrades(s) > 0) upgradeYear = s.year;
                int seat = s.pending != null ? Pendings.seat(s) : s.current;
                int before = channel.commands();
                bots.get(seat).act(channel);
                acts++;
                if (channel.commands() == before) { if (++idle > 3) throw new IllegalStateException("seat " + seat + " makes no progress in Y" + s.year); } else idle = 0;
            }
        } finally {
            log.writeTo(out.resolve("decision.log"));
            String summary = String.format("rocket Y%s, at an M Site Y%s, M Factory Y%s, M upgrade aboard Y%s%n", rocketYear, atMYear, factoryYear, upgradeYear);
            Files.writeString(out.resolve("report.txt"), report + summary);
            Files.writeString(out.resolve("state-final.json"), Json.write(channel.state()));
            System.out.println("[scenario m-upgrade" + (base ? "-base" : "") + "] " + summary);
        }
        assertTrue(rocketYear != null, "1. a Rocket that flies: " + report);
        assertTrue(atMYear != null, "1. the Rocket on an M Site: " + report);
        assertTrue(factoryYear != null, "2. a Factory of type M: " + report);
        assertTrue(upgradeYear != null, "3. a ship card (thruster, generator, reactor, radiator) made on its M Black-Side into the Rocket: " + report);
    }

    /** Our Rocket has an engine. */
    static boolean flies(GameState s) {
        Stack r = s.players.get(ME).stacks.rocket;
        return r != null && !RocketKit.enginesOfExactly(s, ME, r.cards, r.node).isEmpty();
    }

    /** Our Rocket stands on an M Site. */
    static boolean atMSite(GameState s) {
        Stack r = s.players.get(ME).stacks.rocket;
        if (r == null) return false;
        var n = GameData.get().map.node(r.node);
        return n != null && n.isSite() && "M".equals(n.spec);
    }

    static int mFactories(GameState s) {
        int n = 0;
        for (var e : s.sites.entrySet())
            if (e.getValue().factory && e.getValue().claim != null && e.getValue().claim == ME && "M".equals(GameData.get().map.node(e.getKey()).spec)) n++;
        return n;
    }

    /** The decks of the ship itself (a robonaut or refinery made there is the next kit's, not the Rocket's upgrade). */
    static final java.util.Set<String> SHIP = java.util.Set.of("thruster", "generator", "reactor", "radiator");

    /** Ship cards (thrusters and their supports) on their M Black-Side in our Rocket - the first run counted the kit's refinery (Carbonyl Volatilization) too. */
    static int mUpgrades(GameState s) {
        Stack r = s.players.get(ME).stacks.rocket;
        if (r == null) return 0;
        int n = 0;
        for (CardInst c : r.cards) {
            if (!"b".equals(c.side) || c.id == null || !SHIP.contains(GameData.get().cards.deckOf(c.id))) continue;
            var d = GameData.get().cards.def(c.id);
            if (d != null && d.b != null && "M".equals(d.b.spec)) n++;
        }
        return n;
    }

    static String names(Stack r) {
        List<String> out = new ArrayList<>();
        for (CardInst c : r.cards) {
            if (c.crew != null) { out.add("Crew"); continue; }
            var d = GameData.get().cards.def(c.id);
            var side = d == null ? null : d.side(c.side);
            out.add((side == null ? c.id : side.name) + "[" + c.side + "]");
        }
        return String.join(", ", out);
    }
}
