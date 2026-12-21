package com.hf4all.game.bot;

import com.hf4all.game.util.Json;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * The bot's parameters: thresholds, utility weights and style switches, one JSON file ({@code bot/bot-params.json} on
 * the classpath, or any file given to {@link #load(Path)}). Every section is a plain field holder so Gson fills it and a
 * tuning harness can write the file back. The starting values come from WNIOSKI-GRA3.
 */
public final class BotParams {

    public static final String RESOURCE = "/bot/bot-params.json";

    public Weights weights = new Weights();
    public HomeBernal homeBernal = new HomeBernal();
    public Contract contract = new Contract();
    public Research research = new Research();
    public Hazard hazard = new Hazard();
    public Hand hand = new Hand();
    public HandHygiene handHygiene = new HandHygiene();
    public Landing landing = new Landing();
    public Economy economy = new Economy();
    public Politics politics = new Politics();
    public Endgame endgame = new Endgame();
    public FactoryNetwork factoryNetwork = new FactoryNetwork();
    public Terawatt terawatt = new Terawatt();
    public Planner planner = new Planner();
    public Goals goals = new Goals();
    public Competition competition = new Competition();
    public Flare flare = new Flare();
    public GlitchRepair glitchRepair = new GlitchRepair();
    public Glitch glitch = new Glitch();
    public WriteOffP writeOff = new WriteOffP();
    public Dirtside dirtside = new Dirtside();
    public HomeLab homeLab = new HomeLab();
    public Aquas aquas = new Aquas();
    public FuturesP futures = new FuturesP();
    public CrewHome crewHome = new CrewHome();
    public GoodRocket goodRocket = new GoodRocket();
    public Catalog rocketCatalog = new Catalog();
    public RoutePriceWeights routePrice = new RoutePriceWeights();
    public Dag dag = new Dag();
    public Transport transport = new Transport();
    public Freighter freighter = new Freighter();
    public Elevator elevator = new Elevator();
    public Powersat powersatGoal = new Powersat();
    public ClaimTour claimTour = new ClaimTour();
    public GwRocket gwRocket = new GwRocket();
    public Promotions promotions = new Promotions();
    public SiteMap siteMap = new SiteMap();
    public Colonies colonies = new Colonies();
    public StuckShip stuckShip = new StuckShip();
    public Progress progress = new Progress();
    public Projects projects = new Projects();
    /** CT (contracts session): Module 4 contracts as plans of the plan framework ({@code goals.ContractGoal}, project {@code contract}). */
    public ContractPlans contractPlans = new ContractPlans();
    /** OT (opening-tempo session, 2026-11-17): the opening's tempo - the Home Bernal by about Y12, the first Factory by about Y25. Every switch off by default. */
    public Opening opening = new Opening();
    /** IP (idle-plan session, 2026-11-18): the Turns the bot spends idle with a development step feasible. Every switch off by default. */
    public Idle idle = new Idle();
    /** Dotted keys ({@code "planner.horizon"}) a tuning harness must leave alone: configuration, not strategy. */
    public List<String> notTunable = List.of("goals.maxProposals", "planner.horizon", "planner.logCandidates", "planner.planMemory", "planner.pruneRevisits", "planner.skipUndo", "planner.pruneFromStart", "planner.routeFuelBands", "planner.routeTargets", "planner.routeCacheNodes", "planner.lazyDepartures", "factoryNetwork.candidates",
            "stuckShip.confirmTurns", "stuckShip.maxRescueFts", "stuckShip.maxReliefTanks",
            // the session branches' keys (framework projects.*, ship-quality goodRocket.q* / upgradePull, the type plan's late terms, contracts): no range in the _tune section yet
            "contractPlans.defaultVp", "contractPlans.horizon", "contractPlans.implantVp", "contractPlans.loanMarginVp", "contractPlans.minValueVp", "contractPlans.pDefaultBase", "contractPlans.pDefaultPerHazard", "contractPlans.pDefaultShortSlack", "contractPlans.priority", "contractPlans.revalueYears", "contractPlans.reviewEveryYears", "contractPlans.reviewMinVp", "contractPlans.slackYears", "contractPlans.tripTurnsGuess", "contractPlans.twUnlockVp", "contractPlans.twUnlockMinYears", "contractPlans.openFirstVp", "contractPlans.reviewFirstVp", "contractPlans.twTurnVp", "projects.gw.beltGuard", "contractPlans.reviewTwShare", "contractPlans.reviewEveryYearsTw", "dirtside.pathCardWait", "dirtside.pathCardYearsLeft", "dirtside.pathSetAside", "dirtside.pathFillerWait", "dirtside.pathCycleShare", "dirtside.pathMinFactories", "dirtside.pathSiteTurns", "dirtside.pathSiteWant", "dirtside.pathTripTurns", "factoryNetwork.planDirtsideDome", "factoryNetwork.planGwDomeOp", "factoryNetwork.planGwDomeOpYears", "factoryNetwork.planGwEarly", "factoryNetwork.planGwLate", "factoryNetwork.planShipGainScale", "factoryNetwork.planUpgradeFactories", "factoryNetwork.planUpgradeLate", "factoryNetwork.upgradeMinCards", "factoryNetwork.upgradePull", "factoryNetwork.upgradePullCap", "goodRocket.maxFlips", "goodRocket.qAqua", "goodRocket.qBurnsEnd", "goodRocket.qBurnsStart", "goodRocket.qFlyEarly", "goodRocket.qFlyShare", "goodRocket.qHorizon", "goodRocket.qLandEnd", "goodRocket.qLandNetEnd", "goodRocket.qLandNetStart", "goodRocket.qLandRiseYear", "goodRocket.qLandWeight", "goodRocket.qScale", "goodRocket.qTankAquas", "goodRocket.qTurn", "goodRocket.upgradeMinVp", "projects.aquasPerOp", "projects.commit.horizon", "projects.commit.horizonDirtside", "projects.commit.horizonShipTrip", "projects.commit.horizonShipUp", "projects.commit.retryTurns", "projects.commit.riskSites", "projects.commit.shipTripTries", "projects.commit.typeSlack", "projects.commit.typeTurns", "projects.gw.capTurns", "projects.gw.cardShare", "projects.gw.endValue", "projects.gw.flowVpPerTurn", "projects.gw.maxHoldTurns", "projects.gw.minSlack", "projects.gw.priorityFactor", "projects.gw.useTurns", "projects.gw.weight", "projects.hygieneShare", "projects.turnsPerFactory", "projects.weight", "projects.commit.newTypeSlack", "projects.commit.newTypeHorizon", "projects.commit.fewTypesSlack", "factoryNetwork.fewTypesPenalty", "factoryNetwork.fewTypes", "projects.gw.beltStake", "projects.gw.domeFirstYears", "projects.commit.typeSlackGwDome", "factoryNetwork.planGwPair", "factoryNetwork.planGwPairYears", "factoryNetwork.planGwNeed",
            // opening-tempo: the opening's switches (shares and model constants, no range in the _tune section)
            "opening.firstKitShare", "opening.firstMissTurns", "opening.firstSiteTypeShare", "opening.saleAquas", "opening.researchCards",
            // ship-upgrades: the Black-Side upgrade terms (SU-01..SU-05, shares and a gate, no range in the _tune section)
            "goodRocket.upSingleShare", "goodRocket.upBlackShare", "goodRocket.upMinYearsLeft", "goodRocket.upKitWaitTurns", "goodRocket.upHereMinVp", "goodRocket.upBlackMinNet", "freighter.minYearsLeft");

    /** A stage table (name -> value) in the given order. */
    static java.util.Map<String, Double> stages(Object... kv) {
        java.util.Map<String, Double> m = new java.util.LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], ((Number) kv[i + 1]).doubleValue());
        return m;
    }

    /** The value of {@code stage} in a stage table; a missing stage is a configuration error. */
    static double stage(java.util.Map<String, Double> table, String stage, String section) {
        Double v = table == null ? null : table.get(stage);
        if (v == null) throw new IllegalStateException("No stage value " + section + ".stageValue." + stage);
        return v;
    }

    public static final class Weights {
        public double vp = 1.0, turn = 0.2, aqua = 0.08, risk = 2.0, continuation = 3.0, uniqueType = 4.0, elevator = 6.0, hydration = 1.0;
    }

    public static final class HomeBernal {
        public int maxYear = 7;
        public List<String> homeOrbits = List.of("91", "80");
        public double priority = 14.0;
        public double estimatedVp = 10.0;
        public int maxResearchTries = 4;
        public int minNetThrust = 1;
        public int abandonAfterYear = 40;
        /** The Home Bernal goal's time factor at {@code abandonAfterYear} (1.0 up to {@code maxYear}, linear in between). */
        public double importanceAtAbandon = 0.3;
        public int maxFuelTanks = 4;
        /**
         * The Bernal's own cards fill the Hand at the academia limit and the Aquas are short of their boost by at least this much:
         * the least needed of them is sold for the room (10 years of Fundraise in seed 7 P0 otherwise; at stage 3 the bundle itself when it fills the Hand).
         */
        public int sellForRoomShort = 5;
        /** VP-equivalent of the Home Bernal a Belt Roll can take (Home, the Crew aboard, the privilege, the income). */
        public double homeValue = 10.0;
        /** No home flight whose Belt Rolls take the Bernal card with this probability or more (a support's loss is priced: its ferry). */
        public double maxBeltLossP = 0.1;
        /** The Home Orbit a Bernal card prefers (by card name); the other free orbits only when it is taken or out of reach. */
        public java.util.Map<String, String> cardOrbits = java.util.Map.of("L1 Climate Control Bernal", "80", "GEO Elevator Bernal", "96");
        /** Remote Home Orbits (L3): a home only when the Crew reaches a Site from there within {@code planner.maxTurns} (7 P1 on 957: no target from Y57). */
        public List<String> remoteOrbits = List.of("953", "957");
        /** VP-equivalent of each stage of the goal's coarse distance (kit, money, atOrbit, anchored); they sum to {@code homeValue}. */
        public java.util.Map<String, Double> stageValue = stages("card", 2.0, "kit", 1.0, "money", 1.0, "atOrbit", 4.0, "anchored", 2.0);

        public double stage(String stage) { return BotParams.stage(stageValue, stage, "homeBernal"); }
    }

    public static final class Contract {
        public int maxTurnsToTarget = 4;
        public int maxTurnsTotal = 7;
        public int slackYears = 2;
        public int maxFuelTanks = 24;
        public int minAdvance = 5;
        public boolean loanAllowed = false;
        public boolean boostToHome = true;
        public int maxHazards = 1;
        public int finaoReserve = 4;
        public int candidateNodesPerStep = 12;
    }

    public static final class Research {
        /** Aquas a research of our own is assumed to cost when a goal prices a missing card (we open our auctions at 0). */
        public int assumedCost = 0;
        public int maxBidOwn = 2;
        public int maxBidRival = 1;
        /**
         * Change 177 (economy-01): with a Home Bernal and more free Aquas than {@code aquas.high}, a wanted card's cap rises by this share of the
         * free Aquas above it, divided by the endgame fade ({@link Currency#fade}), up to {@code maxBidRich}; never above the free purse.
         */
        public double richBidShare = 0.25;
        public int maxBidRich = 8;
    }

    public static final class Hazard {
        public double maxPWithoutFinao = 0.0;
    }

    public static final class Hand {
        /** Patent cards at most in the Hand before a yellow Event Roll (Budget Cuts): a research filter and a soft invariant. */
        public int maxCardsYellowEven = 1;
        /**
         * Budget Cuts (K2f, one Hand card of our choice) take a card outside our plans first: not a card of the ship a rocket goal pursues, of
         * the factory kit, of the Home Bernal's kit, nor - with the Home Bernal anchored and a Factory of ours - one our GW needs; the least
         * valued among the rest (the user's rule, 2026-11-18).
         */
        public boolean cutsKeepPlanned = false;
    }

    public static final class HandHygiene {
        /** The own importance of room in the Hand while the academia limit (I2a) bars research. */
        public double priority = 0.25;
        /** VP a hygiene boost scores per research the limit blocks, before its cost in Aquas. */
        public double boostBonus = 1.0;
        /** At most this many blocked researches count toward the bonus. */
        public int collectorsCounted = 2;
    }

    public static final class Landing {
        public int minBurnsReserve = 1;
    }

    public static final class Economy {
        public int reserveAquas = 1;
        public boolean sellSpareCards = true;
        /**
         * GT-09 (gw-to-tw; the user's rule of 2026-11-11: an advanced goal hard-blocks the sale of what it needs): no Black-Side sale of a
         * stack card some goal holds ({@code GoalContext.reservedUids}: the working GW's supports, the contract card). r5-s73047 P1 Y63: a
         * factory plan sold the Rocket's Black-Side Marangoni Flow for 5 Aquas - the radiator the Amat-catalyzed GW worked on - and FW-21
         * refused the plan. Off: the planner weighs the loss.
         */
        public boolean blackSaleKeepsHeld = false;
        /** Aquas a Hand card fetches on the Free Market (I3). */
        public int sellPrice = 3;
    }

    public static final class Politics {
        public boolean enabled = true;
        public int minFreeCubesForDelegate = 5;
        /** The politics goal's importance (0 = off: the out-of-turn table alone plays the Assembly). */
        public double priority = 0;
    }

    /** The factory network's site map (BOT-KONCEPCJA-3, section 4): the weights of {@code Site -> want}. */
    public static final class SiteMap {
        /** The want of a Site by its body (the name before the colon, lower case); 1 for the others. */
        public java.util.Map<String, Double> wType = java.util.Map.of("mars", 3.0, "ceres", 3.0, "vesta", 3.0);
        /** The want of a Site by its spectral type (the Factory it builds: C, S, M, V, D, H); 1 for the others. */
        public java.util.Map<String, Double> wSpec = java.util.Map.of("V", 2.0, "S", 2.0, "M", 0.5);
        /** The want of a far zone (Jupiter and beyond) with no good rocket; it grows to 1 with the rocket's net thrust. */
        public double wZone = 0.1;
        /** Per robonaut whose ISRU the Site's water reaches (x2 when it works); a Site it does not reach is divided by 1 + this. */
        public double wHydration = 0.5;
        /** With the Powersat privilege, an inner Site (Mercury, Venus, Earth). */
        public double wPowersat = 0.5;
        /** With a thruster of ours that can be pushed (the push symbol), a push Site, whose Factory gives the Powersat Ability (the user's rule of 2026-11-06). */
        public double wPushSite = 0.5;
        /** A rival's stack at or next to the Site divides the want by 1 + this. */
        public double wCompetition = 1.0;
    }

    /** Free a stuck ship (BOT-KONCEPCJA-3, section 9; layer 1, {@code goals.StuckShipGoal}). */
    public static final class StuckShip {
        /** Importance x the stack's stake while it is stuck. */
        public double priority = 1.0;
        /** Real Turns in a row a stack must already have been stuck before the goal acts (a transient reason waits). */
        public int confirmTurns = 1;
        /**
         * Shares of the stake per stage of the coarse distance: plan (a variant that keeps the stack), park (the stuck Rocket an
         * Outpost for its rescue), relief (the relief ship at the Outpost, or the water a Turn away), free.
         */
        public java.util.Map<String, Double> stageShare = stages("plan", 0.2, "park", 0.1, "relief", 0.2, "free", 0.5);
        /** The most FTs a relief ship brings to a stuck Rocket (the rescue, section 9 variant 1). */
        public int maxRescueFts = 12;
        /** Tanks the route search assumes the relief ship may load at the Bank. */
        public int maxReliefTanks = 24;

        public double stage(String stage) { return BotParams.stage(stageShare, stage, "stuckShip"); }
    }

    /** A Colony on each of our Factories (BOT-KONCEPCJA-3, layer 1). */
    public static final class Colonies {
        /** The goal is active in the last this many years (a Crew founding one is decommissioned). */
        public int years = 12;
        /** Importance, rising linearly to this on the last year. */
        public double priority = 4.0;
        /** Before the window, the share of {@code priority} while the Crew has nothing else to do (0: wait for the window). */
        public double idleShare = 0.5;
        /** Shares of a Colony's VP per stage of the coarse distance (atSite: a founder stands there, founded). */
        public java.util.Map<String, Double> stageShare = stages("atSite", 0.4, "founded", 0.6);
        /**
         * Change 189 (colonists-01): the Operations a Colonist's profession saves a year while it stays in play (2C1), for the keep value
         * a Colony founded with it must beat ({@code goals.ColonistUse#keepValue}): an Engineer per Factory of ours (its extra ET card),
         * a Miner (its extra Site refuel), an Industrialist (the next Factory's free industrialization), a Prospector (its free prospect).
         * The replacement exomigrated at the founding is worth the mean of the four.
         */
        public double engineerPerFactoryYear = 0.05;
        public double minerPerYear = 0.05;
        public double industrialistPerYear = 0.05;
        public double prospectorPerYear = 0.08;

        public double stage(String stage) { return BotParams.stage(stageShare, stage, "colonies"); }
    }

    /** "VP now" in the last years (WNIOSKI 17): colonies, delegates from free cubes, the Rocket figure. */
    public static final class Endgame {
        /** The goal is active in the last this many years. */
        public int years = 12;
        /** Importance, rising linearly to this on the last year. */
        public double priority = 4.0;
        /** From this many years left, Hand cards no goal values are sold, one a Turn, when the Operation is idle (Aquas for the last conversions). */
        public int conversionYears = 12;
    }

    /** The first-factory goal: a Factory of the type we need for ET production, or a refuel base. */
    public static final class FactoryNetwork {
        /** The front Sites of the site map whose hydration and landing the goal asks for (a robonaut, a ship). */
        public int targets = 2;
        /** VP-equivalent of each stage of the coarse distance (kit, money, atSite, claimed, built). */
        public java.util.Map<String, Double> stageValue = stages("kit", 1.5, "money", 0.5, "atSite", 2.0, "claimed", 1.0, "built", 1.0);
        /** VP-equivalent of a first Factory, the sum of {@code stageValue} ({@link Normalizer}: a value, not a weight). */
        public double value = 6.0;

        public double stage(String stage) { return BotParams.stage(stageValue, stage, "factoryNetwork"); }
        /** The next Factory's distance and importance against the one before it. */
        public double nextFactoryShare = 0.5;
        /** The importance while the Home Bernal goal is active, against the importance after it (the goal works from the start, low until then). */
        public double beforeHomeShare = 0.15;
        /** VP-equivalent of the Crew aboard the kit's ship: it repairs a Glitch, founds a Colony, lands on a heavy Site as a second engine. A small bonus, not a requirement. */
        public double crewBonus = 0.3;
        /** Change 186 (colonists-01): a Human Colonist of ours at the Bank rides with the factory kit (free industrialization or prospect, the Colony on the new Factory). */
        public boolean colonistRides = true;
        /** Change 226 (expansion-05): the planner's search prices the crewless kit ships too (off: only the real position, or a seat whose last real pricing chose one). */
        public boolean crewlessInSearch = false;
        /**
         * GT-03 (gw-to-tw, 2026-11-17; the user's rule of 2026-11-11: an advanced goal hard-blocks what it needs): the factory kit never takes a
         * generator or reactor of our working GW/TW's support chain - its missing support is researched instead. m1-s73047 P0 Y55-Y72: the kit
         * for Titan: Ontario Lacus (the D Site whose Colony promotes the seat's GW) took the In-core Thermionic and D-T Gun Fusion that work the
         * Mini-Mag Orion; FW-21 refused its plan 18 times ("leaves our Operational GW not Operational"), the Factory came in Y82. Off: the kit
         * weighs the GW's loss as a price (change 312).
         */
        public boolean kitKeepsGw = false;
        /** VP-equivalent a Site costs more with no way home from it (a Factory there refuels the ship; a Bust would strand it). */
        public double noWayHome = 0.5;
        /** Change 114: the share of the assessment's price (the cost to go to the Factory, capped at vp(value)) counted in the distance, in place of the refuel Turns; 0 = off. */
        public double priceShare = 1.0;
        /** Change 313 (expansion-19): the wanted type is the shared type plan's ({@code goals.TypePlan}); off = the rocket goal's own wish (change 296). */
        public boolean typePlan = true;
        /** Change 313 (the type plan, {@code goals.TypePlan}): per deck card whose Black-Side a type makes (they can still be bought). */
        public double planDeckWeight = 0.1;
        /** Change 313: per card of ours (Hand or map, not on its Black-Side) whose Black-Side a type makes. */
        public double planCardWeight = 0.25;
        /** Change 313: the type that makes our GW card (its Black-Side), while we lack that Factory. */
        public double planGwMaker = 3.0;
        /** Change 313: the type of our GW card's promotion dome, while we lack that Factory. */
        public double planGwDome = 1.5;
        /** Change 313: with no GW card of ours, per GW deck card a type makes. */
        public double planGwDeck = 0.3;
        /**
         * GT-19 (gw-to-tw): with no GW card of ours, VP added to type T when a GW deck card is made at T and promoted at T (Dense Plasma D/D,
         * VISTA and Spheromak H/H) or at a type of a Factory of ours - the GW and its TW from one new Factory; weighed by the Factory's ordinal
         * like the GW's other parts (planGwEarly / planGwLate). k3a-s95361: both seats' Factories C only to about Y50 ("no GW card of ours
         * (none in the deck a Factory of ours makes)"), the deck's GW term 0.1-1.2 against the other types' 5-15 - no GW all game for P1, a
         * GW made Y61 for P0. In k1 + k2, 7 of 8 Operational-GW seats without a TW had no Factory of the GW's dome. 0: off.
         */
        public double planGwPair = 0;
        /**
         * GT-19b (gw-to-tw): with no GW card of ours and no Factory of ours making any card of the GW deck (the GW project closed: "no GW
         * card of ours (none in the deck a Factory of ours makes)"), VP added to every type that makes one - weighed by the Factory's
         * ordinal like the GW's other parts; planGwPairYears applies. opening-tempo x2 (via the hub): x2-s65168 P1 (C C V) and x2-s93413
         * P0 (C C D V) with the project closed Y40-Y52, x2-s43147 P0 (C C C V) for years in the deck's cycle; k3a-s95361 both seats C only
         * to about Y50. 0: off.
         */
        public double planGwNeed = 0;
        /** GT-19: the least years left for {@code planGwPair} (the Factory, the GW made and Operational, the Colony and the promotion). */
        public int planGwPairYears = 30;
        /**
         * GT-11 (gw-to-tw; the user's order: the GW's dome Factory and its Colony planned from the GW on): VP added to the type of our GW's
         * promotion dome while the GW is in space and no Factory of ours is of that type - a term of its own beside planGwDome (which
         * planOrdinal weighs and a Hand GW shares). Round j1 (master 037f5220): 5 of 7 seats with an Operational GW never built a Factory of
         * its dome type, 54608 P1 built C, M, S after its Mini-Mag Orion (dome D) - Y71 "V 5.85, D 1.13 (site -5.0, gw 3.0)". 0: off.
         */
        public double planGwDomeOp = 0;
        /** GT-11: the least years left for {@code planGwDomeOp} (the Factory, its Colony and the promotion still fit). */
        public int planGwDomeOpYears = 14;
        /** Change 313: VP a type's plan loses with no easy Site of it ({@code x (1 - ease)}, the ease of its best Site). */
        public double planSiteCost = 10.0;
        /** Change 313: the plan's type changes only for a type that scores this much more (hysteresis). */
        public double planMargin = 1.0;
        /** SQ-02 (the user's order of 2026-11-13): the next Factory's importance x (1 + upgradePull per our card a Factory of the plan's type makes on its Black-Side), at most + upgradePullCap; 0: off. */
        public double upgradePull = 0, upgradePullCap = 1.0;
        /** SQ-02: the factory-up project (the Factory and its upgrades as one committed plan) applies from this many such cards. */
        public int upgradeMinCards = 2;
        /** SQ-03: the ship's Black-Side gain in the type plan x this (with goodRocket.qPerTurn: the horizon's flying Turns, ~13.5). */
        public double planShipGainScale = 1;
        /** FW-08 (the user's rule of thumb of 2026-11-13): the type plan's parts weighed by the Factory's ordinal (off: as before). */
        public boolean planOrdinal = false;
        /** FW-08: our first this-many Factories serve the Rocket's and the kit's upgrades; the later ones the Operational GW. */
        public int planUpgradeFactories = 1;
        /** FW-08: the GW's pull on those first Factories, and on the later ones; the upgrades' weight on the later ones. */
        public double planGwEarly = 0.3;
        public double planGwLate = 2.0;
        public double planUpgradeLate = 0.5;
        /** FW-09: the type plan's pull to the dome type of our second Bernal (a card of ours, no Factory of that type yet): its anchoring Factory. 0: off. */
        public double planDirtsideDome = 0;
        /** The goal is active while at least this many years are left. */
        public int minYearsLeft = 12;
        /** Change 179: in the last {@code minYearsLeft} years the next Factory is pursued while its Turns ahead (FactoryNetworkGoal.turnsAhead) fit in the years left, never with fewer than this. */
        public int minYearsFit = 3;
        public double priority = 6.0;
        /**
         * VP-equivalent a Site of the wanted spectral type is worth more than another (a bonus, not a condition: a Factory of any
         * type completes the goal).
         */
        public double wantedTypeBonus = 1.0;
        /**
         * In place of {@code wantedTypeBonus} when the wanted type is that of a Factory we lack whose Black-Sides of our cards better the ship by
         * {@code goodRocket.significantDrop} or more ({@code GoodRocketGoal.blackUpgradeType}, the user's rule of 2026-11-06: a strong pull); also for the
         * type the GW/TW path asks for (change 160: {@code factory-network[type=X, gw=yes]}, the Factory that makes the GW or the Colony that promotes it).
         */
        public double blackSideTypeBonus = 4.0;
        /**
         * The site map's pull to the type of a Factory we lack that makes the factory kit's robonaut or refinery on its Black-Side (the user's rule of
         * 2026-11-06: the kit is then made at that Factory, with no boost from home): want x (1 + this) per such card, the bonus doubled for a
         * Black-Side that needs no supports.
         */
        public double kitBlackTypeBonus = 2.0;
        /**
         * VP-equivalent of each special ability of a factory-kit card that only its Black-Side has ({@code FactoryKitGoal.ET_ABILITIES}: the Size
         * Roll modifier, reroll, Powersat on industrializing, scavenging, assay, arcology, mine revival, jellybots, MagBeam push), taken off the price
         * of the kit made at our Factory by ET production (change 99, the user's rule of 2026-11-08: small and equal for every ability for now).
         */
        public double etAbilityBonus = 0.2;
        /**
         * Change 160: VP-equivalent of one point of the factory kit's ISRU (lower is better) in the quality of a kit bettered by ET production at
         * the Factory where the Rocket stands ({@code FactoryKitGoal.etUpgrade}): a point is a sixth of a prospect's chance on most Sites.
         */
        public double kitIsruValue = 0.3;
        /** Change 160: VP-equivalent of one Mass point of the factory kit in the same quality (as {@code goodRocket.wMass} for the ship). */
        public double kitMassValue = 0.02;
        /**
         * Change 102 (the user's rule of 2026-11-08): VP a Site costs more when its Factory would duplicate a type we own, in full in the same zone,
         * falling linearly to none 3 zones away ({@code FactoryNetworkGoal.duplicatePenalty}); on top of the stock price's own fall.
         */
        public double duplicateTypePenalty = 3.0; // change 155 (the user, 2026-11-09): was 1.0
        /**
         * OT-16 (the user's rule of 2026-11-19: "a big penalty on a Factory of a type we own until we own Factories of 4 different types"):
         * VP a Site of a type we own costs, whatever the zone, while our Factories have fewer than {@link #fewTypes} types (0: off).
         */
        public double fewTypesPenalty = 0;
        /** OT-16: the number of different Factory types below which {@link #fewTypesPenalty} applies. */
        public int fewTypes = 4;
        /**
         * OT-18 (the hub's ask of 2026-11-19): while {@link #fewTypesPenalty} applies, a Site of a type we lack costs {@code (1 - p)} of it in
         * the rank ({@code p} its claim chance, 1 / tries), so it gains only {@code p x} the penalty over a type we own, and the plan to a type
         * we lack has its slack ({@code projects.commit.newTypeSlack} / {@code fewTypesSlack}) times its Site's claim chance. z1-s57778 P1
         * Y37-Y55: a V laser and two D comets at p 0.17 all Bust against Hygiea (C, Size 5), the Operational GW of Y48 lost.
         */
        public boolean fewTypesByChance = false;
        /**
         * OT-22: the kit aboard on a Site of a type we own while {@link #fewTypesPenalty} applies is prospected (or industrialized, our Claim)
         * there only when the Site rank would choose that Site - else the network's stage is the flight to the rank's Site. The "kit on a
         * Site" stages skipped the rank and its penalty: j4-s73278 P0 Y45 (C V owned), the kit on its way to Europa: Conamara chaos (S) stopped
         * at the flare shelter Churyumov-Gerasimenko (C), its free prospect (p 0.17) and the industrialization made C C V; and the plan to a
         * type we lack (OT-15, the type plan's S) found the same stop - "no plan to a type we lack within the horizon".
         */
        public boolean strayStopRanked = false;
        /** VP-equivalent of the prospect's value Q in the rank of a Site: {@code vp(prospectStake x (1 - Q))} ({@code goals.ProspectOdds}). */
        public double prospectStake = 2.0;
        /**
         * Change 218 (opening-02): the trips a Size Roll's miss costs in the rank of a Site: {@code turns(missTrips x (tries - 1) x the trip's Turns)}, a
         * Busted Site sends the kit to another one ({@code tries} = 1 / P(a Claim), at most 6).
         */
        public double missTrips = 1.0;
        /** Candidate Sites (best rank first) priced per ship. */
        public int candidates = 6;
        /** Tanks the route search assumes the kit's ship may load at the Bank (the money is counted separately); a kit is heavy. */
        public int maxFuelTanks = 24;
        /** VP-equivalent when no cube is free (a delegate or a Factory would have to go): unreachable for now. */
        public double cubePenalty = 1000;
        /** VP-equivalent per stage still ahead and per cube short of 3 free: the goal gets dearer as cubes run out. */
        public double cubePenaltyPerMissing = 0.1;
        /** Years a Site given up by a stuck goal stays out of the choice. */
        public int banTurns = 6;
    }

    /** Competition features (rivals' positions) as a light penalty in the distances. */
    public static final class Competition {
        /** Turns-equivalent for a target Site a rival's stack stands at or next to. */
        public double weight = 0.05;
    }

    /** Avoid the Solar Flare: before a red-season Event Roll, stacks in open space go to a shelter. */
    public static final class Flare {
        /** Cards with rad-hardness at least this are taken as safe (the flare shelter's veto and soft invariant). */
        public int safeRad = 6;
    }

    /** Money in the Bank: the Aquas goal, and what an Aqua is worth at a given free purse ({@link Currency}). */
    public static final class Aquas {
        /** The purse where the goal is done; high enough for the curve to count everywhere a purse gets to. */
        public int target = 100;
        public double priority = 1.0;
        /** Up to L free Aquas each is worth its full price, from H on only {@code floor} of it; before the Home Bernal is anchored. */
        public int lowBeforeHome = 8;
        public int highBeforeHome = 15;
        /** L and H once the Home Bernal is anchored (income is steady). */
        public int lowAfterHome = 3;
        public int highAfterHome = 12;
        public double floor = 0.05;
        /**
         * Aquas a spare Hand card (no goal values it) counts as: its sale price less the Turn of the sale (a Fundraise forgone)
         * with a margin, so that both the research that brings it and its sale beat a plain Fundraise.
         */
        public double spareCardValue = 1.5;
        /** The spare-card value counts for at most this many spare cards (no hoarding: one sale per Operation). */
        public int spareCardsValued = 4;
        /** The planner's never-wait rule forces a research only with at least this many Aquas. */
        public int reserveForResearch = 1;
        /** With a Home Bernal and more Aquas than this the money goes into a better rocket, not into more money (the user's rule, 2026-11-05). */
        public int richAbove = 15;
        /** Change 176: over the last this many years the free Aquas fade to {@code endShare} of their worth ({@link Currency#fade}); 0 = no fade. */
        public int fadeYears = 24;
        /** Change 176: the share of its worth a free Aqua keeps at the end of the game. */
        public double endShare = 0.1;

        public boolean rich(int aquas, boolean home) { return home && aquas > richAbove; }

        public int low(boolean home) { return home ? lowAfterHome : lowBeforeHome; }

        /** From here on the purse is full: no more research to sell, a research beats a Fundraise. */
        public int high(boolean home) { return home ? highAfterHome : highBeforeHome; }
    }

    /** A second Bernal anchored next to our Factories for their hydration (WNIOSKI 9). */
    /**
     * The Home Bernal upgraded into a Lab ({@link HomeLab}, off by default; HybridBot turns it on): unanchored (2B6, with free dirt Fuel),
     * flown on its own triangle to a Space next to a Colony of ours of its dome type, anchored there (its Dirtsides) and promoted (2A3b), then
     * either flown back and anchored in a Home Orbit (the promoted Home Bernal keeps its HOME Ability, 2B3i) or left as a Dirtside Bernal.
     * Values in VP: the start needs promoValue + colonistValue + max(return, stay) - the trip's cost >= minGain.
     */
    public static final class HomeLab {
        public boolean enabled = false;
        /** Start only with at least this many years left. */
        public int minYearsLeft = 14;
        /** The outbound (and the return) flight in at most this many Turns. */
        public int maxTripTurns = 6;
        /** VP of the promotion itself (the Lab, the promoted Ability). */
        public double promoValue = 6.0;
        /** VP of the promoted Bernal's second Colonist. */
        public double colonistValue = 1.5;
        /** VP lost per Turn without a Home Bernal (profit, faction privilege, HOME Ability). */
        public double turnCost = 0.8;
        /** VP per year left of a Home Bernal (its profit and privileges) against staying as a Dirtside Bernal. */
        public double homeYearValue = 0.15;
        /** VP per Aqua spent on the supports' boost. */
        public double aquaValue = 0.15;
        /** VP added to staying (positive: stays more often). */
        public double stayBias = 0.0;
        /** The least net gain in VP to start. */
        public double minGain = 0.0;
        /** The most Mass of other cards (not the Bernal, its supports, Crew or Colonists) the Home Bernal may hold to start. */
        public int maxExtraMass = 4;
        /** Turns without progress before the driver gives the Bernal back to the goals. */
        public int maxStuckTurns = 4;
        /** Penalty in VP per Radiation Belt roll risked on a route (the supports are fragile). */
        public double beltCost = 1.0;
        /** The Rocket may carry the Bernal as Cargo (2B1b), out and back; the Rocket is held by the trip meanwhile. */
        public boolean cargo = true;
        /** VP per Turn the Rocket is held by the trip (carrying the Bernal, or delivering its generator). */
        public double rocketTurnCost = 0.6;
        /** The return's generator may be ET-produced at the Bernal's Dirtside Factory straight into the Bernal Stack (2A7e). */
        public boolean etRepower = true;
        /** The return's generator may be boosted to LEO later and delivered by the Rocket. */
        public boolean deliver = true;
    }

    public static final class Dirtside {
        /** The goal is active while at least this many years are left. */
        public int minYearsLeft = 4;
        /** Years over which the importance falls to 0 as {@code yearsLeft} approaches {@code minYearsLeft}. */
        public int fadeYears = 20;
        public double priority = 3.0;
        /** VP-equivalent of each stage of the coarse distance (card, built, supported, aboard, atAnchorage, anchored, promoted): what the second Bernal scores. */
        public java.util.Map<String, Double> stageValue = stages("card", 0.5, "built", 1.1, "supported", 0.4, "aboard", 0.3, "atAnchorage", 0.7, "anchored", 2.0, "promoted", 1.5);
        /** VP-equivalent of the second Bernal, the sum of {@code stageValue} (the normalizer keeps it so; 6.5 with the Lab promotion, change 170). */
        public double value = 6.5;

        public double stage(String stage) { return BotParams.stage(stageValue, stage, "dirtside"); }

        /** Change 170: the importance's divisor, {@code value} without the Lab promotion's stage (5 by default, as before the promoted stage). */
        public double anchoringValue() { return Math.max(1e-9, value - stage("promoted")); }

        /**
         * DP-01 (dirtside-path, the user's order of 2026-11-17: the second Bernal built, anchored at a Factory of ours of its promotion's kind and
         * promoted): off - the goal as before. On: an anchorage is every Space a Factory of ours is Adjacent to (the glossary's Adjacent, as the
         * engine reads the Dirtsides: through lander burns, crash hazards and decorative points - before, only the Factory's own neighbours, 67 of
         * the 188 Sites and none of an Atmospheric dome); the Lab promotion is pursued in a Module 4 game played without promotion implants; the
         * goal wakes with {@link #pathMinFactories} Factories of ours; the card (the deck's top researched, or cycled) is the first step of
         * project {@code dirtside}.
         */
        public boolean pathEnabled = false;
        /** DP-01: the Factories of ours before the second Bernal's goal wakes (the user's order of goals: after the first Factories). */
        public int pathMinFactories = 2;
        /** DP-01: the years left under which the card is no longer researched or cycled for (no time left for the rest of the way). */
        public int pathCardYearsLeft = 18;
        /**
         * DP-01: our Turns the card step waits for an Operation the other plans leave unused or spend on a plain Fundraise, before it is
         * committed as project dirtside's own step (0: committed at once).
         */
        public int pathCardWait = 6;
        /** DP-01: the Bernal deck is cycled only while at least this share of the cards under its top promote at a Factory of ours. */
        public double pathCycleShare = 0.25;
        /**
         * DP-02 (its own switch, 0: off; needs {@code pathEnabled}): the site map's factor {@code 1 + pathSiteWant x share} for a Site of a
         * Bernal's dome with a free anchorage beside it, while no Factory of ours gives the Bernal deck a way ({@code share}: 1 for a Bernal
         * card of ours, else the share of the deck's Bernals of that dome). Never before our first Factory.
         */
        public double pathSiteWant = 0;
        /**
         * DP-02 (the user's rule of 2026-11-18): the window, in Turns of the price, within which a Bernal dome's Site gets its pull - only a
         * Site no more than this much dearer than the cheapest priced Site for the kit (negative: every Site, as before the rule).
         */
        public double pathSiteTurns = 3;
        /**
         * DP-03 (its own switch; needs {@code pathEnabled}): the way after the card is built from the goal's own asks, not searched for by
         * the greedy planner - the construction and the supports one step at a time as the card (beside the Turn's actions, or committed
         * after {@link #pathCardWait} Turns at the stage), then the carrier's trip to the anchoring as one committed plan
         * ({@code DirtsidePath.build}, {@link #pathTripTurns}); project {@code dirtside} ends with the anchoring (the Lab promotion is
         * project {@code dirtside-up}'s), and the supports the second Bernal lacks on its anchorage are researched by its own count of them
         * (replay a5-s16148: built Y52 / Y57, "no concrete plan to its end within 24 Turns" at every try, never anchored).
         */
        public boolean pathBuilt = false;
        /** DP-03: the Turns the second Bernal's trip (the Rocket to it, the loading, the flight, the anchoring) may take as one committed plan. */
        public int pathTripTurns = 10;
        /**
         * DP-04 (needs {@code pathEnabled} and {@code pathBuilt}): the carrier is looked for in the Rocket's cards and the Home Bernal's
         * together - the Crew, one thruster and at most three supports of either - and its cards go from the Home Bernal into the Rocket
         * standing with the second Bernal (rounds d4 / d5: nine seats read "no carrier in sight" for up to 29 Turns with such an engine
         * parked at their Home Bernal).
         */
        public boolean pathHomeCarrier = false;
        /**
         * DP-05 (needs {@code pathEnabled} and {@code pathBuilt}; 0 = off): after this many Turns of the second Bernal's way before the trip
         * (the card, the construction, the supports) with no Operation of its own, a committed {@code factory} or {@code factory-up} plan
         * is set aside for one Turn of the second Bernal's step and resumed after it while its rest still plays (round d6: seven second
         * Bernals built, none anchored - the supports waited up to 22 Turns, the Turn's Operation always went to a committed Factory plan).
         * The GW / TW projects, the ship's trip and a contract are never set aside.
         */
        public int pathSetAside = 0;
        /**
         * DP-06 (needs {@code pathEnabled} and {@code pathBuilt}): the way before the trip short of the Aquas for its paid step (the
         * construction, a support's boost - {@code DirtsideBernalGoal.aquasShort}) takes the Fundraise as its step (round d7: 64369 P0
         * read "no step" for 7 Turns with the generator's boost asked and 5 Aquas held).
         */
        public boolean pathFundraise = false;
        /**
         * DP-07 (needs {@code pathEnabled}; 0 = off): after this many Turns of the second Bernal's way before the trip (the card, the
         * construction, the supports) with no Operation of its own, its step takes the Operation of an action of the Turn that is not the
         * committed plan's own - the filler's or the free plan's choice (a deck cycled for a better thruster, a boost for the Hand's room) -
         * where the plan's rest still plays. An action for the GW / TW or the contract keeps its Operation. Round j5 (all hub flags):
         * 44217 P1 20 Turns at the card, the committed Factory plan waiting ("the plan waits") and its free Operation given to the filler.
         */
        public int pathFillerWait = 0;
        /**
         * The next Factory first: while the factory network's kit is made and paid for (stage 2 or later, no Aquas short), the second Bernal's
         * steps before its trip (the card, the construction, the supports) take no Operation - neither committed nor on a spare Operation.
         * Hand b14 s52024 P2 Y42-Y49: the D kit (W162's dome) ready to boost from Y46, the Operation spent every Turn on the Bernal deck's
         * cycle (four research + sell) for a card "a Factory of ours promotes" - the D Factory itself would have; no D Factory in 45 years, no TW.
         */
        public boolean factoryFirst = true;
    }

    /** Futures (1D): Epic Hazard Operations for the printed VP, nothing early, everything late. */
    public static final class FuturesP {
        public double priority = 2.0;
        /** The importance rises from 0 at this year to 1 when 12 years are left. */
        public int startYear = 25;
        /**
         * Q3 (docs/BOT-FUTURES-PLAN.md): Futures are planned for (a target, the pulls into other goals) only from this year (the user's
         * rule of 2026-12-20: not before year 50). A Future the engine reports ready is attempted outside the gates, as before.
         */
        public int fromYear = 50;
        /** The user's rule of 2026-12-20: Futures are planned for only with an Operational GW (or TW) of ours. */
        public boolean needsGw = true;
        /** Casus Belli Futures (Uplift, Secession...) are targets only with this on (a War of Independence; off until its effect is known). */
        public boolean casusBelli = false;
        /** The anchorage pull: hydration-equivalent added to an anchorage whose Dirtside gives a target Future its Lab, per 10 VP of the Future. */
        public double anchorageBonus = 6.0;
        /** The share of a target's Lab requirement still open once a Bernal with the right Dirtside is anchored (not promoted yet). */
        public double anchoredShare = 0.5;
    }

    /** The write-off of a stack that sees no route (goals.WriteOff): its Crew, and the bonus once a goal is stuck. */
    public static final class WriteOffP {
        /** VP-equivalent of Murder/Suicide of our own Crew (a Felony; it returns to the Bank, so a small minus). */
        public double felony = 0.2;
        /** VP-equivalent of a Crew stranded without a Felony to bring it home (the Crew being there is a small plus, not a big one: the user's rule). */
        public double strandedCrew = 0.5;
        /** Added to the score of a stuck goal's write-off macro-actions: this share of the stuck goal's importance (x VP). */
        public double stuckBonus = 0.0661;
    }

    /** The Glitch penalty every goal adds for a glitched stack it relies on. */
    public static final class Glitch {
        /** Turns-equivalent per glitched stack. */
        public double penalty = 1.0;
    }

    /** Glitch repair: a glitched stack with no Human of ours on its Space is visited by the Crew. */
    public static final class GlitchRepair {
        public double priority = 3.0;
    }

    /** The "bring the Crew home" goal. */
    public static final class CrewHome {
        public double priority = 2.0;
    }

    public static final class Terawatt {
        public String mode = "off";
    }

    public static final class Planner {
        /** The in-process route planner's search depth in Turns. */
        public int maxTurns = 6;
        /** The goal planner (BOT-KONCEPCJA-2, section 2): simulated Turns per plan. */
        public int horizon = 10;
        /** Keep executing the stored plan while its next Turn validates, instead of planning every Turn. */
        public boolean planMemory = true;
        /**
         * GT-10 (gw-to-tw, a sim-vs-real finding): the planner's simulation prices the Belt Rolls of the Rocket too. The risk record read
         * the moving stack by {@code MoveState.craft}, which is null for the Rocket: every Rocket flight through a Radiation Belt was planned at
         * no risk (m1-s73047: 200 of 206 Belt Rolls "no moving stack"). Off: as before. Not verified by games - it changes every seat's flights.
         */
        public boolean rocketBeltRisk = false;
        /** The goal the last executed Turn served gets this share of its own importance more on the first planned Turn (0 = off). */
        public double continuationBonus = 0.1323;
        /** Weight of the risk penalty: riskWeight x (drop of P(all rolls succeed)) x the stake. */
        public double riskWeight = 0.7;
        /** The Turns "nothing" costs while the Operation is free: {@code idleTurns x turns(1) x} the decision's largest importance. */
        public double idleTurns = 1;
        /** Real Turns without a change of a goal's distance and without its action before it counts as stuck. */
        public int stuckTurns = 3;
        /** A flight off the remembered route pays at least this many Turns (x the decision's largest importance), else the Turns of the trip it abandons. */
        public int routeSwitchTurns = 1;
        /** PlanPruning 1: a trial whose state is no better than an earlier Turn's of the plan scores −∞. */
        public boolean pruneRevisits = true;
        /** PlanPruning 2: a proposal that undoes a step of the plan (boost / take back, sell what it bought, fly back) is not tried. */
        public boolean skipUndo = true;
        /** PlanPruning 3: a trial dominated by the plan's start (no goal nearer, poorer, no resource grown) scores −∞. */
        public boolean pruneFromStart = false;
        /** Route cache by fuel bands: one search per band of fuel steps, the answer cut to the fuel asked (route searches were 77% of a plan's time). */
        public boolean routeFuelBands = true;
        /** A caller that reads one target asks for that target alone ({@code GoalContext.routesTo}): the search steered by it instead of a plain one. */
        public boolean routeTargets = true;
        /** The route caches of one bot (each seat has its own GoalContext) hold at most this many route-tree nodes together (about 300 bytes each; 0 = only the entry count bounds them). */
        public long routeCacheNodes = 1_500_000;
        /** Change 222 (sim-vs-real-06): a route answer that meets a season gate shut in the query's own years is searched again only when a caller reads an endpoint the gate touches ({@code Routes.lazy}). */
        public boolean lazyDepartures = true;
        /** Change 223 (sim-vs-real-07, EXP-05): an action that moves a stack standing in open space before a red Event Roll is credited with the flare it avoids ({@code GoalPlanner.FLARE_STANDING}). */
        public boolean flareStanding = true;
        /** Change 274 (sim-vs-real-09, EXP-01): a laser Operation is simulated with its expected Claims won and one risk, P(no Claim) ({@code Simulator.laserProspect}). */
        public boolean laserClaims = true;
        /** "A player never waits while they can buy cards": when "nothing" wins with the Operation free, take the best research instead. */
        public boolean neverWait = true;
        /** The never-wait rule takes no research scored below this share of the decision's largest importance (x VP). */
        public double neverWaitFloor = -0.0685;
        /** Candidate lines per decision of a planned Turn in the decision log (the best first, with every goal's contribution). */
        public int logCandidates = 3;
    }

    /** The progress watchdog ({@link ProgressWatch}, HUB-05): a seat that only buys water, Fundraises and sells gets a push toward progress. */
    public static final class Progress {
        /** Water Turns in a run without progress that arm the watch once a Turn buys no more water (the tank filled, the ship idle). */
        public int waterTurns = 3;
        /** A run of this many Turns without progress, two or more of them buying water, is a stall too (and this many water Turns alone). */
        public int stallTurns = 6;
        /** No watch in the last years: turning the position into VP is fine then. */
        public int minYearsLeft = 6;
        /** The push on the first stalled Turn, a share of the decision's largest importance; k stalled Turns get k times it. */
        public double bonus = 0.5;
        /** The push at most (the same unit). */
        public double bonusCap = 2.0;
        /** The share of the push for progress that leaves the watered stacks as they are. */
        public double otherShare = 0.5;
    }

    /**
     * Framework A (FW-01): projects with a cost of delay. The next Factory's ETA in Turns ({@code goals.NextFactory}) is priced in every
     * trial: {@code weight x imp(factory-network) x vp(factoryNetwork.value) / turnsPerFactory} per Turn its potential
     * ({@code ETA - turnsPerFactory x Factories}) drops.
     */
    /**
     * CT-01 (the user's rules of 2026-11-14): Module 4 contracts. A contract is bid on or opened only when the plan framework finds a plan that
     * fulfils it in time (the project {@code contract} planned on the position as if we had won it), or when its Aqua gain beats the default
     * risk ({@code loanMarginVp}); it is then fulfilled as the committed project {@code contract}. Value of the plan: the contract's VP +
     * {@code implantVp} per new implant kind (cybernetics icon not yet in the portfolio) + the When Fulfilling Aquas at the bot's price -
     * {@code defaultVp} x P(default) - the Turns the plan takes at the bot's price of a Turn.
     */
    public static final class ContractPlans {
        /** Off: the contract decisions as before (the route evaluator in rival auctions, no own auctions, no contract project). */
        public boolean enabled = false;
        /** The "contracts off" arm of the A/B: never bid on, nor open, a contract auction. */
        public boolean never = false;
        /** Open a contract auction after our own Fundraise when the top card of a deck we may choose is worth it. */
        public boolean open = true;
        /** The user's price of a default (VP). */
        public double defaultVp = 5;
        /** The user's price of each new implant kind (VP). */
        public double implantVp = 2;
        /** The plan's value (VP) must exceed this to bid on / open a contract (start strict). */
        public double minValueVp = 1.5;
        /** Without a plan: the Aqua gain in VP minus P(default) x defaultVp must exceed this (b). */
        public double loanMarginVp = 3;
        /** Years of slack over the plan's Turns in the bid (the bid in years = plan Turns + slack). */
        public int slackYears = 2;
        /** The most Turns a contract plan may take (the project's horizon). */
        public int horizon = 12;
        /** P(default) of a plan: base + this x the chance one of the plan's rolls fails (1 - prod(1 - pFail), its Hazards, belts, flares) + when the bid's slack is short (< slackYears). */
        public double pDefaultBase = 0.05;
        public double pDefaultPerHazard = 1.0;
        public double pDefaultShortSlack = 0.2;
        /** The contract goal's importance (its distance is in VP). */
        public double priority = 1.0;
        /** The contract project is tried before the other projects (a deadline). */
        public boolean first = true;
        /** CT-06: the Turns a contract trip from the Bank is guessed at while the Rocket is still on its way home. */
        public double tripTurnsGuess = 3;
        /** CT-04: after a Fundraise with no top card worth opening, the Proposal Review of one deck and its next card valued. */
        public boolean review = true;
        /** CT-05: a Fundraise only for a Proposal Review is offered when the deck's expected card is worth more than this (VP). */
        public double reviewMinVp = 1.0;
        /** CT-07: a Fundraise only for a review at most every this many years (seed 80920: 7 reviews in 30 years, no Factory by Y36). */
        public int reviewEveryYears = 4;
        /** A card found worth nothing is not planned again for this many years (each plan costs seconds). */
        public int revalueYears = 2;
        /** Implant Operations for the new implant kinds the portfolio allows (a Colonist of ours at our Anchored Bernal). */
        public boolean implants = true;
        /**
         * GT-01 (gw-to-tw): the VP a contract is worth more when it lifts Module 4's bar on our TW (4C7e) - a gold-side or an Exodus contract,
         * none completed yet, our GW in space (the user's rule: a working TW is worth at least 10 VP; the contract is one step of its way). 0: off.
         */
        public double twUnlockVp = 0;
        /** GT-01: the least years left for {@code twUnlockVp} to count - the contract, the promotion and the TW's use still fit (g1-s43769 P1 took Goldilocks Luna Terraform in Y74 and held it unfulfilled at the end). */
        public int twUnlockMinYears = 15;
        /**
         * GT-01: VP per Turn of the plan taken off a contract's value when it counts {@code twUnlockVp} - the Rocket's time, which the next
         * Factory waits for (r11-s43769 P0 Y55: a 10-Turn plan for Golden Apples of the Sun went ahead of the committed Factory plan at
         * 10.3 VP; the S Factory whose Colony promotes the GW came in Y71 instead of Y60). 0: only the plan's Turns at the usual price.
         */
        public double twTurnVp = 0;
        /**
         * GT-04 (gw-to-tw): where the plan search finds no contract plan, one is built from the contract itself for the Rocket we have
         * ({@code goals.ContractPlanBuilder}: every engine, the isotopes, tanks and refuels - the ship model of the other trips). Off: CT-01's
         * search alone (the Crew's Rocket on its strongest engine: no contract was planned after Y40 in rounds m1 and m2).
         */
        public boolean built = false;
        /** GT-04: the built plan only for a contract that lifts Module 4's bar on our TW ({@code twUnlockVp}): the game before a GW plays as without it. */
        public boolean builtTwOnly = true;
        /**
         * GT-05 (gw-to-tw): a contract offer worth at least this many VP takes this Turn's Operation for the Fundraise that opens its auction,
         * ahead of the committed project's step (which waits a Turn). r1-s73047 P0 Y48-Y59: the offers that unlock the TW (worth 10-15 VP)
         * stood four times while the committed gw, factory-up and ship-trip plans held every Operation. 0: off (the offer competes in free Turns only).
         */
        public double openFirstVp = 0;
        /**
         * GT-08 (gw-to-tw): while Module 4 bars our TW a Proposal Review worth at least this many VP takes the Turn's Operation like an offer
         * ({@code openFirstVp}), when no factory kit is aboard and the GW has its promotion place (our Factory or Colony on a Site of its dome). g1-s43769 P0 Y46-Y57: Golden Apples of the Sun on top of the only open deck
         * for ten years, the review offered every year at 2.2-3.3 VP and made twice - the committed plans held the Operation. 0: off.
         */
        public double reviewFirstVp = 0;
        /**
         * GT-06 (gw-to-tw): while Module 4 bars our TW, a gold-side card under a deck's top counts in the Proposal Review's expected value as
         * this share of {@code twUnlockVp} even when the route evaluator finds no way for it (the built plan may: about a fifth of the cards
         * for a GW Rocket with isotopes, the probe of m1-s73047 Y54). 0: off (the route evaluator alone: "0 of 9 cards routable now", no review).
         */
        public double reviewTwShare = 0;
        /** GT-06: the years between Fundraises only for a review while Module 4 bars our TW (0: {@code reviewEveryYears}). */
        public int reviewEveryYearsTw = 0;
    }

    /**
     * OT (opening-tempo, 2026-11-17). Rounds m1 + m2 of the merged master (24 seats): the Home Bernal anchored Y20 on average (Y10-Y35), the
     * first Factory Y37 (Y24-Y50). Where the years went (loop-games/opening-tempo/NOTES.md): a contract taken before the Home Bernal (10 seats:
     * its 15 tanks and boost against an advance of 8-9, the Home Y26 against Y18 without one); the Bernal waiting at LEO for a belt season that
     * never came (5-13 years with the tanks paid); after the anchoring the research Turns and the Aquas going to "a better rocket" and to
     * room-in-the-Hand boosts while the first kit lacked a card (6.8 Turns "missing", 1.9 of them a kit research); a deck with a useless top
     * never cycled (the ETA read the cycle as a loss); the first kit flown to the plan's type 5-6 Turns out or to a Size 3 Site.
     */
    public static final class Opening {
        /**
         * OT-01: the Home Bernal before a contract (Module 2 games) - none is bid on or opened before the anchoring, and one held then waits
         * for it (no boost of its card, no trip, no committed project): its boost and tanks are the Bernal's, the Crew stays for the belt.
         */
        public boolean contractAfterHome = false;
        /**
         * OT-01: with {@code contractAfterHome}, a contract may still be taken before the Home Bernal as a loan with a concrete plan: the Bernal's
         * bundle whole in the Hand and the advance paying for its boost and tanks; the contract is flown after the anchoring.
         */
        public boolean contractLoan = false;
        /** OT-01: no contract is bid on or opened before our first Factory either (one held is flown as ever). */
        public boolean contractAfterFactory = false;
        /**
         * OT-02 (opening-05's change 292, never merged): while the first factory kit waits at home (the Home Bernal anchored, no Factory of ours,
         * the network at stage 1-2) the rocket goals count this share of their importance and the network asks for no better rocket while a ship
         * at the Bank flies the kit. 1: off.
         */
        public double firstKitShare = 1.0;
        /** OT-03 (opening-05's change 293): while the first kit waits at home no card is boosted for room in the Hand when a spare card's sale makes it. */
        public boolean sellForRoom = false;
        /**
         * OT-04: the next Factory's ETA reads the Operations as they pay - a spare card sold for room is {@code saleAquas} of the kit's money, the
         * cycle of a useless top brings {@code researchCards} cards whose sales are counted before it (so the cycle is no loss), and the boosted
         * kit's tanks short of the purse are money Turns before its departure.
         */
        public boolean etaMoney = false;
        /** OT-04: the Aquas of a spare card's sale. */
        public int saleAquas = 3;
        /** OT-04: the cards a research to sell brings on average (the top and its bonus supports). */
        public double researchCards = 2;
        /** OT-05: the wanted type's bonus in the Site rank times this while we own no Factory (the first Factory goes to the near, sure Site). 1: off. */
        public double firstSiteTypeShare = 1.0;
        /**
         * OT-05: the first Factory's Size Roll in the Site rank - this many Turns x (1 - the claim chance) while we own no Factory, and the
         * committed Factory plan never leaves a sure Site for a Size Roll then. 0: off.
         */
        public double firstMissTurns = 0;
        /** OT-06: in the red season the Home Bernal's flight through a radiation belt waits for the season to turn when the Belt Roll takes a card less often then. */
        public boolean beltCalm = false;
        /**
         * OT-09: the next Factory's ETA counts a blocked income (the Hand at the academia limit, nothing spare, a Fundraise that pays less than
         * {@code projects.aquasPerOp}) at what it pays, so the boost of a part of the kit - room for a research to sell - is a gain.
         */
        public boolean kitInParts = false;
        /** OT-10: the next Factory's ETA counts the room before every research of a missing kit card (the Hand the research before it leaves). */
        public boolean etaRoom = false;
        /** OT-11: the next Factory's ETA reads the flight to a refuelling stop as a step (the way on from the stop is the estimate before and after it). */
        public boolean etaStop = false;
        /** OT-12: before the first Factory the kit is planned from the robonaut (refinery) on top of its deck too, when that takes fewer researches than the owned one's missing supports. */
        public boolean kitOtherTop = false;
        /** OT-08: the planned factory kit may leave out supports of ours it does not work with (the boost takes only the kit's cards). */
        public boolean kitSubset = false;
        /** OT-07: the type plan's type stands from the first kit card of ours (a robonaut or a refinery, the Home Bernal anchored) to the first Factory. */
        public boolean freezeType = false;
        /**
         * OT-13: before the first Factory a research right before a yellow Event Roll is not barred by {@code hand.maxCardsYellowEven}: Budget Cuts
         * take one Hand card of our choice, so with a card in the Hand (or a bonus support coming) the research leaves one card more after them.
         * The research to sell is not barred either (its spare is the card the cut takes).
         */
        public boolean cutsResearch = false;
        /**
         * OT-14: no Bernal boost before a bundle of it flies home (the Home Bernal's stage 3) - in stage 2 at the academia limit neither the
         * Bernal with all its cards nor with a part of them goes up: the room for the next research comes from the sale of its least needed card.
         */
        public boolean bundleFirst = false;
        /**
         * OT-17: the kit's flight to its Site holds its tanks and FINAO in the purse (a hard ask, as the flight after an unload does): no boost
         * leaves the next leg's FINAO short. w2/f7-s31844 P1 Y34: the plan's room-in-the-Hand boost in Y36 left 1 Aqua, the Y37 leg 72 -> Mars:
         * Arsia Mons caves was refused ("FINAO ... is not in the purse 1") and the plan flew the kit to Bennu (p 0.17, Bust Y39); the first
         * Factory came in Y55, where the Y37 flight (made from a dump of Y37) industrialized Arsia Mons the same Turn.
         */
        public boolean kitFinaoHold = false;
        /**
         * OT-19 (OPN-07): at stage -1 a support of the Hand goes into the Bernal at LEO only when the stack then reaches a free Home Orbit, while a
         * card of its deck does - else the deck is researched (change 124 for every deck, read by the way home, not by the thrust alone).
         * j3-s55997 P0 Y11: Photon Tether Rectenna boosted into Tourism Cycler + Rubbia ("net 1 empty, net 0 at weight class Tug with 8 tanks:
         * no free Home Orbit in reach"), written off Y15, rebuilt with it Y18, Solar Stirling Y22, anchored Y26.
         */
        public boolean homeSupportReaches = false;
        /**
         * OT-20: the Rocket a plan assembles at the Bank (and the network's kit ship) weighs an unused heatsink fountain on its heavy side -
         * its Therms are still counted after the first use (1, the user's rule of 2026-11-06), but the card flies heavy until a burn needs
         * its cooling. j3-s46365 P0 Y27: the kit with Li Heatsink Fountain (heavy Mass 3, light 2) read Dry Mass 7, the plan loaded 4 tanks
         * for the 8 fuel steps to Mars: north pole; the Rocket was Dry Mass 8 and held 7. In the plan's own rollout it stopped at #303
         * and turned to Hertha, then to Oljato (p 0.17, Bust Y33); the first Factory came in Y37 on Mars: Hellas Basin.
         */
        public boolean fountainDry = false;
        /**
         * OT-23: at stage -1 the research of the support the Bernal at LEO lacks, barred by the academia limit (4 patents in the Hand), asks for
         * the sale that opens it, and its price counts a Turn per card to sell - else the goal asked only for the barred research. j5-s89026 P1
         * Y8-Y30: the Bernal at LEO a generator short, the Hand 5 patents ("1 researches blocked"), Fundraise every Turn Y11-Y29, written off
         * Y30, rebuilt, anchored Y34; first Factory Y48.
         */
        public boolean leoRoomSale = false;
    }

    /**
     * IP (idle-plan session, 2026-11-18): catalogue of j1 + f1 (24 seats): 856 Turns with only a Fundraise, a sale, a research or nothing, 177 of
     * them with the factory kit complete in the Hand (stage 2), 52 with it ready to fly (stage 3). Each switch is one cause found in a replay.
     */
    public static final class Idle {
        /**
         * IP-01: the kit ship at the Bank counts the good rocket's kit whose Hand cards the factory kit boosts anyway (a reactor both share):
         * its thruster on the Home Bernal flies the kit once the kit is up. f1-s12230 P1 Y57-Y66: the kit complete, 21-41 Aquas, no Rocket,
         * Monatomic Plug Nozzle on the Home Bernal and Pebble Bed Fission (the kit's reactor) in the Hand - "no ship for the kit at the Bank",
         * the rocket kit's boost refused as sharing the factory kit's card; ten years of Fundraises.
         */
        public boolean kitShipShared = false;
        /**
         * IP-02: the next Factory's ETA of a kit made at our Factory ("make the kit at our Factory X, then ...") reads the Rocket's trip to X,
         * the ET productions and the way on from X ({@code NextFactory}), not the way home and a flight from the Bank. j1-s54608 P0 Y60-Y63:
         * the Rocket (net 15, 18 fuel) a Turn from home, our Factory at Uruk Sulcus, our Claim a Turn from it - ETA 16 (home 1, out 4,
         * refuels 7), the flight to the Factory read as a loss (eta:next-factory -0.135 against "nothing" -0.064), four years of sales.
         */
        public boolean etaMade = false;
        /**
         * IP-03: a Turn of the committed project plan with no action ("the plan waits") plans the project anew from there; the new plan is
         * taken when it reaches the end in fewer Turns than the rest of the old one. j1-s94417 P0 Y40-Y44: five waiting Turns before the kit's
         * flight to Vesta in Turn 10 of a factory-up plan, the free planner's flight there refused each Turn as undoing that Turn.
         */
        public boolean waitReplan = false;
        /**
         * IP-04: "no Site from here: the kit flies home" only on a way home the flight leaf flies ({@code RocketKit.landsSafely}, FW-06 for a
         * ship on its GW alone). j1-s53921 P0 Y48-Y80: the GW Rocket with the kit at Lysithea on its last 2 isotope steps read as coming home in
         * a Turn; the transport's flight found no route, the refuel at our iso Factory read as no gain, 32 idle years.
         */
        public boolean homeSafe = false;
        /**
         * IP-05 (GT-18, SU-01): the next Factory's ETA reads the Rocket's way home as the better of the route on the fuel aboard and the route
         * after refuels where it stands - not the first when there is one. k1-s82478 P0: on the empty tank at our Mercury Factory "1 refuel,
         * then 3"; after a water refuel "home in 6", so every refuel read as a loss and the Crew's GW Rocket stood there 44 years.
         */
        public boolean homeBest = false;
        /**
         * IP-06: "no Site from here: the kit flies home" priced as the way home plus the network's reading at the Bank with the kit aboard (and
         * its ETA likewise), the refuel where the Rocket stands priced beside it - the cheaper is the reading. j1-s53921 (replay on 41303652):
         * the GW Rocket promoted at our iso Factory with the kit aboard read the flat estimate, the flight home scored -0.22, 10 idle years.
         */
        public boolean homePriced = false;
        /**
         * IP-07 (SU-01, the dead Rocket on a Factory): the next Factory's ETA counts the write-off Turns of a stranded or dead Rocket that holds
         * the slot (the network prices them already) - read as 0, a write-off, an Outpost or a Colony that frees the Crew raised the ETA and
         * was not taken: s1-s85818 P1 Y25-Y38, j2-s63980 P0 Y55-Y66 (kit paid, dead Rocket at Lutetia, 33 idle Turns in j2).
         */
        public boolean etaStranded = false;
        /**
         * IP-09 (IP-B02): the ETA terms (eta:next-factory, eta:gw) read a stack that has flown this Turn and stands in open space before a red
         * Event Roll as the expected value over the Solar Flare ({@code GoalPlanner.flareExpected}), so a leg to a flare shelter is not priced
         * as pure delay (both ends of an action alike: an action that moves nothing changes nothing); and a committed project Turn that ends
         * such a stack exposed flies its flight's flare-shelter variant when the free planner scores that above it ({@code GoalBot.shelteredStep}).
         * j3-s63980-y66 P0 Y69: the exposed leg chosen over the shelter, CME 6 took the kit ship, no Factory by Y78; on: Radiation Belt #36,
         * the Factory Y74.
         */
        public boolean etaFlare = false;
        /**
         * IP-10: the crewless GW Rocket marooned on our Factory (no way home on any fuel, {@code StuckShipGoal.marooned}) whose GW has nothing
         * ET-produced there is stuck - change 136's wait for the GW's supports does not shield it, so the dead-Rocket write-off frees the slot
         * (the GW goal already reads that GW lost, change 165). j3-s46365 P1 Y51-Y78: net 12, 0 fuel on Titan: Kraken Mare, 27 idle years.
         */
        public boolean gwMarooned = false;
        /**
         * IP-11: the support chain of a GW in a stack away from the Bank ({@code SupportChainGoal}) counts a Hand support only on a Black-Side a
         * Factory of ours makes (a White-Side is boosted at the Bank only), and a missing support deck whose top does not help is read past it:
         * the first card at depth k that does is k cycles ({@code rocketCatalog.cycleTurns} each) more, the cycle asked HIGH. j4-s73278 P0
         * Y56-Y77: the Amat-catalyzed Fission-fusion made in the Rocket on Europa: Conamara chaos, the Hand's White Ti / K Heat Pipe "satisfied"
         * its radiator, nothing asked the radiator deck down to Li Heatsink Fountain (depth 7 -> 2), 20 idle years; Operational Y81.
         */
        public boolean gwChainReach = false;
    }

    public static final class Projects {
        /** Off: the planner as before. */
        public boolean enabled = false;
        /** The share of the cost of delay priced (1: a Turn of the next Factory is worth the network's value over turnsPerFactory). */
        public double weight = 1.0;
        /** The Turns a Factory takes: the scale of the cost of delay and the potential's step per Factory built. */
        public double turnsPerFactory = 12;
        /** The Aquas one Operation raises (a Fundraise 1, a spare card's sale about 3, a research to sell about 2 over two Operations). */
        public double aquasPerOp = 1.5;
        /** With the projects on, the share of hand-hygiene's boostBonus kept: room in the Hand for a kit research is priced by the next Factory's ETA. */
        public double hygieneShare = 1.0;
        /** FW-02: the GW thruster as a project ({@code goals.GwProject}), priced once its gate is open. */
        public Gw gw = new Gw();
        /** FW-07: committed project plans ({@code ProjectPlans}): a concrete action sequence to a project's end, followed Turn by Turn. */
        public Commit commit = new Commit();

        public static final class Commit {
            /** Off: no committed plans (needs {@code projects.enabled} as well). */
            public boolean enabled = false;
            /** The Turns a project plan may take: a project not done within them is no concrete plan. */
            public int horizon = 14;
            /** FW-09: the Turns the second Bernal's whole project (its construction to its promotion) may take. */
            public int horizonDirtside = 24;
            /** FW-10: a committed plan ends at its first dice step (a prospect) and is planned anew on the real roll. */
            public boolean toDice = true;
            /** FW-10: the Factory plan is chosen by its expected ETA among this many of the network's best Sites (1: the first plan as before). */
            public int riskSites = 3;
            /**
             * FW-18: a Factory plan of another type than the type plan's ({@link com.hf4all.game.bot.goals.TypePlan#target}) yields to a plan to
             * that type when its expected Turns are at most this many more (the type plan prices the ship's upgrades and the GW; -1: off).
             */
            public int typeSlack = 6;
            /**
             * GT-17 (gw-to-tw): Turns added to {@code typeSlack} when the type plan's type is our GW's dome (the card in space, on its Black-Side)
             * and no Factory of ours is of it yet - the Factory that brings the TW (worth 10 VP or more, the user's rule). dp0-s74226-y42 P0:
             * Levitated Dipole (dome S) Operational from Y42, the type plan S, "Karin C (S) E 23.0 vs Eichsfeldia (C) E 12.0: too far", the
             * near S Sites P1's; no S Factory, no TW. 0: off.
             */
            public int typeSlackGwDome = 0;
            /**
             * OT-15: a Factory plan to a type we own yields to a plan to any type we lack when its expected Turns are at most this many more
             * (after the type plan's own type found no plan or was too far; -1: off).
             */
            public int newTypeSlack = -1;
            /**
             * OT-15b: the Turns the plan to a type we lack may take (0: {@code horizon}). Rounds w1 x2 u1: of the duplicate plans OT-15 met, 38
             * notes "no plan to a type we lack within the horizon" against 21 taken.
             */
            public int newTypeHorizon = 0;
            /**
             * OT-16: the slack of OT-15 (and of the type plan's Site over a first plan to a type we own) while our Factories have fewer than
             * {@code factoryNetwork.fewTypes} types, when larger than newTypeSlack (-1: off).
             */
            public int fewTypesSlack = -1;
            /**
             * OT-21: in the expected-ETA choice the plan with no prospect (a sure Site) is not weighed against a first plan to a type we lack
             * when it builds a type of ours and our Factories have fewer than {@code factoryNetwork.fewTypes} types - the FW-10d rule (another
             * type is another plan) for the sure Site too. j4-s13736 P1 Y37: OT-15 took Lutetia (M, E 11.5) over Hygiea (C, our Claim, E 1.0),
             * then "by expected ETA, the plan with no prospect | Lutetia ... E 8.1 | (no prospect) ... E 1.0" built Hygiea: C C at Y37, C C C M.
             */
            public boolean etaKeepsNewType = false;
            /**
             * OT-21b: etaKeepsNewType keeps the plan to a type we lack only while its Claim chance is at least this. t3-s16635 P1 Y42: Karin C
             * (S, p 0.17) kept over the sure Eichsfeldia (C), Busted Y48, Eichsfeldia built Y51 all the same (j4 Y50) - on a Bust the
             * fallback is the same duplicate, later.
             */
            public double etaKeepsMinChance = 0.3;
            /** After a failed build, a project is tried again only after this many of our Turns. */
            public int retryTurns = 3;
            /** The rest of a committed Turn goes to the other goals when the plan's later Turns still validate after it. */
            public boolean filler = true;
            /** The projects tried, in this order (the first concrete one is committed). */
            /** SQ-03: Turns of expected ETA per type-plan point a Site's type is short of the plan's type (FW-10's Site choice); 0: off. */
            public double typeTurns = 0;
            public java.util.List<String> order = java.util.List.of("tw", "gw", "gw-op", "gw-made", "gw-card", "dirtside-up", "dirtside", "ship-trip", "factory-up", "factory");
            /** SQ-04: the Turns the ship-up project may take (the ET productions at the Factory where the Rocket stands). */
            public int horizonShipUp = 3;
            /** SQ-05: the Turns the ship-trip project may take (the flight to a Factory of ours elsewhere and the ET productions there). */
            public int horizonShipTrip = 8;
            /** SQ-05: the most Black-Side sets (the most gain first) the ship-trip builder tries for one that ends within the horizon. */
            public int shipTripTries = 4;
            /**
             * UG-05 (round u1, ported from claude/unified-goals): no project whose end the plan's Turns reach with no action at all (an end the
             * clock brings: u1-s80949 P0 Y66-Y78, 13 committed Fundraises of project gw while a prospected Site waited for its Factory;
             * m1-s73047 P0 Y68-Y78 ten all-fundraise gw plans). Off: as before.
             */
            public boolean idleGate = false;
        }

        public static final class Gw {
            /** Off: the GW project is not priced (needs {@code projects.enabled} as well). */
            public boolean enabled = false;
            /** The share of its cost of delay priced. */
            public double weight = 1.0;
            /** The ETA's ceiling, and what a step that closes the open gate reads as. */
            public double capTurns = 30;
            /** FW-23: the share of the GW card's Turns (research / deck cycle) a Factory holding the Rocket does not hide (its free Operations are not sure). */
            public double cardShare = 0.5;
            /** The Turns of use a working GW should still have before the end: the gate's time test and the slack's margin. */
            public int useTurns = 4;
            /** The VP a working GW brings per Turn it flies (faster flights, the goals after it). */
            public double flowVpPerTurn = 0.1;
            /** The VP at stake at the end; 0: {@code promotions.twValue}. */
            public double endValue = 0;
            /** The least slack (Turns to the end - ETA - useTurns) the end prize is spread over. */
            public double minSlack = 3;
            /** The user's rule of 2026-11-12: with the whole way to Operational seen, a Turn of the GW is worth at least this many Turns of the next Factory. */
            public double priorityFactor = 1.5;
            /** FW-05: the GW holds the Rocket ahead of the next Factory only while its ETA is at most this many Turns. */
            public double maxHoldTurns = 10;
            /**
             * GT-02 (gw-to-tw, 2026-11-17): the isotopes are the trip's fuel, not a state to keep. Project {@code gw} is done with the GW Operational
             * in the Rocket and isotopes aboard once the Rocket is away from our iso Factory (at the Factory: with the {@code isotopeTarget} FTs, as
             * before); it applies again only with the isotopes burnt out. m1-s73047 P0 Y53-Y68: project gw, first in the order, flew Bank -> Lutetia,
             * refuelled to 3 FTs, the flight home burnt a step, "not done" again - 14 isotope refuels, 95 committed Turns, no Factory in 30 years.
             * Off: done only with the target's FTs aboard.
             */
            public boolean tripFuel = false;
            /**
             * GT-01 (gw-to-tw, 2026-11-17): Module 4's bar on the TW (4C7e: a GW is promoted only once we completed a gold-side or an Exodus
             * contract) is read by the GW model, the tw project and the promotions - no TW path while it stands, the Rocket not held at the
             * promotion place. m2-s73784 P1 Y57-Y79: the Operational GW on our D Colony at Hektor, "ETA 1.0 Turns to an Operational TW" for 22
             * years, project tw "no concrete plan" nine times - the engine offered the promotion blocked. Off: the bar is not read.
             */
            public boolean twContract = false;
            /**
             * GT-07 (gw-to-tw): a flight of a built GW plan ends this Turn in a flare shelter when the flight leaf offers one (a red Event Roll
             * next, a card a flare takes aboard) - the builder took the leaf's first proposal, the plain leg. g1-s43769 P0 Y67: the contract's
             * Rocket ended the Turn on Hohmann #375, the Solar Flare of Y68 took both radiators of the Operational GW; the TW promoted in Y69
             * worked only from Y72. The built contract plan ({@code contractPlans.built}) always does. Off: the plain leg.
             */
            public boolean shelterFirst = false;
            /**
             * GT-12 (gw-to-tw): the tw project's plan is built from the GW model where the greedy search finds none - the promotion where
             * the engine offers it, the Colony on our bare dome Factory, the Rocket's trip to the place, then the Purple-Side's supports
             * (GwPlanBuilder.nextTw). j1-s53921 P0 (no contract bar): a Turn from its D Colony at Badenia for 18 years. Off: the search alone.
             */
            public boolean twBuilt = false;
            /**
             * GT-23 (gw-to-tw): a Crew with a glory chit founds no Colony (ColonyLeaf: a Tragedy), so the TW model counts its parade at the
             * Bank first, there and back (an estimate), and the built tw plan takes the Rocket to the Bank before the Colony.
             * g2-s18973 P0 Y55-Y81 (idle-plan): the Crew with the Jupiter chit on our Hyperion Factory, "ETA 1.0 Turns to an Operational TW
             * (found the Colony)" 20+ years, every tw plan "no concrete plan". Off: the Colony read as founded on arrival.
             */
            public boolean twParade = false;
            /**
             * GT-24 (gw-to-tw): the GW Rocket without the Crew marooned on our Factory (no way home on any fuel, after the refuels there:
             * StuckShipGoal.marooned) where nothing of its GW is made is stuck like any other Rocket (no change-136 wait), and the GW goal
             * holds none of its cards (its made, operational and isotopes stages are lost already, change 165): stuck-ship's write-off sends
             * them to the Hand, the Rocket slot is free and the GW is made again at its maker, the iso Factory. k7-s50028 P0 Y49-Y84: the
             * Operational Mini-Mag Orion flew the kit to Ganymede: Uruk Sulcus (V, no isotopes of ours) on its last isotopes, 35 years
             * "GW project closed: the Rocket is marooned", the kit in the Hand "no ship" - 8 seats of the last rounds 18-46 years so.
             * Off: the GW Rocket on our Factory waits there.
             */
            public boolean maroonedFree = false;
            /**
             * GT-14 (gw-to-tw): the mandatory isotope refuel (change 154) waits while the engine offers our GW's promotion where it stands
             * and the TW would not be dead there ({@code PromoteLeaf.promotable}): the promotion takes this Turn's Operation, the refuel the
             * next. nb-s94417-y48 P1: on its D Colony at Friederike with the promotion offered in Y48, three refuels (Y48-Y50) went first, the
             * promotion came in Y51. Off: the refuel first.
             */
            public boolean promoteFirst = false;
            /**
             * GT-13 (gw-to-tw, with {@code planner.rocketBeltRisk}): no project other than gw* / tw is committed when one of its rolls takes a
             * card our working GW / TW needs ({@code GwRocketGoal.lack}) with at least this probability - FW-21 read the plan on its best dice.
             * nbb-s94417-y48 P1 Y55: the factory plan's flight crossed Radiation Belt #95 in the red season on a net-1 engine (P(all succeed)
             * 0.000), the Belt Roll took the TW's generator Rankine MHD; the TW was not Operational Y56-Y62. 0: off.
             */
            public double beltGuard = 0;
            /**
             * GT-15 (gw-to-tw, with {@code beltGuard} and {@code planner.rocketBeltRisk}): the planner's trial of an action whose Belt Roll may
             * take what our Operational GW / TW needs (beltGuard's probability) is skipped, unless the action serves the GW (gw-rocket,
             * promotions) or a gw* / tw project's plan is being built - GT-13 alone refuses only the commit. bg2-s94417-y54 P1 Y54: GT-13 refused
             * the factory project, the plain plan flew the kit through Radiation Belt #93 anyway (P(all succeed) 0.111), the roll ablated the
             * GW's ETHER Charged Dust, not Operational Y55-Y56. Off: the commit only.
             */
            public boolean beltGuardPlan = false;
            /**
             * GT-15b (gw-to-tw, with {@code planner.rocketBeltRisk}): the planner prices a trial's Belt Rolls on what our Operational GW / TW
             * needs - this x P(one of them fails) x gw-rocket's importance x the rise of its distance with those cards gone (GoalPlanner.beltGwRisk).
             * beltGuardPlan's skip froze P1's Rocket at Kalpana Bernal for four years in bg3-s94417-y54 (every way out crosses Radiation Belt
             * #93); the price lets a flight whose gain outweighs the GW's stake go. 0: off.
             */
            public double beltStake = 0;
            /**
             * GT-16 (gw-to-tw): the GW card choice prefers one we make and promote (GwRocketGoal.madeAndDome: a Factory of ours or the kit
             * on its way to its Black-Side type, a Factory of ours on a Site of its dome) while the GW deck holds one and domeFirstYears or
             * more are left: a top we make but cannot promote is cycled past, such a Hand card sold. k1-s72261 P0 Y54: Factories C and S,
             * the kit flying to Kollaa (V), Amat-catalyzed Fission-fusion (S, dome D) researched off the top with Levitated Dipole (V, dome
             * S) in the deck - no D Factory ever, no TW. In k1 three of four Operational-GW seats got no TW, each without a Factory of the
             * GW's dome. Off: the first card we make.
             */
            public boolean domeFirst = false;
            /** GT-16: the least years left for {@code domeFirst} (the cycle, the GW made and Operational, the Colony and the promotion). */
            public int domeFirstYears = 30;
            /**
             * GT-20 (gw-to-tw): a Hand GW no Factory of ours makes is the cycle's card to sell while a Factory of ours already makes a card of the
             * GW deck (GwRocketGoal.gwReachable), even when the type plan heads for its type - the way GwProject reads it. k3a-s84234 P0 Y62-Y65:
             * our V Factories, Levitated Dipole (V) on top of the GW deck, the GW model "research Levitated Dipole first" (ETA 6-7) four years,
             * while Spheromak (H, the type plan's type) stayed in the Hand as the GW: its radiator researched, no Levitated research proposed;
             * the Dipole gone from the top in Y66, no GW all game. Off: the type plan's type keeps the card.
             */
            public boolean ownMakerFirst = false;
            /**
             * GT-21 (gw-to-tw, with {@code ownMakerFirst}): the Hand GW that holds the one GW slot (1A4) goes to the bottom of the GW deck as a
             * free action (G6, Discard; the Core rules' tip at I2a), not as a sale (I3, an Operation): the research in the same Turn, the GW
             * model counting no Operation for it. om5/om6-s84234-y60: the sale took a Turn of its own. Off: the sale.
             */
            public boolean freeDiscard = false;
            /**
             * GT-25 (gw-to-tw): the GW deck's cycle at its real price. A research of a GW brings its bonus supports (I2g: a generator, a reactor,
             * a radiator) and the academia limit (I2a) bars the next research at 4 patents - the miss and the supports leave by the free Discard
             * (G6), so the Hand's room for the cycle costs a Turn only for a card a goal holds; GwRocketGoal asks the free discard of a spare
             * card while the limit bars the GW research, the GW miss goes the same way (as freeDiscard), and the GW model's copies keep the
             * simulation's view (no peek at the card under a researched top: Sim.copy dropped g.sim, the sale branch read it face up).
             * k7-s87596 P1 Y49-Y61: "cycle the GW deck (research Spheromak ... to sell)" eta:gw -0.069 against fundraise -0.028 (the 2 bonus
             * supports in the Hand read as 2 sales, the card under read as a known miss), one research in 13 years, every free Operation a sale;
             * the Dense Plasma made Y67. Off: the room as sales, the copies without the view.
             */
            public boolean cycleRoom = false;
            /**
             * GT-28 (gw-to-tw): the GW model's operational stage counts the support chain - a support made or moved into the GW's stack where it
             * stands may need one of its own (a reactor that needs a radiator); the rest of the chain is priced from where its fixes are, so
             * making the first card reads as progress. j4-s73278 P0 Y56-Y78: Amat-catalyzed on our S Factory at Europa, the Hand's Lyman Alpha
             * Trap made there (Free Radical Hydrogen Trap, 1 Therm): "1 support, leg 0, ETA 3, full path" before, "ETA 6" after - the
             * production scored below a fundraise for 22 years, the GW Operational Y81. Off: the stack's own lack only.
             */
            public boolean chainSupports = false;
            /**
             * GT-22 (gw-to-tw; IP-B01 from idle-plan): the GW model runs the Turns before the card is ours (its research, the deck's cycle) and
             * the Turns of the way that need no card (a new Rocket's assembly, the flight to the maker) side by side - the larger counts, not
             * their sum (GwProject.overlap). j2-s63980 P0 Y55-Y66: the write-off of a dead Rocket parked on the maker read eta:gw -0.19..-0.49
             * every Turn while the deck was cycled. Off: the sum.
             */
            public boolean cardOverlap = false;
        }
    }

    /** The "better rocket" goal (WNIOSKI 7): one reusable ship, net thrust 9 or more, low fuel per Burn. */
    public static final class GoodRocket {
        /**
         * The Q model (goals.ShipQuality, the user's formula of 2026-11-13): the ship's quality as the cost of flying it over the next qHorizon years.
         * SQ-11 (2026-11-15): on by default with qPerTurn, qOneEngine and strongFuel 1 - the A/B on the bundled parameters (projects off), seeds
         * 59646 and 23113: 18 Factories against 16, 220 VP against 209, more Black-Sides on every seat, one Operational GW each.
         */
        public boolean qModel = true;
        /** Q: the years ahead it counts (to be tuned). */
        public int qHorizon = 18;
        /** SQ-04: Q's scale (after qPerTurn): 1 as the first test games; more weighs the ship against the next Factory's ETA. */
        public double qScale = 1.0;
        /** SQ-05: the most cards of one Black-Side set made at a Factory (the user's model of 2026-11-14: three from the Hand, two of the Rocket - one trip); was 3. */
        public int maxFlips = 5;
        /** SQ-06: the least a Black-Side set must be worth (VP over Q's horizon, the whole ship, less its extra ET Turns) to be made or flown to. */
        public double upgradeMinVp = 1.0;
        /**
         * SU-01 (ship-upgrades, 2026-11-17): a Black-Side set's worth also counts this share of the drop of the ship's single-engine shortfall
         * (the strong thrifty engine, {@code strongNet} / {@code strongFuel}) over the flying Turns left; 0 = off. Probe on f1 Y48/Y60: setWorth
         * read only Q (cruise + landing), which takes a 2/0 sail or a 1/0.3 grid plus the Crew's 13/8 for the landings as nearly ideal - no
         * Black-Side that makes one engine both strong and thrifty counted as an upgrade.
         */
        public double upSingleShare = 0;
        /**
         * SU-02: each card on its Black-Side in a ship cuts its cruise cost by this share (multiplicative, so never below 0): what Q does not see
         * of a Black-Side - its rad-hardness against belts, flares and Glitches, its lighter mass, the Black-Side-only abilities (the user's
         * target profile of 2026-11-14: many Black-Sides). 0 = off. Probe: Bubble Membrane -> Electrostatic Membrane, Cascade Photovoltaic ->
         * Buckyball C60 read a Q drop of 0.000.
         */
        public double upBlackShare = 0;
        /**
         * SU-02b: the Black-Side cut of the cruise cost (upBlackShare) only for a ship whose thriftiest engine has at least this net thrust; 0 = any.
         * Ablation on s1-s14040 (a3 vs a1, 2026-11-18): with upBlackShare alone the ship moved from Pulsed Inductive 3-4 / 1.0 to Electric Sail
         * 1 / 0 for its cruise, the next factory kit had no ship to fly on - 2 Factories instead of 4, no GW (the base: Operational Y63).
         */
        public int upBlackMinNet = 0;
        /**
         * SU-03: the rocket goals' fade follows the flying years an upgrade still serves (Q's flying Turns left over the horizon) whenever a
         * Black-Side set worth making waits at a Factory of ours, instead of the clock alone (0 at Y69 while 27 of 52 Factories came after Y48);
         * late in the game ({@code minYearsLeft}..{@code upMinYearsLeft}) the goals stay active for those sets only (no research, no catalog).
         */
        public boolean upFadeByUse = false;
        /** SU-03: with upFadeByUse, the rocket goals' Black-Side asks last until this many years are left. */
        public int upMinYearsLeft = 3;
        /**
         * SU-04: with the factory kit boosted and waiting on the map, a ship-trip to a Black-Side set at a Factory of ours elsewhere is still
         * planned when it ends within this many Turns (the kit waits that long); 0 = off (no trip while the kit waits). Probe f1-s48817 P1 Y60:
         * the Rocket at the Bank, 15 sets worth 7-17 VP at three C Factories, none a trip target - the kit waited for the Rocket.
         */
        public int upKitWaitTurns = 0;
        /**
         * SU-06: the least a Black-Side set at the Factory where the Rocket already stands must be worth (VP over Q's horizon) to be made there -
         * no trip, only the Operations; below 0 = off (upgradeMinVp, the threshold of a trip). Probe on the 37 f1 snapshots with the Rocket on
         * a Factory of ours: 10 had a set to make there, worth 0.2-0.9 VP, none made.
         */
        public double upHereMinVp = -1;
        /** SQ-07: Q by rule H2 - one engine for a whole move, a landing on another engine a Turn later (ShipQuality.turnH2); off: the old pair per Turn. */
        public boolean qOneEngine = true;
        /** Q: divided by the flying Turns of the horizon - the cost per flying Turn, on the scale of the other goals' distances. */
        public boolean qPerTurn = true;

        /**
         * SQ-11: these parameters with the ship rated the old way (no Q, strongFuel 2) - the scale CardSideValue's ratings (TypePlan's upgradeGain)
         * and the older goal tests were made on; the A/B that turned Q on kept CardSideValue on it.
         */
        public static BotParams legacyShip(BotParams p) {
            p.goodRocket.qModel = false;
            p.goodRocket.qPerTurn = false;
            p.goodRocket.qOneEngine = false;
            p.goodRocket.strongFuel = 2;
            return p;
        }
        /** Q: the share of the years the Rocket flies, from Y12 (the first cycle's end), and before it. */
        public double qFlyShare = 0.75, qFlyEarly = 0.5;
        /** Q: the burns a flying Turn wants at the start and at the end of the game (quadratic in between). */
        public double qBurnsStart = 3, qBurnsEnd = 11;
        /** Q: the share of flying Turns that end in a landing at the end of the game (1 at the start). */
        public double qLandEnd = 0.2;
        /** Q: the net thrust a landing needs: qLandNetStart to Y{qLandRiseYear}, then linearly to qLandNetEnd at the end. */
        public double qLandNetStart = 6, qLandNetEnd = 12;
        public int qLandRiseYear = 18;
        /** Q: VP per point of landing thrust short, per landing; VP per Turn; VP per Aqua; Aquas per water tank. */
        public double qLandWeight = 0.2, qTurn = 0.2, qAqua = 0.08, qTankAquas = 1;
        /** The goal is active while at least this many years are left. */
        public int minYearsLeft = 15;
        /** The net thrust a good ship has at the start of the game. */
        public int targetNet = 7;
        /** The net thrust a good ship has at the end of the game (the wanted net rises linearly with the year). */
        public int finalNet = 17;
        /** VP-equivalent per point of the strongest engine's net thrust short of the wanted net. */
        public double wNet = 0.2;
        /** VP-equivalent per fuel step a Burn of the thriftiest engine costs. */
        public double wFuel = 0.1;
        /** Fuel per Burn from which an engine is no thrifty one. */
        public int thriftyFuel = 4;
        /** VP-equivalent, on top of {@code wFuel}, per fuel step a Burn of the thriftiest engine costs above {@code thriftyFuel}. */
        public double wFuelOver = 0.1;
        /** VP-equivalent per point of the ship's Dry Mass. */
        public double wMass = 0.02;
        /** The importance of a thrifty engine for the way (cruise-engine). */
        public double cruisePriority = 1.5;
        /** The importance of a strong engine for the landing (lander-engine). */
        public double landerPriority = 1.5;
        /** Years over which the importance falls from 1 to 0 as {@code yearsLeft} approaches {@code minYearsLeft}. */
        public int fadeYears = 30;
        /** Mass assumed for a support no visible card provides. */
        public int assumedSupportMass = 2;
        /** Trips the cruise part prices the water of (0 = the water term is off). */
        public int tripsAhead = 1;
        /** Burns a trip is assumed to take. */
        public int assumedBurns = 3;
        /** Aquas a Turn of income yields: the water's Turns are its tanks over this. */
        public int incomePerTurn = 4;
        /** The target ship changes only for a candidate better by more than this (VP-equivalent). */
        public double switchMargin = 0.3;
        /** With the Powersat Ability, a ship whose thruster can be pushed (the push symbol) is better by this (VP-equivalent; the user's rule of 2026-11-06). */
        public double pushBonus = 0.15;
        /** A strong thrifty engine (strong-engine, the user's rule of 2026-11-05: net above 9, at most 2 fuel per Burn, by the fifth cycle): this net or more. */
        public int strongNet = 10;
        /** At most this fuel per Burn. */
        public double strongFuel = 1;
        /** VP-equivalent per point of net thrust the ship's best engine is short of {@code strongNet}. */
        public double wStrongNet = 0.2;
        /** VP-equivalent per fuel step that engine's Burn costs above {@code strongFuel}. */
        public double wStrongFuel = 0.4;
        /** The importance of the strong thrifty engine, once its year has come. */
        public double strongPriority = 1.0;
        /** The year by which the engine is wanted: the importance rises to its full value until then. */
        public int strongByYear = 48;
        /** The importance of fetching an upgrade bought for a Rocket that is elsewhere (rocket-pickup, the user's rule of 2026-11-05). */
        public double pickupPriority = 1.0;
        /** An upgrade worth this much distance of the whole ship counts in full; a smaller one in proportion. */
        public double pickupFullGain = 2;
        /** The rocket goals' importance times this while the purse is rich ({@link Aquas#rich}). */
        public double richFactor = 2;
        /**
         * Change 160: the Turns an ET-produced Black-Side target of the ship counts for the way to the Factory from elsewhere (before: always,
         * also with the Rocket standing there); at that Factory only its ET production counts, so leaving it with the Black-Sides unmade is a loss.
         */
        public double etTripTurns = 2;
        /** A research that lowers a rocket goal's distance by this much is worth discarding useless Hand cards for. */
        public double significantDrop = 0.5;
        /**
         * The distance of a kit (or a target) whose cards wait in the Hand, on top of the boost's Turn and Aquas: a card in the Hand is not a ship
         * that flies (change 86, seed 73 fix84 P0 Y30-Y60: Ablative Plate net 14 fuel 2 in the Hand, the boost scored 0.03-0.1 against the
         * factory kit's flights at 0.2-0.25, and every flight was the Crew's 8 fuel per Burn).
         */
        public double handStep = 0; // 0.8 cost Factories in the A/B of 2026-11-08 (seeds 73, 75, 77: 15 -> 11); off until tuned
        /** Useless Hand cards may be discarded for it above this many Aquas: one, and one more per {@code discardPerAquas} Aquas above it. */
        public int discardFromAquas = 5;
        public int discardPerAquas = 3;

        /** How many useless cards a purse of {@code aquas} may discard for such a research. */
        public int discards(int aquas) { return aquas <= discardFromAquas ? 0 : 1 + (aquas - discardFromAquas) / Math.max(1, discardPerAquas); }
    }

    /** The rocket catalog ({@code goals.RocketCatalog}, the user's rule of 2026-11-06): the ships the bot could build of every card it can reach, the whole of each deck in order. */
    public static final class Catalog {
        /** Cards under the top of a deck the search reaches (16: the whole decks, so the decks moving never call for a new search; the listing holds the whole deck). */
        public int maxDepth = 16;
        /** The cheapest providers of a missing support a chain tries. */
        public int options = 4;
        /** The partial chains kept per thruster, and the finished ones. */
        public int beam = 3;
        /** The ships whose engines are read on the real rules (the rest by their cards only). */
        public int exact = 40;
        /** The ranked ships each rocket goal takes as targets. */
        public int keep = 16;
        /** The best ships whose next card a goal asks for. */
        public int askShips = 3;
        /** Turns per card above the wanted one (researched to be sold: the deck cycled). */
        public int cycleTurns = 1;
        /** Turns to ET-produce a Black-Side at a Factory of ours (the Rocket fetched there). */
        public int etTurns = 3;
        /** Turns more when we hold only a Claim of the type (industrialized first). */
        public int industrializeTurns = 4;
        /** The temperature of the soft minimum over the ships: n equally good ships lower a rocket goal's distance by softness x ln(n + 1); 0 = the best ship alone. */
        public double softness = 0.3;
        /** A card whose ships lower a goal's distance by less than this is worth nothing to the catalog. */
        public double minDrop = 0.02;
        /** Change 209: the catalog asks for a deck top or a ship's next card only when its expected gain is at least this (a card's value / 10, a ship's gain): the 0.05-0.13 asks cost planner trials and Turns for no better ship. */
        public double askDrop = 0.15;
        /**
         * The chance of getting a card on top of its deck (change 206, the user's rule of 2026-11-10: a card not held is never planned as certain; a
         * rival may outbid the research or take it first). A ship counts its gain times the chance of every card it lacks.
         */
        public double pTop = 0.6;
        /** The chance more per card above a deck card (each researched to be sold first, and a rival may take it on the way). */
        public double pDeep = 0.8;
        /** The chance of a support a target ship names only by its deck (no card of it is known yet). */
        public double pGeneric = 0.4;
    }

    /** What a Rocket's route costs, in Turns ({@code goals.RoutePrice}). */
    public static final class RoutePriceWeights {
        /** Turns per Turn flown. */
        public double flightTurn = 0.5;
        /** Turns per point of the whole ship's mass, taken by a Belt Roll's loss. */
        public double riskMass = 1;
        /** Turns per black or purple card aboard, taken by a Belt Roll's loss. */
        public double riskRareCard = 6;
    }

    /** The goal DAG of version 3 (BOT-KONCEPCJA-3, sections 2 and 7). */
    /** The freighter goal (Module 1, layer 1): a Freighter working for our Factories. */
    public static final class Freighter {
        public double priority = 2.0;
        /** VP-equivalent of each stage (card: a freighter card owned, boosted: the Freighter Stack on the map, working: at a Factory of ours). */
        public java.util.Map<String, Double> stageValue = stages("card", 0.5, "boosted", 0.5, "working", 1.0);
        /** VP-equivalent of a working Freighter, the sum of {@code stageValue}. */
        public double value = 2.0;
        /**
         * SU-05 (ship-upgrades, 2026-11-17): no Freighter is researched or ET-produced with fewer years left than this; 0 = off. Round f1: 10
         * Freighters made (7 after Y64), none ever moved or scored - each took the Operation of an ET production a ship card could have had.
         */
        public int minYearsLeft = 0;

        public double stage(String stage) { return BotParams.stage(stageValue, stage, "freighter"); }
    }

    /** The Space Elevator goal (Module 1, 1B9): an elevator at a Factory of ours (its stock counts double, 1B9d). */
    public static final class Elevator {
        /** Importance per Factory of ours at an elevator end not built yet. */
        public double priority = 2.0;
    }

    /** The Powersat goal (Module 1): a solar-powered Rocket wants Factories where a Powersat beams. */
    public static final class Powersat {
        /** Importance x (1 / net thrust) of the solar-powered engine. */
        public double priority = 6.0;
        /** VP-equivalent of a Factory of ours in a Powersat zone (the goal's one stage). */
        public double value = 1.0;
    }

    /** The Claim tour goal (Module 2, change 103): a Prospector Colonist of ours prospects nearby Sites as its free action, a sail flies it for free. */
    public static final class ClaimTour {
        /** Importance = share x factoryNetwork.priority: below the Factory flights (the user's rule of 2026-11-08). */
        public double share = 0.15;
        /** VP-equivalent of one Claim of the tour (its token VP). */
        public double claimValue = 1.0;
        /** VP-equivalent of a sail aboard the Rocket while the tour is on (half with one in the Hand): the pull to research and boost one. */
        public double sailValue = 0.5;
        /** Claims of ours (Factories included) at which the tour stops. */
        public int maxClaims = 4;
        /** Turns out at most to a stop of the tour. */
        public int maxTurns = 4;
        /** Fuel steps the route search assumes the Rocket may load at the Bank for a tour (half of them out, half back). */
        public int bankFuelSteps = 6;
    }

    /** The GW rocket goal (Module 1): a GW thruster with its isotopes. */
    public static final class GwRocket {
        public double priority = 2.0;
        /** Isotope FTs the GW rocket wants. */
        public int isotopes = 4;
        /** Change 123: a GW card in the Hand with no Factory of ours that makes it is kept (worth its card stage) while this many years or more are left. */
        public int holdYears = 20;
        /** VP-equivalent of each stage (card: a GW thruster owned, made: ET produced into space, operational: its supports aboard (change 111), isotopes: isotope Fuel or FTs in its stack). */
        public java.util.Map<String, Double> stageValue = stages("card", 1.0, "made", 2.0, "operational", 2.0, "isotopes", 2.0);
        /** VP-equivalent of a GW rocket with its isotopes, the sum of {@code stageValue}. */
        public double value = 7.0;

        public double stage(String stage) { return BotParams.stage(stageValue, stage, "gwRocket"); }
    }

    /** The promotions goal (Module 1/2): a card of ours promoted to its Purple-Side. */
    public static final class Promotions {
        /** Importance per promotable card. */
        public double priority = 2.0;
        /** VP-equivalent of one promotion still open. */
        public double value = 1.0;
        /** VP-equivalent of a GW thruster's promotion to its TW Purple-Side still open (change 112: a strong thruster, and the Futures it opens). */
        public double twValue = 10.0; // change 257: a working TW, at least 10 VP (the user's rule of 2026-11-11)
    }

    /** The transport capability (BOT-KONCEPCJA-3, section 3): the factory kit's rendezvous with the Crew. */
    public static final class Transport {
        /** Real Turns a boosted kit may wait at the Bank with no flight planned before its cards are written off to the Hand. */
        public int maxWaitTurns = 3;
    }

    public static final class Dag {
        /**
         * The most the weighted boosts of one goal add together, as a share of its strongest source's importance (the saturation of
         * their sum): 1.25 = the old absolute cap of 15 over the median strongest parent (12.15) of the seed-7 game at fragment 7.
         */
        public double boostCap = 1.25;
        /** The share of the source's importance a boost of each strength carries. */
        public Strength strength = new Strength();
        /** Real Turns a parameterized goal instance survives without a boost. */
        public int instanceTtlTurns = 3;
        /** The strength of an edge by {@code "from->to"} (goal names), e.g. {@code "home-bernal->flight": "high"}. */
        public java.util.Map<String, String> edges = java.util.Map.of();
        /** The strength of an edge {@link #edges} does not name ("low", "mid" or "high"). */
        public String defaultStrength = "low";

        /** The strength of the edge {@code from -> to}. */
        public Boost.Strength strength(String from, String to) {
            String s = edges == null ? null : edges.get(from + "->" + to);
            return Boost.Strength.of(s != null ? s : defaultStrength);
        }
    }

    /** The weights of the boost strengths LOW, MID and HIGH. */
    public static final class Strength {
        public double low = 0.3, mid = 0.6, high = 1.0;
    }

    public static final class Goals {
        /** Macro-actions one goal may propose per decision (configuration, not tuned). */
        public int maxProposals = 3;
    }

    /** The bundled defaults. */
    public static BotParams defaults() {
        try (InputStream in = BotParams.class.getResourceAsStream(RESOURCE)) {
            if (in == null) throw new IllegalStateException("Missing " + RESOURCE);
            return parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Parameters from a JSON file of the same shape (missing keys keep their defaults). */
    public static BotParams load(Path file) {
        try {
            return parse(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Parameters from JSON, normalized ({@link Normalizer#normalize}: every weight group's invariant restored). */
    public static BotParams parse(String json) {
        BotParams p = Json.GSON.fromJson(json, BotParams.class);
        if (p == null) throw new IllegalStateException("Empty bot parameters.");
        return Normalizer.normalize(p);
    }

    /** May a tuning harness change the parameter at this dotted key ({@code "weights.turn"})? */
    public boolean isTunable(String dottedKey) { return notTunable == null || !notTunable.contains(dottedKey); }

    public String toJson() { return Json.GSON.toJson(this); }
}
