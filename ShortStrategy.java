package strategies;

import config.StrategyConfig;
import core.HybridTradingSystem;

public class ShortStrategy {
    private final StrategyConfig config;
    private final HybridTradingSystem system;

    public ShortStrategy(StrategyConfig config, HybridTradingSystem system) {
        this.config = config;
        this.system = system;
    }

    public void process(HybridTradingSystem.Bar bar) {
        double yesterdayRange = system.getYesterdayRange();
        double yesterdayClose = system.getYesterdayClose();

        if (yesterdayRange / Math.max(1.0, yesterdayClose) < config.minRange ||
                yesterdayRange / Math.max(1.0, yesterdayClose) > config.maxRange)
            return;

        if (bar.getClose() > yesterdayClose &&
                bar.getClose() < yesterdayClose + config.k * yesterdayRange &&
                !system.isShortPositionOpen() && !system.isLongPositionOpen()) {
            double stopLoss = yesterdayClose + config.stopK * yesterdayRange;
            int qty = system.getFinancialManager().calculatePositionSize(
                    bar.getClose(), stopLoss,
                    core.FinancialManager.PositionSizingMethod.FIXED_FRACTIONAL
            );
            system.enterShortPosition(bar, qty);
        }
    }
}
