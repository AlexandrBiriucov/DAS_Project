package com.faf.jiggly.pocket.domain.model;

/** Everything the audit log knows. The names are stored in the database: never rename one, only add. */
public enum AuditEventType {
    REGISTERED,
    /** Completely logged in, with 2FA after the code. */
    LOGIN,
    /** Wrong password. */
    LOGIN_FAILED,
    /** Right password, wrong 2FA code: if it wasn't the user, somebody knows the password. */
    LOGIN_CODE_FAILED,
    /** Right password, but the account is locked. */
    LOGIN_REFUSED_LOCKED,
    LOGOUT,
    /** The user ended one of their logins from the list. */
    OTHER_LOGIN_ENDED,
    ALL_OTHER_LOGINS_ENDED,
    PASSWORD_CHANGED,
    PASSWORD_CHANGE_FAILED,
    TWO_FACTOR_ENABLED,
    TWO_FACTOR_DISABLED,
    TWO_FACTOR_DISABLE_FAILED,
    /** By an admin (the actor). */
    ACCOUNT_LOCKED,
    ACCOUNT_UNLOCKED
}
