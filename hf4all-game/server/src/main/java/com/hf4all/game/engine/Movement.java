package com.hf4all.game.engine;

import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.data.Rules;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.Engine;
import com.hf4all.game.model.Fuel;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.MoveState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import com.hf4all.game.util.Fmt;
import com.hf4all.planner.api.EngineSpec;
import com.hf4all.planner.model.Fraction;
import com.hf4all.planner.model.Season;
import com.hf4all.planner.rules.MoveRules;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static com.hf4all.game.engine.RuleError.check;

/**
 * Spacecraft movement (H), one move per Spacecraft per Turn (ported from the former browser
 * engine): {@link #plan} previews a thrust triangle activation (H2, H3), {@link #start}
 * commits it, {@link #options} / {@link #step} move Space by Space (H4-H10)
 * and {@link #end} rounds fractional fuel up (H5b). {@link #evaluate} is pure:
 * it prices one route from a move state without touching the game.
 *
 * <p>The moving Spacecraft is a stack key (1A3, H1b): {@link #craftKey} reads it from the
 * {@link MoveState}, and the functions that run before a move exists take it as a
 * trailing argument (the Rocket when omitted). The Rocket moves with a thrust triangle; the Freighter
 * Stack (Module 1, 1B4) moves with its Freighter card: {@link #freighterPlan} / {@link #startFreighter}.
 *
 * <p>Fuel arithmetic uses the planner's exact {@link Fraction} (as the
 * planner's Pathfinder does for burn costs), so 1/3 or 1/10 fuel per burn and
 * half lander burns add up without rounding error.
 */
public final class Movement {

    private Movement() {}

    private static GameMap map() { return GameData.get().map; }
    private static Rules rules() { return GameData.get().rules; }
    private static Player me(GameState g) { return g.players.get(g.current); }
    private static Integer zoneSolar(String zone) { return rules().zone(zone).solar(); }
    /** Solar-Power modifier in the Neptune zone when pushed by a Powersat (H3c, J5d). */
    static final int NEPTUNE_PUSHED_SOLAR = -6;

    /* ------------------------------------------------------------- the moving craft */

    /** Stack key of the Rocket, the default moving Spacecraft. */
    static final String ROCKET = StateOps.ROCKET;
    /** Stack keys of the Spacecraft that can move, each once per Turn (1A3, H1b): the Rocket and the Freighter Stack (1B4). */
    static final List<String> CRAFT = List.of(ROCKET, FreighterStack.KEY, BernalStack.KALPANA, BernalStack.STANFORD);

    /** Is the move {@code m} (null = the Rocket's) a Freighter Stack's? */
    static boolean isFreighter(MoveState m) { return m != null && FreighterStack.KEY.equals(m.craft); }

    /** Is the move {@code m} the Module 4 desperation starship's (4D3)? */
    static boolean isStarship(MoveState m) { return m != null && Starship.KEY.equals(m.craft); }

    /** Is the move {@code m} a Mobile Factory cube's (Module 1, 1B6)? */
    static boolean isMobile(MoveState m) { return m != null && MobileFactory.isEntryKey(m.craft); }

    /** A Freighter Stack or a Mobile Factory: moves like the Freighter (1B4, 1B6). */
    static boolean isFreighterLike(MoveState m) { return isFreighter(m) || isMobile(m); }

    /** A Freighter Stack or a Mobile Factory moves with the Freighter card, never with a thrust triangle (1B4, 1B6). */
    private static void noThrustTriangle(String craftKey) {
        check(!FreighterStack.KEY.equals(craftKey) && !MobileFactory.isCubeKey(craftKey),
                "A Freighter Stack or Mobile Factory moves with the Freighter card, not a thrust triangle (1B4): use Move Freighter.");
    }

    /** Stack key of the Spacecraft a move is moving ({@code MoveState.craft}); null move or craft = the Rocket. */
    public static String craftKey(MoveState m) { return m != null && m.craft != null ? m.craft : ROCKET; }

    /** The moving Spacecraft's stack (null once it is gone). */
    public static Stack craftStack(Player p, MoveState m) { return p.stacks.get(craftKey(m)); }

    /** Whether stack {@code key} is a Spacecraft that can move (null = the Rocket); an Outpost or LEO is not (FW-01). */
    public static boolean isCraft(String key) { return key == null || CRAFT.contains(key) || MobileFactory.isCubeKey(key); }

    /** A craft-key argument as given by a caller: null = the Rocket; anything that cannot move is a rule error. */
    public static String resolveCraft(String key) {
        if (key == null) return ROCKET;
        check(CRAFT.contains(key) || MobileFactory.isCubeKey(key), "No such Spacecraft: " + key + ".");
        return key;
    }

    /** How messages call the Spacecraft on stack {@code key} ("Rocket"). */
    private static String craftName(String key) { return StateOps.STACK_NAME.getOrDefault(key, key); }

    /* ------------------------------------------------------------- planning */

    public static final class Part {
        public String label;
        public int value;
        public Part() {}
        public Part(String label, int value) { this.label = label; this.value = value; }
    }

    /** Activation preview of one thrust triangle (the JS plan() result). */
    public static final class Plan {
        public int idx;
        public String name;
        public String deck;
        public int base;
        public double fuelBase;
        public String grade;
        public boolean canAfterburn;
        public int abSteps;
        public boolean afterburn;
        public List<Part> parts = new ArrayList<>();
        public boolean ok = true;
        public String reason;
        public List<Integer> chain = new ArrayList<>();
        public Integer uid;
        public List<Cards.Slot> slots = new ArrayList<>();
        public List<String> chainNames = new ArrayList<>();
        public int thermsNeeded;
        public int thermsHave;
        public String weightClass;
        public boolean pushed;
        public int net;
        public double fuelCons;
        public double fuelMul;
        public int fuelAvail;
        public boolean gradeOk;
        public int burnLimit;
        public boolean coastOnly;
        public int pivots;
        /** The afterburn's net-thrust gain when it is not the MW +1 (a GW/TW thruster's "+X", 1C2); null otherwise. */
        public Integer afterburnGain;
        /** A TW thruster (promoted GW): may enter and exit Synodic Comets in any season (1C3b); set only when true. */
        public Boolean twSynodic;
        /** This is the Freighter Stack's move (1B4: no thruster, no Fuel); set only when true. */
        public Boolean freighter;
        /** Freighter only: the zone id an unpushed move may not go past (the card's solarLimit), else null. */
        public String zoneLimit;
        /** Freighter only: it lands and lifts off without factory-assist at Sites smaller than this (landBelow), else null. */
        public Integer landBelow;
        /** A Mobile Factory's plan (Module 1, 1B6): the cube's key ("mfc:&lt;site&gt;" or "mf:&lt;id&gt;"); null otherwise. */
        public String craft;
        /** The activated thruster as the planner's engine model (not sent to the client). */
        public transient EngineSpec engine;

        void fail(String why) { ok = false; if (reason == null) reason = why; }
    }

    /** Options of an activation: a negotiated push, the player's support chain (J1c). */
    public static final class PlanOpts {
        public boolean push;
        public Map<String, Integer> chain;
        /** Module 2 (2B4j): a Tourism Cycler owner designates this Spacecraft to forgo Belt Rolls in the Earth-zone Radiation Belts (the owner's permission if it is not the mover's own). */
        public boolean beltSkip;
    }

    /* Where the game and the planner apply a movement rule differently (planner.rules.MoveRules):
     * the game's calls, made against the rulebook. */
    /** H5e: no fixed thrust requirement on lander burns - only that the move can be completed. */
    static final boolean LANDER_BURN_THRUST_GATE = false;
    /** Crossing a one-way aerobrake path keeps the Bonus Burns. */
    static final boolean ONE_WAY_CLEARS_BONUS = false;
    /** H3a: an MW afterburn adds 1 to the net thrust (a GW/TW thruster adds its "+X", 1C2a). */
    static final int AFTERBURN_THRUST_GAIN = 1;

    /** The net-thrust gain of the thruster's afterburn: its printed "+X" (GW/TW, 1C2a) or the MW +1 (H3a). */
    static int afterburnGain(CardStats s) { return s.abGain() > 0 ? s.abGain() : AFTERBURN_THRUST_GAIN; }

    /** The net-thrust gain of the afterburn spent at the start of move {@code m}. */
    static int afterburnGain(MoveState m) { return m.afterburnGain != null ? m.afterburnGain : AFTERBURN_THRUST_GAIN; }

    /** The game's season name as the planner's {@link Season}. */
    static Season plannerSeason(String season) { return Season.valueOf(season.toUpperCase(java.util.Locale.ROOT)); }

    /** Every card in the Rocket with a thrust triangle, with its activation preview. */
    public static List<Plan> thrustOptions(GameState g, PlanOpts opts) { return thrustOptions(g, opts, ROCKET); }

    /** {@link #thrustOptions(GameState, PlanOpts)} for the Spacecraft on stack {@code craft} (null = the Rocket). */
    public static List<Plan> thrustOptions(GameState g, PlanOpts opts, String craft) {
        String ck = resolveCraft(craft);
        Player p = me(g);
        Stack r = p.stacks.get(ck);
        List<Plan> out = new ArrayList<>();
        if (r == null || ck.equals(FreighterStack.KEY) || MobileFactory.isCubeKey(ck)) return out; // the Freighter has no thrust triangle (1B4)
        Cards.Analysis an = Cards.analyze(r.cards, map().zoneOf(r.node));
        for (int i = 0; i < an.st.size(); i++) if (an.st.get(i).thrust != null) out.add(plan(g, i, false, opts, ck));
        return out;
    }

    public static Plan plan(GameState g, int idx, boolean afterburn, PlanOpts opts) { return plan(g, idx, afterburn, opts, ROCKET); }

