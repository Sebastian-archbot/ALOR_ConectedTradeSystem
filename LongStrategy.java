package strategies;

import config.StrategyConfig;
import core.HybridTradingSystem;

public class LongStrategy {
    private final StrategyConfig config;
    private final HybridTradingSystem system;

    public LongStrategy(StrategyConfig config, HybridTradingSystem system) {
        this.config = config;
        this.system = system;
    }

    public void tryLongEntry(HybridTradingSystem.Bar bar) {
        double yesterdayRange = system.getYesterdayRange();
        double yesterdayClose = system.getYesterdayClose();

        if (system.isLongLevelSet() && !system.isLongPositionOpen() && !system.isShortPositionOpen()) {
            double longLevel = Math.max(yesterdayClose + config.k * yesterdayRange,
                    system.getFirstHourHigh());
            if (bar.getClose() > longLevel) {
                double stopLoss = yesterdayClose - config.stopK * yesterdayRange;
                int qty = system.getFinancialManager().calculatePositionSize(
                        bar.getClose(), stopLoss,
                        core.FinancialManager.PositionSizingMethod.FIXED_FRACTIONAL
                );
                system.enterLongPosition(bar, qty);
            }
        }
    }
}
