package com.college.identity.web;

import com.college.identity.service.UserAdminService;
import com.college.identity.service.UserAdminService.*;
import com.college.shared.web.PageResponse;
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
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class UserController {

    private final UserAdminService service;

    public UserController(UserAdminService service) {
        this.service = service;
    }

    @GetMapping("/users")
    public PageResponse<UserSummary> search(@RequestParam(required = false) String q,
                                            @RequestParam(required = false) String status,
                                            @RequestParam(required = false) Integer page,
                                            @RequestParam(required = false) Integer size,
                                            @RequestParam(required = false) String sort) {
        return service.search(q, status, page, size, sort);
    }

    @GetMapping("/users/directory")
    public List<Map<String, Object>> directory(@RequestParam(required = false) String q,
                                               @RequestParam(required = false) String role) {
        return service.directory(q, role);
    }

    @GetMapping("/users/{id}")
    public UserDetail get(@PathVariable UUID id) {
        return service.get(id);
    }

    @PostMapping("/users")
    @ResponseStatus(HttpStatus.CREATED)
    public UserDetail create(@Valid @RequestBody CreateUserRequest body) {
        return service.create(body);
    }

    @PutMapping("/users/{id}")
    public UserDetail update(@PathVariable UUID id, @Valid @RequestBody UpdateUserRequest body) {
        return service.update(id, body);
    }

    @PostMapping("/users/{id}/suspend")
    public UserDetail suspend(@PathVariable UUID id, @Valid @RequestBody SuspendRequest body) {
        return service.suspend(id, body.reason());
    }

    @PostMapping("/users/{id}/reactivate")
    public UserDetail reactivate(@PathVariable UUID id) {
        return service.reactivate(id);
    }

    @PostMapping("/users/{id}/invite")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void invite(@PathVariable UUID id) {
        service.resendInvitation(id);
    }

    @PostMapping("/users/{id}/roles")
    public UserDetail assign(@PathVariable UUID id, @Valid @RequestBody AssignRoleRequest body) {
        return service.assign(id, body);
    }

    @DeleteMapping("/users/{id}/roles/{assignmentId}")
    public UserDetail revoke(@PathVariable UUID id, @PathVariable UUID assignmentId) {
        return service.revoke(id, assignmentId);
    }

    @GetMapping("/roles")
    public List<RoleView> roles() {
        return service.roles();
    }

    @GetMapping("/roles/permissions")
    public List<PermissionView> permissions() {
        return service.permissions();
    }

    @PutMapping("/roles/{id}/permissions")
    public RoleView updateRolePermissions(@PathVariable UUID id, @RequestBody List<String> permissionKeys) {
        return service.updateRolePermissions(id, permissionKeys);
    }
}
