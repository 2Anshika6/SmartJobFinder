package com.jobfinder.ingest;

import com.jobfinder.ingest.TrackerIngestService.ImportResult;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Safe to call repeatedly: a second import of the same tracker creates and updates nothing. */
@RestController
@RequestMapping("/api/ingest")
@RequiredArgsConstructor
public class IngestController {

    private final TrackerIngestService ingestService;

    /** Import from the workbook at {@code jobfit.tracker.path}. */
    @PostMapping("/tracker")
    public ImportResult importConfiguredTracker() {
        return ingestService.importConfigured();
    }

    /** Import an uploaded workbook ({@code multipart/form-data}, field {@code file}). */
    @PostMapping(path = "/tracker", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ImportResult importUploadedTracker(@RequestPart("file") MultipartFile file) {
        if (file.isEmpty()) {
            throw new TrackerFormatException("Uploaded file is empty");
        }
        return ingestService.importUpload(file::getInputStream);
    }
}
