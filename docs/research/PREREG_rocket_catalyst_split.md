# Pre-registration — katalysatoruppdelning av raket-händelser (rapportsäsong, rapportdag, insynsköp)

Skriven 2026-12-12, FÖRE att någon uppdelning på rapportsäsong, rapportdag eller insynsköp körts.
Bygger på `PREREG_rocket_event_study.md` (resultat i dess §10). Ändring efter första utfallsanalys = avvikelse som
loggas i §9 och gör testet explorativt.

## 0. Bakgrund och vad som redan är sett
Första studien (843 händelser, 2023-04-24 – 2026-12-11) underkände att köpa språng efter +8 % på hög volym:
H = 5, marknadsjusterat och netto −0,96 pe (före kostnad ≈ −0,66 pe), negativt i båda halvorna. Gap-upp ≥ 3 % var
ungefär marknadsneutralt före kostnad (−0,19 pe), språng utan gap återgick (−1,20 pe före kostnad).
Idén här: fortsättning hittas oftast efter *rapporter och nyheter*, så de rena prisspikarna kan dra ned snittet.

**Det som redan är sett och därför inte oberoende:** samma 843 händelser. Uppdelningen nedan är en andra titt på
samma data. Det är skälet till att kraven i §5 är strängare än i första studien (p < 0,05 efter Holm i stället
för p < 0,10). Jag har sett datum och typ (ret, gap, volym) för de 12 senaste händelserna (2026-11-10 – 12-09) men
ingen avkastning uppdelad på månad eller säsong. Säsongsfönstren i §2 är satta utifrån allmän kunskap om nordisk
rapportering, inte utifrån data.

**Vad som INTE går att testa idag (kontrollerat 2026-12-12):**
- *Rapportdag på riktigt:* `EarningsCalendarService` (infört 2026-08-10) loggar bara kommande rapportdatum dag för dag.
  Ingen historisk rapportkalender finns att hämta (enligt tjänstens egen dokumentation). Det finns inget REST-endpoint
  som läser `EarningsSnapshot`, och `equity.log` börjar först 2026-12-11, så det går inte att se om insamlingen
  faktiskt körts sedan augusti.
- *Insynsköp:* `GET /insider/conviction` returnerar `[]` 2026-12-12. FI-synken är enligt koden overifierad och
  `insider_trade` verkar tom.
Därför delas pre-regen i en del som kan köras nu med en proxy (A) och en framåtblickande del som låses nu men körs
först när datan finns (B).

## 1. Hypoteser (riktning låst)
- **H4 (del A):** Språng under rapportsäsong har **högre** marknadsjusterad avkastning efter kostnad än noll (H = 5).
- **H5 (del A):** Samma för språng under rapportsäsong *med* gap ≥ 3 %.
- **H6 (del B):** Språng på dagen för bekräftad rapport har högre marknadsjusterad nettoavkastning än noll.
- **H7 (del B):** Språng efter klusterköp av insynspersoner har högre marknadsjusterad nettoavkastning än noll.
Omvänd riktning (återgång) rapporteras men är ingen hypotes här.

## 2. Parametrar (låsta)
**Händelser, handel, kostnad, marknadsjustering, bootstrap:** exakt som i `PREREG_rocket_event_study.md` §2 och §4
(H = 5 primär; nästa dags öppning; 0,30 pe; stresskostnad 0,60 pe; day-block bootstrap B = 4 000, fast frö).
Samma 843 händelser och samma benchmark.

**Del A — rapportsäsongsproxy.** Händelsedagen t räknas som "rapportsäsong" om kalenderdatumet ligger i något av:
- 15 jan – 28 feb (Q4-rapporter)
- 10 apr – 15 maj (Q1)
- 5 jul – 20 aug (Q2)
- 10 okt – 20 nov (Q3)
Övriga dagar är "utanför säsong". Proxyn är grov: bolag med avvikande räkenskapsår och nyheter under säsong
misklassificeras, vilket späder ut en eventuell skillnad. Fönstren ändras inte efter utfall.
Celler: **R** = rapportsäsong; **RG** = rapportsäsong och gap ≥ 3 % (gap definierat som i första studien).
Komplementen (utanför säsong; säsong utan gap) rapporteras beskrivande.

**Del B — äkta katalysatorer (körs inte nu).**
- *Rapportdag:* händelsedagen t är lika med det senaste fångade `announcementDate` (med `dateIsEstimate = false`)
  i `earnings_snapshot` för värdepappret, fångat före t. Alla andra händelser är jämförelsegrupp.
- *Insynsköp:* värdepappret har klusterköp enligt `InsiderConvictionService` (≥ `frosk.insider.min.buyers`
  distinkta insynspersoner inom `frosk.insider.window.days`, parametrarna fastställs till sina värden vid
  körningsdagen och loggas i §9 innan körning) som slutar före t.
- *Startvillkor, alla måste vara uppfyllda:* (1) insamlingen av rapportdatum bekräftad: minst en snapshot per
  vardag och aktivt `.ST`-papper under minst 90 % av dagarna sedan 2026-08-10; (2) minst ett fullt rapporttillfälle
  för Q3 (okt–nov 2026), Q4 (jan–feb 2027) och Q1 (apr–maj 2027) fångat; (3) minst 150 händelser i den berörda
  cellen med känt utfall (H = 5). Tidigast **2027-05-31**. För insynsköp: FI-synken verifierad och minst 12 månaders
  historik inläst.
- Om villkoren inte är uppfyllda vid 2027-05-31 skjuts del B upp och loggas; testet körs inte på för få händelser.

## 3. Data
Samma som första studien (appens `/metadata` och `/prices`, YAHOO, aktiva och inaktiva papper) för del A. Del B kräver
`earnings_snapshot` och `insider_trade`, som i dag inte kan läsas via REST. Ett read-only endpoint (konsument: detta
test) är en förutsättning och bedöms separat.

