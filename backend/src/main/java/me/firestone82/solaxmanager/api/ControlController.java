package me.firestone82.solaxmanager.api;

import me.firestone82.solaxmanager.operation.Operation;
import me.firestone82.solaxmanager.operation.Operations;
import me.firestone82.solaxmanager.activity.ActionLog;
import me.firestone82.solaxmanager.activity.ActionType;
import me.firestone82.solaxmanager.automation.core.AutomationModule;
import me.firestone82.solaxmanager.automation.core.ModuleStateService;
import me.firestone82.solaxmanager.automation.selling.SellingModule;
import me.firestone82.solaxmanager.automation.selling.SellingPlan;
import me.firestone82.solaxmanager.common.IntegrationMode;
import me.firestone82.solaxmanager.common.Origin;
import me.firestone82.solaxmanager.inverter.cloud.SolaxCloudProperties;
import me.firestone82.solaxmanager.inverter.modbus.ModbusProperties;
import me.firestone82.solaxmanager.config.DashboardProperties;
import me.firestone82.solaxmanager.gpio.SupplyState;
import me.firestone82.solaxmanager.inverter.control.ControlProperties;
import me.firestone82.solaxmanager.inverter.control.ControlResult;
import me.firestone82.solaxmanager.inverter.control.ModeService;
import me.firestone82.solaxmanager.inverter.modbus.WriteBudget;
import me.firestone82.solaxmanager.inverter.control.InverterService;
import me.firestone82.solaxmanager.inverter.control.RemoteControlService;
import me.firestone82.solaxmanager.inverter.model.WorkMode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;

/**
 * Manual control from the dashboard. Inverter commands run in the background - a cloud
 * command is verified for up to a minute and a half - and their outcome lands in the activity
 * history.
 */
@RestController
@RequestMapping("/api")
public class ControlController {

    private final DashboardProperties dashboard;
    private final InverterService inverter;
    private final RemoteControlService remote;
    private final SellingModule selling;
    private final me.firestone82.solaxmanager.automation.charging.ChargingService charging;
    private final ModuleStateService moduleState;
    private final List<AutomationModule> modules;
    private final ActionLog actions;
    private final ExecutorService controlExecutor;
    private final ModeService modes;
    private final Operations operations;
    private final WriteBudget budget;
    private final ControlProperties controlProperties;
    private final ModbusProperties modbusProperties;
    private final SolaxCloudProperties cloudProperties;
    private final Clock clock;
    private final int maxChargePower;

    public ControlController(DashboardProperties dashboard, InverterService inverter, RemoteControlService remote,
                             SellingModule selling, me.firestone82.solaxmanager.automation.charging.ChargingService charging,
                             ModuleStateService moduleState, List<AutomationModule> modules,
                             ActionLog actions, ExecutorService controlExecutor,
                             ModbusProperties modbusProperties,
                             SolaxCloudProperties cloudProperties, ModeService modes, WriteBudget budget,
                             ControlProperties controlProperties, Clock clock, Operations operations,
                             @Value("${automation.charging.max-power}") int maxChargePower) {
        this.operations = operations;
        this.dashboard = dashboard;
        this.inverter = inverter;
        this.remote = remote;
        this.selling = selling;
        this.charging = charging;
        this.moduleState = moduleState;
        this.modules = modules;
        this.actions = actions;
        this.controlExecutor = controlExecutor;
        this.modbusProperties = modbusProperties;
        this.cloudProperties = cloudProperties;
        this.modes = modes;
        this.budget = budget;
        this.controlProperties = controlProperties;
        this.clock = clock;
        this.maxChargePower = maxChargePower;
    }

    /** @param operationId what to follow at {@code /api/operations/{id}} while it runs */
    public record Accepted(boolean accepted, String message, String operationId) {
    }

    private void requireControl() {
        if (!dashboard.allowControl()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Ovládání z nástěnky je vypnuté (dashboard.allow-control)");
        }
    }

    // ------------------------------------------------------------------ inverter

    public record WorkModeRequest(WorkMode mode) {
    }

