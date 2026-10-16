package com.college.reporting;

import com.college.shared.security.AuthContext;

public interface DashboardContributor {

    /** Lower numbers render first. */
    default int order() {
        return 100;
    }

    void contribute(AuthContext ctx, Dashboard dashboard);
}