    /** Activation preview of thrust triangle {@code idx} of the Spacecraft on stack {@code craft} (null = the Rocket). */
    public static Plan plan(GameState g, int idx, boolean afterburn, PlanOpts opts, String craft) {
        if (opts == null) opts = new PlanOpts();
        String ck = resolveCraft(craft);
        noThrustTriangle(ck);
        Player p = me(g);
        Stack r = p.stacks.get(ck);
        String zone = map().zoneOf(r.node);
        check(idx >= 0 && idx < r.cards.size(), "No card " + idx + " in your " + StateOps.STACK_NAME.getOrDefault(ck, ck) + " (it has " + r.cards.size() + ").");
        CardStats s0 = Cards.stats(r.cards.get(idx));
        check(s0.thrust != null, "Card " + idx + " (" + s0.name + ") has no thrust triangle: pick a thruster's index.");
        boolean pushed = s0.thrust != null && Boolean.TRUE.equals(s0.thrust.push) && (StateOps.hasPowersat(g, p) || opts.push);
        Cards.Analysis an = Cards.analyze(r.cards, zone, pushed);
        CardStats s = an.st.get(idx);
        com.hf4all.game.data.CardDb.Thrust t = s.thrust;
        Plan res = new Plan();
        res.idx = idx;
        res.name = s.name;
        res.deck = s.deck;
        res.base = t.t;
        res.fuelBase = t.f;
        res.grade = t.g;
        res.canAfterburn = t.ab != null && t.ab != 0;
        res.abSteps = t.ab != null ? t.ab : 0;
        res.afterburn = afterburn;
        res.uid = r.cards.get(idx).uid;
        boolean gw = Isotope.isGw(r.cards.get(idx));
        int gain = afterburnGain(s);
        if (res.canAfterburn && gain != AFTERBURN_THRUST_GAIN) res.afterburnGain = gain;
        if (gw && Promotion.isPromoted(r.cards.get(idx))) res.twSynodic = true;

        if (!an.supported[idx]) {
            String why = String.join("; ", an.reasons.get(idx));
            res.fail(why.isEmpty() ? "not Operational" : why);
        }
        Cards.ChainResult cs;
        if (an.supported[idx]) cs = Cards.chainSlots(an, idx, zoneSolar(zone), opts.chain);
        else { cs = new Cards.ChainResult(); cs.chain = new ArrayList<>(List.of(idx)); cs.slots = new ArrayList<>(); }
        List<Integer> chain = cs.chain;
        res.chain = chain;
        res.slots = cs.slots;
        for (Cards.Slot sl : cs.slots) {
            if (sl.invalid) {
                res.fail(an.st.get(sl.k).name + " cannot be supported by the chosen " + (sl.type.equals("gen") ? "generator" : "reactor") + " (J1c)");
                break;
            }
        }
        for (int j : chain) if (j != idx) res.chainNames.add(an.st.get(j).name);
        // PROJECT VALKYRIE: activating it decommissions the Colocated cards with Rad-Hard < 4; a Felony if Humans die (J1c).
        if (chain.stream().anyMatch(j -> an.st.get(j).ab("valkyrie")) && !StateOps.canFelony(g, p) && valkyrieKillsHumans(p, r.node)) {
            res.fail("Project Valkyrie would decommission a Human with Rad-Hard < 4: a Felony (needs the Felonious privilege or Anarchy)");
        }
        int thermsNeeded = Cards.chainTherms(an, chain);
        res.thermsNeeded = thermsNeeded;
        res.thermsHave = an.therms + (afterburn ? 1 : 0);
        if (an.supported[idx] && thermsNeeded > res.thermsHave) {
            res.fail("needs " + thermsNeeded + " therms of cooling (" + an.therms + " available" +
                    (res.canAfterburn && !afterburn && thermsNeeded == an.therms + 1 ? " - afterburn gives +1" : "") + ")");
        }
        Fuel tank = r.fuel != null ? r.fuel : FuelTrack.preview(Math.max(1, StateOps.cargoMass(p, ck)));
        int fuel = FuelTrack.fuelSteps(tank);
        if (tank.dry > FuelTrack.MAX_DRY_TO_MOVE) res.fail("Dry Mass " + tank.dry + " exceeds 23 (F2a)");

        int wetStep = tank.wet;
        res.parts.add(new Part("Base thrust (" + s.name + ")", t.t));
        int abGain = 0;
        if (afterburn) {
            if (!res.canAfterburn) res.fail("this thrust triangle cannot afterburn");
            else if (fuel < t.ab) res.fail("afterburn needs " + t.ab + " fuel steps");
            else if (!FuelTrack.gradeOk(t.g, tank.grade)) res.fail(Isotope.afterburnGradeNeeded(t.g));
            else { wetStep -= t.ab; abGain = gain; res.parts.add(new Part("Afterburn (" + t.ab + " fuel steps)", abGain)); }
        }
        FuelTrack.WeightClass wc = FuelTrack.weightClass(wetStep);
        res.weightClass = wc.name();
        res.parts.add(new Part("Weight class: " + wc.name() + " (Wet Mass " + FuelTrack.label(wetStep) + ")", wc.mod()));

        // J5d: modifiers count only for the thruster and the supports it needs (recursively),
        // not for supports needed only by a reactor or a radiator. A GW/TW thruster ignores them all (1C-a).
        java.util.Set<Integer> modded = gw ? java.util.Set.of(idx) : modifierMembers(an, idx, cs.slots);
        int solarCards = 0;
        for (int j : chain) {
            if (!modded.contains(j)) continue;
            CardStats c = an.st.get(j);
            if (c.isSolar() || (c.mod != null && Boolean.TRUE.equals(c.mod.solar))) solarCards++;
        }
        if (solarCards > 0 && Colonists.has(g, p, "ignoreSolar1")) solarCards--; // Sunburn League (M4): ignore the Solar-Power icon on 1 Colocated card
        boolean solar = solarCards > 0;
        // The solar modifier comes from the game's zones: none in the Neptune zone, where only a
        // Powersat push powers solar cards (N4a); Uranus' -5 is an ordinary modifier here.
        int solarMod = 0;
        if (solar) {
            Integer sm = zoneSolar(zone);
            if (sm == null && pushed) { solarMod = NEPTUNE_PUSHED_SOLAR; res.parts.add(new Part("Solar power (" + rules().zone(zone).name() + " zone, pushed by a Powersat)", solarMod)); }
            else if (sm == null) res.fail("Solar-Powered cards are not Operational in the Neptune zone");
            else { solarMod = sm; res.parts.add(new Part("Solar power (" + rules().zone(zone).name() + " zone)", sm)); }
        }
        int extra = 0;
        if (solar) { // Solar Cell Factory (2B4h): +1 / +2 net thrust for Spacecraft that use Solar-Power
            int sc = BernalAbilities.solarThrust(g, p);
            if (sc > 0) { res.parts.add(new Part("Solar Cell Factory Bernal", sc)); extra += sc; }
        }
        if (pushed) {
            int beam = StateOps.hasPowersat(g, p) && Futures.has(g, p, "massBeam") ? 2 : 1; // Mass Beam Future: your Powersat adds +2
            res.parts.add(new Part("Beamed power push (Powersat" + (beam == 2 ? ", Mass Beam" : "") + ")", beam));
            extra += beam;
            if (s.ab("pushThrust")) { res.parts.add(new Part(s.name + " push bonus", s.abInt("pushThrust"))); extra += s.abInt("pushThrust"); }
        }
        double fuelMul = 1;
        for (int j : chain) {
            if (j == idx || !modded.contains(j)) continue;
            com.hf4all.game.data.CardDb.Mod m = an.st.get(j).mod;
            if (m == null) continue;
            if (m.thrust != null && m.thrust != 0) { res.parts.add(new Part("Support: " + an.st.get(j).name, m.thrust)); extra += m.thrust; }
            if (m.fuelMul != null && m.fuelMul != 0) fuelMul *= m.fuelMul;
        }
        res.pushed = pushed;
        // H3 with the planner's formula (base + weight class + solar), then afterburn, push and supports.
        res.net = MoveRules.netThrust(t.t, wc.mod(), solarMod) + abGain + extra;
        res.fuelCons = t.f * fuelMul;
        res.fuelMul = fuelMul;
        res.fuelAvail = fuel - (afterburn && res.canAfterburn ? t.ab : 0);
        res.gradeOk = FuelTrack.gradeOk(t.g, tank.grade) || res.fuelCons == 0;
        res.burnLimit = MoveRules.burnLimit(res.net);
        res.coastOnly = res.net < 1;
        res.pivots = (t.pivots != null ? t.pivots : 0) + (pushed && BernalAbilities.has(g, p, "powersatPivot") ? 1 : 0) + (gw ? Contracts.has(g, p, "gwPivot") : 0); // TW Stress Test: a GW/TW thruster gets a Bonus Pivot // Collimator Lab (2B4d): a push also gives a Bonus Pivot
        // The activated thruster as the planner's engine model.
        try {
            Fraction perBurn = Fractions.of(res.fuelCons);
            res.engine = new EngineSpec(t.t, perBurn.numerator(), perBurn.denominator(), solar, res.pivots,
                    res.canAfterburn ? res.abSteps : 0, res.canAfterburn ? gain : 0,
                    Boolean.TRUE.equals(s.magSail), Boolean.TRUE.equals(s.sail));
        } catch (IllegalArgumentException e) {
            res.fail(e.getMessage());
        }
        if (StateOps.hasMoved(g, ck)) res.fail("your " + craftName(ck) + " already moved this turn (H1b)");
        if (BernalStack.isKey(ck) && BernalStack.isAnchored(p.stacks.get(ck))) res.fail("an Anchored Bernal cannot move: unanchor it first (2B6)");
        if (BernalStack.isKey(ck) && g.turn.bernal != null && !g.turn.bernal.equals(ck)) res.fail("only one Bernal Stack may be used per Turn (2B2d)");
        CardInst movedCard = StateOps.alreadyMovedCard(g, r.cards);
        if (movedCard != null) res.fail(Cards.stats(movedCard).name + " already moved this turn in another Spacecraft (H1b)");
        return res;
    }

    /* ------------------------------------------------------------- the Freighter Stack's move (1B4) */

    /** Net thrust of a Freighter Stack before a push and abilities, and its base thrust for the Solar Oberth (1B4c). */
    static final int FREIGHTER_BASE_THRUST = 1;

    /**
     * The numbers of a Freighter Stack move (1B4): no thruster and no Fuel (Section H's fuel rules are not used).
     * Net thrust 1, 2 if pushed by a Powersat (the player's own, or a negotiated push in {@code opts}),
     * plus the Freighter card's abilities: {@code factoryThrust} when the move starts on a Factory,
     * {@code beltStartThrust} when it starts on a radiation belt. Weight classes, solar modifiers and
     * movement-modifying supports (J5d) do not apply. Burn limit = net thrust; Bonus Pivots = the card's.
     * Not ok (with a reason) when there is no Freighter Stack or it already moved. {@code idx} is -1.
     */
    public static Plan freighterPlan(GameState g, PlanOpts opts) { return freighterPlan(g, opts, FreighterStack.KEY); }

