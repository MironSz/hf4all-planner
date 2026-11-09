# Prace w toku nad botem hf4all-game (stan na 2026-11-09)

Pętla: gra testowa (2 graczy, 7 cykli, stop w Y84) → analiza → poprawki → weryfikacja. Szczegóły i dowody każdej zmiany są w
[ANALIZA-GRY-2026-11-04.md](ANALIZA-GRY-2026-11-04.md) (numery zmian w nawiasach). Nic nie jest commitowane.

Ostatni kod: zmiany do 158 (snapshot fix142), zacommitowane w c9c59ec na masterze (niewypchnięte). Pełny zestaw testów: 1229 testów, padają tylko znane `Fragment9Test.aValuableRocketIsRescuedByAReliefShip`
i `NeverWaitTest.whenNothingWinsTheNeverWaitRuleTakesTheResearch`.

Gry na fix142: seed 131 **43 : 44**, seed 139 **30 : 38** (P1 wraca do 3 Fabryk C, Ceres w Y64; P0 bez zmian w Fabrykach, 3 VP mniej).

## 1. Paliwo: woda i izotopy (Aqua / IF)

Cel: bot nie marnuje paliwa i nie robi głupot z gatunkami paliwa.

- Zrobione:
  - Pompa paliwa: zbiornik ma ten gatunek, który spala następny silnik; drugi gatunek czeka w FT (153).
  - Rakieta ze sprawnym GW lata na izotopach, dopóki może (153).
  - Obowiązkowe tankowanie do 3 IF po zbudowaniu sprawnego GW (154).
  - Pomijanie tego tankowania pod koniec gry (156).
  - Raport gry liczy stracone paliwo.
- Otwarte:
  - Wycena trasy GW liczy kroki izotopu jak wodę (izotop to 1 FT na tankowanie, woda 7).
  - Wyrzucanie paliwa dla lżejszej klasy wagowej (`Flight.fly`) może wyrzucić izotopy (rzadkie).
  - Ułamek FT tracony przy `swapRocket` (flush).
  - Seed 139 fix142: P1 wyrzucił 5 kroków dla klasy wagowej (do sprawdzenia).

## 2. GW / TW thrustery i cel Saturna

Cel: GW jako zwykły, mocny silnik, wcześniej i faktycznie używany.

- Zrobione: GW traktowany jak normalny silnik, wyższy priorytet celów rakietowych; obowiązkowe izotopy (151, 154, 156).
- Otwarte:
  - GW przychodzi późno (ET w Y64-Y84) albo wcale; często nieużyty.
  - Wsparcie GW na Banku nie jest boostowane (seed 139 fix136).
  - Aktywacja GW przez warunek izotopowy niemożliwa z reguł, cel nie prosi o ET i tankowanie izotopów (analiza z 2026-11-03, niewdrożone).

## 3. Sieć Fabryk (factory-network)

- Zrobione:
  - Kara za Fabrykę tego samego typu w pobliskich strefach 3 VP, zasięg 3 strefy (155).
  - Etap „tankuj, potem leć na naszą Claim” płaci tę samą karę co lot po nim, więc tankowanie znów wygrywa (158).
- Otwarte:
  - Czy kara 3 VP nie odciąga za bardzo od dobrych celów: P1 w seedzie 139 i tak buduje 3 Fabryki C, P0 w seedzie 131 robi drugą C (Phoebe) w innej strefie.
  - Kit czekający w Ręce, gdy Rakieta jest daleko („no ship for the kit at the Bank”).
  - Seed 139 P0 Y42-Y52: kit stoi na Nestor („1 refuels from the way home”) przez stan zapamiętany w bocie; świeży bot tankuje i leci na Achilles. Przyczyna niezidentyfikowana (szczegóły w pliku analiz).

## 4. Ruch Rakiety i trasy

- Zrobione:
  - Kara `route-switch` liczy tylko nogi bieżącej wycieczki i wygasa, gdy trasa nie była latana przez 2 lata (157).
  - Wcześniej: sezony, pamięć trasy, przystanki na tankowanie.
- Otwarte:
  - Słabe cele (np. `rocket-pickup` po ulepszenia) potrafią wysłać Rakietę na długą trasę (seed 131, Y62).
  - Rakieta z 1 krokiem paliwa na własnej Fabryce (Titan) spisana w Y77 zamiast zatankować (seed 139 fix141, niski priorytet).
  - Zastój Bernala w LEO.

## 5. Rakieta: silniki, ulepszenia, kity

- Zrobione: katalog rakiet, ulepszenia rakiety, Dirtside Bernal jako ładunek (commit e37bf7c i zmiany po nim); premia +6 dla celu Dirtside Bernala, gdy Bernal można tam ulepszyć (152).
- Otwarte:
  - Lepsze rakiety i kity.
  - Lepsze użycie produkcji ET.
  - Freightery z ET nieużywane w żadnej grze (Fusion Fragment Sail, Poodle Steam, Fission-heated Steam, Rotary Dirt Launcher).
  - cruise-engine ocenia żagiel z silnikiem Załogi na jakość 0,02.

## 6. Aukcje badań

- Zrobione: inicjator aukcji wyrównuje ofertę rywala zamiast przebijać, bo wygrywa remis (bez Marketeera u rywala) (150).

## 7. Raporty z gier

- Format: VP, Fabryki, Bernale, rakiety po właściwościach, ET, GW, czarne karty z nazwą i sposobem użycia, stracone paliwo.

## 8. GoalBotFullGameChecks pada (regresja po e37bf7c)

- Problem: w grze kontrolnej (`target/goal-bot-standard-7.log`) silnik odrzuca 3 komendy P0 w Y42-Y44, „That prospect is not possible”
  (`ops.prospect` na Hygiei #480 dwa razy, potem na #341).
  - W Y41 Rakieta leci pierwszą nogą trasy na Hygieę i staje na Hohmann #86.
  - Plan z Y42 zaczyna od „prospect Hygiea for the Factory” i liczy kolejne kroki „z 480” (tankowanie na 480, lot do domu z 480),
    czyli symulacja widzi Rakietę na Hygiei o jedną nogę za wcześnie. Prawdziwa Tura wysyła sam prospekt, bez dolotu.
  - Przy commicie e37bf7c test przechodził; regresja jest w zmianach 79-158.
  - Wykluczone: nowe kroki darmowe `isotopeFuel` / `isotopeRefuel` (te same w `GoalBot.turnStages` i w `GoalPlanner`), jednolinijkowa zmiana
    w `ClaimLeaf` (Prospector współlokowany ze stosem).
- Rozwiązanie na teraz: commit c9c59ec mimo porażki, na prośbę użytkownika („Commituj mimo to”).
- Do zrobienia (naprawa):
  - Zrzut stanu tej gry na Y42 (`DumpState` na grze GoalBotTest) i sprawdzenie, gdzie symulacja przesuwa Rakietę na #480 przed T1:
    kontynuacja zapamiętanej trasy (`FlightLeaf.underway` / pamięć trasy w `GoalContext`) albo `ClaimLeaf.there`.
  - Upewnić się, że prawdziwa Tura wykonuje te same ruchy co symulacja (lot przed prospektem), albo że prospekt nie jest proponowany,
    dopóki stos nie stoi na Site / w zasięgu lasera.
  - Po poprawce: `GoalBotFullGameChecks` (ok. 35 min) i pełny zestaw.
