package com.jobfinder.ingest;

import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.openxml4j.exceptions.InvalidOperationException;
import org.apache.poi.openxml4j.exceptions.NotOfficeXmlFileException;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackageAccess;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Hyperlink;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the "Company Tracker" sheet. Columns are located by header text, not position, so inserting or reordering
 * columns in Excel does not silently shift data into the wrong fields. Read-only: the workbook is never written.
 */
@Component
public class TrackerParser {

    public record Result(List<TrackerRow> rows, List<String> warnings) {
    }

    static final String SHEET_MARKER = "company tracker";
    private static final int HEADER_SCAN_ROWS = 30;
    private static final int MAX_NAME_LENGTH = 200;

    private enum Field { NAME, TIER, HQ, WHY, LINKEDIN, CAREERS, PRIORITY, STATUS, NOTES }

    /** Normalized header text (lowercase letters and digits only) to field. */
    private static final Map<String, Field> HEADERS = Map.ofEntries(
            Map.entry("company", Field.NAME),
            Map.entry("companyname", Field.NAME),
            Map.entry("tier", Field.TIER),
            Map.entry("hqlocation", Field.HQ),
            Map.entry("location", Field.HQ),
            Map.entry("whytarget", Field.WHY),
            Map.entry("linkedinpeoplesearch", Field.LINKEDIN),
            Map.entry("linkedin", Field.LINKEDIN),
            Map.entry("careerspage", Field.CAREERS),
            Map.entry("careers", Field.CAREERS),
            Map.entry("priority", Field.PRIORITY),
            Map.entry("status", Field.STATUS),
            Map.entry("notes", Field.NOTES));

    private static final Pattern HYPERLINK_FORMULA =
            Pattern.compile("^\\s*HYPERLINK\\(\\s*\"([^\"]+)\"", Pattern.CASE_INSENSITIVE);
    private static final Pattern WHITESPACE = Pattern.compile("[\\s\\u00A0]+");

    private final DataFormatter formatter = new DataFormatter(Locale.ROOT);

    public Result parse(Path xlsx) {
        // READ access: closing the package discards rather than saves. The workbook is not closed separately,
        // because that would close (and try to save) the same package a second time.
        try (OPCPackage pkg = OPCPackage.open(xlsx.toFile(), PackageAccess.READ)) {
            return parse(findSheet(new XSSFWorkbook(pkg)));
        } catch (InvalidFormatException | IOException | InvalidOperationException | NotOfficeXmlFileException e) {
            throw new TrackerFormatException("Not a readable .xlsx workbook", e);
        }
    }

    private Sheet findSheet(XSSFWorkbook workbook) {
        for (Sheet sheet : workbook) {
            // Sheet names may carry emoji or punctuation, e.g. "🏢 Company Tracker".
            String name = sheet.getSheetName().toLowerCase(Locale.ROOT).replaceAll("[^a-z ]", "").strip();
            if (name.contains(SHEET_MARKER)) {
                return sheet;
            }
        }
        throw new TrackerFormatException("No sheet named like 'Company Tracker' found");
    }

