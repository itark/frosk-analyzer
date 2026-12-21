# Tidsserieprognos i frosk — var passar det, vilka verktyg finns, vad kan införas

Datum: 2026-12-12. Underlag: kodgenomgång av frosk-analyzer + litteratur/verktygssökning (källor sist).
Status: analys, inget är implementerat.

## 1. Sammanfattning

- **Prognostisera risk, inte avkastning.** Kursriktning är nästan oförutsägbar; volatilitet, regim och volym är persistenta och därmed prognosbara. Det är där prognos ger mest värde per insatt timme.
- **Frosk har redan tre prognosspår:** Prophet-tjänsten (daglig PnL, rådgivande), GARCH-regimtjänsten (gate i ShortTermMomentum), LSTM-filter (krypto-pilot, i praktiken kollapsad enligt `vwap-ml-filter-plan-2026-10.md`), samt `OmxVolForecast` (HAR/EWMA-prognos för ^OMX som loggas dagligen). Det saknas en gemensam utvärdering mot enkla baslinjer.
- **Rekommendation:** (1) bygg ett gemensamt prognoslogg- och utvärderingsramverk, (2) lyft volatilitetsprognos (HAR/GARCH) till positionsstorlek och stoppavstånd, (3) pilota en förtränad grundmodell (Chronos-2 eller TimesFM 2.5) som *utmanare* i skuggläge, (4) låt ingen prognos styra riktiga beslut före pre-registrerad out-of-sample-test.

## 2. Vad litteraturen säger (kort)

- Förtränade tidsseriemodeller (TimesFM 2.5, Moirai-2.0, Chronos/Chronos-2) ger på likvida aktier bara små och glesa förbättringar över random walk; få Diebold-Mariano-test blir signifikanta (Noguer i Alonso & Franklin 2026).
- Flera studier hittar att grundmodeller inte slår enkla volatilitetsbenchmarks på tusentals aktier, och att prognoserna ofta "kollapsar" till nära noll vid låg förutsägbarhet.
- För Value-at-Risk är zero-shot TimesFM inte optimalt mot GARCH; finjustering förbättrar tydligt.
- Volatilitetsstyrning ("vol-managed") förbättrar Sharpe i många studier men inte alla (Cederburg m.fl. 2019 finner ingen signifikant vinst); bättre vol-prognos gör det mer robust, och GARCH/GJR slår ofta naiv historisk vol.
- Tolkning för frosk: förvänta dig förbättrad *riskkontroll*, inte nytt alfa. Allt som påstår alfa ska behandlas som obevisat.

## 3. Var i frosk prognos passar (rangordnat)

| # | Användning | Varför | Nuläge i frosk | Evidens | Insats |
|---|---|---|---|---|---|
| 1 | **Volatilitetsprognos per aktie och index** → positionsstorlek (vol-targeting), ATR-stoppavstånd, vol-tak i SLMS | Volatilitet klustrar; bäst belagd | `OmxVolForecast` (HAR/EWMA, endast ^OMX), `GarchServiceClient` (regim), SLMS använder historisk vol (tak 0,60) | Hög | Låg–medel |
| 2 | **Kvantilprognos / VaR / ES** för portföljen → `TailRiskHedgeService`, HedgeIndex-tiers | Svansrisk styr hedge-storlek | Hedge styrs av HedgeIndex-poäng, ingen explicit svansprognos | Medel (GARCH stark baslinje; grundmodell behöver finjustering) | Medel |
| 3 | **Regim-/HedgeIndex-prognos** (nästa 5–10 dagars poäng eller övergångssannolikhet) med VIX, VVIX, räntor, ^OMX som kovariater | Regimer är persistenta → mer förutsägbara än avkastning; tiers (0-3/4-7/8+) halverar/nollar portföljen, så tidig varning har värde | HedgeIndex beräknas av 18 Yahoo-indikatorer, ingen framåtblick | Medel | Medel |
| 4 | **Meta-labeling** av strategisignaler (blir signalen vinstgivande efter kostnad?) | Rätt fråga i stället för "vart går kursen" | Plan finns för VWAP (krypto); equity saknas | Medel | Medel–hög |
| 5 | **Volym-/likviditetsprognos** (intradagskurva, dagsvolym) | Volym är starkt säsongsstyrd → prognosbar; stödjer likviditetsregel och ORB/VWAP-timing | Likviditetsregel finns, ingen prognos | Medel | Låg–medel |
| 6 | **Riskkon för egen PnL** (bootstrap/Monte Carlo av equity-kurvan) | Prophet på daglig PnL fångar trend/säsong som sällan finns i en strategis PnL; en fördelning över utfall är mer ärlig än en punktprognos | Prophet-tjänsten, `GET /forecast/daily-pnl` (rådgivande) | Låg för Prophet | Låg |
| 7 | **Avkastningsprognos per aktie med grundmodell** | Svagast evidens; skuggläge/utmanare endast | Finns inte | Låg | Medel |

