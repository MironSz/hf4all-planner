package com.hf4all.game.model;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Exact, reflection-free in-memory deep copy for {@link GameState} and its model POJOs,
 * matching {@code Json.copy(g, GameState.class)} semantics (preserving {@code null} vs empty
 * collections, map insertion order, and leaving {@code transient} fields unset) plus fast
 * structural {@code fingerprint(...)} keys for bot memo tables.
 */
public final class StateCopy {

    private StateCopy() {}

    public static GameState copy(GameState s) {
        if (s == null) return null;
        GameState d = new GameState();
        d.v = s.v;
        d.rng = s.rng;
        d.seed = s.seed;
        d.config = copy(s.config);
        d.year = s.year;
        d.cyclePos = s.cyclePos;
        d.seniority = s.seniority;
        d.firstPlayer = s.firstPlayer;
        d.current = s.current;
        d.turnNo = s.turnNo;
        d.turn = copy(s.turn);
        d.move = copy(s.move);
        d.pending = copy(s.pending);
        d.anarchy = s.anarchy;
        d.war = copy(s.war);
        d.warOver = s.warOver;
        if (s.players != null) {
            d.players = new ArrayList<>(s.players.size());
            for (Player p : s.players) d.players.add(copy(p));
        } else {
            d.players = null;
        }
        d.decks = copyStringListMap(s.decks);
        if (s.sites != null) {
            d.sites = new LinkedHashMap<>(s.sites.size() * 2);
            for (Map.Entry<String, Site> e : s.sites.entrySet()) d.sites.put(e.getKey(), copy(e.getValue()));
        } else {
            d.sites = null;
        }
        d.glory = s.glory == null ? null : new LinkedHashMap<>(s.glory);
        d.heroism = s.heroism == null ? null : new LinkedHashMap<>(s.heroism);
        if (s.log != null) {
            d.log = new ArrayList<>(s.log.size());
            for (LogEntry l : s.log) d.log.add(copy(l));
        } else {
            d.log = null;
        }
        if (s.rolls != null) {
            d.rolls = new ArrayList<>(s.rolls.size());
            for (Roll r : s.rolls) d.rolls.add(copy(r));
        } else {
            d.rolls = null;
        }
        d.rollSeq = s.rollSeq;
        d.diceLocked = s.diceLocked;
        d.gameOver = copy(s.gameOver);
        d.uid = s.uid;
        if (s.tradeLocks != null) {
            d.tradeLocks = new ArrayList<>(s.tradeLocks.size());
            for (GameState.TradeLock tl : s.tradeLocks) d.tradeLocks.add(copy(tl));
        }
        d.elevators = copyStrings(s.elevators);
        d.colonists = copyStrings(s.colonists);
        d.emancipated = s.emancipated;
        d.spaceborn = copyStrings(s.spaceborn);
        d.unionDissolved = s.unionDissolved;
        d.firstBase = s.firstBase;
        d.yearFirst = s.yearFirst;
        d.quickStart = s.quickStart;
        d.assembly = copy(s.assembly);
        d.contracts = copy(s.contracts);
        d.isobank = copy(s.isobank);
        d.starship = copy(s.starship);
        d.lastEvent = copy(s.lastEvent);
        return d;
    }

    public static GameState.Config copy(GameState.Config s) {
        if (s == null) return null;
        GameState.Config d = new GameState.Config();
        d.cycles = s.cycles;
        d.heroism = s.heroism;
        d.modules = copyStrings(s.modules);
        d.quickStart = s.quickStart;
        d.futures = s.futures;
        d.noPadExplosion = s.noPadExplosion;
        d.noIsobank = s.noIsobank;
        d.noPromotionImplants = s.noPromotionImplants;
        return d;
    }

    public static GameState.GameOver copy(GameState.GameOver s) {
        if (s == null) return null;
        GameState.GameOver d = new GameState.GameOver();
        if (s.scores != null) {
            d.scores = new ArrayList<>(s.scores.size());
            for (Score sc : s.scores) d.scores.add(copy(sc));
        } else {
            d.scores = null;
        }
        d.ranking = copyInts(s.ranking);
        d.result = s.result;
        return d;
    }

    public static GameState.TradeLock copy(GameState.TradeLock s) {
        if (s == null) return null;
        return new GameState.TradeLock(s.id, s.owner);
    }

