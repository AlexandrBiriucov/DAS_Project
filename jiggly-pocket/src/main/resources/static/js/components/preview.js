// Looking at a file without saving it. The bytes come from the normal download request.
// A stored file is never opened as a page (it could contain scripts): an image is only drawn on a canvas,
// a text only set with textContent. A new type = one entry in VIEWERS.
import { api } from "../api.js";
import { clear, el } from "../dom.js";
import { fileTypeOf } from "../file-types.js";
import { openDialog } from "./dialog.js";
import { button, icon } from "./ui.js";

const MAX_SIDE = 1600;          // pixels: a huge picture is drawn smaller
const MAX_TEXT = 200_000;       // characters

const VIEWERS = {
    image: async (blob) => {
        const picture = await createImageBitmap(blob);
        const scale = Math.min(1, MAX_SIDE / Math.max(picture.width, picture.height));
        const canvas = el("canvas", { class: "preview__image", attrs: { role: "img", "aria-label": "The picture" } });
        canvas.width = Math.max(1, Math.round(picture.width * scale));
        canvas.height = Math.max(1, Math.round(picture.height * scale));
        canvas.getContext("2d").drawImage(picture, 0, 0, canvas.width, canvas.height);
        picture.close();
        return canvas;
    },
    text: async (blob) => {
        const text = await blob.text();
        return el("pre", { class: "preview__text", text: text.length > MAX_TEXT ? `${text.slice(0, MAX_TEXT)}\n…` : text });
    },
};

/** Opens `file`; the arrows go through `files` (the list as it's shown now). */
export function openPreview(file, files) {
    let at = files.indexOf(file);
    const name = el("p", { class: "dialog__name" });
    const stage = el("div", { class: "preview" });
    const previous = button("Previous", { small: true, onClick: () => show(at - 1) });
    const next = button("Next", { small: true, onClick: () => show(at + 1) });
    const download = el("a", { class: "btn btn--primary btn--small" }, icon("download"), "Download");

    async function show(index) {
        at = index;
        const current = files[at];
        name.textContent = current.title;
        previous.disabled = at === 0;
        next.disabled = at === files.length - 1;
        download.setAttribute("href", api.downloadUrl(current.id));
        download.setAttribute("download", current.title);
        clear(stage);
        const message = (text) => el("p", { class: "muted", text });
        const viewer = VIEWERS[fileTypeOf(current.title).id];
        let content;
        if (!viewer) {
            content = message("No preview for this file type. Download the file to open it.");
        } else {
            stage.append(message("Loading…"));
            try {
                content = await viewer(await api.fileContent(current.id));
            } catch (error) {
                content = message(error.name === "ApiError" ? error.message : "This file can't be shown. Download it instead.");
            }
        }
        if (files[at] === current) {   // the user may have clicked "Next" meanwhile
            stage.replaceChildren(content);
        }
    }

    openDialog("Preview", { wide: true }, name, stage,
        el("div", { class: "actions actions--split" }, previous, download, next));
    show(at);
}