Obs om #6: jag har inte granskat Prophet-tjänstens faktiska utdata; bedömningen bygger på principen att en strategis PnL drivs av marknaden snarare än kalender. Kontrollera mot utfall innan du drar bort den.

## 4. Verktygslandskap

**Klassiska (lokalt, snabba, förklarbara)**
- `arch` (GARCH/GJR/EGARCH) och `statsmodels` (ARIMA, HAR via OLS) — standard för volatilitet.
- `statsforecast` (Nixtla; AutoARIMA/ETS/Theta, Numba-snabb, tusentals serier) — bra baslinje.
- `Prophet` (finns i frosk) — enkel, men i jämförelser ofta slagen av ETS/ARIMA-varianter.
- Ramverk för jämförelse: `Darts`, `sktime`, `neuralforecast` (NHITS, PatchTST m.fl.).

**Grundmodeller (förtränade, zero-shot, probabilistiska)**
- **Chronos-2** (Amazon, 120M och 28M varianter, stödjer kovariater/multivariat, Apache 2.0). ONNX-exporter finns (OpenSTEF, sktime, kashif); CPU-latens uppmätt runt tiotals ms per serie.
- **TimesFM 2.5** (Google, 200M, 16K kontext, Apache 2.0); PyPI-versionen släpar, installera från GitHub. Långsammare än Chronos-2 i en mätning (≈86 ms mot 4–7 ms på GPU).
- Moirai-2.0, TiRex, Toto, Sundial — konkurrenter i benchmarks; **TimeGPT** är betal-API (data lämnar datorn).
- Öppna vikter + Apple Silicon: 28M–200M-modellerna är små nog för att köras på din Mac.

**JVM-sidan**
- Det finns ingen mogen JVM-native grundmodell. Alternativ: (a) Python-mikrotjänst (samma mönster som `frosk-prophet-service`, `frosk-lstm-service`, GARCH-tjänsten) eller (b) ONNX Runtime Java mot en ONNX-export. (b) är otestat här: Chronos-2 kräver särskild förbehandling (skalning, padding), så (a) är det säkra första steget.
- Redan i Java: ta4j 0.16, commons-math3 3.5. HAR/EWMA kan köras direkt i Java (görs redan i `OmxMath`).

## 5. Data från Yahoo — vad räcker och vad saknas

- **Räcker för:** daglig OHLCV för 977 svenska papper med flerårig historik (justerad stängning), HedgeIndex-världsindex (VIX, VVIX, räntor, valutor), fundamenta. Det räcker för vol-, regim- och kvantilprognoser och för utvärdering med walk-forward.
- **Range-baserade volatilitetsestimatorer** (Parkinson, Garman-Klass, Rogers-Satchell) går att räkna från daglig OHLC och är betydligt effektivare än close-to-close. Billigt förbättringssteg före riktiga realized-vol-mått.
- **Saknas / begränsat:** (1) Intradag 15m har bara ca 30 dagars retention hos er (Yahoo begränsar själv hur långt tillbaka 15m-data går) → för kort för att träna intradagsmodeller; bygg arkiv först (samma slutsats som i VWAP-planen). (2) Avlistade bolag saknas → överlevnadsbias i all aktieträning. (3) Yahoo-fundamenta är punkt-i-tid först när ni själva loggat dem. (4) Ingen riktig realized vol; ingen orderbok.

