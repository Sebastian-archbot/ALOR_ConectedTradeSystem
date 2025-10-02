package core;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import strategies.LongStrategy;
import strategies.ShortStrategy;

import java.time.*;
import java.util.*;
import java.util.stream.Collectors;

public class HybridTradingSystem {
    private static final Logger logger = LoggerFactory.getLogger(HybridTradingSystem.class);

    // DEFAULT параметры стратегии
    private static double K_SHORT = 0.07;
    private static double K2_SHORT = 0.005;
    private static double STOP_K_SHORT = 0.58;
    private static double MIN_RANGE = 0.016;
    private static double MAX_RANGE = 0.045;

    private static double K_LONG = 0.64;
    private static double STOP_K_LONG = 0.18;
    private static double VOLATILITY_FILTER = 3;
    private static double K2_LONG = 0.03;

    // Временные настройки
    private LocalTime longLevelTime = LocalTime.of(11, 0);
    private LocalTime longEntryTime = LocalTime.of(12, 59);
    private LocalTime shortEntryDeadline = LocalTime.of(12, 0);
    private LocalTime shortTimeExit = LocalTime.of(20, 0);
    private LocalTime longTimeExitStart = LocalTime.of(20, 55);
    private LocalTime longTimeExitEnd = LocalTime.of(21, 5);

    // Состояние системы
    private LocalDate prevDate;
    private static double yesterdayClose;
    private static double yesterdayRange;
    private static double dayHigh;
    private static double dayLow;
    private double firstHourHigh;
    private double firstHourLow;
    private double longLevel;
    private static double dayClose = 0.0;
    private static double prePreviousClose;
    private static double prePreviousRange;
    private LocalDate currentDate;
    private LocalDate lastBarDate;
    private LocalTime lastBarTime;
    private LocalTime firstHourUpdateTime;
    private double yesterdayHigh;
    private double yesterdayLow;
    private boolean longLevelSet = false;
    private boolean longLevelEventProcessed = false;
    private boolean longEntryEventProcessed = false;
    private LocalTime lastEventCheckTime = LocalTime.MIN;

    // Позиции
    private static boolean shortPositionOpen = false;
    private static boolean longPositionOpen = false;
    private static double shortEntryPrice;
    private static double longEntryPrice;
    private int shortPositionSize;
    private int longPositionSize;

    // История
    private final List<Trade> tradeHistory = new ArrayList<>();
    private final List<Bar> allBars = new ArrayList<>();
    private final FinancialManager financialManager;

    // Внешние стратегии
    private ShortStrategy shortStrategy = null;
    private LongStrategy longStrategy = null;

    public HybridTradingSystem(double initialCapital) {
        this.financialManager = new FinancialManager(initialCapital, this);
        logger.info("HybridTradingSystem initialized with capital: {}", initialCapital);
    }

    /** Новый метод для подключения реальных свечей */
    public void processNewCandle(LocalDate date, LocalTime time,
                                 double open, double high, double low,
                                 double close, double volume) {
        this.currentDate = date;
        this.dayClose = close;
        evaluateStrategies(date, time, open, high, low, close, volume);
        financialManager.setLastProcessedDate(date);
    }

    /** Обёртка — пересобираем Bar и запускаем основную обработку */
    private void evaluateStrategies(LocalDate date, LocalTime time,
                                    double open, double high, double low,
                                    double close, double volume) {
        Bar bar = new Bar(date, time, open, high, low, close);
        processBar(bar);
    }

    public void setShortStrategy(ShortStrategy s) { this.shortStrategy = s; }
    public void setLongStrategy(LongStrategy l) { this.longStrategy = l; }

    public static class ConfigBundle {
        public Map<String,Object> shortStrategy;
        public Map<String,Object> longStrategy;
        public Map<String,Object> risk;
    }