    @PostMapping("/control/work-mode")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Accepted workMode(@RequestBody WorkModeRequest request) {
        requireControl();
        if (request.mode() == null || request.mode() == WorkMode.MANUAL) {
            throw new IllegalArgumentException("Režim musí být SELF_USE, FEED_IN_PRIORITY nebo BACKUP");
        }

        String title = "Trvalý režim → " + Labels.mode(request.mode());
        Operation operation = operations.submit(controlExecutor, title, "Zjišťuji, co na střídači běží", op -> {
            // A running mode window would keep overriding the new mode until it ends.
            ControlResult window = modes.endWindow(Origin.MANUAL, "ručně nastaven trvalý režim");
            ControlResult result = inverter.setWorkMode(request.mode(), Origin.MANUAL);
            String detail = result.message() + (window.changed() ? "; běžící okno režimu ukončeno" : "");
            actions.record(Origin.MANUAL, ActionType.MODE_CHANGE, title, detail, result.ok(), result.changed() || window.changed());
            return new Operations.Outcome(result.ok(), detail);
        });

        return new Accepted(true, "Nastavuji trvalý režim " + Labels.mode(request.mode()), operation.id());
    }

    /**
     * A work mode for a while, by remote control: the inverter returns to its persistent mode
     * on its own when the time is up.
     *
     * @param durationMinutes how long; {@code null} = until midnight
     */
    public record ModeWindowRequest(WorkMode mode, Integer durationMinutes) {
    }

    @PostMapping("/control/mode-window")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Accepted modeWindow(@RequestBody ModeWindowRequest request) {
        requireControl();
        if (request.mode() == null || request.mode() == WorkMode.MANUAL) {
            throw new IllegalArgumentException("Režim musí být SELF_USE, FEED_IN_PRIORITY nebo BACKUP");
        }
        if (request.durationMinutes() != null && (request.durationMinutes() < 5 || request.durationMinutes() > 18 * 60)) {
            throw new IllegalArgumentException("Doba musí být 5 min až 18 h");
        }

        Instant until = request.durationMinutes() == null ? null : clock.instant().plus(Duration.ofMinutes(request.durationMinutes()));
        String forHow = request.durationMinutes() == null ? "do půlnoci" : "na " + request.durationMinutes() + " min";

        String title = request.mode().label() + " " + forHow;
        Operation operation = operations.submit(controlExecutor, title, "Zjišťuji, co na střídači běží", op -> {
            ControlResult result = modes.apply(request.mode(), until, Origin.MANUAL, true);
            actions.record(Origin.MANUAL, ActionType.MODE_CHANGE, title, result.message(), result.ok(), result.changed());
            return new Operations.Outcome(result.ok(), result.message());
        });

        return new Accepted(true, title + " dálkovým řízením", operation.id());
    }

    /**
     * @param durationMinutes charge for this long, or
     * @param targetSoc       charge until the battery reaches this (the inverter ends it)
     */
    public record ChargeRequest(Integer power, Integer durationMinutes, Integer targetSoc) {
    }

    @PostMapping("/control/charge")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Accepted charge(@RequestBody ChargeRequest request) {
        requireControl();

        int power = request.power() == null ? 0 : request.power();
        if (power <= 0 || power > maxChargePower) {
            throw new IllegalArgumentException("Výkon musí být 1–" + maxChargePower + " W");
        }

        RemoteControlService.Request remoteRequest;
        String description;

        if (request.targetSoc() != null) {
            if (request.targetSoc() < 10 || request.targetSoc() > 100) {
                throw new IllegalArgumentException("Cílové nabití musí být 10–100 %");
            }
            remoteRequest = RemoteControlService.Request.chargeTo(request.targetSoc(), power);
            description = "do " + request.targetSoc() + " % výkonem " + power + " W";
        } else if (request.durationMinutes() != null && request.durationMinutes() > 0 && request.durationMinutes() <= 12 * 60) {
            remoteRequest = RemoteControlService.Request.charge(power, Duration.ofMinutes(request.durationMinutes()));
            description = "na " + request.durationMinutes() + " min výkonem " + power + " W";
        } else {
            throw new IllegalArgumentException("Zadej dobu (1–720 min) nebo cílové nabití");
        }

        Operation operation = operations.submit(controlExecutor, "Nabíjení ze sítě " + description, "Zjišťuji, co na střídači běží", op -> {
            RemoteControlService.StartResult started = remote.start(remoteRequest, Origin.MANUAL);
            actions.record(Origin.MANUAL, ActionType.CHARGE, "Nabíjení ze sítě " + description,
                    started.result().message(), started.result().ok(), true);
            return new Operations.Outcome(started.result().ok(), started.result().message());
        });

        return new Accepted(true, "Spouštím nabíjení " + description, operation.id());
    }

