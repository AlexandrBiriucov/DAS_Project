package com.faf.jiggly.pocket.adapter.in.http;

import com.faf.jiggly.pocket.domain.model.UserId;

import java.io.Serializable;
import java.security.Principal;

/** The logged-in user as stored in the security context (and therefore in the session). */
public record AuthenticatedUser(String id) implements Principal, Serializable {

    public UserId userId() {
        return UserId.fromString(id);
    }

    @Override
    public String getName() {
        return id;
    }
}
