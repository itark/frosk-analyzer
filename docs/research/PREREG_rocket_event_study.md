# Pre-registration — händelsestudie: fortsätter "raketer" på Stockholmsbörsen?

Skriven 2026-12-12, FÖRE att `RocketEventStudyIT` körts mot någon data.
Ändring efter första utfallsanalys = avvikelse som loggas i §9 och gör testet explorativt.

## 0. Bakgrund och vad som redan är sett
Frågan: dagens största stigare fångas sällan som köpsignal. Är det en förlust värd att åtgärda?
Svaret beror på om kraftiga språng *fortsätter* efter kostnad. Det är inte känt.

Vad som redan är sett (och därför inte oberoende):
- `NewsBreakoutStrategy` (dokumenterat i klassens javadoc): gap-up-delen gav +3,54 %/trade (133 trades), momentum-
  delen −1,58 %/trade (86 % av trades). In-sample, utan marknadsjustering, hållning 12 bars, ingen likviditetsgrind.
  Gap-only är **inte** omätt på nytt. Detta test ersätter inte den mätningen utan pekar ut vilka typer av språng
  som överhuvudtaget har fortsättning.
- `GET /topWinnersToday` 2026-12-12 domineras av papper under 2 kr (t.ex. 0,033 kr, +50 %) och innehåller gamla
  kursrader (Nyfosa visar 2026-07-13). Det motiverar likviditets- och prisgrindarna nedan.
- Ingen avkastningsdata för händelser har tittats på.

## 1. Hypoteser (riktning låst)
- **H1 (primär):** Likvida aktier med kraftigt kurshopp på ovanligt hög volym har, med entry på nästa dags öppning
  och 5 handelsdagars hållning, **högre** marknadsjusterad avkastning efter kostnad än noll.
- **H2 (delhypotes, gap):** Samma gäller delmängden med öppningsgap ≥ 3 %.
- **H3 (delhypotes, stängning):** Samma gäller delmängden som stänger i övre kvartilen av dagens spann
  (stängning ≥ 0,75 av (hög−låg) från låg).
Omvänd riktning (fortsättningen är negativ = "fade") rapporteras men är **ingen hypotes här** och ger ingen
implementation utan eget pre-registrerat test.

## 2. Parametrar (låsta)
**Händelse** (dag t, värdepapper s). Alla villkor måste vara sanna:
- Dagsavkastning `ret = close_t / close_{t-1} − 1` ∈ [+8 %, +50 %]. Övre gräns utesluter sannolika datafel och
  omvända split-artefakter; antalet exkluderade rapporteras.
- Volym_t ≥ 2,0 × median(volym, de 20 föregående dagarna).
- Föregående stängning ≥ 5,00 kr.
- Median dagsomsättning (stängning × volym) över de 20 föregående dagarna ≥ 5 000 000 kr.
- Barerna t−1 och t högst 5 kalenderdagar isär.
- Delgrupper: gap = open_t / close_{t-1} − 1 ≥ 3 % (H2); closeLoc = (close−low)/(high−low) ≥ 0,75 (H3).

**Handel** (det en daglig pipeline faktiskt kan göra): köp på öppning dag t+1, sälj på stängning dag t+H
(H = antal handelsdagar inklusive entrydagen). H = **5 primär**; 1 och 10 sekundära. Händelser utan
tillräcklig framtidsdata för ett H räknas inte för det H.
Kostnad: **0,30 procentenheter** per roundtrip (antagande: courtage plus spread/slippage efter ett språng; den
faktiska avgiftsmodellen i frosk är inte verifierad för detta). Stresskostnad 0,60.

**Marknadsjustering:** händelsens framåtavkastning minus medel av framåtavkastningen (samma entry-/exitregel,
samma entrydatum, samma H) för *alla* värdepapper som uppfyller likviditetsgrindarna (pris och omsättning) den dagen.
Dagar med färre än 20 sådana värdepapper hoppas över.

## 3. Data
- `security`/`security_price`, databas YAHOO, aktiva **och** inaktiva papper (småbolag ingår, men grindarna ovan
  släpper bara igenom likvida). Index (^), FX (=X) och terminer (=F) utesluts.
- Perioden är vad databasen innehåller. Kända begränsningar, noterade i förväg: överlevnadsbias (avlistade bolag
  saknas), stängningskurser är inte utdelningsjusterade, händelser sista dagen saknar entry och ingår inte.

## 4. Mått
- **Primärt:** medelvärde av (framåtavkastning − marknadsmedel) × 100 − 0,30, per händelse, H = 5, alla händelser.
- Day-block bootstrap (B = 4 000, hela händelsedagar som block, fast frö), ensidigt p för medel > 0, 90 % CI.
  Holm-justering över H2 och H3 (två delhypoteser).
- Rapporteras: n, medel, median, vinstandel, 90 % CI, p, medel i första/andra halvan av händelsedatumen, största
  andel händelser från en enda ticker, stresskostnad, bruttomedel (utan marknadsjustering), antal per år, funnel
  (hur många dagar överlever varje grind).
- **Fångstgrad (beskrivande, ingen beslutsvikt):** andel händelser där en BUY-signal från någon av de dagliga
  strategierna ligger mellan händelsedagen och fem kalenderdagar efter. Visar hur ofta frosk redan är med.

