# Plan: öka avkastningen på insatt kapital (2026-12-17)

Underlag: frosks egna pre-registrerade studier (raketer, insynsköp, strategikonfluens, 2026-12), en inventering av
frosk-analyzer, och två forskningssammanställningar (instrument/data/skatt för svenska privatpersoner; evidens för vad
som höjer nettoavkastning). Inte finansiell rådgivning — underlag för egna beslut.

## 0. Utgångsläge (det viktigaste)
- De dagliga aktiestrategierna ligger i snitt **−0,46 pe per affär** under marknaden efter 0,30 pe kostnad. En jämnvikt
  mix av dem har Sharpe 0,17–0,44 brutto; en likaviktad korg av likvida svenska aktier hade **0,60** (2023–2026).
- Raketköp, insynsköp och konfluens mellan strategier gav ingen kant. Strategierna är till stor del samma momentum-
  signal (korrelation ~0,4).
- Forskningen pekar åt samma håll: aktiva privathandlare förlorar främst på kostnader och omsättning; de mest aktiva
  hushållen låg flera procentenheter per år efter marknaden (Barber & Odean — exakta siffror varierar mellan källor).
- **Förbehåll för egna siffror:** universumet är dagens tickers (överlevnadsbias), perioden 2023–2026 är kort och
  mestadels stigande. Korgens Sharpe 0,60 är därför för hög som långsiktig förväntan.
- **Slutsats:** det största och säkraste lyftet är att sluta förlora mot ett billigt index och att ha rätt konto. Frosk
  ska bli en *riskmotor och testbänk för få, långsamma överlägg*, inte en aktieplockare.

## 1. Fas 0 — direkt, utan kod (störst effekt, lägst risk)
0. **Bolag och skatt först (säkrast lyft):** tjänstepension via aktiebolaget (avdragsgill), utdelningsplanering med
   de nya 3:12-reglerna 2026 och placering av överskottslikviditet i bolaget. Ta med revisor. Effekten är säker och
   sannolikt större än något överlägg.
1. **Kärna:** gör en billig, global indexkärna till standard för kapital som inte har ett bevisat överlägg — t.ex.
   Avanza Global (0,10 %) med valfri svensk andel (Avanza Zero 0,00 %). **Det du faktiskt äger är det enda riktmärket**;
   en ren Sverige-kärna är hembias.
2. **Konto:** ISK för privat kapital (skatt 1,065 % 2026, 1,164 % 2027 på kapital över 300 000 kr; ingen skatt per
   affär). I aktiebolaget: en *kapitalförsäkring* ägd av bolaget är ett skatteomslag (schablonskatt, inget fribelopp);
   en vanlig depå i bolaget är det inte (realiserade vinster beskattas med 20,6 %). Krypto på Coinbase ligger utanför
   ISK (30 % på vinst, 70 % avdrag för förlust, K4) — en billig krypto-ETP i ISK kan vara bättre efter skatt.
   Kontrollera vilka derivat som får ligga i respektive konto hos mäklaren. Stäm av med revisor; fribeloppet är
   politiskt omstritt inför 2027.
3. **Kostnad:** välj courtageklass efter typisk affärsstorlek (Mellan 0,069 %, min 69 kr = 0,69 % per affär vid 10 000 kr).
   I småbolag kostar spreaden ofta mer än courtaget — mät faktisk spread i frosk. Färre affärer slår billigare affärer.
4. **Stopp för nya aktieplockande strategier** tills de slår kärnan i en pre-registrerad test.

## 2. Fas 1 — mät rätt (frosk, ca 1 vecka)
- **Kärnjämförelse i dashboarden:** varje strategi och portföljen visas mot kärnan du äger, och för svenska aktier även
  mot ett publicerat index (OMXSGI), efter kostnad. En strategi som inte slår riktmärket över 12 månader pausas
  (skuggläge, inte raderas).
- **Överlevnadsbias:** lägg till avlistade bolag där det går, annars redovisa biasen i varje studie.
- **Lång historik:** de flesta studier hittills har bara 2023–2026 (3,6 år) — för kort. Använd den befintliga
  research-historiken (OMX → "1 · Datakvalitet" → *Hämta full historik*, utdelningsjusterad) och hämta
  terminer/index/FX bakåt till ~2000 för de långsamma överläggen nedan.
