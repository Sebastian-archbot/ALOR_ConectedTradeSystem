package core;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.IsoFields;
import java.util.*;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Совместимый FinancialManager для HybridTradingSystem.
 *
 * Поддерживает:
 * - processTrade(HybridTradingSystem.Trade, boolean) — совместимость с текущей системой
 * - calculatePositionSize(entry, stopLoss, PositionSizingMethod)
 * - комиссии и проскальзывание
 * - сбор daily / weekly PnL и equity curve
 * - метрики: Sharpe, Sortino, Expectancy, Profit Factor, Win Rate и т.д.
 *
 * Важное: этот класс сделан так, чтобы не ломать существующие вызовы из HybridTradingSystem, Report и TradingVisualizer.
 */
public class FinancialManager {

    // Публичный enum для обратной совместимости (используется в стратегиях)
    public enum PositionSizingMethod {
        FIXED,
        FIXED_FRACTIONAL,
        FIXED_RISK
    }

    private final HybridTradingSystem tradingSystem; // ссылка на систему (если нужна)
    private double initialCapital;
    private double currentCapital;
    private double peakCapital;
    private double maxDrawdownPercent = 0.0;

    // Комиссии / проскальзывание
    private double commissionPerTrade = 0.0;
    private double slippagePerUnit = 0.0;

    // Простая конфигурация риск-менеджера (встроена для совместимости)
    private final RiskManager riskManager = new RiskManager();

    // История сделок (внутренный формат)
    private final List<TradeRecord> tradeHistory = new ArrayList<>();

    // Equity по датам
    private final NavigableMap<LocalDate, Double> dailyEquity = new TreeMap<>();

    // Эквити-кривая (в порядке фиксации)
    private final List<Double> equityCurve = new ArrayList<>();

    // Вспомогательные переменные
    private LocalDate lastProcessedDate = null;

    public FinancialManager(double initialCapital, HybridTradingSystem tradingSystem) {
        this.initialCapital = initialCapital;
        this.currentCapital = initialCapital;
        this.peakCapital = initialCapital;
        this.tradingSystem = tradingSystem;
    }

    /* -------------------------- Основные публичные методы, которые зовёт система -------------------------- */

    /**
     * Обработка события entry/exit от HybridTradingSystem.
     * Вызовается дважды: при входе (isEntry=true) и при выходе (isEntry=false).
     */
    public void processTrade(HybridTradingSystem.Trade trade, boolean isEntry) {
        if (isEntry) {
            // Регистрируем открытие позиции — добавляем запись без exit'а
            TradeRecord rec = new TradeRecord(
                    trade.getType(),
                    LocalDateTime.of(trade.getEntryDate(), trade.getEntryTime()),
                    trade.getEntryPrice(),
                    trade.getQuantity()
            );
            tradeHistory.add(rec);
        } else {
            // Обрабатываем закрытие: находим последнюю открытую незакрытую запись того же типа
            Optional<TradeRecord> opt = findLastOpenTradeMatching(trade);
            if (opt.isEmpty()) {
                // На всякий случай — если не нашли, создаём "запись" и сразу закрываем
                TradeRecord rec = new TradeRecord(
                        trade.getType(),
                        LocalDateTime.of(trade.getEntryDate(), trade.getEntryTime()),
                        trade.getEntryPrice(),
                        trade.getQuantity()
                );
                rec.close(LocalDateTime.of(trade.getExitDate(), trade.getExitTime()), trade.getExitPrice(), trade.getExitReason());
                finalizeTrade(rec);
                tradeHistory.add(rec);
            } else {
                TradeRecord rec = opt.get();
                rec.close(LocalDateTime.of(trade.getExitDate(), trade.getExitTime()), trade.getExitPrice(), trade.getExitReason());
                finalizeTrade(rec);
            }
        }
    }

