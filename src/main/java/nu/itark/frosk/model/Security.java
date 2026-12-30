package nu.itark.frosk.model;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.*;

import lombok.Builder;
import lombok.Data;
import lombok.Getter;
import lombok.Setter;
import org.springframework.beans.factory.annotation.Value;

@Data
@Entity
@Table(name = "security")
public class Security {

	@Id
	@GeneratedValue(strategy = GenerationType.AUTO)
	private long id;

	@Column(name = "name", unique=true)
	private String name;

	@Column(name = "description")
	private String description;

	@Column(name = "database")
	private String database;

	@Column(name = "quote_currency")
	private String quoteCurrency;

	@Column(name = "yoy_growth")
	private Double yoyGrowth;

	@Column(name = "peg_ratio")
	private Double pegRatio;

	@Column(name = "beta")
	private Double beta;

	@Column(name = "trailing_eps")
	private Double trailingEps;

	@Column(name = "forward_eps")
	private Double forwardEps;

	@Column(name = "trailing_pe")
	private Double trailingPe;

	@Column(name = "forward_pe")
	private Double forwardPe;

	@Column(name = "enterprise_value")
	private Long enterpriseValue;

	@Column(name = "dividend_yield")
	private Double dividendYield;

	// S2 factor inputs (Yahoo defaultKeyStatistics / financialData). Nullable — the
	// multi-factor screen falls back to earnings-yield / low-beta when these are absent.
	@Column(name = "price_to_book")
	private Double priceToBook;

	@Column(name = "debt_to_equity")
	private Double debtToEquity;

	@Column(name = "sector")
	private String sector;

	@Column(name = "active", columnDefinition="BOOLEAN DEFAULT true")
	private boolean active = true;

	/**
	 * Enterprise value gating only applies to equities (YAHOO database).
	 * Crypto venues (COINBASE spot, KRAKEN perpetual futures) have no enterprise
	 * value — every tradeable pair/contract is a valid instrument, so keep the
	 * {@code active} flag as set by the venue initializer.
	 *
	 * <p>A missing or zero enterprise value means "not known" (index, FX, futures, or a failed
	 * fetch) and leaves the flag as it is. Until 2026-12-30 it deactivated the security, which
	 * removed large companies such as INDU-A.ST on a single failed metadata fetch.
	 */
	@PreUpdate
	private void syncActiveWithEnterpriseValue() {
		if (!"COINBASE".equals(this.database) && !"KRAKEN".equals(this.database)) {
			if (hasEnterpriseValue()) {
				this.active = this.enterpriseValue > 500_000_000;
			}
		}
	}

	public boolean hasEnterpriseValue() {
		return this.enterpriseValue != null && this.enterpriseValue != 0;
	}

    @ManyToMany(fetch = FetchType.EAGER, mappedBy = "securities")
	private List<DataSet> datasets = new ArrayList<>();

	protected Security() {
	}

	public Security(String name, String description, String database, String quoteCurrency) {
		this.name = name;
		this.description = description;
		this.database = database;
		this.quoteCurrency = quoteCurrency;
	}

}


