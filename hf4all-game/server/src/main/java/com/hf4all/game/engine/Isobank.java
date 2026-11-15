package com.hf4all.game.engine;

import com.hf4all.game.data.GameData;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.IsobankState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;

import static com.hf4all.game.engine.RuleError.check;

/**
 * Module 4 (Exodus) isotope monetization and the isobank (4D1, 4D2, 4A6f, 4A7j-k; the blue-font rules: with Modules 1 and 2).
 *
 * <p>Monetization happens once: when a Monetization Home Bernal (Lofstrom Loop, or the GEO Elevator Bernal at GEO) is Anchored, or when a Factory refuel
 * produces the first Isotope (4D1a). From then on FINAO costs one Isotope for everybody, paid from the player's isovault to the speculator's isovault (4D1c);
 * gold beads at the Bank - the {@code leo} stack's {@code isoFts} - are currency worth 10 Aquas (4D1d); and the isobank exists ({@link IsobankState}): its starship
 * chit lies under the Factory cube or Bernal that caused the monetization, it activates the Exodus contract deck (4D2c), and the beads delivered to it are
 * kept in the isovaults for the starship (4D2e).
 */
public final class Isobank {

    private Isobank() {}

    /** Do the isobank rules apply in this game: Module 4 with Modules 1 and 2? */
    public static boolean enabled(GameState g) { return Augmentations.on(g); }

    /**
     * The variant "Module 4 without the isobank" ({@code config.noIsobank}; the user's rulings): isotope monetization (4D1) still happens - Isotopes at the Bank
     * are currency worth {@link #rate} Aquas, the Blue/Gold Exchange with the speculator works - but no isobank is ever founded (4D2 is off): no starship chit, no
     * isobanker or medallion, no isovaults (no deposit, withdrawal or isovault deal) and no starship. FINAO stays in Aquas (water), never Isotopes
     * ({@link #finaoInIsotopes}). The contracts change as in full Module 4 (the Exodus deck unlocks at monetization, the gold flip at the first isostandard),
     * but the contract cards that refer to the isobank are taken out of the game ({@code Contracts.NO_ISOBANK_OUT}).
     */
    public static boolean noIsobank(GameState g) { return g.config != null && Boolean.TRUE.equals(g.config.noIsobank); }

    /** Has isotope monetization happened (4D1)? */
    public static boolean on(GameState g) { return g.isobank != null; }

    /** Is FINAO paid in Isotopes (4D1c): after monetization, except in the variant without the isobank, where FINAO stays in Aquas (water). */
    public static boolean finaoInIsotopes(GameState g) { return on(g) && !noIsobank(g); }

    /** Aquas one Isotope is worth (4D1d); 12 with the Isotope Cartel Future of any player. */
    public static int rate(GameState g) { return Futures.enabled(g) && Futures.anyHas(g, "isotopeRate12") ? 12 : 10; }

    /** Isotopes at the player's Bank: gold beads on the LEO stack. */
    public static int bank(Player p) { return p.stacks.leo.isoFtsOr0(); }

    static void addBank(Player p, int n) { p.stacks.leo.setIsoFts(bank(p) + n); }

    public static int vault(GameState g, int pi) { return g.isobank == null ? 0 : g.isobank.vaults[pi]; }

    /** The isobanker holds the medallion and keeps the faction privilege and the Bernal profits (4D2g). */
    public static boolean isobanker(GameState g, Player p) { return g.isobank != null && g.isobank.banker != null && g.isobank.banker == p.idx; }

    /** Is this Bernal of the player the isobank (it may never be voluntarily decommissioned, 4D2d)? */
    public static boolean isIsobankBernal(GameState g, Player p, String key) {
        IsobankState b = g.isobank;
        return b != null && "bernal".equals(b.kind) && b.banker != null && b.banker == p.idx && key != null && key.equals(b.key);
    }

    /** What the player can spend: Aquas and Isotopes at the Bank (each worth {@link #rate}) as currency in auctions and Negotiations (4D1). */
    public static int funds(GameState g, Player p) { return p.aquas + (on(g) ? rate(g) * bank(p) : 0); }

