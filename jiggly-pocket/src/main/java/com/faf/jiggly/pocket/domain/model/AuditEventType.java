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
    ACCOUNT_UNLOCKED,
    /** File actions never say which file: its name may be private and would outlive the file here. */
    FILE_UPLOADED,
    /** Also for the preview: the server can't tell looking from saving. */
    FILE_DOWNLOADED,
    FILE_RENAMED,
    FILE_DELETED;

    /** The tabs of "Recent activity". */
    public enum Kind { ACCOUNT, FILES }

    public Kind kind() {
        return switch (this) {
            case FILE_UPLOADED, FILE_DOWNLOADED, FILE_RENAMED, FILE_DELETED -> Kind.FILES;
            default -> Kind.ACCOUNT;
        };
    }
}
