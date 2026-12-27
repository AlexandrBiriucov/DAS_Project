// What a user can do with their files, the same on every page that lists them (My files, Favourites):
// preview, rename, star, delete, and the bar for several ticked files. A new action = one entry in menuItems().
// The server checks every action again (own file, CSRF token, login).
import { api } from "../api.js";
import { clear, el } from "../dom.js";
import { FEATURES } from "../features.js";
import { slideOut } from "../motion.js";
import { play } from "../sound.js";
import { confirmDialog } from "./dialog.js";
import { openPreview } from "./preview.js";
import { openRenameDialog } from "./rename-dialog.js";
import { openShareDialog } from "./share-dialog.js";
import { toast } from "./toast.js";
import { button, iconButton } from "./ui.js";

/**
 * list - the <ul> with the rows of renderFileList
 * refresh() - loads the files again and draws them
 * redraw() - only draws again (sharing is still an example without a server)
 * onDeleting() - optional: the user said yes, before the first file is deleted
 * onProblem(text) - shows why something couldn't be deleted
 */
export function fileActions({ list, refresh, redraw, onDeleting, onProblem }) {
    const rowOf = (file) => list.querySelector(`[data-id="${CSS.escape(file.id)}"]`);

    async function toggleStar(file) {
        try {
            await api.setFavourite(file.id, !file.favourite);
        } catch (error) {
            toast(error.message, "error");   // e.g. "Not found": deleted in another window
        }
        await refresh();
    }

    async function deleteFiles(chosen) {
        const one = chosen.length === 1;
        const sure = await confirmDialog({
            title: one ? "Delete file?" : `Delete ${chosen.length} files?`,
            text: `${one ? `"${chosen[0].title}"` : chosen.map((file) => file.title).join(", ")} will be removed for good. This can't be undone.`,
            action: "Delete",
        });
        if (!sure) {
            return;
        }
        onDeleting?.();
        const problems = [];
        const leaving = [];
        for (const file of chosen) {
            try {
                await api.deleteFile(file.id);
                play("remove");
                const row = rowOf(file);
                if (row) {
                    leaving.push(slideOut(row));   // the next file is deleted meanwhile, never after the animation
                }
            } catch (error) {
                problems.push(`${file.title}: ${error.message}`);   // e.g. "Not found"
            }
        }
        await Promise.all(leaving);
        await refresh();
        if (problems.length > 0) {
            onProblem(problems.join(" · "));
            play("error");
        }
    }

    const share = (file) => openShareDialog(file, redraw);

    return {
        toggleStar,
        deleteFiles,
        share,
        /** The "..." menu of a file. `files`: the list as it's shown now, for the arrows of the preview. */
        menuItems: (file, files, ...extra) => [
            { icon: "eye", label: "Preview", onClick: () => openPreview(file, files) },
            FEATURES.rename && { icon: "edit", label: "Rename", onClick: () => openRenameDialog(file, refresh) },
            ...extra,
            FEATURES.favourites && { icon: file.favourite ? "star-on" : "star", label: file.favourite ? "Remove star" : "Add star", onClick: () => toggleStar(file) },
            FEATURES.sharing && { icon: "share", label: "Share", onClick: () => share(file) },
            { icon: "trash", label: "Delete", danger: true, onClick: () => deleteFiles([file]) },
        ].filter(Boolean),
    };
}

/** The bar "2 selected" with its buttons; hidden while nothing is ticked. */
export function drawSelectionBar(bar, count, { onDelete, onClear }, ...extra) {
    bar.hidden = count === 0;
    clear(bar);
    if (count > 0) {
        bar.append(el("strong", { class: "selection__count", text: `${count} selected` }), ...extra,
            button("Delete", { iconName: "trash", small: true, kind: "danger", onClick: onDelete }),
            iconButton("close", "Clear selection", { onClick: onClear }));
    }
}