    /**
     * Pay {@code amount} Aquas of value: Aquas first, then Isotopes at the Bank (4D1); a bead worth more than the rest gives change in Aquas. The payee ({@code to},
     * null = the Pool) receives the Aquas and the beads.
     */
    public static void pay(GameState g, Player from, Player to, int amount) {
        check(funds(g, from) >= amount, from.name + " cannot pay " + amount + " Aquas.");
        int aq = Math.min(from.aquas, amount);
        from.aquas -= aq;
        if (to != null) to.aquas += aq;
        int rest = amount - aq;
        if (rest > 0) {
            int r = rate(g);
            int beads = (rest + r - 1) / r;
            addBank(from, -beads);
            if (to != null) addBank(to, beads);
            int change = beads * r - rest;
            from.aquas += change;
            Dice.log(g, from.name + " pays " + beads + " Isotope" + (beads == 1 ? "" : "s") + " from the Bank (" + r + " Aquas each)" + (change > 0 ? " and gets " + change + " Aquas change" : "") + ".", from.idx, null);
        }
    }

    /* ---------------------------------------------------------------------------------------------- monetization and founding */

    private static void found(GameState g, IsobankState b, String why) {
        g.isobank = b;
        if (g.contracts != null) g.contracts.exodusOpen = true; // 4D2c: the starship chit leaves the Exodus deck (in the variant without the isobank too: the contracts change as in full Module 4)
        if (noIsobank(g)) {
            Dice.log(g, "ISOTOPE MONETIZATION (" + why + "): Isotopes at the Bank are worth " + rate(g) + " Aquas and the Exodus contracts are unlocked (4D1). This game is played"
                    + " without the isobank: none is founded, and FINAO is still paid in Aquas.", null, "event");
            return;
        }
        Dice.log(g, "ISOTOPE MONETIZATION (" + why + "): FINAO now costs 1 Isotope for everyone (paid from the isovault to the speculator's), Isotopes at the Bank are worth " + rate(g)
                + " Aquas, the isobank is founded and the Exodus contracts are unlocked (4D1, 4D2).", null, "event");
    }

    /** Anchoring a Monetization Home Bernal (Lofstrom Loop / GEO Elevator Bernal at GEO) triggers monetization: the Bernal is the isobank and its owner the isobanker (4D1a). */
    static void monetizeBernal(GameState g, Player p, String key) {
        if (!enabled(g) || on(g)) return;
        IsobankState b = new IsobankState(g.players.size());
        if (noIsobank(g)) { found(g, b, p.name + " anchors a Monetization Bernal"); return; } // no isobank, no isobanker, no Isotope from the Pool
        b.kind = "bernal";
        b.node = p.stacks.get(key).node;
        b.banker = p.idx;
        b.key = key;
        b.vaults[p.idx] = 1; // from the Pool (4D2b)
        found(g, b, p.name + " anchors a Monetization Bernal");
        Dice.log(g, p.name + " is the isobanker: the starship chit lies under the Bernal, one Isotope from the Pool is in their isovault, they hold the isobanker medallion (4 VP) (4D2).", p.idx, "good");
    }

    /**
     * The first Isotope is produced at the Factory on {@code site} for {@code p}'s GW/TW thruster at their isostandard (4D1a): that bead founds the isobank in
     * {@code p}'s isovault. The starship chit goes under the Factory cube - or under an Anchored Bernal of which the Factory is a Dirtside, which is the isobank then (4D2f).
     * {@code stackKey}: the stack that just received the beads, one of which is consumed.
     */
    static void monetizeFactory(GameState g, Player p, String site, String stackKey) {
        if (!enabled(g) || on(g)) return;
        Site s = g.sites.get(site);
        IsobankState b = new IsobankState(g.players.size());
        if (noIsobank(g)) { found(g, b, p.name + " produces the first Isotope at " + GameData.get().map.name(site)); return; } // the bead stays in the stack: no isovault to found
        BernalStack.Dirtside bd = null;
        for (BernalStack.Dirtside d : BernalStack.dirtsides(g)) if (d.site().equals(site)) bd = d;
        if (bd != null) {
            Player o = g.players.get(bd.pi());
            b.kind = "bernal";
            b.node = o.stacks.get(bd.key()).node;
            b.banker = o.idx;
            b.key = bd.key();
            b.vaults[o.idx] = 1; // from the Pool
            found(g, b, p.name + " produces the first Isotope at the Dirtside " + GameData.get().map.name(site));
            Dice.log(g, o.name + " is the isobanker: the Bernal at " + GameData.get().map.name(b.node) + " is the isobank (4D2f).", o.idx, "good");
            return;
        }
        b.kind = "factory";
        b.node = site;
        b.cube = s != null && s.claim != null ? s.claim : p.idx;
        if (stackKey != null && StateOps.stackIsoFts(p, stackKey) > 0) { StateOps.addIsoFts(p, stackKey, -1); StateOps.syncFuelDry(p, stackKey); }
        b.vaults[p.idx] = 1; // the Isotope that creates the isobank (4D2b)
        found(g, b, p.name + " produces the first Isotope at " + GameData.get().map.name(site));
    }

