package nu.itark.frosk.omx;

import jakarta.persistence.*;
import java.time.LocalDate;

/** Append-only log of OMXS30 volatility forecasts; outcomes are computed when read. Rows are written through {@link OmxStore}; the entity defines the table. */
@Entity
@Table(name = "omx_vol_forecast")
public class OmxVolForecast {

    @Id
    @Column(name = "made_on")
    private LocalDate madeOn;

    @Column(name = "har_vol")
    private Double harVol;

    @Column(name = "ewma_vol")
    private Double ewmaVol;

}