    /**
     * {@link #freighterPlan(GameState, PlanOpts)} for the craft {@code craft}: the Freighter Stack, or a Mobile Factory cube
     * (Module 1, 1B6: {@code "mfc:<site>"} for a Factory cube on its Claim, {@code "mf:<id>"} for one off a Claim), which
     * moves with the promoted Freighter card's numbers. {@code Plan.craft} names the cube.
     */
    public static Plan freighterPlan(GameState g, PlanOpts opts, String craft) {
        if (opts == null) opts = new PlanOpts();
        String ck = craft == null ? FreighterStack.KEY : craft;
        boolean cube = MobileFactory.isCubeKey(ck);
        Player p = me(g);
        Stack r = cube ? null : p.stacks.freighter;
        Plan res = new Plan();
        res.idx = -1;
        res.deck = "freighter";
        res.freighter = true;
        if (cube) res.craft = ck;
        res.name = cube ? "Mobile Factory" : "Freighter Stack";
        res.base = FREIGHTER_BASE_THRUST;
        res.gradeOk = true;
        CardStats s;
        String node;
        if (cube) {
            CardInst pc = MobileFactory.promotedCard(p);
            MobileFactory.Cube c = pc == null || !StateOps.hasModule(g, "m1") ? null : MobileFactory.find(g, p, ck);
            if (pc == null || c == null) {
                res.fail(pc == null ? "Your cubes become Mobile Factories when your Freighter is promoted (1B6)." : "That is not one of your Mobile Factories.");
                return res;
            }
            s = Cards.stats(pc);
            res.name = "Mobile Factory (" + s.name + ")";
            res.uid = pc.uid;
            node = c.node;
            if (c.colony) res.fail("a cube under a Colony dome is permanent: it cannot move (G6b, 1B6d)");
        } else {
            int ci = r == null ? -1 : FreighterStack.indexOfCard(r.cards);
            if (ci < 0) {
                res.fail("You have no Freighter Stack.");
                return res;
            }
            CardInst card = r.cards.get(ci);
            s = Cards.stats(card);
            res.name = s.name;
            res.uid = card.uid;
            node = r.node;
        }
        res.pivots = s.freighterPivots();
        boolean pushed = StateOps.hasPowersat(g, p) || opts.push;
        res.pushed = pushed;
        res.parts.add(new Part((cube ? "Mobile Factory" : "Freighter Stack") + " net thrust (" + (cube ? "1B6" : "1B4c") + ")", FREIGHTER_BASE_THRUST));
        int net = FREIGHTER_BASE_THRUST;
        if (pushed) {
            int beam = StateOps.hasPowersat(g, p) && Futures.has(g, p, "massBeam") ? 2 : 1; // Mass Beam Future: your Powersat adds +2
            res.parts.add(new Part("Beamed power push (Powersat" + (beam == 2 ? ", Mass Beam" : "") + ")", beam));
            net += beam;
        }
        GameMap.Node here = map().node(node);
        Site site = g.sites.get(node);
        if (s.abInt("factoryThrust") > 0 && here.isSite() && site != null && site.factory) {
            res.parts.add(new Part(s.name + ": the move starts on a Factory", s.abInt("factoryThrust")));
            net += s.abInt("factoryThrust");
        }
        if (Futures.has(g, p, "freighterThrust1")) { // Warden Starshot (M4): Freighters and Mobile Factories get +1 thrust
            res.parts.add(new Part("Warden Starshot Future", 1));
            net += 1;
        }
        if (s.abInt("beltStartThrust") > 0 && here.t.equals("radhaz")) {
            res.parts.add(new Part(s.name + ": the move starts on a radiation belt", s.abInt("beltStartThrust")));
            net += s.abInt("beltStartThrust");
        }
        res.net = net;
        res.fuelCons = 0;
        res.fuelMul = 1;
        res.fuelAvail = 0;
        res.burnLimit = MoveRules.burnLimit(net);
        res.coastOnly = net < 1;
        String limit = s.abString("solarLimit");
        if (limit != null && !pushed) res.zoneLimit = limit;
        int lb = s.abInt("landBelow");
        if (lb > 0) res.landBelow = lb;
        res.engine = new EngineSpec(FREIGHTER_BASE_THRUST, 0, 1, false, res.pivots, 0, 0, false, false);
        if (cube) {
            if (StateOps.hasMoved(g, ck)) res.fail("that Mobile Factory already moved this turn (H1b)");
            return res;
        }
        if (StateOps.hasMoved(g, FreighterStack.KEY)) res.fail("your Freighter already moved this turn (H1b)");
        CardInst movedCard = StateOps.alreadyMovedCard(g, r.cards);
        if (movedCard != null) res.fail(Cards.stats(movedCard).name + " already moved this turn in another Spacecraft (H1b)");
        return res;
    }

    /**
     * Begin the Freighter Stack's move (1B4): the Freighter card is "activated" with no Fuel and no thrust triangle.
     * {@code opts.push}: a negotiated Powersat push (N4a); the player's own Powersat is used on its own.
     */
    public static void startFreighter(GameState g, PlanOpts opts) { startFreighterLike(g, opts, FreighterStack.KEY); }

    /**
     * Begin the move of a Mobile Factory cube (Module 1, 1B6): it moves like the Freighter with the promoted card's numbers.
     * {@code cube} is {@code "mfc:<site>"} (a Factory cube on its Claim: it becomes an entry now and abandons the Factory
     * with its first step away) or {@code "mf:<id>"}.
     */
    public static void startMobile(GameState g, String cube, PlanOpts opts) {
        check(MobileFactory.isCubeKey(cube), "Pick one of your Mobile Factories.");
        startFreighterLike(g, opts, cube);
    }

    private static void startFreighterLike(GameState g, PlanOpts opts, String craft) {
        check(g.move == null, "Already moving.");
        check(g.pending == null, "Resolve the pending decision first.");
        check(g.gameOver == null, "The game is over.");
        Player p = me(g);
        boolean cube = MobileFactory.isCubeKey(craft);
        Plan pl = freighterPlan(g, opts, craft);
        check(pl.ok, "Cannot move the " + (cube ? "Mobile Factory" : "Freighter Stack") + ": " + pl.reason + ".");
        String ck = cube ? MobileFactory.begin(g, p, craft) : FreighterStack.KEY;
        Stack r = p.stacks.get(ck);
        MoveState m = new MoveState();
        m.craft = ck;
        m.thrusterUid = pl.uid != null ? pl.uid : 0;
        m.name = pl.name;
        m.net = pl.net;
        m.base = pl.engine.baseThrust();
        m.fuelCons = 0;
        m.gradeOk = true;
        m.burnLimit = pl.burnLimit;
        m.bonusPivots = pl.engine.bonusPivots();
        m.fuelAvail = 0;
        m.node = r.node;
        m.start = r.node;
        m.path.add(r.node);
        m.coastOnly = pl.coastOnly;
        if (pl.pushed) m.pushed = true;
        g.move = m;
        GameEvents.flight(g, p, ck, pl.uid, pl.net, 0, false);
        Dice.log(g, p.name + " moves " + (cube ? "a " : "the Freighter Stack (") + pl.name + (cube ? "" : ")") + ": net thrust " + pl.net + (pl.pushed ? ", pushed by a Powersat" : "") +
                ", " + pl.burnLimit + " burn" + (pl.burnLimit == 1 ? "" : "s") + (pl.pivots > 0 ? ", " + pl.pivots + " Bonus Pivot" + (pl.pivots == 1 ? "" : "s") : "") + ", no Fuel (1B4).");
        g.diceLocked = false;
    }

    /**
     * Chain members whose movement modifiers apply (J5d): the activated card and, recursively,
     * the supports picked for it, except supports picked only for a reactor or a radiator.
     */
    static java.util.Set<Integer> modifierMembers(Cards.Analysis an, int idx, List<Cards.Slot> slots) {
        java.util.Set<Integer> out = new java.util.LinkedHashSet<>();
        out.add(idx);
        boolean grew = true;
        while (grew) {
            grew = false;
            for (Cards.Slot sl : slots) {
                if (sl.pick < 0 || !out.contains(sl.k)) continue;
                String deck = an.st.get(sl.k).deck;
                if ("reactor".equals(deck) || "radiator".equals(deck)) continue;
                if (out.add(sl.pick)) grew = true;
            }
        }
        return out;
    }

    public static void start(GameState g, int idx, boolean afterburn, PlanOpts opts) { start(g, idx, afterburn, opts, ROCKET); }

