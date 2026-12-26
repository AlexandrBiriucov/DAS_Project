// Settings card "Where you're logged in": every login of this account; other devices can be logged out.
import { api } from "../api.js";
import { clear, el, formatDate } from "../dom.js";
import { toast } from "./toast.js";
import { button, card, chip, list, plainIcon, row } from "./ui.js";

const UNKNOWN = "Unknown";

/** Browser and system are only a guess of the server, both can be "Unknown". */
function deviceName({ browser, system }) {
    return [browser, system].filter((part) => part !== UNKNOWN).join(", ") || "Unknown device";
}

/**
 * Returns {card, reload}. Call reload() after everything that ends other logins (password, 2FA): the server also
 * gives this login a new id then, so the ids shown before are worthless.
 */
export function sessionsCard() {
    const box = el("div", { class: "section" });

    async function reload() {
        try {
            const logins = await api.listSessions();
            clear(box);
            box.append(list(logins.map(loginRow), ""), logins.length > 1 ? othersButton() : "");
        } catch (error) {
            box.replaceChildren(el("p", { class: "alert alert--error", text: error.message, attrs: { role: "alert" } }));
        }
    }

    function loginRow(login) {
        return row({
            left: plainIcon("device"), title: deviceName(login),
            sub: `Logged in ${formatDate(login.loggedInAt)} · ${login.current ? "active now" : `last active ${formatDate(login.lastActiveAt)}`}`,
        }, login.current ? chip("This device", "ok")
            : button("Log out", { small: true, onClick: (node) => end(node, () => api.endSession(login.id), "Device logged out.") }));
    }

    function othersButton() {
        return el("div", { class: "actions" }, button("Log out all others", {
            kind: "danger", onClick: (node) => end(node, api.endOtherSessions, "All other devices are logged out."),
        }));
    }

    async function end(node, request, message) {
        node.disabled = true;
        try {
            await request();
            toast(message);
        } catch (error) {
            toast(error.status === 404 ? "This device was already logged out." : error.message, "error");
        }
        await reload();
    }

    reload();
    return { card: card("Where you're logged in", {}, box), reload };
}
