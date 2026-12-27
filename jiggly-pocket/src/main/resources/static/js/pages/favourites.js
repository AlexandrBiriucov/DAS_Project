// "Favourites" screen (files.html#favourites): the files with a star, with the same actions as in My files.
import { api } from "../api.js";
import { drawSelectionBar, fileActions } from "../components/file-actions.js";
import { renderFileList } from "../components/file-list.js";
import { openPreview } from "../components/preview.js";
import { alertBox, pageHead } from "../components/ui.js";
import { demo } from "../demo.js";
import { el } from "../dom.js";
import { FEATURES } from "../features.js";

export async function renderFavourites(main) {
    const problem = el("div", {});
    const bar = el("div", { class: "selection", attrs: { hidden: true } });
    const list = el("ul", { class: "file-list" });
    const empty = el("p", { class: "empty", text: "No favourites yet. Click a star in My files.", attrs: { hidden: true } });
    const selected = new Set();   // ids of the ticked files
    let starred = [];

    const showProblem = (text) => problem.replaceChildren(alertBox(text));
    const actions = fileActions({ list, refresh, redraw: draw, onProblem: showProblem });

    async function refresh() {
        problem.replaceChildren();
        try {
            starred = (await api.listFiles()).filter((file) => file.favourite);   // the server sends the newest first
        } catch (error) {
            showProblem(error.message);
            return;   // the old list stays, it's not empty just because the server didn't answer
        }
        draw();
    }

    function draw() {
        const files = starred.map(demo.withExtras);
        for (const id of selected) {
            if (!files.some((file) => file.id === id)) {
                selected.delete(id);   // never delete something the user can't see
            }
        }
        drawBar();
        renderFileList(list, files, selected, {
            onOpen: (file) => openPreview(file, files),
            onSelect: (file, checked, row) => {
                selected[checked ? "add" : "delete"](file.id);
                row.classList.toggle("is-selected", checked);
                drawBar();
            },
            onStar: actions.toggleStar,
            onShare: FEATURES.sharing && actions.share,
            menuItems: (file) => actions.menuItems(file, files),
        });
        empty.hidden = files.length > 0;
    }

    function drawBar() {
        drawSelectionBar(bar, selected.size, {
            onDelete: () => actions.deleteFiles(starred.filter((file) => selected.has(file.id))),
            onClear: () => {
                selected.clear();
                draw();
            },
        });
    }

    main.append(pageHead("Favourites", { note: "Files with a star. In My files they are always at the top." }),
        el("section", { class: "section" }, problem, bar, list, empty));
    await refresh();
}
