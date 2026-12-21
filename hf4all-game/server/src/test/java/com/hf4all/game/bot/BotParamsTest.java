package com.hf4all.game.bot;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The parameter file: the starting values of WNIOSKI-GRA3 and the round trip through JSON. */
class BotParamsTest {

    @Test
    void theBundledDefaultsFollowWnioski() {
        BotParams p = BotParams.defaults();
        assertEquals(7, p.homeBernal.maxYear, "Home Bernal anchored by year 7 (WNIOSKI 1)");
        assertEquals("91", p.homeBernal.homeOrbits.get(0), "Cycler first");
        assertEquals("80", p.homeBernal.homeOrbits.get(1), "L1 second");
        assertFalse(p.contract.loanAllowed, "the advance is not a loan (WNIOSKI 4)");
        assertEquals(0.0, p.hazard.maxPWithoutFinao, "never roll with the last ship (WNIOSKI 11)");
        assertEquals(1, p.hand.maxCardsYellowEven, "WNIOSKI 12");
        assertEquals(12, p.endgame.years, "WNIOSKI 17");
        assertEquals("off", p.terawatt.mode);
        assertTrue(p.weights.vp > 0 && p.weights.turn > 0 && p.weights.aqua > 0 && p.weights.risk > 0);
    }

    @Test
    void aPartialFileKeepsTheDefaults() {
        BotParams p = BotParams.parse("{\"contract\": {\"maxTurnsToTarget\": 2}, \"weights\": {\"vp\": 2.5}}");
        assertEquals(2, p.contract.maxTurnsToTarget);
        assertEquals(1.0, p.weights.vp, "normalized: VP is the anchor");
        assertEquals(new BotParams().weights.turn / 2.5, p.weights.turn, 1e-12, "the other utility weights divided by the VP weight");
        assertEquals(BotParams.defaults().homeBernal.maxYear, p.homeBernal.maxYear);
        BotParams back = BotParams.parse(p.toJson());
        assertEquals(2, back.contract.maxTurnsToTarget);
    }

    @Test
    void configurationKeysAreNotTunable() {
        BotParams p = BotParams.defaults();
        assertFalse(p.isTunable("planner.horizon"));
        assertFalse(p.isTunable("goals.maxProposals"));
        assertTrue(p.isTunable("weights.turn"));
        assertEquals(10, p.planner.horizon);
        assertEquals(3, p.goals.maxProposals);
    }

    /** Every section of the bundled file (an object at the top level) explains itself in a {@code _doc} line. */
    @Test
    void everySectionHasADoc() throws Exception {
        JsonObject root;
        try (var in = new InputStreamReader(BotParams.class.getClassLoader().getResourceAsStream("bot/bot-params.json"), StandardCharsets.UTF_8)) {
            root = JsonParser.parseReader(in).getAsJsonObject();
        }
        List<String> missing = new ArrayList<>();
        for (Map.Entry<String, JsonElement> e : root.entrySet()) {
            if (!e.getValue().isJsonObject()) continue;
            JsonElement doc = e.getValue().getAsJsonObject().get("_doc");
            if (doc == null || !doc.isJsonPrimitive() || doc.getAsString().isBlank()) missing.add(e.getKey());
        }
        assertTrue(missing.isEmpty(), "sections without a _doc: " + missing);
    }

