/*
 * Static rule tables for the HF4A core game (rule references in brackets).
 * Glory values and the sunspot-cycle layout come from the components in the
 * official Vassal module; zone modifiers from the printed board.
 * in this repo and were chosen for this prototype.
 */
window.HF_RULES = {
  LEO: '90',
  // The cycler Space (the Lagrange burn next to LEO): Van Allen shielding against flares (K2d).
  CYCLER: '91',

  // Heliocentric zones, inner to outer (B7g). solar = Solar-Power thrust modifier
  // (H3c, null = not operational), flare = CME severity modifier (K2d).
  // glory = board position (pixels on the 5400x3619 board) of the glory chit (C7): the
  // centre of the printed glory circle (fitted to its ring of ticks on assets/board.jpg);
  // gloryVp = high-side value of the chit (low side is always 1 VP), as in the Vassal module.
  zones: [
    { id: 'mercury', name: 'Mercury', symbol: '☿', solar: 2, flare: 2, glory: [3865, 2490.5], gloryVp: 3 },
    { id: 'venus', name: 'Venus', symbol: '♀', solar: 1, flare: 1, glory: [3731.5, 2207.5], gloryVp: 2 },
    { id: 'earth', name: 'Earth', symbol: '⊕', solar: 0, flare: 0, glory: [3638.5, 1975.5], gloryVp: 2 },
    { id: 'mars', name: 'Mars', symbol: '♂', solar: -1, flare: -1, glory: [3517.5, 1599.5], gloryVp: 2 },
    { id: 'ceres', name: 'Ceres', symbol: '⚳', solar: -2, flare: -2, glory: [3265, 747.5], gloryVp: 2 },
    { id: 'jupiter', name: 'Jupiter', symbol: '♃', solar: -3, flare: -3, glory: [2994, 273.5], gloryVp: 3 },
    { id: 'saturn', name: 'Saturn', symbol: '♄', solar: -4, flare: -4, glory: [2655.5, 176.5], gloryVp: 4 },
    { id: 'uranus', name: 'Uranus', symbol: '♅', solar: -5, flare: -5, glory: [2289.5, 142.5], gloryVp: 5 },
    { id: 'neptune', name: 'Neptune', symbol: '♆', solar: null, flare: -6, glory: [1967, 154], gloryVp: 6 }
  ],

  // Heroism chits (L c): 2 VP each, awarded by vote, only with 3+ players.
  heroism: [
    { id: 'devastating', name: 'Devastating event', pos: [2700, 3487] },
    { id: 'loss', name: 'Loss of human life', pos: [2844, 3462] },
    { id: 'aiding', name: 'Aiding an opponent', pos: [2987, 3487] },
    { id: 'newbie', name: 'Newbie miscalculation', pos: [3137, 3487] }
  ],

  // Sol Sunspot Cycle (K1, D2), core placard. 12 yearly spaces clockwise from START;
  // season blue straddles START. An Event Roll is made when the cube moves onto an
  // `event` space (six event thresholds per cycle); moving from the last space back
  // to START crosses the seniority threshold.
  cycle: {
    spaces: [
      { season: 'blue' }, { season: 'blue', event: true }, { season: 'yellow' }, { season: 'yellow', event: true },
      { season: 'yellow' }, { season: 'yellow', event: true }, { season: 'red' }, { season: 'red', event: true },
      { season: 'red' }, { season: 'red', event: true }, { season: 'blue' }, { season: 'blue', event: true }
    ]
  },

  // Exploitation track (B5, I7d): stock price by number of Factories of a type.
  stockPrice: [10, 8, 5, 4],

  // Module 1 (1B9a): the Space Elevators, each built between the two Spaces marked with the elevator icon on the map
  // (node ids of the board; `a` / `b` are the two ends, either may be a Site or a Lagrange / barycenter Space).
  // MODULE 2 HOOK: the GEO Space Elevator (Earth <-> GEO 96) is built only by anchoring the GEO Elevator Bernal (2B4i, 1B9e).
  elevators: [
    { id: 'luna', name: 'Luna', a: '114', b: '116' },          // Aristarchus plateau <-> Earth-Luna L1
    { id: 'mars', name: 'Mars', a: '341', b: '260' },          // Arsia Mons caves <-> Phobos
    { id: 'saturn', name: 'Saturn', a: '1188', b: '1187' },    // Saturn Aerostat <-> Prometheus
    { id: 'uranus', name: 'Uranus', a: '685', b: '715' },      // Uranus aerostat <-> Cordelia
    { id: 'neptune', name: 'Neptune', a: '770', b: '765' },    // Neptune Aerostat <-> Despina
    { id: 'pluto', name: 'Pluto', a: '801', b: '793' },        // Pluto <-> Pluto/Charon barycenter
    { id: 'charon', name: 'Charon', a: '798', b: '793' },      // Charon <-> Pluto/Charon barycenter
    { id: 'haumea', name: 'Haumea', a: '880', b: '876' },      // Haumea <-> Haumea barycenter
    // Modules 1 + 2 (1B9e, 2B4i): built by anchoring the GEO Elevator Bernal in GEO, never by the Epic Hazard; the Earth has no Space of its own, LEO stands for it.
    { id: 'geo', name: 'GEO', a: '90', b: '96', module: 'm1+m2' }
  ],
  // Module 2 (2B, Home Orbits): the Spaces where a Bernal Stack may be anchored / a Colony built (node ids of the board).
  homeOrbits: [
    { id: 'geo', name: 'GEO', node: '96' },
    { id: 'cycler', name: 'Cycler', node: '91' },
    { id: 'sso', name: 'SSO', node: '953' },
    { id: 'l3', name: 'Earth-Sun L3', node: '957' },
    { id: 'l4', name: 'Earth-Sun L4', node: '102' },
    { id: 'l5', name: 'Earth-Sun L5', node: '117' },
    { id: 'sunEarthL1', name: 'Sun-Earth L1', node: '80' },
    { id: 'sunEarthL2', name: 'Sun-Earth L2', node: '7' }
  ],
  // Module 0 (O): the seven Ideologies of the Sol Political Assembly placard. `color` = the player colour whose faction ideology it is
  // (B6b; null for centrist), `cube` = the cube colour of a Colonist card of that Ideology (2A6c), `die` = its Purge Roll number (K2e),
  // `adj` = the Ideologies it neighbours (the six form a ring in this order; centrist touches all six; a delegate moves one step, O2b).
  // `pos` = placard picture coordinates (assembly.jpg, 1240 x 876): where the delegate cubes cluster (x, y of the first row, +-1 = rows grow down / up), where the gold star sits,
  // where the seniority disks of the 12-year legacy go (O6, the circular spot).
  ideologies: [
    { id: 'freedom', name: 'Freedom', color: 'red', cube: 'magenta', die: 1, adj: ['honor', 'individuality', 'centrist'],
      law: { name: 'Free Trade Act', text: 'A Free Market operation may sell two cards for 5 Aquas in total.' },
      scoring: '+1 VP per Factory cube', pos: { delegates: [660, 252, -1], star: [545, 170], legacy: [655, 115] } },
    { id: 'honor', name: 'Honor', color: 'white', cube: 'black', die: 2, adj: ['unity', 'freedom', 'centrist'],
      law: { name: 'Paleoconservative Directive', text: 'In a Fundraise, the Aquas gained equal the number of glory chits you hold anywhere.' },
      scoring: '+1 VP per glory chit', pos: { delegates: [915, 395, -1], star: [850, 200], legacy: [940, 285] } },
    { id: 'unity', name: 'Unity', color: 'yellow', cube: 'yellow', die: 3, adj: ['authority', 'honor', 'centrist'],
      law: { name: 'UN General Assembly', text: 'Every other Ideology with 2+ delegates also has its Law activated, but no player may lobby any Law.' },
      scoring: '+1 VP per Ideology with your delegate', pos: { delegates: [915, 485, 1], star: [850, 680], legacy: [940, 590] } },
    { id: 'authority', name: 'Authority', color: 'purple', cube: 'lilac', die: 4, adj: ['equality', 'unity', 'centrist'],
      law: { name: 'Martial Law', text: 'Once per Turn, right after the vote tally of a Fundraise, you may discard an opponent’s delegate. No change of 1st Player at the end of a cycle.' },
      scoring: '+1 VP per Claim disk', pos: { delegates: [660, 628, 1], star: [540, 725], legacy: [655, 755] } },
    { id: 'equality', name: 'Equality', color: 'green', cube: 'pale-green', die: 5, adj: ['individuality', 'authority', 'centrist'],
      law: { name: 'Research Grants', text: 'Initiating a research auction, you instead pay 1 Aqua and take the top card of a patent deck, without bonus supports or the academia hand limit.' },
      scoring: '+1 VP per Colony dome (also on Bernals)', pos: { delegates: [405, 485, 1], star: [470, 680], legacy: [375, 590] } },
    { id: 'individuality', name: 'Individuality', color: 'gray', cube: 'grey', die: 6, adj: ['freedom', 'equality', 'centrist'],
      law: { name: 'Freedom To Roam Treaty', text: 'You may treat an opponent’s Factory or Bernal as your own for On-Site Operations, factory-assist, Promotions and Space Elevators, without their permission.' },
      scoring: '+1 VP per token on Sites with Hazardous lander burns', pos: { delegates: [405, 395, -1], star: [472, 200], legacy: [375, 285] } },
    { id: 'centrist', name: 'Centrist', color: null, cube: null, die: null, adj: ['freedom', 'honor', 'unity', 'authority', 'equality', 'individuality'],
      law: { name: 'Mishap Insurance', text: 'During a pad explosion, a Faction with a delegate here gains Aquas equal to the Mass of its decommissioned card. May be lobbied only during that event.' },
      scoring: 'no change', pos: { delegates: [660, 548, -1], star: [660, 335], legacy: null } }
  ],

  // Futures (Module 1, 1D1b): the Ad Astra exits and the sunlens points are Spaces of the shared map (nodes 1068 / 1307 / 1355 are the dead-end icons of the
  // three exits, 1305 and 1352 the two sunlens Spaces); the game-only facts are listed here. An exit is taken from its `anchor`, the last real Space of its path
  // (the Spacecraft that stands there with an Ad Astra Future leaves the map); a sunlens is a Space the Star Wisp Future needs the Freighter at (VP by sunlens).
  adAstra: {
    exits: [
      { id: 'jupiter', name: 'Jupiter-Sol-Jupiter exit', node: '1068', anchor: '1067' },
      { id: 'neptune', name: 'Sol Exit Neptune (Oberth exit)', node: '1307', anchor: '776' },
      { id: 'oort', name: 'Sol Exit Oort', node: '1355', anchor: '1354' }
    ],
    sunlens: [
      { id: 'neutrino', name: 'Neutrino Sunlens', node: '1305', vp: 6 },
      { id: 'em', name: 'EM Sunlens', node: '1352', vp: 11 }
    ]
  },

  spectralTypes: {
    C: 'Carbon', S: 'Stone', M: 'Metal', V: 'Vestoid', D: 'Dark', H: 'Helium-3'
  },

  playerColors: {
    white: '#eceff4', yellow: '#f2c230', purple: '#9b6bea', green: '#43b05c', red: '#e0484a', gray: '#9aa3ad'
  },

  // Faction privileges (B6a + glossary).
  privileges: {
    blinkTelescope: { name: 'Blink Telescope', text: 'Raygun prospecting: one re-roll for the first Site of each prospect operation.' },
    dharmaRefuel: { name: 'Dharma Refuel', text: 'Your Crew gets double yield from site refuel while carrying a glory chit.' },
    felonious: { name: 'Felonious', text: 'You may commit Felonies: Claim Jump, Factory Hijack, Murder/Suicide.' },
    launchFees: { name: 'Launch Fees', text: 'Gain 1 Aqua whenever any player boosts one or more cards.' },
    marketeer: { name: 'Marketeer', text: 'You always win auction ties, even if you are not the initiator.' },
    mooncable: { name: 'Mooncable', text: 'Once per turn: dirt refuel an activated dirt thruster at LEO (7 tanks, or 1 tank for Crew).' },
    openSourceFinao: { name: 'Open Source FINAO', text: 'FINAO costs you only 3 Aquas.' },
    powersat: { name: 'Powersat', text: 'Pushable thrusters get +1 thrust at any range; safe factory-assist.' },
    secretaryGeneral: { name: 'Secretary-General', text: 'Start the game with two extra Aquas.' },
    scrumTroubleshooters: { name: 'Scrum Troubleshooters', text: 'Repair any Glitch anywhere.' },
    skunkworks: { name: 'Skunkworks', text: 'Ignore the academia hand limit for research auctions.' },
    taxes: { name: 'Taxes', text: 'Gain 1 Aqua for each Claim or Factory established by any player.' }
  },

  // Operations (I) - one per turn.
  operations: [
    { id: 'income', name: 'Income', ref: 'I1', text: 'Receive 1 Aqua.' },
    // Module 0 (O2b): replaces Income.
    { id: 'fundraise', name: 'Fundraise', ref: 'O2b', module: 'm0', text: 'Receive 1 Aqua; may elect a delegate into your faction Ideology (or one where you have a delegate); may move one delegate to an adjacent Ideology. Then the vote tally.' },
    { id: 'auction', name: 'Research Auction', ref: 'I2', text: 'Auction the top card of a patent deck. Hand limit: fewer than 4 cards.' },
    { id: 'freeMarket', name: 'Free Market', ref: 'I3', text: 'Sell a Hand card (3 Aquas) or a Black-Side card in LEO (stock price).' },
    { id: 'boost', name: 'Boost', ref: 'I4', text: 'Pay Aquas equal to Mass to bring Hand cards into LEO.' },
    { id: 'refuel', name: 'Site Refuel', ref: 'I5', text: 'ISRU refuel (1 + Hydration - ISRU FTs), factory refuel (7 FTs) or air-eater scoop.' },
    { id: 'prospect', name: 'Prospect', ref: 'I6', text: 'ISRU card on a Site: roll <= Size (Size 6+ automatic) to place a Claim.' },
    { id: 'industrialize', name: 'Industrialize', ref: 'I7', text: 'Decommission an Operational robonaut + refinery on your Claim to build a Factory.' },
    { id: 'etProduction', name: 'ET Production', ref: 'I8', text: 'Bring a Hand card into play Black-Side up at your Factory of matching spectral type.' },
    { id: 'delivery', name: 'Delivery', ref: 'I9', text: 'Send a Black-Side card from a Factory to LEO for 2 FTs per zone from Earth (+1 if Size 7+).' },
    // A card Operation (shown only while the player has the card in play).
    { id: 'mineRevival', name: 'Mine Revival', ref: 'Termite Nest', card: true, text: 'Remove the busted disk from a Site of Size 2+ where your Operational Termite Nest stands and place your Claim there.' },
    // Module 1 only (shown in the Operation grid only in a Module 1 game).
    { id: 'epicHazard', name: 'Epic Hazard', ref: '1A6', module: 'm1', text: 'Build a Space Elevator (1B9): with a Factory at one of its two Spaces and your cube (Factory, Freighter or Mobile Factory) at the other, make a Hazard Roll (or pay FINAO). On a 1 the elevator is not built and the cube is decommissioned.' },
    // Module 2 (Colonization): Anchoring a Bernal (2A5) and the Dirtside Ascent (2A7f).
    { id: 'anchor', name: 'Anchor', ref: '2A5', module: 'm2', text: 'Anchor an Operational Bernal: its supports and radiators are decommissioned and a Colony dome goes on it. In a Home Orbit it becomes your Home Bernal (the Bank), else the Factories Adjacent to it become its Dirtsides.' },
    { id: 'nanofacture', name: 'Nanofacture', ref: '1A7', module: 'm1+m2', text: 'With a promoted Freighter: decommission an Operational robonaut, refinery and their supports at an Anchored Bernal (not your Home Bernal) to create a Mobile Factory cube there.' },
    { id: 'homestead', name: 'Homesteading', ref: '2A4', module: 'm2', text: 'Return a Black-Side card from your Bank to the bottom of its deck, place a Colony dome on one of your Factories and send a Colonist back to the queue; then exomigrate.' },
    { id: 'dirtsideAscent', name: 'Dirtside Ascent', ref: '2A7f', module: 'm2', text: 'Move any or all cards of a stack on a Dirtside Site up to its Anchored Bernal.' },
    // Module 4 (blue-font rules: with Modules 1 and 2): augmentations.
    { id: 'implant', name: 'Implant', ref: '4C4', module: 'm4', text: 'At an Anchored Bernal, with a BEO Colony owned since the start of your Turn: place augmentation chits whose cybernetics icons are in your portfolio on Colocated Colonists (after taking others off, juggling).' },
    { id: 'promote', name: 'Promotion', ref: '1A5', module: 'm1', text: 'Flip a Freighter or GW thruster on its Black-Side to its Purple-Side at a Colony of the type its dome icon shows (an opponent’s Colony needs their permission, N6).' }
  ]
};