    /** A Bernal was Anchored: with a Dirtside that includes the isobank Factory it becomes the isobank, and its owner the isobanker (4D2f). */
    static void onAnchored(GameState g, Player p, String key) {
        IsobankState b = g.isobank;
        if (b == null || !"factory".equals(b.kind) || b.node == null) return;
        if (!BernalStack.isDirtsideOf(g, p.idx, key, b.node)) return;
        b.kind = "bernal";
        b.node = p.stacks.get(key).node;
        b.banker = p.idx;
        b.key = key;
        b.cube = null;
        Dice.log(g, p.name + "'s Bernal is Anchored with the isobank Factory as a Dirtside: it is the isobank now and " + p.name + " the isobanker, with the medallion (4D2f).", p.idx, "good");
    }

    /**
     * The isobank Bernal is unanchored involuntarily (4D2h): the isobank and its Isotopes move to one of its Dirtsides (the owner of that Factory is the isobanker
     * until the Bernal is Anchored again); with no Dirtside left there is no isobank until a new one is founded.
     */
    static void onUnanchored(GameState g, Player p, String key, List<BernalStack.Dirtside> dirtsides) {
        if (!isIsobankBernal(g, p, key)) return;
        IsobankState b = g.isobank;
        if (dirtsides == null || dirtsides.isEmpty()) {
            b.kind = null;
            b.node = null;
            b.key = null;
            Dice.log(g, "The isobank Bernal is unanchored and has no Dirtside: there is no isobank until a new one is founded (4D2h). The isovaults keep their Isotopes.", p.idx, "bad");
            return;
        }
        BernalStack.Dirtside d = dirtsides.get(0);
        Site s = g.sites.get(d.site());
        b.kind = "factory";
        b.node = d.site();
        b.cube = s != null && s.claim != null ? s.claim : p.idx;
        b.banker = b.cube;
        b.key = null;
        Dice.log(g, "The isobank moves to the Dirtside Factory on " + GameData.get().map.name(d.site()) + ": " + g.players.get(b.cube).name + " is the isobanker (4D2h).", b.cube, "event");
    }

    /* ---------------------------------------------------------------------------------------------- actions */

    private static IsobankState need(GameState g) {
        check(!noIsobank(g), "This game is played without the isobank: there are no isovaults.");
        check(enabled(g) && g.isobank != null, "There is no isobank yet: isotope monetization has not happened (4D1).");
        return g.isobank;
    }

    /** Deposit {@code n} Isotopes carried by the stack {@code key} (or at the Bank, "leo", when it is the isobank's Space) into your isovault (4D2e); the beads stay for the starship. Free action. */
    public static void deposit(GameState g, String key, int n) {
        Actions.requireFree(g);
        IsobankState b = need(g);
        Player p = g.players.get(g.current);
        check(b.node != null, "There is no isobank to deliver to (4D2h).");
        check(n > 0, "Choose how many Isotopes to deposit.");
        String node = StateOps.ftNode(p, key);
        check(key.equals("leo") ? p.stacks.get(key) != null : p.stacks.get(key) != null, "No such stack.");
        check(node != null && (node.equals(b.node) || bernalDirtside(g, p, node, b)), "The stack must be at the isobank (" + GameData.get().map.name(b.node) + ") to deposit (4D2e).");
        check(p.isoStd != null, "Only your own isostandard can be deposited (4D1e): you have none yet.");
        check(StateOps.stackIsoFts(p, key) >= n, "Not enough Isotopes there.");
        StateOps.addIsoFts(p, key, -n);
        if (!key.equals("leo")) StateOps.syncFuelDry(p, key);
        b.vaults[p.idx] += n;
        Dice.log(g, p.name + " deposits " + n + " Isotope" + (n == 1 ? "" : "s") + " in their isovault at the isobank: now " + b.vaults[p.idx] + " (4D2e).", p.idx, "good");
    }

    private static boolean bernalDirtside(GameState g, Player p, String node, IsobankState b) { return false; }

