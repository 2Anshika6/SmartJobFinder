package com.jobfinder.ingest;

import org.apache.poi.common.usermodel.HyperlinkType;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Hyperlink;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Builds a workbook shaped like the real tracker: title rows, header on row 5, label cells whose URL lives in a
 * hyperlink relationship. Tests never touch the user's actual spreadsheet.
 */
final class TrackerWorkbookFixture {

    static final String[] HEADERS = {"#", "Company", "Tier", "HQ / Location", "Why Target",
            "LinkedIn People Search", "Careers Page", "Priority", "Status", "People Found", "Emails Sent", "Notes"};

    private final XSSFWorkbook workbook = new XSSFWorkbook();
    private final XSSFSheet sheet;
    private int nextRow = 5; // 0-based index 5 == Excel row 6

    TrackerWorkbookFixture() {
        workbook.createSheet("📊 Dashboard");
        sheet = workbook.createSheet("🏢 Company Tracker");
        sheet.createRow(0).createCell(0).setCellValue("Job Search Tracker");
        Row header = sheet.createRow(4);
        for (int i = 0; i < HEADERS.length; i++) {
            header.createCell(i).setCellValue(HEADERS[i]);
        }
    }

    TrackerWorkbookFixture company(String name, String tier, String careersUrl) {
        Row row = sheet.createRow(nextRow++);
        row.createCell(0).setCellValue(nextRow - 5);
        row.createCell(1).setCellValue(name);
        row.createCell(2).setCellValue(tier);
        row.createCell(3).setCellValue("Bengaluru");
        if (careersUrl != null) {
            linkCell(row, 5, "LinkedIn Search", "https://www.linkedin.com/search/results/people/?keywords="
                    + java.net.URLEncoder.encode(name, java.nio.charset.StandardCharsets.UTF_8));
            linkCell(row, 6, "Careers", careersUrl);
        }
        row.createCell(7).setCellValue("High");
        row.createCell(8).setCellValue("Not Started");
        return this;
    }

    TrackerWorkbookFixture blankRow() {
        sheet.createRow(nextRow++);
        return this;
    }

    TrackerWorkbookFixture formulaLinkCompany(String name, String url) {
        Row row = sheet.createRow(nextRow++);
        row.createCell(1).setCellValue(name);
        row.createCell(6).setCellFormula("HYPERLINK(\"" + url + "\",\"Careers\")");
        return this;
    }

    Path writeTo(Path file) throws IOException {
        try (OutputStream out = Files.newOutputStream(file)) {
            workbook.write(out);
        }
        workbook.close();
        return file;
    }

    private void linkCell(Row row, int column, String label, String url) {
        Cell cell = row.createCell(column);
        cell.setCellValue(label);
        Hyperlink link = workbook.getCreationHelper().createHyperlink(HyperlinkType.URL);
        link.setAddress(url);
        cell.setHyperlink(link);
    }
}
