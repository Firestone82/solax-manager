package me.firestone82.solaxmanager.inverter.cloud;

import me.firestone82.solaxmanager.operation.Progress;
import me.firestone82.solaxmanager.inverter.cloud.CloudDtos.BatteryRealtime;
import me.firestone82.solaxmanager.inverter.cloud.CloudDtos.CloudResponse;
import me.firestone82.solaxmanager.inverter.cloud.CloudDtos.CommandResult;
import me.firestone82.solaxmanager.inverter.cloud.CloudDtos.InverterRealtime;
import me.firestone82.solaxmanager.inverter.cloud.CloudDtos.PlantRealtime;
import me.firestone82.solaxmanager.inverter.cloud.CloudDtos.TokenResult;
import me.firestone82.solaxmanager.inverter.model.WorkMode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.net.ProxySelector;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * SolaX Cloud OpenAPI v2 client.
 *
 * @see <a href="https://developer.solaxcloud.com/doc">SolaX developer portal</a>
 */
public class SolaxCloudClient implements SolaxCloud {

    private static final Logger log = LoggerFactory.getLogger(SolaxCloudClient.class);

    private static final DateTimeFormatter PLANT_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final int DEVICE_TYPE_INVERTER = 1;
    private static final int DEVICE_TYPE_BATTERY = 2;
    private static final int NEXT_MOTION_EXIT_REMOTE_CONTROL = 160;
    private static final int TOKEN_INVALID = 10402;
    /** timeOfDuration is a 16 bit number of seconds. */
    static final int MAX_DURATION_SECONDS = 65_535;

    private final SolaxCloudProperties properties;
    private final RestClient http;
    private final Clock clock;

    private String token;
    private Instant tokenExpiresAt = Instant.EPOCH;

    private volatile CloudReading cached;
    private volatile Instant cachedAt = Instant.EPOCH;

    public SolaxCloudClient(SolaxCloudProperties properties, RestClient.Builder builder, Clock clock) {
        this.properties = properties;
        this.clock = clock;

        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(properties.timeout())
                .proxy(ProxySelector.getDefault())
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(client);
        requestFactory.setReadTimeout(properties.timeout());

        this.http = builder.clone()
                .baseUrl(properties.baseUrl())
                .requestFactory(requestFactory)
                .build();

        log.info("SolaX Cloud | {} - inverter {}, plant {}", properties.baseUrl(),
                mask(properties.inverterSn()), mask(properties.plantId()));
    }

    @Override
    public boolean isEnabled() {
        return properties.isConfigured();
    }

    // ------------------------------------------------------------------ reads