    /** Withdraw {@code n} Isotopes from your isovault into the stack {@code key} at the isobank, to fuel a GW/TW thruster of your isostandard there (4D2e). Free action. */
    public static void withdraw(GameState g, String key, int n) {
        Actions.requireFree(g);
        IsobankState b = need(g);
        Player p = g.players.get(g.current);
        check(b.node != null, "There is no isobank (4D2h).");
        check(n > 0 && n <= b.vaults[p.idx], "Your isovault holds " + b.vaults[p.idx] + " Isotopes.");
        Stack s = StateOps.STACKS.contains(key) && !key.equals("leo") ? p.stacks.get(key) : null;
        check(s != null && b.node.equals(s.node), "The stack must be at the isobank (4D2e).");
        boolean ok = false;
        for (CardInst c : s.cards) if (Isotope.isGw(c) && p.isoStd != null && p.isoStd.equals(Isotope.specOf(c))) ok = true;
        check(ok, "Isotopes leave the isobank only to fuel a GW/TW thruster of your isostandard in the stack (4D2e).");
        b.vaults[p.idx] -= n;
        StateOps.addIsoFts(p, key, n);
        StateOps.syncFuelDry(p, key);
        Dice.log(g, p.name + " withdraws " + n + " Isotope" + (n == 1 ? "" : "s") + " from their isovault to fuel their thruster (4D2e).", p.idx, null);
    }

    /** The Blue/Gold Exchange (4D1d), once a Turn, free: "sell" 1 Isotope at your Bank to the Pool for 10 Aquas, or "buy" a speculator's Isotope into your isovault for 10 Aquas. */
    public static void exchange(GameState g, String mode) {
        Actions.requireFree(g);
        check(enabled(g) && g.isobank != null, "There is no isobank yet: isotope monetization has not happened (4D1).");
        IsobankState b = g.isobank;
        Player p = g.players.get(g.current);
        check(!Boolean.TRUE.equals(g.turn.exchanged), "The Blue/Gold Exchange is once a Turn (4D1d).");
        int r = rate(g);
        if ("sell".equals(mode)) {
            check(bank(p) >= 1, "You have no Isotope at your Bank to sell.");
            addBank(p, -1);
            p.aquas += r;
            Dice.log(g, p.name + " sells 1 Isotope at their Bank to the Pool for " + r + " Aquas (4D1d).", p.idx, "good");
        } else {
            check("buy".equals(mode), "Choose to sell or to buy.");
            check(p.aquas >= r, "An Isotope costs " + r + " Aquas at your Bank.");
            check(b.speculator >= 1, "The speculator's isovault is empty.");
            p.aquas -= r;
            b.speculator--;
            if (noIsobank(g)) {
                addBank(p, 1);
                Dice.log(g, p.name + " pays " + r + " Aquas for a speculator's Isotope, which goes to their Bank (4D1d; no isobank in this game).", p.idx, "good");
            } else {
                b.vaults[p.idx]++;
                Dice.log(g, p.name + " pays " + r + " Aquas for a speculator's Isotope, which goes into their isovault (4D1d).", p.idx, "good");
            }
        }
        g.turn.exchanged = true;
    }

    /** Rival Isobank (4B2f): once a Turn, exchange 1 Isotope carried by a stack at your Anchored non-Home Bernal for 6 Aquas. Free action. */
    public static void rival(GameState g, String key) {
        Actions.requireFree(g);
        Player p = g.players.get(g.current);
        check(Contracts.has(g, p, "rivalExchange") > 0, "Only the Rival Isobank contract's Ability exchanges Isotopes like this.");
        check(!Boolean.TRUE.equals(g.turn.rivalExchanged), "Once a Turn.");
        Stack s = StateOps.STACKS.contains(key) ? p.stacks.get(key) : null;
        check(s != null && StateOps.stackIsoFts(p, key) >= 1, "That stack carries no Isotope.");
        boolean at = false;
        for (String bk : BernalStack.KEYS) {
            Stack bs = p.stacks.get(bk);
            if (BernalStack.isAnchored(bs) && !BernalStack.isHomeOrbit(bs.node) && bs.node.equals(StateOps.stackNode(p, key))) at = true;
        }
        check(at, "The stack must be at one of your Anchored non-Home Bernals.");
        StateOps.addIsoFts(p, key, -1);
        StateOps.syncFuelDry(p, key);
        p.aquas += 6;
        g.turn.rivalExchanged = true;
        Dice.log(g, p.name + " exchanges 1 Isotope at their Bernal for 6 Aquas (Rival Isobank).", p.idx, "good");
    }

