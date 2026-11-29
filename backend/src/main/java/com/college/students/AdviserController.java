package com.college.students;

import com.college.students.AdviserService.AdviseeView;
import com.college.students.AdviserService.AdviserView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/students")
public class AdviserController {

    public record AssignAdviser(@NotNull UUID staffId) {
    }

    private final AdviserService advisers;

    public AdviserController(AdviserService advisers) {
        this.advisers = advisers;
    }

    @GetMapping("/advisees")
    public List<AdviseeView> myAdvisees() {
        return advisers.myAdvisees();
    }

    @GetMapping("/{id}/advisers")
    public List<AdviserView> history(@PathVariable UUID id) {
        return advisers.history(id);
    }

    @PostMapping("/{id}/advisers")
    public List<AdviserView> assign(@PathVariable UUID id, @Valid @RequestBody AssignAdviser body) {
        return advisers.assign(id, body.staffId());
    }
}
