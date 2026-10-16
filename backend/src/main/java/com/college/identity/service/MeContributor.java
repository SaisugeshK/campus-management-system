package com.college.identity.service;

import java.util.Map;
import java.util.UUID;

/**
 * Lets domain modules add their links to the signed-in user's profile (student id, staff id, linked children)
 * without the identity module depending on them.
 */
public interface MeContributor {

    void contribute(UUID userId, Map<String, Object> links);
}
