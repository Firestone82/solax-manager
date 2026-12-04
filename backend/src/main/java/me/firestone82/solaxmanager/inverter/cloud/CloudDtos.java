package me.firestone82.solaxmanager.inverter.cloud;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Map;
import java.util.Objects;

/**
 * Wire format of the SolaX Cloud OpenAPI v2. Only the fields this application uses.
 */
final class CloudDtos {

    private CloudDtos() {
    }

    /** Envelope of every response; business endpoints use code 10000, the token endpoint 0. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record CloudResponse<T>(Integer code, String message, Boolean success, T result, String requestId) {

        boolean isSuccessful() {
            return code != null && (code == 10000 || code == 0);
        }

        String describeError() {
            return "code=" + code + (message == null || message.isBlank() ? "" : " (" + message + ")");
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record TokenResult(
            @JsonProperty("access_token") String accessToken,
            @JsonProperty("expires_in") Long expiresIn
    ) {
    }

    /**
     * Per-device outcome of a command (Appendix 8): 1 offline, 2 issuing failed, 3 issued,
     * 4 executing, 5 execution failed, 6 timed out.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record CommandResult(Integer status) {

        boolean isAccepted() {
            return status != null && (status == 3 || status == 4);
        }

        String describe() {
            if (status == null) {
                return "no status";
            }

            return switch (status) {
                case 1 -> "device offline";
                case 2 -> "command issuance failed";
                case 3 -> "command issued";
                case 4 -> "device started execution";
                case 5 -> "device execution failed";
                case 6 -> "execution timed out";
                default -> "status " + status;
            };
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record InverterRealtime(
            String deviceSn,
            String plantLocalTime,
            Integer deviceStatus,
            Double totalActivePower,
            Double inverterTemperature,
            Double dailyYield,
            @JsonProperty("MPPTTotalInputPower") Double mpptTotalInputPower,
            Double gridPower,
            Double todayImportEnergy,
            Double todayExportEnergy,
            Map<String, Double> pvMap
    ) {

        Double pvPower() {
            if (pvMap != null && !pvMap.isEmpty()) {
                double sum = pvMap.entrySet().stream()
                        .filter(e -> e.getKey().endsWith("Power"))
                        .map(Map.Entry::getValue)
                        .filter(Objects::nonNull)
                        .mapToDouble(Double::doubleValue)
                        .sum();
                if (sum > 0) {
                    return sum;
                }
            }
            return mpptTotalInputPower;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record BatteryRealtime(
            @JsonProperty("batterySOC") Double batterySoc,
            @JsonProperty("batterySOH") Double batterySoh,
            Double chargeDischargePower,
            Double batteryTemperature
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record PlantRealtime(
            Double dailyYield,
            Double dailyCharged,
            Double dailyDischarged,
            Double dailyImported,
            Double dailyExported
    ) {
    }
}
