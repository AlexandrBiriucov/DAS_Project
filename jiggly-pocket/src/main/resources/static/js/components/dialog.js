// Windows over the page: the browser's own <dialog> (keeps the focus inside, closes with Esc).
import { el } from "../dom.js";
import { button, field, iconButton, sampleBadge } from "./ui.js";

/** Opens a window and returns {close}. onClose runs however it was closed. */
export function openDialog(title, { sample, wide, onClose } = {}, ...children) {
    const node = el("dialog", { class: `dialog${wide ? " dialog--wide" : ""}`, attrs: { "aria-label": title } });
    const close = () => node.close();
    node.append(el("div", { class: "dialog__body" },
        el("div", { class: "card__head" }, el("h2", { class: "section-title", text: title }), sample ? sampleBadge() : null,
            iconButton("close", "Close", { onClick: close, className: "dialog__close" })),
        ...children));
    node.addEventListener("click", (event) => {
        if (event.target === node) {   // the dark area around the window
            close();
        }
    });
    node.addEventListener("close", () => {
        node.remove();
        onClose?.();
    });
    document.body.append(node);
    node.showModal();
    return { close };
}

/** Asks before something that can't be undone. Resolves to true only for the action button. */
export function confirmDialog({ title, text, action, sample, kind = "danger" }) {
    return new Promise((resolve) => {
        let yes = false;
        const dialog = openDialog(title, { sample, onClose: () => resolve(yes) },
            el("p", { class: "muted dialog__text", text }),
            el("div", { class: "actions actions--end" },
                button("Cancel", { onClick: () => dialog.close() }),
                button(action, {
                    kind, onClick: () => {
                        yes = true;
                        dialog.close();
                    },
                })));
    });
}

/** One text field. Resolves to the trimmed text, or null when cancelled. */
export function askText({ title, label, value = "", action, sample }) {
    return new Promise((resolve) => {
        let result = null;
        const input = field(label, { name: "text", value, required: true, maxlength: 255, autocomplete: "off" });
        const form = el("form", { class: "form", attrs: { method: "dialog" } }, input,
            el("div", { class: "actions actions--end" },
                button("Cancel", { onClick: () => dialog.close() }), button(action, { kind: "primary", type: "submit" })));
        form.addEventListener("submit", () => {
            result = form.elements.text.value.trim() || null;
        });
        const dialog = openDialog(title, { sample, onClose: () => resolve(result) }, form);
        form.elements.text.select();
    });
}