    private Result parse(Sheet sheet) {
        List<String> warnings = new ArrayList<>();
        Row header = null;
        Map<Field, Integer> columns = new HashMap<>();
        for (int r = sheet.getFirstRowNum(); r <= Math.min(sheet.getLastRowNum(), HEADER_SCAN_ROWS); r++) {
            Map<Field, Integer> found = mapHeader(sheet.getRow(r));
            if (found.containsKey(Field.NAME)) {
                header = sheet.getRow(r);
                columns = found;
                break;
            }
        }
        if (header == null) {
            throw new TrackerFormatException("No header row with a 'Company' column in the first "
                    + HEADER_SCAN_ROWS + " rows");
        }

        List<TrackerRow> rows = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int r = header.getRowNum() + 1; r <= sheet.getLastRowNum(); r++) {
            Row row = sheet.getRow(r);
            int excelRow = r + 1;
            String name = normalizeName(text(cell(row, columns, Field.NAME)));
            if (name == null) {
                continue;
            }
            if (name.length() > MAX_NAME_LENGTH) {
                warnings.add("Row " + excelRow + ": company name longer than " + MAX_NAME_LENGTH + " chars, skipped");
                continue;
            }
            if (!seen.add(name.toLowerCase(Locale.ROOT))) {
                warnings.add("Row " + excelRow + ": duplicate company '" + name + "', skipped");
                continue;
            }
            rows.add(new TrackerRow(
                    excelRow,
                    name,
                    text(cell(row, columns, Field.TIER)),
                    text(cell(row, columns, Field.HQ)),
                    text(cell(row, columns, Field.WHY)),
                    link(cell(row, columns, Field.LINKEDIN), excelRow, warnings),
                    link(cell(row, columns, Field.CAREERS), excelRow, warnings),
                    text(cell(row, columns, Field.PRIORITY)),
                    text(cell(row, columns, Field.STATUS)),
                    text(cell(row, columns, Field.NOTES))));
        }
        return new Result(rows, warnings);
    }

    private Map<Field, Integer> mapHeader(Row row) {
        Map<Field, Integer> found = new HashMap<>();
        if (row == null) {
            return found;
        }
        for (Cell cell : row) {
            String text = text(cell);
            if (text == null) {
                continue;
            }
            Field field = HEADERS.get(text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", ""));
            if (field != null) {
                found.putIfAbsent(field, cell.getColumnIndex());
            }
        }
        return found;
    }

    private static Cell cell(Row row, Map<Field, Integer> columns, Field field) {
        Integer index = columns.get(field);
        return row == null || index == null ? null : row.getCell(index);
    }

    /** Displayed text; formulas use their cached result so nothing is recalculated. Blank becomes null. */
    private String text(Cell cell) {
        if (cell == null) {
            return null;
        }
        String value;
        if (cell.getCellType() == CellType.FORMULA) {
            value = switch (cell.getCachedFormulaResultType()) {
                case STRING -> cell.getRichStringCellValue().getString();
                case NUMERIC -> formatter.formatRawCellContents(cell.getNumericCellValue(),
                        cell.getCellStyle().getDataFormat(), cell.getCellStyle().getDataFormatString());
                case BOOLEAN -> String.valueOf(cell.getBooleanCellValue());
                default -> null;
            };
        } else {
            value = formatter.formatCellValue(cell);
        }
        if (value == null) {
            return null;
        }
        value = WHITESPACE.matcher(value).replaceAll(" ").strip();
        return value.isEmpty() ? null : value;
    }

    /**
     * The URL behind a cell. The tracker shows labels like "Careers" and keeps the address in a hyperlink
     * relationship, so the cell value alone is useless. Only http(s) is accepted.
     */
    private String link(Cell cell, int excelRow, List<String> warnings) {
        if (cell == null) {
            return null;
        }
        String candidate = null;
        Hyperlink hyperlink = cell.getHyperlink();
        if (hyperlink != null && hyperlink.getAddress() != null) {
            candidate = hyperlink.getAddress();
        } else if (cell.getCellType() == CellType.FORMULA) {
            Matcher m = HYPERLINK_FORMULA.matcher(cell.getCellFormula());
            if (m.find()) {
                candidate = m.group(1);
            }
        } else {
            String text = text(cell);
            if (text != null && text.regionMatches(true, 0, "http", 0, 4)) {
                candidate = text;
            }
        }
        if (candidate == null) {
            return null;
        }
        candidate = candidate.strip();
        try {
            URI uri = URI.create(candidate);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if ((scheme.equals("http") || scheme.equals("https")) && uri.getHost() != null) {
                return candidate;
            }
        } catch (IllegalArgumentException ignored) {
            // fall through to the warning
        }
        warnings.add("Row " + excelRow + ": ignored non-http link");
        return null;
    }

    static String normalizeName(String raw) {
        if (raw == null) {
            return null;
        }
        String name = WHITESPACE.matcher(raw).replaceAll(" ").strip();
        return name.isEmpty() ? null : name;
    }
}
