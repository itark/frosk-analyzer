package nu.itark.frosk.omx;

import jakarta.persistence.*;
import java.io.Serializable;
import java.time.LocalDate;
import java.util.Objects;

/** A saved monthly ranking; never overwritten. Rows are written through {@link OmxStore}; the entity defines the table. */
@Entity
@Table(name = "omx_ranking")
@IdClass(OmxRanking.Key.class)
public class OmxRanking {

    @Id
    @Column(name = "rank_date")
    private LocalDate rankDate;

    @Id
    @Column(name = "symbol")
    private String symbol;

    @Column(name = "rank_position")
    private Integer rankPosition;

    @Column(name = "score")
    private Double score;

    @Column(name = "earnings_yield")
    private Double earningsYield;

    @Column(name = "roe")
    private Double roe;

    @Column(name = "debt_to_equity")
    private Double debtToEquity;

    @Column(name = "momentum")
    private Double momentum;

    @Column(name = "weights", length = 60)
    private String weights;

    public static class Key implements Serializable {
        private LocalDate rankDate;
        private String symbol;

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Key k)) return false;
            return Objects.equals(rankDate, k.rankDate) && Objects.equals(symbol, k.symbol);
        }

        @Override
        public int hashCode() {
            return Objects.hash(rankDate, symbol);
        }
    }
}
