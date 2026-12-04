package me.firestone82.solaxmanager.gpio;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

@Configuration
public class GpioConfig {

    private static final Logger log = LoggerFactory.getLogger(GpioConfig.class);

    @Bean
    public ConnectionSwitch connectionSwitch(GpioProperties properties) {
        SupplyState fallback = properties.defaultState();

        if (properties.mode() == GpioProperties.Mode.NONE) {
            log.info("GPIO | not used (gpio.mode=NONE) - supply reported as {}", fallback.label());
            return new FixedConnectionSwitch(fallback);
        }

        if (!isRaspberryPi()) {
            log.info("GPIO | not a Raspberry Pi - supply reported as {}", fallback.label());
            return new FixedConnectionSwitch(fallback);
        }

        try {
            return new Pi4jConnectionSwitch(properties);
        } catch (Exception e) {
            log.error("GPIO | initialisation failed ({}) - supply reported as {}", e.getMessage(), fallback.label());
            return new FixedConnectionSwitch(fallback);
        }
    }

    static boolean isRaspberryPi() {
        try {
            Path model = Path.of("/proc/device-tree/model");
            if (!Files.exists(model)) {
                return false;
            }
            String text = new String(Files.readAllBytes(model), StandardCharsets.UTF_8).replace("\0", "").trim();
            return text.startsWith("Raspberry Pi");
        } catch (IOException e) {
            return false;
        }
    }
}
