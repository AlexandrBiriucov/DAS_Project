// "Show password" buttons. In the HTML each password field looks like this:
//   <div class="password">
//       <input id="x" type="password" ...>
//       <button class="password__toggle" type="button" aria-controls="x" hidden>Show</button>
//   </div>
// The button stays hidden without JS. It only switches the input between type="password" and type="text":
// the password is never copied, stored or sent anywhere by this code. Before the form is sent, every field
// goes back to dots, so the browser never sees a password in a plain text field.

/** Wires every toggle inside `form`. Returns a function that hides all its passwords again. */
export function setupPasswordToggles(form) {
    const toggles = [...form.querySelectorAll(".password__toggle")];
    const hideAll = () => toggles.forEach((button) => setVisible(button, false));

    for (const button of toggles) {
        setVisible(button, false);
        button.hidden = false;
        button.addEventListener("click", () => setVisible(button, button.getAttribute("aria-pressed") !== "true"));
    }
    form.addEventListener("submit", hideAll);
    return hideAll;
}

function setVisible(button, visible) {
    const input = document.getElementById(button.getAttribute("aria-controls"));
    input.type = visible ? "text" : "password";
    button.textContent = visible ? "Hide" : "Show";
    button.setAttribute("aria-pressed", String(visible));
    button.setAttribute("aria-label", visible ? "Hide password" : "Show password");
}
