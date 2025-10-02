package core;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.FileWriter;
import java.io.IOException;
import java.nio.file.Paths;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.temporal.WeekFields;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Report — единый класс для формирования статистики и сводок по системе.
 * Поддерживает:
 *  - дневные, недельные и почасовые PnL
 *  - анализ LONG/SHORT
 *  - экспорт CSV/JSON
 *  - текстовый финансовый отчёт
 *  - полную диагностику системы
 */
public class Report {

    public enum SummaryType { DAILY, WEEKLY, HOURLY, FULL }

    private final HybridTradingSystem system;
    private final FinancialReporter financialReporter;

    public Report(HybridTradingSystem system) {
        this.system = system;
        this.financialReporter = new FinancialReporter(system.getFinancialManager(), system);
    }

    public FinancialReporter getFinancialReporter() {
        return financialReporter;
    }

    /** === АГРЕГАТЫ === */

    public Map<LocalDate, Double> getDailyPnL() {
        return system.getTradeHistory().stream()
                .filter(t -> t.getExitDate() != null)
                .collect(Collectors.groupingBy(HybridTradingSystem.Trade::getExitDate,
                        TreeMap::new,
                        Collectors.summingDouble(HybridTradingSystem.Trade::getProfit)));
    }

    public Map<Integer, Double> getWeeklyPnL() {
        return system.getTradeHistory().stream()
                .filter(t -> t.getExitDate() != null)
                .collect(Collectors.groupingBy(
                        t -> t.getExitDate().get(WeekFields.ISO.weekOfWeekBasedYear()),
                        TreeMap::new,
                        Collectors.summingDouble(HybridTradingSystem.Trade::getProfit)));
    }

    public Map<Integer, Double> getHourlyPnL() {
        return system.getTradeHistory().stream()
                .filter(t -> t.getExitTime() != null)
                .collect(Collectors.groupingBy(
                        t -> t.getExitTime().getHour(),
                        TreeMap::new,
                        Collectors.summingDouble(HybridTradingSystem.Trade::getProfit)));
    }

    public Map<String, Double> getLongShortStats() {
        Map<String, Double> map = new HashMap<>();
        double longs = system.getTradeHistory().stream()
                .filter(t -> "LONG".equals(t.getType()))
                .mapToDouble(HybridTradingSystem.Trade::getProfit)
                .sum();
        double shorts = system.getTradeHistory().stream()
                .filter(t -> "SHORT".equals(t.getType()))
                .mapToDouble(HybridTradingSystem.Trade::getProfit)
                .sum();
        map.put("LONG", longs);
        map.put("SHORT", shorts);
        return map;
    }

    /** === СТРОКОВЫЕ СВОДКИ === */

    public String getDailySummaryAsString() {
        StringBuilder sb = new StringBuilder();
        getDailyPnL().forEach((date, pnl) -> sb.append(date).append(" -> ").append(String.format("%.2f", pnl)).append("\n"));
        return sb.toString();
    }

    public String getWeeklySummaryAsString() {
        StringBuilder sb = new StringBuilder();
        getWeeklyPnL().forEach((week, pnl) -> sb.append("Week ").append(week).append(" -> ").append(String.format("%.2f", pnl)).append("\n"));
        return sb.toString();
    }

    public String getHourlySummaryAsString() {
        StringBuilder sb = new StringBuilder();
        getHourlyPnL().forEach((hour, pnl) -> sb.append(hour).append(":00 -> ").append(String.format("%.2f", pnl)).append("\n"));
        return sb.toString();
    }

    /** === ЭКСПОРТ CSV / JSON === */

    public void exportDailyToCSV(String filePath) throws Exception {
        try (FileWriter writer = new FileWriter(filePath)) {
            writer.write("Date,Profit\n");
            for (var e : getDailyPnL().entrySet()) {
                writer.write(e.getKey() + "," + String.format("%.2f", e.getValue()) + "\n");
            }
        }
    }

    public void exportWeeklyToCSV(String filePath) throws Exception {
        try (FileWriter writer = new FileWriter(filePath)) {
            writer.write("Week,Profit\n");
            for (var e : getWeeklyPnL().entrySet()) {
                writer.write(e.getKey() + "," + String.format("%.2f", e.getValue()) + "\n");
            }
        }
    }

    public void exportHourlyToCSV(String filePath) throws Exception {
        try (FileWriter writer = new FileWriter(filePath)) {
            writer.write("Hour,Profit\n");
            for (var e : getHourlyPnL().entrySet()) {
                writer.write(e.getKey() + "," + String.format("%.2f", e.getValue()) + "\n");
            }
        }
    }

    public void exportDailyToJSON(String filePath) throws Exception {
        new ObjectMapper().writeValue(Paths.get(filePath).toFile(), getDailyPnL());
    }

    public void exportWeeklyToJSON(String filePath) throws Exception {
        new ObjectMapper().writeValue(Paths.get(filePath).toFile(), getWeeklyPnL());
    }

    public void exportHourlyToJSON(String filePath) throws Exception {
        new ObjectMapper().writeValue(Paths.get(filePath).toFile(), getHourlyPnL());
    }

