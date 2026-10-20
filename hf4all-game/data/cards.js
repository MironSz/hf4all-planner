/*
 * HF4A core-game patent cards (77) and Crew cards (6), transcribed from the card
 * faces in the official Vassal module (released with permission from ION/SMG), and
 * the 14 Module 1 (Terawatt) cards: decks "gw" (7 GW/TW thrusters) and "freighter"
 * (7 Freighters), listed after the six core decks.
 * Ids are the printed card numbers (CT044F / CT044R -> "CT044"; Module 1: "M1W156").
 *
 * The object below is strict JSON so tools/extract_cards.py can read it.
 *
 * Side format (`w` = White-Side, `b` = Black-Side, each complete):
 *   name, mass, rad (rad-hardness), spec (spectral type)
 *   thrust  { t: base thrust, f: fuel consumption, g: "dirt"|"water"|"isotope" (module cards),
 *             ab: afterburn steps, push: pushable, pivots: bonus pivots }
 *   isru    { r: rating, k: "raygun"|"buggy"|"missile" ("a+b" = several platforms) }
 *   req     { gen: [subtypes], reactor: [subtypes], therms: n }        supports needed
 *   prov    { gen: ["pulsed","electric"], reactor: ["stationary","burst","exotic"] }
 *   mod     { thrust, fuelMul, solar }   movement-modifying support (wrench triangle)
 *   solar   Solar-Powered card; sail: DeCom in aerobrakes (sails)
 *   radiators: mass/rad/therms = heavy orientation, light: { mass, rad, therms }
 *   ab      ability keys used by the engine; text = ability text printed on the card
 *           (Freighter keys, used by the Freighter's movement: solarLimit "ceres"|"jupiter" = without a
 *           Powersat the Freighter moves out only as far as that zone; factoryThrust n = +n thrust if its
 *           move starts on a Factory; flareImmune / beltImmune; beltStartThrust n = +n net thrust if its move
 *           starts on a radiation belt; landBelow s = lifts off / lands on Sites smaller than size s without
 *           factory-assist)
 *   vassal  the card's entry name in the Vassal module (used to find its images)
 *
 * Module 1 cards (`"module": "m1"`, decks "gw" and "freighter") have no White-Side: side
 * `b` is the Black-Side and `p` the Purple-Side. Hand and auction show the front side
 * (`w` if the card has one, else `b`). `images` ({b, p}) names the card face files inside
 * the Vassal module (images/Card-NNN.jpg) for tools/extract_cards.py; core cards find theirs
 * through `vassal`. A Black-Side or Purple-Side uses the fields above plus:
 *   kind    the title bar: "GW Thruster", "TW Thruster", "Freighter" or "Freighter Fleet"
 *   dome    Black-Side only, the promotion colony: {k: "spectral", spec: "M"} = a colony on
 *           a Site of that spectral type, {k: "push"} = a push colony (other kinds of the
 *           module: submarine, astrobiology, atmospheric)
 *   freighter { load: Load-limit, pivots: Bonus Pivots, factoryOnly: true = "Factory loading
 *           only" }
 *   thrust.abGain   a GW Thruster's afterburn "+X": the thrust gained; thrust.ab is the number
 *           of steps it costs (always 1)
 *   req.reactors    how many reactor supports are needed, each of any subtype in req.reactor
 *           (default 1; M1W161's Purple-Side needs two, rule 1C3a)
 *   future  the Futures text; Futures are not played, it is for display only
 */