    public void processBar(Bar bar) {
        allBars.add(bar);
        lastBarDate = bar.getDate();
        lastBarTime = bar.getTime();
        currentDate = bar.getDate();

        if (prevDate == null) {
            prevDate = bar.getDate();
            initNewDay(bar);
            return;
        }

        processScheduledEvents(bar);

        if (isNewDay(bar.getDate())) {
            initNewDay(bar);
        }

        updateDayExtremes(bar);

        if (isTradingAllowed(bar)) {
            if (bar.getTime().isBefore(shortEntryDeadline)) {
                if (shortStrategy != null) {
                    try { shortStrategy.process(bar); }
                    catch (Exception ex) { logger.error("Error in shortStrategy.process: {}", ex.getMessage(), ex); }
                } else {
                    processShortStrategy(bar);
                }
            }
        }

        checkExitConditions(bar);
        lastEventCheckTime = bar.getTime();
        financialManager.setLastProcessedDate(bar.getDate());
    }

    private boolean isNewDay(LocalDate currentDate) { return !currentDate.equals(prevDate); }

    private void initNewDay(Bar bar) {
        if (prevDate != null) financialManager.finalizeDay(prevDate);
        if (shortPositionOpen) exitShortPosition(bar, "END_OF_DAY");
        if (longPositionOpen) exitLongPosition(bar, "END_OF_DAY");

        longLevelEventProcessed = false;
        longEntryEventProcessed = false;
        longLevelSet = false;

        prePreviousClose = yesterdayClose;
        prePreviousRange = yesterdayRange;
        yesterdayClose = dayClose;
        yesterdayHigh = dayHigh;
        yesterdayLow = dayLow;
        yesterdayRange = yesterdayHigh - yesterdayLow;

        currentDate = bar.getDate();
        dayHigh = bar.getHigh();
        dayLow = bar.getLow();
        firstHourHigh = bar.getHigh();
        firstHourLow = bar.getLow();
        dayClose = bar.getClose();

        longPositionOpen = false;
        shortPositionOpen = false;

        prevDate = bar.getDate();
        financialManager.setLastProcessedDate(bar.getDate());
    }

    private void updateDayExtremes(Bar bar) {
        dayHigh = Math.max(dayHigh, bar.getHigh());
        dayLow = Math.min(dayLow, bar.getLow());
        dayClose = bar.getClose();

        if (!bar.getTime().isAfter(LocalTime.of(11, 0))) {
            firstHourHigh = Math.max(firstHourHigh, bar.getHigh());
            firstHourLow = Math.min(firstHourLow, bar.getLow());
            firstHourUpdateTime = bar.getTime();
        }
        if (!longLevelSet && bar.getTime().isAfter(longLevelTime)) {
            longLevel = Math.max(yesterdayClose + K_LONG * yesterdayRange, firstHourHigh);
            longLevelSet = true;
        }
    }

    private void processScheduledEvents(Bar bar) {
        LocalTime[] eventTimes = { longLevelTime, longEntryTime };
        for (LocalTime eventTime : eventTimes) {
            if (shouldProcessEvent(eventTime, lastEventCheckTime, bar.getTime())) {
                handleTimedEvent(eventTime, bar);
            }
        }
    }

    private boolean shouldProcessEvent(LocalTime eventTime, LocalTime lastCheck, LocalTime currentTime) {
        return !eventTime.isBefore(lastCheck) && !eventTime.isAfter(currentTime);
    }

    private void handleTimedEvent(LocalTime eventTime, Bar bar) {
        if (eventTime.equals(longLevelTime) && !longLevelEventProcessed) {
            setLongLevel(bar);
            longLevelEventProcessed = true;
        } else if (eventTime.equals(longEntryTime) && !longEntryEventProcessed) {
            if (longStrategy != null) {
                try { longStrategy.tryLongEntry(bar); }
                catch (Exception ex) { logger.error("Error in longStrategy.tryLongEntry: {}", ex.getMessage(), ex); }
            } else {
                tryLongEntry(bar);
            }
            longEntryEventProcessed = true;
        }
    }

    private void setLongLevel(Bar bar) {
        longLevel = Math.max(yesterdayClose + K_LONG * yesterdayRange, firstHourHigh);
        longLevelSet = true;
        //notifyEvent("✅ LONG Level Set at " + longLevel);
    }

