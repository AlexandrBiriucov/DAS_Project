// The "..." button with a small menu.
import { el } from "../dom.js";
import { icon, iconButton } from "./ui.js";

let closeOpenMenu = null;

document.addEventListener("click", (event) => {
    if (closeOpenMenu && !event.target.closest(".menu")) {
        closeOpenMenu();
    }
});
document.addEventListener("keydown", (event) => {
    if (event.key === "Escape") {
        closeOpenMenu?.();
    }
});

/** items: [{icon, label, danger, onClick}] */
export function menuButton(label, items) {
    const list = el("div", { class: "menu__list", attrs: { hidden: true } }, ...items.map((item) => {
        const entry = el("button", { class: `menu__item${item.danger ? " menu__item--danger" : ""}`, attrs: { type: "button" } },
            icon(item.icon), item.label);
        entry.addEventListener("click", () => {
            close();
            item.onClick();
        });
        return entry;
    }));
    const opener = iconButton("more", label, { onClick: () => (list.hidden ? open() : close()) });
    opener.setAttribute("aria-expanded", "false");

    function open() {
        closeOpenMenu?.();
        list.hidden = false;
        opener.setAttribute("aria-expanded", "true");
        closeOpenMenu = close;
        list.firstElementChild.focus();
    }

    function close() {
        const hadFocus = list.contains(document.activeElement);
        list.hidden = true;
        opener.setAttribute("aria-expanded", "false");
        closeOpenMenu = null;
        if (hadFocus) {
            opener.focus();
        }
    }

    return el("div", { class: "menu" }, opener, list);
}
