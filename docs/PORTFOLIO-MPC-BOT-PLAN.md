# Portfolio Executive MPC Bot — Plan architektury i rozwoju (`PortfolioBot`)

**Branch roboczy:** `portfolio-mpc-bot`  
**Pakiet implementacji:** `com.hf4all.game.bot.portfolio` (`hf4all-game/server/src/main/java/com/hf4all/game/bot/portfolio/`)  
**Testy i benchmark:** `hf4all-game/server/src/test/java/com/hf4all/game/bot/portfolio/`

---

## 1. Cel dalekosiężny (KPI) i ograniczenia

Celem projektu jest stworzenie nowego, dalekowzrocznego bota do **High Frontier 4 All** (Core + Moduły 0, 1, 2, 4 + Futures) opartego o paradygmat **Portfolio Executive MPC** (Receding-Horizon Model Predictive Control z portfelem równoległych projektów), bez konieczności zachowywania kompatybilności ze starym `GoalBot`.

### Docelowe KPI (pełna gra 7 cykli / 84 lata, 2 graczy)
1. **Sieć fabryk:** regularnie **≥ 5 fabryk**, w tym **≥ 3 różne typy spektralne** (`C, S, M, V, D, H`).
2. **Bernale i Laby:** **2 zakotwiczone Bernale**, w tym **≥ 1 ulepszony (Lab)** (docelowo **2 Laby**), z czego **≥ 1 zakotwiczony w strefie Jowisza lub dalej** (`jupiter`, `saturn`, `uranus`, `neptune`) w sąsiedztwie **≥ 3 fabryk Dirtside o średniej hydracji ≥ 3.0**.
3. **Koloniści:** wysokie wykorzystanie **darmowych akcji i bonusów z kolonistów** (`2C1`: Prospector — darmowy prospect/promote, Industrialist — darmowy industrialize/anchor, Miner — +7 FT przy tankowaniu, Engineer — +1 dodatkowa karta przy ET-produkcji).
4. **Czystość reguł i wydajność:**
   - **0 twardych naruszeń inwariantów (`HardViol = 0`)**,
   - **brak zaglądania w zakryte kolejki / RNG** (np. zakryta talia kolonistów — decyzje wyłącznie na bazie jawnego stanu gry i widocznych wierzchów talii),
   - szybkie partie (docelowo **3–15 s** na pełną 84-letnią partię 2-osobową).

---

## 2. Architektura wysokiego poziomu (5 warstw)

Bot działa w pętli receding-horizon (replanowanie w każdej turze z histerezą zobowiązania) podzielonej na 5 wyraźnych warstw:

### Warstwa 0 — Kontekst makro, ceny cieni i wybór klastra zewnętrznego
- **`Regime.java`**: klasyfikacja fazy gry (`OPENING`, `EXPANSION`, `SCALE_UP`, `ENDGAME`), śledzenie pozostałych lat, wolnych kostek, fabryk, typów spektralnych, Bernali, kolonistów, implantów (M4) oraz nadchodzących zdarzeń (`Budget Cuts`, `Solar Flare`, `Anarchy`).
- **`ShadowPrices.java`**: przelicza wszystkie zasoby (Aqua, tura, operacja, FT paliwa, kostka, ryzyko pasa radiacyjnego, karta na ręce, brakujący typ spektralny, kształt cyber-implantu) na wspólną walutę **ekwiwalentu VP**.
  - **Synergia Typu 1 (agregacja popytu):** wycena kart na wierzchu talii oraz typów spektralnych sumuje korzyść ze *wszystkich* aktywnych projektów naraz (np. jeden generator wspierający jednocześnie Home Bernala i zestaw fabryczny otrzymuje wyższą użyteczność niż karta jednorazowa).
- **`OuterClusterPlanner.java`**: z wyprzedzeniem wybiera najlepszy klaster zewnętrzny (strefy `jupiter`, `saturn`, `uranus`, `neptune`) o **≥ 3 dostępnych Site'ach i średniej hydracji ≥ 3.0**, preferując bezpieczne i bogate węzły (w szczególności Saturn `#623/#1197` oraz Jowisz `#1061`) i dopasowanie do kopuły promocji drugiego Bernala.

### Warstwa 1 — Generatory konkretnych projektów wieloturowych (`MpcProject`)
Każdy projekt reprezentuje spójną, wieloturową misję z oceną wartości (`vpValue`, `optionValue`, `riskCost`, `etaTurns`, `opsNeeded`), wymaganymi zasobami (`requiredSlots`, `reservedCards`, `reservedUids`, `reservedAquas`, `reservedCubes`), kamieniem milowym do wykrywania zacięć oraz konkretnym egzekutorem kroku bieżącej tury:
- **`SpaceCraftHelper.java`**:
  - solver łańcuchów supportów (CSP oparty o `Cards.analyze` z silnika gry, z odrzucaniem jednorazowych Heatsink Fountain dla Bernali),
  - wrapper na `RoutePlanner` (cache tras per tura, przycinanie zdominowanych silników do max 3 w celu eliminacji eksplozji Pareto, obsługa zakazu aerobrakingu z kolonistami oraz sprawdzanie rezerwy paliwa na start z wysokiego Size).
