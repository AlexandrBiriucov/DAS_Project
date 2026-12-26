// "Rename file" window. Only the name can be changed: the ending (.png, .pdf, ...) is shown next to the field, and the
// server takes it from the old name in any case.
import { api } from "../api.js";
import { el, hideMessage, setBusy, showMessage } from "../dom.js";
import { splitName } from "../file-types.js";
import { openDialog } from "./dialog.js";
import { toast } from "./toast.js";
import { button } from "./ui.js";

const MAX_LENGTH = 255;   // with the ending, same as on the server

/** onRenamed() is called after a successful change. */
export function openRenameDialog(file, onRenamed) {
    const [name, ending] = splitName(file.title);
    const problem = el("p", { class: "alert", attrs: { role: "alert", hidden: true } });
    const input = el("input", { attrs: { name: "name", value: name, required: true, maxlength: MAX_LENGTH - ending.length, autocomplete: "off" } });
    const submit = button("Rename", { kind: "primary", type: "submit" });
    const form = el("form", { class: "form", attrs: { method: "post" } }, problem,
        el("label", { class: "field" }, el("span", { class: "field__label", text: "New name" }),
            el("span", { class: "field__row" }, input, ending ? el("span", { class: "field__ending", text: ending }) : null)),
        el("div", { class: "actions actions--end" }, button("Cancel", { onClick: () => dialog.close() }), submit));

    form.addEventListener("submit", async (event) => {
        event.preventDefault();
        hideMessage(problem);
        if (input.value.trim() === name) {
            dialog.close();   // nothing changed
            return;
        }
        setBusy(submit, true, "Renaming…");
        try {
            await api.renameFile(file.id, input.value);
            dialog.close();
            toast("File renamed.");
            onRenamed();
        } catch (error) {
            showMessage(problem, error.message);   // the server's rule, e.g. no slashes, or "Not found"
            setBusy(submit, false);
            input.focus();
        }
    });
    const dialog = openDialog("Rename file", {}, form);
    input.select();
}