    private void tryLongEntry(Bar bar) {
        if (longLevelSet && !longPositionOpen && !shortPositionOpen) {
            if (bar.getClose() > longLevel) {
                double stopLoss = yesterdayClose - STOP_K_LONG * yesterdayRange;
                int quantity = financialManager.calculatePositionSize(bar.getClose(), stopLoss,
                        FinancialManager.PositionSizingMethod.FIXED_FRACTIONAL);
                enterLongPosition(bar, quantity);
            }
        }
    }

    private boolean isTradingAllowed(Bar bar) {
        if (isSummerPeriod(bar.getDate())) return false;
        if (bar.getDate().getDayOfWeek() == DayOfWeek.FRIDAY) return false;
        if (prePreviousClose > 0) {
            double changePercent = (yesterdayClose - prePreviousClose) / prePreviousClose;
            if (changePercent < -0.025) return false;
        }
        return true;
    }

    private boolean isSummerPeriod(LocalDate date) {
        int year = date.getYear();
        LocalDate start = LocalDate.of(year, 5, 20);
        LocalDate end = LocalDate.of(year, 7, 1);
        return date.isAfter(start) && date.isBefore(end);
    }

    private void processShortStrategy(Bar bar) {
        double relDayRange = yesterdayRange / Math.max(1.0, yesterdayClose);
        boolean trigger1 = relDayRange > MIN_RANGE && relDayRange < MAX_RANGE;
        boolean trigger2 = bar.getClose() > yesterdayClose;
        boolean trigger3 = bar.getClose() < (yesterdayClose + K_SHORT * yesterdayRange);

        if (trigger1 && trigger2 && trigger3 && !shortPositionOpen && !longPositionOpen) {
            double stopLoss = yesterdayClose + STOP_K_SHORT * yesterdayRange;
            int quantity = financialManager.calculatePositionSize(bar.getClose(), stopLoss,
                    FinancialManager.PositionSizingMethod.FIXED_FRACTIONAL);
            enterShortPosition(bar, quantity);
        }
    }

    public void enterShortPosition(Bar bar, int quantity) {
        shortPositionOpen = true;
        shortEntryPrice = bar.getClose();
        shortPositionSize = quantity;
        Trade trade = new Trade(bar.getDate(), bar.getTime(), shortEntryPrice, "SHORT", quantity);
        tradeHistory.add(trade);
        financialManager.processTrade(trade, true);
        notify(String.format("🔻 SHORT ENTRY: %.2f qty=%d", bar.getClose(), quantity));
        logger.info("Short entry at {} qty={} stop={}", bar.getClose(), quantity, yesterdayClose + STOP_K_SHORT * yesterdayRange);

        //notifyEvent("📉 SHORT opened ",bar.getClose(), quantity);
    }

    public void enterLongPosition(Bar bar, int quantity) {
        longPositionOpen = true;
        longEntryPrice = bar.getClose();
        longPositionSize = quantity;
        Trade trade = new Trade(bar.getDate(), bar.getTime(), longEntryPrice, "LONG", quantity);
        tradeHistory.add(trade);
        financialManager.processTrade(trade, true);
        notify(String.format("\uD83D\uDD3A:LONG ENTRY %.2f qty=%d", bar.getClose(), quantity));
        //notifyEvent("🔻 LONG ENTRY " + bar.getClose() + quantity );
    }

    private void checkExitConditions(Bar bar) {
        if (shortPositionOpen) {
            double stopLevel = yesterdayClose + STOP_K_SHORT * yesterdayRange;
            double takeProfitLevel = yesterdayClose - K2_SHORT * yesterdayRange;
            if (bar.getClose() > stopLevel) exitShortPosition(bar, "STOP_LOSS");
            else if (bar.getClose() < takeProfitLevel) exitShortPosition(bar, "TAKE_PROFIT");
            else if (bar.getTime().isAfter(shortTimeExit)) exitShortPosition(bar, "TIME_EXIT");
        }

        if (longPositionOpen) {
            double stopLevel = yesterdayClose - STOP_K_LONG * yesterdayRange;
            if (bar.getClose() < stopLevel) exitLongPosition(bar, "STOP_LOSS");
            else if (bar.getClose() > longEntryPrice + K2_LONG * yesterdayRange) exitLongPosition(bar, "TAKE_PROFIT");
            else if (bar.getTime().isAfter(longTimeExitStart) && bar.getTime().isBefore(longTimeExitEnd))
                exitLongPosition(bar, "END_OF_DAY");
        }
    }