## 6. Hur det bör införas

**Principer (samma som i VWAP-planen och befintliga PREREG-filer)**
1. Pre-registrera varje utvärdering (`PREREG_*.md`) innan hold-out rörs.
2. Baslinjer först: random walk, EWMA, HAR, GARCH. Nytt måste slå dessa out-of-sample, inte bara in-sample.
3. Purged walk-forward med embargo; mät med QLIKE (volatilitet), pinball loss (kvantiler), Diebold-Mariano, och ekonomiskt utfall efter kostnad.
4. Skuggläge före aktivering; fail-closed; ingen tyst fallback.

**Steg**
- **Steg 0 – Prognoslogg.** Generalisera `OmxVolForecast` (append-only, utfall beräknas vid läsning) till en tabell `forecast_log(model, ticker, made_on, horizon, quantile, value)`. Kostar lite och gör varje senare modell jämförbar.
- **Steg 1 – Volatilitet.** HAR + GJR-GARCH + EWMA för alla aktiva `.ST`-papper (range-baserad vol som input). Mät mot realiserad vol. Först därefter: vol-targeting av positionsstorlek och ATR-stopp i skuggläge, sedan i SLMS vol-tak.
- **Steg 2 – Grundmodell som utmanare.** En ny tjänst `frosk-forecast-service` (FastAPI) med Chronos-2 (28M/120M) och ev. TimesFM 2.5. Kvantilprognos 1–10 dagar för aktier + ^OMX + VIX-familjen. Jämför mot steg 1 i loggen. Finjustera bara om zero-shot visar signal.
- **Steg 3 – HedgeIndex-prognos.** Kovariatprognos med Chronos-2; utvärdera om tidig varning förbättrar tier-sizing jämfört med nuvarande dagspoäng.
- **Steg 4 – Meta-labeling för equity-strategier** efter VWAP-modellen (gradient boosting före djupinlärning).
- **Avveckla/omvärdera:** LSTM-tjänsten tills den klarat promotion gate; Prophet-PnL om den inte visar värde mot bootstrap.

## 7. Risker och fällor

- Överanpassning på svensk small-cap-data med litet antal oberoende händelser; SQN ≥ 1,0-urvalet i portföljen är redan urvalsbiaserat.
- Prognoskollaps (alla prognoser ≈ 0) — logga prognosernas spridning, larma på konstant utdata (VWAP-planen har redan mönstret).
- Lookahead: justerad stängning och fundamenta måste vara punkt-i-tid.
- Beroenden: ännu en Python-tjänst att hålla uppe (kraschar tyst → använd fail-closed).
- Licenser: kontrollera varje modells licens före användning; Chronos-2 och TimesFM 2.5 anges som Apache 2.0 i källorna nedan, övriga ej kontrollerade.

## 8. Källor

- Noguer i Alonso & Franklin, Pretrained Time-Series Foundation Models for Financial Return Forecasting (arXiv 2606.27100)
- Do Time-Series Foundation Models Forecast Index-Futures Returns? (arXiv 2611.12141)
- Rahimikia & Ni, Re(Visiting) Time Series Foundation Models in Finance (arXiv 2511.18578)
- Time-Series Foundation AI Model for Value-at-Risk Forecasting (arXiv 2410.11773)
- Foundation Time-Series AI Model for Realized Volatility Forecasting (arXiv 2505.11163)
- Curran & Zalla, Can Volatility Solve the Naive Portfolio Puzzle? (arXiv 2005.03204)
- Chronos-2: From Univariate to Universal Forecasting (arXiv 2510.15821)
- DGX Spark-benchmark Chronos-2 vs TimesFM 2.5 (dev.classmethod.jp)
- ONNX-exporter: huggingface.co/OpenSTEF/chronos-2-onnx, sktime/chronos2-onnx
