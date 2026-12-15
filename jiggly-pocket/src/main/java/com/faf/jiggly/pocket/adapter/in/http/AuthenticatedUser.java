package com.faf.jiggly.pocket.adapter.in.http;

import com.faf.jiggly.pocket.domain.model.UserId;

import java.io.Serializable;
import java.security.Principal;

/**
 * The logged-in user as stored in the security context (and therefore in the session).
 * The email is the normalized one from the database, set at login; never taken from a later request.
 */
public record AuthenticatedUser(String id, String email) implements Principal, Serializable {

    public UserId userId() {
        return UserId.fromString(id);
    }

    @Override
    public String getName() {
        return id;
    }
}