    /** Activate thrust triangle {@code idx} of the Spacecraft on stack {@code craft} (null = the Rocket) and begin its move (H2). */
    public static void start(GameState g, int idx, boolean afterburn, PlanOpts opts, String craft) {
        String ck = resolveCraft(craft);
        noThrustTriangle(ck);
        check(g.move == null, "Already moving.");
        check(g.pending == null, "Resolve the pending decision first.");
        Player p = me(g);
        Stack r = p.stacks.get(ck);
        check(r != null && !r.cards.isEmpty(), "You have no " + craftName(ck) + ".");
        check(idx >= 0 && idx < r.cards.size() && Cards.stats(r.cards.get(idx)).thrust != null, "That card has no thrust triangle.");
        Plan pl = plan(g, idx, afterburn, opts, ck);
        check(pl.ok, "Cannot activate " + pl.name + ": " + pl.reason + ".");
        if (r.fuel == null) r.fuel = FuelTrack.create(Math.max(1, StateOps.cargoMass(p, ck)));
        EngineSpec engine = pl.engine;
        int wetBefore = r.fuel.wet;
        if (afterburn) FuelTrack.burn(r.fuel, engine.afterburnFuelCost());
        // Heatsink fountains that had to provide cooling flip to light (Orientation c).
        if (pl.thermsNeeded != 0) Actions.useCooling(g, p, ck, pl.thermsNeeded, afterburn ? 1 : 0, pl.pushed);
        MoveState m = new MoveState();
        if (!ck.equals(ROCKET)) m.craft = ck; // stays null for the Rocket
        if (BernalStack.isKey(ck)) {
            g.turn.bernal = ck; // 2B2d: this Bernal Stack is the Turn's one
            BernalStack.forfeitOthers(g, p, ck); // house rule: the other Bernal Stacks are no longer the flying one
        }
        if (opts != null && opts.beltSkip) {
            check(BernalAbilities.has(g, p, "beltSkip") || BernalAbilities.hasOpponent(g, p, "beltSkip"), "No Tourism Cycler Home Bernal can designate this Spacecraft (2B4j).");
            m.beltSkip = true;
        }
        m.thrusterUid = pl.uid;
        for (int j : pl.chain) m.chainUids.add(r.cards.get(j).uid);
        m.name = pl.name;
        m.net = pl.net;
        m.base = engine.baseThrust();
        m.fuelCons = pl.fuelCons;
        m.grade = pl.grade;
        m.gradeOk = pl.gradeOk;
        m.burnLimit = pl.burnLimit;
        m.burnsUsed = 0;
        m.bonus = 0;
        m.bonusPivots = engine.bonusPivots();
        m.spent = 0;
        m.fuelAvail = pl.fuelAvail;
        m.afterburn = afterburn;
        if (afterburn && engine.afterburnThrustGain() != AFTERBURN_THRUST_GAIN) m.afterburnGain = engine.afterburnThrustGain();
        m.node = r.node;
        m.start = r.node;
        m.path.add(r.node);
        if (rocketplaneSite(g, r.node)) m.wetStart = wetBefore;
        m.coastOnly = pl.coastOnly;
        m.magSail = engine.magSail();
        m.sail = engine.decommissionsOnAerobrake();
        m.weightClass = pl.weightClass;
        // Only a negotiated push (N4a) is remembered; a Powersat of the player's own is re-checked.
        if (pl.pushed && opts != null && opts.push && !StateOps.hasPowersat(g, p)) m.pushed = true;
        g.move = m;
        GameEvents.flight(g, p, ck, m.thrusterUid, pl.net, pl.fuelCons, afterburn);
        Dice.log(g, p.name + " activates " + pl.name + (afterburn ? " with afterburn" : "") + ": net thrust " + pl.net +
                ", fuel " + Fmt.num(pl.fuelCons) + "/burn" + (pl.chainNames.isEmpty() ? "" : " (supports: " + String.join(", ", pl.chainNames) + ")") + ".");
        // Project Valkyrie: when activated, Colocated cards (all the player's stacks on the
        // craft's Space) with Rad-Hard < 4 are decommissioned.
        boolean valkyrie = false;
        for (int u : m.chainUids) {
            for (CardInst c : r.cards) if (c.uid != null && c.uid == u && Cards.stats(c).ab("valkyrie")) valkyrie = true;
        }
        if (valkyrie) {
            boolean humans = false;
            for (String k : StateOps.ownStackKeysAt(p, r.node)) {
                Stack s = p.stacks.get(k);
                for (int i = s.cards.size() - 1; i >= 0; i--) {
                    CardInst c = s.cards.get(i);
                    CardStats st = Cards.stats(c);
                    if (st.radOr0() < 4 && !st.ab("valkyrie")) {
                        if (c.crew != null) humans = true;
                        Actions.decommission(g, p.idx, k, i, Actions.Decom.of(true, false, "Project Valkyrie radiation"));
                    }
                }
            }
            if (humans) {
                g.turn.felony = true;
                Dice.log(g, "Felony: " + p.name + "'s Project Valkyrie kills Humans.", null, "bad");
            }
            StateOps.cleanupStacks(g, p);
            if (p.stacks.get(ck) == null) { g.move = null; StateOps.markMoved(g, ck); return; }
        }
        g.diceLocked = false;
    }

    /** Would PROJECT VALKYRIE decommission a Human (Rad-Hard < 4) in one of the player's stacks on the Space? */
    private static boolean valkyrieKillsHumans(Player p, String node) {
        for (String k : StateOps.ownStackKeysAt(p, node)) {
            for (CardInst c : p.stacks.get(k).cards) if (c.crew != null && Cards.stats(c).radOr0() < 4) return true;
        }
        return false;
    }

    /** Does the moving craft carry a Colonist that cannot enter aerobrake Hazards (Calypso 2 Seed Sail, 2C4)? */
    static boolean noAerobrake(GameState g, MoveState m) {
        Stack r = craftStack(me(g), m);
        if (r == null) return false;
        for (CardInst c : r.cards) if (c.crew == null && Cards.stats(c).ab("noAerobrake")) return true;
        return false;
    }

    /** Name of an Operational card that lets the moving craft enter aerobrakes safely, or null. */
    public static String aeroSafe(GameState g) { return aeroSafe(g, g.move); }

    /** {@link #aeroSafe(GameState)} for the craft moving in {@code m} (null = the Rocket). */
    static String aeroSafe(GameState g, MoveState m) {
        Stack r = craftStack(me(g), m);
        if (r == null) return null;
        if (isMobile(m)) return MobileFactory.abilityOn(g, me(g), "aeroSafe") ? MobileFactory.cardStats(me(g)).name : null;
        Cards.Analysis an = Cards.analyze(r.cards, map().zoneOf(r.node));
        for (int j = 0; j < an.st.size(); j++) if (an.st.get(j).ab("aeroSafe") && Cards.operational(an, j)) return an.st.get(j).name;
        return null;
    }

    public static boolean thrusterAlive(GameState g) {
        Stack r = craftStack(me(g), g.move);
        if (r == null) return false;
        if (isStarship(g.move)) return true; // the starship's Operational TW thruster is the one on the Bernal (4D3a); once launched it flies
        if (isMobile(g.move)) return MobileFactory.cardOperational(g, me(g)); // a Mobile Factory is as alive as the promoted card (1B6)
        // A Freighter Stack "fires" its Freighter card (1B4): alive while the card is in the stack and Operational.
        int i = isFreighter(g.move) ? FreighterStack.indexOfCard(r.cards) : thrusterIndex(r, g.move.thrusterUid);
        return i >= 0 && craftAnalysis(g).supported[i];
    }

    /** Is the activated thruster of move {@code m} a TW thruster (a promoted GW card, 1C3) still in its craft? */
    static boolean twActivated(GameState g, MoveState m) {
        Stack r = craftStack(me(g), m);
        if (r == null) return false;
        if (isStarship(m)) return true; // the starship is a TW craft (1C3b)
        int i = thrusterIndex(r, m.thrusterUid);
        return i >= 0 && Isotope.isGw(r.cards.get(i)) && Promotion.isPromoted(r.cards.get(i));
    }

    private static int thrusterIndex(Stack r, Integer uid) {
        for (int j = 0; j < r.cards.size(); j++) if (r.cards.get(j).uid != null && r.cards.get(j).uid.equals(uid)) return j;
        return -1;
    }

    /** The moving craft's support analysis: pushed if the move was, or if the activated thruster is pushable and the player has a Powersat. */
    static Cards.Analysis craftAnalysis(GameState g) {
        Player p = me(g);
        Stack r = craftStack(p, g.move);
        int i = thrusterIndex(r, g.move.thrusterUid);
        CardStats t = i >= 0 ? Cards.stats(r.cards.get(i)) : null;
        boolean pushed = Boolean.TRUE.equals(g.move.pushed) || (t != null && t.thrust != null && Boolean.TRUE.equals(t.thrust.push) && StateOps.hasPowersat(g, p))
                || (isFreighterLike(g.move) && StateOps.hasPowersat(g, p));
        return Cards.analyze(r.cards, map().zoneOf(r.node), pushed);
    }

    /* ------------------------------------------------------------- engines */

    /** A thrust triangle needing no generator or reactor: always available, nothing to build. */
    static boolean simpleEngine(CardStats s) {
        return s.thrust != null && s.reqList("gen").isEmpty() && s.reqList("reactor").isEmpty();
    }

    /**
     * An engine the current player can activate: one they built (id set) or a card
     * that needs no supports (simple). {@code chain} is the index-based support choice
     * for {@link #plan} / {@link #start}; {@code planAb} is the preview with afterburn.
     */
    public static final class EngineView {
        public String id;
        public String name;
        public int idx;
        public Map<String, Integer> chain;
        public boolean simple;
        public Plan plan;
        public Plan planAb;
    }

    record Resolved(int idx, Map<String, Integer> chain) {}

    private static int indexOfUid(Stack s, int uid) {
        for (int i = 0; i < s.cards.size(); i++) if (s.cards.get(i).uid != null && s.cards.get(i).uid == uid) return i;
        return -1;
    }

    /** The engine's thruster index and support choice in the stack, or null if one of its cards is gone. */
    static Resolved resolve(Stack r, Engine e) {
        int i = indexOfUid(r, e.thruster);
        if (i < 0) return null;
        Map<String, Integer> chain = new java.util.LinkedHashMap<>();
        for (Map.Entry<String, Integer> pk : e.picks.entrySet()) {
            int colon = pk.getKey().indexOf(':');
            int k = indexOfUid(r, Integer.parseInt(pk.getKey().substring(0, colon)));
            int j = indexOfUid(r, pk.getValue());
            if (k < 0 || j < 0) return null;
            chain.put(k + pk.getKey().substring(colon), j);
        }
        return new Resolved(i, chain);
    }

    /** The current player's engines: the always-available cards first, then the built ones. */
    public static List<EngineView> engines(GameState g) { return engines(g, ROCKET); }

    /** {@link #engines(GameState)} of the Spacecraft on stack {@code craft} (null = the Rocket). */
    public static List<EngineView> engines(GameState g, String craft) {
        String ck = resolveCraft(craft);
        List<EngineView> out = new ArrayList<>();
        Stack r = me(g).stacks.get(ck);
        if (r == null || ck.equals(FreighterStack.KEY) || MobileFactory.isCubeKey(ck)) return out; // the Freighter has no engines (1B4)
        for (int i = 0; i < r.cards.size(); i++) if (simpleEngine(Cards.stats(r.cards.get(i)))) out.add(engineView(g, ck, null, i, null));
        if (r.engines != null) {
            for (Engine e : r.engines) {
                Resolved rs = resolve(r, e);
                if (rs != null) out.add(engineView(g, ck, e.id, rs.idx(), rs.chain()));
            }
        }
        return out;
    }

    private static EngineView engineView(GameState g, String ck, String id, int idx, Map<String, Integer> chain) {
        PlanOpts o = new PlanOpts();
        o.chain = chain;
        EngineView v = new EngineView();
        v.id = id;
        v.idx = idx;
        v.chain = chain;
        v.simple = id == null;
        v.plan = plan(g, idx, false, o, ck);
        if (v.plan.canAfterburn) v.planAb = plan(g, idx, true, o, ck);
        v.name = v.plan.name + (v.plan.chainNames.isEmpty() ? "" : " + " + String.join(" + ", v.plan.chainNames));
        return v;
    }

    /**
     * Build an engine (J1c): the thrust-triangle card at {@code idx} with an explicit
     * support for every requirement of its chain ({@code choice}: "cardIdx:gen|reactor"
     * -> provider index). Returns its id.
     */
    public static String saveEngine(GameState g, int idx, Map<String, Integer> choice) { return saveEngine(g, idx, choice, ROCKET); }

