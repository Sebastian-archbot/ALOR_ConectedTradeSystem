package core;
import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

public class DataLoader {

    private static final DateTimeFormatter DATE_FORMATTER_BASIC = DateTimeFormatter.BASIC_ISO_DATE;
    private static final DateTimeFormatter DATE_FORMATTER_STANDARD = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter TIME_FORMATTER_BASIC = DateTimeFormatter.ofPattern("HHmmss");
    private static final DateTimeFormatter TIME_FORMATTER_STANDARD = DateTimeFormatter.ofPattern("HH:mm:ss");

    public static List<HybridTradingSystem.Bar> loadFromCSV(String filename) throws IOException {
        List<HybridTradingSystem.Bar> bars = new ArrayList<>();

        if (!Files.exists(Paths.get(filename))) {
            throw new IOException("File not found: " + filename);
        }

        try (BufferedReader br = new BufferedReader(new FileReader(filename))) {
            String line;
            int lineNumber = 0;

            while ((line = br.readLine()) != null) {
                lineNumber++;
                try {
                    if (line.trim().isEmpty() || line.startsWith("<")) {
                        continue; // Пропускаем пустые строки и заголовки
                    }

                    HybridTradingSystem.Bar bar = parseLine(line);
                    if (bar != null) {
                        bars.add(bar);
                    }
                } catch (Exception e) {
                    System.err.printf("Error parsing line %d: %s | Content: %s%n",
                            lineNumber, e.getMessage(), line);
                }
            }
        }

        System.out.printf("Successfully loaded %d bars from %s%n", bars.size(), filename);
        return bars;
    }

    private static HybridTradingSystem.Bar parseLine(String line) {
        String[] values = line.split(",");

        // Проверка минимального количества полей
        if (values.length < 6) {
            throw new IllegalArgumentException("Not enough fields (expected at least 6)");
        }

        LocalDate date = null;
        LocalTime time = LocalTime.MIN;
        int startIndex = 0;

        // Определение формата даты
        if (values[0].matches("\\d{8}")) {
            // Базовый формат: yyyyMMdd
            date = LocalDate.parse(values[0], DATE_FORMATTER_BASIC);
            startIndex = 1;
        } else if (values[0].matches("\\d{4}-\\d{2}-\\d{2}")) {
            // Стандартный формат: yyyy-MM-dd
            date = LocalDate.parse(values[0], DATE_FORMATTER_STANDARD);
            startIndex = 1;
        } else if (values[0].matches("\\d{6}") && values[1].matches("\\d{8}")) {
            // Формат с отдельными полями времени и даты
            time = LocalTime.parse(values[0], TIME_FORMATTER_BASIC);
            date = LocalDate.parse(values[1], DATE_FORMATTER_BASIC);
            startIndex = 2;
        } else {
            throw new IllegalArgumentException("Unrecognized date/time format: " + values[0]);
        }

        // Обработка времени, если оно присутствует
        if (values.length > startIndex && values[startIndex].matches("\\d{6}")) {
            time = LocalTime.parse(values[startIndex], TIME_FORMATTER_BASIC);
            startIndex++;
        } else if (values.length > startIndex && values[startIndex].matches("\\d{1,2}:\\d{2}")) {
            time = LocalTime.parse(values[startIndex], TIME_FORMATTER_STANDARD);
            startIndex++;
        }

        // Проверка наличия достаточного количества полей для цен
        if (values.length < startIndex + 4) {
            throw new IllegalArgumentException("Not enough price fields");
        }

        // Парсинг цен
        double open = parseDouble(values[startIndex]);
        double high = parseDouble(values[startIndex + 1]);
        double low = parseDouble(values[startIndex + 2]);
        double close = parseDouble(values[startIndex + 3]);

        return new HybridTradingSystem.Bar(date, time, open, high, low, close);
    }

    private static double parseDouble(String value) {
        try {
            return Double.parseDouble(value.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid number format: '" + value + "'");
        }
    }
}