window.HF_CARDS = {
"source": "Transcribed from High_frontier4_1.6.1.vmod (Vassal module by Stefano Tine', with permission from ION/SMG)",
"decks": {
"thruster": [
 {"id": "CT044", "vassal": "Metastable Helium",
  "w": {"name": "Metastable Helium", "mass": 1, "rad": 0, "spec": "V", "req": {"reactor": ["exotic"], "therms": 1}, "thrust": {"t": 5, "f": 1, "g": "water", "ab": 1}},
  "b": {"name": "n-6Li Microfission", "mass": 1, "rad": 8, "spec": "V", "req": {"reactor": ["exotic"], "therms": 1}, "thrust": {"t": 5, "f": 0.5, "g": "water", "ab": 1}}},
 {"id": "CT045", "vassal": "Hall Effect",
  "w": {"name": "Hall Effect", "mass": 2, "rad": 5, "spec": "C", "req": {"gen": ["electric"]}, "thrust": {"t": 3, "f": 2, "g": "water", "push": true}},
  "b": {"name": "Ion Drive", "mass": 1, "rad": 5, "spec": "C", "req": {"gen": ["electric"]}, "thrust": {"t": 2, "f": 0.5, "g": "water", "push": true, "pivots": 1}}},
 {"id": "CT046", "vassal": "De Laval Nozzle",
  "w": {"name": "De Laval Nozzle", "mass": 0, "rad": 6, "spec": "M", "req": {"reactor": ["stationary", "burst"]}, "thrust": {"t": 5, "f": 4, "g": "water", "ab": 2}},
  "b": {"name": "Magnetic Nozzle", "mass": 0, "rad": 5, "spec": "M", "req": {"reactor": ["stationary"]}, "thrust": {"t": 3, "f": 1, "g": "water", "ab": 3}}},
 {"id": "CT047", "vassal": "Ponderomotive VASIMR",
  "w": {"name": "Ponderomotive VASIMR", "mass": 1, "rad": 4, "spec": "V", "req": {"gen": ["pulsed"]}, "thrust": {"t": 3, "f": 1, "g": "water", "ab": 1, "push": true}},
  "b": {"name": "Pulsed Plasmoid", "mass": 1, "rad": 5, "spec": "V", "solar": true, "thrust": {"t": 3, "f": 1, "g": "dirt", "push": true}}},
 {"id": "CT048", "vassal": "Rh Solar Moth",
  "w": {"name": "Re Solar Moth", "mass": 0, "rad": 5, "spec": "D", "solar": true, "thrust": {"t": 3, "f": 4, "g": "water", "ab": 2, "push": true}},
  "b": {"name": "Colliding Beam H-B Fusion", "mass": 2, "rad": 5, "spec": "D", "req": {"gen": ["electric"], "therms": 1}, "thrust": {"t": 3, "f": 0.1, "g": "water", "ab": 2, "pivots": 1}}},
 {"id": "CT049", "vassal": "Photon Kite Sail",
  "w": {"name": "Photon Kite Sail", "mass": 0, "rad": 0, "spec": "C", "solar": true, "sail": true, "ab": {"flareImmune": true, "beltImmune": true}, "text": "DeCom. Immune to Flare & Belt Rolls.", "thrust": {"t": 0, "f": 0, "g": "water", "push": true, "pivots": 1}},
  "b": {"name": "Mag Sail", "mass": 0, "rad": 4, "spec": "C", "solar": true, "sail": true, "magSail": true, "text": "DeCom. Each Radiation Belt entered = Bonus Burn.", "thrust": {"t": 1, "f": 0, "g": "water", "push": true, "pivots": 1}}},
 {"id": "CT050", "vassal": "Photon Heliogyro",
  "w": {"name": "Photon Heliogyro", "mass": 0, "rad": 1, "spec": "C", "solar": true, "sail": true, "ab": {"flareImmune": true, "beltImmune": true}, "text": "DeCom. Immune to Flare & Belt Rolls.", "thrust": {"t": 0, "f": 0, "g": "water", "push": true, "pivots": 1}},
  "b": {"name": "Electric Sail", "mass": 0, "rad": 2, "spec": "C", "solar": true, "sail": true, "ab": {"flareImmune": true, "beltImmune": true}, "text": "DeCom. Immune to Flare & Belt Rolls.", "thrust": {"t": 2, "f": 0, "g": "water", "push": true, "pivots": 1}}},
 {"id": "CT051", "vassal": "Monoatomic Plug Nozzle",
  "w": {"name": "Monatomic Plug Nozzle", "mass": 0, "rad": 6, "spec": "M", "req": {"reactor": ["stationary"]}, "thrust": {"t": 4, "f": 3, "g": "water", "ab": 1}},
  "b": {"name": "Vortex Confined Nozzle", "mass": 0, "rad": 7, "spec": "M", "req": {"reactor": ["stationary"]}, "thrust": {"t": 4, "f": 2, "g": "water", "ab": 1}}},
 {"id": "CT052", "vassal": "Ablative Plate",
  "w": {"name": "Ablative Plate", "mass": 1, "rad": 7, "spec": "V", "req": {"reactor": ["burst", "exotic"]}, "thrust": {"t": 2, "f": 2, "g": "water", "ab": 1, "push": true}},
  "b": {"name": "Ablative Nozzle", "mass": 0, "rad": 8, "spec": "V", "req": {"reactor": ["stationary", "burst", "exotic"]}, "thrust": {"t": 3, "f": 2, "g": "water", "ab": 1, "push": true}}},
 {"id": "CT053", "vassal": "Mass Driver",
  "w": {"name": "Mass Driver", "mass": 3, "rad": 8, "spec": "M", "req": {"gen": ["pulsed"]}, "thrust": {"t": 4, "f": 3, "g": "dirt", "push": true}},
  "b": {"name": "MPD T-wave", "mass": 1, "rad": 9, "spec": "M", "req": {"gen": ["pulsed"]}, "thrust": {"t": 2, "f": 0.5, "g": "dirt", "push": true}}},
 {"id": "CT054", "vassal": "Dumbo",
  "w": {"name": "Dumbo", "mass": 0, "rad": 7, "spec": "S", "req": {"reactor": ["stationary", "burst"]}, "thrust": {"t": 6, "f": 5, "g": "water", "ab": 1}},
  "b": {"name": "Timberwind", "mass": 0, "rad": 7, "spec": "S", "req": {"reactor": ["stationary", "burst", "exotic"]}, "thrust": {"t": 5, "f": 3, "g": "water", "ab": 1}}},
 {"id": "CT055", "vassal": "Pulsed Inductive",
  "w": {"name": "Pulsed Inductive", "mass": 1, "rad": 5, "spec": "C", "req": {"gen": ["pulsed"]}, "thrust": {"t": 4, "f": 2, "g": "water", "push": true}},
  "b": {"name": "Dual-Stage 4-Grid", "mass": 0, "rad": 5, "spec": "C", "req": {"gen": ["electric"]}, "thrust": {"t": 2, "f": 0.3333333333333333, "g": "water", "push": true, "pivots": 1}}}
],
"robonaut": [
 {"id": "CB056", "vassal": "Neutral Beam",
  "w": {"name": "Neutral Beam", "mass": 2, "rad": 5, "spec": "S", "isru": {"r": 2, "k": "raygun"}, "req": {"gen": ["pulsed"]}},
  "b": {"name": "D-D Inertial Fusion", "mass": 1, "rad": 4, "spec": "S", "isru": {"r": 1, "k": "missile"}, "req": {"gen": ["pulsed"], "therms": 2}, "thrust": {"t": 3, "f": 0.5, "g": "water", "ab": 1}}},
 {"id": "CB057", "vassal": "Cat Fusion Z-pinch Torch",
  "w": {"name": "Cat Fusion Z-pinch Torch", "mass": 0, "rad": 2, "spec": "D", "isru": {"r": 2, "k": "buggy"}, "req": {"reactor": ["exotic"], "therms": 1}},
  "b": {"name": "H-B Cat Inertial", "mass": 2, "rad": 2, "spec": "D", "isru": {"r": 0, "k": "missile"}, "req": {"reactor": ["exotic"], "therms": 1}, "thrust": {"t": 4, "f": 0.3333333333333333, "g": "water", "ab": 1}}},
 {"id": "CB058", "vassal": "Nuclear Drill",
  "w": {"name": "Nuclear Drill", "mass": 1, "rad": 6, "spec": "D", "isru": {"r": 3, "k": "missile"}, "req": {"reactor": ["stationary"]}, "thrust": {"t": 5, "f": 4, "g": "water", "ab": 1, "push": true}},
  "b": {"name": "Helical Railgun", "mass": 2, "rad": 8, "spec": "D", "isru": {"r": 0, "k": "raygun+missile"}, "req": {"gen": ["pulsed"]}, "thrust": {"t": 5, "f": 4, "g": "dirt", "push": true}}},
 {"id": "CB059", "vassal": "Flywheel Tractor",
  "w": {"name": "Flywheel Tractor", "mass": 0, "rad": 5, "spec": "D", "isru": {"r": 3, "k": "buggy"}, "req": {"gen": ["electric"]}},
  "b": {"name": "Electrophoretic Sandworm", "mass": 1, "rad": 5, "spec": "D", "isru": {"r": 1, "k": "buggy"}}},
 {"id": "CB060", "vassal": "Kuck Mosquito",
  "w": {"name": "Kuck Mosquito", "mass": 0, "rad": 6, "spec": "D", "isru": {"r": 3, "k": "missile"}, "req": {"reactor": ["burst"]}, "thrust": {"t": 10, "f": 8, "g": "water", "ab": 2}},
  "b": {"name": "Ablative Laser", "mass": 0, "rad": 6, "spec": "D", "solar": true, "isru": {"r": 2, "k": "missile"}, "thrust": {"t": 3, "f": 1, "g": "water", "ab": 3, "push": true}}},
 {"id": "CB061", "vassal": "Rock Splitter",
  "w": {"name": "Rock Splitter", "mass": 0, "rad": 5, "spec": "V", "isru": {"r": 4, "k": "buggy"}, "req": {"gen": ["electric"]}},
  "b": {"name": "MagBeam", "mass": 1, "rad": 5, "spec": "V", "solar": true, "isru": {"r": 3, "k": "raygun+missile"}, "ab": {"pushThrust": 3, "pushIsru": -1}, "text": "-1 ISRU, +3 thrust if pushed by Powersat.", "thrust": {"t": 4, "f": 1, "g": "water", "ab": 1, "push": true}}},
 {"id": "CB062", "vassal": "MET Steamer",
  "w": {"name": "MET Steamer", "mass": 1, "rad": 4, "spec": "C", "isru": {"r": 2, "k": "missile"}, "req": {"gen": ["electric"]}, "thrust": {"t": 5, "f": 4, "g": "water", "ab": 1, "push": true}},
  "b": {"name": "Nanobot", "mass": 0, "rad": 5, "spec": "C", "isru": {"r": 1, "k": "buggy"}}},
 {"id": "CB063", "vassal": "Blackbody-pumped Laser",
  "w": {"name": "Blackbody-pumped Laser", "mass": 0, "rad": 5, "spec": "S", "isru": {"r": 2, "k": "raygun"}, "req": {"reactor": ["stationary", "burst"], "therms": 1}},
  "b": {"name": "Fissile Aerosol Laser", "mass": 0, "rad": 7, "spec": "S", "isru": {"r": 2, "k": "raygun"}, "req": {"therms": 1}}},
 {"id": "CB064", "vassal": "Tungsten Resistojet",
  "w": {"name": "Tungsten Resistojet", "mass": 0, "rad": 5, "spec": "M", "isru": {"r": 3, "k": "missile"}, "req": {"gen": ["electric"]}, "thrust": {"t": 5, "f": 4, "g": "water", "ab": 1, "push": true}},
  "b": {"name": "MITEE Arcjet", "mass": 0, "rad": 4, "spec": "M", "isru": {"r": 1, "k": "missile"}, "req": {"gen": ["electric"]}, "thrust": {"t": 4, "f": 2, "g": "water", "ab": 2, "push": true}}},
 {"id": "CB065", "vassal": "Solar-pumped MHD Exciplex Laser",
  "w": {"name": "Solar-pumped MHD Exciplex Laser", "mass": 3, "rad": 4, "spec": "C", "isru": {"r": 2, "k": "raygun"}, "req": {"therms": 2}},
  "b": {"name": "Quantum Cascade Laser", "mass": 1, "rad": 5, "spec": "C", "isru": {"r": 0, "k": "raygun"}, "req": {"gen": ["electric"], "therms": 1}}},
 {"id": "CB066", "vassal": "Free Electron Laser",
  "w": {"name": "Free Electron Laser", "mass": 2, "rad": 4, "spec": "S", "isru": {"r": 1, "k": "raygun"}, "req": {"gen": ["pulsed"], "therms": 1}},
  "b": {"name": "Wakefield e-beam", "mass": 0, "rad": 5, "spec": "S", "isru": {"r": 1, "k": "missile"}, "req": {"gen": ["pulsed"]}, "thrust": {"t": 4, "f": 2, "g": "dirt", "ab": 2}}},
 {"id": "CB067", "vassal": "Phase-Locked Diode Laser",
  "w": {"name": "Phase-Locked Diode Laser", "mass": 1, "rad": 3, "spec": "C", "isru": {"r": 3, "k": "raygun"}, "req": {"gen": ["electric"]}},
  "b": {"name": "Lorentz-Propelled Microprobe", "mass": 0, "rad": 3, "spec": "C", "isru": {"r": 3, "k": "raygun"}, "ab": {"reroll": true}, "text": "NANITES: One re-roll if fail 1 or more size rolls."}}
],
"refinery": [
 {"id": "CF068", "vassal": "Atomic Layer Deposition",
  "w": {"name": "Atomic Layer Deposition", "mass": 2, "rad": 2, "spec": "V", "req": {"gen": ["electric"]}},
  "b": {"name": "Ilmenite Semiconductor Film", "mass": 2, "rad": 6, "spec": "V", "ab": {"powersatOnIndustrialize": "size8"}, "text": "POWER GIRDLE: If used to industrialize a non-atmospheric site of size 8+, you permanently gain the Powersat faction privilege."}},
 {"id": "CF069", "vassal": "Carbo-Chlorination",
  "w": {"name": "Carbo-Chlorination", "mass": 2, "rad": 4, "spec": "V", "req": {"gen": ["electric"]}},
  "b": {"name": "Solar Carbotherm", "mass": 2, "rad": 5, "spec": "V", "ab": {"arcology": true}, "text": "ARCOLOGY: Decommissioning of a robonaut is not needed when this is used to industrialize in the Mercury, Venus and Earth zones."}},
 {"id": "CF070", "vassal": "CVD Molding",
  "w": {"name": "CVD Molding", "mass": 3, "rad": 5, "spec": "M"},
  "b": {"name": "Carbonyl Volatilization", "mass": 2, "rad": 5, "spec": "M", "ab": {"sizeRoll": {"mod": -3, "spec": "S"}}, "text": "THORIUM BREEDER: -3 to Colocated size rolls on S Sites."}},
 {"id": "CF071", "vassal": "Fluidized Bed",
  "w": {"name": "Fluidized Bed", "mass": 3, "rad": 4, "spec": "V", "req": {"gen": ["electric"]}},
  "b": {"name": "Atmospheric Scoop", "mass": 1, "rad": 5, "spec": "V", "req": {"gen": ["electric"]}, "ab": {"airEater": true, "scoopHydration": 2}, "text": "SCOOP: If operational, this card makes adjacent or co-located aerostat sites into Hydration 2."}},
 {"id": "CF072", "vassal": "Magma Electrolysis",
  "w": {"name": "Magma Electrolysis", "mass": 3, "rad": 3, "spec": "V", "req": {"gen": ["electric"]}},
  "b": {"name": "Ionosphere Lasing", "mass": 2, "rad": 6, "spec": "V", "ab": {"powersatOnIndustrialize": "atmo"}, "text": "IONOSAT: If used to industrialize an Atmospheric Site, permanently gain the Powersat faction privilege."}},
 {"id": "CF073", "vassal": "Basalt Fiber Spinning",
  "w": {"name": "Basalt Fiber Spinning", "mass": 3, "rad": 5, "spec": "S", "req": {"reactor": ["stationary", "burst", "exotic"]}},
  "b": {"name": "Von Neumann Santa Claus Machine", "mass": 2, "rad": 5, "spec": "S", "ab": {"assay": true}, "text": "DIVINING NUBOTS: -1 ISRU for Colocated ISRU platform."}},
 {"id": "CF074", "vassal": "Electroforming",
  "w": {"name": "Electroforming", "mass": 3, "rad": 3, "spec": "M", "req": {"gen": ["electric"]}},
  "b": {"name": "Impact Mold Sinter", "mass": 3, "rad": 5, "spec": "M", "ab": {"sizeRoll": {"mod": -1}}, "text": "FOAMED NICKEL: -1 to Colocated size rolls."}},
 {"id": "CF075", "vassal": "ISRU Sabatier",
  "w": {"name": "ISRU Sabatier", "mass": 3, "rad": 4, "spec": "V", "req": {"gen": ["electric"]}},
  "b": {"name": "Biophytolytic Algal Farm", "mass": 3, "rad": 5, "spec": "V", "ab": {"sizeRoll": {"mod": -2, "spec": "D"}}, "text": "COMET LICHEN: -2 to Colocated size rolls on D Sites."}},
 {"id": "CF076", "vassal": "Froth Flotation",
  "w": {"name": "Froth Flotation", "mass": 3, "rad": 5, "spec": "D", "req": {"gen": ["electric"]}},
  "b": {"name": "Femtochemistry", "mass": 2, "rad": 8, "spec": "D", "ab": {"scavenging": true}, "text": "SCAVENGING: If Colocated, doubles FTs during site refuel."}},
 {"id": "CF077", "vassal": "Foamglass Sintering",
  "w": {"name": "Foamglass Sintering", "mass": 3, "rad": 4, "spec": "D", "req": {"gen": ["electric"]}},
  "b": {"name": "Laser-heated Pedestal Growth", "mass": 1, "rad": 5, "spec": "D", "req": {"gen": ["electric"]}, "ab": {"sizeRoll": {"mod": -1, "raygun": true}}, "text": "SUPERLENS: -1 to all Colocated raygun size rolls."}},
 {"id": "CF078", "vassal": "In-Situ Leaching",
  "w": {"name": "In-Situ Leaching", "mass": 3, "rad": 3, "spec": "D", "req": {"reactor": ["stationary", "burst", "exotic"]}},
  "b": {"name": "Termite Nest", "mass": 1, "rad": 3, "spec": "D", "req": {"reactor": ["stationary", "burst", "exotic"]}, "ab": {"mineRevival": true}, "text": "MINE REVIVAL: As an op, remove a busted disk and place Claim on a Colocated Site of Size 2+."}},
 {"id": "CF079", "vassal": "Supercritical Drying",
  "w": {"name": "Supercritical Drying", "mass": 1, "rad": 5, "spec": "H", "req": {"reactor": ["exotic"]}},
  "b": {"name": "Solid Flame", "mass": 0, "rad": 5, "spec": "H", "req": {"reactor": ["exotic"]}, "ab": {"jellybots": true}, "text": "JELLYBOTS: Colocated industrialization is a free action."}}
],
"reactor": [
 {"id": "CX080", "vassal": "Pebble Bed Fission",
  "w": {"name": "Pebble Bed Fission", "mass": 1, "rad": 6, "spec": "S", "prov": {"reactor": ["stationary"]}, "req": {"therms": 1}, "mod": {"thrust": 4, "fuelMul": 1}},
  "b": {"name": "VCR Light Bulb Fission", "mass": 0, "rad": 6, "spec": "S", "prov": {"reactor": ["stationary"]}, "req": {"therms": 1}, "mod": {"thrust": 2, "fuelMul": 0.5}}},
 {"id": "CX081", "vassal": "Project Orion",
  "w": {"name": "Project Orion", "mass": 6, "rad": 8, "spec": "S", "prov": {"reactor": ["burst"]}, "req": {"therms": 1}, "mod": {"thrust": 7, "fuelMul": 1}},
  "b": {"name": "Project Valkyrie", "mass": 1, "rad": 9, "spec": "S", "prov": {"reactor": ["burst"]}, "req": {"reactor": ["exotic"], "therms": 3}, "mod": {"thrust": 8, "fuelMul": 0.25}, "ab": {"valkyrie": true}, "text": "When activated, Decommission colocated cards with Rad-Hard < 4."}},
 {"id": "CX082", "vassal": "Supercritical Water Fission",
  "w": {"name": "Supercritical Water Fission", "mass": 1, "rad": 7, "spec": "V", "prov": {"reactor": ["stationary"]}, "req": {"therms": 2}, "mod": {"thrust": 3, "fuelMul": 1}},
  "b": {"name": "H-6Li Fusor", "mass": 0, "rad": 4, "spec": "V", "prov": {"reactor": ["stationary", "burst"]}, "mod": {"thrust": 2, "fuelMul": 1}}},
 {"id": "CX083", "vassal": "Mini-Mag RF Paul Trap",
  "w": {"name": "Mini-Mag RF Paul Trap", "mass": 1, "rad": 2, "spec": "C", "prov": {"reactor": ["exotic"]}, "mod": {"thrust": -3, "fuelMul": 1}, "ab": {"airEater": true, "scoopIsru": -2}, "text": "SCOOP: -2 ISRU for Colocated ISRU platforms at Aerostat Sites."},
  "b": {"name": "Ultracold Neutrons", "mass": 1, "rad": 5, "spec": "C", "prov": {"reactor": ["exotic", "burst"]}, "ab": {"airEater": true, "scoopIsru": -2}, "text": "SCOOP: -2 ISRU for Colocated ISRU platforms at Aerostat Sites."}},
 {"id": "CX084", "vassal": "D-T Fusion Tokamak",
  "w": {"name": "D-T Fusion Tokamak", "mass": 3, "rad": 5, "spec": "H", "prov": {"reactor": ["stationary"]}, "req": {"therms": 2}, "mod": {"thrust": 3, "fuelMul": 0.5}},
  "b": {"name": "Antimatter GDM", "mass": 0, "rad": 9, "spec": "H", "prov": {"reactor": ["exotic", "burst", "stationary"]}, "req": {"therms": 3}, "mod": {"thrust": 0, "fuelMul": 0.25}}},
 {"id": "CX085", "vassal": "Lyman Alpha Trap",
  "w": {"name": "Lyman Alpha Trap", "mass": 2, "rad": 4, "spec": "S", "prov": {"reactor": ["exotic", "burst"]}, "mod": {"thrust": -2, "fuelMul": 1}},
  "b": {"name": "Free Radical Hydrogen Trap", "mass": 0, "rad": 4, "spec": "S", "prov": {"reactor": ["exotic", "burst"]}, "req": {"therms": 1}, "mod": {"thrust": 0, "fuelMul": 0.5}}},
 {"id": "CX086", "vassal": "Penning Trap",
  "w": {"name": "Penning Trap", "mass": 2, "rad": 3, "spec": "H", "prov": {"reactor": ["exotic", "burst"]}},
  "b": {"name": "3He-D Fusion Mirror Cell", "mass": 1, "rad": 5, "spec": "H", "prov": {"reactor": ["stationary"]}, "req": {"therms": 1}, "mod": {"thrust": 0, "fuelMul": 0.25}}},
 {"id": "CX087", "vassal": "D-D Fusion Magneto-Inertial",
  "w": {"name": "D-D Fusion Magneto-Inertial", "mass": 1, "rad": 3, "spec": "D", "solar": true, "prov": {"reactor": ["burst"]}, "mod": {"thrust": 2, "fuelMul": 1, "solar": true}},
  "b": {"name": "H-B Fusion Reciprocating Plasmoid", "mass": 0, "rad": 7, "spec": "D", "prov": {"reactor": ["burst"]}, "req": {"therms": 3}, "mod": {"thrust": 4, "fuelMul": 0.5}}},
 {"id": "CX088", "vassal": "Rubbia Thin Film Fission Hohlraum",
  "w": {"name": "Rubbia Thin Film Fission Hohlraum", "mass": 1, "rad": 5, "spec": "M", "prov": {"reactor": ["stationary"]}, "req": {"therms": 1}, "mod": {"thrust": 0, "fuelMul": 0.5}},
  "b": {"name": "Positronium Bottle", "mass": 0, "rad": 9, "spec": "M", "prov": {"reactor": ["stationary", "exotic"]}, "req": {"therms": 1}, "mod": {"thrust": 0, "fuelMul": 0.5}}},
 {"id": "CX089", "vassal": "Metallic Hydrogen",
  "w": {"name": "Metallic Hydrogen", "mass": 0, "rad": 2, "spec": "V", "prov": {"reactor": ["burst"]}, "req": {"therms": 2}, "mod": {"thrust": 4, "fuelMul": 1}},
  "b": {"name": "Fission-augmented D-T Inertial Fusion", "mass": 1, "rad": 7, "spec": "V", "prov": {"reactor": ["burst"]}, "req": {"therms": 2}, "mod": {"thrust": 7, "fuelMul": 1}}},
 {"id": "CX090", "vassal": "Cermet NERVA Fission",
  "w": {"name": "Cermet NERVA Fission", "mass": 1, "rad": 7, "spec": "S", "prov": {"reactor": ["stationary"]}, "mod": {"thrust": 3, "fuelMul": 1}},
  "b": {"name": "Pulsed NTR Fission", "mass": 0, "rad": 7, "spec": "S", "prov": {"reactor": ["stationary", "burst"]}, "req": {"therms": 5}, "mod": {"thrust": 0, "fuelMul": 0.25}}},
 {"id": "CX091", "vassal": "D-T Gun Fusion",
  "w": {"name": "D-T Gun Fusion", "mass": 1, "rad": 9, "spec": "H", "prov": {"reactor": ["burst"]}, "req": {"gen": ["pulsed"]}, "mod": {"thrust": 1, "fuelMul": 0.25}},
  "b": {"name": "Macron Blowpipe Fusion", "mass": 0, "rad": 10, "spec": "H", "prov": {"reactor": ["exotic", "burst", "stationary"]}, "req": {"gen": ["pulsed"]}, "mod": {"thrust": 0, "fuelMul": 0.1}}}
],
"radiator": [
 {"id": "CD092", "vassal": "Bubble Membrane",
  "w": {"name": "Bubble Membrane", "spec": "C", "mass": 1, "rad": 0, "therms": 2, "light": {"mass": 0, "rad": 1, "therms": 1}},
  "b": {"name": "Electrostatic Membrane", "spec": "C", "mass": 1, "rad": 2, "therms": 3, "light": {"mass": 0, "rad": 3, "therms": 1}}},
 {"id": "CD093", "vassal": "SS / NaK Pumped Loop",
  "w": {"name": "SS / NaK Pumped Loop", "spec": "M", "mass": 4, "rad": 0, "therms": 3, "light": {"mass": 2, "rad": 1, "therms": 2}},
  "b": {"name": "Hula-Hoop", "spec": "M", "mass": 2, "rad": 6, "therms": 3, "light": {"mass": 1, "rad": 6, "therms": 2}}},
 {"id": "CD094", "vassal": "Microtube Array",
  "w": {"name": "Microtube Array", "spec": "C", "mass": 3, "rad": 0, "therms": 3, "light": {"mass": 2, "rad": 1, "therms": 2}},
  "b": {"name": "Marangoni Flow", "spec": "C", "mass": 1, "rad": 1, "therms": 3, "light": {"mass": 0, "rad": 2, "therms": 2}}},
 {"id": "CD095", "vassal": "Ti / K Heat Pipe",
  "w": {"name": "Ti / K Heat Pipe", "spec": "M", "mass": 4, "rad": 2, "therms": 2, "light": {"mass": 2, "rad": 3, "therms": 1}},
  "b": {"name": "Flux-pinned Superthermal", "spec": "M", "mass": 2, "rad": 5, "therms": 3, "light": {"mass": 1, "rad": 5, "therms": 1}}},
 {"id": "CD096", "vassal": "Salt-cooled Reflux Tube",
  "w": {"name": "Salt-cooled Reflux Tube", "spec": "C", "mass": 4, "rad": 4, "therms": 3, "light": {"mass": 3, "rad": 4, "therms": 2}},
  "b": {"name": "Buckytube Filament", "spec": "C", "mass": 1, "rad": 3, "therms": 3, "light": {"mass": 0, "rad": 4, "therms": 2}}},
 {"id": "CD097", "vassal": "ETHER Charged Dust",
  "w": {"name": "ETHER Charged Dust", "spec": "M", "mass": 2, "rad": 1, "therms": 2, "light": {"mass": 1, "rad": 1, "therms": 1}},
  "b": {"name": "Curie Point", "spec": "M", "mass": 1, "rad": 3, "therms": 3, "light": {"mass": 0, "rad": 5, "therms": 1}}},
 {"id": "CD098", "vassal": "Mo / Li Heat Pipe",
  "w": {"name": "Mo / Li Heat Pipe", "spec": "M", "mass": 2, "rad": 1, "therms": 3, "light": {"mass": 1, "rad": 2, "therms": 2}},
  "b": {"name": "Tin Droplet", "spec": "M", "mass": 1, "rad": 2, "therms": 3, "light": {"mass": 0, "rad": 3, "therms": 2}}},
 {"id": "CD099", "vassal": "Magnetocaloric Refrigerator",
  "w": {"name": "Magnetocaloric Refrigerator", "spec": "S", "mass": 3, "rad": 6, "therms": 4, "light": {"mass": 2, "rad": 6, "therms": 3}, "req": {"gen": ["electric"]}, "text": "This card can cool its own supports."},
  "b": {"name": "Nuclear Fuel Spin Polarizer", "spec": "S", "mass": 1, "rad": 4, "therms": 2, "light": {"mass": 0, "rad": 5, "therms": 1}}},
 {"id": "CD100", "vassal": "Dielectric X-ray Window",
  "w": {"name": "Dielectric X-ray Window", "spec": "D", "mass": 5, "rad": 7, "therms": 3, "light": {"mass": 4, "rad": 7, "therms": 2}},
  "b": {"name": "Graphene Crystal X-ray Mirror", "spec": "D", "mass": 1, "rad": 7, "therms": 2, "light": {"mass": 0, "rad": 7, "therms": 1}}},
 {"id": "CD101", "vassal": "Steel /  Pb-Bi Pumped Loop",
  "w": {"name": "Steel / Pb-Bi Pumped Loop", "spec": "M", "mass": 4, "rad": 2, "therms": 2, "light": {"mass": 2, "rad": 3, "therms": 1}},
  "b": {"name": "Pulsating Heat Pipe", "spec": "M", "mass": 2, "rad": 1, "therms": 4, "light": {"mass": 1, "rad": 1, "therms": 2}}},
 {"id": "CD102", "vassal": "Li Heatsink Fountain",
  "w": {"name": "Li Heatsink Fountain", "spec": "S", "mass": 3, "rad": 6, "therms": 5, "light": {"mass": 2, "rad": 6, "therms": 1}, "ab": {"fountain": true}, "text": "Switch to light side after 1st use."},
  "b": {"name": "Thermochemical Heatsink Fountain", "spec": "S", "mass": 2, "rad": 6, "therms": 6, "light": {"mass": 1, "rad": 6, "therms": 1}, "ab": {"fountain": true}, "text": "Switch to light side after 1st use."}},
 {"id": "CD103", "vassal": "Qu Tube",
  "w": {"name": "Qu Tube", "spec": "M", "mass": 4, "rad": 2, "therms": 2, "light": {"mass": 1, "rad": 4, "therms": 1}},
  "b": {"name": "ANDR / In Dream Pipe", "spec": "M", "mass": 1, "rad": 2, "therms": 3, "light": {"mass": 0, "rad": 3, "therms": 2}}}
],
"generator": [
 {"id": "CG104", "vassal": "AMTEC Thermoelectric",
  "w": {"name": "AMTEC Thermoelectric", "mass": 1, "rad": 6, "spec": "C", "prov": {"gen": ["pulsed", "electric"]}, "req": {"reactor": ["stationary"], "therms": 1}, "ab": {"airEater": true}},
  "b": {"name": "JTEC H2 Thermoelectric", "mass": 1, "rad": 4, "spec": "C", "solar": true, "prov": {"gen": ["pulsed", "electric"]}, "ab": {"airEater": true}, "mod": {"solar": true}}},
 {"id": "CG105", "vassal": "Solar Stirling",
  "w": {"name": "Solar Stirling", "mass": 3, "rad": 5, "spec": "C", "solar": true, "prov": {"gen": ["electric"]}, "req": {"therms": 1}, "mod": {"solar": true}},
  "b": {"name": "Thermo-Photovoltaic", "mass": 2, "rad": 4, "spec": "C", "solar": true, "prov": {"gen": ["electric"]}, "mod": {"solar": true, "thrust": 1, "fuelMul": 1}}},
 {"id": "CG106", "vassal": "Cascade Photovoltaic",
  "w": {"name": "Cascade Photovoltaic", "mass": 3, "rad": 1, "spec": "C", "solar": true, "prov": {"gen": ["electric"]}, "mod": {"solar": true}},
  "b": {"name": "Buckyball C60 Photovoltaic", "mass": 2, "rad": 3, "spec": "C", "solar": true, "prov": {"gen": ["electric"]}, "mod": {"solar": true, "thrust": 1, "fuelMul": 1}}},
 {"id": "CG107", "vassal": "Brayton Turbine",
  "w": {"name": "Brayton Turbine", "mass": 1, "rad": 5, "spec": "C", "prov": {"gen": ["pulsed", "electric"]}, "req": {"reactor": ["stationary", "burst"], "therms": 2}, "ab": {"airEater": true}},
  "b": {"name": "O'Meara LSP Paralens", "mass": 0, "rad": 10, "spec": "C", "solar": true, "prov": {"gen": ["electric"]}, "ab": {"airEater": true}, "mod": {"solar": true, "thrust": 0, "fuelMul": 0.5}}},
 {"id": "CG108", "vassal": "In-core Thermionic",
  "w": {"name": "In-core Thermionic", "mass": 0, "rad": 6, "spec": "S", "prov": {"gen": ["pulsed", "electric"]}, "req": {"reactor": ["stationary", "burst"], "therms": 2}, "ab": {"airEater": true}},
  "b": {"name": "Z-pinch Microfission", "mass": 2, "rad": 9, "spec": "S", "prov": {"gen": ["pulsed", "electric"]}, "req": {"therms": 1}, "ab": {"airEater": true}, "mod": {"thrust": 4, "fuelMul": 1}}},
 {"id": "CG109", "vassal": "Photon Tether Rectenna",
  "w": {"name": "Photon Tether Rectenna", "mass": 2, "rad": 2, "spec": "V", "solar": true, "prov": {"gen": ["electric"]}, "mod": {"solar": true, "thrust": -1, "fuelMul": 1}},
  "b": {"name": "Palmer LSP Aerosol Lens", "mass": 0, "rad": 10, "spec": "V", "solar": true, "prov": {"gen": ["electric"]}, "ab": {"airEater": true}, "mod": {"solar": true, "thrust": 1, "fuelMul": 1}}},
 {"id": "CG110", "vassal": "Rankine MHD",
  "w": {"name": "Rankine MHD", "mass": 0, "rad": 4, "spec": "M", "prov": {"gen": ["electric"]}, "req": {"reactor": ["stationary", "burst"], "therms": 2}, "ab": {"airEater": true}},
  "b": {"name": "MHD Open-Cycle", "mass": 0, "rad": 4, "spec": "M", "prov": {"gen": ["pulsed", "electric"]}, "req": {"reactor": ["burst"]}, "ab": {"airEater": true}, "mod": {"thrust": 1, "fuelMul": 1}}},
 {"id": "CG111", "vassal": "Flywheel Compulsator",
  "w": {"name": "Flywheel Compulsator", "mass": 4, "rad": 4, "spec": "M", "solar": true, "prov": {"gen": ["pulsed", "electric"]}, "mod": {"solar": true}},
  "b": {"name": "Superconducting Adductor", "mass": 1, "rad": 4, "spec": "M", "prov": {"gen": ["pulsed", "electric"]}}},
 {"id": "CG112", "vassal": "H2-O2 Fuel Cell",
  "w": {"name": "H2-O2 Fuel Cell", "mass": 4, "rad": 4, "spec": "C", "solar": true, "prov": {"gen": ["electric"]}, "mod": {"solar": true}},
  "b": {"name": "Microbial Fuel Cell", "mass": 2, "rad": 5, "spec": "C", "solar": true, "prov": {"gen": ["pulsed", "electric"]}, "mod": {"solar": true, "thrust": 1, "fuelMul": 1}}},
 {"id": "CG113", "vassal": "Rankine Solar Dynamic",
  "w": {"name": "Rankine Solar Dynamic", "mass": 2, "rad": 4, "spec": "D", "solar": true, "prov": {"gen": ["electric"]}, "req": {"therms": 1}, "mod": {"solar": true}},
  "b": {"name": "Rankine Multiphase", "mass": 0, "rad": 4, "spec": "D", "prov": {"gen": ["pulsed", "electric"]}, "req": {"reactor": ["stationary", "burst", "exotic"]}}},
 {"id": "CG114", "vassal": "Catalyzed Fission Scintillator",
  "w": {"name": "Catalyzed Fission Scintillator", "mass": 0, "rad": 7, "spec": "D", "prov": {"gen": ["pulsed", "electric"]}, "req": {"reactor": ["exotic"], "therms": 1}},
  "b": {"name": "Diamonoid Electrodynamic Tether", "mass": 2, "rad": 4, "spec": "D", "prov": {"gen": ["pulsed", "electric"]}}},
 {"id": "CG115", "vassal": "Cascade Thermoacoustic",
  "w": {"name": "Cascade Thermoacoustic", "mass": 0, "rad": 5, "spec": "V", "prov": {"gen": ["electric"]}, "req": {"reactor": ["stationary"], "therms": 2}, "ab": {"airEater": true}},
  "b": {"name": "Dusty Plasma MHD", "mass": 1, "rad": 6, "spec": "V", "prov": {"gen": ["electric"]}, "ab": {"airEater": true}}},
 {"id": "CG116", "vassal": "Magnetoshell Plasma Parachute",
  "w": {"name": "Magnetoshell Plasma Parachute", "mass": 0, "rad": 5, "spec": "S", "solar": true, "prov": {"gen": ["electric"]}, "ab": {"aeroSafe": true, "noIndustrialize": true}, "mod": {"solar": true, "thrust": -2, "fuelMul": 1}, "text": "This stack can safely enter aerobrake hazards. Cannot be used to support Bernals or during industrialization."},
  "b": {"name": "Granular Rainbow Corral", "mass": 0, "rad": 10, "spec": "S", "solar": true, "prov": {"gen": ["electric"]}, "ab": {"aeroSafe": true}, "mod": {"solar": true}, "text": "This stack can safely enter aerobrake hazards."}},
 {"id": "CG117", "vassal": "Marx Capacitor Bank",
  "w": {"name": "Marx Capacitor Bank", "mass": 1, "rad": 4, "spec": "M", "prov": {"gen": ["pulsed"]}, "req": {"gen": ["electric"]}},
  "b": {"name": "Casimir Battery", "mass": 0, "rad": 3, "spec": "M", "prov": {"gen": ["pulsed"]}, "req": {"gen": ["electric"]}}},
 {"id": "CG118", "vassal": "Ericsson Engine",
  "w": {"name": "Ericsson Engine", "mass": 1, "rad": 5, "spec": "C", "prov": {"gen": ["electric"]}, "req": {"reactor": ["stationary", "burst"], "therms": 1}, "ab": {"airEater": true}},
  "b": {"name": "Nanocomposite Thermoelectric", "mass": 1, "rad": 5, "spec": "C", "prov": {"gen": ["electric"]}, "req": {"reactor": ["stationary", "burst", "exotic"]}, "ab": {"airEater": true}, "mod": {"thrust": 1, "fuelMul": 1}}},
 {"id": "CG119", "vassal": "Radioisotope Stirling",
  "w": {"name": "Radioisotope Stirling", "mass": 3, "rad": 4, "spec": "M", "prov": {"gen": ["electric"]}, "mod": {"thrust": -2, "fuelMul": 1}},
  "b": {"name": "Triggered Decay Nuclear Battery", "mass": 1, "rad": 6, "spec": "M", "prov": {"gen": ["pulsed", "electric"]}}},
 {"id": "CG120", "vassal": "Optoelectric Nuclear Battery",
  "w": {"name": "Optoelectric Nuclear Battery", "mass": 2, "rad": 6, "spec": "V", "prov": {"gen": ["electric"]}, "req": {"therms": 2}, "ab": {"airEater": true}},
  "b": {"name": "Nuclear-pumped Excimer Flashlamp", "mass": 0, "rad": 8, "spec": "V", "prov": {"gen": ["electric"]}, "req": {"reactor": ["stationary", "burst"], "therms": 3}, "ab": {"airEater": true}, "mod": {"thrust": 1, "fuelMul": 1}}}
],
"gw": [
 {"id": "M1W156", "vassal": "Salt-water Zubrin", "module": "m1", "images": {"b": "Card-311.jpg", "p": "Card-312.jpg"},
  "b": {"name": "Salt-water Zubrin", "kind": "GW Thruster", "mass": 1, "rad": 6, "spec": "S", "dome": {"k": "spectral", "spec": "M"}, "req": {"therms": 5}, "thrust": {"t": 14, "f": 0.5, "g": "isotope", "ab": 1, "abGain": 1}},
  "p": {"name": "Zubrin-GDM", "kind": "TW Thruster", "mass": 3, "rad": 8, "req": {"gen": ["pulsed"], "therms": 4}, "thrust": {"t": 6, "f": 0, "g": "isotope", "ab": 1, "abGain": 8}, "future": "SPACEFARING FUTURE: Req = Bernal with 8+ dirtside hydration. Effects = Allowed 1 extra Colonist, 7VP."}},
 {"id": "M1W157", "vassal": "Amat-catalyzed Fission-fusion", "module": "m1", "images": {"b": "Card-313.jpg", "p": "Card-314.jpg"},
  "b": {"name": "Amat-catalyzed Fission-fusion", "kind": "GW Thruster", "mass": 3, "rad": 9, "spec": "S", "dome": {"k": "spectral", "spec": "D"}, "req": {"reactor": ["exotic"], "therms": 2}, "thrust": {"t": 10, "f": 0.3333333333333333, "g": "isotope", "ab": 1, "abGain": 2}},
  "p": {"name": "Amat-initiated H-B Magnetic-inertial", "kind": "TW Thruster", "mass": 1, "rad": 10, "req": {"gen": ["pulsed"], "therms": 1}, "thrust": {"t": 8, "f": 0, "g": "isotope", "ab": 1, "abGain": 5}, "future": "MINI-BLACK HOLE FUTURE: Req = Industrialized centaur with 10 isotope FTs. Effects = double all isotope refuel, 10 VP."}},
 {"id": "M1W158", "vassal": "Levitated Dipole 6Li-H Fusion", "module": "m1", "images": {"b": "Card-315.jpg", "p": "Card-316.jpg"},
  "b": {"name": "Levitated Dipole 6Li-H Fusion", "kind": "GW Thruster", "mass": 4, "rad": 5, "spec": "V", "dome": {"k": "spectral", "spec": "S"}, "req": {"therms": 1}, "thrust": {"t": 2, "f": 0, "g": "isotope", "ab": 1, "abGain": 4}},
  "p": {"name": "Dusty Plasma", "kind": "TW Thruster", "mass": 2, "rad": 8, "req": {"therms": 3}, "thrust": {"t": 2, "f": 0, "g": "isotope", "ab": 1, "abGain": 9}, "future": "MASS BEAM FUTURE: Req = Promoted Bernal with Io or Triton Dirtside. Effects = your Powersat adds +2 thrust, 7 VP."}},
 {"id": "M1W159", "vassal": "VISTA D-T Inertial Fusion", "module": "m1", "images": {"b": "Card-317.jpg", "p": "Card-318.jpg"},
  "b": {"name": "VISTA D-T Inertial Fusion", "kind": "GW Thruster", "mass": 5, "rad": 8, "spec": "H", "dome": {"k": "spectral", "spec": "H"}, "req": {"gen": ["pulsed"], "therms": 2}, "thrust": {"t": 9, "f": 0.25, "g": "isotope", "ab": 1, "abGain": 3}},
  "p": {"name": "Daedalus 3He-D Inertial Fusion", "kind": "TW Thruster", "mass": 5, "rad": 9, "req": {"gen": ["pulsed"], "therms": 3}, "thrust": {"t": 11, "f": 0, "g": "isotope", "ab": 1, "abGain": 8}, "future": "FUSION CANDLE FUTURE: Req = Triton Colony & Promoted Bernal with Neptune Aerostat Dirtside. Effects = double all isotope refuel, 14 VP."}},
 {"id": "M1W160", "vassal": "Dense Plasma H-B Focus Fusion", "module": "m1", "images": {"b": "Card-319.jpg", "p": "Card-320.jpg"},
  "b": {"name": "Dense Plasma H-B Focus Fusion", "kind": "GW Thruster", "mass": 1, "rad": 8, "spec": "D", "dome": {"k": "spectral", "spec": "D"}, "req": {"gen": ["pulsed"]}, "thrust": {"t": 2, "f": 0.1, "g": "isotope", "ab": 1, "abGain": 5}},
  "p": {"name": "Crossfire H-B Focus Fusion", "kind": "TW Thruster", "mass": 1, "rad": 9, "req": {"gen": ["pulsed"]}, "thrust": {"t": 3, "f": 0, "g": "isotope", "ab": 1, "abGain": 9}, "future": "PROTIUM FUSION FUTURE: Req = Promoted Bernal with H Dirtside. Effects = double all isotope refuel, 10 VP."}},
 {"id": "M1W161", "vassal": "Spheromak 3He-D Magnetic Fusion", "module": "m1", "images": {"b": "Card-321.jpg", "p": "Card-322.jpg"},
  "b": {"name": "Spheromak 3He-D Magnetic Fusion", "kind": "GW Thruster", "mass": 4, "rad": 8, "spec": "H", "dome": {"k": "spectral", "spec": "H"}, "req": {"gen": ["electric"], "therms": 4}, "thrust": {"t": 6, "f": 0.1, "g": "isotope", "ab": 1, "abGain": 6}},
  "p": {"name": "Colliding FRC 3He-D Fusion", "kind": "TW Thruster", "mass": 3, "rad": 9, "req": {"gen": ["pulsed"], "reactor": ["stationary", "burst", "exotic"], "reactors": 2, "therms": 2}, "thrust": {"t": 4, "f": 0, "g": "isotope", "ab": 1, "abGain": 10}, "future": "ENZMANN STARSHIP FUTURE: Req = Ad astra exit with 2 Promoted Colonists + Mobile Factory. Effect = 12 VP."}},
 {"id": "M1W162", "vassal": "Mini-Mag Orion Z-pinch Fission", "module": "m1", "images": {"b": "Card-323.jpg", "p": "Card-324.jpg"},
  "b": {"name": "Mini-Mag Orion Z-pinch Fission", "kind": "GW Thruster", "mass": 1, "rad": 9, "spec": "M", "dome": {"k": "spectral", "spec": "D"}, "req": {"gen": ["pulsed"], "therms": 2}, "thrust": {"t": 12, "f": 0.3333333333333333, "g": "isotope"}},
  "p": {"name": "Solem Medusa Tugged Orion", "kind": "TW Thruster", "mass": 6, "rad": 9, "req": {"gen": ["pulsed"]}, "thrust": {"t": 9, "f": 0, "g": "isotope", "ab": 1, "abGain": 3}, "future": "LITHIATED AMMONIA ICE STARSHIP FUTURE: Req = Ad astra exit with 10 isotope fuel. Effect = 14 VP."}}
],
"freighter": [
 {"id": "M1F163", "vassal": "Inflatable Solar-heated", "module": "m1", "images": {"b": "Card-325.jpg", "p": "Card-326.jpg"},
  "b": {"name": "Inflatable Solar-heated", "kind": "Freighter", "mass": 0, "rad": 5, "spec": "ANY", "dome": {"k": "spectral", "spec": "C"}, "freighter": {"load": 2, "pivots": 0, "factoryOnly": true}, "ab": {"solarLimit": "ceres"}, "text": "SOLAR HEATED: If not using Powersat, may move out only as far as the Ceres zone."},
  "p": {"name": "Archimedes Palmer Lens", "kind": "Freighter Fleet", "mass": 0, "rad": 10, "freighter": {"load": 5, "pivots": 0, "factoryOnly": true}, "ab": {"solarLimit": "jupiter"}, "text": "SOLAR HEATED: If not using Powersat, may move out only as far as the Jupiter zone.", "future": "TERRAFORM FUTURE: Req = Promoted Bernal at a non-martian Atmospheric Dirtside. Effect = 8 VP."}},
 {"id": "M1F164", "vassal": "Rotary Dirt Launcher", "module": "m1", "images": {"b": "Card-327.jpg", "p": "Card-328.jpg"},
  "b": {"name": "Rotary Dirt Launcher", "kind": "Freighter", "mass": 5, "rad": 4, "spec": "ANY", "dome": {"k": "spectral", "spec": "C"}, "prov": {"gen": ["electric"], "reactor": ["stationary"]}, "freighter": {"load": 2, "pivots": 0, "factoryOnly": true}},
  "p": {"name": "KESTS Hoop Dirt Launcher", "kind": "Freighter Fleet", "mass": 15, "rad": 8, "prov": {"gen": ["electric"], "reactor": ["stationary"]}, "freighter": {"load": 15, "pivots": 0, "factoryOnly": true}, "future": "BEEHIVE ARK FUTURE: Req = Promoted Bernal anchored at a Synodic Comet. Effect = 7 VP."}},
 {"id": "M1F165", "vassal": "Fission-heated Steam", "module": "m1", "images": {"b": "Card-329.jpg", "p": "Card-330.jpg"},
  "b": {"name": "Fission-heated Steam", "kind": "Freighter", "mass": 0, "rad": 5, "spec": "ANY", "dome": {"k": "spectral", "spec": "M"}, "prov": {"reactor": ["stationary"]}, "freighter": {"load": 2, "pivots": 0, "factoryOnly": true}},
  "p": {"name": "Fission GCR", "kind": "Freighter Fleet", "mass": 1, "rad": 6, "prov": {"reactor": ["stationary"]}, "freighter": {"load": 6, "pivots": 0}, "ab": {"landBelow": 6}, "text": "Can liftoff/land on Sites that are less than size 6 without factory-assist.", "future": "EXOPLANET HUNT FUTURE: Req = Claim Sedna. Effect = (Endgame) 12 VP."}},
 {"id": "M1F166", "vassal": "Poodle Steam", "module": "m1", "images": {"b": "Card-331.jpg", "p": "Card-332.jpg"},
  "b": {"name": "Poodle Steam", "kind": "Freighter", "mass": 0, "rad": 7, "spec": "ANY", "dome": {"k": "spectral", "spec": "S"}, "freighter": {"load": 2, "pivots": 0, "factoryOnly": true}, "ab": {"factoryThrust": 2}, "text": "RADIOISOTOPE: +2 thrust if its move starts on a Factory."},
  "p": {"name": "D-nanotube Dirt Launcher", "kind": "Freighter Fleet", "mass": 0, "rad": 9, "freighter": {"load": 3, "pivots": 0}, "future": "BEANSTALK FUTURE: Req = 3+ Space Elevators built by any player. Effect (Endgame) = +3 VP for each Factory connected to a Space Elevator."}},
 {"id": "M1F167", "vassal": "Z-Pinch D-T / 6Li Fusion", "module": "m1", "images": {"b": "Card-333.jpg", "p": "Card-334.jpg"},
  "b": {"name": "Z-Pinch D-T / 6Li Fusion", "kind": "Freighter", "mass": 5, "rad": 3, "spec": "V", "dome": {"k": "spectral", "spec": "H"}, "prov": {"gen": ["pulsed"], "reactor": ["exotic"]}, "freighter": {"load": 3, "pivots": 1}},
  "p": {"name": "Z-Pinch 3He-D Target Fusion", "kind": "Freighter Fleet", "mass": 2, "rad": 6, "prov": {"gen": ["pulsed"], "reactor": ["exotic"]}, "freighter": {"load": 6, "pivots": 2}, "future": "GOLDEN APPLES FUTURE: Req = Industrialize kreutz sungrazer. Effects = Ignore solar flares, 14 VP."}},
 {"id": "M1F168", "vassal": "Fusion Fragment Sail", "module": "m1", "images": {"b": "Card-335.jpg", "p": "Card-336.jpg"},
  "b": {"name": "Fusion Fragment Sail", "kind": "Freighter", "mass": 2, "rad": 1, "spec": "V", "dome": {"k": "spectral", "spec": "M"}, "freighter": {"load": 2, "pivots": 1}, "ab": {"flareImmune": true, "beltImmune": true}, "text": "Immune to flares & radiation belts."},
  "p": {"name": "Antiproton Sail and Harvester", "kind": "Freighter Fleet", "mass": 2, "rad": 9, "freighter": {"load": 6, "pivots": 4}, "ab": {"beltStartThrust": 1}, "text": "+1 net thrust if starting its move on a radiation belt.", "future": "ANTIMATTER FUTURE: Req = Promoted Bernal with S Dirtside. Effects = double isotope refuel, 10 VP."}},
 {"id": "M1F169", "vassal": "HIIPER Beam Rider", "module": "m1", "images": {"b": "Card-337.jpg", "p": "Card-338.jpg"},
  "b": {"name": "HIIPER Beam Rider", "kind": "Freighter", "mass": 4, "rad": 4, "spec": "V", "dome": {"k": "push"}, "prov": {"gen": ["electric"]}, "freighter": {"load": 4, "pivots": 1}},
  "p": {"name": "Magnetic Mirror Beam Rider", "kind": "Freighter Fleet", "mass": 3, "rad": 6, "prov": {"gen": ["electric"]}, "freighter": {"load": 5, "pivots": 3}, "ab": {"landBelow": 6}, "text": "Can liftoff/land on Sites that are less than size 6 without factory-assist.", "future": "STAR WISP FUTURE: Req = Promoted Freighter (End game) at either neutrino sunlens (6VP) or EM sunlens = 11VP."}}
]
},
"crews": [
 {"id": "CW", "num": "CQ042", "color": "white", "vassal": "White", "sides": [
  {"faction": "NASA Astronauts", "privilege": "launchFees", "clout": "D", "mass": 1, "rad": 4, "isru": {"r": 4, "k": "missile"}, "engine": "SLS 130t Block II Crew", "thrust": {"t": 14, "f": 8, "g": "water", "ab": 2}},
  {"faction": "ISRO Glavcosmonauts", "privilege": "dharmaRefuel", "clout": "G", "mass": 1, "rad": 4, "isru": {"r": 4, "k": "raygun+missile"}, "engine": "GSLV Mk III (Vikas)", "thrust": {"t": 11, "f": 14, "g": "water", "ab": 2}}]},
 {"id": "CY", "num": "CQ040", "color": "yellow", "vassal": "Yellow", "sides": [
  {"faction": "United Nations Cosmonauts", "privilege": "secretaryGeneral", "clout": "A", "mass": 1, "rad": 4, "isru": {"r": 4, "k": "buggy+missile"}, "engine": "Liberty", "thrust": {"t": 12, "f": 9, "g": "water", "ab": 2}},
  {"faction": "B612 Foundation", "privilege": "blinkTelescope", "clout": "H", "mass": 1, "rad": 3, "isru": {"r": 4, "k": "raygun+missile"}, "engine": "New Glenn", "thrust": {"t": 15, "f": 10, "g": "water", "ab": 2}}]},
 {"id": "CP", "num": "CQ041", "color": "purple", "vassal": "Purple", "sides": [
  {"faction": "Taikonauts", "privilege": "felonious", "clout": "C", "mass": 1, "rad": 4, "isru": {"r": 4, "k": "missile"}, "engine": "Long March 9", "thrust": {"t": 14, "f": 9, "g": "water", "ab": 2}},
  {"faction": "ROSCOSMOS", "privilege": "taxes", "clout": "B", "mass": 1, "rad": 5, "isru": {"r": 4, "k": "raygun+missile"}, "engine": "Angara 5", "thrust": {"t": 15, "f": 10, "g": "water", "ab": 2}}]},
 {"id": "CG", "num": "CQ038", "color": "green", "vassal": "Green", "sides": [
  {"faction": "ESA Space Unionists", "privilege": "powersat", "clout": "F", "mass": 1, "rad": 4, "isru": {"r": 4, "k": "missile"}, "engine": "Ariane 64", "thrust": {"t": 12, "f": 8, "g": "water", "ab": 2, "push": true}},
  {"faction": "Anonymous P2P", "privilege": "openSourceFinao", "clout": "E", "mass": 1, "rad": 4, "isru": {"r": 4, "k": "buggy+missile"}, "engine": "Skylon", "thrust": {"t": 14, "f": 8, "g": "water", "ab": 2, "push": true}}]},
 {"id": "CR", "num": "CQ039", "color": "red", "vassal": "Red", "sides": [
  {"faction": "Shimizu Corp Entrepreneurs", "privilege": "skunkworks", "clout": "M", "mass": 1, "rad": 3, "isru": {"r": 4, "k": "raygun+buggy"}, "engine": "Lunar lander (no thrust triangle)", "thrust": null},
  {"faction": "NASRDA Astronauts", "privilege": "mooncable", "clout": "L", "mass": 1, "rad": 4, "isru": {"r": 4, "k": "missile"}, "engine": "Pegasus XL", "thrust": {"t": 7, "f": 11, "g": "dirt"}}]},
 {"id": "CX", "num": "CQ043", "color": "gray", "vassal": "Grey", "sides": [
  {"faction": "SpaceX", "privilege": "marketeer", "clout": "J", "mass": 1, "rad": 4, "isru": {"r": 4, "k": "missile"}, "engine": "Starship", "thrust": {"t": 15, "f": 10, "g": "water", "ab": 2}},
  {"faction": "Norse Astronauts", "privilege": "scrumTroubleshooters", "clout": "K", "mass": 1, "rad": 3, "isru": {"r": 4, "k": "buggy+missile"}, "engine": "OmegA SE", "thrust": {"t": 15, "f": 14, "g": "dirt"}}]}
]
};
