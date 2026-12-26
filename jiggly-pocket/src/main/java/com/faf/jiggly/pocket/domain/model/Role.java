package com.faf.jiggly.pocket.domain.model;

/**
 * What an account is for (one role per user). The names are stored in the database (V3__add_roles.sql, constraint
 * users_role_known): a new role needs a new migration too.
 */
public enum Role {
    /** A normal account with its own files. Every registration gets this role. */
    USER,
    /** Manages accounts. Never gets access to anyone's files. */
    ADMIN
}
