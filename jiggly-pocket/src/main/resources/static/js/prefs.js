// Small display choices kept in this browser: theme, motion, sound, volume.
// They are cookies (this project uses no other browser storage), hold nothing private, and the server ignores them.
const ONE_YEAR = 60 * 60 * 24 * 365;   // seconds

/** The saved value, or null if there is none. Anyone can edit a cookie: callers must check the value. */
export function readPref(name) {
    const entry = document.cookie.split("; ").find((part) => part.startsWith(`${name}=`));
    return entry ? entry.slice(name.length + 1) : null;
}

/** `value` is always one of our own fixed words or a number, never text typed by the user. */
export function savePref(name, value) {
    document.cookie = `${name}=${value}; Path=/; Max-Age=${ONE_YEAR}; SameSite=Strict`;
}
