// A window with one name field, for renaming and creating. It stays open while the server refuses the name, with the
// server's own text, so nothing has to be typed again.
import { el, hideMessage, setBusy, showMessage } from "../dom.js";
import { openDialog } from "./dialog.js";
import { button } from "./ui.js";

/**
 * save(name) sends the request. Resolves to {name, answer} when it worked, or null: cancelled or nothing changed.
 * `ending` (".png") is only shown behind the field.
 */
export function askName({ title, label, value = "", ending = "", maxlength, action, busyText, save }) {
    return new Promise((resolve) => {
        let result = null;
        const problem = el("p", { class: "alert", attrs: { role: "alert", hidden: true } });
        const input = el("input", { attrs: { name: "name", value, required: true, maxlength, autocomplete: "off" } });
        const submit = button(action, { kind: "primary", type: "submit" });
        const form = el("form", { class: "form", attrs: { method: "post" } }, problem,
            el("label", { class: "field" }, el("span", { class: "field__label", text: label }),
                el("span", { class: "field__row" }, input, ending ? el("span", { class: "field__ending", text: ending }) : null)),
            el("div", { class: "actions actions--end" }, button("Cancel", { onClick: () => dialog.close() }), submit));

        form.addEventListener("submit", async (event) => {
            event.preventDefault();
            hideMessage(problem);
            const name = input.value.trim();
            if (value !== "" && name === value) {
                dialog.close();   // nothing changed
                return;
            }
            setBusy(submit, true, busyText);
            try {
                result = { name, answer: await save(input.value) };
                dialog.close();
            } catch (error) {
                showMessage(problem, error.message);   // the server's rule, e.g. no slashes, or the name is taken
                setBusy(submit, false);
                input.focus();
            }
        });
        const dialog = openDialog(title, { onClose: () => resolve(result) }, form);
        input.select();
    });
}
