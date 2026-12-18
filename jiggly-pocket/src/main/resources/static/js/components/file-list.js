// The list of files: icon, name, description, date, download and delete.
// Every file name and description is put in with textContent via el(), so a file called
// "<img src=x onerror=alert(1)>.png" is shown as exactly that text.
import { api } from "../api.js";
import { clear, el, formatDate } from "../dom.js";
import { fileTypeOf } from "../file-types.js";

/**
 * Renders `files` into the <ul> `list`.
 * onDelete(file, button) is called when the user clicks the delete button.
 */
export function renderFileList(list, files, { onDelete }) {
    clear(list);
    list.append(...files.map((file) => fileRow(file, onDelete)));
}

function fileRow(file, onDelete) {
    const type = fileTypeOf(file.title).id;

    const download = el("a", {
        class: "icon-btn",
        attrs: {
            href: api.downloadUrl(file.id), download: file.title,
            title: "Download", "aria-label": `Download ${file.title}`,
        },
    }, el("span", { class: "icon icon--download" }));

    const deleteButton = el("button", {
        class: "icon-btn icon-btn--danger",
        attrs: { type: "button", title: "Delete", "aria-label": `Delete ${file.title}` },
    }, el("span", { class: "icon icon--trash" }));
    deleteButton.addEventListener("click", () => onDelete(file, deleteButton));

    return el("li", { class: "file-row" },
        el("span", { class: `file-row__icon type--${type}` }, el("span", { class: `icon icon--${type}` })),
        el("div", {},
            el("h3", { class: "file-row__title", text: file.title }),
            file.description ? el("p", { class: "file-row__desc", text: file.description }) : null,
            el("p", { class: "file-row__meta", text: formatDate(file.createdAt) })),
        el("div", { class: "file-row__actions" }, download, deleteButton));
}
