package com.college.certificates;

import com.college.certificates.CertificateService.*;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class CertificateController {

    private final CertificateService service;

    public CertificateController(CertificateService service) {
        this.service = service;
    }

    @PostMapping("/certificates/requests")
    @ResponseStatus(HttpStatus.CREATED)
    public RequestView request(@Valid @RequestBody RequestInput body) {
        return service.request(body);
    }

    @GetMapping("/certificates/requests/mine")
    public List<RequestView> mine() {
        return service.mine();
    }

    @GetMapping("/certificates/requests")
    public List<RequestView> queue(@RequestParam(required = false) String status) {
        return service.queue(status);
    }

    @GetMapping("/certificates/students/{studentId}")
    public List<RequestView> forStudent(@PathVariable UUID studentId) {
        return service.forStudent(studentId);
    }

    @PostMapping("/certificates/requests/{id}/cancel")
    public RequestView cancel(@PathVariable UUID id) {
        return service.cancel(id);
    }

    @PostMapping("/certificates/requests/{id}/reject")
    public RequestView reject(@PathVariable UUID id, @Valid @RequestBody DecisionInput body) {
        return service.reject(id, body);
    }

    @PostMapping("/certificates/requests/{id}/issue")
    public RequestView issue(@PathVariable UUID id) {
        return service.issue(id);
    }

    @GetMapping("/certificates/{id}")
    public CertificateView certificate(@PathVariable UUID id) {
        return service.certificate(id);
    }

    @PostMapping("/certificates/{id}/revoke")
    public CertificateView revoke(@PathVariable UUID id, @Valid @RequestBody RevokeInput body) {
        return service.revoke(id, body);
    }

    /** Public, no sign-in: minimal data only. */
    @GetMapping("/public/certificates/verify/{code}")
    public Verification verify(@PathVariable String code, jakarta.servlet.http.HttpServletRequest request) {
        return service.verify(code, request.getRemoteAddr());
    }
}