    /**
     * Вычисление размера позиции. Поддерживаются несколько методов (FIXED_FRACTIONAL, FIXED, FIXED_RISK).
     * Возвращает целое число контрактов/лот, >=0.
     */
    public int calculatePositionSize(double entryPrice, double stopLossPrice, PositionSizingMethod method) {
        double perUnitRisk = Math.abs(entryPrice - stopLossPrice);
        if (perUnitRisk <= 0.0) return 0;

        switch (method) {
            case FIXED:
                // Простая реализация: фиксированное количество (используем maxPositionPercent * capital / entryPrice)
                double maxPosValue = currentCapital * riskManager.getMaxPositionSizePercent();
                int fixedQty = (int) Math.floor(maxPosValue / Math.max(1e-9, entryPrice));
                return Math.max(0, fixedQty);

            case FIXED_RISK:
                // Риск в денежном выражении = capital * maxRiskPerTrade
                double riskMoney = currentCapital * riskManager.getMaxRiskPerTrade();
                int qtyRisk = (int) Math.floor(riskMoney / perUnitRisk);
                // Ограничение по max position size (в % капитала)
                int maxBySize = (int) Math.floor((currentCapital * riskManager.getMaxPositionSizePercent()) / Math.max(1e-9, entryPrice));
                return Math.max(0, Math.min(qtyRisk, maxBySize));

            case FIXED_FRACTIONAL:
            default:
                // Fractional: используем процент капитала для риска
                double moneyAtRisk = currentCapital * riskManager.getMaxRiskPerTrade();
                int qtyFractional = (int) Math.floor(moneyAtRisk / perUnitRisk);
                int maxBySize2 = (int) Math.floor((currentCapital * riskManager.getMaxPositionSizePercent()) / Math.max(1e-9, entryPrice));
                return Math.max(0, Math.min(qtyFractional, maxBySize2));
        }
    }

    /**
     * Устанавливает дату последней обработанной свечи (HybridTradingSystem вызывает).
     */
    public void setLastProcessedDate(LocalDate date) {
        this.lastProcessedDate = date;
    }

    /**
     * finalizeDay — фиксирует equity в конце дня (вызывается при смене дня)
     */
    public void finalizeDay(LocalDate date) {
        dailyEquity.put(date, currentCapital);
        equityCurve.add(currentCapital);
        if (currentCapital > peakCapital) peakCapital = currentCapital;
        double dd = (peakCapital - currentCapital) / Math.max(1e-9, peakCapital) * 100.0;
        if (dd > maxDrawdownPercent) maxDrawdownPercent = dd;
    }

    /**
     * finalizeProcessing — в конце бэктеста вызывается с полным списком дат.
     * Гарантируем, что для всех дат есть значение dailyEquity (несколько дат будут заполнены предыдущим значением).
     */
    public void finalizeProcessing(List<LocalDate> allDates) {
        double last = initialCapital;
        for (LocalDate d : allDates) {
            if (dailyEquity.containsKey(d)) {
                last = dailyEquity.get(d);
            } else {
                dailyEquity.put(d, last);
            }
        }
        // На всякий случай — если equityCurve пуст, собрать из dailyEquity
        if (equityCurve.isEmpty()) {
            equityCurve.addAll(dailyEquity.values());
        }
    }

    /* ---------------------- Метрики и отчётность (геттеры) ---------------------- */

    public double getInitialCapital() { return initialCapital; }
    public double getCurrentCapital() { return currentCapital; }
    public double getTotalProfit() { return currentCapital - initialCapital; }
    public double getProfitPercentage() { return (currentCapital - initialCapital) / Math.max(1e-9, initialCapital) * 100.0; }
    public double getMaxDrawdown() { return maxDrawdownPercent; }

    public double getProfitFactor() {
        double grossProfit = tradeHistory.stream().filter(t -> t.getNetPnl() > 0).mapToDouble(TradeRecord::getNetPnl).sum();
        double grossLoss = tradeHistory.stream().filter(t -> t.getNetPnl() < 0).mapToDouble(t -> Math.abs(t.getNetPnl())).sum();
        return grossLoss == 0.0 ? Double.POSITIVE_INFINITY : grossProfit / grossLoss;
    }