## 4. Mått
Som första studien: medel marknadsjusterad nettoavkastning (pe), median, vinstandel, 90 % CI, day-block-p (ensidigt
> 0), halvor efter händelsedatum, största andel från en ticker, stresskostnad. Holm-justering över **R och RG** (del A)
respektive över de berörda cellerna i del B.

## 5. Beslutsregel (alla villkor, per cell; en cell räcker)
1. Medel marknadsjusterad nettoavkastning ≥ **+0,50 pe** (H = 5).
2. Holm-justerat p < **0,05**.
3. Medel > 0 i båda halvorna av händelsedatumen.
4. n ≥ 100 händelser.
5. Ingen enskild ticker > 15 % av cellens händelser.
6. Medel > 0 vid stresskostnad 0,60 pe.
Klarar en cell alla villkor: bygg en liten händelsesleeve i **skuggläge** (ingen order, ej i `PortfolioService`), med
likviditetsgrind och tidsbaserad exit, och mät den framåt innan något beslut om live. Klarar ingen cell: raketjakt
på daglig upplösning avskrivs även för rapportsäsong. Trösklar, fönster och H ändras inte för att rädda en cell.
Om del A klarar och del B inte kan köras ännu: del A:s resultat gäller proxyn och får inte tolkas som bevis för
rapportdagseffekt.

## 6. Det som INTE görs
Inga andra säsongsfönster, inga fler delningar (sektor, månad, volymmultipel, HedgeIndex), inga andra horisonter än
H = 5 för beslut, inga andra katalysatordefinitioner. Inga ändringar i produktionskod som del av testet; undantaget
är ett read-only endpoint för del B om det beslutas separat.

## 7. Förväntat utfall
Lågt förhandsutfall för att något klarar kraven: första studien ger −0,66 pe före kostnad i snitt, och en
delgrupp behöver lyfta det över +0,80 pe före kostnad. Rimlig förväntan för R: nära snittet (−0,5 till −1,0 pe netto),
eftersom proxyn är grov. RG är den mest sannolika cellen att avvika (gap + volym + rapport), men n blir litet.
Ett negativt eller neutralt utfall är det troliga och ska läsas som att fortsättning inte räcker över kostnaden,
även när rapportsäsong tas i beaktande.

## 8. Genomförande
Del A: samma kod som första studien (`RocketEventStudyIT`, eller JavaScript-porten i appens webbläsarpanel om Maven
inte är tillgängligt) med två extra filter på `eventDate`. Del A körs först efter att denna fil är sparad och
oförändrad. Del B: ny metod i testet som läser `earnings_snapshot`/`insider_trade` via repository, efter att
startvillkoren i §2 är uppfyllda. Åtgärder som behövs för del B, utanför detta test: (1) verifiera att
`EarningsCalendarService.captureAll()` körs i Tier-1-synken (anropas från `HighLander.syncTier1`) och att rader skrivs;
(2) verifiera FI-endpointen och kör `POST /insider/sync`; (3) besluta om ett read-only endpoint.

## 9. Avvikelselogg
| Datum | Avsnitt | Ändring | Skäl |
|---|---|---|---|
| 2026-12-12 | §8 | Del A kördes som JavaScript-port i appens webbläsarpanel (omskriven, ej samma kod som första körningen); bootstrap-RNG (mulberry32, frö 12345) skiljer sig från Java; n=840 efter kravet på ≥20 jämförelsepapper per dag (843 före) | Maven/Java 21 saknas på enheten; inget ändrades efter att utfall setts |

## 10. Resultat
Del A körd 2026-12-12 (H=5, marknadsjusterat, netto efter 0,30 pe, day-block bootstrap B=4000):

| Cell | n | medel pe | median | vinstandel | CI90 | p | halva 1 | halva 2 | max ticker | stress |
|---|---|---|---|---|---|---|---|---|---|---|
| Alla (ref) | 840 | −0,96 | −1,06 | 0,42 | [−1,54, −0,43] | 0,999 | −1,00 | −0,92 | 2,6 % | −1,26 |
| R (rapportsäsong) | 532 | −0,78 | −0,98 | 0,43 | [−1,30, −0,24] | 0,991 | −0,54 | −1,00 | 2,1 % | −1,08 |
| RG (säsong + gap≥3 %) | 305 | −0,42 | −0,49 | 0,46 | [−1,06, +0,25] | 0,849 | −0,10 | −0,70 | 2,6 % | −0,72 |
| Utanför säsong (beskr.) | 308 | −1,28 | −1,33 | 0,42 | [−2,49, −0,17] | 0,973 | −1,50 | −1,05 | 4,9 % | −1,58 |
| Säsong utan gap (beskr.) | 227 | −1,26 | −1,52 | 0,38 | [−2,08, −0,44] | 0,992 | −0,99 | −1,56 | 3,1 % | −1,56 |

**Utfall: H4 och H5 underkända.** Ingen cell klarar villkor 1 (≥ +0,50 pe), 2 (p<0,05), 3 (båda halvor >0) eller 6 (stress >0). n och tickerspridning (villkor 4, 5) är uppfyllda för R och RG.
Beskrivande: säsongshändelser är något mindre dåliga än övriga (−0,78 mot −1,28), och gap-händelser under säsong är närmast neutrala (−0,42, CI innehåller 0), men det är långt från kravet och ingen vinstmarginal efter kostnad. Slutsats: raketjakt på daglig upplösning efter prisspik avskrivs även med rapportsäsongsproxy. Del B (äkta rapportdag/insynsköp) kan inte köras före 2027-05-31 och bedöms med sina egna startvillkor.
