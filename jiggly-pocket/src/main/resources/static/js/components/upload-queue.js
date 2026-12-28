// Uploads several files one after the other and shows the progress of each.
// Every file is its own request; the server checks each one (type, size, name).
import { api } from "../api.js";
import { clear, el } from "../dom.js";
import { progressBar } from "./ui.js";

/** Resolves to {done, failed}. One refused file doesn't stop the others. `folderId`: where they go, null for no folder. */
export async function uploadAll(container, files, description, folderId = null) {
    clear(container);
    const lines = files.map((file) => {
        const bar = progressBar(0, 1, `Upload of ${file.name}`);
        const state = el("span", { class: "muted", text: "Waiting" });
        const line = el("li", { class: "upload" },
            el("div", { class: "upload__head" }, el("span", { class: "upload__name", text: file.name }), state), bar);
        return { file, bar, state, line };
    });
    container.append(...lines.map(({ line }) => line));

    let done = 0;
    for (const { file, bar, state, line } of lines) {
        try {
            const { id } = await api.uploadFile(file, description, (part) => {
                bar.value = part;
                // all bytes sent, the server still checks and encrypts
                state.textContent = part < 1 ? `${Math.round(part * 100)}%` : "Encrypting…";
            });
            done += 1;
            bar.value = 1;
            state.textContent = folderId === null ? "Done" : await intoFolder(id, folderId);
            line.classList.add("is-done");
        } catch (error) {
            state.textContent = error.message;   // the server's reason, e.g. 413 or 415
            line.classList.add("is-failed");
            if (error.status === 401) {
                break;   // logged out: api.js already goes to the login page
            }
        }
    }
    return { done, failed: files.length - done };
}

/** The file is stored already, so a problem here (e.g. the folder was just deleted) is not a failed upload. */
async function intoFolder(fileId, folderId) {
    try {
        await api.moveFile(fileId, folderId);
        return "Done";
    } catch {
        return "Done, but it is in My files, not in the folder";
    }
}