- **`CoreBuilders.java`**:
  - `buildRecovery`: odzyskiwanie utkniętej/martwej rakiety (zrzut ładunku dla uratowania załogi, parkowanie jako Outpost z czyszczeniem opuszczonego Outpostu, lot po wodę ISRU).
  - `buildHomeBernal`: zakup, boost i zakotwiczenie Home Bernala z lookaheadem 1-krokowym po widocznych wierzchach talii, ochroną przed Epic Hazard FINAO (`Lofstrom Loop`, `GEO Elevator`) i ochroną przed blokadą Academia / Paleoconservative.
  - `buildShipUpgrades`: pozyskiwanie i montaż oszczędnego napędu niesolarnego (`≤ 3.0/burn`, w tym kontrolowane przegrzebywanie talii `thruster` i produkcja ET na własnych fabrykach).
- **`FactoryBuilders.java`**:
  - natychmiastowy Industrialize / Prospect,
  - **0-Aqua in-space Factory Chaining** (produkcja ET nowych Robonautów/Refinery/napędów na własnych fabrykach oraz lookahead top-card pod lokalny ET),
  - **Double-Kit Loadout** (zabieranie 2 zestawów fabrycznych z Banku, by jednym wylotem postawić 2+ fabryki),
  - dobór celów fabrycznych z silnym ciągiem na wybrany `OuterCluster`, niespełnione kopuły promocji Bernali, różnorodność typów spektralnych oraz **Self-Replicating ET-Loop** (bonus dla Site'u o typie spektralnym zgodnym z czarną stroną naszego Robonaut/Refinery),
  - wieloetapowy staging przez własne fabryki (ściśle na zewnątrz: Mars → Ceres → Jowisz/Saturn, bez ping-ponga).
- **`BernalAndColonistBuilders.java`**:
  - natychmiastowe promocje (Bernale → Laby, GW → TW, Freighter, Koloniści),
  - pełny cykl **2nd Bernal** (research → build za 10 Aq → przygotowanie niesolarnych supportów i radiatorów → dedykowany lekki carrier bez przeciążania Fuel Strip → rozładunek z radiatorami i zakotwiczenie Dirtside, z wykorzystaniem darmowego Industrialisty),
  - **HomeLab Promotion** (odkotwiczenie Home Bernala z darmowym paliwem dirt na symulacji `Sim.asCurrent`, lot na orbitę kolonii zgodnej z kopułą i awans na 2. Lab),
  - kolonizacja (free `actions.buildColony` i `ops.homestead` z ochroną krytycznych kart rakiety) oraz zbiorcze implantowanie cybernetyczne (`ops.implant`, M4).
- **`AdvancedBuilders.java`**:
  - obsługa kontraktów M4 (`ContractEvaluator`),
  - GW Thruster → TW Promotion (`Isotope`),
  - projekty Futures i Freightera.

### Warstwa 2 — `PiggybackBundler` (Synergia Typu 2)
Łączy niezależne pomniejsze korzyści z główną misją rakiety na tej samej trasie (np. zbieranie Glory chitów przy okazji lotu fabrycznego, przewożenie kolonistów lub realizacja trzymanego kontraktu po drodze).

### Warstwa 3 — `PortfolioScheduler`
- Sortuje kandydatów według klasy priorytetu (`EMERGENCY` > `PRIMARY` > `BACKGROUND`) oraz ROI w jednostkach VP/tura (uwzględniając koszt alternatywny czasu i ryzyko).
- **Commitment + Histereza:** utrzymuje bieżący projekt, chyba że konkurent przebija ROI o próg histerezy (`1 + commitBonusShare`) lub ma wyższą klasę priorytetu.
- **Stall Guard:** śledzi zmianę kamienia milowego (`milestone(g)`); przy braku postępu lub odmowie silnika tymczasowo umieszcza projekt na czarnej liście.
- **Równoległe pakowanie:** obok projektu `Primary` dopakowuje do 3 projektów `Parallel` o rozłącznych slotach statków, pojedynczej operacji na turę i mieszczących się w budżecie Aquas/Kostek.
- Generuje spójną tabelę **`Reservations`** (zarezerwowane Aquas, karty na ręce, UIDy w przestrzeni, kostki).

### Warstwa 4 — `TurnComposer` i `PortfolioOutOfTurn`
- **Kolejność tury (krytyczna poprawka z Rundy 27):** darmowe akcje początkowe (naprawy glitchy, Glory, darmowy Prospector/Industrialist, zaokrętowanie kolonistów w Banku) wykonują się **przed** planowaniem Warstwy 1, dzięki czemu `RoutePlanner` zawsze liczy trasy dla dokładnej masy suchej (`dryMass`), a budowniczowie od razu widzą stan po darmowych akcjach.
- **Synergia Typu 3 (Opportunistic Filler):** zagospodarowuje niewykorzystaną Operację (promocje, ET, research najwyżej wycenionej karty w `ShadowPrices`, **I2g Pack Arbitrage** — kupowanie tanich pakietów z bonusowymi supportami i sprzedaż nadwyżek po 3–5 Aq, kontrolowany Fundraise bez wpadania w pułapkę Paleoconservative `honor`) oraz bezczynną Rakietę / Freightera.
- **Bezpieczeństwo przed końcem tury:** ucieczka z Kreutz Sungrazer przed peryhelium, schronienie przed Solar Flare, przycinanie ręki przed żółtym `Budget Cuts`.
- **`PortfolioOutOfTurn.java`:** wszystkie decyzje poza turą (aukcje, polityka, wybory zdarzeń, kontrakty) respektujące `Reservations` i `ShadowPrices`.

---

## 3. Najważniejsze lekcje z silnika HF4 i kluczowe naprawy (Rundy 0–27)

| Obszar | Problem wykryty w logach | Wdrożone rozwiązanie |
|---|---|---|
| **Ekonomia Aquas** | Sam Fundraise (+1/+2 Aq) był zbyt wolny na Home Bernala i zestawy fabryczne | **I2g Pack Arbitrage** (kupowanie pakietów kart z bonusowymi supportami i sprzedaż zbędnych na Free Market po 3 Aq / 5 Aq przy Free Trade) + czyszczenie slotu pod Academia |
| **Polityka (M0)** | Wybór delegata w `honor` (Paleoconservative) zerował dochód z Fundraise | Blokada `honor` dopóki `gloryChits < 2` |
| **Academia (Hand ≥ 4)** | 60-turowe deadlocki przy pełnej ręce chronionych kart | Limit `resCards ≤ 3`, 1-krokowy lookahead wierzchu talii, fallback zrzutu dubli |
| **2nd Bernal + Radiatory** | `Cards.chain` nie zwraca radiatorów — 2. Bernal dolatywał na orbitę i nie mógł zakotwiczyć | Dedykowane `bernalSupportIndices` dołączające wymagane radiatory zarówno przy ładowaniu, jak i rozładunku; dedykowany lekki carrier bez przeciążania `FuelTrack.MAX_MASS = 32` |
| **Kolejność tury / dryMass** | Zaokrętowanie kolonisty po obliczeniu `routesOf` zmieniało masę suchą i unieruchamiało statek w pasie radiacyjnym | Przeniesienie darmowych akcji startowych i zaokrętowania kolonistów przed Warstwę 1 w `PortfolioBot.act()` |
| **Tankowanie na fabrykach** | `ops.refuel(..., asFuel=true)` przy `wetMass > 25` przekraczało limit 32 | Warunkowe `asFuel = (curWet + yield <= 32)`, w przeciwnym razie `asFuel=false` + ograniczone `actions.ftToFuel` |
| **Napęd w pasy zewnętrzne** | Zablokowana talia `thruster` (np. Solar Sail na wierzchu) zostawiała oba boty na silniku Crew `8/burn` przez całą grę | Aktywny pipeline napędu niesolarnego `≤ 3.0/burn` (w tym `ship:cycle-thruster` oraz lokalny ET-research napędu na własnych fabrykach) |
| **Wydajność RoutePlannera** | 3+ silniki z żaglami solarnymi powodowały wielominutową eksplozję Pareto | Przycinanie `inspectStack` do max 3 niezdominowanych silników + szybkie `routesTo` dla pojedynczych celów (~3–11 s / partię) |

---

## 4. Progres strojenia (6 seedów = 12 miejsc, `m0,m1,m2+futures`, 7 cykli)

- **Runda 0 (baseline):** `VP=11.8 | Fac=0.17 | Bern=0.25 | HardViol=35`
- **Runda 11:** `VP=36.1 | Fac=1.92 (Typ=1.75) | Bern=0.92 | HardViol=0`
- **Runda 15:** `VP=39.6 | Fac=2.08 (Typ=2.00) | Bern=1.08 | OuterBern=1/12 (Saturn, hyd 4.0) | HardViol=0`
- **Runda 21:** `VP=36.3 | Fac=2.08 (Typ=1.92) | Bern=1.25 | OuterBern=1/12 (Jupiter, hyd 3.0) | ColFree=2.7 | HardViol=0`
- **Runda 23:** `VP=40.3 | Fac=2.42 (Typ=2.33) | Bern=1.17 | ColFree=4.4 | 6 GW | HardViol=0`
- **Runda 25:** `VP=41.7 | Fac=2.58 (Typ=2.17) | Bern=1.00 | ColFree=1.4 | Seed 5 P0: 56 VP, 5 Fac (4 typ) | HardViol=0`
- **Runda 26:** `VP=40.3 | Fac=2.42 (Typ=2.08) | Bern=1.00 | HardViol=0` (wykrycie błędu radiatorów w 2. Bernalu i błędu kolejności zaokrętowania kolonistów)
- **Runda 27:** `VP=39.4 | Fac=2.17 (Typ=1.75) | Bern=1.42 (Labs=0.08) | ColFree=2.8 | HardViol=0` (5/12 miejsc z 2 Bernalami, Seed 1 P1: 63 VP, 4 Fac (3 typ), 2 Bern, TW; do dalszej optymalizacji: przycięcie kosztu tras przy niskospalaniowym napędzie z `ship:cycle-thruster`, który spowolnił Seed 5)

### Komendy uruchamiania testów i benchmarku

```bash
# Testy jednostkowe i integracyjne PortfolioBot
mvn -f hf4all-game/server/pom.xml -q test -Dtest=PortfolioCoreTest

# Benchmark 6 seedów (m0,m1,m2 + futures)
mvn -f hf4all-game/server/pom.xml test-compile exec:java \
  -Dexec.mainClass=com.hf4all.game.bot.portfolio.PortfolioBench \
  -Dexec.classpathScope=test -Dseeds=1,2,3,4,5,6 -Dmodules=m0,m1,m2 -Dbot=portfolio -DsaveLogs=true

# Benchmark z Modułem 4 (Kontrakty + Cyber-Implanty)
mvn -f hf4all-game/server/pom.xml test-compile exec:java \
  -Dexec.mainClass=com.hf4all.game.bot.portfolio.PortfolioBench \
  -Dexec.classpathScope=test -Dseeds=1,2,3,4,5,6 -Dmodules=m0,m1,m2,m4 -Dbot=portfolio -DsaveLogs=true
```

---

## 5. Roadmapa kolejnych iteracji (droga do regularnego spełniania KPI)

1. **Skrócenie otwarcia (Home Bernal ≤ Y12, Fabryka #1 ≤ Y22):**
   - Szybszy wybór najtańszej kombinacji Home Bernala (z uwzględnieniem kosztu paliwa i FINAO przed startem).
   - Lepsze wykorzystanie I2g Pack Arbitrage i opcjonalny boost zestawu #1 do LEO (1x koszt zamiast 2x na Home Bernal), gdy rakieta jest blisko LEO.
2. **Niezawodny pipeline napędu dalekiego zasięgu (`≤ 2.0/burn` do Y28–Y35):**
   - Aktywne łączenie napędu niesolarnego z 1 brakującym supportem (zarówno White-Side z Banku, jak i Black-Side ET-produkowanym na Fabryce #1).
   - Wyeliminowanie wieloturowych przestojów przy spalonym (busted) Site na silniku Crew `8/burn`.
3. **Seryjna budowa fabryk w klastrze zewnętrznym (5+ fabryk, ≥ 3 typy, Saturn `#623/#1197` lub Jowisz `#1061`):**
   - Zobowiązanie rakiety z szybkim napędem do przelotu przez Ceres (darmowe tankowanie 7–14 FT) prosto do klastra zewnętrznego.
   - Łańcuch 3 sąsiednich księżyców o hydracji 4 w jednym wylocie (Double-Kit + 0-Aqua ET-produce z Engineerem + darmowe tankowanie z Minerem + darmowy Prospect/Industrialize z Prospectorem/Industrialistą).
4. **Niezawodne 2 Bernale + 1–2 Laby:**
   - Dostarczenie 2. Bernala na orbitę klastra zewnętrznego zaraz po postawieniu tam pierwszej fabryki, natychmiastowa kolonizacja księżyca zgodnego z kopułą i promocja na Lab #1.
   - Odkotwiczenie Home Bernala (darmowy dirt) i promocja na Lab #2 przy pasującej kolonii.
5. **Pełne strojenie Modułu 4 (`m0,m1,m2,m4`):**
   - Wczesne zbieranie 3 różnych kształtów implantów (`4C7e`) poprzez kontrakty i `ops.implant`, aby nie blokować promocji Bernali na Laby w grach z Modułem 4.
   - Końcowa weryfikacja na 10+ seedach w obu konfiguracjach (`m0,m1,m2` i `m0,m1,m2,m4`).
