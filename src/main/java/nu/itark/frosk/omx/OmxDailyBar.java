package nu.itark.frosk.omx;

import jakarta.persistence.*;
import java.io.Serializable;
import java.time.LocalDate;
import java.util.Objects;

/** Daily history for research, with the dividend-adjusted close. Kept apart from security_price so strategies are unaffected. Rows are written through {@link OmxStore}; the entity defines the table. */
@Entity
// The composite key is indexed date first, so lookups by symbol need their own index.
@Table(name = "omx_daily_bar",
        indexes = @Index(name = "ix_omx_daily_bar_symbol", columnList = "symbol, bar_date"))
@IdClass(OmxDailyBar.Key.class)
public class OmxDailyBar {

    @Id
    @Column(name = "symbol")
    private String symbol;

    @Id
    @Column(name = "bar_date")
    private LocalDate barDate;

    @Column(name = "open_price")
    private Double openPrice;

    @Column(name = "high_price")
    private Double highPrice;

    @Column(name = "low_price")
    private Double lowPrice;

    @Column(name = "close_price")
    private Double closePrice;

    @Column(name = "adj_close")
    private Double adjClose;

    @Column(name = "volume")
    private Long volume;

    public static class Key implements Serializable {
        private String symbol;
        private LocalDate barDate;

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Key k)) return false;
            return Objects.equals(symbol, k.symbol) && Objects.equals(barDate, k.barDate);
        }

        @Override
        public int hashCode() {
            return Objects.hash(symbol, barDate);
        }
    }
}
