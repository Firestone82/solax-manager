package me.firestone82.solaxmanager.report;

import me.firestone82.solaxmanager.report.model.InverterEntry;
import me.firestone82.solaxmanager.report.model.MeterEntry;
import me.firestone82.solaxmanager.report.model.SpotPrice;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The report directory: a folder per source ({@code cez}, {@code solax}, {@code ote}) and one
 * for the exported summaries ({@code summary}), each split into years - e.g.
 * {@code summary/2026/summary_2026-11.xlsx}. The layout and the CSV columns are those of
 * SolaxStatistics, so its data folder can be copied in as it is.
 */
@Component
public class ReportFiles {

    private static final Logger log = LoggerFactory.getLogger(ReportFiles.class);

    private static final DateTimeFormatter CSV_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final Pattern MONTH_FILE = Pattern.compile(".+_(\\d{4})-\\d{2}\\.\\w+");
    private static final Pattern SUMMARY_FILE = Pattern.compile("summary_(\\d{4}-\\d{2})\\.json");

    private final Path root;

    public ReportFiles(ReportProperties properties) {
        this.root = Path.of(properties.directory());
        for (String source : List.of("cez", "solax", "ote", "summary")) {
            moveMonthFilesToYearFolders(root.resolve(source));
        }
    }

    public Path root() {
        return root;
    }

    public Path meterCsv(YearMonth month) {
        return monthFile("cez", month, "electricity_%s.csv");
    }

    public Path inverterCsv(YearMonth month) {
        return monthFile("solax", month, "consumption_%s.csv");
    }

    public Path pricesCsv(YearMonth month) {
        return monthFile("ote", month, "prices_%s.csv");
    }

    /** The month's total - the file older summaries were kept in too. */
    public Path summaryJson(YearMonth month) {
        return monthFile("summary", month, "summary_%s.json");
    }

    public Path summaryExcel(YearMonth month) {
        return monthFile("summary", month, "summary_%s.xlsx");
    }

    /** The month's days and best export days, for the web. */
    public Path detailJson(YearMonth month) {
        return monthFile("summary", month, "detail_%s.json");
    }

    public Path errorsDir() {
        return root.resolve("errors");
    }

    /** Every month with an exported summary, oldest first. */
    public List<YearMonth> summaryMonths() {
        Path summary = root.resolve("summary");
        if (!Files.isDirectory(summary)) return List.of();
        TreeSet<YearMonth> months = new TreeSet<>();
        try (Stream<Path> files = Files.walk(summary, 2)) {
            files.forEach(file -> {
                Matcher m = SUMMARY_FILE.matcher(file.getFileName().toString());
                if (m.matches()) months.add(YearMonth.parse(m.group(1)));
            });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return new ArrayList<>(months);
    }

    private Path monthFile(String source, YearMonth month, String pattern) {
        return root.resolve(source).resolve(String.valueOf(month.getYear())).resolve(pattern.formatted(month));
    }

    // ---------------------------------------------------------------- CSV caches

    public Optional<List<MeterEntry>> readMeter(YearMonth month) {
        return read(meterCsv(month), new String[]{"dateTime", "importMWh", "exportMWh"},
                v -> new MeterEntry(time(v[0]), number(v[1]), number(v[2])));
    }

    public void writeMeter(YearMonth month, List<MeterEntry> rows) {
        write(meterCsv(month), "dateTime,importMWh,exportMWh", rows,
                r -> List.of(CSV_TIME.format(r.dateTime()), String.valueOf(r.importMWh()), String.valueOf(r.exportMWh())));
    }

    public Optional<List<InverterEntry>> readInverter(YearMonth month) {
        return read(inverterCsv(month), new String[]{"dateTime", "yieldMWh", "exportMWh", "consumptionMWh", "importMWh"},
                v -> new InverterEntry(time(v[0]), number(v[1]), number(v[2]), number(v[3]), number(v[4])));
    }

    public void writeInverter(YearMonth month, List<InverterEntry> rows) {
        write(inverterCsv(month), "dateTime,yieldMWh,exportMWh,consumptionMWh,importMWh", rows,
                r -> List.of(CSV_TIME.format(r.dateTime()), String.valueOf(r.yieldMWh()), String.valueOf(r.exportMWh()),
                        String.valueOf(r.consumptionMWh()), String.valueOf(r.importMWh())));
    }

    public Optional<List<SpotPrice>> readPrices(YearMonth month) {
        return read(pricesCsv(month), new String[]{"dateTime", "czkPriceMWh", "eurPriceMWh"},
                v -> new SpotPrice(time(v[0]), number(v[1]), number(v[2])));
    }

    public void writePrices(YearMonth month, List<SpotPrice> rows) {
        write(pricesCsv(month), "dateTime,czkPriceMWh,eurPriceMWh", rows,
                r -> List.of(CSV_TIME.format(r.dateTime()), String.valueOf(r.czkPriceMWh()), String.valueOf(r.eurPriceMWh())));
    }

    /** Reads a cache by its header names; empty when there is none or it cannot be read. */
    private <T> Optional<List<T>> read(Path file, String[] columns, Function<String[], T> mapper) {
        if (!Files.isRegularFile(file)) return Optional.empty();
        try {
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            if (lines.isEmpty()) return Optional.empty();
            List<String> header = Arrays.stream(lines.getFirst().split(",")).map(String::trim).toList();
            int[] index = Arrays.stream(columns).mapToInt(header::indexOf).toArray();
            if (Arrays.stream(index).anyMatch(i -> i < 0)) {
                log.warn("Report | {} lacks some of the columns {}", file, Arrays.toString(columns));
                return Optional.empty();
            }
            List<T> rows = new ArrayList<>(lines.size());
            for (String line : lines.subList(1, lines.size())) {
                if (line.isBlank()) continue;
                String[] cells = line.split(",", -1);
                String[] values = new String[index.length];
                for (int i = 0; i < index.length; i++) values[i] = cells[index[i]].trim();
                rows.add(mapper.apply(values));
            }
            return Optional.of(rows);
        } catch (Exception e) {
            log.warn("Report | cannot read {}: {}", file, e.getMessage());
            return Optional.empty();
        }
    }

    private <T> void write(Path file, String header, List<T> rows, Function<T, List<String>> cells) {
        if (rows.isEmpty()) return;
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            try (BufferedWriter writer = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
                writer.write(header);
                writer.write("\r\n");
                for (T row : rows) {
                    writer.write(String.join(",", cells.apply(row)));
                    writer.write("\r\n");
                }
            }
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException("Nelze zapsat " + file, e);
        }
    }

    private static LocalDateTime time(String text) {
        return LocalDateTime.parse(text, CSV_TIME);
    }

    private static double number(String text) {
        return Double.parseDouble(text.replace(',', '.'));
    }

    /** Older versions kept the monthly files directly in the source folder; they go into their year's folder. */
    private static void moveMonthFilesToYearFolders(Path dir) {
        if (!Files.isDirectory(dir)) return;
        try (Stream<Path> files = Files.list(dir)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                Matcher m = MONTH_FILE.matcher(file.getFileName().toString());
                if (!m.matches()) continue;
                Path target = dir.resolve(m.group(1)).resolve(file.getFileName());
                if (Files.exists(target)) continue;
                Files.createDirectories(target.getParent());
                Files.move(file, target);
                log.info("Report | moved {} into its year folder", file);
            }
        } catch (IOException e) {
            log.warn("Report | cannot tidy {}: {}", dir, e.getMessage());
        }
    }
}
