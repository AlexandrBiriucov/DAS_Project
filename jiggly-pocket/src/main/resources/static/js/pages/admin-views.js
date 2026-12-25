// Admin screens: accounts (real, js/api.js) and the security log (example, js/demo.js).
// Everyone may see these files; the server refuses every /admin request without the role ADMIN and 2FA.
import { api } from "../api.js";
import { confirmDialog } from "../components/dialog.js";
import { sampleToast, toast } from "../components/toast.js";
import { button, card, chip, icon, numberTile, pageHead, tabs } from "../components/ui.js";
import { demo } from "../demo.js";
import { clear, el, formatDate } from "../dom.js";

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

/** Accounts. An admin sees the real ones; `sample` shows the same screen with example data. */
export function usersView(sample) {
    const source = sample ? demo : api;

    async function render(main) {
        let page = 0;
        let request = 0;
        const { input, box } = searchBox("Search by email");
        const problem = el("p", { class: "alert alert--error", attrs: { role: "alert", hidden: true } });
        const numbers = el("div", { class: "number-tiles" });
        const users = el("div", { class: "section" });

        function showProblem(error) {
            // e.g. 403 for an admin without 2FA: the server's text says what to do
            problem.textContent = error.message;
            problem.hidden = false;
        }

        async function drawNumbers() {
            const stats = await source.adminStats();
            clear(numbers);
            numbers.append(numberTile("accounts", stats.users, "users"), numberTile("locked", stats.locked, "lock"),
                numberTile("with 2FA", stats.withTwoFactor, "phone"), numberTile("files", stats.files, "files"));
        }

        async function drawUsers() {
            const mine = ++request;
            const answer = await source.adminUsers(input.value.trim(), page);
            if (mine !== request) {
                return;   // an older search answered late
            }
            clear(users);
            if (answer.users.length === 0) {
                users.append(el("p", { class: "empty", text: "No accounts found." }));
                return;
            }
            const pages = Math.max(1, answer.totalPages);
            const go = (step) => () => {
                page += step;
                reload();
            };
            const previous = button("Previous", { small: true, onClick: go(-1) });
            const next = button("Next", { small: true, onClick: go(1) });
            previous.disabled = page === 0;
            next.disabled = page + 1 >= pages;
            users.append(table(["Email", "Role", "2FA", "Files", "Since", "Status", ""], answer.users.map(userRow)),
                el("div", { class: "actions actions--split" }, previous,
                    el("span", { class: "muted small", text: `Page ${page + 1} of ${pages} · ${answer.totalUsers} accounts` }), next));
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
                ? { title: "Unlock account?", text: `${user.email} can log in again.`, action: "Unlock", kind: "primary", sample }
                : { title: "Lock account?", text: `${user.email} is logged out and can't log in until you unlock the account. The files stay.`, action: "Lock", sample });
            if (!sure) {
                return;
            }
            try {
                await (user.locked ? source.unlockUser(user.id) : source.lockUser(user.id));
                (sample ? sampleToast : toast)(user.locked ? "Account unlocked." : "Account locked.");
            } catch (error) {
                toast(error.message, "error");
            }
            reload();
        }

        async function reload() {
            problem.hidden = true;
            try {
                await Promise.all([drawNumbers(), drawUsers()]);
            } catch (error) {
                showProblem(error);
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

        main.append(pageHead("Users", { sample, note: "You can lock accounts. You can never open anyone's files." }), numbers, box, problem, users);
        await reload();
    }

    return { title: "Users", render };
}

export const securityLogView = {
    title: "Security log",
    async render(main) {
        const entries = await demo.listSecurityLog();
        const { input, box } = searchBox("Search by email");
        const result = el("div", {});
        let kind = "all";

        function draw() {
            const text = input.value.trim().toLowerCase();
            const shown = entries.filter((entry) => entry.account.includes(text)
                && (kind === "all" || entry.kind === kind || (kind === "refused" && !entry.ok)));
            result.replaceChildren(shown.length === 0 ? el("p", { class: "empty", text: "Nothing found." })
                : table(["Time", "Event", "Account", "From", "Result"], shown.map((entry) => el("tr", {},
                    el("td", { text: formatDate(entry.at) }), el("th", { text: entry.event, attrs: { scope: "row" } }),
                    el("td", { text: entry.account }), el("td", { text: entry.from }),
                    el("td", {}, entry.ok ? chip("OK", "ok") : chip("Refused", "bad"))))));
        }

        input.addEventListener("input", draw);
        main.append(pageHead("Security log", { sample: true, note: "Logins and account changes. File names never appear here." }),
            tabs([{ id: "all", label: "All" }, { id: "logins", label: "Logins" }, { id: "refused", label: "Refused" }, { id: "admin", label: "Admin actions" }],
                kind, (id) => {
                    kind = id;
                    draw();
                }), box, card(null, {}, result));
        draw();
    },
};
