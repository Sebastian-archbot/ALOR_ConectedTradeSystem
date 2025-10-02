import core.*;
import strategies.LongStrategy;
import strategies.ShortStrategy;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Timer;
import java.util.TimerTask;

/**
 * Main — entry point of the trading system.
 * Supports two modes:
 *  - backtest (load historical data from CSV)
 *  - realtime (connect to Alor API and trade in live mode)
 *
 * Usage examples:
 *   java -jar HybridTradingSystem.jar backtest
 *   java -jar HybridTradingSystem.jar realtime MOEX SBER
 */
public class Main {
    private static HybridTradingSystem system;
    private static Report reporter;

    public static void main(String[] args) throws Exception {

        String mode = (args.length > 0) ? args[0] : "realtime";
        String exchange = (args.length > 1) ? args[1] : "MOEX";
        String symbol = (args.length > 2) ? args[2] : "SBER";

        System.out.println("=== STARTING TRADING SYSTEM ===");
        System.out.println("Mode: " + mode.toUpperCase());
        System.out.println("Exchange: " + exchange + " | Symbol: " + symbol);

        // 1. Load strategy configuration
        ConfigLoader.StrategyBundle config = ConfigLoader.load("config/strategy-config.json");

        // 2. Initialize core system and strategies
        system = new HybridTradingSystem(100_000.0);
        system.setShortStrategy(new ShortStrategy(config.shortStrategy, system));
        system.setLongStrategy(new LongStrategy(config.longStrategy, system));

        reporter = new Report(system);

        if (mode.equalsIgnoreCase("backtest")) {
            runBacktest();
        } else if (mode.equalsIgnoreCase("realtime")) {
            runRealtime(exchange, symbol);
        } else {
            System.err.println("Unknown mode: " + mode);
        }
    }

    private static void runBacktest() {
        System.out.println("=== Running BACKTEST mode ===");

        String path = "C:\\Users\\Legat\\IdeaProjects\\HybridTradingSystem\\istoricalData\\";
        try {
            List<HybridTradingSystem.Bar> bars = DataLoader.loadFromCSV(path + "USDRUB.txt");
            for (HybridTradingSystem.Bar bar : bars) {
                system.processBar(bar);
            }
        } catch (IOException e) {
            throw new RuntimeException("Failed to load historical data: " + e.getMessage(), e);
        }

        system.finalizeProcessing();

        System.out.println("=== BACKTEST COMPLETED ===");
        System.out.println("Final Equity: " + system.getFinancialManager().getCurrentCapital());

        generateReports();
    }

    private static void runRealtime(String exchange, String symbol) {
        System.out.println("=== Running REAL-TIME mode ===");

        // 🔄 Периодический таймер генерации отчётов
        Timer reportTimer = new Timer(true);
        reportTimer.scheduleAtFixedRate(new TimerTask() {
            @Override
            public void run() {
                try {
                    System.out.println("\n[REPORT] Generating live report at " + LocalDateTime.now());
                    generateReports();
                } catch (Exception e) {
                    System.err.println("Failed to generate live report: " + e.getMessage());
                }
            }
        }, 60_000, 3_600_000); // первый отчёт через 1 минуту, затем каждый час

        try {
            AlorApiClient api = new AlorApiClient();
            api.startRealtimeMode(exchange, symbol);
        } catch (Exception e) {
            System.err.println("Real-time mode failed: " + e.getMessage());
            e.printStackTrace();
        }
    }

    /** Writes CSV and JSON reports to /reports/ */
    private static void generateReports() {
        try {
            reporter.printAllReports();
            reporter.exportDailyToCSV("reports/daily_summary.csv");
            reporter.exportWeeklyToCSV("reports/weekly_summary.csv");
            reporter.exportHourlyToCSV("reports/hourly_profit_distribution.csv");

            reporter.exportDailyToJSON("reports/daily_summary.json");
            reporter.exportWeeklyToJSON("reports/weekly_summary.json");
            reporter.exportHourlyToJSON("reports/hourly_profit_distribution.json");

            System.out.println("[REPORT] Reports successfully updated.");
        } catch (Exception e) {
            System.err.println("Error writing reports: " + e.getMessage());
        }
    }
}