    public double getRiskRewardRatio() {
        double avgWin = getAverageWin();
        double avgLoss = Math.abs(getAverageLoss());
        if (avgLoss == 0) return Double.POSITIVE_INFINITY;
        return avgWin / avgLoss;
    }

    public double getSharpeRatio() {
        List<Double> rets = tradeHistory.stream().map(TradeRecord::getNetPnl).collect(Collectors.toList());
        if (rets.isEmpty()) return 0.0;
        double mean = rets.stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
        double var = rets.stream().mapToDouble(r -> Math.pow(r - mean, 2)).average().orElse(0.0);
        double std = Math.sqrt(var);
        if (std == 0.0) return 0.0;
        return mean / std * Math.sqrt(252); // annualize crude
    }

    public double getSortinoRatio() {
        List<Double> rets = tradeHistory.stream().map(TradeRecord::getNetPnl).collect(Collectors.toList());
        if (rets.isEmpty()) return 0.0;
        double mean = rets.stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
        double downsideVar = rets.stream().filter(r -> r < 0).mapToDouble(r -> r * r).average().orElse(0.0);
        if (downsideVar == 0.0) return 0.0;
        return mean / Math.sqrt(downsideVar) * Math.sqrt(252);
    }

    public double getExpectancy() {
        if (tradeHistory.isEmpty()) return 0.0;
        double avgWin = tradeHistory.stream().filter(t -> t.getNetPnl() > 0).mapToDouble(TradeRecord::getNetPnl).average().orElse(0.0);
        double avgLoss = tradeHistory.stream().filter(t -> t.getNetPnl() < 0).mapToDouble(TradeRecord::getNetPnl).average().orElse(0.0);
        double winRate = (double) tradeHistory.stream().filter(t -> t.getNetPnl() > 0).count() / tradeHistory.size();
        return winRate * avgWin + (1 - winRate) * avgLoss;
    }

    public Map<String, Double> getLongShortStats() {
        double longPnl = tradeHistory.stream().filter(t -> "LONG".equals(t.getType())).mapToDouble(TradeRecord::getNetPnl).sum();
        double shortPnl = tradeHistory.stream().filter(t -> "SHORT".equals(t.getType())).mapToDouble(TradeRecord::getNetPnl).sum();
        Map<String, Double> out = new HashMap<>();
        out.put("longPnl", longPnl);
        out.put("shortPnl", shortPnl);
        return out;
    }
    // P&L сгруппированный по дням
    public Map<LocalDate, Double> getDailyPnL() {
        return tradeHistory.stream()
                .filter(t -> t.getExitTime() != null)
                .collect(Collectors.groupingBy(
                        t -> t.getExitTime().toLocalDate(),
                        () -> new TreeMap<LocalDate, Double>(Comparator.naturalOrder()),
                        Collectors.summingDouble(TradeRecord::getNetPnl)
                ));
    }

    // P&L сгруппированный по неделям (используем ISO-нумерацию недель)
    public Map<String, Double> getWeeklyPnL() {
        return tradeHistory.stream()
                .filter(t -> t.getExitTime() != null)
                .collect(Collectors.groupingBy(
                        t -> {
                            LocalDate date = t.getExitTime().toLocalDate();
                            int week = date.get(java.time.temporal.IsoFields.WEEK_OF_WEEK_BASED_YEAR);
                            int year = date.get(java.time.temporal.IsoFields.WEEK_BASED_YEAR);
                            return String.format("%d-W%02d", year, week);
                        },
                        () -> new TreeMap<String, Double>(Comparator.naturalOrder()),
                        Collectors.summingDouble(TradeRecord::getNetPnl)
                ));
    }

    // Распределение прибыли по времени суток (часы)
    public Map<LocalTime, Double> getProfitDistributionByHour() {
        return tradeHistory.stream()
                .filter(t -> t.getExitTime() != null)
                .collect(Collectors.groupingBy(
                        t -> t.getExitTime().toLocalTime().withMinute(0).withSecond(0).withNano(0),
                        () -> new TreeMap<LocalTime, Double>(Comparator.naturalOrder()),
                        Collectors.summingDouble(TradeRecord::getNetPnl)
                ));
    }

