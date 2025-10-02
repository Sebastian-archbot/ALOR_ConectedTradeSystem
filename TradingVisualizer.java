package core;// com.finam.trading.TradingVisualizer.java

import org.jfree.chart.ChartFactory;
import org.jfree.chart.ChartPanel;
import org.jfree.chart.JFreeChart;
import org.jfree.chart.annotations.XYLineAnnotation;
import org.jfree.chart.annotations.XYShapeAnnotation;
import org.jfree.chart.axis.DateAxis;
import org.jfree.chart.axis.NumberAxis;
import org.jfree.chart.plot.XYPlot;
import org.jfree.chart.renderer.xy.CandlestickRenderer;
import org.jfree.chart.renderer.xy.XYLineAndShapeRenderer;
import org.jfree.data.time.*;
import org.jfree.data.time.ohlc.OHLCSeries;
import org.jfree.data.time.ohlc.OHLCSeriesCollection;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.awt.geom.Ellipse2D;
import java.text.SimpleDateFormat;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.*;
import java.util.List;
import java.util.stream.Collectors;


public class TradingVisualizer extends JFrame {
    private final HybridTradingSystem tradingSystem;
    private JComboBox<String> timeScaleCombo;
    private ChartPanel equityChartPanel;

    public TradingVisualizer(String title, HybridTradingSystem tradingSystem) {
        super(title);
        this.tradingSystem = tradingSystem;
        initUI();
        setSize(1400, 900);
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setVisible(true);
    }

    private void initUI() {
        JTabbedPane tabbedPane = new JTabbedPane();
        tabbedPane.addTab("Trade History", createTradesPanel());
        tabbedPane.addTab("Trading Chart", createTradingChartPanel());
        tabbedPane.addTab("Equity Curve", createEquityPanel());
        tabbedPane.addTab("Profit Distribution", createProfitDistributionPanel());
        getContentPane().add(tabbedPane, BorderLayout.CENTER);
    }
    //метод для добавления торговых аннотаций
    private void addTradeAnnotations(XYPlot plot, List<HybridTradingSystem.Trade> trades) {
        for (HybridTradingSystem.Trade trade : trades) {
            // Аннотация входа
            long entryMillis = trade.getEntryDate().atTime(trade.getEntryTime())
                    .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();

            XYShapeAnnotation entryAnnotation = new XYShapeAnnotation(
                    new Ellipse2D.Double(entryMillis - 100000, trade.getEntryPrice() - 0.5, 200000, 1.0),
                    new BasicStroke(2.0f),
                    trade.getType().equals("LONG") ? Color.GREEN : Color.RED,
                    trade.getType().equals("LONG") ? Color.GREEN : Color.RED
            );
            plot.addAnnotation(entryAnnotation);

            // Аннотация выхода (если есть)
            if (trade.getExitDate() != null && trade.getExitTime() != null) {
                long exitMillis = trade.getExitDate().atTime(trade.getExitTime())
                        .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();

                XYShapeAnnotation exitAnnotation = new XYShapeAnnotation(
                        new Ellipse2D.Double(exitMillis - 100000, trade.getExitPrice() - 0.5, 200000, 1.0),
                        new BasicStroke(2.0f),
                        Color.BLUE,
                        Color.BLUE
                );
                plot.addAnnotation(exitAnnotation);

                // Линия от входа к выходу
                XYLineAnnotation lineAnnotation = new XYLineAnnotation(
                        entryMillis, trade.getEntryPrice(),
                        exitMillis, trade.getExitPrice(),
                        new BasicStroke(1.0f),
                        trade.getProfit() > 0 ? Color.GREEN : Color.RED
                );
                plot.addAnnotation(lineAnnotation);
            }
        }
    }

    // Панель истории сделок
    private JPanel createTradesPanel() {
        String[] columnNames = {"Date", "Type", "Entry", "Exit", "Profit", "Reason", "Duration"};
        DefaultTableModel model = new DefaultTableModel(columnNames, 0);

        for (HybridTradingSystem.Trade trade : tradingSystem.getTradeHistory()) {
            String duration = trade.getExitDate() != null ?
                    formatDuration(trade.getEntryDate(), trade.getEntryTime(),
                            trade.getExitDate(), trade.getExitTime()) : "Active";

            model.addRow(new Object[]{
                    trade.getEntryDate() + " " + trade.getEntryTime(),
                    trade.getType(),
                    String.format("%.2f", trade.getEntryPrice()),
                    trade.getExitDate() != null ? String.format("%.2f", trade.getExitPrice()) : "-",
                    String.format("%.2f", trade.getProfit()),
                    trade.getExitReason() != null ? trade.getExitReason() : "-",
                    duration
            });
        }

        JTable table = new JTable(model);
        table.setAutoCreateRowSorter(true);
        JScrollPane scrollPane = new JScrollPane(table);
        JPanel panel = new JPanel(new BorderLayout());
        panel.add(scrollPane, BorderLayout.CENTER);
        return panel;
    }