    @PostMapping("/control/remote-control/exit")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Accepted exitRemoteControl() {
        requireControl();

        Operation operation = operations.submit(controlExecutor, "Ukončení dálkového řízení", "Zjišťuji, co na střídači běží", op -> {
            boolean sellingRunning = selling.current().map(p -> p.state() == SellingPlan.State.RUNNING).orElse(false);
            if (sellingRunning) {
                // Through the selling module, so the plan and the history stay in step.
                selling.cancel(Origin.MANUAL);
                return remoteOutcome("prodej ukončen");
            }
            boolean chargingRunning = charging.current()
                    .map(p -> p.state() == me.firestone82.solaxmanager.automation.charging.ChargingPlan.State.RUNNING)
                    .orElse(false);
            if (chargingRunning) {
                charging.cancel(Origin.MANUAL);
                return remoteOutcome("nákup ukončen");
            }

            ControlResult result = remote.exit(Origin.MANUAL, "ukončeno ručně");
            actions.record(Origin.MANUAL, ActionType.REMOTE_CONTROL, "Ukončení dálkového řízení",
                    result.message(), result.ok(), result.changed());
            return new Operations.Outcome(result.ok(), result.message());
        });

        return new Accepted(true, "Ukončuji dálkové řízení", operation.id());
    }

    /** After a cancel that ended a session: did it really end? */
    private Operations.Outcome remoteOutcome(String done) {
        return remote.active().isPresent()
                ? new Operations.Outcome(false, "dálkové řízení se nepodařilo ukončit - podrobnosti v aktivitě")
                : new Operations.Outcome(true, done);
    }

    // ------------------------------------------------------------------ selling

    /** @param reserve the charge every sale stops at, at the latest */
    public record SellingDto(SellingPlan current, List<SellingPlan> today, boolean enabled, Instant nextPlanning,
                             boolean cloudAvailable, int dischargePower, int reserve) {
    }

    @GetMapping("/selling")
    public SellingDto sellingState(@org.springframework.web.bind.annotation.RequestParam(required = false) java.time.LocalDate day) {
        java.time.LocalDate today = java.time.LocalDate.now(clock);
        java.time.LocalDate d = day == null ? today : day;
        List<SellingPlan> plans = selling.forDay(d);
        SellingPlan current = d.equals(today) ? selling.current().orElse(null) : plans.stream().reduce((a, b) -> b).orElse(null);
        return new SellingDto(current, plans, selling.isEnabled(), selling.nextPlanning(), inverter.isCloudEnabled(),
                selling.dischargePower(), selling.reserve());
    }

    /**
     * Either {@code start} and {@code end}, or {@code startNow} with {@code durationMinutes}.
     */
    /** @param stopSoc stop selling at this charge, %; empty = at the reserve */
    public record ArmRequest(Instant start, Instant end, Boolean startNow, Integer durationMinutes, Integer power,
                             Integer stopSoc) {
    }

    @PostMapping("/selling/arm")
    public SellingPlan arm(@RequestBody ArmRequest request) {
        requireControl();

        if (Boolean.TRUE.equals(request.startNow())) {
            if (request.durationMinutes() == null || request.durationMinutes() <= 0) {
                throw new IllegalArgumentException("Zadej dobu prodeje v minutách");
            }
            Instant now = clock.instant();
            return selling.armManual(now, now.plus(Duration.ofMinutes(request.durationMinutes())), request.power(),
                    request.stopSoc());
        }

        if (request.start() == null || request.end() == null) {
            throw new IllegalArgumentException("Zadej začátek a konec okna");
        }

        return selling.armManual(request.start(), request.end(), request.power(), request.stopSoc());
    }

    @DeleteMapping("/selling/arm")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Accepted cancel() {
        requireControl();
        Operation operation = operations.submit(controlExecutor, "Zrušení prodeje", "Ruším plán prodeje", op -> {
            boolean running = selling.current().map(p -> p.state() == SellingPlan.State.RUNNING).orElse(false);
            Optional<SellingPlan> cancelled = selling.cancel(Origin.MANUAL);
            if (cancelled.isEmpty()) {
                return new Operations.Outcome(true, "žádný prodej nebyl naplánovaný");
            }
            return running ? remoteOutcome("prodej zrušen a ukončen") : new Operations.Outcome(true, "plán prodeje zrušen");
        });
        return new Accepted(true, "Ruším prodej", operation.id());
    }

    @PostMapping("/selling/replan")
    public SellingPlan replan() {
        requireControl();
        return selling.planToday(true);
    }

    // ------------------------------------------------------------------ modules

    public record PlannedDto(Instant at, Instant until, String title, String detail) {
    }

