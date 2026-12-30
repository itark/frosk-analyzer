# Varför strategierna inte slår index, och nya urvalsregler (2026-12-30)

Underlag: affärerna i frosk efter att kursluckorna fyllts 2026-12-30, 2023-05 till 2026-12. Allt är in-sample: perioden
är redan sedd, och flera varianter är provade. Inget här är bevis för en kant. Inte finansiell rådgivning.

## Metod
- Avkastning per affär efter 0,2 % avgift per köp och sälj. "Korgen" är alla svenska aktier i databasen med minst
  1 Mkr i medianomsättning per dag, lika vikt, ombalanserad månadsvis. OMX är prisindex utan utdelning.
- Intervall: 95 %, bootstrap på månadsblock. Portföljer: 2024-07 till 2026-12, lika vikt varje dag, HedgeIndex-tak som i
  `PortfolioService`.
- **Kända fel som gynnar portföljerna:** avlistade bolag saknas, daglig omviktning är gratis, spread ingår inte.

## 1. Var avkastningen försvinner
Per affär, procentenheter efter avgift (öppna affärer till senaste kurs):

| Strategi | Affärer | Mot korgen | Mot OMX |
|---|---|---|---|
| SwedishLongTermMomentum | 1 743 | −0,20 (−0,95 till +0,57) | −0,38 (−1,15 till +0,35) |
| CANSLIM | 1 327 | −0,43 (−1,13 till +0,32) | −1,10 (−1,86 till −0,40) |
| ShortTermMomentumLongTermStrength | 1 085 | −1,40 (−2,49 till −0,24) | −1,49 (−2,68 till −0,24) |
| HighLander | 81 | −2,55 (−7,05 till +2,24) | −4,21 (−8,09 till +0,61) |

1. **Avgiften är lika stor som eftersläpningen.** En affär kostar 0,40 och hålls i median 10–22 handelsdagar. Före avgift
   ligger SwedishLongTermMomentum och CANSLIM ungefär som korgen: varken kant eller skada.
2. **Fel jämförelsebas för små bolag.** Från 2024-07 gav korgen +15 % och OMX +31 %. Strategierna väljer ur korgen, men
   storbolagen drog index.
3. **ShortTermMomentum väljer sämre än slumpen.** Aktierna gick sämre än korgen 5, 20, 60 och 120 dagar efter köp.

## 2. Alternativ som inte höll
| Idé | Utfall |
|---|---|
| Behåll SwedishLongTermMomentums köp längre (60 / 120 / 180 dagar) | +0,3 / +0,7 / +0,6 mot korgen, alla intervall täcker noll |
| 12-1-momentum, topp 30, kvartalsvis med buffert | +2 % mot korgens +15 %; mellan +2 och +19 % beroende på startmånad |
| Samma, halvårsvis | +12 % |
| Momentum delat med volatilitet | −1 % |
| Låg volatilitet, kvartalsvis | +20 %, Sharpe 0,68, under OMX |
| 30 mest omsatta, kvartalsvis | +30 %, i praktiken OMX |

## 3. Urvalsreglerna i portföljen
| Regler | Avkastning | Sharpe | Största nedgång | Positioner |
|---|---|---|---|---|
| Gamla: SQN ≥ 1, vinstandel ≥ 40 % | +42 % | 0,90 | −21 % | 15 |
| Nya, minst 5 affärer, annars strategins alla affärer | +23 % | 0,61 | −19 % | 21 |
| Nya, minst 5 affärer, annars utanför | +41 % | 0,94 | −16 % | 15 |
| **Nya, minst 2 affärer, annars utanför (valda)** | **+46 %** | **1,26** | **−12 %** | 31 |
| OMX | +31 % | 0,76 | −21 % | |

- Utan de två aktier som bidrog mest faller de gamla reglerna till +18 %, de nya till +36 %. Den större spridningen är det
  främsta skälet till valet.
- Skillnaden mot de gamla reglerna är inte säker: +1,3 procentenheter per år (−16,8 till +14,0). Mot OMX: +3,6 (−8,9 till
  +18,0).
- Den valda varianten är den bästa av fyra provade och därför troligen för ljus.

## 4. Slutsats
- Ingen regel som provats här ger en säkerställd kant mot OMX. Det stämmer med `plan-okad-avkastning-2026-12.md`: indexkärna
  först, frosk som riskmotor och testbänk.
- Störst säker effekt har färre affärer och lägre kostnad, inte fler filter.

## 5. Nästa steg
1. Låt de nya urvalsreglerna löpa framåt oförändrade och jämför med OMX i dashboardens kärnjämförelse. Bara data efter
   2026-12-30 räknas.
2. ShortTermMomentum: beslut om paus. Per affär är eftersläpningen säker, men utan den gick portföljen något sämre i
   simuleringen (+37 % mot +46 %), så portföljtestet stöder inte en paus.
3. Test B i planen (volatilitetsstyrd exponering) på lång historik, med pre-registrering. Den prövar risk i stället för
   aktieval och går att köra på index utan överlevnadsbias.
