# Pre-registration — kombinera strategier: konfluens och diversifiering

Skriven 2026-12-17, FÖRE att strategiernas affärer hämtats eller analyserats tillsammans. Ändring efter första
utfallsanalys = avvikelse i §8, och testet blir explorativt. Ramverk som `PREREG_rocket_event_study.md`.

## 0. Bakgrund och viktig begränsning
Frosk utvärderar varje strategi för sig. Frågan: ger det något att kombinera dem? Två delar:
(A) **Konfluens** — är ett köp bättre när en annan strategi köper samma aktie samtidigt?
(B) **Diversifiering** — är strategiernas avkastning så olika att en jämnvikt mix ger bättre riskjusterad avkastning?

**Begränsning, känd i förväg:** datan är strategiernas *backtester* i databasen (`/featuredStrategies`, period
2023-04-24 – 2026-12-16). Flera strategier har gjorts om och kalibrerats mot samma data (CHANGELOG P4–P6). Nivåerna är
därför optimistiska. (A) jämför inom samma strategi och samma data, vilket tar bort en del av den skevheten men inte all.
(B) är beskrivande: urval av strategier eller vikter i efterhand vore överanpassning.

## 1. Strategier som ingår (låst)
Dagliga aktiestrategier med affärer i YAHOO-data: CANSLIM, DailyOversoldBounce, EMATenTwenty, Engulfing, Harami,
HighLander, NewsBreakout, RunawayGAP, ShortTermMomentumLongTermStrength, SimpleMovingMomentum, SwedishLongTermMomentum,
TrendFollowing. Ej: makro/hedge/FX/index, intraday-strategier, OMXS30Swing (index).

## 2. Definitioner (låsta)
- **Affär:** BUY följd av nästa SELL för samma (strategi, papper). Avkastning = sälj/köp − 1 (strategins egna
  priser), minus **0,30 pe**. Öppna affärer utgår.
- **Marknadsjustering:** minus medelavkastningen för alla papper som klarar likviditetsgrinden (stängning ≥ 5 kr,
  median 20-dagars omsättning ≥ 5 MSEK) över samma köp- och säljdag (stängning till stängning). Affärer i papper som inte
  klarar grinden dagen före köp utgår (samma universum som tidigare studier).
- **Konfluent affär:** en *annan* strategi i listan har en BUY i samma papper inom ±3 handelsdagar från köpdagen,
  eller har en öppen position i papperet på köpdagen.
- **Dag för block:** köpdagen.

## 3. Hypoteser
- **C1 (huvud):** konfluenta affärer har högre marknadsjusterad nettoavkastning än icke-konfluenta, mätt *inom
  strategi*: skillnad = medel över strategier (vägd med antal konfluenta affärer) av (medel konfluent − medel ej konfluent).
- **C2:** konfluenta affärer har marknadsjusterad nettoavkastning > 0 (alla strategier poolade).
- **B (beskrivande, ingen beslutsvikt):** korrelationsmatris för strategiernas dagliga avkastning (likaviktat över
  öppna positioner per strategi, 0 när ingen position), samt Sharpe för en jämnvikt mix av alla strategier jämfört med
  medianen av de enskilda strategiernas Sharpe (inte den bästa — den är vald i efterhand).

## 4. Statistik
Day-block bootstrap på köpdagar, B = 4 000, fast frö; för C1 dras dagar och skillnaden räknas om inom strategi i varje
dragning. Ensidigt p. Holm över C1 och C2. Halvor efter köpdatum.

## 5. Beslutsregel (C1 och C2 var för sig; C1 är det som avgör om kombination ska byggas)
1. C1: skillnad ≥ **+0,50 pe** per affär; C2: medel ≥ **+0,50 pe**.
2. Holm-justerat p < 0,05.
3. Samma tecken (> 0) i båda halvorna.
4. n konfluenta affärer ≥ 100, och minst 3 strategier bidrar med ≥ 20 konfluenta affärer var.
5. Ingen enskild strategi står för > 50 % av de konfluenta affärerna.
Klarar C1: bygg en konfluens-flagga i skuggläge (portföljen ändras inte) och mät framåt i minst 6 månader innan beslut.
Klarar inte C1: konfluens avskrivs som urvalsregel på denna data. B rapporteras oavsett.

## 6. Det som INTE görs
Inga andra fönster än ±3 dagar, inga par-specifika kombinationer (12 strategier ger 66 par — för många test), ingen
viktoptimering, inget urval av "bästa" strategier till mixen.

## 7. Förväntat utfall
Osäkert. Forskning (separat sammanställning) talar för att oberoende signaler som är överens kan ge något, men många av
frosks strategier är momentum-/trendvarianter som ofta köper samma sak av samma skäl; då är "konfluens" mest ett mått på
stark trend, inte oberoende bekräftelse. Rimlig förväntan: liten positiv skillnad, under +0,50 pe.

