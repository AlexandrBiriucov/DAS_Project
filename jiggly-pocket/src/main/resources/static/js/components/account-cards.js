// Settings card whose backend doesn't exist yet: delete account. Nothing here talks to the server.
import { el } from "../dom.js";
import { openDialog } from "./dialog.js";
import { sampleToast } from "./toast.js";
import { button, card, field } from "./ui.js";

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

export function deleteCard(me) {
    return card("Delete account", { sample: true },
        el("p", { class: "muted", text: "Deletes your account and all your files. This can't be undone." }),
        el("div", { class: "actions" }, button("Delete account", {
            kind: "danger", iconName: "trash",
            onClick: () => openDialog("Delete account", { sample: true }, notConnected("Delete for good",
                [field(`Type ${me.email} to confirm`, { type: "text", name: "email", required: true, maxlength: 254, autocomplete: "off" }),
                    password("Password", "password")], "danger")),
        })));
}
