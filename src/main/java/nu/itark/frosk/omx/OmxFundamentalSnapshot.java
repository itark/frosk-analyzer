package nu.itark.frosk.omx;

import jakarta.persistence.*;
import java.io.Serializable;
import java.time.LocalDate;
import java.util.Objects;

/** What Yahoo said on a given day, so later analysis only uses what was known then. Rows are written through {@link OmxStore}; the entity defines the table. */
@Entity
@Table(name = "omx_fundamental_snapshot")
@IdClass(OmxFundamentalSnapshot.Key.class)
public class OmxFundamentalSnapshot {

    @Id
    @Column(name = "symbol")
    private String symbol;

    @Id
    @Column(name = "captured_on")
    private LocalDate capturedOn;

    @Column(name = "price")
    private Double price;

    @Column(name = "trailing_pe")
    private Double trailingPe;

    @Column(name = "trailing_eps")
    private Double trailingEps;

    @Column(name = "price_to_book")
    private Double priceToBook;

    @Column(name = "net_income_ttm")
    private Double netIncomeTtm;

    @Column(name = "equity")
    private Double equity;

    @Column(name = "total_debt")
    private Double totalDebt;

    @Column(name = "period_end")
    private LocalDate periodEnd;

    @Column(name = "rec_strong_buy")
    private Integer recStrongBuy;

    @Column(name = "rec_buy")
    private Integer recBuy;

    @Column(name = "rec_hold")
    private Integer recHold;

    @Column(name = "rec_sell")
    private Integer recSell;

    @Column(name = "rec_strong_sell")
    private Integer recStrongSell;

    public static class Key implements Serializable {
        private String symbol;
        private LocalDate capturedOn;

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Key k)) return false;
            return Objects.equals(symbol, k.symbol) && Objects.equals(capturedOn, k.capturedOn);
        }

        @Override
        public int hashCode() {
            return Objects.hash(symbol, capturedOn);
        }
    }
}