## 5. Beslutsregel — krav för att gå vidare till prototyp (alla villkor, primärt H1)
1. Medel marknadsjusterad nettoavkastning ≥ **+0,50** procentenheter (H = 5).
2. Day-block bootstrap p < 0,10.
3. Medelvärdet > 0 i båda halvorna av händelsedatumen.
4. n ≥ 100 händelser.
5. Ingen enskild ticker > 15 % av händelserna.
6. Medel > 0 även vid stresskostnad 0,60.

Om alla klaras: bygg en **liten, separat händelsesleeve i skuggläge** (inte i `PortfolioService`, ingen order),
med egen likviditetsgrind och tidsbaserad exit, och mät den framåt innan något annat beslut. Om H2/H3 klarar
men inte H1 gäller bara den delgruppen. Om H1 inte klarar: raketjakt rapporteras som underkänd för daglig
upplösning och tröskeln justeras inte för att rädda den. Intradagsentry kräver eget test.

## 6. Det som INTE görs
Inga andra trösklar för språng, volym eller pris. Inga andra H. Ingen indelning efter sektor, HedgeIndex-regim
eller rapportdag i detta test (kan göras som uppföljning med eget pre-reg). Ingen tickerselektion efter utfall.
Inga ändringar i produktionskod.

## 7. Förväntat utfall
Litteraturens post-händelsedrift gäller främst händelser med katalysator; rena prisspikar tenderar att återgå.
Rimlig förväntan efter kostnad och marknadsjustering: nära noll för H1, möjligen svagt positivt för gap-delen (H2).
Ett utfall nära noll eller negativt för H1 är fullt möjligt och ska läsas som att fortsättningen inte räcker över
kostnaden i det här universumet.

## 8. Genomförande
`src/test/java/nu/itark/frosk/analysis/RocketEventStudyIT.java`, körs med
`mvn test -Dtest=RocketEventStudyIT`. Läser bara databasen. Testdatabasen (`application-test.properties`) måste
innehålla aktuella kurser; kontrollera antal värdepapper och senaste datum i rapportens huvud. Rapporten skrivs
till konsolen och till `target/rocket-event-study-report.txt`.
Testet är skrivet utan att ha körts. Kompilera (`mvn test-compile`) och granska funneln innan siffrorna tolkas.

## 9. Avvikelselogg
| Datum | Avsnitt | Ändring | Skäl |
|---|---|---|---|
| 2026-12-12 | §8 | Studien kördes som en JavaScript-port av `RocketEventStudyIT` i appens webbläsarpanel mot `GET /metadata` och `GET /prices`, inte som Maven-test. Skäl: Terminalen går inte att skriva i via datorstyrning och sandlådan saknar Maven/Java 21. Parametrar, händelsedefinition, marknadsjustering och beslutsregel är identiska. Bootstrapens slumpgenerator skiljer sig från Java (samma frö, annan generator), så p-värden kan avvika något. Fångstgraden (§4) beräknades inte. | Praktiskt; ingen parameter ändrad efter utfall |

## 10. Resultat
Körd 2026-12-12 mot appens data (aktiva och inaktiva papper, 956 av 1 010 värdepapper hade data, 2023-04-24 till 2026-12-11).

**Funnel (aktie-dagar):** ≥ +8 %: 26 247 → ≤ +50 %: 25 482 → pris ≥ 5 kr: 8 653 → omsättning ≥ 5 MSEK: 1 162 → volym ≥ 2×: **843 händelser** (137 / 207 / 257 / 242 för 2023–2026). Cirka 97 % av alla språng ≥ 8 % är alltså orealistiska att handla.

| Utfall (H = 5, marknadsjusterat, netto efter 0,30 pe) | n | medel | median | 90 % CI | p (medel > 0) |
|---|---|---|---|---|---|
| **Alla händelser (H1)** | 840 | **−0,96 pe** | −1,05 | −1,51…−0,43 | 1,000 |
| Gap ≥ 3 % (H2) | 445 | −0,49 | −0,46 | −1,30…+0,27 | Holm 1,000 |
| Gap < 3 % (beskrivande) | 395 | −1,50 | −1,62 | −2,18…−0,79 | |
| Stängning i övre kvartilen (H3) | 608 | −0,94 | −1,11 | −1,53…−0,37 | Holm 1,000 |
| Stängning lägre (beskrivande) | 232 | −1,02 | −1,01 | −2,20…+0,10 | |

Per horisont (alla händelser, netto): H=1 −0,52, H=5 −0,96, H=10 −1,35. Båda datumhalvorna är negativa i alla rader. Stresskostnad 0,60: −1,26. Rå bruttoavkastning utan justering och kostnad, H=5: −0,44 (median −0,11).

**Beslut enligt §5: H1 underkänd** (villkor 1, 2, 3 och 6 underkända; 4 och 5 godkända). H2 och H3 underkända. Ingen implementation, inga trösklar justeras.

Beskrivande (ingen beslutsvikt): före kostnad underpresterar händelserna marknaden med ca 0,2 pe dagen efter, 0,7 pe efter fem dagar och 1,0 pe efter tio, så svagt negativ fortsättning (återgång) i stället för fortsättning. Gap-upp-delen är ungefär marknadsneutral före kostnad (−0,19 pe); språng utan gap återgår tydligast (−1,20 pe före kostnad). Det är en ny hypotes (återgång/"fade"), inte testad här, och kräver blankning eller annan konstruktion samt eget pre-reg.

Begränsningar: överlevnadsbias, ej utdelningsjusterade kurser, entry på nästa dags öppning (ingen intradagsentry testad), ingen uppdelning på rapport/nyhet, 3,6 års data. Kostnaden 0,30 pe är ett antagande. Java-testet är fortfarande inte kört mot riktiga data.
