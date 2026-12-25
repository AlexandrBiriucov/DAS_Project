// Settings cards whose backend doesn't exist yet: sessions, change password, delete account. Data from js/demo.js.
import { demo } from "../demo.js";
import { clear, el, formatDate } from "../dom.js";
import { openDialog } from "./dialog.js";
import { sampleToast } from "./toast.js";
import { button, card, chip, field, list, plainIcon, row } from "./ui.js";

export async function accountCards(me) {
    return [await sessionsCard(), passwordCard(), deleteCard(me)];
}

async function sessionsCard() {
    const box = el("div", { class: "section" });
    async function draw() {
        const sessions = await demo.listSessions();
        clear(box);
        box.append(list(sessions.map((session) => row({
            left: plainIcon("device"), title: session.device,
            sub: `${session.place} · ${session.current ? "active now" : formatDate(session.lastActive)}`,
        }, session.current ? chip("This device", "ok") : button("Log out", {
            small: true, onClick: async () => {
                await demo.endSession(session.id);
                await draw();
                sampleToast("Device logged out.");
            },
        }))), ""));
        if (sessions.length > 1) {
            box.append(el("div", { class: "actions" }, button("Log out all others", {
                kind: "danger", onClick: async () => {
                    await demo.endOtherSessions();
                    await draw();
                    sampleToast("All other devices logged out.");
                },
            })));
        }
    }
    await draw();
    return card("Where you're logged in", { sample: true }, box);
}

/** A form that isn't connected: it must not look as if a typed password did something. */
function notConnected(submitText, fields, kind) {
    const form = el("form", { class: "form", attrs: { method: "post" } },
        el("p", { class: "alert alert--error", text: "This form isn't connected yet. Don't type a real password." }),
        ...fields, el("div", { class: "actions actions--end" }, button(submitText, { kind, type: "submit" })));
    form.addEventListener("submit", (event) => {
        event.preventDefault();
        form.reset();
        form.closest("dialog").close();
        sampleToast("Your account was not changed.");
    });
    return form;
}

const password = (label, name) => field(label, { type: "password", name, required: true, maxlength: 128, autocomplete: "off" });

function passwordCard() {
    return card("Password", { sample: true },
        el("p", { class: "muted", text: "After a change, all other devices are logged out." }),
        el("div", { class: "actions" }, button("Change password", {
            onClick: () => openDialog("Change password", { sample: true }, notConnected("Change password",
                [password("Current password", "current"), password("New password", "next"), password("New password again", "again")], "primary")),
        })));
}

function deleteCard(me) {
    return card("Delete account", { sample: true },
        el("p", { class: "muted", text: "Deletes your account and all your files. This can't be undone." }),
        el("div", { class: "actions" }, button("Delete account", {
            kind: "danger", iconName: "trash",
            onClick: () => openDialog("Delete account", { sample: true }, notConnected("Delete for good",
                [field(`Type ${me.email} to confirm`, { type: "text", name: "email", required: true, maxlength: 254, autocomplete: "off" }),
                    password("Password", "password")], "danger")),
        })));
}