    public static GameState.EventInfo copy(GameState.EventInfo s) {
        if (s == null) return null;
        return new GameState.EventInfo(s.roll, s.name, s.text);
    }

    public static LogEntry copy(LogEntry s) {
        if (s == null) return null;
        return new LogEntry(s.year, s.player, s.text, s.kind);
    }

    public static Roll copy(Roll s) {
        if (s == null) return null;
        return new Roll(s.label, s.value, s.player, s.seq);
    }

    public static Score copy(Score s) {
        if (s == null) return null;
        Score d = new Score();
        d.player = s.player;
        d.aquas = s.aquas;
        d.claims = s.claims;
        d.factories = s.factories;
        d.colonies = s.colonies;
        d.rocket = s.rocket;
        d.stock = s.stock;
        d.colonyBonus = s.colonyBonus;
        d.glory = s.glory;
        d.heroism = s.heroism;
        d.mobile = s.mobile;
        d.elevator = s.elevator;
        d.bernal = s.bernal;
        d.bernalTokens = s.bernalTokens;
        d.hydration = s.hydration;
        d.delegates = s.delegates;
        d.politics = s.politics;
        d.politicsLaw = s.politicsLaw;
        d.futures = s.futures;
        if (s.stars != null) {
            d.stars = new ArrayList<>(s.stars.size());
            for (Score.StarScore ss : s.stars) d.stars.add(copy(ss));
        }
        d.contracts = s.contracts;
        d.unfulfilled = s.unfulfilled;
        d.defaultChit = s.defaultChit;
        d.exodus = s.exodus;
        d.exodusRank = s.exodusRank;
        d.exodusMedals = s.exodusMedals;
        d.exodusAug = s.exodusAug;
        d.tokens = s.tokens;
        d.total = s.total;
        return d;
    }

    public static Score.StarScore copy(Score.StarScore s) {
        if (s == null) return null;
        Score.StarScore d = new Score.StarScore();
        d.future = s.future;
        d.card = s.card;
        d.vp = s.vp;
        d.endgame = s.endgame;
        d.active = s.active;
        return d;
    }

    public static Player copy(Player s) {
        if (s == null) return null;
        Player d = new Player();
        d.idx = s.idx;
        d.name = s.name;
        d.color = s.color;
        d.crew = s.crew;
        d.face = s.face;
        d.faction = s.faction;
        d.privilege = s.privilege;
        d.clout = s.clout;
        d.aquas = s.aquas;
        d.hand = copyStrings(s.hand);
        d.stacks = copy(s.stacks);
        if (s.glories != null) {
            d.glories = new ArrayList<>(s.glories.size());
            for (Player.Glory g : s.glories) d.glories.add(g == null ? null : new Player.Glory(g.zone, g.vp));
        } else {
            d.glories = null;
        }
        d.heroism = copyStrings(s.heroism);
        d.powersat = s.powersat;
        d.isoStd = s.isoStd;
        d.heldFreighter = copy(s.heldFreighter);
        d.heldAt = s.heldAt;
        d.homeSeen = s.homeSeen;
        d.contract = copy(s.contract);
        d.child = s.child == null ? null : new Player.Child(s.child.year, s.child.uid);
        if (s.enterprises != null) {
            d.enterprises = new ArrayList<>(s.enterprises.size());
            for (Enterprise e : s.enterprises) d.enterprises.add(copy(e));
        }
        if (s.stars != null) {
            d.stars = new ArrayList<>(s.stars.size());
            for (Player.Star st : s.stars) d.stars.add(copy(st));
        }
        return d;
    }

    public static Player.Star copy(Player.Star s) {
        if (s == null) return null;
        Player.Star d = new Player.Star();
        d.future = s.future;
        d.card = s.card;
        d.uid = s.uid;
        d.vp = s.vp;
        d.endgame = s.endgame;
        d.site = s.site;
        return d;
    }

    public static Player.Stacks copy(Player.Stacks s) {
        if (s == null) return null;
        Player.Stacks d = new Player.Stacks();
        d.leo = copy(s.leo);
        d.rocket = copy(s.rocket);
        d.out1 = copy(s.out1);
        d.out2 = copy(s.out2);
        d.freighter = copy(s.freighter);
        d.kalpana = copy(s.kalpana);
        d.stanford = copy(s.stanford);
        d.starship = copy(s.starship);
        if (s.mobile != null) {
            d.mobile = new ArrayList<>(s.mobile.size());
            for (Mobile m : s.mobile) d.mobile.add(copyMobile(m));
        }
        return d;
    }

