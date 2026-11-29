package com.college.identity.service;

import com.college.identity.domain.Permission;
import com.college.identity.domain.PermissionRepository;
import com.college.identity.domain.Role;
import com.college.identity.domain.RoleRepository;
import com.college.identity.domain.User;
import com.college.identity.domain.UserRepository;
import com.college.identity.domain.UserRole;
import com.college.identity.domain.UserRoleRepository;
import com.college.shared.audit.AuditService;
import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import com.college.shared.web.PageResponse;
import com.college.shared.web.Paging;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
@Transactional
public class UserAdminService {

    public record UserSummary(UUID id, String email, String displayName, String phone, String status,
                              boolean emailVerified, Instant lastLoginAt, Instant createdAt) {
        static UserSummary of(User u) {
            return new UserSummary(u.getId(), u.getEmail(), u.getDisplayName(), u.getPhone(), u.getStatus().name(),
                    u.isEmailVerified(), u.getLastLoginAt(), u.getCreatedAt());
        }
    }

    public record AssignmentView(UUID id, String roleCode, String roleName, UUID departmentId, String departmentName,
                                 LocalDate validFrom, LocalDate validTo, Instant revokedAt, boolean effective) {
    }

    public record UserDetail(UserSummary user, boolean mfaRequired, String suspendedReason, List<AssignmentView> assignments,
                             Long version) {
    }

    public record CreateUserRequest(@NotBlank @Email @Size(max = 254) String email,
                                    @NotBlank @Size(max = 200) String displayName, @Size(max = 32) String phone,
                                    String roleCode, UUID departmentId, Boolean sendInvitation) {
    }

    public record UpdateUserRequest(@NotBlank @Size(max = 200) String displayName, @Size(max = 32) String phone,
                                    Boolean mfaRequired, @NotNull Long version) {
    }

    public record AssignRoleRequest(@NotBlank String roleCode, UUID departmentId, LocalDate validFrom, LocalDate validTo) {
    }

    public record SuspendRequest(@NotBlank @Size(max = 500) String reason) {
    }

    public record RoleView(UUID id, String code, String name, String description, boolean departmentScoped,
                           boolean privileged, List<String> permissions) {
    }

    public record PermissionView(String key, String module, String description, boolean sensitive) {
    }

    private final UserRepository users;
    private final RoleRepository roles;
    private final UserRoleRepository userRoles;
    private final PermissionRepository permissions;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final AuthService authService;
    private final AppProperties props;
    private final JdbcTemplate jdbc;

