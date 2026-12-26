// Settings card "Password": the window to change it. The server checks everything; here only the typo check.
import { api, goToLogin } from "../api.js";
import { el, hideMessage, setBusy, showMessage } from "../dom.js";
import { openDialog } from "./dialog.js";
import { setupPasswordToggles } from "./password-toggle.js";
import { toast } from "./toast.js";
import { button, card, field, passwordField } from "./ui.js";

const NOT_LOGGED_IN = "Not logged in";

/** hasTwoFactor() → is 2FA on right now? Then a code is needed too. onChanged() is called after a successful change. */
export function passwordCard(hasTwoFactor, onChanged) {
    return card("Password", {},
        el("p", { class: "muted", text: "After a change, all other devices are logged out." }),
        el("div", { class: "actions" }, button("Change password", { onClick: () => openPasswordDialog(hasTwoFactor(), onChanged) })));
}

function openPasswordDialog(withCode, onChanged) {
    const problem = el("p", { class: "alert", attrs: { role: "alert", hidden: true } });
    const submit = button("Change password", { kind: "primary", type: "submit" });
    const form = el("form", { class: "form", attrs: { method: "post" } }, problem,
        passwordField("Current password", { name: "current", autocomplete: "current-password" }),
        passwordField("New password", { name: "next", autocomplete: "new-password", minlength: 8 }),
        passwordField("New password again", { name: "again", autocomplete: "new-password", minlength: 8 }),
        withCode ? field("Code from your authenticator app", {
            type: "text", name: "code", inputmode: "numeric", autocomplete: "one-time-code",
            pattern: "[0-9]{6}", minlength: 6, maxlength: 6, required: true,
        }) : null,
        el("div", { class: "actions actions--end" }, submit));
    const { current, next, again, code } = form.elements;

    form.addEventListener("submit", async (event) => {
        event.preventDefault();
        hideMessage(problem);
        if (next.value !== again.value) {
            showMessage(problem, "The two new passwords are not the same.");
            again.focus();
            return;
        }
        setBusy(submit, true, "Changing…");
        try {
            await api.changePassword(current.value, next.value, code?.value);
            dialog.close();   // removes the form and the typed passwords from the page
            toast("Password changed. All other devices are logged out.");
            onChanged();
        } catch (error) {
            if (error.status === 401 && error.message === NOT_LOGGED_IN) {
                goToLogin();
                return;
            }
            // "Current password is wrong", a rule for the new one, or "Too many attempts. Try again in ..."
            const hint = withCode && error.status === 401 ? ". A code works only once: use the next one from the app." : "";
            showMessage(problem, error.message + hint);
            setBusy(submit, false);
            if (error.status === 401) {
                current.value = "";
                if (code) {
                    code.value = "";
                }
                current.focus();
            }
        }
    });
    const dialog = openDialog("Change password", {}, form);
    setupPasswordToggles(form);   // needs the form to be on the page
    current.focus();
}
