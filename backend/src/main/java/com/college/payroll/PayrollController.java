package com.college.payroll;

import com.college.payroll.PayrollService.*;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/payroll")
public class PayrollController {

    private final PayrollService service;

    public PayrollController(PayrollService service) {
        this.service = service;
    }

    @GetMapping("/structures")
    public List<Structure> structures() {
        return service.structures();
    }

    @PostMapping("/structures")
    @ResponseStatus(HttpStatus.CREATED)
    public Structure saveStructure(@Valid @RequestBody StructureInput body) {
        return service.saveStructure(body);
    }

    @GetMapping("/runs")
    public List<Run> runs() {
        return service.runs();
    }

    @PostMapping("/runs")
    public Run prepare(@Valid @RequestBody RunInput body) {
        return service.prepare(body);
    }

    @GetMapping("/runs/{id}")
    public Run run(@PathVariable UUID id) {
        return service.detail(id);
    }

    @PostMapping("/runs/{id}/submit")
    public Run submit(@PathVariable UUID id) {
        return service.submit(id);
    }

    @PostMapping("/runs/{id}/paid")
    public Run paid(@PathVariable UUID id, @Valid @RequestBody PaidInput body) {
        return service.markPaid(id, body);
    }

    @GetMapping("/payslips/mine")
    public List<Payslip> mine() {
        return service.mine();
    }
}
