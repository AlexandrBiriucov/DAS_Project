// Login page (index.html).
import { api } from "../api.js";
import { $, hideMessage, setBusy, showMessage } from "../dom.js";

const FILES_PAGE = "/files.html";

const form = $("#login-form");
const errorBox = $("#form-error");
const infoBox = $("#form-info");
const submit = $("button[type=submit]", form);

// coming from the register page: a harmless flag in the URL, never the email or password
if (new URLSearchParams(window.location.search).get("registered") === "1") {
    showMessage(infoBox, "Account created. You can log in now.", "success");
}

// already logged in (session still valid): go straight to the files
api.me({ redirectOn401: false })
    .then(() => window.location.replace(FILES_PAGE))
    .catch(() => {});

form.addEventListener("submit", async (event) => {
    event.preventDefault();
    hideMessage(errorBox);
    hideMessage(infoBox);

    const email = form.elements.email.value.trim();
    const password = form.elements.password.value;

    setBusy(submit, true, "Logging in…");
    try {
        await api.login(email, password);
        window.location.assign(FILES_PAGE);
    } catch (error) {
        // the server's own message, e.g. "Invalid credentials" (same for unknown email and wrong password)
        showMessage(errorBox, error.message);
        form.elements.password.value = "";
        form.elements.password.focus();
        setBusy(submit, false);
    }
});
