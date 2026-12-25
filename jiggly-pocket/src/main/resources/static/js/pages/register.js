// Register page (register.html).
import { api } from "../api.js";
import { setupPasswordToggles } from "../components/password-toggle.js";
import { $, hideMessage, setBusy, showMessage } from "../dom.js";
import { setupSounds } from "../sound.js";

setupSounds();

const form = $("#register-form");
setupPasswordToggles(form);
const errorBox = $("#form-error");
const submit = $("button[type=submit]", form);

form.addEventListener("submit", async (event) => {
    event.preventDefault();
    hideMessage(errorBox);

    const email = form.elements.email.value.trim();
    const password = form.elements.password.value;

    // convenience check only (a typo in the password); the server checks length and everything else
    if (password !== form.elements.confirm.value) {
        showMessage(errorBox, "The two passwords are not the same.");
        form.elements.confirm.focus();
        return;
    }

    setBusy(submit, true, "Creating…");
    try {
        await api.register(email, password);
        window.location.assign("/?registered=1");
    } catch (error) {
        // the server's message: "Email already registered", "Password must be 8 to 128 characters", ...
        showMessage(errorBox, error.message);
        setBusy(submit, false);
    }
});
