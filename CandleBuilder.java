package core;

import java.time.Instant;
import java.time.ZoneId;
import java.util.function.Consumer;

public class CandleBuilder {
    private final int timeframeSec;
    private final Consumer<Candle> onCandleReady;

    private Candle current;
    private long currentStart;

    public static class Candle {
        public Instant startTime;
        public double open, high, low, close, volume;
    }

    public CandleBuilder(int timeframeSec, Consumer<Candle> onCandleReady) {
        this.timeframeSec = timeframeSec;
        this.onCandleReady = onCandleReady;
    }

    public void onTick(long ts, double price, double vol) {
        long start = ts - (ts % timeframeSec);
        if (current == null || start != currentStart) {
            if (current != null) {
                onCandleReady.accept(current);
            }
            currentStart = start;
            current = new Candle();
            current.startTime = Instant.ofEpochSecond(start);
            current.open = price;
            current.high = price;
            current.low = price;
            current.close = price;
            current.volume = vol;
        } else {
            current.close = price;
            current.high = Math.max(current.high, price);
            current.low = Math.min(current.low, price);
            current.volume += vol;
        }
    }

    /** Вызываем вручную в конце дня, чтобы отдать последнюю незакрытую свечу */
    public void flush() {
        if (current != null) {
            onCandleReady.accept(current);
            current = null;
        }
    }
}
