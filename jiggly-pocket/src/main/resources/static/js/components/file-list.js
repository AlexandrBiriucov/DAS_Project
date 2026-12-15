// The numbered list of files (".01 .02 ...").
// Every file name and description is put in with textContent via el(), so a file called
// "<img src=x onerror=alert(1)>.png" is shown as exactly that text.
import { api } from "../api.js";
import { clear, el, formatDate, formatIndex } from "../dom.js";

/**
 * Renders `files` into the <ol> `list`.
 * onDelete(file, button) is called when the user clicks "Delete".
 */
export function renderFileList(list, files, { onDelete }) {
    clear(list);
    files.forEach((file, index) => list.append(fileRow(file, index + 1, onDelete)));
}

function fileRow(file, number, onDelete) {
    const deleteButton = el("button", {
        class: "btn btn--small btn--danger",
        text: "Delete",
        attrs: { type: "button", "aria-label": `Delete ${file.title}` },
    });
    deleteButton.addEventListener("click", () => onDelete(file, deleteButton));

    const download = el("a", {
        class: "btn btn--small",
        text: "Download",
        attrs: { href: api.downloadUrl(file.id), download: file.title, "aria-label": `Download ${file.title}` },
    });

    return el("li", { class: "file-row" },
        el("span", { class: "file-row__num", text: formatIndex(number), attrs: { "aria-hidden": "true" } }),
        el("div", { class: "file-row__body" },
            el("h3", { class: "file-row__title", text: file.title }),
            file.description ? el("p", { class: "file-row__desc", text: file.description }) : null,
            el("p", { class: "file-row__meta", text: `Uploaded ${formatDate(file.createdAt)}` })),
        el("div", { class: "file-row__actions" }, download, deleteButton));
}