    /**
     * Non-weights among the numbers (double fields; int fields are counts, years, limits and Aquas, never weights): each is either a
     * value in the currency's units (a VP-, Turn- or Aqua-equivalent price that the currency group already anchors), a VP constant of
     * the rules, a probability, or a shape factor inside one goal's own formula.
     */
    static final java.util.Set<String> NOT_WEIGHTS = java.util.Set.of(
            // VP constants of the rules / the goal's worth (the stage group's sums)
            "homeBernal.homeValue", "homeBernal.estimatedVp", "factoryNetwork.value", "dirtside.value", "freighter.value", "gwRocket.value",
            "powersatGoal.value", "promotions.value", "promotions.twValue", "claimTour.claimValue", "claimTour.sailValue",
            // prices in the currency's units
            "factoryNetwork.wantedTypeBonus", "factoryNetwork.blackSideTypeBonus", "factoryNetwork.kitBlackTypeBonus", "factoryNetwork.etAbilityBonus", "factoryNetwork.kitIsruValue", "factoryNetwork.kitMassValue", "factoryNetwork.duplicateTypePenalty", "factoryNetwork.crewBonus", "factoryNetwork.noWayHome", "factoryNetwork.priceShare", "factoryNetwork.prospectStake", "factoryNetwork.cubePenalty", "factoryNetwork.cubePenaltyPerMissing", "factoryNetwork.fewTypesPenalty",
            "factoryNetwork.planDeckWeight", "factoryNetwork.planCardWeight", "factoryNetwork.planGwMaker", "factoryNetwork.planGwDome", "factoryNetwork.planGwDeck", "factoryNetwork.planSiteCost", "factoryNetwork.planMargin", "factoryNetwork.planGwEarly", "factoryNetwork.planGwLate", "factoryNetwork.planUpgradeLate", "factoryNetwork.planDirtsideDome", "factoryNetwork.planGwDomeOp", "dirtside.pathCycleShare", "dirtside.pathSiteTurns", "dirtside.pathSiteWant", "factoryNetwork.planGwPair", "factoryNetwork.planGwNeed", // change 313: the type plan's VP terms (FW-08: its ordinal shares)
            "colonies.engineerPerFactoryYear", "colonies.minerPerYear", "colonies.industrialistPerYear", "colonies.prospectorPerYear", // Operations a year (change 189)
            "competition.weight", "glitch.penalty", "writeOff.felony", "writeOff.strandedCrew", "goodRocket.wNet", "goodRocket.wFuel", "goodRocket.handStep",
            "goodRocket.wMass", "factoryNetwork.upgradePull", "goodRocket.qScale", "goodRocket.upgradeMinVp", "factoryNetwork.planShipGainScale", "factoryNetwork.upgradePullCap", "goodRocket.qFlyShare", "goodRocket.qFlyEarly", "goodRocket.qBurnsStart", "goodRocket.qBurnsEnd", "goodRocket.qLandEnd", "goodRocket.qLandNetStart", "goodRocket.qLandNetEnd", "goodRocket.qLandWeight", "goodRocket.qTurn", "goodRocket.qAqua", "goodRocket.qTankAquas", "goodRocket.wFuelOver", "goodRocket.switchMargin", "goodRocket.pushBonus","goodRocket.strongFuel", "goodRocket.wStrongNet", "goodRocket.wStrongFuel", "goodRocket.significantDrop", "goodRocket.etTripTurns", "goodRocket.pickupFullGain", "rocketCatalog.softness", "rocketCatalog.minDrop", "rocketCatalog.pTop", "rocketCatalog.pDeep", "rocketCatalog.pGeneric", "rocketCatalog.askDrop", "routePrice.flightTurn", "routePrice.riskMass", "routePrice.riskRareCard", "aquas.spareCardValue", "handHygiene.boostBonus",
            // probabilities
            "homeBernal.maxBeltLossP", "hazard.maxPWithoutFinao",
            // shape factors inside one goal's own importance
            "homeBernal.importanceAtAbandon", "aquas.floor", "aquas.endShare", "research.richBidShare", "colonies.idleShare", "factoryNetwork.nextFactoryShare", "factoryNetwork.missTrips", "claimTour.share", "factoryNetwork.beforeHomeShare", "planner.idleTurns", "goodRocket.richFactor",
            // FW-01/FW-02 (framework A): the projects' model constants (Turns, Aquas an Operation) and shares of their own cost of delay
            "projects.weight", "projects.turnsPerFactory", "projects.aquasPerOp", "projects.hygieneShare",
            // contracts session: VP prices, probabilities and Turn guesses of the contract plans
            "contractPlans.defaultVp", "contractPlans.implantVp", "contractPlans.minValueVp", "contractPlans.loanMarginVp", "contractPlans.pDefaultBase", "contractPlans.pDefaultPerHazard", "contractPlans.pDefaultShortSlack", "contractPlans.priority", "contractPlans.tripTurnsGuess", "contractPlans.reviewMinVp", "contractPlans.twUnlockVp", "contractPlans.openFirstVp", "contractPlans.reviewTwShare", "contractPlans.reviewFirstVp", "contractPlans.twTurnVp", "projects.gw.beltGuard",
            // opening-tempo: shares of an importance / of a rank bonus and a model constant of the next Factory's ETA
            "opening.firstKitShare", "opening.firstMissTurns", "opening.firstSiteTypeShare", "opening.researchCards",
            // ship-upgrades: shares of a Black-Side set's worth (the single engine) and of a ship's cruise cost (each Black-Side card)
            "goodRocket.upSingleShare", "goodRocket.upBlackShare", "goodRocket.upHereMinVp",
            // home-lab: the trip's own VP prices and its start threshold (absolute VP, never rescaled with a group)
            "homeLab.promoValue", "homeLab.colonistValue", "homeLab.turnCost", "homeLab.homeYearValue", "homeLab.aquaValue",
            "homeLab.stayBias", "homeLab.minGain", "homeLab.beltCost", "homeLab.rocketTurnCost",
            // futures (Q3): the anchorage pull in hydration per 10 VP and the open share of an anchored unpromoted Lab (absolute, not rescaled)
            "futures.anchorageBonus", "futures.anchoredShare");