    public static Stack copy(Stack s) {
        if (s == null) return null;
        if (s instanceof Mobile m) return copyMobile(m);
        Stack d = new Stack();
        copyStackFields(s, d);
        return d;
    }

    public static Mobile copyMobile(Mobile s) {
        if (s == null) return null;
        Mobile d = new Mobile();
        copyStackFields(s, d);
        d.id = s.id;
        d.origin = s.origin;
        return d;
    }

    private static void copyStackFields(Stack s, Stack d) {
        d.node = s.node;
        if (s.cards != null) {
            d.cards = new ArrayList<>(s.cards.size());
            for (CardInst c : s.cards) d.cards.add(copy(c));
        } else {
            d.cards = null;
        }
        d.fts = s.fts;
        d.isoFts = s.isoFts;
        d.cubes = s.cubes;
        d.fuel = s.fuel == null ? null : s.fuel.copy();
        d.glitch = s.glitch;
        d.anchored = s.anchored;
        if (s.engines != null) {
            d.engines = new ArrayList<>(s.engines.size());
            for (Engine e : s.engines) d.engines.add(copy(e));
        }
    }

    public static CardInst copy(CardInst s) {
        if (s == null) return null;
        CardInst d = new CardInst();
        d.id = s.id;
        d.side = s.side;
        d.uid = s.uid;
        d.orient = s.orient;
        d.crew = s.crew;
        d.face = s.face;
        d.glory = s.glory;
        d.nonOp = s.nonOp;
        d.onboard = s.onboard;
        d.radMin = s.radMin;
        d.aug = copyStrings(s.aug);
        d.wunder = s.wunder;
        return d;
    }

    public static Engine copy(Engine s) {
        if (s == null) return null;
        Engine d = new Engine();
        d.id = s.id;
        d.thruster = s.thruster;
        d.picks = s.picks == null ? null : new LinkedHashMap<>(s.picks);
        return d;
    }

    public static Site copy(Site s) {
        if (s == null) return null;
        Site d = new Site();
        d.claim = s.claim;
        d.factory = s.factory;
        d.colony = s.colony;
        d.busted = s.busted;
        d.big = s.big;
        d.visited = copyInts(s.visited);
        return d;
    }

    public static Turn copy(Turn s) {
        if (s == null) return null;
        Turn d = new Turn();
        d.op = s.op;
        d.moved = s.moved;
        d.movedCraft = copyStrings(s.movedCraft);
        d.movedCards = copyInts(s.movedCards);
        d.bernal = s.bernal;
        d.colonistFree = copyInts(s.colonistFree);
        d.lobbied = s.lobbied;
        d.futureFree = copyStrings(s.futureFree);
        d.contractDeck = s.contractDeck;
        d.contractDone = s.contractDone;
        d.path = copyStringListMap(s.path);
        d.hazRoll = copyStrings(s.hazRoll);
        d.hiUsed = copyStrings(s.hiUsed);
        d.tophat = s.tophat;
        d.transport = s.transport;
        d.airEater = s.airEater;
        d.exchanged = s.exchanged;
        d.rivalExchanged = s.rivalExchanged;
        d.beo = copyInts(s.beo);
        d.mooncable = s.mooncable;
        d.crewDirt = s.crewDirt;
        d.felony = s.felony;
        d.murder = s.murder;
        d.glitchRepairs = s.glitchRepairs;
        d.opDetail = s.opDetail == null ? null : new Turn.OpDetail(s.opDetail.won, s.opDetail.price);
        d.gloryEligible = s.gloryEligible;
        return d;
    }

    public static MoveState copy(MoveState s) {
        if (s == null) return null;
        MoveState d = s.copy();
        if (s.routes != null) {
            d.routes = new ArrayList<>(s.routes.size());
            for (MoveState.RouteRef r : s.routes) {
                d.routes.add(r == null ? null : new MoveState.RouteRef(r.from, r.to, r.via));
            }
        } else {
            d.routes = null;
        }
        return d;
    }

