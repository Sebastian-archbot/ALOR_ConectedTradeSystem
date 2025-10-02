package core;

import com.fasterxml.jackson.databind.ObjectMapper;
import config.StrategyConfig;

import java.io.FileNotFoundException;
import java.io.InputStream;

public class ConfigLoader {
    public static class StrategyBundle {
        public StrategyConfig shortStrategy;
        public StrategyConfig longStrategy;
    }

    public static StrategyBundle load(String path) throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        try (InputStream is = ConfigLoader.class.getClassLoader().getResourceAsStream(path)) {
            if (is == null) {
                throw new FileNotFoundException("Config file not found in resources: " + path);
            }
            return mapper.readValue(is, StrategyBundle.class);
        }
    }

}
