// The texts for the events of the audit log ("Recent activity" and the admin's security log).
// The server sends only the name of an event (AuditEventType); a new one = one line here.

// name: [text, icon, bad?]
const EVENTS = {
    REGISTERED: ["Account created", "user"],
    LOGIN: ["Logged in", "device"],
    LOGIN_FAILED: ["Wrong password at the login", "alert", true],
    LOGIN_CODE_FAILED: ["Wrong 2FA code, but the right password", "alert", true],
    LOGIN_REFUSED_LOCKED: ["Login refused, the account is locked", "lock", true],
    LOGOUT: ["Logged out", "logout"],
    OTHER_LOGIN_ENDED: ["Another device was logged out", "device"],
    ALL_OTHER_LOGINS_ENDED: ["All other devices were logged out", "device"],
    PASSWORD_CHANGED: ["Password changed", "lock"],
    PASSWORD_CHANGE_FAILED: ["Changing the password failed", "alert", true],
    TWO_FACTOR_ENABLED: ["Two-factor login turned on", "phone"],
    TWO_FACTOR_DISABLED: ["Two-factor login turned off", "phone"],
    TWO_FACTOR_DISABLE_FAILED: ["Turning off two-factor login failed", "alert", true],
    ACCOUNT_LOCKED: ["Account locked", "lock"],
    ACCOUNT_UNLOCKED: ["Account unlocked", "lock"],
    FILE_UPLOADED: ["File uploaded", "upload"],
    FILE_DOWNLOADED: ["File opened or downloaded", "download"],
    FILE_RENAMED: ["File renamed", "edit"],
    FILE_DELETED: ["File deleted", "trash"],
};

/** {text, icon, bad}; an event this page doesn't know yet is shown with its plain name. */
export function eventInfo(type) {
    const [text, icon, bad = false] = Object.hasOwn(EVENTS, type) ? EVENTS[type] : [type, "log"];
    return { text, icon, bad };
}

const UNKNOWN = "Unknown";

/** Browser and system are only a guess of the server, both can be "Unknown". */
export function deviceName({ browser, system }) {
    return [browser, system].filter((part) => part !== UNKNOWN).join(", ") || "Unknown device";
}