## 8. Avvikelselogg
| Datum | Avsnitt | Ändring | Skäl |
|---|---|---|---|
| 2026-12-17 | §2 | **Fel i pre-regen upptäckt efter körning:** "BUY inom ±3 handelsdagar" tar med köp som sker *efter* vår köpdag — information som inte finns vid köpet (framåtblick). Känslighetsanalys utan framåtblick (annan strategi köpte inom 0–3 dagar *före* eller har öppen position) körd och rapporterad bredvid; den är den relevanta för beslut. Ändringen är gjord efter att utfall setts och är därför explorativ, men den kan bara sänka resultatet, inte höja det | Framåtblick ger en falsk kant |
| 2026-12-17 | §2, §4 | Efter oberoende granskning: (a) lagrade köp/sälj-datum är fyllnadsdagar till öppningskurs (2 060 av 2 060 kontrollerade BUY = dagens open), så marknadsjusteringen görs om öppning→öppning; (b) bootstrap med månadsblock i stället för dagar (överlappande affärer); (c) 95 % CI; (d) likaviktat över strategier som komplement; (e) B mot likviditetsfiltrerat universum med alfa/beta i stället för bara Sharpe. Allt explorativt, efter utfall | Granskningens högsta punkter: benchmarkfönster, beroende, för stark slutsats |
| 2026-12-17 | §1 | TrendFollowing och DailyOversoldBounce (20 affärer) faller bort i likviditetsgrinden/datakopplingen; HighLander har 26 affärer. Diversifieringsdelen (B) använder bara strategier med ≥ 100 affärer (9 st) | Datamängd |

## 9. Resultat
Körd 2026-12-17 (JavaScript i appens webbläsarpanel mot `/featuredStrategies` och `/prices`; bootstrap frö 12345).
27 709 affärer → 27 373 stängda → 10 623 i likvida papper med marknadsjustering (15 239 utgick i likviditetsgrinden).
Snitt alla affärer: **−0,46 pe** marknadsjusterat netto.

**Som pre-registrerat (±3 dagar):** 7 423 konfluenta (70 %).
- C1 skillnad inom strategi: **+0,91 pe** (CI90 [+0,58, +1,23], p ≈ 0; halvor +0,57 / +1,21). Formellt godkänd.
- C2 konfluenta affärer: **−0,22 pe** (CI90 [−0,40, −0,06], p 0,98). Underkänd.

**Utan framåtblick (avgörande, se §8):** 6 042 konfluenta.
- Skillnad inom strategi: **+0,06 pe** (CI90 [−0,34, +0,43], p 0,41; halvor −0,16 / +0,31). Ingen effekt.
- Konfluenta affärer: −0,48 pe; övriga: −0,44 pe.
- Hela C1-effekten ovan kom från affärer där en annan strategi köpte *efter* oss (1 381 affärer, +0,89 pe) — dvs.
  kursen fortsatte upp och utlöste fler momentumköp. Det går inte att handla på.

**Robusthet efter granskning (explorativ):** öppning→öppning-justering, månadsblock, 4 000 dragningar:
- Skillnad inom strategi (vägd): **+0,06 pe**, 95 % CI [−0,47, +0,57], p 0,41. Likaviktat över strategier: +0,07,
  95 % CI [−0,45, +0,59].
- Konfluenta affärer i sig: **−0,47 pe**, 95 % CI [−0,73, −0,20] — tydligt negativa.
- Ingen effekt upptäckt; en skillnad upp till ca +0,5 pe kan inte uteslutas statistiskt. Men även en sådan skillnad
  skulle bara göra konfluenta affärer mindre förlustbringande, eftersom de som grupp ligger säkert under noll.

**Slutsats C:** ingen konfluenseffekt upptäckt, och konfluens avskrivs som urvalsregel. Det pre-registrerade "godkännandet" av C1 är en artefakt av ett
fel i definitionen och ska inte byggas.

**B, diversifiering (beskrivande, brutto, daglig avkastning medan position finns, 9 strategier):**
- Parvis korrelation: median 0,33 (0,10 – 0,64). Strategierna är delvis överlappande, inte oberoende.
- Sharpe per strategi (årlig, brutto): median 0,04 (−0,47 – 0,80). Jämnvikt mix av alla nio: **0,17**.
  Likaviktat aktieuniversum som referens: −0,02.
- **Rättad referens:** universumet ovan saknade omsättningsgrind. Med samma likviditetsgrind som affärerna: Sharpe
  **0,60** — högre än både mixen och varje strategi utom Harami.
- Regression mot det likvida universumet (daglig, 3,6 år, brutto): mix alfa **−4,1 % per år** (t −0,96), beta 0,68.
  Normaliserad till bara investerade strategier: Sharpe 0,44, alfa −0,7 % (t −0,14), beta 0,85. Mixen är i praktiken
  marknadsexponering utan alfa — och detta före kostnad.
- Korrelation bara på dagar då båda är investerade: median 0,39 (0,12 – 0,69).
- (Ursprunglig text:) Mixen förbättrar riskjusterad avkastning jämfört med en typisk strategi, men utgångsläget är nära noll och detta är
  före kostnad, i backtester som delvis är kalibrerade på samma data. Diversifiering kan inte skapa en kant som de
  enskilda delarna saknar; den kan bara minska svängningarna runt den.

