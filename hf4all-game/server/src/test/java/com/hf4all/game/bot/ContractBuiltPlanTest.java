package com.hf4all.game.bot;

import com.hf4all.game.TestSupport;
import com.hf4all.game.model.GameState;
import com.hf4all.game.util.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * GT-04 (gw-to-tw): a contract plan built from the contract itself for the Rocket we have, where CT-01's search (the Crew's Rocket on its
 * strongest engine, on water) finds none. Fixture: m1-s73047 Y54 (m0+m1+m2+m4, noIsobank, noPromotionImplants) - seat 0's Rocket with the
 * Operational Mini-Mag Orion Z-pinch Fission on our iso Factory Lutetia, the contract decks on their gold side, no contract of ours fulfilled.
 */
class ContractBuiltPlanTest {

    @BeforeAll
    static void data() { TestSupport.data(); }

    static final String MAFICS = "M4N231", GOLDILOCKS = "M4N229", DAEDALUS = "M4N232";

    static BotParams params(boolean built) {
        BotParams p = ContractPlanTest.params(false);
        p.projects.gw.twContract = true;
        p.contractPlans.twUnlockVp = 10;
        p.contractPlans.built = built;
        p.contractPlans.builtTwOnly = false; // the fixture plays Promotions without implants: no contract unlocks the TW there (0b5ba89a)
        return p;
    }

    static GameState fixture() throws Exception {
        return Json.read(Files.readString(Path.of("src/test/resources/fixtures/gt-s73047-y54.json")), GameState.class);
    }

    private static GoalBot bot(boolean built) { return bot(params(built)); }

    private static GoalBot bot(BotParams p) {
        GoalBot b = new GoalBot(0, p, new InProcessRoutePlanner(p), new DecisionLog(false));
        b.valuingAllowed = true; // as in a real decision
        return b;
    }

    @Test
    void theSearchAloneFindsNoPlanForAGoldSideContract() throws Exception {
        GameState g = fixture();
        assertFalse(bot(false).contractValue(g, GOLDILOCKS, "r", 10).ok(), "CT-01's search: no plan (rounds m1 and m2: none after Y40)");
    }

    @Test
    void theBuiltPlanFliesTheGwRocket() throws Exception {
        GameState g = fixture();
        GoalBot b = bot(true);
        ContractEvaluator.Eval ev = b.contractValue(g, GOLDILOCKS, "r", 10);
        System.out.println("GT " + ev.summary());
        b.log.writeTo(Path.of(System.getProperty("gt.log", "target/gt-built.log")));
        assertTrue(ev.ok(), "Goldilocks Luna Terraform (Icarus): " + ev.why());
        assertTrue(ev.turnsTotal() <= 10 && ev.safeDeadline() >= ev.turnsTotal(), "within the first bid");
        assertFalse(ev.why().contains("unlocks our TW"), "no bar on the TW without implants: " + ev.why());
    }

    @Test
    void withBuiltTwOnlyNoPlanIsBuiltWhereNoContractUnlocksTheTw() throws Exception {
        GameState g = fixture();
        BotParams p = params(true);
        p.contractPlans.builtTwOnly = true;
        assertFalse(bot(p).contractValue(g, GOLDILOCKS, "r", 10).ok(), "the search alone, as with the built plan off");
    }

    @Test
    void daedalusIsNeverTakenWithAGwOfOursInSpace() throws Exception {
        GameState g = fixture();
        ContractEvaluator.Eval ev = bot(true).contractValue(g, DAEDALUS, "r", 10);
        assertFalse(ev.ok(), "it decommissions the GW it is flown with: " + ev.why());
    }
}
