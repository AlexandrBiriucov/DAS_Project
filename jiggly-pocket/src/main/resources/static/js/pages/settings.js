// Settings page (settings.html): account, theme, sound and motion, two-factor authentication (2FA) on and off.
// The server checks everything (session, CSRF, password, codes, replay); this page only shows the forms
// and the server's own messages.
import { api, goToLogin } from "../api.js";
import { deleteCard } from "../components/account-cards.js";
import { feelSettings } from "../components/feel-settings.js";
import { passwordCard } from "../components/password-card.js";
import { setupPasswordToggles } from "../components/password-toggle.js";
import { clearQrCode, drawQrCode } from "../components/qr-code.js";
import { sessionsCard } from "../components/sessions-card.js";
import { renderSidebar } from "../components/sidebar.js";
import { themePicker } from "../components/theme-picker.js";
import { $, hideMessage, setBusy, showMessage } from "../dom.js";
import { FEATURES } from "../features.js";
import { setupViews } from "../router.js";
import { setupSounds } from "../sound.js";
import { userViews } from "./views.js";

setupSounds();

const NOT_LOGGED_IN = "Not logged in";
const ALREADY_ENABLED = "2FA is already enabled";
const NOT_ENABLED = "2FA is not enabled";
const NO_SETUP = "No 2FA setup in progress";

const status = $("#two-factor");
const statusText = $("#two-factor-text");
const info = $("#two-factor-info");
const errorBox = $("#two-factor-error");

const setupStart = $("#setup-start");
const setupButton = $("#setup-button");
const setupStep = $("#setup-step");
const setupSecret = $("#setup-secret");
const setupQr = $("#setup-qr");
const confirmForm = $("#confirm-form");
const confirmButton = $("button[type=submit]", confirmForm);
const cancelButton = $("#setup-cancel");
const disableForm = $("#disable-form");
const disableButton = $("button[type=submit]", disableForm);
setupPasswordToggles(disableForm);
let reloadSessions = () => {};   // set in start()
let twoFactorOn = false;

function clearMessages() {
    hideMessage(info);
    hideMessage(errorBox);
}

/** "JBSWY3DPEHPK3PXP..." → "JBSW Y3DP EHPK 3PXP ...": easier to read and type. Apps ignore the spaces. */
function groupedSecret(secret) {
    return secret.match(/.{1,4}/g).join(" ");
}

/** Removes the secret (text and QR code) from the page after confirm or cancel. It was never stored anywhere else. */
function forgetSecret() {
    setupSecret.textContent = "";
    clearQrCode(setupQr);
    confirmForm.reset();
    setupStep.hidden = true;
}

/** Shows the right part of the 2FA card: "Turn on" button (off) or the "Turn off" form (on). */
function showState(enabled) {
    twoFactorOn = enabled;
    forgetSecret();
    disableForm.reset();
    status.classList.toggle("is-off", !enabled);
    statusText.textContent = enabled ? "2FA is on: logging in needs your password and a code." : "2FA is off.";
    setupStart.hidden = enabled;
    disableForm.hidden = !enabled;
}

/** After a refused request: the session may have ended (go to login), or the state changed in another tab. */
async function handleError(error) {
    if (error.status === 401 && error.message === NOT_LOGGED_IN) {
        goToLogin();
        return;
    }
    showMessage(errorBox, error.message);
    if (error.message === ALREADY_ENABLED || error.message === NOT_ENABLED || error.message === NO_SETUP) {
        const me = await api.me();
        showState(me.twoFactorEnabled);
    }
}

// ---------- turn on: step 1, setup ----------

setupButton.addEventListener("click", async () => {
    clearMessages();
    setBusy(setupButton, true, "Starting…");
    try {
        const { otpauthUrl, secret } = await api.setupTwoFactor();
        drawQrCode(setupQr, otpauthUrl);   // drawn here in the browser, never sent to a QR service
        setupSecret.textContent = groupedSecret(secret);
        setupStart.hidden = true;
        setupStep.hidden = false;
        confirmForm.elements.code.focus();
    } catch (error) {
        await handleError(error);
    } finally {
        setBusy(setupButton, false);
    }
});

// ---------- turn on: step 2, confirm with a code ----------

confirmForm.addEventListener("submit", async (event) => {
    event.preventDefault();
    clearMessages();
    setBusy(confirmButton, true, "Checking…");
    try {
        await api.confirmTwoFactor(confirmForm.elements.code.value.trim());
        showState(true);
        showMessage(info, "2FA is on. From now on, logging in asks for a code from your app. All other devices are logged out.", "success");
        reloadSessions();
    } catch (error) {
        confirmForm.elements.code.value = "";
        confirmForm.elements.code.focus();
        await handleError(error);
    } finally {
        setBusy(confirmButton, false);
    }
});

// Cancel: the secret disappears from the page. The server keeps it only as "pending" (2FA stays off),
// and the next "Turn on" replaces it with a new one.
cancelButton.addEventListener("click", () => {
    clearMessages();
    showState(false);
});

// ---------- turn off: password + a new code ----------

disableForm.addEventListener("submit", async (event) => {
    event.preventDefault();
    clearMessages();
    const password = disableForm.elements.password.value;
    const code = disableForm.elements.code.value.trim();
    setBusy(disableButton, true, "Turning off…");
    try {
        await api.disableTwoFactor(password, code);
        showState(false);
        showMessage(info, "2FA is off. Logging in needs only your password. All other devices are logged out.", "success");
        reloadSessions();
    } catch (error) {
        // one message for a wrong password or a wrong code: "Invalid password or code"
        disableForm.reset();
        await handleError(error);
    } finally {
        setBusy(disableButton, false);
    }
});

// ---------- start ----------

async function start() {
    let me;
    try {
        me = await api.me();   // 401 -> api.js sends the user to the login page
    } catch {
        return;
    }
    renderSidebar($("#sidebar"), me);
    $("#account-email").textContent = me.email;
    $("#theme-picker").append(themePicker());
    $("#feel-settings").append(...feelSettings());
    const sessions = sessionsCard();
    reloadSessions = sessions.reload;
    $("#account-cards").append(sessions.card, passwordCard(() => twoFactorOn, sessions.reload), FEATURES.deleteAccount ? deleteCard(me) : "");
    showState(me.twoFactorEnabled);
    setupViews({ own: $("#settings-view"), container: $("#view"), views: userViews(me) });
}

start();