    /** {@link #saveEngine(GameState, int, Map)} for the Spacecraft on stack {@code craft} (null = the Rocket). */
    public static String saveEngine(GameState g, int idx, Map<String, Integer> choice, String craft) {
        String ck = resolveCraft(craft);
        noThrustTriangle(ck);
        check(g.gameOver == null, "The game is over.");
        check(g.move == null, "Engines are built before a movement, not during it.");
        Stack r = me(g).stacks.get(ck);
        check(r != null, "You have no " + craftName(ck) + ".");
        check(idx >= 0 && idx < r.cards.size(), "No such card.");
        CardStats s = Cards.stats(r.cards.get(idx));
        check(s.thrust != null, "That card has no thrust triangle.");
        check(!simpleEngine(s), s.name + " needs no supports: it is always available.");
        String zone = map().zoneOf(r.node);
        Cards.Analysis an = Cards.analyze(r.cards, zone);
        Cards.ChainResult cs = Cards.chainSlots(an, idx, zoneSolar(zone), choice);
        Engine e = new Engine();
        e.thruster = uidOf(r, idx);
        for (Cards.Slot sl : cs.slots) {
            String what = (sl.type.equals("gen") ? "generator" : "reactor") + " for " + an.st.get(sl.k).name;
            check(!sl.options.isEmpty(), "No card in the " + craftName(ck) + " can be the " + what + ".");
            check(sl.chosen && !sl.invalid && sl.pick >= 0, "Choose the " + what + " (J1c).");
            e.picks.put(uidOf(r, sl.k) + sl.key.substring(sl.key.indexOf(':')), uidOf(r, sl.pick));
        }
        if (r.engines == null) r.engines = new ArrayList<>();
        for (Engine x : r.engines) check(!(x.thruster == e.thruster && x.picks.equals(e.picks)), "That engine is already built.");
        e.id = "E" + Operations.newUid(g);
        r.engines.add(e);
        return e.id;
    }

    private static int uidOf(Stack r, int i) {
        Integer u = r.cards.get(i).uid;
        check(u != null, "That card has no id.");
        return u;
    }

    public static void deleteEngine(GameState g, String id) { deleteEngine(g, id, ROCKET); }

    /** {@link #deleteEngine(GameState, String)} on the Spacecraft on stack {@code craft} (null = the Rocket). */
    public static void deleteEngine(GameState g, String id, String craft) {
        String ck = resolveCraft(craft);
        check(g.move == null, "Not during a movement.");
        Stack r = me(g).stacks.get(ck);
        check(r != null && r.engines != null && r.engines.removeIf(e -> e.id.equals(id)), "No such engine.");
        if (r.engines.isEmpty()) r.engines = null;
    }

    /** Activate a built engine (H2): its thruster with its saved support chain. */
    public static void startEngine(GameState g, String id, boolean afterburn, PlanOpts opts) { startEngine(g, id, afterburn, opts, ROCKET); }

    /** {@link #startEngine(GameState, String, boolean, PlanOpts)} of the Spacecraft on stack {@code craft} (null = the Rocket). */
    public static void startEngine(GameState g, String id, boolean afterburn, PlanOpts opts, String craft) {
        String ck = resolveCraft(craft);
        noThrustTriangle(ck);
        Stack r = me(g).stacks.get(ck);
        check(r != null, "You have no " + craftName(ck) + ".");
        Engine e = r.engines == null ? null : r.engines.stream().filter(x -> x.id.equals(id)).findFirst().orElse(null);
        check(e != null, "No such engine.");
        Resolved rs = resolve(r, e);
        check(rs != null, "A card of that engine is no longer in the " + craftName(ck) + ".");
        if (opts == null) opts = new PlanOpts();
        opts.chain = rs.chain();
        start(g, rs.idx(), afterburn, opts, ck);
    }

    /** Drop every built engine one of whose cards left its Spacecraft (after each command). */
    public static void pruneEngines(GameState g) {
        for (Player p : g.players) {
            for (String ck : CRAFT) {
                Stack r = p.stacks.get(ck);
                if (r == null || r.engines == null) continue;
                r.engines.removeIf(e -> resolve(r, e) == null);
                if (r.engines.isEmpty()) r.engines = null;
            }
        }
    }

    /* ------------------------------------------------------------- pricing */

    /** One priced move option (the JS evaluate() result). */
    public static final class MoveOption {
        public GameMap.Route route;
        public String to;
        public boolean legal = true;
        public String reason;
        public int burns;
        public int bonusUsed;
        public boolean pivotUsed;
        public boolean pivot;
        public double fuel;
        public List<String> flags = new ArrayList<>();
        public Boolean factoryLiftoff;
        /** A powered liftoff from a Site with a usable Factory: the step may choose factory-assist instead ({@code assist}, H6c). */
        public Boolean canAssist;
        /** Acetylene rocketplane liftoff (H6c): the water FTs it costs, else null. */
        public Integer rocketplane;
        public Boolean hazardRoll;
        public Integer factoryOwner;
        public StateOps.Check hijack;
        public Boolean factoryLanding;
        public Boolean aerobrake;
        public Boolean endsMove;
        public Boolean aeroBurn;
        public String hazard;
        /** Module 4: the Hazard can be entered free of FINAO by the tophat contract in the Stack (4B2e). */
        public Boolean tophat;
        /** Module 4: the Hazard is ignored once a Turn by an Ability (New Horizons): the Spacecraft has used it afterwards. */
        public Boolean ignoreOnce;
        public Boolean cantStop;
        public Boolean canContinue;
        public MoveState next;
        transient Fraction fuelF = Fraction.ZERO;

        MoveOption no(String why) {
            legal = false;
            if (reason == null) reason = why;
            return this;
        }
    }

    /** Mutable accumulators of one evaluation (the closure variables of the JS). */
    private static final class Acc {
        int bonus, bonusPivots, burnsUsed;
        Fraction spent;
    }

