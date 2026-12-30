# Pre-registration — volatilitetsstyrd indexexponering (test B)

Skriven 2026-12-30, FÖRE att regeln har räknats på någon kursserie. **Status: väntar på Fredriks godkännande. Testet körs
inte innan dess.** Ändring efter första utfallet = avvikelse i §9, och testet blir explorativt.

## 0. Fråga
Blir avkastningen per risk bättre om man äger mindre index när svängningarna väntas bli stora?

**Känt i förväg:** krascherna 2008 och 2020 är allmänt kända, och studier av metoden finns (Moreira & Muir för, Cederburg m.fl.
mot). Frosk visar redan en exponeringssiffra för ^OMX, men dess resultat har aldrig räknats ut.

## 1. Data (låst)
- ^OMX, ^GSPC, ^GDAXI, ^FTSE och ^N225: dagliga stängningskurser från Yahoo, från 2000-01-01 eller första
  tillgängliga dag, till och med 2026-12-30.
- De fyra utländska finns med för att resultatet inte ska vila på en enda marknad.
- Dagar utan kurs hoppas över. En dagsrörelse över 25 % granskas och utesluts bara om den är ett datafel; loggas i §9.
- Prisindex utan utdelning (utom ^GDAXI). Det gäller både regeln och jämförelsen.

## 2. Regel (låst)
- **Prognos:** EWMA på kvadrerade logavkastningar, lambda 0,94, årstakt med 252 dagar. De första 252 dagarna är inkörning.
- **Exponering:** `min(100 %, 12 % / prognos)`. Ingen belåning. Resten är kassa med 0 % ränta.
- **När:** beräknas vid stängning veckans sista handelsdag, genomförs vid nästa handelsdags stängning.
- **Buffert:** ändras bara om skillnaden mot nuvarande exponering är minst 10 procentenheter.
- **Kostnad:** 0,1 % av omsatt belopp.

## 3. Jämförelse (låst)
- **Index rakt av:** 100 % hela tiden.
- **Fast andel:** samma snittexponering som regeln fick, konstant. Den visar om nyttan kommer av *timingen* eller bara av
  att äga mindre aktier. Med 0 % ränta har den samma Sharpe som index, så Sharpe-jämförelsen täcker båda; nedgången
  jämförs mot den fasta andelen.

## 4. Mått
- **Huvudmått:** skillnad i årlig Sharpe efter kostnad, regeln minus index, i snitt över de fem indexen.
- **Osäkerhet:** block-bootstrap med 63-dagarsblock, 4 000 dragningar, fast frö 12345. Samma kalenderblock för alla index,
  eftersom de rör sig ihop. Ensidigt p.
- **Halvor:** delas mitt i den gemensamma perioden.

## 5. Beslutsregel (alla måste uppfyllas)
1. Skillnaden är minst **+0,10** i snitt.
2. p < 0,05.
3. Skillnaden är över noll i båda halvorna.
4. Skillnaden är över noll för ^OMX.
5. Största nedgången är mindre än för den fasta andelen i minst 4 av 5 index.

**Godkänt:** rekommenderad exponering visas i skuggläge i 6 månader, som driftkontroll. Riktigt kapital kräver dessutom
`plan-okad-avkastning-2026-12.md` §7, med Deflated Sharpe som räknar alla tidigare test.
**Underkänt:** idén avskrivs i den här formen. Exponeringssiffran i dashboarden är då bara information.

## 6. Redovisas utan beslutsvikt
Volatilitetsmål 10 % och 15 %, lambda 0,97, varje index för sig, omsättning per år och total avkastning mot index.

## 7. Det som INTE görs
Inga andra mål, prognosmodeller, frekvenser eller buffertar efter att utfallet setts. Ingen belåning. HAR används inte: den
har inte klarat frosks egen kontroll mot EWMA (p = 0,12).

## 8. Förväntat utfall
Tydligt mindre nedgångar än index rakt av, men en liten Sharpe-förbättring, troligen under +0,10. Lägre total avkastning än
index, eftersom snittexponeringen är under 100 %.

## 9. Avvikelselogg
| Datum | Avsnitt | Ändring | Skäl |
|---|---|---|---|

## 10. Resultat
Inte körd.
