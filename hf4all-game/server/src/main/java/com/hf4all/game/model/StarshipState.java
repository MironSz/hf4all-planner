package com.hf4all.game.model;

import java.util.ArrayList;
import java.util.List;

/**
 * Module 4 (4D3, 4E2f): the desperation starship ({@code GameState.starship}); null until one is launched. Its Stack lies on the commander's playmat
 * ({@code Player.Stacks.starship}) with the passengers' Colonist cards; the isofuel is the isovaults.
 */
public final class StarshipState {
    /** The commander (command medallion, 4D3b): flies it on their Turn; null once the medallion was discarded (4D3h). */
    public Integer commander;
    /** The owner of the TW thruster with the highest base thrust (propulsion medallion, 4E4c). */
    public Integer propulsion;
    /** The players with a passenger aboard, and the uid of the Colonist each brought (parallel lists, in turn order). */
    public List<Integer> passengers = new ArrayList<>();
    public List<Integer> uids = new ArrayList<>();
    /** "flying" (on the map), "oberth" (waiting two Turns at the solar oberth after the Jupiter-Sol-Jupiter exit) or "exited" (cards and Isotopes frozen) or "lost" (decommissioned: the Stack or its TW thruster is gone, Anarchy continues). */
    public String phase = "flying";
    /** The uid of the propulsion TW thruster card: when it is gone the starship is decommissioned (4D3i). */
    public Integer twUid;
    /** Module 4 (4G4): the solitaire New World victory level won by the exit ("Polynesian", "Columbus", "Viking"); null otherwise. */
    public String victory;
    /** The Space the starship is on. */
    public String node;
    /** The exit taken ("jupiter", "neptune", "oort"), once exited. */
    public String exit;
    /** Turns of the commander left at the solar oberth. */
    public Integer oberthTurns;
    /** The year whose end the Sunspot Cube moves beyond the last Seniority Disk (placed 9 years ahead at the launch, 4D3c); the game ends then. */
    public Integer endYear;
    /** The commander was dishonored at the end of the game (mutiny, 4D3h) and the medallions moved on. */
    public Boolean dishonored;
}
