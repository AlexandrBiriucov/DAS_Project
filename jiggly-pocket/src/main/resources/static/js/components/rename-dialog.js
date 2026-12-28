// "Rename file" window. Only the name can be changed: the ending (.png, .pdf, ...) is shown next to the field, and the
// server takes it from the old name in any case.
import { api } from "../api.js";
import { splitName } from "../file-types.js";
import { askName } from "./name-dialog.js";
import { toast } from "./toast.js";

const MAX_LENGTH = 255;   // with the ending, same as on the server

/** onRenamed() is called after a successful change. */
export async function openRenameDialog(file, onRenamed) {
    const [name, ending] = splitName(file.title);
    const renamed = await askName({
        title: "Rename file", label: "New name", value: name, ending, maxlength: MAX_LENGTH - ending.length,
        action: "Rename", busyText: "Renaming…", save: (wanted) => api.renameFile(file.id, wanted),
    });
    if (renamed) {
        toast("File renamed.");
        onRenamed();
    }
}
