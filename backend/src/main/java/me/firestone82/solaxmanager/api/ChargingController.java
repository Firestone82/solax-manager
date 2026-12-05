package me.firestone82.solaxmanager.api;

import me.firestone82.solaxmanager.automation.charging.ChargingPlan;
import me.firestone82.solaxmanager.automation.charging.ChargingService;
import me.firestone82.solaxmanager.common.Origin;
import me.firestone82.solaxmanager.config.DashboardProperties;
import me.firestone82.solaxmanager.inverter.control.InverterService;
import me.firestone82.solaxmanager.inverter.control.RemoteControlService;
import me.firestone82.solaxmanager.operation.Operation;
import me.firestone82.solaxmanager.operation.Operations;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;

/** Buying from the grid: planned charging windows. */
@RestController
@RequestMapping("/api/charging")
public class ChargingController {

    private final ChargingService charging;
    private final DashboardProperties dashboard;
    private final InverterService inverter;
    private final Clock clock;
    private final RemoteControlService remote;
    private final Operations operations;
    private final ExecutorService controlExecutor;

    public ChargingController(ChargingService charging, DashboardProperties dashboard, InverterService inverter, Clock clock,
                              RemoteControlService remote, Operations operations, ExecutorService controlExecutor) {
        this.remote = remote;
        this.operations = operations;
        this.controlExecutor = controlExecutor;
        this.charging = charging;
        this.dashboard = dashboard;
        this.inverter = inverter;
        this.clock = clock;
    }

    /**
     * @param current the open window, else the day's newest one
     * @param plans   every window of the day
     */
    public record ChargingDto(LocalDate day, ChargingPlan current, List<ChargingPlan> plans, boolean cloudAvailable,
                              int defaultPower, int maxPower) {
    }

    @GetMapping
    public ChargingDto state(@RequestParam(required = false) LocalDate day) {
        LocalDate today = LocalDate.now(clock);
        LocalDate d = day == null ? today : day;
        List<ChargingPlan> plans = charging.forDay(d);
        ChargingPlan current = d.equals(today) ? charging.current().orElse(null)
                : plans.stream().reduce((a, b) -> b).orElse(null);
        return new ChargingDto(d, current, plans, inverter.isCloudEnabled(), charging.defaultPower(), charging.maxPower());
    }

    /**
     * Either {@code start} and {@code end}, or {@code startNow} with {@code durationMinutes}.
     *
     * @param targetSoc ends the window early once the battery has this much
     */
    public record ArmRequest(Instant start, Instant end, Boolean startNow, Integer durationMinutes, Integer power,
                             Integer targetSoc) {
    }

    @PostMapping("/arm")
    public ChargingPlan arm(@RequestBody ArmRequest request) {
        requireControl();
        if (Boolean.TRUE.equals(request.startNow())) {
            if (request.durationMinutes() == null || request.durationMinutes() <= 0) {
                throw new IllegalArgumentException("Zadej dobu nabíjení v minutách");
            }
            Instant now = clock.instant();
            return charging.arm(now, now.plus(Duration.ofMinutes(request.durationMinutes())), request.power(),
                    request.targetSoc(), Origin.MANUAL);
        }
        if (request.start() == null || request.end() == null) {
            throw new IllegalArgumentException("Zadej začátek a konec okna");
        }
        return charging.arm(request.start(), request.end(), request.power(), request.targetSoc(), Origin.MANUAL);
    }

    @DeleteMapping("/arm")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ControlController.Accepted cancel() {
        requireControl();
        Operation operation = operations.submit(controlExecutor, "Zrušení nákupu", "Ruším plán nákupu", op -> {
            boolean running = charging.current().map(p -> p.state() == ChargingPlan.State.RUNNING).orElse(false);
            Optional<ChargingPlan> cancelled = charging.cancel(Origin.MANUAL);
            if (cancelled.isEmpty()) {
                return new Operations.Outcome(true, "žádný nákup nebyl naplánovaný");
            }
            if (running && remote.active().isPresent()) {
                return new Operations.Outcome(false, "nabíjení se nepodařilo ukončit - podrobnosti v aktivitě");
            }
            return new Operations.Outcome(true, running ? "nákup zrušen a nabíjení ukončeno" : "plán nákupu zrušen");
        });
        return new ControlController.Accepted(true, "Ruším nákup", operation.id());
    }

    /** The cheapest window still ahead that charges the battery to {@code targetSoc}. */
    @GetMapping("/suggest")
    public Optional<ChargingService.Suggestion> suggest(@RequestParam int targetSoc, @RequestParam(required = false) Integer power) {
        if (targetSoc < 10 || targetSoc > 100) {
            throw new IllegalArgumentException("Cílové nabití musí být 10–100 %");
        }
        return charging.suggest(targetSoc, power);
    }

    private void requireControl() {
        if (!dashboard.allowControl()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Ovládání z nástěnky je vypnuté (dashboard.allow-control)");
        }
    }
}