    public UserAdminService(UserRepository users, RoleRepository roles, UserRoleRepository userRoles,
                            PermissionRepository permissions, CurrentUser currentUser, AuditService audit,
                            AuthService authService, AppProperties props, JdbcTemplate jdbc) {
        this.users = users;
        this.roles = roles;
        this.userRoles = userRoles;
        this.permissions = permissions;
        this.currentUser = currentUser;
        this.audit = audit;
        this.authService = authService;
        this.props = props;
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public PageResponse<UserSummary> search(String q, String status, Integer page, Integer size, String sort) {
        currentUser.require("users.view");
        User.Status st = status == null || status.isBlank() ? null : User.Status.valueOf(status);
        var pageable = Paging.of(page, size, sort, Set.of("displayName", "email", "createdAt", "lastLoginAt"),
                Sort.by("displayName"));
        return PageResponse.of(users.search(Paging.like(q), st, pageable), UserSummary::of);
    }

    /** Minimal directory lookup (name + email) for pickers; any signed-in user. Capped and search-only. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> directory(String q, String roleCode) {
        currentUser.get();
        String like = Paging.like(q);
        if (like == null && roleCode == null) return List.of();
        return jdbc.queryForList("""
                select distinct u.id, u.display_name as "displayName", u.email from users u
                left join user_roles ur on ur.user_id = u.id and ur.revoked_at is null
                left join roles r on r.id = ur.role_id
                where u.status = 'ACTIVE'
                  and (cast(? as varchar) is null or lower(u.display_name) like ? escape '!' or lower(u.email) like ? escape '!')
                  and (cast(? as varchar) is null or r.code = ?)
                order by u.display_name limit 25
                """, like, like, like, roleCode, roleCode);
    }

    @Transactional(readOnly = true)
    public UserDetail get(UUID id) {
        currentUser.requireSelfOr(id, "users.view");
        User u = user(id);
        return new UserDetail(UserSummary.of(u), u.isMfaRequired(), u.getSuspendedReason(), assignments(id), u.getVersion());
    }

    public UserDetail create(CreateUserRequest req) {
        currentUser.require("users.manage");
        String email = User.normalizeEmail(req.email());
        if (users.existsByEmailIgnoreCase(email)) throw ApiException.conflict("email_taken", "A user with this email already exists");
        User u = new User();
        u.setEmail(email);
        u.setDisplayName(req.displayName().trim());
        u.setPhone(req.phone());
        u.setStatus(User.Status.INVITED);
        u = users.save(u);
        audit.record("user.create", "User", u.getId(), "Created " + email);
        if (req.roleCode() != null && !req.roleCode().isBlank()) {
            assign(u.getId(), new AssignRoleRequest(req.roleCode(), req.departmentId(), null, null));
        }
        if (!Boolean.FALSE.equals(req.sendInvitation())) authService.sendInvitation(u);
        return get(u.getId());
    }

    /** Creates an invited account for a domain record (student, staff, guardian) without permission checks of its own. */
    public User createInvitedAccount(String email, String displayName, String phone, String roleCode, UUID departmentId,
                                     boolean invite) {
        String normalized = User.normalizeEmail(email);
        User u = users.findByEmailIgnoreCase(normalized).orElse(null);
        if (u == null) {
            u = new User();
            u.setEmail(normalized);
            u.setDisplayName(displayName);
            u.setPhone(phone);
            u.setStatus(User.Status.INVITED);
            u = users.save(u);
            audit.record("user.create", "User", u.getId(), "Created " + normalized);
        }
        if (roleCode != null) grantInternal(u.getId(), roleCode, departmentId, LocalDate.now(props.zone()), null);
        if (invite && u.getStatus() == User.Status.INVITED) authService.sendInvitation(u);
        return u;
    }

    /** Invited account whose roles are assigned separately by an administrator (e.g. non-teaching staff). */
    public User createInvitedAccountWithoutRole(String email, String displayName, String phone, boolean invite) {
        return createInvitedAccount(email, displayName, phone, null, null, invite);
    }

    public UserDetail update(UUID id, UpdateUserRequest req) {
        currentUser.require("users.manage");
        User u = user(id);
        if (!u.getVersion().equals(req.version())) throw ApiException.conflict("concurrent_modification", "User was modified; reload");
        u.setDisplayName(req.displayName().trim());
        u.setPhone(req.phone());
        if (req.mfaRequired() != null) u.setMfaRequired(req.mfaRequired());
        users.save(u);
        audit.record("user.update", "User", id, "Profile updated");
        return get(id);
    }

    public UserDetail suspend(UUID id, String reason) {
        AuthContext ctx = currentUser.require("users.suspend");
        if (ctx.userId().equals(id)) throw ApiException.rule("self_suspend", "You cannot suspend your own account");
        User u = user(id);
        ensureNotLastAdmin(id);
        u.setStatus(User.Status.SUSPENDED);
        u.setSuspendedReason(reason);
        users.save(u);
        audit.record("user.suspend", "User", id, "Suspended: " + reason);
        return get(id);
    }

    public UserDetail reactivate(UUID id) {
        currentUser.require("users.suspend");
        User u = user(id);
        if (u.getStatus() != User.Status.SUSPENDED) throw ApiException.rule("not_suspended", "Account is not suspended");
        u.setStatus(u.getPasswordHash() == null ? User.Status.INVITED : User.Status.ACTIVE);
        u.setSuspendedReason(null);
        users.save(u);
        audit.record("user.reactivate", "User", id, "Reactivated");
        return get(id);
    }

    public void resendInvitation(UUID id) {
        currentUser.require("users.manage");
        authService.sendInvitation(user(id));
        audit.record("user.invite", "User", id, "Invitation sent");
    }

    public UserDetail assign(UUID userId, AssignRoleRequest req) {
        AuthContext ctx = currentUser.require("roles.assign");
        Role role = roles.findByCode(req.roleCode()).orElseThrow(() -> ApiException.notFound("Role"));
        if (role.isPrivileged() && !ctx.has("roles.assign_privileged")) {
            throw ApiException.forbidden("Assigning " + role.getName() + " requires the privileged role assignment permission");
        }
        if (ctx.userId().equals(userId)) throw ApiException.rule("self_assignment", "You cannot change your own roles");
        user(userId);
        LocalDate from = req.validFrom() == null ? LocalDate.now(props.zone()) : req.validFrom();
        grantInternal(userId, role.getCode(), req.departmentId(), from, req.validTo());
        return get(userId);
    }

    private void grantInternal(UUID userId, String roleCode, UUID departmentId, LocalDate from, LocalDate to) {
        Role role = roles.findByCode(roleCode).orElseThrow(() -> ApiException.notFound("Role"));
        if (role.isDepartmentScoped() && departmentId == null) {
            throw ApiException.badRequest("department_required", role.getName() + " must be assigned to a department");
        }
        if (to != null && to.isBefore(from)) throw ApiException.badRequest("invalid_dates", "End date precedes start date");
        boolean duplicate = userRoles.findActiveAssignments(userId).stream().anyMatch(a ->
                a.getRole().getCode().equals(roleCode) && java.util.Objects.equals(a.getDepartmentId(), departmentId)
                        && (a.getValidTo() == null || !a.getValidTo().isBefore(from)));
        if (duplicate) return;
        UserRole ur = new UserRole();
        ur.setUserId(userId);
        ur.setRole(role);
        ur.setDepartmentId(role.isDepartmentScoped() ? departmentId : departmentId);
        ur.setValidFrom(from);
        ur.setValidTo(to);
        ur.setAssignedBy(currentUser.findId().orElse(null));
        userRoles.save(ur);
        audit.record("role.assign", "User", userId, "Assigned " + roleCode,
                departmentId == null ? Map.of("role", roleCode) : Map.of("role", roleCode, "departmentId", departmentId));
    }

    public UserDetail revoke(UUID userId, UUID assignmentId) {
        AuthContext ctx = currentUser.require("roles.assign");
        UserRole ur = userRoles.findById(assignmentId).filter(a -> a.getUserId().equals(userId))
                .orElseThrow(() -> ApiException.notFound("Role assignment"));
        if (ur.getRevokedAt() != null) return get(userId);
        if (ur.getRole().isPrivileged() && !ctx.has("roles.assign_privileged")) {
            throw ApiException.forbidden("Revoking a privileged role requires the privileged role assignment permission");
        }
        if (ctx.userId().equals(userId)) throw ApiException.rule("self_assignment", "You cannot change your own roles");
        if (Role.SUPER_ADMIN.equals(ur.getRole().getCode())) ensureNotLastAdmin(userId);
        ur.setRevokedAt(Instant.now());
        ur.setRevokedBy(ctx.userId());
        userRoles.save(ur);
        audit.record("role.revoke", "User", userId, "Revoked " + ur.getRole().getCode());
        return get(userId);
    }

    @Transactional(readOnly = true)
    public List<RoleView> roles() {
        currentUser.get();
        return roles.findAll(Sort.by("name")).stream().map(r -> new RoleView(r.getId(), r.getCode(), r.getName(),
                r.getDescription(), r.isDepartmentScoped(), r.isPrivileged(), r.getPermissions().stream().sorted().toList())).toList();
    }

    @Transactional(readOnly = true)
    public List<PermissionView> permissions() {
        currentUser.require("roles.view");
        return permissions.findAll(Sort.by("module", "key")).stream()
                .map(p -> new PermissionView(p.getKey(), p.getModule(), p.getDescription(), p.isSensitive())).toList();
    }

    public RoleView updateRolePermissions(UUID roleId, List<String> keys) {
        currentUser.require("roles.manage");
        Role role = roles.findById(roleId).orElseThrow(() -> ApiException.notFound("Role"));
        if (Role.SUPER_ADMIN.equals(role.getCode())) {
            throw ApiException.rule("protected_role", "Super Admin permissions cannot be reduced");
        }
        Set<String> valid = Set.copyOf(permissions.findAll().stream().map(Permission::getKey).toList());
        for (String k : keys) if (!valid.contains(k)) throw ApiException.badRequest("unknown_permission", "Unknown permission " + k);
        Set<String> before = Set.copyOf(role.getPermissions());
        role.getPermissions().clear();
        role.getPermissions().addAll(keys);
        roles.save(role);
        audit.record("role.permissions", "Role", roleId, "Permissions changed for " + role.getCode(),
                Map.of("before", before.size(), "after", keys.size()));
        return roles().stream().filter(r -> r.id().equals(roleId)).findFirst().orElseThrow();
    }

    private List<AssignmentView> assignments(UUID userId) {
        LocalDate today = LocalDate.now(props.zone());
        Map<UUID, String> deptNames = new java.util.HashMap<>();
        jdbc.query("select id, name from departments", rs -> {
            deptNames.put((UUID) rs.getObject(1), rs.getString(2));
        });
        return userRoles.findActiveAssignments(userId).stream().map(a -> new AssignmentView(a.getId(), a.getRole().getCode(),
                a.getRole().getName(), a.getDepartmentId(), deptNames.get(a.getDepartmentId()), a.getValidFrom(),
                a.getValidTo(), a.getRevokedAt(), a.isEffectiveOn(today))).toList();
    }

    private void ensureNotLastAdmin(UUID userId) {
        LocalDate today = LocalDate.now(props.zone());
        boolean isAdmin = userRoles.findActiveAssignments(userId).stream()
                .anyMatch(a -> Role.SUPER_ADMIN.equals(a.getRole().getCode()) && a.isEffectiveOn(today));
        if (isAdmin && userRoles.countActiveSuperAdmins(today) <= 1) {
            throw ApiException.rule("last_admin", "The last active system administrator cannot be removed or suspended");
        }
    }

    private User user(UUID id) {
        return users.findById(id).orElseThrow(() -> ApiException.notFound("User"));
    }
}