- **Gemensam testmall:** pre-reg + walk-forward + kostnad + skatt + Deflated Sharpe, där antalet test räknar in *alla*
  tidigare studier. Data som redan setts (2023–2026, krypto som körts live) är in-sample; enda rena holdout är framåtdata.
- **Köp före bygg:** varje överlägg ska först jämföras med att köpa motsvarande färdig produkt efter avgift
  (trend: t.ex. Lynx eller en managed-futures-UCITS; faktorer: globala faktor-ETF:er). Kod skrivs bara om egen
  variant rimligen slår fonden efter avgift och skatt.
- **Utförande är manuellt** (inget API finns tillgängligt utan Nordnet-API eller IBKR); frosk ger signal, du lägger ordern.

## 3. Fas 2 — kandidat-överlägg (testa i denna ordning; varje kräver egen pre-reg)
| # | Överlägg | Varför | Data i frosk | Komplettera med | Förväntan (forskning) | Huvudrisk |
|---|---|---|---|---|---|---|
| A | **Trendföljning** — först *köpa* (Lynx/managed-futures-UCITS) som riktmärke; egen variant bara på instrument som går att handla i ditt konto (index-ETF:er, Mini OMXS30) | Bäst dokumenterade "kant"; låg korrelation med aktier, tjänar ofta i kriser | 24 index, FX, Coinbase; 33 Yahoo-terminer endast som signal — **Yahoo `=F` är inte rulljusterade** (falska hopp, saknar carry) | Rulljusterade serier eller excess-return-index; AQR/SG Trend-index som riktmärke | Sharpe ~0,4 per marknad brutto; värdet är diversifiering | Långa platta perioder; en Mini OMXS30 (~25–30 tkr exponering) är för grov för volatilitetsmål på litet konto |
| B | **Momentum-kraschspärr / volatilitetsstyrning** av aktieexponeringen (billigast att testa) | Momentum kraschar i "panikläge"; styrning har bäst stöd just för momentum, men de flesta volatilitetsstyrda strategier misslyckas utanför urvalet | HedgeIndex, OMX-volatilitetsprognos (`OmxVolForecast`), GARCH-tjänsten | — | Lägre drawdown, måttligt högre Sharpe; mycket mindre än i-sample | Försämras i realtid (Cederburg); för många byten |
| C | **Faktorexponering** — först globala faktor-ETF:er (≈0,25 %) som alternativ/riktmärke; egen **låg-omsättnings multifaktor Sverige** (12-1 momentum + lönsamhet + värde, kvartalsvis, buffertzon, likvida) | Faktorer med <50 % månadsomsättning överlever kostnader; värde och momentum korrelerar negativt | S1/S2-screeningar finns (read-only), dagliga fundamenta-snapshots sedan nyligen | **Börsdata Pro+ (59 €/mån): 20 år fundamenta med rätt datum**, SHoF:s svenska faktorer sedan 1983, Fama-French Europa | Osäkert netto för Sverige; europeisk lönsamhetspremie ~3,6 %/år lång-kort, långsidan mindre | Uppsatskvalitet på nordisk evidens; överlapp med momentum |
| D | **Kryptotrend, lång eller kassa** (BTC/ETH), max 5–10 % av risken | Stark tidsseriemomentum historiskt | Coinbase-data och konto | — | Sharpe 1,5 2014–2023 enligt en studie, men sannolikt avtagande | Regimbyte; 2021–2026 är redan sedd data — bara framåtdata är ren holdout; skatt utanför ISK |
| E | **Måttlig hävstång på kärnan via terminer** | Livscykel-/riskparitetsargument | — | Mini OMXS30-terminer | Livscykelargument (Ayres & Nalebuff) beror på ålder och framtida inkomst, inte på överläggens Sharpe | Marginalkrav, drawdown, operativa fel; **först när A–B visar stabil riskstyrning** |

## 4. Fas 3 — städa (parallellt)
- Pausa (skuggläge) strategier som inte slår kärnan; behåll intraday/krypto-pappershandel som datainsamling.
- Frosk blir: datainsamling, riskregim (HedgeIndex), testbänk, och utförande av 1–3 långsamma överlägg.

