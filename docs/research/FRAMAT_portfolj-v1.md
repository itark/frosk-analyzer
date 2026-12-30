# Framåtmätning: portfölj v1

Skriven 2026-12-30, innan någon dag med de nya reglerna har mätts. Beslutad av Fredrik samma dag.
Reglerna: git-taggen `portfolj-v1`. Bakgrund: `strategier-mot-index-2026-12-30.md`.

## Vad som mäts
- **Start:** snapshotet från 2026-12-30. Första mätdagen är nästa börsdag; innehavet räknas från dagen efter det.
- **Portfölj:** de dagliga snapshotens innehav, lika vikt, minst 10 platser (tomma platser är kassa utan ränta).
- **Riktmärke:** XACT Sverige, utdelningsjusterad.
- **Kostnad:** 0,2 % per köp och sälj. Spread ingår inte, så resultatet är något för ljust.
- **Officiell siffra:** `GET /omx/performance?courtage=0.2&slots=10`. Andra inställningar är bara till för att titta.

## Låst
| Regel | Värde |
|---|---|
| Lägsta SQN för ny position, i procent efter avgift | 0 |
| Minsta antal avslutade affärer i aktien | 2 |
| Strategins samlade affärer vid kort historik | av |
| Platser SwedishLongTermMomentum / övriga | 25 / 12, halverat vid HedgeIndex 4–7, noll från 8 |
| Högsta andel per sektor (SwedishLongTermMomentum) | 30 % |
| Positioner per aktie | 1 |
| Ingående strategier och deras köp- och säljregler | som i taggen |

## Vad som får ändras
- **Rena fel** i data eller kod får rättas. De loggas nedan med datum och effekt.
- **Allt annat är en ny version.** Den får egen tagg och eget startdatum, och mätningen börjar om. v1 redovisas ändå.

## Avbrott
Portföljen pausas och kapitalet går till indexkärnan om den ligger **minst 10 procentenheter efter XACT Sverige** eller
**minst 15 % under sin egen topp**. Fältet `stop` i svaret blir då `true`. Paus betyder skuggläge: mätningen fortsätter.

## Avstämning
- Varje månad: avvikelser, fel och avbrottsregeln. Inga regeländringar.
- 2027-12-30: utvärdering. Efter ett år är osäkerheten ungefär ±20 procentenheter mot index, så ett bra utfall är
  **inte** bevis för en kant. Riktigt kapital kräver reglerna i `plan-okad-avkastning-2026-12.md` §7.

## Logg
| Datum | Händelse | Effekt |
|---|---|---|
| 2026-12-30 | Start | |