    /** Every weight of the parameters (a double, or a table of doubles) is in exactly one group of the Normalizer, or a listed non-weight. */
    @Test
    void everyWeightIsInExactlyOneGroup() throws Exception {
        java.util.Map<String, String> groupOf = new java.util.HashMap<>();
        for (java.util.Map.Entry<String, java.util.List<String>> g : Normalizer.GROUPS.entrySet())
            for (String k : g.getValue()) assertTrue(groupOf.put(k, g.getKey()) == null, k + " is in two groups");
        java.util.List<String> loose = new java.util.ArrayList<>();
        BotParams p = BotParams.defaults();
        for (java.lang.reflect.Field sf : BotParams.class.getFields()) {
            if (java.lang.reflect.Modifier.isStatic(sf.getModifiers())) continue;
            Object section = sf.get(p);
            if (section == null || section instanceof java.util.List) continue;
            for (java.lang.reflect.Field f : section.getClass().getFields()) {
                String key = sf.getName() + "." + f.getName();
                boolean number = f.getType() == double.class;
                boolean table = java.util.Map.class.isAssignableFrom(f.getType())
                        && f.getGenericType().getTypeName().endsWith("java.lang.Double>");
                boolean nested = f.getType() == BotParams.Strength.class;
                if (!(number || table || nested)) continue;
                if (nested) { // dag.strength.low/mid/high
                    for (java.lang.reflect.Field n : f.getType().getFields()) if (!groupOf.containsKey(key + "." + n.getName())) loose.add(key + "." + n.getName());
                    continue;
                }
                if (!groupOf.containsKey(key) && !NOT_WEIGHTS.contains(key)) loose.add(key);
                if (groupOf.containsKey(key) && NOT_WEIGHTS.contains(key)) loose.add(key + " (both a weight and a non-weight)");
            }
        }
        assertTrue(loose.isEmpty(), "weights outside every group: " + loose);
    }

    /** The file's {@code "_group"} keys name exactly the Normalizer's groups. */
    @Test
    void theFileMarksTheGroups() throws Exception {
        JsonObject root;
        try (var in = new InputStreamReader(BotParams.class.getClassLoader().getResourceAsStream("bot/bot-params.json"), StandardCharsets.UTF_8)) {
            root = JsonParser.parseReader(in).getAsJsonObject();
        }
        java.util.Map<String, String> marked = new java.util.TreeMap<>();
        for (Map.Entry<String, JsonElement> e : root.entrySet()) {
            if (!e.getValue().isJsonObject() || !e.getValue().getAsJsonObject().has("_group")) continue;
            for (Map.Entry<String, JsonElement> g : e.getValue().getAsJsonObject().getAsJsonObject("_group").entrySet())
                marked.put(e.getKey() + "." + g.getKey(), g.getValue().getAsString());
        }
        java.util.Map<String, String> expected = new java.util.TreeMap<>();
        for (Map.Entry<String, java.util.List<String>> g : Normalizer.GROUPS.entrySet())
            for (String k : g.getValue()) { String[] part = k.split("[.]"); expected.put(part[0] + "." + part[1], g.getKey()); }
        assertEquals(expected, marked);
    }
}