    public static Pending copy(Pending s) {
        if (s == null) return null;
        Pending d = new Pending();
        d.type = s.type;
        d.deck = s.deck;
        d.card = s.card;
        d.initiator = s.initiator;
        d.queue = copyInts(s.queue);
        d.stacks = copyStrings(s.stacks);
        d.cards = copyStrings(s.cards);
        d.amount = s.amount;
        d.max = s.max;
        d.order = copyInts(s.order);
        d.bids = s.bids == null ? null : new LinkedHashMap<>(s.bids);
        d.passed = copyInts(s.passed);
        d.acted = copyInts(s.acted);
        d.high = s.high;
        d.turn = s.turn;
        d.tied = copyInts(s.tied);
        return d;
    }

    public static Assembly copy(Assembly s) {
        if (s == null) return null;
        Assembly d = new Assembly();
        d.law = s.law;
        if (s.delegates != null) {
            d.delegates = new LinkedHashMap<>(s.delegates.size() * 2);
            for (Map.Entry<String, int[]> e : s.delegates.entrySet()) {
                int[] v = e.getValue();
                d.delegates.put(e.getKey(), v == null ? null : v.clone());
            }
        } else {
            d.delegates = null;
        }
        d.legacy = s.legacy == null ? null : new LinkedHashMap<>(s.legacy);
        d.martial = s.martial;
        if (s.queue != null) {
            d.queue = new ArrayList<>(s.queue.size());
            for (Pending p : s.queue) d.queue.add(copy(p));
        }
        if (s.pad != null) {
            d.pad = new ArrayList<>(s.pad.size());
            for (Assembly.PadLoss pl : s.pad) d.pad.add(copy(pl));
        }
        d.retally = s.retally;
        d.yearEnd = s.yearEnd;
        d.solitaire = s.solitaire;
        d.intlAssist = s.intlAssist;
        d.lobbiedAuthority = s.lobbiedAuthority;
        return d;
    }

    public static Assembly.PadLoss copy(Assembly.PadLoss s) {
        if (s == null) return null;
        Assembly.PadLoss d = new Assembly.PadLoss(s.pi, s.ref, s.card, s.mass);
        d.insured = s.insured;
        return d;
    }

    public static ContractsState copy(ContractsState s) {
        if (s == null) return null;
        ContractsState d = new ContractsState();
        d.decks = copyStringListMap(s.decks);
        d.gold = s.gold;
        d.exodusOpen = s.exodusOpen;
        d.exodusSides = s.exodusSides == null ? null : new LinkedHashMap<>(s.exodusSides);
        d.defaultHolder = s.defaultHolder;
        d.defaultSide = s.defaultSide;
        return d;
    }

    public static ContractRec copy(ContractRec s) {
        if (s == null) return null;
        ContractRec d = new ContractRec();
        d.id = s.id;
        d.side = s.side;
        d.deadline = s.deadline;
        d.late = s.late;
        d.paid = s.paid;
        d.boosted = s.boosted;
        d.defaulted = s.defaulted;
        d.insured = s.insured;
        d.step = s.step;
        d.reached = s.reached;
        d.at = copyStrings(s.at);
        return d;
    }

    public static Enterprise copy(Enterprise s) {
        if (s == null) return null;
        Enterprise d = new Enterprise(s.id, s.side);
        d.partners = copyInts(s.partners);
        return d;
    }

    public static IsobankState copy(IsobankState s) {
        if (s == null) return null;
        IsobankState d = new IsobankState();
        d.kind = s.kind;
        d.node = s.node;
        d.cube = s.cube;
        d.banker = s.banker;
        d.key = s.key;
        d.vaults = s.vaults == null ? null : s.vaults.clone();
        d.speculator = s.speculator;
        return d;
    }

    public static StarshipState copy(StarshipState s) {
        if (s == null) return null;
        StarshipState d = new StarshipState();
        d.commander = s.commander;
        d.propulsion = s.propulsion;
        d.passengers = copyInts(s.passengers);
        d.uids = copyInts(s.uids);
        d.phase = s.phase;
        d.twUid = s.twUid;
        d.victory = s.victory;
        d.node = s.node;
        d.exit = s.exit;
        d.oberthTurns = s.oberthTurns;
        d.endYear = s.endYear;
        d.dishonored = s.dishonored;
        return d;
    }

