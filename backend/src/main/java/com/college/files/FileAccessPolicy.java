package com.college.files;

import com.college.shared.security.AuthContext;

import java.util.UUID;

/**
 * Domain modules decide who may attach files to, and read files of, their records.
 * Files linked to an entity type without a registered policy are readable only by their owner.
 */
public interface FileAccessPolicy {

    String entityType();

    boolean canAttach(AuthContext ctx, UUID entityId);

    boolean canRead(AuthContext ctx, UUID entityId);
}
