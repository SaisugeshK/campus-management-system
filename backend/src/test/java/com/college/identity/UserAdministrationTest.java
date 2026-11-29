package com.college.identity;

import com.college.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class UserAdministrationTest extends IntegrationTestBase {

    @Test
    void lastActiveSuperAdminCannotBeSuspendedOrRevoked() throws Exception {
        UUID admin = user("admin");
        UUID other = newUser("SUPER_ADMIN", null);
        // two admins: suspending one is fine
        postAs(admin, "/api/v1/users/{id}/suspend", Map.of("reason", "test"), other).andExpect(status().isOk());
        // now admin is the last one: another super-admin-capable actor cannot remove them
        UUID principal = user("principal");
        jdbc.update("insert into role_permissions (role_id, permission_key) select id, 'users.suspend' from roles where code = 'PRINCIPAL' on conflict do nothing");
        try {
            postAs(principal, "/api/v1/users/{id}/suspend", Map.of("reason", "test"), admin)
                    .andExpect(status().is(422)).andExpect(jsonPath("$.code").value("last_admin"));
        } finally {
            jdbc.update("delete from role_permissions where permission_key = 'users.suspend' and role_id = (select id from roles where code = 'PRINCIPAL')");
            postAs(admin, "/api/v1/users/{id}/reactivate", null, other).andExpect(status().isOk());
        }
    }

    @Test
    void privilegedRolesNeedPrivilegedAssignmentPermission() throws Exception {
        UUID hr = user("hr"); // roles.assign but not roles.assign_privileged
        UUID target = newUser("FACULTY", "CSE");
        postAs(hr, "/api/v1/users/{id}/roles", Map.of("roleCode", "ACCOUNTANT"), target).andExpect(status().isForbidden());
        postAs(hr, "/api/v1/users/{id}/roles", Map.of("roleCode", "LIBRARIAN"), target).andExpect(status().isOk())
                .andExpect(jsonPath("$.assignments[?(@.roleCode=='LIBRARIAN')]").exists());
    }

    @Test
    void usersCannotChangeTheirOwnRoles() throws Exception {
        UUID admin = user("admin");
        postAs(admin, "/api/v1/users/{id}/roles", Map.of("roleCode", "LIBRARIAN"), admin)
                .andExpect(status().is(422)).andExpect(jsonPath("$.code").value("self_assignment"));
    }

    @Test
    void departmentScopedRolesRequireDepartment() throws Exception {
        UUID target = newUser("STUDENT", null);
        postAs(user("admin"), "/api/v1/users/{id}/roles", Map.of("roleCode", "HOD"), target)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("department_required"));
    }

    @Test
    void ordinaryUsersCannotListUsersButCanSeeOwnRecord() throws Exception {
        UUID faculty = user("anita.rao");
        getAs(faculty, "/api/v1/users").andExpect(status().isForbidden());
        getAs(faculty, "/api/v1/users/{id}", user("hod.cse")).andExpect(status().isForbidden());
        getAs(faculty, "/api/v1/users/{id}", faculty).andExpect(status().isOk());
    }

    @Test
    void roleRevocationTakesEffectImmediately() throws Exception {
        UUID u = newUser("LIBRARIAN", null);
        getAs(u, "/api/v1/auth/me").andExpect(jsonPath("$.permissions[?(@=='library.manage')]").exists());
        String assignment = body(getAs(user("admin"), "/api/v1/users/{id}", u)).get("assignments").get(0).get("id").asString();
        deleteAs(user("admin"), "/api/v1/users/{id}/roles/{a}", u, assignment).andExpect(status().isOk());
        getAs(u, "/api/v1/auth/me").andExpect(jsonPath("$.permissions[?(@=='library.manage')]").doesNotExist());
    }

    @Test
    void auditTrailRecordsAdministrativeChanges() throws Exception {
        UUID target = newUser("FACULTY", "CSE");
        postAs(user("admin"), "/api/v1/users/{id}/roles", Map.of("roleCode", "LIBRARIAN"), target).andExpect(status().isOk());
        getAs(user("admin"), "/api/v1/audit?entityType=User&entityId=" + target)
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[?(@.action=='role.assign')]").exists());
        getAs(user("anita.rao"), "/api/v1/audit").andExpect(status().isForbidden());
    }
}
