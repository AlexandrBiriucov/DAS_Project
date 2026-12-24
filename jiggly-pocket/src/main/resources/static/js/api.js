// The only file that talks to the server. Every page imports `api` from here.
//
// - same-origin requests only, the browser sends the HttpOnly session cookie by itself
//   (JS never sees or stores it)
// - every non-GET request carries the CSRF token: read from the XSRF-TOKEN cookie, sent as X-XSRF-TOKEN
// - server errors {"error": "..."} become an ApiError with the server's own message
// - 401 (not logged in) sends the user to the login page, unless the caller handles it
//
// A new endpoint = one new function in `api` at the bottom of this file.

const CSRF_COOKIE = "XSRF-TOKEN";
const CSRF_HEADER = "X-XSRF-TOKEN";
const LOGIN_PAGE = "/";

/** An error answer from the server; `message` is the server's text, `status` the HTTP status (0 = no answer). */
export class ApiError extends Error {
    constructor(status, message) {
        super(message);
        this.name = "ApiError";
        this.status = status;
    }
}

function readCookie(name) {
    for (const part of document.cookie.split(";")) {
        const [key, ...rest] = part.trim().split("=");
        if (key === name) {
            const value = decodeURIComponent(rest.join("="));
            return value === "" ? null : value;
        }
    }
    return null;
}

/** The current CSRF token; asks the server for one first if there is none (first visit, after logout). */
async function csrfToken() {
    let token = readCookie(CSRF_COOKIE);
    if (!token) {
        await fetch("/auth/csrf", { credentials: "same-origin", cache: "no-store" });
        token = readCookie(CSRF_COOKIE);
    }
    return token;
}

async function errorMessage(response) {
    try {
        const data = await response.json();
        if (data && typeof data.error === "string" && data.error !== "") {
            return data.error;
        }
    } catch {
        // not JSON: fall through to the generic text
    }
    return `Request failed (HTTP ${response.status})`;
}

export function goToLogin() {
    window.location.assign(LOGIN_PAGE);
}

/**
 * One request to the API.
 * options.json  - a value sent as a JSON body
 * options.form  - a FormData body (multipart upload); the browser sets the Content-Type with the boundary
 * options.redirectOn401 - default true; false lets the caller show the 401 message itself (login form)
 */
async function request(method, path, options = {}) {
    const { json, form, redirectOn401 = true } = options;
    const headers = { Accept: "application/json" };
    let body;
    if (json !== undefined) {
        headers["Content-Type"] = "application/json";
        body = JSON.stringify(json);
    } else if (form !== undefined) {
        body = form;
    }
    if (method !== "GET") {
        const token = await csrfToken();
        if (token) {
            headers[CSRF_HEADER] = token;
        }
    }

    let response;
    try {
        response = await fetch(path, { method, headers, body, credentials: "same-origin", cache: "no-store" });
    } catch {
        throw new ApiError(0, "The server can't be reached. Check your connection and try again.");
    }

    if (response.status === 401 && redirectOn401) {
        goToLogin();
    }
    if (!response.ok) {
        throw new ApiError(response.status, await errorMessage(response));
    }
    if (response.status === 204) {
        return null;
    }
    const type = response.headers.get("Content-Type") || "";
    return type.includes("application/json") ? response.json() : null;
}

export const api = {
    csrf: () => request("GET", "/auth/csrf"),

    register: (email, password) =>
        request("POST", "/auth/register", { json: { email, password }, redirectOn401: false }),

    /** {id} when logged in, or {twoFactorRequired: true}: password OK, but NOT logged in until verifyTwoFactor. */
    login: (email, password) =>
        request("POST", "/auth/login", { json: { email, password }, redirectOn401: false }),

    /** Second login step for users with 2FA: the 6-digit code from the authenticator app → {id}. */
    verifyTwoFactor: (code) =>
        request("POST", "/auth/2fa/verify", { json: { code }, redirectOn401: false }),

    /** The server clears the session and the CSRF token; a fresh token is fetched right after. */
    logout: async () => {
        try {
            await request("POST", "/auth/logout", { redirectOn401: false });
        } finally {
            await request("GET", "/auth/csrf").catch(() => null);
        }
    },

    /** {id, email, role, twoFactorEnabled} of the logged-in user. */
    me: (options = {}) => request("GET", "/auth/me", options),

    /** Starts turning 2FA on → {otpauthUrl, secret}. The secret is shown once and never stored by the page. */
    setupTwoFactor: () => request("POST", "/auth/2fa/setup"),

    /** Turns 2FA on with a code from the app (204). 400 "Invalid code" / "No 2FA setup in progress". */
    confirmTwoFactor: (code) => request("POST", "/auth/2fa/confirm", { json: { code } }),

    /** Turns 2FA off (204). 401 "Invalid password or code" is handled by the page, not a redirect. */
    disableTwoFactor: (password, code) =>
        request("POST", "/auth/2fa/disable", { json: { password, code }, redirectOn401: false }),

    /** [{id, title, description, createdAt}], newest first. */
    listFiles: () => request("GET", "/files"),

    uploadFile: (file, description) => {
        const form = new FormData();
        form.append("file", file);
        if (description) {
            form.append("description", description);
        }
        return request("POST", "/files/upload", { form });
    },

    deleteFile: (id) => request("DELETE", `/files/${encodeURIComponent(id)}`),

    /** Downloads are a normal link: the server answers with an attachment, the browser saves it. */
    downloadUrl: (id) => `/files/${encodeURIComponent(id)}`,
};