    // Панель графика торговли
    private JPanel createTradingChartPanel() {
        List<HybridTradingSystem.Bar> bars = tradingSystem.getAllBars();
        if (bars.isEmpty()) {
            return new JPanel();
        }

        OHLCSeries series = new OHLCSeries("Price");
        for (HybridTradingSystem.Bar bar : bars) {
            RegularTimePeriod period = new Millisecond(Date.from(bar.getDate().atTime(bar.getTime())
                    .atZone(ZoneId.systemDefault()).toInstant()));
            series.add(period, bar.getOpen(), bar.getHigh(), bar.getLow(), bar.getClose());
        }

        OHLCSeriesCollection dataset = new OHLCSeriesCollection();
        dataset.addSeries(series);

        JFreeChart chart = ChartFactory.createCandlestickChart(
                "Trading Chart", "Date/Time", "Price", dataset, true);

        XYPlot plot = chart.getXYPlot();
        CandlestickRenderer renderer = new CandlestickRenderer();
        renderer.setAutoWidthMethod(CandlestickRenderer.WIDTHMETHOD_AVERAGE);
        plot.setRenderer(renderer);

        // Добавляем аннотации сделок
        addTradeAnnotations(plot, tradingSystem.getTradeHistory());

        // Настройка масштабирования оси Y
        NumberAxis rangeAxis = (NumberAxis) plot.getRangeAxis();
        rangeAxis.setAutoRange(true);
        rangeAxis.setAutoRangeIncludesZero(false); // Не включать ноль в диапазон

        // Определяем минимальное и максимальное значение цены
        double minPrice = bars.stream().mapToDouble(HybridTradingSystem.Bar::getLow).min().orElse(0);
        double maxPrice = bars.stream().mapToDouble(HybridTradingSystem.Bar::getHigh).max().orElse(0);

        // Устанавливаем диапазон с небольшим запасом
        double padding = (maxPrice - minPrice) * 0.1;
        rangeAxis.setRange(minPrice - padding, maxPrice + padding);

        DateAxis axis = (DateAxis) plot.getDomainAxis();
        axis.setDateFormatOverride(new SimpleDateFormat("MM-dd HH:mm"));

        ChartPanel chartPanel = new ChartPanel(chart);
        chartPanel.setPreferredSize(new Dimension(1200, 600));

        JPanel panel = new JPanel(new BorderLayout());
        panel.add(chartPanel, BorderLayout.CENTER);
        return panel;
    }

    // Панель кривой капитала
    private JPanel createEquityPanel() {
        JPanel panel = new JPanel(new BorderLayout());

        // Панель управления масштабом
        JPanel controlPanel = new JPanel();
        timeScaleCombo = new JComboBox<>(new String[]{"Day", "Week", "Month", "6 Months", "Year"});
        timeScaleCombo.addActionListener(e -> updateEquityChart());
        controlPanel.add(new JLabel("Time Scale:"));
        controlPanel.add(timeScaleCombo);
        panel.add(controlPanel, BorderLayout.NORTH);

        // Панель графика
        equityChartPanel = createEquityChart();
        panel.add(equityChartPanel, BorderLayout.CENTER);

        return panel;
    }

    // Обновление графика капитала
    private void updateEquityChart() {
        getContentPane().remove(equityChartPanel);
        equityChartPanel = createEquityChart();
        JTabbedPane tabbedPane = (JTabbedPane) getContentPane().getComponent(0);
        Component equityPanel = tabbedPane.getComponentAt(2);
        ((JPanel) equityPanel).add(equityChartPanel, BorderLayout.CENTER);
        revalidate();
        repaint();
    }

