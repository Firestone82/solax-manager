# Solax Manager

Automation and dashboard for a Solax X3-Hybrid-G4 PV installation, running on a Raspberry Pi
next to the inverter. Spring Boot 4, Angular 22, SQLite.

It sets the inverter's work mode, sells the battery into the evening price peak, opens and
closes grid export by the spot price, makes the monthly energy report and shows it all on a
dashboard you can also control the inverter from.

## Inverter control

Writes go **cloud first** (SolaX Cloud), are verified by reading back over Modbus TCP, and only
fall back to a Modbus write if the value has not arrived in time (`solax.control.*`). Nothing is
written when the inverter already has the value. Time-limited modes, selling and charging run
as cloud remote control sessions that end on their own even if the application dies; the
Modbus fallback is stored in the database and undone by the application.

Safety limits: at most 10 Modbus writes per 12 h (counted across restarts), 5 failed requests
in a row or an unreachable inverter at start-up stop the application; systemd restarts it.

## Modules

Each can be switched off in `application.yml` or on the dashboard, where its rules and values
are shown.

- **Battery guard** - SELF_USE when the battery is behind the season's schedule,
  FEED_IN_PRIORITY when ahead and sun is coming.
- **Export limit** - closes export below 0.5 Kč/kWh, reopens at ≥ 0.8 Kč/kWh (hysteresis);
  ignores the price on the second supply, where it also throttles on sunny middays.
- **Weather work mode** - picks the mode for the coming production window, BACKUP before a
  thunderstorm.
- **Selling** - sells the battery in the most expensive evening window (16-24 h, peak ≥ 10 Kč/kWh)
  down to the reserve. On the metered supply it can also sell in the morning: when the 6-10 h peak
  reaches 12 Kč/kWh, the battery is charged from the grid 1-5 h and sold into that peak.

## Monthly report

On the 1st of each month at 9:00 (`report.cron`) the previous month is built from the ČEZ
Distribuce portal (meter readings), the SolaX Cloud portal (inverter history, both via
Selenium + Chrome) and the OTE spot prices. The CSVs, JSON summaries and an Excel workbook go to
`report.directory` (the SolaxStatistics layout, so its `data` folder can be copied in) and the
workbook is mailed to `report.mail.recipients`. A failed step mails an error with a screenshot.
An address the mail server could not be reached for is tried `report.mail.attempts` times, with
`report.mail.retry-delay` between them. The Reports page shows who did not get a run's report and
sends it to them again, and mails any finished month to one recipient or to another address.
Enable `report.enabled` in one installation only.

The historical second-supply tariff is configured in `report.tariff.second`. Each entry in
`report.tariff.second-periods` applies from its `from` month until the next entry.
With `net-metering: false`, the report sums all quarter-hour import costs and export revenue
without netting or adding a surcharge. The Yearly sheet sums the settled monthly amounts.

## Dashboard

Overview (live power flow, prices, weather, plan, manual selling/charging and modes),
Statistics, Reports (by year, month and day, searchable, Excel download, rerun, mailing) and
Automation. Light and dark theme, installable on a phone (needs HTTPS). There is no login -
set `dashboard.allow-control: false` if it is reachable from outside the home network.

Statistics also watches the battery (`stats.checks`): its SOC is compared with the energy that
went in or out of it, so cells out of balance show up as the SOC jumping near full or empty and as
charges that move it more or less than they should. A battery standing idle in self-use while the
surplus is exported or the house imports, and its temperature, are checked too. The capacity the
day's charging implied is charted against the nominal one; new findings are counted on the tab.

## Running

Requires Java 21 and Node 22 (for the dashboard build).

```bash
./mvnw verify                                # build, tests included
java -jar backend/target/solax-manager.jar   # always talks to the real inverter
```

For testing from a PC on the home network use `--spring.profiles.active=live` (own database in
`data/live`, automation off until enabled) with credentials in `config/application-live.yml`
(git-ignored). Stop the Raspberry Pi instance first - two programs must not drive one inverter.
`cd frontend && npm start` serves the dashboard with live reload on :4200.

## CI and deployment

GitHub Actions builds and tests every push to `master` and every pull request. Deployment runs
from the home network, because the Raspberry Pi is not reachable from GitHub:

```
deploy/deploy.sh          # Linux, macOS, Git Bash
.\deploy\deploy.ps1       # Windows
```

It builds the jar, uploads it over SSH and runs `deploy/remote-deploy.sh`, which swaps the jar,
restarts the service, waits for `/actuator/health` and rolls back on failure. Defaults:
`root@raspberrypi`, `/srv/SolaxManager`, service `solax-manager`, key
`~/.ssh/solax_manager_deploy`; override with `DEPLOY_*` variables. Options `--no-build`,
`--skip-tests`. The systemd unit is in `deploy/`.

## Layout

```
backend/   Spring Boot: inverter/, automation/, report/, prices/, weather/, stats/, api/ …
frontend/  Angular dashboard, packaged into the jar
deploy/    systemd unit, deployment scripts
```

## License

[MIT](LICENSE). Not made by, affiliated with or endorsed by SolaX Power. It controls a real inverter; use it at your own
risk.