    public record ModuleDto(String id, String name, String description, boolean enabled,
                            List<AutomationModule.Fact> facts, List<AutomationModule.Table> tables,
                            List<PlannedDto> today) {
    }

    private ModuleDto dto(AutomationModule m) {
        List<PlannedDto> today = m.plannedActions(java.time.LocalDate.now(clock)).stream()
                .map(a -> new PlannedDto(a.at(), a.until(), a.title(), a.detail()))
                .toList();
        return new ModuleDto(m.id(), m.name(), m.description(), m.isEnabled(), m.facts(), m.tables(), today);
    }

    @GetMapping("/modules")
    public List<ModuleDto> modules() {
        return modules.stream().map(this::dto).toList();
    }

    public record ControlInfoDto(List<AutomationModule.Fact> facts, List<AutomationModule.Table> tables) {
    }

    /** How the inverter is driven: transports, remote control modes, safety limits. */
    @GetMapping("/control/info")
    public ControlInfoDto controlInfo() {
        List<AutomationModule.Fact> facts = List.of(
                new AutomationModule.Fact("SolaX Cloud", inverter.isCloudEnabled() ? "připojen" : "nedostupný"),
                new AutomationModule.Fact("Modbus", inverter.isModbusAvailable()
                        ? modbusProperties.host() + ":" + modbusProperties.port() : "nedostupný"),
                new AutomationModule.Fact("Zápisy přes Modbus", budget.used() + " z " + budget.limit() + " za "
                        + modbusProperties.writeWindow().toHours() + " h"),
                new AutomationModule.Fact("Chyby za sebou", "nejvýš " + modbusProperties.maxConsecutiveFailures()),
                new AutomationModule.Fact("Ověření cloudu", "čtením přes Modbus do " + controlProperties.verifyTimeout().toSeconds() + " s"),
                new AutomationModule.Fact("Nejdelší okno", controlProperties.maxWindow().toHours() + " h"));

        List<List<String>> modes = java.util.Arrays.stream(WorkMode.values())
                .filter(mode -> mode != WorkMode.MANUAL)
                .map(mode -> List.of(mode.label(), strategyLabel(controlProperties.strategyFor(mode))))
                .toList();

        List<List<String>> chains = List.of(
                List.of("Okno režimu, prodej, nabíjení", chain(controlProperties.remoteControl()),
                        "trvalý zápis (MANUAL / režim), aplikace ho po skončení vrátí"),
                List.of("Trvalý režim", chain(controlProperties.workMode()), "–"),
                List.of("Limit dodávky", chain(controlProperties.exportLimit()), "–"));

        return new ControlInfoDto(facts, List.of(
                new AutomationModule.Table("Režim na dobu", List.of("Režim", "Jak se nastaví"), modes,
                        "Po uplynutí okna se střídač sám vrátí do trvalého režimu – nic se nezapisuje do jeho nastavení."),
                AutomationModule.Table.of("Cesty příkazů", List.of("Příkaz", "Pořadí", "Záloha"), chains)));
    }

    private static String strategyLabel(ControlProperties.RemoteModeStrategy strategy) {
        return switch (strategy) {
            case SELF_CONSUME -> "dálkové řízení – vlastní spotřeba (režim 6)";
            case SELF_CONSUME_CHARGE_ONLY -> "dálkové řízení – jen nabíjení z FV (režim 7)";
            case PUSH_POWER_ZERO -> "dálkové řízení – baterie stojí, přebytek do sítě (režim 5)";
            case PERSISTENT -> "trvalý zápis režimu, po okně návrat";
        };
    }

    private static String chain(List<me.firestone82.solaxmanager.inverter.model.Transport> transports) {
        return String.join(" → ", transports.stream().map(t -> t == me.firestone82.solaxmanager.inverter.model.Transport.CLOUD ? "cloud" : "Modbus").toList());
    }

    public record ToggleRequest(boolean enabled) {
    }

    @PostMapping("/modules/{id}/enabled")
    public ModuleDto toggle(@PathVariable String id, @RequestBody ToggleRequest request) {
        requireControl();
        AutomationModule module = modules.stream().filter(m -> m.id().equals(id)).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Neznámý modul " + id));

        moduleState.setEnabled(id, request.enabled());
        actions.changed(Origin.MANUAL, ActionType.MODULE_TOGGLE,
                "Modul " + module.name() + (request.enabled() ? " zapnut" : " vypnut"), "z nástěnky");
        return dto(module);
    }
}
