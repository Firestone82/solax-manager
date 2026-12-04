package me.firestone82.solaxmanager.inverter.model;

import java.time.Instant;

/**
 * One consistent picture of the inverter, assembled from Modbus (authoritative values) and
 * the cloud (everything Modbus does not report). Fields are boxed on purpose: {@code null}
 * means "no source reported it", not zero.
 *
 * @param readAt              when this snapshot was assembled
 * @param modbus              whether Modbus contributed
 * @param cloud               whether the cloud contributed
 * @param batterySoc          state of charge, %
 * @param batterySoh          state of health, %
 * @param batteryPower        W, positive charges, negative discharges
 * @param batteryTemperature  degrees Celsius
 * @param pvPower             total PV input, W
 * @param gridPower           at the meter, W, positive exports, negative imports
 * @param loadPower           house consumption, W
 * @param inverterPower       AC output, W
 * @param inverterTemperature degrees Celsius
 * @param workMode            configured persistent work mode
 * @param exportLimit         export limit set on the inverter, W
 * @param remoteControl       a remote control session is running
 * @param deviceStatus        raw cloud device status code
 * @param dailyYield          PV energy today, kWh
 * @param dailyExport         exported today, kWh
 * @param dailyImport         imported today, kWh
 * @param dailyCharged        charged into the battery today, kWh
 * @param dailyDischarged     discharged from the battery today, kWh
 * @param inverterSn          serial number
 */
public record InverterSnapshot(
        Instant readAt,
        boolean modbus,
        boolean cloud,
        Integer batterySoc,
        Double batterySoh,
        Double batteryPower,
        Double batteryTemperature,
        Double pvPower,
        Double gridPower,
        Double loadPower,
        Double inverterPower,
        Double inverterTemperature,
        WorkMode workMode,
        Integer exportLimit,
        Boolean remoteControl,
        Integer deviceStatus,
        Double dailyYield,
        Double dailyExport,
        Double dailyImport,
        Double dailyCharged,
        Double dailyDischarged,
        String inverterSn
) {

    public static Builder builder(Instant readAt) {
        return new Builder(readAt);
    }

    public boolean isEmpty() {
        return !modbus && !cloud;
    }

    public static final class Builder {
        private final Instant readAt;
        private boolean modbus;
        private boolean cloud;
        private Integer batterySoc;
        private Double batterySoh;
        private Double batteryPower;
        private Double batteryTemperature;
        private Double pvPower;
        private Double gridPower;
        private Double loadPower;
        private Double inverterPower;
        private Double inverterTemperature;
        private WorkMode workMode;
        private Integer exportLimit;
        private Boolean remoteControl;
        private Integer deviceStatus;
        private Double dailyYield;
        private Double dailyExport;
        private Double dailyImport;
        private Double dailyCharged;
        private Double dailyDischarged;
        private String inverterSn;

        private Builder(Instant readAt) {
            this.readAt = readAt;
        }

        public Builder modbus(boolean v) { this.modbus = v; return this; }
        public Builder cloud(boolean v) { this.cloud = v; return this; }
        public Builder batterySoc(Integer v) { if (v != null) this.batterySoc = v; return this; }
        public Builder batterySoh(Double v) { if (v != null) this.batterySoh = v; return this; }
        public Builder batteryPower(Double v) { if (v != null) this.batteryPower = v; return this; }
        public Builder batteryTemperature(Double v) { if (v != null) this.batteryTemperature = v; return this; }
        public Builder pvPower(Double v) { if (v != null) this.pvPower = v; return this; }
        public Builder gridPower(Double v) { if (v != null) this.gridPower = v; return this; }
        public Builder loadPower(Double v) { if (v != null) this.loadPower = v; return this; }
        public Builder inverterPower(Double v) { if (v != null) this.inverterPower = v; return this; }
        public Builder inverterTemperature(Double v) { if (v != null) this.inverterTemperature = v; return this; }
        public Builder workMode(WorkMode v) { if (v != null) this.workMode = v; return this; }
        public Builder exportLimit(Integer v) { if (v != null) this.exportLimit = v; return this; }
        public Builder remoteControl(Boolean v) { if (v != null) this.remoteControl = v; return this; }
        public Builder deviceStatus(Integer v) { if (v != null) this.deviceStatus = v; return this; }
        public Builder dailyYield(Double v) { if (v != null) this.dailyYield = v; return this; }
        public Builder dailyExport(Double v) { if (v != null) this.dailyExport = v; return this; }
        public Builder dailyImport(Double v) { if (v != null) this.dailyImport = v; return this; }
        public Builder dailyCharged(Double v) { if (v != null) this.dailyCharged = v; return this; }
        public Builder dailyDischarged(Double v) { if (v != null) this.dailyDischarged = v; return this; }
        public Builder inverterSn(String v) { if (v != null) this.inverterSn = v; return this; }

        public boolean hasWorkMode() { return workMode != null; }
        public boolean hasBatterySoc() { return batterySoc != null; }
        public boolean hasRemoteControl() { return remoteControl != null; }
        public boolean hasLoadPower() { return loadPower != null; }
        public Double inverterPowerValue() { return inverterPower; }
        public Double gridPowerValue() { return gridPower; }

        public InverterSnapshot build() {
            return new InverterSnapshot(readAt, modbus, cloud, batterySoc, batterySoh, batteryPower, batteryTemperature,
                    pvPower, gridPower, loadPower, inverterPower, inverterTemperature, workMode, exportLimit,
                    remoteControl, deviceStatus, dailyYield, dailyExport, dailyImport, dailyCharged, dailyDischarged,
                    inverterSn);
        }
    }
}
