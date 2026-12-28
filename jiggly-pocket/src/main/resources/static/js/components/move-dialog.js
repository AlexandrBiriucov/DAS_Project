// "Move to folder" window: the folders, "no folder", and creating a new one on the way.
import { el } from "../dom.js";
import { sortFolders } from "../folders.js";
import { openDialog } from "./dialog.js";
import { createFolder } from "./folder-actions.js";
import { icon } from "./ui.js";

/** Resolves to {id, name} (id null: out of the folder), or null when cancelled. */
export async function chooseFolder(files, folders) {
    const allIn = (id) => files.every((file) => file.folderId === id);   // they are there already
    const targets = [
        ...(allIn(null) ? [] : [{ id: null, name: "My files", note: "No folder", iconName: "files" }]),
        ...sortFolders(folders).filter((folder) => !allIn(folder.id)).map(({ id, name }) => ({ id, name, iconName: "folder" })),
    ];
    if (targets.length === 0) {
        return createFolder("Move to a new folder");
    }

    const chosen = await new Promise((resolve) => {
        let result = null;
        const entry = ({ name, note, iconName }, value) => {
            const node = el("button", { class: "menu__item", attrs: { type: "button" } }, icon(iconName),
                el("span", { class: "choices__name", text: name }), note ? el("span", { class: "muted small", text: note }) : null);
            node.addEventListener("click", () => {
                result = value;
                dialog.close();
            });
            return node;
        };
        const dialog = openDialog(files.length === 1 ? "Move file to" : `Move ${files.length} files to`, { onClose: () => resolve(result) },
            el("div", { class: "choices" }, ...targets.map((target) => entry(target, target))),
            el("div", { class: "choices choices--new" }, entry({ name: "New folder…", iconName: "plus" }, "new")));
    });
    return chosen === "new" ? createFolder("Move to a new folder") : chosen;
}
