package com.college.reporting;

import com.college.shared.security.AuthContext;

import java.util.List;

/** Global search source. Implementations must return only records the user is authorized to see. */
public interface SearchProvider {

    record Hit(String type, String id, String title, String subtitle, String link) {
    }

    List<Hit> search(AuthContext ctx, String likePattern, String raw, int limit);
}
