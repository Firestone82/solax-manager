package me.firestone82.solaxmanager.report.excel;

import me.firestone82.solaxmanager.report.ReportProperties;
import me.firestone82.solaxmanager.report.model.MonthSummary;
import me.firestone82.solaxmanager.report.model.SummaryRow;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Color;
import org.apache.poi.ss.usermodel.ColorScaleFormatting;
import org.apache.poi.ss.usermodel.ConditionalFormattingRule;
import org.apache.poi.ss.usermodel.ConditionalFormattingThreshold;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.SheetConditionalFormatting;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The month as an Excel workbook: quarter hours, hours, days, every month so far and the years,
 * the columns and colour scales of SolaxStatistics.
 */
public class SummaryExcelExporter {

    private static final String[] HEADERS = {
            "Date", "Yield", "Consumption", "OTE Export Price", "",
            "Import (Grid)", "Import (Self)", "Total Import", "Import Cost (Grid)", "Import Cost (Self)", "Total Import Cost", "",
            "Export (Grid)", "Export (Self)", "Total Export", "Export Revenue (Grid)", "Export Revenue (Self)", "Total Export Revenue", "",
            "Self consumption", "Savings", "Self-use Rate", "",
            "Profit/Loss"
    };
    private static final String KWH = "#,###0.000 \"kWh\"";
    private static final String CZK = "#,###0.000 \"CZK\"";

    private final ReportProperties.Second second;
    // XSSF allows 64000 styles per workbook and a month of quarter hours has ~70000 styled cells,
    // so each (base style, format) clone is made once and shared
    private final Map<String, CellStyle> styles = new HashMap<>();

    public SummaryExcelExporter(ReportProperties.Second second) {
        this.second = second;
    }