    /** === КОНСОЛЬНЫЙ ВЫВОД === */

    public void printSummary(SummaryType type) {
        switch (type) {
            case DAILY -> System.out.println(getDailySummaryAsString());
            case WEEKLY -> System.out.println(getWeeklySummaryAsString());
            case HOURLY -> System.out.println(getHourlySummaryAsString());
            case FULL -> printAllReports();
        }
    }

    public void printAllReports() {
        System.out.println("\n===== DAILY PNL =====");
        getDailyPnL().forEach((date, pnl) -> System.out.println(date + " -> " + String.format("%.2f", pnl)));

        System.out.println("\n===== WEEKLY PNL =====");
        getWeeklyPnL().forEach((week, pnl) -> System.out.println("Week " + week + " -> " + String.format("%.2f", pnl)));

        System.out.println("\n===== HOURLY DISTRIBUTION =====");
        getHourlyPnL().forEach((hour, pnl) -> System.out.println(hour + ":00 -> " + String.format("%.2f", pnl)));

        System.out.println("\n===== LONG vs SHORT =====");
        getLongShortStats().forEach((type, pnl) -> System.out.println(type + " -> " + String.format("%.2f", pnl)));
    }

    /** === ВСТРОЕННЫЙ FINANCIAL REPORT === */
    public static class FinancialReporter {
        private final FinancialManager financialManager;
        private final HybridTradingSystem tradingSystem;
        private final DateTimeFormatter dateFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd");

        public FinancialReporter(FinancialManager financialManager, HybridTradingSystem tradingSystem) {
            this.financialManager = financialManager;
            this.tradingSystem = tradingSystem;
        }

        public void generateReport(String filename) {
            try (FileWriter writer = new FileWriter(filename)) {
                writer.write(generateReportContent());
                System.out.println("Financial report saved to: " + filename);
            } catch (IOException e) {
                System.err.println("Error saving financial report: " + e.getMessage());
            }
        }

        public String generateReportContent() {
            StringBuilder sb = new StringBuilder();
            appendHeader(sb);
            appendCapitalSummary(sb);
            appendPerformanceMetrics(sb);
            appendTradeDistribution(sb);
            appendRecommendations(sb);
            return sb.toString();
        }

        private void appendHeader(StringBuilder sb) {
            sb.append("Financial Performance Report\n");
            sb.append("============================\n\n");
            sb.append("Generated: ").append(LocalDate.now().format(dateFormatter)).append("\n");
            sb.append("Trading System: HybridTradingSystem v1.0\n\n");
        }

        private void appendCapitalSummary(StringBuilder sb) {
            double initialCapital = financialManager.getInitialCapital();
            double currentCapital = financialManager.getCurrentCapital();
            double totalProfit = currentCapital - initialCapital;
            double profitPercentage = (totalProfit / initialCapital) * 100;

            sb.append("Capital Summary\n");
            sb.append("---------------\n");
            sb.append(String.format("Initial Capital: $%,.2f\n", initialCapital));
            sb.append(String.format("Final Capital:   $%,.2f\n", currentCapital));
            sb.append(String.format("Total Profit:    $%,.2f (%.2f%%)\n\n", totalProfit, profitPercentage));
        }

        private void appendPerformanceMetrics(StringBuilder sb) {
            int totalTrades = tradingSystem.getTradeHistory().size();
            long winningTrades = tradingSystem.getTradeHistory().stream()
                    .filter(t -> t.getProfit() > 0).count();
            double winRate = totalTrades > 0 ? (double) winningTrades / totalTrades * 100 : 0;

            sb.append("Performance Metrics\n");
            sb.append("-------------------\n");
            sb.append(String.format("Total Trades: %d | Win Rate: %.2f%%\n", totalTrades, winRate));
            sb.append("\n");
        }

        private void appendTradeDistribution(StringBuilder sb) {
            int[] distribution = new int[6]; // 6 категорий
            for (HybridTradingSystem.Trade trade : tradingSystem.getTradeHistory()) {
                double profit = trade.getProfit();
                if (profit < -100) distribution[0]++;
                else if (profit < -50) distribution[1]++;
                else if (profit < 0) distribution[2]++;
                else if (profit < 50) distribution[3]++;
                else if (profit < 100) distribution[4]++;
                else distribution[5]++;
            }
            String[] categories = {"< -100", "-100 - -50", "-50 - 0", "0 - 50", "50 - 100", "> 100"};
            sb.append("Trade Distribution\n");
            sb.append("------------------\n");
            for (int i = 0; i < categories.length; i++) {
                sb.append(String.format("%-12s: %d trades\n", categories[i], distribution[i]));
            }
            sb.append("\n");
        }

        private void appendRecommendations(StringBuilder sb) {
            sb.append("Recommendations\n");
            sb.append("---------------\n");
            sb.append("- Review risk parameters\n");
            sb.append("- Optimize stop-loss / take-profit levels\n");
            sb.append("- Analyze losing periods\n");
        }
    }
}