    private void exitShortPosition(Bar bar, String reason) {
        shortPositionOpen = false;
        Trade lastTrade = tradeHistory.get(tradeHistory.size() - 1);
        lastTrade.close(bar.getDate(), bar.getTime(), bar.getClose(), reason);
        financialManager.processTrade(lastTrade, false);
        notify(String.format("✅ SHORT EXIT: %.2f | Reason: %s | PnL=%.2f",
                bar.getClose(), reason, lastTrade.getProfit()));
        //notifyEvent("🔴 Closed SHORT at " +" "+ bar.getClose()+" "+ reason+lastTrade.getProfit());
    }

    private void exitLongPosition(Bar bar, String reason) {
        longPositionOpen = false;
        Trade lastTrade = tradeHistory.get(tradeHistory.size() - 1);
        lastTrade.close(bar.getDate(), bar.getTime(), bar.getClose(), reason);
        financialManager.processTrade(lastTrade, false);
        notify(String.format("✅ LONG EXIT: %.2f | Reason: %s | PnL=%.2f",
                bar.getClose(), reason, lastTrade.getProfit()));
        //notifyEvent("🔴 Closed LONG at " +" "+ bar.getClose()+" "+ reason+lastTrade.getProfit());
    }

    public void finalizeProcessing() {
        if (!allBars.isEmpty()) {
            Bar lastBar = allBars.get(allBars.size() - 1);
            if (shortPositionOpen) exitShortPosition(lastBar, "FORCE_CLOSE");
            if (longPositionOpen) exitLongPosition(lastBar, "FORCE_CLOSE");
        }
        List<LocalDate> allDates = allBars.stream()
                .map(Bar::getDate).distinct().sorted().collect(Collectors.toList());
        financialManager.finalizeProcessing(allDates);
        //notifyEvent("⚠️ finalizeProcessing.");
    }

    public static class Bar {
        private final LocalDate date;
        private final LocalTime time;
        private final double open, high, low, close;
        public Bar(LocalDate date, LocalTime time, double open, double high, double low, double close) {
            this.date = date; this.time = time; this.open = open; this.high = high; this.low = low; this.close = close;
        }
        public LocalDate getDate() { return date; }
        public LocalTime getTime() { return time; }
        public double getOpen() { return open; }
        public double getHigh() { return high; }
        public double getLow() { return low; }
        public double getClose() { return close; }
    }

    public static class Trade {
        private final LocalDate entryDate;
        private final LocalTime entryTime;
        private final double entryPrice;
        private final String type;
        private final int quantity;
        private LocalDate exitDate;
        private LocalTime exitTime;
        private double exitPrice;
        private String exitReason;

        public Trade(LocalDate entryDate, LocalTime entryTime, double entryPrice, String type, int quantity) {
            this.entryDate = entryDate; this.entryTime = entryTime; this.entryPrice = entryPrice;
            this.type = type; this.quantity = quantity;
        }
        public void close(LocalDate exitDate, LocalTime exitTime, double exitPrice, String exitReason) {
            this.exitDate = exitDate; this.exitTime = exitTime; this.exitPrice = exitPrice; this.exitReason = exitReason;
        }
        public double getProfit() {
            if (exitPrice == 0) return 0;
            return "SHORT".equals(type) ? (entryPrice - exitPrice) * quantity : (exitPrice - entryPrice) * quantity;
        }
        public LocalDate getEntryDate() { return entryDate; }
        public LocalTime getEntryTime() { return entryTime; }
        public double getEntryPrice() { return entryPrice; }
        public String getType() { return type; }
        public int getQuantity() { return quantity; }
        public LocalDate getExitDate() { return exitDate; }
        public LocalTime getExitTime() { return exitTime; }
        public double getExitPrice() { return exitPrice; }
        public String getExitReason() { return exitReason; }
    }