    /** Price moving along route `route` from move state `m`. Pure. */
    public static MoveOption evaluate(GameState g, MoveState m, GameMap.Route route, int depth) {
        Player p = me(g);
        GameMap.Node X = map().node(m.node), B = map().node(route.to);
        MoveOption o = new MoveOption();
        o.route = route;
        o.to = route.to;
        String season = StateOps.season(g);
        Season sea = plannerSeason(season);
        boolean alive = !Boolean.FALSE.equals(m.thrusterAlive);

        if (m.landed) return o.no("movement ended with the landing");
        if (isStarship(m) && (B.t.equals("site") || B.land > 0)) return o.no("a starship never lands (4D3d)");
        if (m.path.size() > 1 && MoveRules.isUTurn(m.prevFirst, route.first)) return o.no("no U-turn (H4e)");
        if (!MoveRules.venusOpen(B.planner, sea)) return o.no("Venus flyby only in season blue (H8c)");
        // A Rocket with an activated TW thruster may enter and exit Synodic Comets in any season (1C3b).
        boolean tw = twActivated(g, m);
        if (!tw && !MoveRules.seasonGateOpen(map().solar(), B.planner, sea)) return o.no("synodic comet: only in season " + map().synodic(route.to) + " (B7h)");
        if (!tw && !MoveRules.seasonGateOpen(map().solar(), X.planner, sea)) return o.no("cannot leave a synodic comet out of season " + map().synodic(m.node));

        // A Freighter Stack (1B4): the zone its card lets it reach without a push, and its landing rules.
        boolean fr = isFreighterLike(m);
        // The Freighter card whose numbers and Abilities the craft has: the Stack's own, or the promoted card for a Mobile Factory (1B6a).
        CardStats frCard = !fr ? null : isMobile(m) ? MobileFactory.cardStats(p) : FreighterStack.cardStats(craftStack(p, m));
        if (fr && !Boolean.TRUE.equals(m.pushed)) {
            String lim = frCard == null ? null : frCard.abString("solarLimit");
            if (lim != null && rules().zoneIndex(B.z) > rules().zoneIndex(lim)) {
                return o.no("solar-heated Freighter: without a Powersat push it may move out only as far as the " + rules().zone(lim).name() + " zone (1B4)");
            }
        }

        Acc a = new Acc();
        a.bonus = m.bonus;
        a.bonusPivots = m.bonusPivots;
        a.burnsUsed = m.burnsUsed;
        a.spent = Fractions.of(m.spent);
        Fraction fuelCons = Fractions.of(m.fuelCons);

        // Liftoff (H6): leaving a Site at the start of the move.
        if (X.t.equals("site") && m.path.size() == 1 && X.size > 0) {
            Site site = g.sites.get(X.id);
            if (fr) {
                String stuck = MobileFactory.cannotLiftOff(g, p, m, X.id); // 1B6d: Colonies are permanent
                if (stuck != null) return o.no(stuck);
            }
            // 1B6b: a Mobile Factory is its own Factory on a Claim that has none.
            boolean self = fr && MobileFactory.selfAssist(g, p, X.id) && (X.size <= 5 || (B.land > 0 && X.atmo));
            String frBasis = fr ? freighterPowered(m, X.size, frCard) : null;
            boolean landEq = X.size > 0 && m.net == X.size && Colonists.has(g, p, "landEqual"); // Bubbleopolis / Wisp (M4): Size = net thrust is enough
            // The player picks the liftoff method (H6): a Rocket able to lift off powered may still use the Factory, whose
            // factory-assist ignores the first Crash Hazard and lets Lofstrom / Tsiolkovsky treat lander burns as burns (H6c).
            boolean factoryHere = (site != null && site.factory) || self;
            boolean assist = factoryHere && !fr && m.assistWanted;
            if (!assist && landEq && frBasis == null && !MoveRules.poweredLanding(m.net, X.size)) {
                o.flags.add("Powered liftoff (thrust " + m.net + " = size " + X.size + ", Colonist ability)");
                if (factoryHere && !fr) o.canAssist = true;
            } else if (!assist && (fr ? frBasis != null : MoveRules.poweredLanding(m.net, X.size))) {
                o.flags.add(fr ? (isMobile(m) ? "Mobile Factory liftoff (" : "Freighter liftoff (") + frBasis + ")" : "Powered liftoff (thrust " + m.net + " > size " + X.size + ")");
                if (factoryHere && !fr) o.canAssist = true;
            } else if (factoryHere) {
                if (B.land > 0 && !BernalAbilities.has(g, p, "landerNormal") && !Contracts.landerNormalAt(g, p, X.id)) { // Lofstrom / GEO Lab (2B4f, 2B4i), Tsiolkovsky Elevator Lab (4B2f): lander burns are normal Burn Spaces for factory-assisted liftoffs
                    // High Gravity Limit, except the ACETYLENE ROCKETPLANE: from an Atmospheric Site,
                    // factory-assist may enter one lander burn for water FTs at the Site (H6c).
                    // Equatorial Launch Railway (4B2f): from any Factory of yours, at half cost (rounded up) from an Atmospheric Site.
                    boolean railway = site != null && site.factory && site.claim != null && site.claim == p.idx && Contracts.has(g, p, "rocketplane") > 0;
                    if (!X.atmo && !railway) return o.no("factory-assist cannot enter a lander burn (H6c); an acetylene rocketplane needs an Atmospheric Site");
                    int cost = rocketplaneCost(p, m);
                    if (railway && X.atmo) cost = (cost + 1) / 2;
                    int have = siteFts(p, X.id, craftKey(m));
                    if (have < cost) return o.no("an acetylene rocketplane needs " + cost + " FTs at the Site (2 x Wet Mass), you have " + have + " (H6c)");
                    o.rocketplane = cost;
                }
                o.factoryLiftoff = true;
                o.hazardRoll = !(site.colony || StateOps.hasPowersat(g, p));
                boolean ownFactory = site.factory;
                if (ownFactory) factoryUse(g, p, o, X.id, site, false);
                o.flags.add((o.rocketplane != null ? "Acetylene rocketplane liftoff (" + o.rocketplane + " FTs)" : ownFactory ? "Factory-assisted liftoff" : "Self-assisted liftoff (the Mobile Factory is its own Factory, 1B6b)") +
                        (o.hazardRoll ? " (Hazard Roll)" : "") + factoryUseFlag(g, o));
            } else return o.no(fr ? freighterNoPower("lifts off from", X.size, frCard) : "liftoff needs net thrust > " + X.size + " (H6a)");
        }

        // Direction change at a labelled Space (H4c/H4d).
        if (MoveRules.leavesOffLane(map().hasLabels(m.node), route.dep, m.inLab)) {
            if (MoveRules.isPivot(X.planner, m.inLab, route.dep)) {
                o.pivot = true;
                if (a.bonusPivots > 0) { a.bonusPivots--; o.pivotUsed = true; o.flags.add("Pivot (bonus pivot)"); }
                else {
                    int fromBonus = MoveRules.pivotBurnsFromBonus(a.bonus);
                    a.bonus -= fromBonus;
                    o.bonusUsed += fromBonus;
                    if (!pay(o, m, a, fuelCons, alive, MoveRules.PIVOT_BURNS - fromBonus, Fraction.ONE)) return o;
                    o.flags.add("Pivot: 2 burns");
                }
            }
        }

        // Entering the Space.
        if (B.t.equals("burn")) {
            if (!MoveRules.bonusPaysBurn(B.planner) && !(Boolean.TRUE.equals(o.factoryLiftoff) && (BernalAbilities.has(g, p, "landerNormal") || Contracts.landerNormalAt(g, p, X.id)) || Boolean.TRUE.equals(m.assisted))) {
                if (!MoveRules.landerBurnThrustOk(B.planner, m.net, LANDER_BURN_THRUST_GATE)) return o.no("lander burn needs thrust " + B.treq);
                // No fixed thrust requirement here: the planner's thrustRequired on lander burns
                // (Size + 1 of the Site below) would also forbid descending to an aerobrake path
                // (H8c: Venus lander burn, then aerobrake). H5e only asks that the move can be
                // completed, which the look-ahead below checks (powered landing needs thrust > Size).
                if (!pay(o, m, a, fuelCons, alive, 1, B.planner.landing())) return o;
                o.flags.add((B.land == 0.5 ? "Half lander burn" : "Lander burn") + " (no bonus burns, cannot stop)");
            } else if (a.bonus > 0) {
                a.bonus--;
                o.bonusUsed++;
                o.flags.add("Burn paid with a Bonus Burn");
            } else {
                if (!pay(o, m, a, fuelCons, alive, 1, Fraction.ONE)) return o;
                o.flags.add("Burn");
            }
        }

        // Landing on a Site (H6).
        if (B.t.equals("site")) {
            Site site = g.sites.get(B.id);
            // An aerobrake landing follows a one-way aerobrake path (H6b, B7e). The route knows
            // whether it crossed a one-way edge; a bend into a big Site is not an aerobrake by
            // itself (Europa and Io have bent routes from their radiation belts, and no atmosphere).
            boolean aero = MoveRules.aerobrakeLanding(route.oneWay, route.viaDeco, "aero".equals(X.haz), B.size, true);
            String frBasis = fr ? freighterPowered(m, B.size, frCard) : null;
            boolean landEq = B.size > 0 && m.net == B.size && Colonists.has(g, p, "landEqual"); // Bubbleopolis / Wisp (M4)
            if (landEq && frBasis == null && !MoveRules.poweredLanding(m.net, B.size)) o.flags.add("Powered landing (thrust " + m.net + " = size " + B.size + ", Colonist ability)");
            else if (fr ? frBasis != null : MoveRules.poweredLanding(m.net, B.size)) o.flags.add(fr ? (isMobile(m) ? "Mobile Factory landing (" : "Freighter landing (") + frBasis + ")" : "Powered landing");
            else if (aero) { o.aerobrake = true; o.flags.add("Aerobrake landing"); }
            else if (site != null && site.factory && (X.land == 0 || BernalAbilities.has(g, p, "landerNormal")) && alive) {
                o.factoryLanding = true;
                o.hazardRoll = !(site.colony || StateOps.hasPowersat(g, p));
                factoryUse(g, p, o, B.id, site, crewAboard(g, p, m));
                o.flags.add("Factory-assisted landing" + (o.hazardRoll ? " (Hazard Roll)" : "") + factoryUseFlag(g, o));
            } else if (fr && MobileFactory.selfAssist(g, p, B.id) && B.size <= 5 && X.land == 0 && alive) {
                // 1B6b: on a Claim (yours or an opponent's) with no Factory, the Mobile Factory is its own Factory.
                o.factoryLanding = true;
                o.hazardRoll = !StateOps.hasPowersat(g, p);
                o.flags.add("Self-assisted landing (the Mobile Factory is its own Factory, 1B6b)" + (o.hazardRoll ? " (Hazard Roll)" : ""));
            } else return o.no(fr ? freighterNoPower("lands on", B.size, frCard) : "landing needs net thrust > " + B.size + " (H6a)");
            o.endsMove = true;
        }

        if (B.haz != null && !(Boolean.TRUE.equals(o.factoryLiftoff) && m.path.size() == 1)) {
            if (B.haz.equals("aero") && noAerobrake(g, m)) return o.no("a Colonist aboard can't enter aerobrake hazards (2C4)");
            String safe = B.haz.equals("aero") ? aeroSafe(g, m) : null;
            boolean[] once = new boolean[1];
            String ignored = safe == null ? Contracts.hazardIgnored(g, p, B, craftKey(m), once) : null; // Hazard Ignore / Aerobrake Ignore of a fulfilled contract (4B2f)
            if (MoveRules.sailBurnsUp(true, B.haz.equals("aero"), true)) o.aeroBurn = true;
            if (safe != null) o.flags.add("Aerobrake entered safely (" + safe + ")");
            else if (ignored != null) {
                o.flags.add("Hazard ignored (" + ignored + ")");
                if (once[0]) o.ignoreOnce = true;
            } else {
                o.hazard = B.haz;
                o.flags.add(B.haz.equals("aero") ? "Aerobrake Hazard roll" : "Crash Hazard roll");
                if (Contracts.tophatReady(g, p, craftKey(m))) { o.tophat = true; o.flags.add("Tophat: enter this Hazard without paying FINAO"); }
            }
            if (Boolean.TRUE.equals(o.aeroBurn) && hasSails(g, m)) o.flags.add("Sails burn up!");
        }
        if (B.t.equals("radhaz") && Boolean.TRUE.equals(m.beltSkip) && "earth".equals(B.z)) o.flags.add("Radiation Belt: no Belt Roll (Tourism Cycler)");
        else if (B.t.equals("radhaz")) o.flags.add("Radiation Belt: Belt Roll (1d6 - " + Math.max(0, m.net) + (sea == Season.RED ? " + " + MoveRules.RED_SEASON_BELT_PENALTY + " red" : "") + ")");
        boolean flyby = B.t.equals("flyby") || B.t.equals("venus");
        if (flyby && alive) o.flags.add("Flyby: +" + B.fly + " Bonus Burn" + (B.fly > 1 ? "s" : ""));
        if (B.oberth && alive && !m.oberth) o.flags.add("Solar Oberth: +" + MoveRules.oberthBonus(m.base, m.afterburn ? afterburnGain(m) : 0) + " Bonus Burns");
        boolean magSail = m.magSail && B.t.equals("radhaz") && !m.belts.contains(B.id) && alive;
        if (magSail) o.flags.add("Mag Sail: +" + MoveRules.MAG_SAIL_BELT_BONUS + " Bonus Burn");
        if (B.land > 0) o.cantStop = true;
        int beltExtra = B.t.equals("radhaz") && alive ? Contracts.beltBonus(g, p, m) : 0; // Plasma Intrusion Laboratory / Triggered Decay Positrons
        if (beltExtra > 0) o.flags.add("Radiation Belt flyby: +" + beltExtra + " Bonus Burn (contract Ability)");

        MoveState next = m.copy();
        if (Boolean.TRUE.equals(o.factoryLiftoff) && (BernalAbilities.has(g, p, "landerNormal") || Contracts.landerNormalAt(g, p, X.id))) next.assisted = true;
        next.bonus = a.bonus;
        next.bonusPivots = a.bonusPivots;
        next.burnsUsed = a.burnsUsed;
        next.spent = a.spent.toDouble();
        next.node = B.id;
        next.prev = m.node;
        next.prevFirst = route.via.isEmpty() ? m.node : route.via.get(route.via.size() - 1);
        next.inLab = route.arr;
        next.path.add(B.id);
        next.landed = Boolean.TRUE.equals(o.endsMove);
        next.bonus += MoveRules.flybyBonus(B.planner, alive);
        if (B.oberth && alive && !m.oberth) { next.bonus += MoveRules.oberthBonus(m.base, m.afterburn ? afterburnGain(m) : 0); next.oberth = true; }
        if (magSail) { next.bonus += MoveRules.MAG_SAIL_BELT_BONUS; next.belts.add(B.id); }
        if (beltExtra > 0) { next.bonus += beltExtra; next.beltBonus = (m.beltBonus == null ? 0 : m.beltBonus) + beltExtra; }
        next.bonus = MoveRules.bonusAfterOneWay(next.bonus, route.oneWay, ONE_WAY_CLEARS_BONUS);
        o.next = next;
        o.fuel = o.fuelF.toDouble();

        // A lander burn may only be entered if the move can continue past it (H5e).
        // The longest chain of lander burns on the map is 4 (Saturn).
        if (B.land > 0 && depth < 6) {
            boolean esc = false;
            for (MoveOption x : optionsFor(g, next, depth + 1)) {
                if (x.legal && (!Boolean.TRUE.equals(x.cantStop) || Boolean.TRUE.equals(x.canContinue))) { esc = true; break; }
            }
            if (!esc) return o.no("cannot complete the movement through this lander burn (H5e)");
            o.canContinue = true;
        }
        return o;
    }