    @Override
    public synchronized Optional<CloudReading> read() {
        if (!isEnabled()) {
            return Optional.empty();
        }

        if (cached != null && clock.instant().isBefore(cachedAt.plus(properties.cacheTtl()))) {
            return Optional.of(cached);
        }

        Optional<InverterRealtime> inverter = get("inverter realtime data",
                "/openapi/v2/device/realtime_data?snList={sn}&deviceType={type}&businessType={bt}",
                new ParameterizedTypeReference<CloudResponse<List<InverterRealtime>>>() {
                },
                properties.inverterSn(), DEVICE_TYPE_INVERTER, properties.businessType())
                .filter(list -> !list.isEmpty()).map(List::getFirst);

        boolean byBattery = properties.batterySn() != null && !properties.batterySn().isBlank();
        Optional<BatteryRealtime> battery = byBattery
                ? get("battery realtime data",
                "/openapi/v2/device/realtime_data?snList={sn}&deviceType={type}&businessType={bt}",
                new ParameterizedTypeReference<CloudResponse<List<BatteryRealtime>>>() {
                },
                properties.batterySn(), DEVICE_TYPE_BATTERY, properties.businessType())
                .filter(list -> !list.isEmpty()).map(List::getFirst)
                : get("battery realtime data",
                "/openapi/v2/device/realtime_data?snList={sn}&deviceType={type}&requestSnType=1&businessType={bt}",
                new ParameterizedTypeReference<CloudResponse<List<BatteryRealtime>>>() {
                },
                properties.inverterSn(), DEVICE_TYPE_BATTERY, properties.businessType())
                .filter(list -> !list.isEmpty()).map(List::getFirst);

        Optional<PlantRealtime> plant = properties.plantId() == null || properties.plantId().isBlank()
                ? Optional.empty()
                : get("plant realtime data",
                "/openapi/v2/plant/realtime_data?plantId={id}&businessType={bt}",
                new ParameterizedTypeReference<CloudResponse<PlantRealtime>>() {
                },
                properties.plantId(), properties.businessType());

        if (inverter.isEmpty() && battery.isEmpty()) {
            return Optional.ofNullable(cached);
        }

        InverterRealtime inv = inverter.orElse(null);
        BatteryRealtime bat = battery.orElse(null);
        PlantRealtime pl = plant.orElse(null);

        Double load = inv != null && inv.totalActivePower() != null && inv.gridPower() != null
                ? inv.totalActivePower() - inv.gridPower()
                : null;

        CloudReading reading = new CloudReading(
                inv == null ? null : parsePlantTime(inv.plantLocalTime()),
                inv == null ? null : inv.deviceSn(),
                inv == null ? null : inv.deviceStatus(),
                inv == null ? null : DeviceStatus.toWorkMode(inv.deviceStatus()).orElse(null),
                inv == null ? null : DeviceStatus.isRemoteControl(inv.deviceStatus()),
                inv == null ? null : inv.totalActivePower(),
                inv == null ? null : inv.inverterTemperature(),
                inv == null ? null : inv.pvPower(),
                inv == null ? null : inv.gridPower(),
                load,
                firstNonNull(inv == null ? null : inv.dailyYield(), pl == null ? null : pl.dailyYield()),
                firstNonNull(inv == null ? null : inv.todayExportEnergy(), pl == null ? null : pl.dailyExported()),
                firstNonNull(inv == null ? null : inv.todayImportEnergy(), pl == null ? null : pl.dailyImported()),
                bat == null || bat.batterySoc() == null ? null : (int) Math.round(bat.batterySoc()),
                bat == null ? null : bat.batterySoh(),
                bat == null ? null : bat.chargeDischargePower(),
                bat == null ? null : bat.batteryTemperature(),
                pl == null ? null : pl.dailyCharged(),
                pl == null ? null : pl.dailyDischarged()
        );

        cached = reading;
        cachedAt = clock.instant();
        return Optional.of(reading);
    }

    // ------------------------------------------------------------------ commands

    @Override
    public boolean setWorkMode(WorkMode mode) {
        String path = switch (mode) {
            case SELF_USE -> "/openapi/v2/device/inverter_work_mode/batch_set_spontaneity_self_use";
            case FEED_IN_PRIORITY -> "/openapi/v2/device/inverter_work_mode/batch_set_on_grid_first";
            case BACKUP -> "/openapi/v2/device/inverter_work_mode/batch_set_peace_mode";
            case MANUAL -> null;
        };

        if (path == null) {
            log.error("SolaX Cloud | MANUAL is not set through the work mode endpoint");
            return false;
        }

        Map<String, Object> body = base();
        body.put("minSoc", properties.workModeMinSoc());
        body.put("chargeUpperSoc", properties.workModeChargeUpperSoc());
        body.put("chargeFromGridEnable", 0);
        return command("set work mode " + mode, path, body);
    }

    @Override
    public boolean setExportLimit(int watts) {
        Map<String, Object> body = base();
        body.put("deviceType", DEVICE_TYPE_INVERTER);
        body.put("isEnable", 1);
        // kW with two decimals
        body.put("limitValue", Math.round(watts / 10.0) / 100.0);
        return command("set export limit " + watts + " W", "/openapi/v2/device/device_control/strategy/set_export_control", body);
    }

    @Override
    public boolean pushPower(int batteryWatts, Duration duration) {
        Map<String, Object> body = base();
        body.put("batteryPower", batteryWatts);
        body.put("timeOfDuration", (int) Math.max(1, Math.min(MAX_DURATION_SECONDS, duration.toSeconds())));
        body.put("nextMotion", NEXT_MOTION_EXIT_REMOTE_CONTROL);
        return command("push power " + batteryWatts + " W for " + duration.toMinutes() + " min",
                "/openapi/v2/device/inverter_vpp_mode/push_power/positive_or_negative_mode", body);
    }

