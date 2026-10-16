package com.college.shared.security;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Effective identity of the current request: the user and every role grant effective today.
 * Grants with a null department are college-wide; others apply only to that department.
 */
public record AuthContext(UUID userId, String email, String displayName, List<Grant> grants) {

    public record Grant(String roleCode, UUID departmentId, Set<String> permissions) {
    }

    public boolean has(String permission) {
        return grants.stream().anyMatch(g -> g.permissions().contains(permission));
    }

    public boolean hasRole(String roleCode) {
        return grants.stream().anyMatch(g -> g.roleCode().equals(roleCode));
    }

    public boolean hasAnyRole(String... roleCodes) {
        for (String r : roleCodes) if (hasRole(r)) return true;
        return false;
    }

    /** Permission held college-wide (via a grant without department restriction). */
    public boolean hasCollegeWide(String permission) {
        return grants.stream().anyMatch(g -> g.departmentId() == null && g.permissions().contains(permission));
    }

    /** Permission held for the given department, either college-wide or through a grant scoped to it. */
    public boolean hasInDepartment(String permission, UUID departmentId) {
        return grants.stream().anyMatch(g -> g.permissions().contains(permission)
                && (g.departmentId() == null || g.departmentId().equals(departmentId)));
    }

    /** Role held for a department: a grant scoped to it or a college-wide grant of that role. */
    public boolean hasRoleInDepartment(String roleCode, UUID departmentId) {
        return grants.stream().anyMatch(g -> g.roleCode().equals(roleCode)
                && (g.departmentId() == null || g.departmentId().equals(departmentId)));
    }

    /**
     * Departments where the permission applies. An empty optional means college-wide (no restriction);
     * a present empty set means none.
     */
    public Optional<Set<UUID>> departmentsFor(String permission) {
        Set<UUID> depts = new HashSet<>();
        for (Grant g : grants) {
            if (!g.permissions().contains(permission)) continue;
            if (g.departmentId() == null) return Optional.empty();
            depts.add(g.departmentId());
        }
        return Optional.of(depts);
    }

    /** Departments for a scoped filter; null means unrestricted. Empty set means no access. */
    public Set<UUID> departmentScope(String permission) {
        return departmentsFor(permission).orElse(null);
    }

    public Set<String> permissions() {
        Set<String> all = new HashSet<>();
        grants.forEach(g -> all.addAll(g.permissions()));
        return all;
    }

    public Set<String> roleCodes() {
        Set<String> all = new HashSet<>();
        grants.forEach(g -> all.add(g.roleCode()));
        return all;
    }

    public boolean isUser(UUID id) {
        return userId.equals(id);
    }
}
