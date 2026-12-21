# Pre-registration — att följa insynsköp (FI:s insynsregister)

Skriven 2026-12-14, FÖRE att någon insynsdata hämtats eller analyserats. Ändring efter första utfallsanalys =
avvikelse som loggas i §9 och gör testet explorativt. Samma ramverk som `PREREG_rocket_event_study.md`.

## 0. Bakgrund
Litteraturen (USA, Sverige) pekar på positiv avvikande avkastning efter insynsköp, större i små bolag och vid
stora eller klustrade köp; försäljningar saknar signal. Svenska belägg är mest uppsatser och väger lätt. Äldre studier
visar att vinsten till stor del försvinner efter transaktionskostnader, och att effekten är svagare i likvida bolag.
Frågan här: finns en effekt kvar **efter kostnad, i bolag som frosk faktiskt kan handla, med entry först efter
publicering**.

**Tidigare resultat som sätter förväntningen:** raketstudierna (prisspikar) gav −0,96 pe och −0,78 pe netto. Ingen insynsdata
är sedd eller analyserad före denna fil.

## 1. Hypoteser (riktning låst: högre än noll)
- **H8:** alla kvalificerande insynsköp (§2).
- **H9:** klusterköp (≥ 2 olika personer köper i samma emittent inom 30 kalenderdagar t.o.m. publiceringsdagen).
- **H10:** köp av VD eller finanschef.
Försäljningar och andra transaktionstyper testas inte.

## 2. Parametrar (låsta)
**Datakälla:** FI:s insynsregister via `POST /insider/backfill` (publiceringsdatum 2023-03-01 – 2026-12-11; prisdatan
börjar 2023-04-24, tidiga månaden behövs för klusterfönstret). Raderna sparas i `insider_trade`.

**Kvalificerande köp:** karaktär = Förvärv; instrumenttyp = Aktie; Närstående = Nej; transaktionsvärde (volym × pris,
SEK) ≥ **250 000**; ingen status Ändring/Makulerad. Transaktioner i annan valuta än SEK räknas om endast om kurs finns,
annars utgår de (antal rapporteras).

**Koppling till värdepapper:** i första hand ISIN mot databasen; om värdepapper saknar ISIN, normaliserat bolagsnamn.
Omatchade köp rapporteras. **Giltighetskrav:** minst 70 % av köp som klarar värdegrinden ovan måste kunna kopplas till
ett YAHOO-papper med prisdata, annars är testet ogiltigt och ska inte tolkas.

**Händelse:** publiceringsdag p (inte transaktionsdag). En händelse per (värdepapper, p). Flera köp i samma papper
inom 20 handelsdagar efter en händelse ger ingen ny händelse. Dessutom samma likviditetsgrind som tidigare, mätt dagen
före entry: stängning ≥ 5 kr och median 20-dagars omsättning ≥ 5 MSEK.

**Handel:** köp på öppning första handelsdagen efter p; sälj på stängning H handelsdagar senare (entrydagen är dag 1).
**H = 20 primär**; 5 och 60 sekundära. Kostnad **0,30 pe** roundtrip, stress 0,60. Marknadsjustering och bootstrap som
i `PREREG_rocket_event_study.md` §2 och §4 (alla likvida papper samma entrydag och H; day-block B = 4 000, fast frö).
Händelser utan fullt H-fönster räknas inte för det H.

## 3. Mått
Som i raketstudien: n, medel marknadsjusterad nettoavkastning (pe), median, vinstandel, 90 % CI, ensidigt day-block-p
(medel > 0), halvor efter händelsedatum, största tickerandel, stresskostnad, bruttomedel, antal per år, funnel
(rader → värdegrind → koppling → likviditet → händelser). Beskrivande, utan beslutsvikt: skillnaden mellan transaktionsdag
och publiceringsdag i dagar, samt medelavkastning transaktionsdag→publicering (hur mycket som redan är borta).
Holm-justering över H8–H10.

