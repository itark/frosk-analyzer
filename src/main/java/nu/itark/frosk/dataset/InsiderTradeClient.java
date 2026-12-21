package nu.itark.frosk.dataset;

import lombok.extern.slf4j.Slf4j;
import nu.itark.frosk.model.InsiderTrade;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Fetches Finansinspektionen's public insider (PDMR) register as CSV and parses it into
 * {@link InsiderTrade} rows — S12 in {@code docs/research/omx-equity-strategies-research.md}.
 *
 * <p><b>NOTE:</b> FI's export endpoint and column layout are not verified against the live
 * service here — the URL and header names are configurable, and the parser maps by (Swedish)
 * header name and tolerates missing columns. Any failure yields an empty list — insider data
 * is a slow, supplementary signal and must never break a sync.
 */
@Component
@Slf4j
public class InsiderTradeClient {

    @Value("${frosk.insider.fi.export.url:https://marknadssok.fi.se/publiceringsklient/sv-SE/Search/Search?SearchFunctionType=Insyn&button=export&Page=1}")
    private String exportUrl;

    @Value("${frosk.insider.fi.timeout.seconds:180}")
    private int timeoutSeconds;

    @Value("${frosk.insider.fi.csv.delimiter:;}")
    private String delimiter;

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .build();

    private static final DateTimeFormatter ISO = DateTimeFormatter.ISO_LOCAL_DATE;

    /** Fetch and parse the register (FI default window). Returns an empty list on any error. */
    public List<InsiderTrade> fetchRecent() {
        // The unfiltered export is the whole register and times out; ask for the last two weeks.
        LocalDate today = LocalDate.now();
        return fetchPublished(today.minusDays(14), today);
    }

    /**
     * Fetch rows published in [from, to] (inclusive). Keep the span short (about a month) —
     * the export's row cap is not verified. Returns an empty list on any error.
     */
    public List<InsiderTrade> fetchPublished(LocalDate from, LocalDate to) {
        String sep = exportUrl.contains("?") ? "&" : "?";
        return fetch(exportUrl + sep + "Publiceringsdatum.From=" + ISO.format(from)
                + "&Publiceringsdatum.To=" + ISO.format(to));
    }

    /** Thrown when FI could not be reached after all retries, so a backfill can tell "no rows" from "failed". */
    public static class FetchFailedException extends RuntimeException {
        public FetchFailedException(String msg) {
            super(msg);
        }
    }

    private List<InsiderTrade> fetch(String url) {
        try {
            return fetchOrThrow(url);
        } catch (FetchFailedException e) {
            return List.of();
        }
    }

    /**
     * GET with retries. FI drops connections when called repeatedly ("header parser received no bytes"),
     * so wait and retry with back-off; throw {@link FetchFailedException} if every attempt fails.
     */
    public List<InsiderTrade> fetchPublishedOrThrow(LocalDate from, LocalDate to) {
        String sep = exportUrl.contains("?") ? "&" : "?";
        return fetchOrThrow(exportUrl + sep + "Publiceringsdatum.From=" + ISO.format(from)
                + "&Publiceringsdatum.To=" + ISO.format(to));
    }

    private List<InsiderTrade> fetchOrThrow(String url) {
        long[] waitsMs = {0, 5_000, 20_000, 60_000};
        String last = "";
        for (int attempt = 0; attempt < waitsMs.length; attempt++) {
            try {
                if (waitsMs[attempt] > 0) {
                    Thread.sleep(waitsMs[attempt]);
                }
                log.info("InsiderTradeClient: GET {}{}", url, attempt > 0 ? " (retry " + attempt + ")" : "");
                HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                        .timeout(Duration.ofSeconds(timeoutSeconds))
                        .header("User-Agent", "Mozilla/5.0 (frosk-analyzer)")
                        .header("Accept", "text/csv,text/plain,*/*")
                        .GET()
                        .build();
                HttpResponse<byte[]> resp = http.send(req, HttpResponse.BodyHandlers.ofByteArray());
                if (resp.statusCode() == 200 && resp.body() != null && resp.body().length > 0) {
                    return parseCsv(decode(resp.body()));
                }
                last = "status=" + resp.statusCode();
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                throw new FetchFailedException("interrupted");
            } catch (Exception e) {
                last = e.toString();
            }
            log.warn("InsiderTradeClient: FI export attempt {} failed: {}", attempt + 1, last);
        }
        throw new FetchFailedException(last);
    }

