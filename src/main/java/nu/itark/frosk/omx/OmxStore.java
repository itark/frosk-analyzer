package nu.itark.frosk.omx;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.time.LocalDate;
import java.util.*;

/** All SQL for the OMX pages. Every value from outside goes in as a bind parameter. */
@Repository
public class OmxStore {

    @Autowired
    private JdbcTemplate jdbc;

    // ── Daily bars ──────────────────────────────────────────────────────

    /** Replaces a symbol's whole history: the adjusted close is rescaled at every dividend. */
    @Transactional
    public void replaceBars(String symbol, List<OmxMath.Bar> bars) {
        jdbc.update("DELETE FROM omx_daily_bar WHERE symbol = ?", symbol);
        mergeBars(symbol, bars);
    }

    @Transactional
    public void mergeBars(String symbol, List<OmxMath.Bar> bars) {
        jdbc.batchUpdate("MERGE INTO omx_daily_bar (symbol, bar_date, open_price, high_price, low_price, "
                        + "close_price, adj_close, volume) KEY (symbol, bar_date) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                bars, 500, (ps, b) -> {
                    ps.setString(1, symbol);
                    ps.setDate(2, Date.valueOf(b.date()));
                    ps.setDouble(3, b.open());
                    ps.setDouble(4, b.high());
                    ps.setDouble(5, b.low());
                    ps.setDouble(6, b.close());
                    ps.setDouble(7, b.adjClose());
                    ps.setLong(8, b.volume());
                });
    }

    public List<OmxMath.Bar> bars(String symbol) {
        return jdbc.query("SELECT bar_date, open_price, high_price, low_price, close_price, adj_close, volume "
                        + "FROM omx_daily_bar WHERE symbol = ? ORDER BY bar_date",
                (rs, i) -> new OmxMath.Bar(rs.getDate(1).toLocalDate(), rs.getDouble(2), rs.getDouble(3),
                        rs.getDouble(4), rs.getDouble(5), rs.getDouble(6), rs.getLong(7)),
                symbol);
    }

    public NavigableMap<LocalDate, Double> adjustedCloses(String symbol) {
        NavigableMap<LocalDate, Double> out = new TreeMap<>();
        jdbc.query("SELECT bar_date, adj_close FROM omx_daily_bar WHERE symbol = ?",
                rs -> {
                    out.put(rs.getDate(1).toLocalDate(), rs.getDouble(2));
                }, symbol);
        return out;
    }

    public List<String> barSymbols() {
        return jdbc.queryForList("SELECT DISTINCT symbol FROM omx_daily_bar ORDER BY symbol", String.class);
    }

    // ── Universe and portfolio snapshots ────────────────────────────────

    public List<String> universe() {
        return jdbc.queryForList("SELECT name FROM security WHERE database = 'YAHOO' AND active = TRUE "
                + "AND name LIKE '%.ST' ORDER BY name", String.class);
    }

    /** Every Swedish symbol the daily portfolio has held, active or not. */
    public List<String> heldSymbols() {
        return jdbc.queryForList("SELECT DISTINCT pp.security_name FROM portfolio_position pp "
                + "JOIN portfolio p ON p.id = pp.portfolio_id WHERE p.portfolio_type = 'DAILY' "
                + "AND pp.open = TRUE AND pp.security_name LIKE '%.ST'", String.class);
    }

    public record Holding(long snapshotId, LocalDate date, String symbol, String strategy) {
    }

    /** Open positions of every daily portfolio snapshot; an empty snapshot gives one row with a null symbol. */
    public List<Holding> holdings() {
        return jdbc.query("SELECT p.snapshot_date, pp.security_name, pp.strategy_name, p.id FROM portfolio p "
                        + "LEFT JOIN portfolio_position pp ON pp.portfolio_id = p.id AND pp.open = TRUE "
                        + "WHERE p.portfolio_type = 'DAILY' ORDER BY p.snapshot_date, p.id",
                (rs, i) -> new Holding(rs.getLong(4), rs.getTimestamp(1).toLocalDateTime().toLocalDate(),
                        rs.getString(2), rs.getString(3)));
    }

    // ── Fundamentals ────────────────────────────────────────────────────

    public record Snapshot(String symbol, LocalDate capturedOn, Double price, Double trailingPe,
                           Double trailingEps, Double priceToBook, Double netIncomeTtm, Double equity,
                           Double totalDebt, LocalDate periodEnd, Integer recStrongBuy, Integer recBuy,
                           Integer recHold, Integer recSell, Integer recStrongSell) {
    }

    public void saveSnapshot(Snapshot s) {
        jdbc.update("MERGE INTO omx_fundamental_snapshot (symbol, captured_on, price, trailing_pe, trailing_eps, "
                        + "price_to_book, net_income_ttm, equity, total_debt, period_end, rec_strong_buy, rec_buy, "
                        + "rec_hold, rec_sell, rec_strong_sell) KEY (symbol, captured_on) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                s.symbol(), Date.valueOf(s.capturedOn()), s.price(), s.trailingPe(), s.trailingEps(),
                s.priceToBook(), s.netIncomeTtm(), s.equity(), s.totalDebt(),
                s.periodEnd() == null ? null : Date.valueOf(s.periodEnd()),
                s.recStrongBuy(), s.recBuy(), s.recHold(), s.recSell(), s.recStrongSell());
    }

    /** Newest snapshot per symbol, not older than the given date. */
    public List<Snapshot> latestSnapshots(LocalDate notBefore) {
        return jdbc.query("SELECT s.symbol, s.captured_on, s.price, s.trailing_pe, s.trailing_eps, "
                        + "s.price_to_book, s.net_income_ttm, s.equity, s.total_debt, s.period_end "
                        + "FROM omx_fundamental_snapshot s WHERE s.captured_on >= ? AND s.captured_on = "
                        + "(SELECT MAX(x.captured_on) FROM omx_fundamental_snapshot x WHERE x.symbol = s.symbol)",
                (rs, i) -> new Snapshot(rs.getString(1), rs.getDate(2).toLocalDate(),
                        (Double) rs.getObject(3), (Double) rs.getObject(4), (Double) rs.getObject(5),
                        (Double) rs.getObject(6), (Double) rs.getObject(7), (Double) rs.getObject(8),
                        (Double) rs.getObject(9),
                        rs.getDate(10) == null ? null : rs.getDate(10).toLocalDate(),
                        null, null, null, null, null),
                Date.valueOf(notBefore));
    }

    // ── Forecast log ────────────────────────────────────────────────────

    public record Forecast(LocalDate madeOn, Double harVol, Double ewmaVol) {
    }

    /** Insert only: an existing forecast is never changed. */
    public boolean logForecast(Forecast f) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM omx_vol_forecast WHERE made_on = ?",
                Integer.class, Date.valueOf(f.madeOn()));
        if (n != null && n > 0) return false;
        jdbc.update("INSERT INTO omx_vol_forecast (made_on, har_vol, ewma_vol) VALUES (?, ?, ?)",
                Date.valueOf(f.madeOn()), f.harVol(), f.ewmaVol());
        return true;
    }

    public List<Forecast> forecasts() {
        return jdbc.query("SELECT made_on, har_vol, ewma_vol FROM omx_vol_forecast ORDER BY made_on",
                (rs, i) -> new Forecast(rs.getDate(1).toLocalDate(), (Double) rs.getObject(2),
                        (Double) rs.getObject(3)));
    }

    // ── Rankings ────────────────────────────────────────────────────────

    public List<LocalDate> rankDates() {
        return jdbc.query("SELECT DISTINCT rank_date FROM omx_ranking ORDER BY rank_date",
                (rs, i) -> rs.getDate(1).toLocalDate());
    }

    @Transactional
    public void saveRanking(LocalDate date, List<OmxMath.Ranked> rows, String weights) {
        jdbc.batchUpdate("INSERT INTO omx_ranking (rank_date, symbol, rank_position, score, earnings_yield, roe, "
                        + "debt_to_equity, momentum, weights) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                rows, 500, (ps, r) -> {
                    ps.setDate(1, Date.valueOf(date));
                    ps.setString(2, r.symbol());
                    ps.setInt(3, r.position());
                    ps.setDouble(4, r.score());
                    ps.setObject(5, r.earningsYield());
                    ps.setObject(6, r.roe());
                    ps.setObject(7, r.debtToEquity());
                    ps.setObject(8, r.momentum());
                    ps.setString(9, weights);
                });
    }

    public List<OmxMath.Ranked> ranking(LocalDate date) {
        return jdbc.query("SELECT rank_position, symbol, score, earnings_yield, roe, debt_to_equity, momentum "
                        + "FROM omx_ranking WHERE rank_date = ? ORDER BY rank_position",
                (rs, i) -> new OmxMath.Ranked(rs.getInt(1), rs.getString(2), rs.getDouble(3),
                        (Double) rs.getObject(4), (Double) rs.getObject(5), (Double) rs.getObject(6),
                        (Double) rs.getObject(7)),
                Date.valueOf(date));
    }

    // ── Coverage and backup ─────────────────────────────────────────────

    /** A failing query reports its error in place instead of failing the whole report. */
    public Object one(String sql) {
        try {
            // H2 reports unquoted aliases in upper case.
            Map<String, Object> row = new LinkedHashMap<>();
            jdbc.queryForMap(sql).forEach((k, v) -> row.put(k.toLowerCase(Locale.ROOT), v));
            return row;
        } catch (Exception e) {
            return "ERROR: " + e.getClass().getSimpleName();
        }
    }

    public void backupTo(String path) {
        jdbc.execute("BACKUP TO '" + path.replace("'", "''") + "'");
    }
}