## 4. Beslutsregel (alla villkor, per hypotes; en räcker)
1. Medel marknadsjusterad nettoavkastning ≥ **+0,50 pe** (H = 20).
2. Holm-justerat p < **0,05**.
3. Medel > 0 i båda halvorna av händelsedatumen.
4. n ≥ 100 händelser.
5. Ingen ticker > 15 % av händelserna.
6. Medel > 0 vid stresskostnad 0,60 pe.
Klarar en hypotes alla villkor: skuggläge först (ingen order, ej i `PortfolioService`), insynsfilter som tillägg till
befintlig kandidatlista, mätt framåt innan beslut om live. Klarar ingen: insynsköp avskrivs som självständig signal i
daglig upplösning för dessa grindar. Trösklar, H och grindar ändras inte för att rädda en hypotes.

## 5. Det som INTE görs
Inga andra storleksgränser, roller, horisonter för beslut, sektorsnitt, eller transaktionstyper. Inga fler delningar
än H9 och H10. Små bolag under likviditetsgrinden ingår inte (litteraturens starkaste effekt ligger sannolikt där, så
ett nej här säger inget om dem; de går inte att handla med frosks nuvarande grindar).

## 6. Förväntat utfall
Måttligt förhandsutfall. Litteraturen ger ca 0,4 % per månad brutto i USA, och ca en tredjedel av det kommer inom första
månaden; efter 0,30 pe kostnad återstår lite. Likviditetsgrinden tar bort de bolag där effekten är störst. Rimlig
förväntan: nära noll till svagt positivt för H9 (kluster) och H10, sannolikt under +0,50 pe för H8. Ett neutralt
utfall är det mest troliga.

## 7. Genomförande
1. Kör `POST /insider/backfill?from=2023-03-01&to=2026-12-11` på Macen (FI går att nå därifrån; skalet i molnet blockeras).
   Kontrollera antal rader, andel `BUY`, kolumnerna `isin`, `position_title`, `closely_associated`.
2. Jämför ett stickprov av raderna mot FI:s webbsida innan studien körs (parserns kolumnnamn är overifierade).
3. Studien körs först när steg 1–2 är dokumenterade i §9. Koden: ny metod i `RocketEventStudyIT` eller ett eget test.
4. Parsern ändrades 2026-12-14 (se §9) och är **inte kompilerad eller körd mot riktig FI-data**.

## 8. Kända begränsningar (noterade i förväg)
Överlevnadsbias (avlistade bolag saknas); stängningskurser ej utdelningsjusterade; dag-för-dag-upplösning; FI garanterar inte
att registret är komplett; sena anmälningar (efter tre handelsdagar) ger publicering senare än transaktion och ingår som de är.

## 9. Avvikelselogg
| Datum | Avsnitt | Ändring | Skäl |
|---|---|---|---|
| 2026-12-14 | kod | `InsiderTradeClient`: datumintervall (`fetchPublished`), citat-säker CSV-delning, BOM, nbsp i tal, `OTHER` för transaktioner som inte är förvärv/avyttring (tidigare räknades allt utom förvärv som SELL), nya fält `isin`, `positionTitle`, `closelyAssociated`; ny `InsiderConvictionService.backfill` och `POST /insider/backfill` | Historik behövs för testet; ändringen gjordes före att någon data hämtats |
| 2026-12-14 | kod | Datakorrigeringar före analys: FI-exporten är UTF-16 (avkodning rättad); exporten ger högst 1000 rader per anrop, så första backfillen (månadsvis) blev ofullständig i 30 av 33 månader — backfill görs nu vecka för vecka och delar fönster som når taket; textfält kapas till 255 tecken; `toLocalDate` hanterar `java.sql.Date` | Ingen avkastning har setts; enbart datainsamling |
| 2026-12-14 | §7 | Backfill komplett: 198 veckor 2023-03-01–2026-12-14, inga misslyckade fönster, inget fönster på radtaket; 36 274 BUY-rader. Stickprov: Cint 2023-03-01 (Misel, 25 000 à 18,8846, tx 2023-02-28) stämmer exakt mot FI:s webbsida | Verifiering enligt §7 steg 1–2, före analys |
| 2026-12-14 | §2 | Instrumenttyp och status/korrigering sparas inte i `insider_trade`. Ersätts av: instrumentnamn som innehåller option/teckningsoption/konvertibel/BTA/obligation utgår; korrigeringar kan ge dubbletter men dedupen (en händelse per papper inom 20 handelsdagar) tar dem | Fälten saknas i tabellen; beslutat före avkastning setts |
| 2026-12-14 | §2 | Koppling: `Security` saknar ISIN, så kopplingen görs på normaliserat namn (emittent, sedan instrumentnamn; därefter emittent som börjar med bolagsnamnet, ≥4 tecken). Aktieslag enligt "ser. X" i instrumentnamnet, annars B-aktien. Kopplingsgrad 92,7 % (5 572 av 6 009 SEK-köp ≥ 250 000 kr, ej närstående) — giltighetskravet 70 % uppfyllt. Omatchade (t.ex. Götenehus, H&M, SEB, SCA) utgår | ISIN saknas i databasen; beslutat före avkastning setts |
| 2026-12-14 | §1 | Tolkning: varje hypotes har egna händelser med egen 20-dagarsdedup. H8 = varje kvalificerande köp. H9 = första publiceringsdag då ≥ 2 olika personer har kvalificerande köp i samma papper inom 30 kalenderdagar t.o.m. den dagen. H10 = kvalificerande köp där befattningen är VD eller finanschef (VD/CEO/CFO/finanschef/ekonomichef, ej "vice"). Klustret räknas på kvalificerande köp | Pre-regen var otydlig; beslutat före avkastning setts |