    /** FI serves the CSV as windows-1252 (not UTF-8): try strict UTF-8, fall back to windows-1252. */
    static String decode(byte[] body) {
        // FI's export is UTF-16LE (BOM FF FE); handle BOMs and BOM-less UTF-16 (many zero bytes) first.
        if (body.length >= 2 && (body[0] & 0xFF) == 0xFF && (body[1] & 0xFF) == 0xFE) {
            return new String(body, 2, body.length - 2, java.nio.charset.StandardCharsets.UTF_16LE);
        }
        if (body.length >= 2 && (body[0] & 0xFF) == 0xFE && (body[1] & 0xFF) == 0xFF) {
            return new String(body, 2, body.length - 2, java.nio.charset.StandardCharsets.UTF_16BE);
        }
        int zeroOdd = 0, zeroEven = 0, n = Math.min(body.length, 2000);
        for (int i = 0; i < n; i++) {
            if (body[i] == 0) {
                if (i % 2 == 1) zeroOdd++; else zeroEven++;
            }
        }
        if (zeroOdd > n / 4) return new String(body, java.nio.charset.StandardCharsets.UTF_16LE);
        if (zeroEven > n / 4) return new String(body, java.nio.charset.StandardCharsets.UTF_16BE);
        try {
            return java.nio.charset.StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(body)).toString();
        } catch (java.nio.charset.CharacterCodingException e) {
            return new String(body, java.nio.charset.Charset.forName("windows-1252"));
        }
    }

    /** Header/column key: lower-case letters and digits only, so stray or garbled characters cannot break matching. */
    static String key(String s) {
        return s == null ? "" : s.toLowerCase().replaceAll("[^a-z0-9]", "");
    }

    /** Package-visible for testing: parse FI's semicolon-delimited CSV (header-mapped). */
    List<InsiderTrade> parseCsv(String csv) {
        List<InsiderTrade> out = new ArrayList<>();
        if (csv.startsWith("\uFEFF")) {
            csv = csv.substring(1);
        }
        String[] lines = csv.replace("\r", "").split("\n");
        if (lines.length < 2) {
            return out;
        }
        String[] headers = lines[0].split(delimiter, -1);
        Map<String, Integer> col = new HashMap<>();
        for (int i = 0; i < headers.length; i++) {
            col.putIfAbsent(key(headers[i]), i);
        }
        log.info("InsiderTradeClient: csv lines={}, header={}", lines.length, String.join(" | ", headers));
        int rejected = 0;
        for (int r = 1; r < lines.length; r++) {
            String line = lines[r];
            if (line.isBlank()) {
                continue;
            }
            String[] f = splitLine(line);
            InsiderTrade t = new InsiderTrade();
            String issuer = get(f, col, "emittent");
            t.setIssuer(issuer != null ? issuer : get(f, col, "utgivare"));
            t.setPdmrName(get(f, col, "personiledandestllning"));
            t.setInstrumentName(get(f, col, "instrumentnamn"));
            String karaktar = get(f, col, "karaktr");
            // Only an open-market acquisition is a BUY; "Teckning", "Tilldelning" etc. are not signals.
            String k = key(karaktar);
            t.setTransactionType(k.startsWith("frvrv") ? "BUY" : k.startsWith("avyttring") ? "SELL" : "OTHER");
            t.setIsin(get(f, col, "isin"));
            t.setPositionTitle(get(f, col, "befattning"));
            String rel = get(f, col, "nrstende");
            t.setCloselyAssociated(rel != null && rel.equalsIgnoreCase("ja")); // blank = not a closely associated person
            t.setTransactionDate(parseDate(get(f, col, "transaktionsdatum")));
            t.setPublicationDate(parseDate(get(f, col, "publiceringsdatum")));
            t.setVolume(parseNum(get(f, col, "volym")));
            t.setPrice(parseNum(get(f, col, "pris")));
            t.setCurrency(get(f, col, "valuta"));
            // Columns are VARCHAR(255); FI free-text fields (e.g. instrument name) can be longer.
            t.setIssuer(cut(t.getIssuer()));
            t.setPdmrName(cut(t.getPdmrName()));
            t.setInstrumentName(cut(t.getInstrumentName()));
            t.setPositionTitle(cut(t.getPositionTitle()));
            t.setCurrency(cut(t.getCurrency()));
            t.setIsin(cut(t.getIsin()));
            t.setExternalId(externalId(t));
            if (t.getIssuer() != null && !t.getIssuer().isBlank() && t.getTransactionDate() != null) {
                out.add(t);
            } else if (rejected++ < 3) {
                String raw = get(f, col, "transaktionsdatum");
                log.warn("InsiderTradeClient: row {} rejected: issuer={}, txDate={}, rawTxDate codepoints={}", r, t.getIssuer(),
                        t.getTransactionDate(), raw == null ? "null" : raw.chars().limit(24).boxed().collect(java.util.stream.Collectors.toList()));
            }
        }
        if (out.isEmpty()) {
            String[] f0 = lines.length > 1 ? splitLine(lines[1]) : new String[0];
            log.warn("InsiderTradeClient: 0 rows parsed from {} lines; keys={}; first line has {} fields, emittent={}, transaktionsdatum={}",
                    lines.length - 1, col.keySet(), f0.length, get(f0, col, "emittent"), get(f0, col, "transaktionsdatum"));
        }
        return out;
    }

    /** Quote-aware split on the configured delimiter (FI quotes fields containing it). */
    private String[] splitLine(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean quoted = false;
        char d = delimiter.charAt(0);
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                if (quoted && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    cur.append('"');
                    i++;
                } else {
                    quoted = !quoted;
                }
            } else if (c == d && !quoted) {
                out.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        out.add(cur.toString());
        return out.toArray(new String[0]);
    }

    private static String get(String[] f, Map<String, Integer> col, String name) {
        Integer i = col.get(name);
        if (i == null || i >= f.length) {
            return null;
        }
        String v = f[i].trim();
        return v.isEmpty() ? null : v;
    }

    private static final java.util.regex.Pattern DATE = java.util.regex.Pattern.compile("(\\d{4})-(\\d{2})-(\\d{2})");

    private static Date parseDate(String s) {
        if (s == null) return null;
        try {
            // FI dates can carry a time suffix (and, it seems, stray characters): find the yyyy-MM-dd part anywhere.
            java.util.regex.Matcher m = DATE.matcher(s);
            if (!m.find()) return null;
            LocalDate d = LocalDate.parse(m.group(0), ISO);
            return Date.from(d.atStartOfDay(ZoneId.systemDefault()).toInstant());
        } catch (Exception e) {
            return null;
        }
    }

    private static Double parseNum(String s) {
        if (s == null) return null;
        try {
            return Double.parseDouble(s.replace(" ", "").replace("\u00a0", "").replace(",", "."));
        } catch (Exception e) {
            return null;
        }
    }

    private static String externalId(InsiderTrade t) {
        String raw = String.join("|",
                nz(t.getIssuer()), nz(t.getPdmrName()), nz(t.getInstrumentName()),
                nz(t.getTransactionType()), nz(t.getIsin()), String.valueOf(t.getTransactionDate()),
                String.valueOf(t.getVolume()), String.valueOf(t.getPrice()));
        return Integer.toHexString(raw.hashCode());
    }

    private static String cut(String s) {
        return s == null || s.length() <= 255 ? s : s.substring(0, 255);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