    public List<Double> getEquityCurve() {
        if (!equityCurve.isEmpty()) return Collections.unmodifiableList(equityCurve);
        // fallback: compute from dailyEquity
        return Collections.unmodifiableList(new ArrayList<>(dailyEquity.values()));
    }

    public NavigableMap<LocalDate, Double> getDailyCapital() {
        return Collections.unmodifiableNavigableMap(dailyEquity);
    }

    /**
     * Вернуть карту капиталов для всех дат (заполняет пропуски предыдущими значениями)
     */
    public Map<LocalDate, Double> getDailyCapitalForAllDates(List<LocalDate> allDates) {
        Map<LocalDate, Double> out = new TreeMap<>();
        double last = initialCapital;
        for (LocalDate d : allDates) {
            if (dailyEquity.containsKey(d)) {
                last = dailyEquity.get(d);
            }
            out.put(d, last);
        }
        return out;
    }

    public double getMaxRiskPerTrade() { return riskManager.getMaxRiskPerTrade(); }
    public double getMaxPositionSizePercent() { return riskManager.getMaxPositionSizePercent(); }
    public String getSizingMethod() { return riskManager.getSizingMethod().name(); }

    public double getWinRate() {
        if (tradeHistory.isEmpty()) return 0.0;
        long wins = tradeHistory.stream().filter(t -> t.getNetPnl() > 0).count();
        return (double) wins / tradeHistory.size();
    }

    public double getAverageWin() {
        return tradeHistory.stream().filter(t -> t.getNetPnl() > 0).mapToDouble(TradeRecord::getNetPnl).average().orElse(0.0);
    }

    public double getAverageLoss() {
        return tradeHistory.stream().filter(t -> t.getNetPnl() < 0).mapToDouble(TradeRecord::getNetPnl).average().orElse(0.0);
    }

    public double getTotalCommissions() {
        // если комиссия постоянная, считаем по количеству сделок
        return tradeHistory.size() * commissionPerTrade;
    }

    public double getTotalSlippage() {
        // считаем реальный slippage по всем сделкам
        return tradeHistory.stream()
                .filter(t -> t.getExitTime() != null)
                .mapToDouble(t -> Math.abs(t.getExitPrice() - t.getEntryPrice()) * t.getQuantity() * slippagePerUnit)
                .sum();
    }

    // Обёртки под старые методы
    public Map<LocalDate, Double> getDailyProfit() {
        return getDailyPnL();
    }

    public Map<String, Double> getWeeklyProfit() {
        return getWeeklyPnL();
    }

    public Map<Integer, Double> getHourlyProfitDistribution() {
        // перевод LocalTime->Integer (час)
        return getProfitDistributionByHour().entrySet().stream()
                .collect(Collectors.toMap(
                        e -> e.getKey().getHour(),
                        Map.Entry::getValue,
                        Double::sum,
                        TreeMap::new
                ));
    }

    /* ---------------------- Вспомогательные приватные методы ---------------------- */

    private Optional<TradeRecord> findLastOpenTradeMatching(HybridTradingSystem.Trade trade) {
        // Ищем последнюю запись без exit и с тем же типом и (по возможности) такой же quantity/entryPrice/date
        for (int i = tradeHistory.size() - 1; i >= 0; i--) {
            TradeRecord r = tradeHistory.get(i);
            if (r.getExitTime() == null && r.getType().equals(trade.getType())) {
                // дополнительно сопоставим по цене и количеству (если совпадает — считаем совпадающим)
                if (Math.abs(r.getEntryPrice() - trade.getEntryPrice()) < 1e-8 && r.getQuantity() == trade.getQuantity()) {
                    return Optional.of(r);
                }
                // если цена/кол-во не совпадает — всё равно допускаем (на случай partials)
                return Optional.of(r);
            }
        }
        return Optional.empty();
    }