    @Override
    public boolean socTarget(int targetSoc, int acWatts) {
        Map<String, Object> body = base();
        body.put("targetSoc", targetSoc);
        // sic - the API spells it this way
        body.put("chargeDischargPower", acWatts);
        return command("SOC target " + targetSoc + " % at " + acWatts + " W",
                "/openapi/v2/device/inverter_vpp_mode/soc_target_control_mode", body);
    }

    @Override
    public boolean vppMode(VppMode mode, Duration duration) {
        String path = switch (mode) {
            case SELF_CONSUME -> "/openapi/v2/device/inverter_vpp_mode/self_consume/charge_or_discharge_mode";
            case SELF_CONSUME_CHARGE_ONLY -> "/openapi/v2/device/inverter_vpp_mode/self_consume/charge_only_mode";
            case PUSH_POWER_ZERO -> "/openapi/v2/device/inverter_vpp_mode/push_power/zero_mode";
        };

        Map<String, Object> body = base();
        body.put("timeOfDuration", (int) Math.max(1, Math.min(MAX_DURATION_SECONDS, duration.toSeconds())));
        body.put("nextMotion", NEXT_MOTION_EXIT_REMOTE_CONTROL);
        return command(mode + " for " + duration.toMinutes() + " min", path, body);
    }

    /**
     * Two commands, not one. The cloud reports {@code exit_vpp_mode} successful as soon as it has
     * queued it, and some inverters then stay in their remote control state ("Normal Mode(R-n)")
     * until the documented exit transition actually runs - so a one second session at 0 W with
     * {@code nextMotion = 160} goes first. One second at 0 W does nothing to the battery.
     */
    @Override
    public boolean exitRemoteControl() {
        boolean scheduled = false;

        if (properties.exitWithPushPower()) {
            scheduled = pushPower(0, Duration.ofSeconds(1));
        }

        boolean exited = command("exit remote control", "/openapi/v2/device/inverter_vpp_mode/exit_vpp_mode", base());

        if (!exited && scheduled) {
            log.warn("SolaX Cloud | direct exit refused, the scheduled 1 s exit will leave remote control");
        }

        return exited || scheduled;
    }

    // ------------------------------------------------------------------ plumbing

    private Map<String, Object> base() {
        Map<String, Object> body = new HashMap<>();
        body.put("snList", List.of(properties.inverterSn()));
        body.put("businessType", properties.businessType());
        return body;
    }

    private <T> Optional<T> get(String description, String uri, ParameterizedTypeReference<CloudResponse<T>> type, Object... vars) {
        for (int attempt = 1; attempt <= 2; attempt++) {
            Optional<String> bearer = token();
            if (bearer.isEmpty()) {
                return Optional.empty();
            }

            try {
                CloudResponse<T> response = http.get()
                        .uri(uri, vars)
                        .header("Authorization", "bearer " + bearer.get())
                        .retrieve()
                        .body(type);
                if (attempt == 1 && tokenTakenOver(description, response)) {
                    continue;
                }
                return unwrap(description, response);
            } catch (RestClientResponseException e) {
                if (handleHttpError(description, e) && attempt == 1) {
                    continue;
                }
            } catch (RestClientException e) {
                log.warn("SolaX Cloud | {} failed: {}", description, e.getMessage());
            }
            return Optional.empty();
        }

        return Optional.empty();
    }

    private boolean command(String description, String path, Map<String, Object> body) {
        if (!isEnabled()) {
            return false;
        }

        for (int attempt = 1; attempt <= 2; attempt++) {
            Optional<String> bearer = token();
            if (bearer.isEmpty()) {
                return false;
            }

            try {
                CloudResponse<Map<String, CommandResult>> response = http.post()
                        .uri(path)
                        .header("Authorization", "bearer " + bearer.get())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(body)
                        .retrieve()
                        .body(new ParameterizedTypeReference<CloudResponse<Map<String, CommandResult>>>() {
                        });
                if (attempt == 1 && tokenTakenOver(description, response)) {
                    continue;
                }
                return accepted(description, response);
            } catch (RestClientResponseException e) {
                if (handleHttpError(description, e) && attempt == 1) {
                    continue;
                }
            } catch (RestClientException e) {
                log.warn("SolaX Cloud | {} failed: {}", description, e.getMessage());
            }
            return false;
        }

        return false;
    }