    /**
     * 1B4b: why a Freighter Stack lands on or lifts off a Site of {@code size} without factory-assist, else null:
     * always at Size 1 (and 0), with net thrust above the Size, or with the {@code landBelow} ability at a smaller Size.
     */
    private static String freighterPowered(MoveState m, int size, CardStats card) {
        if (size <= 1) return size == 1 ? "a Size 1 Site" : "no gravity";
        if (MoveRules.poweredLanding(m.net, size)) return "thrust " + m.net + " > size " + size;
        int lb = card == null ? 0 : card.abInt("landBelow");
        if (lb > size) return "lands below Size " + lb;
        return null;
    }

    private static String freighterNoPower(String verb, int size, CardStats card) {
        int lb = card == null ? 0 : card.abInt("landBelow");
        return "a Freighter " + verb + " a Size " + size + " Site only with factory-assist, net thrust > " + size +
                (lb > 0 ? " or a Site below Size " + lb : "") + " (1B4b); it always manages Size 1";
    }

    /** Pay n burns of fuelCons * frac each (H5). */
    private static boolean pay(MoveOption o, MoveState m, Acc a, Fraction fuelCons, boolean alive, int n, Fraction frac) {
        if (n <= 0) return true;
        if (m.coastOnly || !alive) { o.no("coasting: no Burns or Pivots allowed (H2b)"); return false; }
        if (a.burnsUsed + n > m.burnLimit) { o.no("burn limit " + m.burnLimit + " reached (H5c)"); return false; }
        Fraction cost = MoveRules.burnFuel(fuelCons, n, frac);
        if (cost.isGreaterThan(Fraction.ZERO) && !m.gradeOk) { o.no(Isotope.gradeNeeded(m.grade)); return false; }
        if (!MoveRules.fuelCovers(a.spent.add(cost), m.fuelAvail)) { o.no("insufficient Fuel (H5d)"); return false; }
        a.burnsUsed += n;
        a.spent = a.spent.add(cost);
        o.burns += n;
        o.fuelF = o.fuelF.add(cost);
        o.fuel = o.fuelF.toDouble();
        return true;
    }

    /* ACETYLENE ROCKETPLANE LIFTOFF (H6c) */

    /** An Atmospheric Site with a Factory: where a rocketplane can lift off. */
    static boolean rocketplaneSite(GameState g, String node) {
        GameMap.Node N = map().node(node);
        Site site = g.sites.get(node);
        return N != null && N.isSite() && N.atmo && site != null && site.factory;
    }

    /** The water cost: blue FTs equal to twice the Wet Mass of the moving craft at the start of the move. */
    static int rocketplaneCost(Player p, MoveState m) {
        // A Freighter Stack pays 2 x its Mass (1Bb, F2a: at least 1); it has no Wet Mass chit.
        if (isFreighter(m)) return 2 * FreighterStack.mass(p.stacks.freighter);
        if (isMobile(m)) return 2 * Math.max(1, MobileFactory.cubeMass(p)); // a cube weighs the promoted card's Mass (1B6a), at least 1 (F2a)
        int wet = m.wetStart != null ? m.wetStart : craftStack(p, m).fuel.wet;
        return 2 * FuelTrack.stepToPos(wet).mass();
    }

    /** FTs the rocketplane can spend at the Site: the Outposts' there and the moving craft's cargo ({@code craft}, its stack key). */
    static int siteFts(Player p, String site, String craft) {
        int n = 0;
        for (String k : StateOps.ownStackKeysAt(p, site)) if (k.equals("out1") || k.equals("out2") || k.equals(craft)) n += p.stacks.get(k).ftsOr0();
        return n;
    }

    /**
     * Spend the rocketplane's FTs at the Site: the Outposts' first, then the moving craft's
     * cargo ({@code craft}, its stack key). They are expended, not loaded: they add nothing
     * to its Wet or Dry Mass.
     */
    private static void payRocketplane(GameState g, Player p, String craft, String site, int cost) {
        int left = cost;
        List<String> keys = new ArrayList<>();
        for (String k : List.of("out1", "out2")) if (p.stacks.get(k) != null && site.equals(StateOps.stackNode(p, k))) keys.add(k);
        keys.add(craft);
        for (String k : keys) {
            Stack s = p.stacks.get(k);
            int take = Math.min(left, s.ftsOr0());
            if (take == 0) continue;
            s.fts = s.ftsOr0() - take;
            left -= take;
        }
        check(left == 0, "Not enough FTs at the Site for the acetylene rocketplane.");
        StateOps.syncDry(p, craft);
        StateOps.cleanupStacks(g, p);
        Dice.log(g, p.name + " fuels an acetylene rocketplane with " + cost + " FTs on " + map().name(site) +
                " (2 x Wet Mass, H6c).");
    }

    /** Factory-assist at an opponent's Factory (H6c): permission (N5) or a Factory Hijack (Felony). */
    private static void factoryUse(GameState g, Player p, MoveOption o, String siteId, Site site, boolean aboard) {
        if (site.claim == null || site.claim == p.idx) return;
        o.factoryOwner = site.claim;
        o.hijack = StateOps.felonyAt(g, p, siteId, aboard);
    }

    private static String factoryUseFlag(GameState g, MoveOption o) {
        if (o.factoryOwner == null) return "";
        if (Politics.treatyAt(g, g.current, o.to, g.move == null ? null : g.move.node)) return " at " + g.players.get(o.factoryOwner).name + "'s Factory (Freedom To Roam Treaty)";
        return " at " + g.players.get(o.factoryOwner).name + "'s Factory: needs permission" + (o.hijack.ok ? " or a Factory Hijack" : "");
    }

    /** Does the current player's own Crew ride in the craft moving in {@code m}? */
    private static boolean crewAboard(GameState g, Player p, MoveState m) {
        Stack r = craftStack(p, m);
        if (r == null) return false;
        for (CardInst c : r.cards) if (c.crew != null && StateOps.crewOwner(g, c, p.idx) == p.idx) return true;
        return false;
    }

    private static boolean hasSails(GameState g, MoveState m) {
        Stack r = craftStack(me(g), m);
        if (r == null) return false;
        for (CardInst c : r.cards) if (c.crew == null && Boolean.TRUE.equals(Cards.stats(c).sail)) return true;
        return false;
    }

    static List<MoveOption> optionsFor(GameState g, MoveState m, int depth) {
        List<MoveOption> out = new ArrayList<>();
        for (GameMap.Route r : map().routes(m.node)) out.add(evaluate(g, m, r, depth));
        return out;
    }

    /** Options from the current position: the best option per destination (destinations in id order). */
    public static List<MoveOption> options(GameState g) { return options(g, false); }

    /** {@link #options(GameState)}; {@code assist} prices a liftoff with factory-assist where a powered one is possible (H6c). */
    public static List<MoveOption> options(GameState g, boolean assist) {
        if (g.move == null) return new ArrayList<>();
        MoveState m = g.move.copy();
        m.thrusterAlive = thrusterAlive(g);
        m.assistWanted = assist;
        TreeMap<String, MoveOption> byDest = new TreeMap<>(GameMap::jsKeyOrder);
        for (MoveOption o : optionsFor(g, m, 0)) {
            MoveOption cur = byDest.get(o.to);
            boolean better = cur == null || (o.legal && !cur.legal) || (o.legal == cur.legal && (o.burns + o.bonusUsed) < (cur.burns + cur.bonusUsed));
            if (better) byDest.put(o.to, o);
        }
        return new ArrayList<>(byDest.values());
    }

    /** Choices for a step: FINAO instead of a hazard roll; permission or hijack at an opponent's Factory. */
    public static final class StepChoices {
        public boolean finao;
        /** Module 4: enter the Hazard on the tophat contract's account (4B2e). */
        public boolean tophat;
        public boolean permission;
        public boolean hijack;
        /** Lift off with factory-assist although the thrust suffices for a powered liftoff (H6c): see {@link MoveOption#canAssist}. */
        public boolean assist;
        /** The starship (4D3f): instead of a Hazard Roll, a player pays 1 Isotope at their Bank (the player index; null = the roller). */
        public Integer payer;
    }

