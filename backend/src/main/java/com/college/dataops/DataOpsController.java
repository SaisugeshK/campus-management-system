package com.college.dataops;

import com.college.dataops.ExportService.ExportInput;
import com.college.dataops.ExportService.ExportView;
import com.college.dataops.ExportService.ReportInfo;
import com.college.dataops.ImportService.JobView;
import com.college.dataops.ImportService.UploadInput;
import com.college.dataops.RolloverService.ExecuteInput;
import com.college.dataops.RolloverService.Preview;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class DataOpsController {

    private final ImportService imports;
    private final RolloverService rollover;
    private final ExportService exports;

    public DataOpsController(ImportService imports, RolloverService rollover, ExportService exports) {
        this.imports = imports;
        this.rollover = rollover;
        this.exports = exports;
    }

    // ------------------------------------------------------------------ imports

    @GetMapping("/imports/templates/{kind}")
    public ResponseEntity<String> template(@PathVariable String kind) {
        return ResponseEntity.ok().contentType(new MediaType("text", "csv"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + kind.toLowerCase() + "-import-template.csv\"")
                .body(imports.template(kind));
    }

    @PostMapping("/imports")
    @ResponseStatus(HttpStatus.CREATED)
    public JobView upload(@Valid @RequestBody UploadInput body) {
        return imports.upload(body);
    }

    @GetMapping("/imports")
    public List<JobView> imports() {
        return imports.list();
    }

    @GetMapping("/imports/{id}")
    public JobView importJob(@PathVariable UUID id) {
        return imports.get(id);
    }

    @PostMapping("/imports/{id}/commit")
    public JobView commit(@PathVariable UUID id) {
        return imports.commit(id);
    }

    @PostMapping("/imports/{id}/discard")
    public JobView discard(@PathVariable UUID id) {
        return imports.discard(id);
    }

    // ------------------------------------------------------------------ rollover

    @GetMapping("/rollover/preview")
    public Preview rolloverPreview(@RequestParam UUID fromYearId, @RequestParam(required = false) List<UUID> batchIds) {
        return rollover.preview(fromYearId, batchIds);
    }

    @PostMapping("/rollover")
    public Map<String, Object> rollover(@Valid @RequestBody ExecuteInput body) {
        return rollover.execute(body);
    }

    // ------------------------------------------------------------------ exports

    @GetMapping("/exports/reports")
    public List<ReportInfo> reports() {
        return exports.reports();
    }

    @PostMapping("/exports")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ExportView requestExport(@Valid @RequestBody ExportInput body) {
        return exports.request(body);
    }

    @GetMapping("/exports")
    public List<ExportView> myExports() {
        return exports.mine();
    }

    @GetMapping("/exports/{id}")
    public ExportView export(@PathVariable UUID id) {
        return exports.get(id);
    }
}