    /* ---------------------------------------------------------------------------------------------- FINAO after monetization (4D1c) */

    /** Does the player have an Ability that halves the FINAO cost, which lets them pay from the Bank / LEO (4A6f)? */
    static boolean finaoHalved(GameState g, Player p, boolean epic) {
        return Colonists.has(g, p, "finaoHalf") || epic && Colonists.has(g, p, "finaoEpicHalf");
    }

    /** The Isotopes the player can pay FINAO with: their isovault, with a halving Ability also the Bank, with the jars augmentation any Isotope of their stacks. */
    public static int finaoPurse(GameState g, Player p, boolean epic) {
        int n = vault(g, p.idx);
        if (finaoHalved(g, p, epic)) n += bank(p);
        if (Augmentations.ftsPayFinao(g, p)) for (String k : StateOps.STACKS) if (!k.equals("leo") && p.stacks.get(k) != null) n += StateOps.stackIsoFts(p, k);
        return n;
    }

    /** Pay {@code cost} Isotopes of FINAO: isovault first, then the Bank (halving Ability), then Isotopes of the stacks (jars); all go to the speculator's isovault. */
    public static void payFinao(GameState g, Player p, int cost, boolean epic) {
        IsobankState b = g.isobank;
        int left = cost;
        int take = Math.min(left, b.vaults[p.idx]);
        b.vaults[p.idx] -= take;
        b.speculator += take;
        left -= take;
        if (left > 0 && finaoHalved(g, p, epic)) {
            take = Math.min(left, bank(p));
            addBank(p, -take);
            b.speculator += take;
            left -= take;
        }
        if (left > 0 && Augmentations.ftsPayFinao(g, p)) {
            for (String k : StateOps.STACKS) {
                if (left <= 0) break;
                if (k.equals("leo") || p.stacks.get(k) == null) continue;
                take = Math.min(left, StateOps.stackIsoFts(p, k));
                if (take > 0) { StateOps.addIsoFts(p, k, -take); StateOps.syncFuelDry(p, k); b.speculator += take; left -= take; }
            }
        }
        check(left == 0, "FINAO costs " + cost + " Isotope: move it from your isovault to the speculator's (4D1c).");
    }

    /* ---------------------------------------------------------------------------------------------- the isototal (4E3a) */

    /** The Isotopes a player contributes: their isovault, plus 4 for each Ad Astra Future they completed (4D2b, 4E3a). */
    public static int contribution(GameState g, Player p) {
        int n = vault(g, p.idx);
        if (Futures.enabled(g) && p.stars != null) for (Player.Star s : p.stars) { Futures.Def d = Futures.def(s.card); if (d != null && d.adAstra()) n += 4; }
        return n;
    }

    /** The isototal: all the Isotopes of the seven isovaults, plus the Ad Astra Futures' 4 each. */
    public static int isototal(GameState g) {
        if (g.isobank == null) return 0;
        int n = g.isobank.speculator;
        for (Player p : g.players) n += contribution(g, p);
        return n;
    }

    /** The Isobanker Medallion's 4 VP at scoring: the isobank is an Anchored Bernal (4E2e). */
    public static int medallionVp(GameState g, int pi) {
        IsobankState b = g.isobank;
        return b != null && "bernal".equals(b.kind) && b.banker != null && b.banker == pi ? 4 : 0;
    }

    /* ---------------------------------------------------------------------------------------------- view */

    /** What the client shows: the isobank, the isovaults, the player's Bank, the exchange rate and what each action could do now. */
    public record View(String kind, String node, String name, Integer banker, Integer cube, List<Integer> vaults, int speculator, int rate, int isototal, List<Integer> bank, boolean exchanged, List<String> blocks) {}

    public static View view(GameState g) {
        IsobankState b = g.isobank;
        if (b == null) return null;
        List<Integer> vs = new ArrayList<>();
        for (int v : b.vaults) vs.add(v);
        List<Integer> bank = new ArrayList<>();
        for (Player p : g.players) bank.add(bank(p));
        return new View(b.kind, b.node, b.node == null ? null : GameData.get().map.name(b.node), b.banker, b.cube, vs, b.speculator, rate(g), isototal(g), bank, Boolean.TRUE.equals(g.turn.exchanged), new ArrayList<>());
    }
}
