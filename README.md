# Solax Manager

Automation and dashboard for a Solax X3-Hybrid-G4 PV installation, running on a Raspberry Pi
next to the inverter. Spring Boot 4 backend, Angular 22 dashboard, SQLite.

It decides the inverter's work mode, sells the battery into the evening price peak, opens and
closes export to the grid by the spot price, records the inverter's statistics, and shows all of
it on a dashboard you can also control the inverter from.

## How it talks to the inverter

| | SolaX Cloud | Modbus TCP |
|---|---|---|
| Latency | commands queued, readings minutes old | instant |
| Persistent settings (work mode, export limit) | yes (export limit officially only NEO/EMS) | yes, counted against the write budget |
| Remote control (mode windows, selling, charging) | yes - ends on its own, writes no persistent register | fallback: persistent write (work mode / MANUAL), undone by this application |
| Reads | grid, load, daily energies, temperatures, SOH | battery, work mode, export limit, PV, remote control state |

Every write walks a configurable transport chain, **cloud first** by default
(`solax.control.*`). A command the cloud accepted is verified by reading the value back over
Modbus - reads cost no flash cycles - and only if it has not arrived within `verify-timeout` is it
written over Modbus. Nothing is written when the inverter already has the requested value.

Note that a persistent setting is an EEPROM write on the inverter whichever way it travels; the
cloud path keeps it off the Modbus write budget, but only remote control sessions avoid the
EEPROM entirely.

Selling and charging run as cloud remote control sessions with their own duration (or target
SOC), so the inverter returns to its work mode by itself even if this application dies. If the
cloud refuses or never delivers, the fallback is MANUAL force charge/discharge over Modbus; that
session is stored in the database and ended by the application - on time, at the target, at the
reserve, or right after a restart.

### Work mode windows

