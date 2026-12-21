package nu.itark.frosk.analysis;

import lombok.extern.slf4j.Slf4j;
import nu.itark.frosk.model.Security;
import nu.itark.frosk.model.StrategyIndicatorValue;
import nu.itark.frosk.repo.SecurityRepository;
import nu.itark.frosk.service.BarSeriesService;
import nu.itark.frosk.service.IntradayDataService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.AutowiredAnnotationBeanPostProcessor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.context.annotation.ContextAnnotationAutowireCandidateResolver;
import org.springframework.stereotype.Service;
import org.springframework.util.ClassUtils;
import org.ta4j.core.BarSeries;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Computes a strategy's indicator values for one security when its chart is opened,
 * instead of reading them from {@code strat_indicator_value}.
 *
 * <p>Storing them for every active strategy does not scale: the equity strategies alone
 * would add millions of rows, and the crypto strategies would rewrite theirs every 15
 * minutes. One chart needs one strategy on one security, which is cheap to rebuild.
 *
 * <p>Strategy beans are singletons that keep the last built series and its indicators in
 * fields, and the schedulers use them to place trades. Building one of them from a web
 * request could therefore corrupt a running evaluation. This service never touches them:
 * it builds on fresh instances from {@link #strategyFactory}.
 */
@Service
@Slf4j
public class ChartIndicatorService {

    private static final String STRATEGY_PACKAGE = "nu.itark.frosk.strategies";

    private final ConfigurableListableBeanFactory applicationBeans;
    private final BarSeriesService barSeriesService;
    private final SecurityRepository securityRepository;
    private final ObjectProvider<IntradayDataService> intradayDataService;
    private final int retentionDays;

    private volatile DefaultListableBeanFactory strategyFactory;

    public ChartIndicatorService(ConfigurableListableBeanFactory applicationBeans,
                                 BarSeriesService barSeriesService,
                                 SecurityRepository securityRepository,
                                 ObjectProvider<IntradayDataService> intradayDataService,
                                 @Value("${frosk.strategy.persist.indicator.values.retention.days:730}") int retentionDays) {
        this.applicationBeans = applicationBeans;
        this.barSeriesService = barSeriesService;
        this.securityRepository = securityRepository;
        this.intradayDataService = intradayDataService;
        this.retentionDays = retentionDays;
    }

    /**
     * @return values in date order, at most one per indicator and bar; empty when they cannot be
     * computed, so a chart still shows its prices and trades
     */
    public List<StrategyIndicatorValue> compute(String strategy, String securityName) {
        try {
            BarSeries series = loadSeries(strategy, securityName);
            if (series == null || series.isEmpty()) {
                return List.of();
            }
            StrategiesMap strategies = strategyFactory().getBean(StrategiesMap.class);
            strategies.getStrategyToRun(strategy, series);

            Date cutoff = Date.from(Instant.now().minus(Duration.ofDays(retentionDays)));
            Map<String, StrategyIndicatorValue> unique = new LinkedHashMap<>();
            strategies.getIndicatorValues(strategy, series).stream()
                    .filter(iv -> !iv.getDate().before(cutoff))
                    .forEach(iv -> unique.put(iv.getIndicator() + "|" + iv.getDate().getTime(), iv));
            return unique.values().stream()
                    .sorted(Comparator.comparing(StrategyIndicatorValue::getDate))
                    .toList();
        } catch (RuntimeException e) {
            log.warn("Could not compute chart indicators for strategy={}, security={}", strategy, securityName, e);
            return List.of();
        }
    }

    /** The same series the strategy runs on: 15m bars for intraday strategies, daily bars for the rest. */
    private BarSeries loadSeries(String strategy, String securityName) {
        if (!strategy.toLowerCase().contains("intraday")) {
            Security security = securityRepository.findByName(securityName);
            return security == null ? null : barSeriesService.getDataSet(security.getId());
        }
        IntradayDataService intraday = intradayDataService.getIfAvailable();
        if (intraday == null) {
            return null;
        }
        return intraday.buildAllSeriesFromDb().entrySet().stream()
                .filter(e -> securityName.equals(e.getKey().getName()))
                .map(Map.Entry::getValue)
                .findFirst().orElse(null);
    }

    /**
     * Child bean factory where every strategy, and {@link StrategiesMap}, is a prototype: one
     * {@code getBean} gives a complete set of new strategies, including those nested in other
     * strategies. Services and repositories come from the application as usual. A plain bean
     * factory and not a child ApplicationContext, because the latter's events reach the
     * application's listeners, and a second "refreshed" event is a startup to them.
     */
    private DefaultListableBeanFactory strategyFactory() {
        if (strategyFactory == null) {
            synchronized (this) {
                if (strategyFactory == null) {
                    strategyFactory = createStrategyFactory();
                }
            }
        }
        return strategyFactory;
    }

    private DefaultListableBeanFactory createStrategyFactory() {
        DefaultListableBeanFactory factory = new DefaultListableBeanFactory(applicationBeans);
        factory.setAutowireCandidateResolver(new ContextAnnotationAutowireCandidateResolver());
        factory.addEmbeddedValueResolver(applicationBeans::resolveEmbeddedValue);
        factory.setConversionService(applicationBeans.getConversionService());

        for (String name : applicationBeans.getBeanDefinitionNames()) {
            Class<?> type = applicationBeans.getType(name);
            if (type == null) {
                continue;
            }
            Class<?> strategyClass = ClassUtils.getUserClass(type);
            if (strategyClass == StrategiesMap.class || strategyClass.getName().startsWith(STRATEGY_PACKAGE + ".")) {
                RootBeanDefinition definition = new RootBeanDefinition(strategyClass);
                definition.setScope(BeanDefinition.SCOPE_PROTOTYPE);
                factory.registerBeanDefinition(name, definition);
            }
        }

        AutowiredAnnotationBeanPostProcessor autowiring = new AutowiredAnnotationBeanPostProcessor();
        autowiring.setBeanFactory(factory);
        factory.addBeanPostProcessor(autowiring);
        return factory;
    }
}
