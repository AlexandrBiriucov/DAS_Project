// The list of files: checkbox, icon, name, description, date and the buttons of each file.
// Every file name and description is put in with textContent via el(), so a file called
// "<img src=x onerror=alert(1)>.png" is shown as exactly that text.
import { api } from "../api.js";
import { clear, el, formatDate } from "../dom.js";
import { menuButton } from "./menu.js";
import { chip, fileIcon, icon, iconButton } from "./ui.js";

/**
 * Renders `files` into the <ul> `list`. `selected` is a Set of file ids. A file with a `folderName` says where it is.
 * actions: onOpen(file), onSelect(file, checked, row), onStar(file) and onShare(file) (without them no button), menuItems(file) → items for menuButton
 */
export function renderFileList(list, files, selected, actions) {
    clear(list);
    list.append(...files.map((file) => fileRow(file, selected.has(file.id), actions)));
}

function fileRow(file, checked, { onOpen, onSelect, onStar, onShare, menuItems }) {
    const box = el("input", { class: "check", attrs: { type: "checkbox", "aria-label": `Select ${file.title}` } });
    box.checked = checked;
    box.addEventListener("change", () => onSelect(file, box.checked, box.closest("li")));

    const title = el("button", { class: "link-button", text: file.title, attrs: { type: "button", title: "Open preview" } });
    title.addEventListener("click", () => onOpen(file));

    const download = el("a", {
        class: "icon-btn",
        attrs: {
            href: api.downloadUrl(file.id), download: file.title,
            title: "Download", "aria-label": `Download ${file.title}`,
        },
    }, icon("download"));

    return el("li", { class: `file-row file-row--check${checked ? " is-selected" : ""}`, attrs: { "data-id": file.id } },
        box,
        fileIcon(file.title),
        el("div", {},
            el("h3", { class: "file-row__title" }, title),
            file.description ? el("p", { class: "file-row__desc", text: file.description }) : null,
            el("p", { class: "file-row__meta", text: file.folderName ? `${formatDate(file.createdAt)} · in ${file.folderName}` : formatDate(file.createdAt) })),
        el("div", { class: "file-row__actions" },
            file.sharedCount > 0 ? chip(`Shared: ${file.sharedCount}`, "ok") : null,
            onStar && iconButton(file.favourite ? "star-on" : "star", `Favourite: ${file.title}`,
                { pressed: file.favourite, className: "icon-btn--extra", onClick: () => onStar(file) }),
            onShare && iconButton("share", `Share ${file.title}`, { className: "icon-btn--extra", onClick: () => onShare(file) }),
            download,
            menuButton(`More actions for ${file.title}`, menuItems(file))));
}
