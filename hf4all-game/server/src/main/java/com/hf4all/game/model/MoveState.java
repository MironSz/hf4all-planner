package com.hf4all.game.model;

import java.util.ArrayList;
import java.util.List;

/**
 * A movement in progress ({@code G.move}, H). {@code spent} is the fuel
 * expended so far in (possibly fractional) steps; it is rounded up when the
 * move ends (H5b). The engine does the arithmetic with the planner's exact
 * {@code Fraction}; the JSON keeps plain numbers.
 */
public final class MoveState {
    public int thrusterUid;
    public List<Integer> chainUids = new ArrayList<>();
    public String name;
    public int net;
    public int base;
    public double fuelCons;
    public String grade;
    public boolean gradeOk;
    public int burnLimit;
    public int burnsUsed;
    public int bonus;
    public int bonusPivots;
    public double spent;
    public int fuelAvail;
    public boolean afterburn;
    public String node;
    public String prev;
    public String prevFirst;
    /** Lane label the Rocket arrived on at {@code node} (Hohmann direction), or null. */
    public String inLab;
    public String start;
    public List<String> path = new ArrayList<>();
    public List<RouteRef> routes = new ArrayList<>();
    public boolean coastOnly;
    public boolean oberth;
    public List<String> belts = new ArrayList<>();
    public boolean magSail;
    public boolean sail;
    public String weightClass;
    public boolean landed;
    /** Only set on evaluation copies: is the activated thruster still Operational? */
    public Boolean thrusterAlive;
    /** Pushed by a Powersat (H3d); set only when true. Keeps Solar-Powered cards alive in the Neptune zone. */
    public Boolean pushed;
    /**
     * The Wet Mass chit (step) before the move, set only when the Rocket starts on an
     * Atmospheric Site with a Factory: the acetylene rocketplane's water cost (H6c).
     */
    public Integer wetStart;
    /**
     * Stack key of the moving Spacecraft (1A3, H1b); null = the Rocket, which stays null so
     * Rocket moves serialize as before. See {@code Movement.craftKey}.
     */
    public String craft;
    /** Module 2 (2B4j): a Tourism Cycler forgoes this move's Belt Rolls in the Earth-zone Radiation Belts; null otherwise. */
    public Boolean beltSkip;
    /** Module 2 (2B4f, 2B4i): this move began with a factory-assisted liftoff of a player whose Lofstrom / GEO Lab treats lander burns as normal Burn Spaces; null otherwise. */
    public Boolean assisted;
    /** A step's choice (H6c): lift off with factory-assist although the net thrust would do a powered liftoff; never saved. */
    public transient boolean assistWanted;
    /**
     * The net-thrust gain of this move's afterburn (1C2: a GW/TW thruster's "+X"); set only when
     * it differs from the MW afterburn's +1, so Rocket MW moves serialize as before.
     */
    public Integer afterburnGain;
    /** Module 4: the Bonus Burns this move got from Radiation Belts by a contract Ability (once or twice per Spacecraft per Turn); null = none. */
    public Integer beltBonus;

    /** Shallow copy with copied lists (the JS {@code Object.assign({}, m)}). */
    public MoveState copy() {
        MoveState m = new MoveState();
        m.thrusterUid = thrusterUid;
        m.chainUids = new ArrayList<>(chainUids);
        m.name = name;
        m.net = net;
        m.base = base;
        m.fuelCons = fuelCons;
        m.grade = grade;
        m.gradeOk = gradeOk;
        m.burnLimit = burnLimit;
        m.burnsUsed = burnsUsed;
        m.bonus = bonus;
        m.bonusPivots = bonusPivots;
        m.spent = spent;
        m.fuelAvail = fuelAvail;
        m.afterburn = afterburn;
        m.node = node;
        m.prev = prev;
        m.prevFirst = prevFirst;
        m.inLab = inLab;
        m.start = start;
        m.path = new ArrayList<>(path);
        m.routes = new ArrayList<>(routes);
        m.coastOnly = coastOnly;
        m.oberth = oberth;
        m.belts = new ArrayList<>(belts);
        m.magSail = magSail;
        m.beltSkip = beltSkip;
        m.assisted = assisted;
        m.sail = sail;
        m.weightClass = weightClass;
        m.landed = landed;
        m.thrusterAlive = thrusterAlive;
        m.pushed = pushed;
        m.wetStart = wetStart;
        m.craft = craft;
        m.afterburnGain = afterburnGain;
        m.beltBonus = beltBonus;
        return m;
    }

    /** A route already flown: from, to and the decorative points in between (for drawing). */
    public static final class RouteRef {
        public String from;
        public String to;
        public List<String> via = new ArrayList<>();
        public RouteRef() {}
        public RouteRef(String from, String to, List<String> via) { this.from = from; this.to = to; this.via = new ArrayList<>(via); }
    }
}
