package com.college.shared.policy;

import com.college.shared.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/settings")
public class SettingsController {

    public record UpdateSetting(@NotBlank @Size(max = 1000) String value) {
    }

    private final PolicyService policies;
    private final CurrentUser currentUser;

    public SettingsController(PolicyService policies, CurrentUser currentUser) {
        this.policies = policies;
        this.currentUser = currentUser;
    }

    @GetMapping
    public List<PolicyService.Setting> list() {
        currentUser.get(); // any authenticated user may read policy values that govern them
        return policies.list();
    }

    @PutMapping("/{key}")
    public PolicyService.Setting update(@PathVariable String key, @Valid @RequestBody UpdateSetting body) {
        return policies.update(key, body.value());
    }
}
