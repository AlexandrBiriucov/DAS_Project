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
const LOGIN_AGAIN = `${LOGIN_PAGE}?expired=1`;   // a fixed flag; login.js shows a fixed text for it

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
    window.location.assign(LOGIN_AGAIN);
}

/**
 * One request to the API.
 * options.json  - a value sent as a JSON body
 * options.form  - a FormData body (multipart upload); the browser sets the Content-Type with the boundary
 * options.blob  - true: the answer is a file, returned as a Blob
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
    if (options.blob) {
        return response.blob();
    }
    const type = response.headers.get("Content-Type") || "";
    return type.includes("application/json") ? response.json() : null;
}

/**
 * Sends a form and calls onProgress(0..1). fetch() can't tell how much was sent, so this is an XMLHttpRequest;
 * CSRF header, session and errors work as in request().
 */
async function upload(path, form, onProgress) {
    const token = await csrfToken();
    return new Promise((resolve, reject) => {
        const xhr = new XMLHttpRequest();
        xhr.open("POST", path);
        xhr.setRequestHeader("Accept", "application/json");
        if (token) {
            xhr.setRequestHeader(CSRF_HEADER, token);
        }
        xhr.upload.addEventListener("progress", (event) => {
            if (event.lengthComputable) {
                onProgress(event.loaded / event.total);
            }
        });
        xhr.addEventListener("error", () => reject(new ApiError(0, "The server can't be reached. Check your connection and try again.")));
        xhr.addEventListener("load", async () => {
            const response = new Response(xhr.status === 204 ? null : xhr.responseText, { status: xhr.status });
            if (response.ok) {
                resolve(await response.json());
                return;
            }
            if (response.status === 401) {
                goToLogin();
            }
            reject(new ApiError(response.status, await errorMessage(response)));
        });
        xhr.send(form);
    });
}

function eventQuery(kind, page) {
    return new URLSearchParams(kind === "all" ? { page } : { kind, page });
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

    /** 204; all other logins are ended. `code` only with 2FA on. 401 (wrong password or code) is shown by the page. */
    changePassword: (currentPassword, newPassword, code) =>
        request("POST", "/auth/password", { json: { currentPassword, newPassword, code }, redirectOn401: false }),

    /** [{id, browser, system, loggedInAt, lastActiveAt, current}], this login first. The id is not the session id. */
    listSessions: () => request("GET", "/auth/sessions"),
    endSession: (id) => request("DELETE", `/auth/sessions/${encodeURIComponent(id)}`),
    endOtherSessions: () => request("DELETE", "/auth/sessions/others"),

    /**
     * {events: [{type, browser, system, byAdmin, createdAt}], page, total, totalPages}, newest first; the texts are in
     * events.js. kind: "ACCOUNT", "FILES" or "all".
     */
    listActivity: (kind, page) => request("GET", `/auth/activity?${eventQuery(kind, page)}`),

    /** [{id, title, description, createdAt, favourite, folderId}], newest first; folderId is null in no folder. */
    listFiles: () => request("GET", "/files"),

    /** onProgress(0..1) is called while the bytes are sent. */
    uploadFile: (file, description, onProgress) => {
        const form = new FormData();
        form.append("file", file);
        if (description) {
            form.append("description", description);
        }
        return upload("/files/upload", form, onProgress);
    },

    /** 204. `name` without the ending, the server keeps the old one. 400 with a text for the user. */
    renameFile: (id, name) => request("PUT", `/files/${encodeURIComponent(id)}/name`, { json: { name } }),

    /** 204. Sets the star (true) or removes it (false). */
    setFavourite: (id, favourite) => request("PUT", `/files/${encodeURIComponent(id)}/favourite`, { json: { favourite } }),

    deleteFile: (id) => request("DELETE", `/files/${encodeURIComponent(id)}`),

    /** 204. Puts the file into a folder; null takes it out again. 404 also if the folder is gone. */
    moveFile: (id, folderId) => (folderId === null
        ? request("DELETE", `/files/${encodeURIComponent(id)}/folder`)
        : request("PUT", `/files/${encodeURIComponent(id)}/folder`, { json: { folderId } })),

    // ---------- folders ----------

    /** [{id, name, favourite, createdAt}], sorted by name. */
    listFolders: () => request("GET", "/folders"),

    /** {id}. 400 (bad name) and 409 (name taken, too many folders) with a text for the user; the same for renaming. */
    createFolder: (name) => request("POST", "/folders", { json: { name } }),
    renameFolder: (id, name) => request("PUT", `/folders/${encodeURIComponent(id)}/name`, { json: { name } }),
    setFolderFavourite: (id, favourite) => request("PUT", `/folders/${encodeURIComponent(id)}/favourite`, { json: { favourite } }),

    /** 204. Only the folder: its files stay and are in no folder afterwards. */
    deleteFolder: (id) => request("DELETE", `/folders/${encodeURIComponent(id)}`),

    /** The bytes of a file, for the preview. */
    fileContent: (id) => request("GET", `/files/${encodeURIComponent(id)}`, { blob: true }),

    /** Downloads are a normal link: the server answers with an attachment, the browser saves it. */
    downloadUrl: (id) => `/files/${encodeURIComponent(id)}`,

    // ---------- admin (role ADMIN with 2FA, everyone else gets 403) ----------

    /** {users, locked, withTwoFactor, files, failedLogins}; failedLogins: the last 24 hours */
    adminStats: () => request("GET", "/admin/stats"),

    /** {users: [{id, email, role, locked, twoFactorEnabled, createdAt, fileCount}], page, totalPages, totalUsers} */
    adminUsers: (search, page) => request("GET", `/admin/users?${new URLSearchParams({ search, page })}`),

    /**
     * {events: [{type, userId, email, browser, system, doneBy, createdAt}], page, total, totalPages}; email is null for
     * an unknown account, doneBy is the admin's email or null. kind: "FAILED", "ADMIN" or "all".
     */
    adminEvents: (kind, page) => request("GET", `/admin/events?${eventQuery(kind, page)}`),

    lockUser: (id) => request("POST", `/admin/users/${encodeURIComponent(id)}/lock`),
    unlockUser: (id) => request("POST", `/admin/users/${encodeURIComponent(id)}/unlock`),
};