    private void finalizeTrade(TradeRecord rec) {
        // вычисление PnL (gross)
        double gross;
        if ("SHORT".equals(rec.getType())) {
            gross = (rec.getEntryPrice() - rec.getExitPrice()) * rec.getQuantity();
        } else {
            gross = (rec.getExitPrice() - rec.getEntryPrice()) * rec.getQuantity();
        }
        double fees = commissionPerTrade + Math.abs(rec.getExitPrice() - rec.getEntryPrice()) * rec.getQuantity() * slippagePerUnit;
        double net = gross - fees;

        rec.setGrossPnl(gross);
        rec.setNetPnl(net);

        // обновляем капитал
        currentCapital += net;

        // обновляем peak/drawdown
        if (currentCapital > peakCapital) peakCapital = currentCapital;
        double dd = (peakCapital - currentCapital) / Math.max(1e-9, peakCapital) * 100.0;
        if (dd > maxDrawdownPercent) maxDrawdownPercent = dd;

        // фиксируем daily equity на дате выхода
        if (rec.getExitTime() != null) {
            LocalDate d = rec.getExitTime().toLocalDate();
            dailyEquity.put(d, currentCapital);
        }

        // добавляем точку в equity-curve
        equityCurve.add(currentCapital);
    }

    /* ---------------------- Сеттеры конфигурации ---------------------- */

    public void setCommissionPerTrade(double commissionPerTrade) {
        this.commissionPerTrade = commissionPerTrade;
    }

    public void setSlippagePerUnit(double slippagePerUnit) {
        this.slippagePerUnit = slippagePerUnit;
    }

    public List<TradeRecord> getTradeHistory() {
        return Collections.unmodifiableList(tradeHistory);
    }

    /* ---------------------- Вспомогательные классы ---------------------- */

    /**
     * Внутренний формат сделки — хранит запись открытия/закрытия и рассчитанные PnL.
     */
    public static class TradeRecord {
        private final String type;
        private final LocalDateTime entryTime;
        private final double entryPrice;
        private final int quantity;

        private LocalDateTime exitTime;
        private double exitPrice;
        private String exitReason;

        private double grossPnl = 0.0;
        private double netPnl = 0.0;

        public TradeRecord(String type, LocalDateTime entryTime, double entryPrice, int quantity) {
            this.type = type;
            this.entryTime = entryTime;
            this.entryPrice = entryPrice;
            this.quantity = quantity;
        }

        public void close(LocalDateTime exitTime, double exitPrice, String reason) {
            this.exitTime = exitTime;
            this.exitPrice = exitPrice;
            this.exitReason = reason;
        }

        // getters / setters
        public String getType() { return type; }
        public LocalDateTime getEntryTime() { return entryTime; }
        public double getEntryPrice() { return entryPrice; }
        public int getQuantity() { return quantity; }
        public LocalDateTime getExitTime() { return exitTime; }
        public double getExitPrice() { return exitPrice; }
        public String getExitReason() { return exitReason; }
        public double getGrossPnl() { return grossPnl; }
        public double getNetPnl() { return netPnl; }
        public void setGrossPnl(double grossPnl) { this.grossPnl = grossPnl; }
        public void setNetPnl(double netPnl) { this.netPnl = netPnl; }
    }

    /**
     * Простейший встроенный RiskManager (можно вынести/расширить при желании).
     */
    public static class RiskManager {
        private double maxRiskPerTrade = 0.05; // 5% capital at risk per trade by default
        private double maxPositionSizePercent = 0.99; // maximum position value as percent of capital
        private PositionSizingMethod sizingMethod = PositionSizingMethod.FIXED_FRACTIONAL;

        public double getMaxRiskPerTrade() { return maxRiskPerTrade; }
        public void setMaxRiskPerTrade(double v) { this.maxRiskPerTrade = v; }

        public double getMaxPositionSizePercent() { return maxPositionSizePercent; }
        public void setMaxPositionSizePercent(double v) { this.maxPositionSizePercent = v; }

        public PositionSizingMethod getSizingMethod() { return sizingMethod; }
        public void setSizingMethod(PositionSizingMethod m) { this.sizingMethod = m; }
    }
}