## 10. Resultat
Körd 2026-12-14 (JavaScript i appens webbläsarpanel mot `/insider/trades`, `/metadata`, `/prices`; bootstrap mulberry32, frö 12345).

**Funnel:** 36 274 BUY-rader → 35 268 i SEK (1 006 i annan valuta utgår) → 24 613 ej närstående → 23 553 aktier
(optioner m.m. bort) → 5 600 ≥ 250 000 kr → 5 193 kopplade (92,7 %) → 5 134 med prisdata. Händelser efter entry-
och likviditetsgrind samt 20-dagarsdedup: H8 1 206, H9 475, H10 649. Per år (H8): 2023 179, 2024 291, 2025 376, 2026 360.

**H = 20 (primärt), marknadsjusterat, netto efter 0,30 pe:**

| Hyp | n | medel pe | median | vinstandel | CI90 | p | Holm-p | halva 1 | halva 2 | max ticker | stress | brutto rå |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| H8 alla köp | 1 184 | +0,07 | −0,23 | 0,49 | [−0,30, +0,43] | 0,378 | 1,00 | +0,52 | −0,28 | 2,0 % | −0,23 | +0,74 |
| H9 kluster | 464 | −0,52 | −0,73 | 0,45 | [−1,17, +0,14] | 0,900 | 1,00 | −0,50 | −0,53 | 5,2 % | −0,82 | +0,15 |
| H10 VD/CFO | 632 | −0,08 | −0,38 | 0,48 | [−0,63, +0,44] | 0,609 | 1,00 | −0,06 | −0,11 | 3,8 % | −0,38 | +0,61 |

**Sekundärt (ingen beslutsvikt):** H = 5: H8 +0,06, H9 −0,23, H10 −0,16. H = 60: H8 +0,62 (p 0,09), H9 −0,63, H10 +0,84
(p 0,09, median +0,42); båda med positiva halvor men CI som innehåller noll och inte Holm-justerade.

**Beskrivande:** medelfördröjning transaktion → publicering 3,6 dagar (median 0). Aktien steg i snitt +1,2 % (median
+0,9 %, ej marknadsjusterat) mellan transaktionsdagen och dagen före entry, alltså innan en utomstående kan agera.

**Utfall: H8, H9 och H10 underkända.** Ingen hypotes klarar villkor 1 (≥ +0,50 pe), 2 (Holm-p < 0,05) eller 6 (stress > 0);
H9 och H10 klarar inte heller villkor 3 (båda halvor > 0). n och tickerspridning är uppfyllda. Klusterköp är, mot förväntan,
sämst. Slutsats enligt §4: insynsköp avskrivs som självständig signal på 20 dagar för frosks likvida bolag. Den svaga
positiva tendensen på 60 dagar för alla köp och VD/CFO-köp är explorativ och kräver i så fall en egen pre-registrering
med 60 dagar som primär horisont, utvärderad på data efter 2026-12-14.
