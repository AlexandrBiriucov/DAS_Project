// What a user can do with a folder, the same in My files and Favourites: create, rename, star, delete.
// The server checks every action again (own folder, CSRF token, login).
import { api } from "../api.js";
import { countText } from "../folders.js";
import { confirmDialog } from "./dialog.js";
import { askName } from "./name-dialog.js";
import { toast } from "./toast.js";

const MAX_LENGTH = 100;   // same as on the server

/** Asks for a name and creates the folder. Resolves to {id, name}, or null when cancelled. */
export async function createFolder(title = "New folder") {
    const created = await askName({
        title, label: "Name", maxlength: MAX_LENGTH, action: "Create", busyText: "Creating…", save: api.createFolder,
    });
    return created && { id: created.answer.id, name: created.name };
}

/** refresh() loads folders and files again and draws them; onDeleted(folder) is called before that. */
export function folderActions({ refresh, onDeleted }) {
    async function toggleStar(folder) {
        try {
            await api.setFolderFavourite(folder.id, !folder.favourite);
        } catch (error) {
            toast(error.message, "error");   // e.g. "Not found": deleted in another window
        }
        await refresh();
    }

    async function rename(folder) {
        const renamed = await askName({
            title: "Rename folder", label: "New name", value: folder.name, maxlength: MAX_LENGTH,
            action: "Rename", busyText: "Renaming…", save: (name) => api.renameFolder(folder.id, name),
        });
        if (renamed) {
            toast("Folder renamed.");
            await refresh();
        }
    }

    async function remove(folder, count) {
        const sure = await confirmDialog({
            title: "Delete folder?",
            text: count === 0 ? `"${folder.name}" is empty.`
                : `Only the folder "${folder.name}" is deleted. ${countText(count)} in it will be kept and moved back to My files.`,
            action: "Delete folder",
        });
        if (!sure) {
            return;
        }
        try {
            await api.deleteFolder(folder.id);
            toast(count === 0 ? "Folder deleted." : "Folder deleted. Its files are in My files.");
            onDeleted?.(folder);
        } catch (error) {
            toast(error.message, "error");
        }
        await refresh();
    }

    return {
        toggleStar,
        /** The "..." menu of a folder with `count` files in it. */
        menuItems: (folder, count) => [
            { icon: "edit", label: "Rename", onClick: () => rename(folder) },
            { icon: folder.favourite ? "star-on" : "star", label: folder.favourite ? "Remove star" : "Add star", onClick: () => toggleStar(folder) },
            { icon: "trash", label: "Delete folder", danger: true, onClick: () => remove(folder, count) },
        ],
    };
}
