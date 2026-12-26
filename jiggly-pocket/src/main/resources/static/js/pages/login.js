// Login page (index.html).
// Two steps for users with 2FA: 1) email + password, 2) the 6-digit code from the authenticator app.
// Users without 2FA are logged in after step 1, exactly as before.
import { api } from "../api.js";
import { setupPasswordToggles } from "../components/password-toggle.js";
import { $, hideMessage, setBusy, showMessage } from "../dom.js";
import { setupViews } from "../router.js";
import { setupSounds } from "../sound.js";
import { PUBLIC_VIEWS } from "./public-views.js";

setupSounds();

const FILES_PAGE = "/files.html";

// the server's fixed messages for the code step (see "API contract" in CLAUDE.md)
const INVALID_CODE = "Invalid code";      // wrong or already used code: stay on the code form
const LOG_IN_FIRST = "Log in first";      // expired, 5 wrong codes, or no password step: start again
const ACCOUNT_LOCKED = "Account locked";  // an admin locked the account during the login: start again

const title = $("#login-title");
const loginForm = $("#login-form");
const codeForm = $("#code-form");
const loginSwitch = $("#login-switch");
const codeSwitch = $("#code-switch");
const errorBox = $("#form-error");
const infoBox = $("#form-info");
const loginSubmit = $("button[type=submit]", loginForm);
const codeSubmit = $("button[type=submit]", codeForm);
const hidePassword = setupPasswordToggles(loginForm);

// coming from the register page: a harmless flag in the URL, never the email or password
if (new URLSearchParams(window.location.search).get("registered") === "1") {
    showMessage(infoBox, "Account created. You can log in now.", "success");
}

// api.js sent the user here after a 401: again only a flag, the text is fixed
if (new URLSearchParams(window.location.search).get("expired") === "1") {
    showMessage(infoBox, "Please log in. Your session has ended or you weren't logged in.", "success");
}

setupViews({ own: $("#login-view"), container: $("#view"), views: PUBLIC_VIEWS });

// already logged in (session still valid): go straight to the files
api.me({ redirectOn401: false })
    .then(() => {
        if ($("#view").hidden) {   // the start page and a shared link are for everyone
            window.location.replace(FILES_PAGE);
        }
    })
    .catch(() => {});

function clearMessages() {
    hideMessage(errorBox);
    hideMessage(infoBox);
}

/** Step 2: the password was right, the server now waits for the code. The password is gone from the page. */
function showCodeStep() {
    hidePassword();
    loginForm.elements.password.value = "";
    loginForm.hidden = true;
    loginSwitch.hidden = true;
    codeForm.hidden = false;
    codeSwitch.hidden = false;
    title.textContent = "Enter code";
    codeForm.elements.code.value = "";
    codeForm.elements.code.focus();
}

/** Back to step 1 (also when the server says "Log in first"). The email stays filled in. */
function showPasswordStep() {
    codeForm.elements.code.value = "";
    codeForm.hidden = true;
    codeSwitch.hidden = true;
    loginForm.hidden = false;
    loginSwitch.hidden = false;
    title.textContent = "Log in";
    setBusy(loginSubmit, false);
    loginForm.elements.password.focus();
}

loginForm.addEventListener("submit", async (event) => {
    event.preventDefault();
    clearMessages();

    const email = loginForm.elements.email.value.trim();
    const password = loginForm.elements.password.value;

    setBusy(loginSubmit, true, "Logging in…");
    try {
        const result = await api.login(email, password);
        if (result && result.twoFactorRequired === true) {
            // NOT logged in yet: only a "pending 2FA" marker exists in the new session
            setBusy(loginSubmit, false);
            showCodeStep();
            return;
        }
        window.location.assign(FILES_PAGE);
    } catch (error) {
        // the server's own message, e.g. "Invalid credentials" (same for unknown email and wrong password)
        showMessage(errorBox, error.message);
        loginForm.elements.password.value = "";
        loginForm.elements.password.focus();
        setBusy(loginSubmit, false);
    }
});

codeForm.addEventListener("submit", async (event) => {
    event.preventDefault();
    clearMessages();

    const code = codeForm.elements.code.value.trim();

    setBusy(codeSubmit, true, "Checking…");
    try {
        await api.verifyTwoFactor(code);
        window.location.assign(FILES_PAGE);
    } catch (error) {
        setBusy(codeSubmit, false);
        if (error.status === 401 && error.message === LOG_IN_FIRST) {
            // the server removed the marker: the password step must be done again
            showPasswordStep();
            showMessage(errorBox, `${error.message}. Enter your password again.`);
            return;
        }
        if (error.message === ACCOUNT_LOCKED) {
            showPasswordStep();
            showMessage(errorBox, error.message);
            return;
        }
        // "Invalid code" (wrong or already used), 400 for a malformed code, network errors: stay here
        const hint = error.message === INVALID_CODE ? ". Wait for the next code in the app and try again." : "";
        showMessage(errorBox, error.message + hint);
        codeForm.elements.code.value = "";
        codeForm.elements.code.focus();
    }
});

// "Back to password": a normal link to "/" (works without JS too); with JS, switch back without reloading
$("#code-back").addEventListener("click", (event) => {
    event.preventDefault();
    clearMessages();
    showPasswordStep();
});