    private boolean accepted(String description, CloudResponse<Map<String, CommandResult>> response) {
        Optional<Map<String, CommandResult>> results = unwrap(description, response);
        if (results.isEmpty() || results.get().isEmpty()) {
            log.warn("SolaX Cloud | {} - no device result", description);
            return false;
        }

        boolean accepted = true;
        for (Map.Entry<String, CommandResult> entry : results.get().entrySet()) {
            CommandResult result = entry.getValue();
            if (result.isAccepted()) {
                log.info("SolaX Cloud | {} -> {}", description, result.describe());
            } else {
                log.warn("SolaX Cloud | {} -> {}", description, result.describe());
                accepted = false;
            }
        }

        // A command makes the cached reading stale.
        cachedAt = Instant.EPOCH;
        return accepted;
    }

    /**
     * The cloud keeps one valid token per client id: whoever asks for a new one - another
     * installation of this application, a script with the same credentials - invalidates
     * the previous one. Such a response is answered by a new token and one more attempt.
     */
    private boolean tokenTakenOver(String description, CloudResponse<?> response) {
        if (response == null || response.code() == null || response.code() != TOKEN_INVALID) {
            return false;
        }

        log.warn("SolaX Cloud | {}: the access token is no longer valid - is another client using the same API credentials? Getting a new one", description);
        invalidateToken();
        return true;
    }

    private <T> Optional<T> unwrap(String description, CloudResponse<T> response) {
        if (response == null) {
            log.warn("SolaX Cloud | {} - empty response", description);
            return Optional.empty();
        }

        if (!response.isSuccessful()) {
            log.warn("SolaX Cloud | {} rejected: {}", description, response.describeError());
            if (response.code() != null && response.code() == TOKEN_INVALID) {
                invalidateToken();
            }
            return Optional.empty();
        }

        return Optional.ofNullable(response.result());
    }

    /** @return true when the token was refused and a new one should be tried */
    private boolean handleHttpError(String description, RestClientResponseException e) {
        log.warn("SolaX Cloud | {} failed with HTTP {}", description, e.getStatusCode().value());
        if (e.getStatusCode().value() == 401 || e.getStatusCode().value() == 403) {
            invalidateToken();
            return true;
        }
        return false;
    }

    private synchronized Optional<String> token() {
        if (token != null && clock.instant().isBefore(tokenExpiresAt.minus(properties.tokenRefreshMargin()))) {
            return Optional.of(token);
        }

        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("client_id", properties.clientId());
        form.add("client_secret", properties.clientSecret());
        form.add("grant_type", "client_credentials");

        try {
            CloudResponse<TokenResult> response = http.post()
                    .uri("/openapi/auth/oauth/token")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(new ParameterizedTypeReference<CloudResponse<TokenResult>>() {
                    });

            if (response == null || !response.isSuccessful() || response.result() == null
                    || response.result().accessToken() == null) {
                log.error("SolaX Cloud | token request refused: {}", response == null ? "empty response" : response.describeError());
                return Optional.empty();
            }

            long lifetime = response.result().expiresIn() == null ? Duration.ofDays(1).toSeconds() : response.result().expiresIn();
            token = response.result().accessToken();
            tokenExpiresAt = clock.instant().plusSeconds(lifetime);
            log.info("SolaX Cloud | access token obtained, valid until {}", tokenExpiresAt);
            Progress.done("Spojení se SolaX Cloud navázáno");
            return Optional.of(token);
        } catch (RestClientException e) {
            log.error("SolaX Cloud | token request failed: {}", e.getMessage());
            return Optional.empty();
        }
    }

    private synchronized void invalidateToken() {
        token = null;
        tokenExpiresAt = Instant.EPOCH;
    }

    private Instant parsePlantTime(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }

        try {
            return LocalDateTime.parse(value, PLANT_TIME).atZone(clock.getZone()).toInstant();
        } catch (Exception e) {
            return null;
        }
    }

    private static Double firstNonNull(Double a, Double b) {
        return a != null ? a : b;
    }

    static String mask(String value) {
        if (value == null || value.isBlank()) {
            return "<not set>";
        }
        if (value.length() <= 4) {
            return "****";
        }
        return value.substring(0, 2) + "****" + value.substring(value.length() - 2);
    }
}
