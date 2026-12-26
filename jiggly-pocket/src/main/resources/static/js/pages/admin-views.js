// Admin screens: accounts and the security log.
// Everyone may see these files; the server refuses every /admin request without the role ADMIN and 2FA.
import { api } from "../api.js";
import { confirmDialog } from "../components/dialog.js";
import { toast } from "../components/toast.js";
import { alertBox, button, card, chip, icon, numberTile, pageHead, pager, tabs } from "../components/ui.js";
import { clear, el, formatDate } from "../dom.js";
import { deviceName, eventInfo } from "../events.js";

const SEARCH_DELAY = 300;   // ms after the last key, so not every letter is a request

function table(heads, rows) {
    return el("div", { class: "table-box" }, el("table", { class: "table" },
        el("thead", {}, el("tr", {}, ...heads.map((text) => el("th", { text, attrs: { scope: "col" } })))),
        el("tbody", {}, ...rows)));
}

function searchBox(placeholder) {
    const input = el("input", { class: "search__input", attrs: { type: "search", placeholder, "aria-label": placeholder, maxlength: 254, autocomplete: "off" } });
    return { input, box: el("label", { class: "search" }, icon("search"), input) };
}

export const usersView = { title: "Users", render: renderUsers };

async function renderUsers(main) {
    let page = 0;
    let request = 0;
    const { input, box } = searchBox("Search by email");
    const problem = el("div", {});
    const numbers = el("div", { class: "number-tiles" });
    const users = el("div", { class: "section" });

    async function drawNumbers() {
        const stats = await api.adminStats();
        clear(numbers);
        numbers.append(numberTile("accounts", stats.users, "users"), numberTile("locked", stats.locked, "lock"),
            numberTile("with 2FA", stats.withTwoFactor, "phone"), numberTile("files", stats.files, "files"),
            numberTile("failed logins in 24 hours", stats.failedLogins, "alert"));
    }

    async function drawUsers() {
        const mine = ++request;
        const answer = await api.adminUsers(input.value.trim(), page);
        if (mine !== request) {
            return;   // an older search answered late
        }
        clear(users);
        if (answer.users.length === 0) {
            users.append(el("p", { class: "empty", text: "No accounts found." }));
            return;
        }
        const onGo = (other) => {
            page = other;
            reload();
        };
        users.append(table(["Email", "Role", "2FA", "Files", "Since", "Status", ""], answer.users.map(userRow)),
            pager({ page, totalPages: answer.totalPages, onGo }) ?? "");
    }

    function userRow(user) {
        const cell = (...content) => el("td", {}, ...content);
        return el("tr", {}, el("th", { text: user.email, attrs: { scope: "row" } }),
            cell(user.role === "ADMIN" ? "Admin" : "User"), cell(user.twoFactorEnabled ? "On" : "Off"), cell(user.fileCount),
            cell(formatDate(user.createdAt)), cell(user.locked ? chip("Locked", "bad") : chip("Active", "ok")),
            cell(user.role === "ADMIN" ? null : button(user.locked ? "Unlock" : "Lock",
                { small: true, kind: user.locked ? null : "danger", onClick: () => change(user) })));
    }

    async function change(user) {
        const sure = await confirmDialog(user.locked
            ? { title: "Unlock account?", text: `${user.email} can log in again.`, action: "Unlock", kind: "primary" }
            : { title: "Lock account?", text: `${user.email} is logged out and can't log in until you unlock the account. The files stay.`, action: "Lock" });
        if (!sure) {
            return;
        }
        try {
            await (user.locked ? api.unlockUser(user.id) : api.lockUser(user.id));
            toast(user.locked ? "Account unlocked." : "Account locked.");
        } catch (error) {
            toast(error.message, "error");
        }
        reload();
    }

    async function reload() {
        clear(problem);
        try {
            await Promise.all([drawNumbers(), drawUsers()]);
        } catch (error) {
            problem.replaceChildren(problemBox(error));
        }
    }

    let timer = 0;
    input.addEventListener("input", () => {
        window.clearTimeout(timer);
        timer = window.setTimeout(() => {
            page = 0;
            reload();
        }, SEARCH_DELAY);
    });

    main.append(pageHead("Users", { note: "You can lock accounts. You can never open anyone's files." }), numbers, box, problem, users);
    await reload();
}

const LOG_TABS = [{ id: "all", label: "All" }, { id: "FAILED", label: "Failed attempts" }, { id: "ADMIN", label: "Admin actions" }];

export const securityLogView = { title: "Security log", render: renderSecurityLog };

async function renderSecurityLog(main) {
    const box = el("div", { class: "section" });
    let request = 0;

    async function load(kind, page) {
        const mine = ++request;
        let content;
        try {
            const { events, totalPages } = await api.adminEvents(kind, page);
            content = [
                events.length === 0 ? el("p", { class: "empty", text: "Nothing found." })
                    : table(["Time", "Event", "Account", "From", "Result"], events.map(eventRow)),
                pager({ page, totalPages, onGo: (other) => load(kind, other) })];
        } catch (error) {
            content = [problemBox(error)];
        }
        if (mine === request) {   // otherwise another tab was clicked meanwhile
            box.replaceChildren(...content.filter(Boolean));
        }
    }

    main.append(pageHead("Security log", { note: "Failed attempts and what admins did, of the last 90 days. Normal logins and files of other people never appear here." }),
        tabs(LOG_TABS, "all", (kind) => load(kind, 0)), card(null, {}, box));
    await load("all", 0);
}

function eventRow(event) {
    const { text, bad } = eventInfo(event.type);
    return el("tr", {},
        el("td", { text: formatDate(event.createdAt) }), el("th", { text, attrs: { scope: "row" } }),
        el("td", { text: event.email ?? "Unknown account" }), el("td", { text: event.doneBy ?? deviceName(event) }),
        el("td", {}, bad ? chip("Refused", "bad") : chip("Done", "ok")));
}

/** The server's text says what is missing (e.g. 2FA, 403); the settings are where an admin turns it on. */
function problemBox(error) {
    const box = alertBox(error.message);
    if (error.status === 403) {
        box.append(" ", el("a", { text: "Open Settings", attrs: { href: "/settings.html" } }));
    }
    return box;
}