    public FinancialManager getFinancialManager() { return financialManager; }
    public List<Bar> getAllBars() { return Collections.unmodifiableList(allBars); }
    public List<Trade> getTradeHistory() { return Collections.unmodifiableList(tradeHistory); }

    public double getKShort() { return K_SHORT; }
    public double getK2Short() { return K2_SHORT; }
    public double getStopKShort() { return STOP_K_SHORT; }
    public double getKLong() { return K_LONG; }
    public double getStopKLong() { return STOP_K_LONG; }
    public double getK2Long() { return K2_LONG; }
    public double getMinRange() { return MIN_RANGE; }
    public double getMaxRange() { return MAX_RANGE; }
    public double getVolatilityFilter() { return VOLATILITY_FILTER; }
    public double getPrePreviousClose() { return prePreviousClose; }
    public double getPrePreviousRange() { return prePreviousRange; }
    public double getYesterdayClose() { return yesterdayClose; }
    public double getYesterdayRange() { return yesterdayRange; }
    public double getDayHigh() { return dayHigh; }
    public double getDayLow() { return dayLow; }
    public double getDayClose() { return dayClose; }
    public boolean isShortPositionOpen() { return shortPositionOpen; }
    public double getShortEntryPrice() { return shortEntryPrice; }
    public boolean isLongPositionOpen() { return longPositionOpen; }
    public double getLongEntryPrice() { return longEntryPrice; }

    public double getFirstHourHigh() { return firstHourHigh; }
    public boolean isLongLevelSet() { return longLevelSet; }

    // Expose setters for time parameters (optional)
    public void setLongLevelTime(LocalTime t) { this.longLevelTime = t; }
    public void setLongEntryTime(LocalTime t) { this.longEntryTime = t; }
    public void setShortEntryDeadline(LocalTime t) { this.shortEntryDeadline = t; }

    private TelegramBotNotifier notifier;

    public void setNotifier(TelegramBotNotifier notifier) {
        this.notifier = notifier;
    }

    private void notify(String message) {
        if (notifier != null) notifier.sendMessage(message);
    }

// В конец класса HybridTradingSystem (перед закрывающей скобкой):

    /** Возвращает текущие параметры конфигурации системы в виде строки */
    public String getCurrentConfig() {
        return String.format(
                "Current Config:\n" +
                        "K_SHORT=%.4f, K2_SHORT=%.4f, STOP_K_SHORT=%.4f\n" +
                        "K_LONG=%.4f, K2_LONG=%.4f, STOP_K_LONG=%.4f\n" +
                        "MIN_RANGE=%.4f, MAX_RANGE=%.4f, VOLATILITY_FILTER=%.4f",
                K_SHORT, K2_SHORT, STOP_K_SHORT,
                K_LONG, K2_LONG, STOP_K_LONG,
                MIN_RANGE, MAX_RANGE, VOLATILITY_FILTER
        );
    }

    /** Позволяет удалённо обновлять параметры конфигурации системы */
    public void updateConfigParam(String key, double value) {
        switch (key.toUpperCase()) {
            case "K_SHORT": K_SHORT = value; break;
            case "K2_SHORT": K2_SHORT = value; break;
            case "STOP_K_SHORT": STOP_K_SHORT = value; break;
            case "K_LONG": K_LONG = value; break;
            case "K2_LONG": K2_LONG = value; break;
            case "STOP_K_LONG": STOP_K_LONG = value; break;
            case "MIN_RANGE": MIN_RANGE = value; break;
            case "MAX_RANGE": MAX_RANGE = value; break;
            case "VOLATILITY_FILTER": VOLATILITY_FILTER = value; break;
            default:
                throw new IllegalArgumentException("Unknown config parameter: " + key);
        }
    }


}