## 5. Parkerat (test sagt nej eller dålig evidens)
Tekniska aktieplockare på dagsdata, raketköp, insynsköp (20 d), konfluens mellan strategier, ML/meta-labeling på få
hundra affärer, Bull/Bear-certifikat (urholkning), krypto-ETP:er (1,49 % avgift) när direkt Coinbase finns, betald
Nordnet-API (stängd för nya), inofficiellt Avanza-API.

## 6. Ordning och milstolpar
| När | Vad | Klart när |
|---|---|---|
| Vecka 1 | Fas 0: bolag/skatt med revisor, kärna, konto | Beslut tagna |
| Vecka 1–2 | Kärnjämförelse i dashboarden | Alla strategier visas mot kärnan efter kostnad |
| Vecka 2–3 | Pre-reg + test B (billigast) | Resultat i pre-regen |
| Vecka 3–5 | Köp-eller-bygg för A; om bygg: rulljusterad historik, pre-reg + test A | Beslut köp/bygg/avstå |
| Månad 2 | Börsdata-beslut; pre-reg + test C | — |
| Månad 2–8 | Godkända överlägg i skuggläge, sedan små riktiga belopp | 6 månaders framåtdata |

## 7. Beslutsregel för allt nytt
Ett överlägg får riktigt kapital först när det:
1. klarat en pre-registrerad test på lång historik efter kostnad och skatt, med Deflated Sharpe som räknar alla test;
2. höjer kärnans Sharpe *som tillägg* med ett förutbestämt minsta belopp (sätts i pre-regen), med konfidensintervall —
   inte bara maxdrawdown, som är en enda brusig observation;
3. slår den färdiga fondprodukten för samma idé efter avgift;
4. körts 6 månader i skuggläge — **som driftkontroll** (data, signaler, ordrar), inte som bevis; 6 månader säger
   statistiskt nästan inget om en strategi med Sharpe ~0,4.
**Avbrottsregler sätts innan start:** maxförlust och maxavvikelse mot kärnan; överskrids de, tillbaka till kärnan.

## 8. Risker utanför marknaden
- **Drift:** datafel, dubbla ordrar, felaktig hävstång. Därför manuellt utförande och små belopp först.
- **Beteende:** "testbänk" kan bli ändlöst pillande. Max ett aktivt test åt gången, med slutdatum.
- **Tid:** vid 1 MSEK är +1 pe per år ca 10 000 kr — några konsulttimmar. Prioritera det som är billigt att göra.

## Källor (urval)
Barber & Odean (https://faculty.haas.berkeley.edu/odean/papers/returns/Returns.html) · Hurst/Ooi/Pedersen
(https://fairmodel.econ.yale.edu/ec439/hurst.pdf) · Moskowitz/Ooi/Pedersen TSMOM
(https://www.aqr.com/library/journal-articles/time-series-momentum) · Daniel & Moskowitz (https://www.nber.org/papers/w20439)
· Barroso & Santa-Clara (https://econpapers.repec.org/RePEc:eee:jfinec:v:116:y:2015:i:1:p:111-120) · Cederburg m.fl.
(https://econpapers.repec.org/RePEc:eee:jfinec:v:138:y:2020:i:1:p:95-117) · Novy-Marx & Velikov
(https://www.nber.org/papers/w20721) · Ayres & Nalebuff (https://papers.ssrn.com/abstract=1149340) · ISK-skatt 2027
(https://placera.se/nyheter/sa-hog-blir-isk-skatten-2027-2026-11-26) · Courtage
(https://isk-guiden.se/guider/courtageklasser/) · Börsdata API (https://github.com/Borsdata-Sweden/API) · Mini OMXS30
(https://www.nasdaq.com/docs/2024/12/02/Mini-OMXS30-Futures-Factsheet) · Derivat på ISK
(https://www.nordnet.se/faq/handel-vardepapper/derivat/kan-jag-handla-med-optioner-och-terminer-pa-ett-isk) · SHoF-faktorer
(https://www.hhs.se/globalassets/swedish-house-of-finance/data-center/fama_french_methodology.pdf)