    public static void step(GameState g, String to, StepChoices choices) {
        if (choices == null) choices = new StepChoices();
        check(g.move != null, "Not moving.");
        Player p = me(g);
        MoveOption opt = null;
        for (MoveOption o : options(g, choices.assist)) if (o.to.equals(to)) { opt = o; break; }
        check(opt != null, "That Space is not connected to your position.");
        check(opt.legal, "Illegal move: " + opt.reason + ".");
        Player owner = opt.factoryOwner != null ? g.players.get(opt.factoryOwner) : null;
        boolean treaty = owner != null && Politics.treatyAt(g, p.idx, opt.to, g.move.node); // Freedom To Roam Treaty (O5f), or a Singularity Colocated: no permission needed
        if (treaty) choices.hijack = false;
        if (owner != null && !treaty) {
            check(choices.permission || choices.hijack, "Factory-assist at " + owner.name + "'s Factory needs their permission (N5) or a Factory Hijack (Felony).");
            check(!choices.hijack || opt.hijack.ok, "Factory Hijack impossible: " + opt.hijack.reason + ".");
        }
        MoveState m = g.move;
        String ck = craftKey(m);
        String from = m.node;
        String factorySite = Boolean.TRUE.equals(opt.factoryLanding) ? to : m.node;
        MoveState nm = opt.next;
        m.bonus = nm.bonus;
        m.bonusPivots = nm.bonusPivots;
        m.burnsUsed = nm.burnsUsed;
        m.spent = nm.spent;
        m.node = nm.node;
        m.prev = nm.prev;
        m.prevFirst = nm.prevFirst;
        m.inLab = nm.inLab;
        m.path = nm.path;
        m.landed = nm.landed;
        m.oberth = nm.oberth;
        m.belts = nm.belts;
        m.assisted = nm.assisted;
        m.beltBonus = nm.beltBonus;
        Contracts.recordEntered(g, ck, m.path); // Module 4: the Spaces entered this Turn, for the "enter" destinations of contracts
        m.routes.add(new MoveState.RouteRef(opt.route.from, opt.route.to, opt.route.via));
        Stack r = p.stacks.get(ck);
        r.node = to;
        MobileFactory.onLeave(g, p, ck, from); // 1B6c: a cube leaving its own Claim abandons the Factory
        GameMap.Node B = map().node(to);
        Dice.log(g, p.name + " -> " + map().name(to) + (opt.flags.isEmpty() ? "" : " [" + String.join("; ", opt.flags) + "]"));
        if (owner != null && choices.hijack) {
            g.turn.felony = true;
            Dice.log(g, "Factory Hijack (Felony): " + p.name + " uses " + owner.name + "'s Factory on " + map().name(factorySite) + " without permission.", null, "bad");
        } else if (treaty) {
            Dice.log(g, p.name + " uses " + owner.name + "'s Factory on " + map().name(factorySite) + " for factory-assist (Freedom To Roam Treaty).");
        } else if (owner != null) {
            Dice.log(g, owner.name + " permits " + p.name + " to use their Factory on " + map().name(factorySite) + " for factory-assist (N5).");
        }

        if (opt.rocketplane != null) payRocketplane(g, p, ck, factorySite, opt.rocketplane);
        // Factory-assist Hazard Roll (H6c).
        if ((Boolean.TRUE.equals(opt.factoryLiftoff) || Boolean.TRUE.equals(opt.factoryLanding)) && Boolean.TRUE.equals(opt.hazardRoll)) {
            if (Actions.hazardRoll(g, p.idx, ck, choices.finao, "factory-assist").lost()) { abort(g); return; }
        }
        // Sail burn-up (H6b) on any aerobrake, then the Hazard Roll (H7) unless entered safely.
        if (Boolean.TRUE.equals(opt.aeroBurn)) {
            for (int i = r.cards.size() - 1; i >= 0; i--) {
                if (r.cards.get(i).crew == null && Boolean.TRUE.equals(Cards.stats(r.cards.get(i)).sail)) {
                    Actions.decommission(g, p.idx, ck, i, Actions.Decom.of(true, false, "sail burn-up"));
                }
            }
            StateOps.cleanupStacks(g, p);
            if (p.stacks.get(ck) == null) { abort(g); return; }
        }
        if (Boolean.TRUE.equals(opt.ignoreOnce)) Contracts.markIgnored(g, ck);
        if (opt.hazard != null) {
            if (choices.tophat && Boolean.TRUE.equals(opt.tophat)) { // the trillionaire pays for it (4B2e)
                g.turn.tophat = true;
                Dice.log(g, p.name + "'s tophat contract pays for the Hazard: no roll, no FINAO.", p.idx, "good");
            } else if (isStarship(m)) {
                if (Starship.hazard(g, choices.payer != null, choices.payer, opt.hazard.equals("aero") ? "aerobrake" : "crash hazard")) { abort(g); return; }
            } else if (Actions.hazardRoll(g, p.idx, ck, choices.finao, opt.hazard.equals("aero") ? "aerobrake" : "crash hazard").lost()) { abort(g); return; }
        }
        // Radiation belt (H10).
        if (B.t.equals("radhaz") && !(Boolean.TRUE.equals(m.beltSkip) && "earth".equals(B.z))) {
            int roll = Dice.d6(g, "Belt Roll", p.idx);
            // H10: a negative net thrust is not subtracted.
            int sev = MoveRules.beltSeverity(roll, Math.max(0, m.net), plannerSeason(StateOps.season(g)));
            int shield = Contracts.shieldedBy(g, p);   // Shielded: -2 to the Belt Roll per copy; Radiation Shield Prototype: immune (4B2f)
            if (shield > 0) sev = Math.max(0, sev - shield);
            Dice.log(g, "Belt Roll severity " + sev + (shield > 0 ? " (after the contract Ability)" : "") + ".", null, "dice");
            Stack rk = p.stacks.get(ck);
            // An Ability works only while its card is Operational (J2e).
            Cards.Analysis immune = isMobile(m) ? null : craftAnalysis(g);
            List<Integer> failed = new ArrayList<>();
            if (isMobile(m)) { // 1B6e: a Mobile Factory has the promoted card's rad-hardness; a small cube that fails is discarded
                MobileFactory.beltRoll(g, p, ck, sev);
                if (p.stacks.get(ck) == null) { abort(g); return; }
            }
            for (int i = rk.cards.size() - 1; i >= 0; i--) {
                CardStats st = Cards.stats(rk.cards.get(i));
                if (st.ab("beltImmune") && Cards.operational(immune, i)) continue;
                if (st.radOr0() < sev) {
                    // 1B6e: in a Freighter Stack only the Freighter card is decommissioned; a failed Cargo card glitches the stack.
                    if (ck.equals(FreighterStack.KEY)) failed.add(i);
                    else Actions.decommission(g, p.idx, ck, i, Actions.Decom.of(true, true, "radiation belt"));
                }
            }
            if (ck.equals(FreighterStack.KEY)) FreighterStack.failRadCheck(g, p, failed, true, "radiation belt", null);
            StateOps.cleanupStacks(g, p);
            if (p.stacks.get(ck) == null) { abort(g); return; }
        }
        // Flyby Glitch Trigger (H8g).
        if ((B.t.equals("flyby") || B.t.equals("venus")) && p.stacks.get(ck) != null && p.stacks.get(ck).glitch) {
            Actions.glitchRoll(g, p.idx, ck, "flyby");
            StateOps.cleanupStacks(g, p);
            if (p.stacks.get(ck) == null) { abort(g); return; }
        }
        if (isStarship(m) && Starship.checkExit(g)) return;
        if (!thrusterAlive(g)) Dice.log(g, "The activated thruster is no longer Operational: coasting only (H2b).");
        if (Boolean.TRUE.equals(opt.endsMove)) {
            markLanding(g, p, ck, to);
            end(g);
        }
    }

    /** Record the landing at {@code siteId} of the craft on stack {@code craft}: its Humans' visits and the first-Humans glory (L). */
    static void markLanding(GameState g, Player p, String craft, String siteId) {
        Stack r = p.stacks.get(craft);
        List<Integer> humans = new ArrayList<>();
        if (r != null) for (CardInst c : r.cards) if (c.crew != null) humans.add(StateOps.crewOwner(g, c, p.idx));
        if (humans.isEmpty()) return;
        Site site = StateOps.site(g, siteId);
        if (site.visited.isEmpty() && humans.contains(p.idx)) {
            g.turn.gloryEligible = siteId;
            String z = map().zoneOf(siteId);
            if (Boolean.TRUE.equals(g.glory.get(z))) {
                Dice.log(g, "First Humans on " + map().name(siteId) + ": the " + rules().zone(z).name() + " glory chit can be taken.", null, "good");
            }
        }
        for (int h : humans) if (!site.visited.contains(h)) site.visited.add(h);
    }

    public static StateOps.Check canEnd(GameState g) {
        if (g.move == null) return new StateOps.Check(false, null);
        if (!map().canStop(g.move.node)) return new StateOps.Check(false, "You may not end movement on a lander burn (H5e).");
        return new StateOps.Check(true, null);
    }

    public static void end(GameState g) {
        check(g.move != null, "Not moving.");
        StateOps.Check c = canEnd(g);
        check(c.ok, c.reason);
        Player p = me(g);
        MoveState m = g.move;
        Stack r = craftStack(p, m);
        int steps = MoveRules.spentSteps(Fractions.of(m.spent));
        if (r != null && steps > 0 && r.fuel != null) FuelTrack.burn(r.fuel, Math.min(steps, FuelTrack.fuelSteps(r.fuel)));
        GameEvents.burn(g, p, m, r, steps, false);
        StateOps.markMoved(g, craftKey(m));
        Contracts.afterMove(g, p, craftKey(m), m.node); // Atmospheric Iso-Refinery
        if (m.path.size() > 1) StateOps.markCardsMoved(g, p, craftKey(m)); // H1b: these cards have moved (Module 1)
        if (isFreighterLike(m)) {
            // 1B6c: landing on a free own Claim establishes a Factory; a cube that never left its Claim is still its Factory.
            for (String k : MobileFactory.finishMove(g, p, craftKey(m))) StateOps.markMoved(g, k);
        }
        if (isStarship(m)) {
            Dice.log(g, p.name + " ends the starship's movement at " + map().name(m.node) + ": " + m.burnsUsed + " burn" + (m.burnsUsed == 1 ? "" : "s") + ".");
        } else if (isMobile(m)) {
            Dice.log(g, p.name + " ends the Mobile Factory's movement at " + map().name(m.node) + ": " + m.burnsUsed + " burn" + (m.burnsUsed == 1 ? "" : "s") + ".");
        } else if (isFreighter(m)) {
            Dice.log(g, p.name + " ends the Freighter Stack's movement at " + map().name(m.node) + ": " + m.burnsUsed + " burn" + (m.burnsUsed == 1 ? "" : "s") + ".");
        } else Dice.log(g, p.name + " ends movement at " + map().name(m.node) + ": " + m.burnsUsed + " burn" + (m.burnsUsed == 1 ? "" : "s") +
                ", " + steps + " fuel step" + (steps == 1 ? "" : "s") + " expended.");
        g.move = null;
        if (r != null) Actions.checkParade(g, p);
    }

    /** The moving craft was destroyed mid-move. */
    static void abort(GameState g) {
        GameEvents.burn(g, me(g), g.move, craftStack(me(g), g.move), MoveRules.spentSteps(Fractions.of(g.move.spent)), true);
        StateOps.markMoved(g, craftKey(g.move));
        g.move = null;
    }

    /** Leave movement mode without moving (before the first step only). */
    public static void cancel(GameState g) {
        check(g.move != null && g.move.path.size() == 1, "You already moved - end the movement instead.");
        check(!g.move.afterburn, "Afterburn fuel was already spent - end the movement instead.");
        if (isMobile(g.move)) MobileFactory.cancelMove(g, me(g), g.move); // a cube that started on its Claim is back on it
        g.move = null;
    }
}