    public static WarState copy(WarState s) {
        if (s == null) return null;
        WarState d = new WarState();
        d.independents = copyInts(s.independents);
        d.since = s.since;
        return d;
    }

    private static List<String> copyStrings(List<String> src) {
        return src == null ? null : new ArrayList<>(src);
    }

    private static List<Integer> copyInts(List<Integer> src) {
        return src == null ? null : new ArrayList<>(src);
    }

    private static Map<String, List<String>> copyStringListMap(Map<String, List<String>> src) {
        if (src == null) return null;
        Map<String, List<String>> out = new LinkedHashMap<>(src.size() * 2);
        for (Map.Entry<String, List<String>> e : src.entrySet()) {
            out.put(e.getKey(), copyStrings(e.getValue()));
        }
        return out;
    }

    /* ---------------------------------------------------------------- fast structural memo keys (zero-Gson) */

    public static String fingerprint(Stack s) {
        if (s == null) return "null";
        StringBuilder sb = new StringBuilder(128);
        appendStack(sb, s);
        return sb.toString();
    }

    public static String fingerprint(Player.Stacks st) {
        if (st == null) return "null";
        StringBuilder sb = new StringBuilder(384);
        sb.append("L:"); appendStack(sb, st.leo);
        sb.append("|R:"); appendStack(sb, st.rocket);
        sb.append("|1:"); appendStack(sb, st.out1);
        sb.append("|2:"); appendStack(sb, st.out2);
        sb.append("|F:"); appendStack(sb, st.freighter);
        sb.append("|K:"); appendStack(sb, st.kalpana);
        sb.append("|S:"); appendStack(sb, st.stanford);
        sb.append("|X:"); appendStack(sb, st.starship);
        if (st.mobile != null) {
            sb.append("|M[");
            for (Mobile m : st.mobile) {
                if (m != null) {
                    sb.append(m.id).append(':').append(m.origin).append('=');
                    appendStack(sb, m);
                    sb.append(';');
                }
            }
            sb.append(']');
        }
        return sb.toString();
    }

    public static String fingerprint(List<CardInst> cards) {
        if (cards == null) return "null";
        StringBuilder sb = new StringBuilder(cards.size() * 24 + 4);
        sb.append('[');
        for (int i = 0; i < cards.size(); i++) {
            if (i > 0) sb.append(',');
            appendCard(sb, cards.get(i));
        }
        sb.append(']');
        return sb.toString();
    }

    private static void appendStack(StringBuilder sb, Stack s) {
        if (s == null) {
            sb.append("null");
            return;
        }
        sb.append('{').append(s.node)
          .append('|').append(s.fts).append(',').append(s.isoFts).append(',').append(s.cubes)
          .append('|').append(s.glitch).append(',').append(s.anchored);
        if (s.fuel != null) {
            sb.append("|f=").append(s.fuel.dry).append('/').append(s.fuel.wet).append('/').append(s.fuel.grade);
        }
        sb.append("|c=[");
        if (s.cards != null) {
            for (int i = 0; i < s.cards.size(); i++) {
                if (i > 0) sb.append(',');
                appendCard(sb, s.cards.get(i));
            }
        }
        sb.append(']');
        if (s.engines != null) {
            sb.append("|e=[");
            for (Engine e : s.engines) {
                if (e != null) {
                    sb.append(e.id).append(':').append(e.thruster);
                    if (e.picks != null) sb.append(e.picks);
                    sb.append(';');
                }
            }
            sb.append(']');
        }
        sb.append('}');
    }

    private static void appendCard(StringBuilder sb, CardInst c) {
        if (c == null) {
            sb.append("null");
            return;
        }
        sb.append(c.id).append('/').append(c.side).append('#').append(c.uid);
        if (c.orient != null) sb.append(':').append(c.orient);
        if (c.crew != null) sb.append('@').append(c.crew).append(':').append(c.face);
        if (c.glory != null) sb.append('!').append(c.glory);
        if (c.nonOp != null) sb.append('~').append(c.nonOp);
        if (c.onboard != null) sb.append('+').append(c.onboard);
        if (c.radMin != null) sb.append('r').append(c.radMin);
        if (c.aug != null) sb.append('a').append(c.aug);
        if (c.wunder != null) sb.append('w').append(c.wunder);
    }
}