The persistent work mode is only the base the inverter falls back to. Whatever the automation
(or the dashboard's "mode for a while") wants for a limited time runs as a remote control window
with its own duration (at most 18 h, the cloud's limit is 65535 s), after which the inverter
returns to the persistent mode by itself:

| Work mode | Remote control mode (`solax.control.remote-modes`) |
|---|---|
| SELF_USE | self consume, charge or discharge (mode 6) |
| FEED_IN_PRIORITY | push power, zero mode (mode 5) - battery idle, surplus exported |
| BACKUP | self consume, charge only (mode 7) |

Mode 5 is the closest match for feed-in priority, not an exact one: the battery does not charge
from the surplus, and anything above the export limit (or the midday throttle) is curtailed.
Set the mapping to `PERSISTENT` to use a real persistent write instead.

If the cloud refuses a window, the mode is written persistently and the application writes the
previous one back when the window ends (also after a restart). Windows are not verified over
Modbus by default (`verify-mode-windows`), because register 0x100 of the G4 may not report modes
5-7. Selling and charging outrank automatic windows; a manual action replaces whatever runs.

## Modules

All values are in `backend/src/main/resources/application.yml`; each module can be switched off
there or from the dashboard (the switch survives restarts).

**Battery guard** (`automation.battery`, every hour at :05). Behind the season's schedule in
FEED_IN_PRIORITY it switches to SELF_USE; ahead of it in SELF_USE, with sun in the next 3 hours
(quality ≤ 2.2), it switches to FEED_IN_PRIORITY. Weekends and Czech public holidays add 15 % to
the self-use targets, every target is capped at 90 %, tolerance 2 %. Separate summer and winter
checkpoints; the summer period is `season.summer-from`/`summer-to`.

| | Summer | Winter (proposal) |
|---|---|---|
| Behind → SELF_USE | 13:00 50 %, 14:00 70 %, 15:00 90 % | 12:00 50 %, 13:00 70 %, 14:00 85 % |
| Ahead → FEED_IN_PRIORITY | 9:00 50 %, 10:00 70 % | 10:00 60 %, 11:00 75 % |

**Export limit** (`automation.export`, every quarter hour 6:00–21:00 and on every flip of the
supply switch). On the metered grid the limit closes to 20 W below 0.5 Kč/kWh and reopens to
3950 W only at ≥ 0.8 Kč/kWh for two quarter hours in a row (hysteresis, so a wobbling price does
not wear the flash). On the second supply the price does not matter - export there is paid
0.65 Kč/kWh. On a really sunny midday (12–14 h, quality ≤ 2.2) an open limit drops to 2000 W.

**Weather work mode** (`automation.weather`, every hour at :02). At the checkpoints it looks at
the coming production window: sunny and enough battery → FEED_IN_PRIORITY, otherwise SELF_USE.
Summer 7/9/11 h with 20/35/50 %, winter (proposal) 8/10/11 h with 35/50/65 %. In every other hour
it watches for a thunderstorm (quality > 10 → BACKUP, back once the next hour is below 8.5). BACKUP
set by hand is never touched.

**Selling** (`automation.selling`, planned at 16:00). Finds the most expensive quarter hour
16:00–24:00 (nothing below 8 Kč/kWh), grows it into a plateau (neighbours within 1.5 Kč and not
below the minimum), sizes the window by the battery (11.6 kWh, efficiency 0.92, 4600 W, down to
the 40 % reserve) and places it on the plateau. At the window's start the battery must have
50 % (not for manual windows); every discharge stops at the reserve. Nothing is sold into the
second supply, and a running sale stops when the switch flips to it.

## Monthly report

Taken over from SolaxStatistics. On the first day of a month at 9:00 (`report.cron`) the previous
month is put together from three sources:

- the ČEZ Distribuce portal (PND) - quarter-hour readings of the metered connection,
- the SolaX Cloud portal - the inverter's 5 minute history (the open API has none),
- spotovaelektrina.cz - the quarter-hour spot prices.

Both portals are read with Chrome through Selenium, so Chrome has to be installed (on a
Raspberry Pi `chromium` and `chromium-driver`, with `report.browser.binary/driver` pointing at
them; a server without a display needs `report.solax-portal.headless: true`). What the meter
counted went to and from the grid; whatever the inverter counted beyond it went to and from the
second supply. Export is paid the spot price minus the fee of its month
(`report.tariff.export-fees`), the grid costs `report.tariff.import-price`, the second supply
has its day and night prices and a monthly surcharge for taking more than was sent.

Everything is exported to `report.directory` (`<data-dir>/reports`), a folder per source and
year - the layout of SolaxStatistics, so its `data` folder can be copied in and its months show
up at once: the downloaded CSVs (a month is never downloaded twice), `summary_<month>.json`
with the totals, `detail_<month>.json` with the days and `summary_<month>.xlsx` with quarter
hours, hours, days, months and years. The workbook is mailed (`spring.mail.*`) to
`report.mail.recipients`, each in their template - `energy-report.html` (English) or
`energy-report-cs.html` (Czech). When a step fails, `report.mail.error-recipients` (by default
the first recipient) get an email saying which step and why, with a screenshot of the portal
page it stopped on. A report missed while the application was down is made after the next
start. `report.enabled` switches the schedule on - keep it on in one installation only.

## Safety limits

- At most 10 Modbus writes per 12 hours, counted in the database across restarts; running out
  stops the application.
- 5 failed Modbus requests in a row stop the application.
- One request at a time, at least 1 s apart; a connection idle for 30 s is re-opened before use,
  a request hitting a dead socket is retried once.
- `fail-fast`: an unreachable inverter at start-up stops the application; systemd restarts it.

## Dashboard

- **Overview** - where the power flows and the current values (always live); selling to the
  grid and buying from the grid (a planned charging window, optionally up to a target charge,
  with the cheapest window suggested); the work mode, persistent or for a while by remote
  control. The spot prices (bars by price level, selling and buying on a strip underneath) and
  the weather quality each have their own day picker; the work mode through the day, the planned
  actions and the activity share one. Everything is stored, so any day back to the first one
  recorded can be shown (raw samples are kept `stats.sample-retention`, 400 days by default).
- **Statistics** - daily energies and money (spot price at the moment of export, the second
  supply at its fixed price), today's power curve.
- **Reports** - the monthly reports: every month's totals (searchable by month or year,
  sortable), its days and best export days, the Excel file, and making a month again.
- **Automation** - how the inverter is driven, and each module with its values, schedules and
  rules as tables, today's plan and an on/off switch.

Light and dark theme (the switch in the top bar; the system's setting until one is picked).
The application has no login. `dashboard.allow-control: false` makes the dashboard read-only;
keep it off if the dashboard is reachable from outside the home network.

### On a phone

The dashboard is an installable web application (manifest, icons, service worker): open it in
the phone's browser and choose *Add to Home screen* (Android) or *Share -> Add to Home Screen*
(iOS); it then opens full screen with its own icon. The service worker caches only the
application itself, never `/api`, so the data are always current. Browsers allow the service
worker - and with it a proper install - only over HTTPS (or on `localhost`), so put the
application behind a reverse proxy with a certificate (nginx, Caddy, Tailscale) to install it;
over plain HTTP on the home network *Add to Home screen* still creates a shortcut.

## Running

Requirements: Java 21, Maven 3.9, Node 22 (only to build the dashboard).

```bash
mvn verify                          # backend + dashboard, tests included
java -jar backend/target/solax-manager.jar
```

The application always talks to the real installation; there is no simulation. Off a Raspberry
Pi there is no supply switch to read, and the supply is reported as `gpio.default-state` -
the metered grid, as if the second supply were disconnected. The tests run against simulated
stand-ins that live only in the test sources.

Tests from a PC on the home network - a database of its own in `data/live`, the automation
modules switched off until you switch them on in Automatizace:

```bash
java -jar backend/target/solax-manager.jar --spring.profiles.active=live
cd frontend && npm start            # optional: dashboard with live reload on :4200, API proxied to :8080
```

The credentials go into `config/application-live.yml` in the project root (ignored by git;
start the application from the project root so it is found). Stop the old application on the
Raspberry Pi first - two programs driving one inverter fight over it. `-Dskip.npm` skips the
Angular build for backend-only iterations.

### Raspberry Pi

See `deploy/solax-manager.service` and `deploy/solax-manager.env.example`. Data lives in
`data/solax-manager.db`, logs in `logs/` - one file per day, past months zipped into
`logs/archive/<yyyy-MM>.zip`.

## CI and deployment

`.github/workflows/ci-cd.yml` builds and tests every push to `master` and every pull request
(`mvn verify`, the dashboard included) and keeps the jar as an artifact. It does not deploy: the
Raspberry Pi is not reachable from GitHub's runners.

Deploy from a machine in the home network:

```
deploy/deploy.sh              # Linux, macOS, Git Bash
.\deploy\deploy.ps1            # Windows PowerShell
```

The script builds the jar (`--no-build` / `-NoBuild` takes the existing one, `--skip-tests` /
`-SkipTests` skips the tests), copies it with `deploy/remote-deploy.sh` to `<dir>/incoming/`
over SSH and runs it there: the jar is swapped in, the service restarted and
`/actuator/health` awaited; if the new version does not come up, the previous one is put back.
A service that is not enabled only gets the new jar.

Defaults: `root@raspberrypi:22`, directory `/srv/SolaxManager`, service `solax-manager`, key
`~/.ssh/solax_manager_deploy` and host keys `~/.ssh/solax_manager_known_hosts` when those files
exist. Override them with `DEPLOY_HOST`, `DEPLOY_USER`, `DEPLOY_PORT`, `DEPLOY_DIR`,
`DEPLOY_SERVICE`, `DEPLOY_KEY`, `DEPLOY_KNOWN_HOSTS` (or the PowerShell parameters).
An account other than root needs to restart the service without a password
(`/etc/sudoers.d/solax-manager-deploy`):
`pi ALL=(root) NOPASSWD: /usr/bin/systemctl restart solax-manager`

## Layout

```
backend/   Spring Boot application
  inverter/   modbus (TCP client, guards, registers), cloud, control
  automation/ battery, export, weather, selling, charging
  report/     the monthly report: portals, calculation, Excel, mail
  gpio/ prices/ weather/ stats/ season/ activity/ logging/ api/
frontend/  Angular dashboard (installable web application), packaged into the backend jar
deploy/    systemd unit, environment template, deployment scripts
.github/   CI workflow
```