    /**
     * @param earlierMonths totals of the months before, newest first
     */
    public void export(MonthSummary summary, List<SummaryRow> earlierMonths, Path file) throws IOException {
        List<SummaryRow> months = new ArrayList<>(earlierMonths);
        months.addFirst(summary.total());
        List<SummaryRow> years = new ArrayList<>(MonthSummary.settle(SummaryRow.aggregate(months, SummaryRow.Granularity.YEAR), second, true));
        java.util.Collections.reverse(years);

        styles.clear();
        try (Workbook workbook = new XSSFWorkbook()) {
            CellStyle header = headerStyle(workbook);
            writeSheet(workbook, "Quarterly", summary.quarterHourly(), header, "yyyy-mm-dd hh:mm");
            writeSheet(workbook, "Hourly", summary.hourly(), header, "yyyy-mm-dd hh:mm");
            writeSheet(workbook, "Daily", summary.daily(), header, "yyyy-mm-dd");
            writeSheet(workbook, "Monthly", months, header, "yyyy-mm");
            writeSheet(workbook, "Yearly", years, header, "yyyy");

            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            try (OutputStream out = Files.newOutputStream(tmp)) {
                workbook.write(out);
            }
            Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static CellStyle headerStyle(Workbook workbook) {
        CellStyle style = workbook.createCellStyle();
        Font font = workbook.createFont();
        font.setBold(true);
        style.setFont(font);
        style.setBorderBottom(BorderStyle.MEDIUM);
        style.setBorderLeft(BorderStyle.MEDIUM);
        style.setBorderTop(BorderStyle.MEDIUM);
        style.setBorderRight(BorderStyle.MEDIUM);
        style.setAlignment(HorizontalAlignment.CENTER);
        return style;
    }

    private void writeSheet(Workbook workbook, String name, List<SummaryRow> rows, CellStyle header, String dateFormat) {
        Sheet sheet = workbook.createSheet(name);
        sheet.createFreezePane(0, 1);

        Row head = sheet.createRow(0);
        for (int i = 0; i < HEADERS.length; i++) {
            head.createCell(i).setCellValue(HEADERS[i]);
            head.getCell(i).setCellStyle(header);
        }

        CellStyle light = workbook.createCellStyle();
        light.setBorderRight(BorderStyle.THIN);
        CellStyle thick = workbook.createCellStyle();
        thick.setBorderRight(BorderStyle.MEDIUM);
        CellStyle date = workbook.createCellStyle();
        date.setDataFormat(workbook.getCreationHelper().createDataFormat().getFormat(dateFormat));
        date.setAlignment(HorizontalAlignment.CENTER);
        date.setBorderRight(BorderStyle.MEDIUM);

        int index = 1;
        for (SummaryRow r : rows) {
            Row row = sheet.createRow(index++);
            int c = 0;
            row.createCell(c++).setCellValue(Timestamp.valueOf(r.date()));
            row.getCell(0).setCellStyle(date);
            c = number(row, c, r.yield(), KWH, light);
            c = number(row, c, r.consumption(), KWH, thick);
            c = number(row, c, r.exportPriceGrid(), CZK, thick);
            c = blank(row, c, thick);
            c = number(row, c, r.importGrid(), KWH, light);
            c = number(row, c, r.importSelf(), KWH, light);
            c = number(row, c, r.totalImport(), KWH, thick);
            c = number(row, c, r.importCostGrid(), CZK, light);
            c = number(row, c, r.importCostSelf(), CZK, light);
            c = number(row, c, r.totalImportCost(), CZK, thick);
            c = blank(row, c, thick);
            c = number(row, c, r.exportGrid(), KWH, light);
            c = number(row, c, r.exportSelf(), KWH, light);
            c = number(row, c, r.totalExport(), KWH, thick);
            c = number(row, c, r.exportRevenueGrid(), CZK, light);
            c = number(row, c, r.exportRevenueSelf(), CZK, light);
            c = number(row, c, r.totalExportRevenue(), CZK, thick);
            c = blank(row, c, thick);
            c = number(row, c, r.selfConsummated(), KWH, light);
            c = number(row, c, r.savings(), CZK, light);
            c = number(row, c, r.selfUsePercentage(), "#,##0.00 \"%\"", thick);
            c = blank(row, c, thick);
            number(row, c, r.profitLoss(), CZK, thick);
        }

        int last = rows.size();
        colorScale(sheet, 3, last, false);
        colorScale(sheet, 7, last, true);
        colorScale(sheet, 10, last, true);
        colorScale(sheet, 14, last, false);
        colorScale(sheet, 17, last, false);
        colorScale(sheet, 21, last, false);
        colorScale(sheet, 23, last, false);
        for (int i = 0; i < HEADERS.length; i++) {
            sheet.autoSizeColumn(i);
            sheet.setColumnWidth(i, Math.min(sheet.getColumnWidth(i) + 512, 255 * 256));
        }
    }

    private int number(Row row, int column, double value, String format, CellStyle base) {
        row.createCell(column).setCellValue(value);
        row.getCell(column).setCellStyle(style(row.getSheet().getWorkbook(), base, format));
        return column + 1;
    }

    private int blank(Row row, int column, CellStyle base) {
        row.createCell(column).setCellValue("");
        row.getCell(column).setCellStyle(style(row.getSheet().getWorkbook(), base, null));
        return column + 1;
    }

    private CellStyle style(Workbook workbook, CellStyle base, String format) {
        return styles.computeIfAbsent(base.getIndex() + "|" + format, k -> {
            CellStyle style = workbook.createCellStyle();
            style.cloneStyleFrom(base);
            if (format != null) {
                style.setDataFormat(workbook.createDataFormat().getFormat(format));
            }
            return style;
        });
    }

    /** Red - yellow - green from the minimum over the median to the maximum (reversed for costs). */
    private static void colorScale(Sheet sheet, int column, int lastRow, boolean reverse) {
        if (lastRow < 1) return;
        SheetConditionalFormatting formatting = sheet.getSheetConditionalFormatting();
        ConditionalFormattingRule rule = formatting.createConditionalFormattingColorScaleRule();
        ColorScaleFormatting scale = rule.getColorScaleFormatting();
        scale.setNumControlPoints(3);

        ConditionalFormattingThreshold[] thresholds = scale.getThresholds();
        thresholds[0].setRangeType(ConditionalFormattingThreshold.RangeType.MIN);
        thresholds[1].setRangeType(ConditionalFormattingThreshold.RangeType.PERCENTILE);
        thresholds[1].setValue(50d);
        thresholds[2].setRangeType(ConditionalFormattingThreshold.RangeType.MAX);

        Color[] colors = scale.getColors();
        ((XSSFColor) colors[0]).setRGB(new byte[]{(byte) 255, (byte) 140, (byte) 140});
        ((XSSFColor) colors[1]).setRGB(new byte[]{(byte) 255, (byte) 230, (byte) 150});
        ((XSSFColor) colors[2]).setRGB(new byte[]{(byte) 185, (byte) 255, (byte) 185});
        if (reverse) {
            Color low = colors[0];
            colors[0] = colors[2];
            colors[2] = low;
            scale.setColors(colors);
        }
        formatting.addConditionalFormatting(new CellRangeAddress[]{new CellRangeAddress(1, lastRow, column, column)}, rule);
    }
}