    // Создание графика капитала
    private ChartPanel createEquityChart() {
        FinancialManager fm = tradingSystem.getFinancialManager();
        List<LocalDate> allDates = tradingSystem.getAllBars().stream()
                .map(bar -> bar.getDate())
                .distinct()
                .sorted()
                .collect(Collectors.toList());

        Map<LocalDate, Double> dailyCapital = fm.getDailyCapitalForAllDates(allDates);
        List<LocalDate> dates = new ArrayList<>(dailyCapital.keySet());
        Collections.sort(dates);

        if (dates.isEmpty()) {
            TimeSeries series = new TimeSeries("Equity Curve");
            TimeSeriesCollection dataset = new TimeSeriesCollection(series);
            JFreeChart chart = ChartFactory.createTimeSeriesChart(
                    "Equity Development", "Date", "Capital", dataset, true, true, false);
            return new ChartPanel(chart);
        }

        TimeSeries series = new TimeSeries("Equity Curve");
        for (LocalDate date : dates) {
            series.add(new Day(date.getDayOfMonth(), date.getMonthValue(), date.getYear()),
                    dailyCapital.get(date));
        }

        TimeSeriesCollection dataset = new TimeSeriesCollection(series);
        JFreeChart chart = ChartFactory.createTimeSeriesChart(
                "Equity Development", "Date", "Capital", dataset, true, true, false);

        XYPlot plot = chart.getXYPlot();
        XYLineAndShapeRenderer renderer = new XYLineAndShapeRenderer();
        renderer.setSeriesPaint(0, new Color(0, 100, 200));
        renderer.setSeriesStroke(0, new BasicStroke(2.5f));
        plot.setRenderer(renderer);

        // Автомасштабирование с учетом только диапазона капитала
        plot.getRangeAxis().setAutoRange(true);
        plot.getRangeAxis().setAutoRangeMinimumSize(0.1);

        // Настройка оси дат
        DateAxis axis = (DateAxis) plot.getDomainAxis();
        axis.setDateFormatOverride(new SimpleDateFormat("yyyy-MM-dd"));

        return new ChartPanel(chart);
    }

    // Панель распределения прибыли
    private JPanel createProfitDistributionPanel() {
        JPanel mainPanel = new JPanel(new BorderLayout());
        mainPanel.add(createTradingInfoPanel(), BorderLayout.NORTH);
        mainPanel.add(createHistogramPanel(), BorderLayout.CENTER);
        return mainPanel;
    }

    // Информационная панель
    private JPanel createTradingInfoPanel() {
        JPanel panel = new JPanel(new GridLayout(2, 4, 10, 10));
        panel.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        panel.setBackground(new Color(240, 240, 240));

        FinancialManager fm = tradingSystem.getFinancialManager();
        double totalProfit = fm.getTotalProfit();
        int totalTrades = tradingSystem.getTradeHistory().size();
        double winRate = fm.getWinRate();
        double maxDrawdown = fm.getMaxDrawdown();

        panel.add(createInfoLabel("Total Profit", String.format("%,.2f $", totalProfit)));
        panel.add(createInfoLabel("Number of Trades", String.format("%,d", totalTrades)));
        panel.add(createInfoLabel("Win Rate", String.format("%,.1f%%", winRate * 100)));
        panel.add(createInfoLabel("Max Drawdown", String.format("%,.1f%%", maxDrawdown * 100)));
        panel.add(createInfoLabel("Profit Factor", String.format("%,.2f", fm.getProfitFactor())));
        panel.add(createInfoLabel("Avg Win", String.format("%,.2f $", fm.getAverageWin())));
        panel.add(createInfoLabel("Avg Loss", String.format("%,.2f $", fm.getAverageLoss())));
        panel.add(createInfoLabel("Risk/Reward", String.format("%,.2f", fm.getRiskRewardRatio())));

        return panel;
    }

    // Создание информационного блока
    private JPanel createInfoLabel(String title, String value) {
        JPanel panel = new JPanel(new BorderLayout());
        JLabel titleLabel = new JLabel(title, SwingConstants.CENTER);
        titleLabel.setFont(new Font("SansSerif", Font.BOLD, 12));
        JLabel valueLabel = new JLabel(value, SwingConstants.CENTER);
        valueLabel.setFont(new Font("SansSerif", Font.BOLD, 14));
        valueLabel.setForeground(Color.BLUE);

        panel.add(titleLabel, BorderLayout.NORTH);
        panel.add(valueLabel, BorderLayout.CENTER);
        panel.setBorder(BorderFactory.createLineBorder(Color.GRAY));

        return panel;
    }

    // Панель гистограммы
    private JPanel createHistogramPanel() {
        // Реализация гистограммы распределения прибыли
        return new JPanel();
    }

    // Форматирование длительности
    private String formatDuration(LocalDate entryDate, LocalTime entryTime,
                                  LocalDate exitDate, LocalTime exitTime) {
        Duration duration = Duration.between(
                entryDate.atTime(entryTime),
                exitDate.atTime(exitTime));
        return String.format("%dh %dm", duration.toHours(), duration.toMinutesPart());
    }

    public static void main(String[] args) {
        HybridTradingSystem system = new HybridTradingSystem(100000);
        // Загрузка данных и запуск системы...
        TradingVisualizer visualizer = new TradingVisualizer("Trading System Analysis", system);
        visualizer.setVisible(true);
    }
}
