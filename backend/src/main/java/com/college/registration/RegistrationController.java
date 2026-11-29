package com.college.registration;

import com.college.registration.RegistrationDtos.*;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/registrations")
public class RegistrationController {

    private final RegistrationService service;

    public RegistrationController(RegistrationService service) {
        this.service = service;
    }

    @GetMapping("/windows")
    public List<WindowView> windows(@RequestParam(required = false) UUID termId) {
        return service.windows(termId);
    }

    @PostMapping("/windows")
    @ResponseStatus(HttpStatus.CREATED)
    public WindowView createWindow(@Valid @RequestBody WindowInput body) {
        return service.saveWindow(null, body);
    }

    @PutMapping("/windows/{id}")
    public WindowView updateWindow(@PathVariable UUID id, @Valid @RequestBody WindowInput body) {
        return service.saveWindow(id, body);
    }

    @GetMapping("/me")
    public MyRegistration mine() {
        return service.mine();
    }

    @PostMapping("/me/subjects")
    public MyRegistration select(@Valid @RequestBody SelectInput body) {
        return service.select(body.subjectId());
    }

    @DeleteMapping("/me/subjects/{subjectId}")
    public MyRegistration unselect(@PathVariable UUID subjectId) {
        return service.unselect(subjectId);
    }

    @PostMapping("/me/submit")
    public MyRegistration submit() {
        return service.submit();
    }

    @GetMapping("/pending")
    public List<PendingStudent> pending() {
        return service.pending();
    }

    @GetMapping("/students/{studentId}")
    public MyRegistration forStudent(@PathVariable UUID studentId, @RequestParam(required = false) UUID termId) {
        return service.forStudent(studentId, termId);
    }

    @PostMapping("/students/{studentId}/decision")
    public MyRegistration decide(@PathVariable UUID studentId, @Valid @RequestBody DecisionInput body) {
        return service.decide(studentId, body);
    }

    @GetMapping("/progress")
    public DegreeProgress myProgress() {
        return service.progress(null);
    }

    @GetMapping("/progress/{studentId}")
    public DegreeProgress progress(@PathVariable UUID studentId) {
        return service.progress(studentId);
    }
}
