// "Favourites" screen (files.html#favourites): folders and files with a star, with the same actions as in My files.
import { api } from "../api.js";
import { drawSelectionBar, fileActions } from "../components/file-actions.js";
import { renderFileList } from "../components/file-list.js";
import { folderActions } from "../components/folder-actions.js";
import { renderFolderTiles } from "../components/folder-tiles.js";
import { openPreview } from "../components/preview.js";
import { alertBox, pageHead, tabs } from "../components/ui.js";
import { demo } from "../demo.js";
import { el } from "../dom.js";
import { FEATURES } from "../features.js";

const TABS = [{ id: "all", label: "All" }, { id: "folders", label: "Folders" }, { id: "files", label: "Files" }];
const EMPTY = {
    all: "No favourites yet. Click a star in My files.",
    folders: "No folders with a star yet.",
    files: "No files with a star yet.",
};

export async function renderFavourites(main) {
    const problem = el("div", {});
    const folderBox = el("div", { class: "folders" });
    const folderSection = el("section", { class: "section", attrs: { hidden: true } }, el("h2", { class: "section-title", text: "Folders" }), folderBox);
    const bar = el("div", { class: "selection", attrs: { hidden: true } });
    const list = el("ul", { class: "file-list" });
    const fileSection = el("section", { class: "section", attrs: { hidden: true } }, el("h2", { class: "section-title", text: "Files" }), bar, list);
    const empty = el("p", { class: "empty", attrs: { hidden: true } });
    const selected = new Set();   // ids of the ticked files
    let files = [];
    let folders = [];
    let tab = "all";

    const showProblem = (text) => problem.replaceChildren(alertBox(text));
    const actions = fileActions({ list, refresh, redraw: draw, onProblem: showProblem, folders: () => folders });
    const forFolders = folderActions({ refresh });

    async function refresh() {
        problem.replaceChildren();
        try {
            [files, folders] = await Promise.all([api.listFiles(), FEATURES.folders ? api.listFolders() : []]);   // newest files first
        } catch (error) {
            showProblem(error.message);
            return;   // the old list stays, it's not empty just because the server didn't answer
        }
        draw();
    }

    function draw() {
        const starred = tab === "folders" ? [] : files.filter((file) => file.favourite)
            .map((file) => ({ ...demo.withExtras(file), folderName: folders.find((folder) => folder.id === file.folderId)?.name }));
        const starredFolders = tab === "files" ? [] : folders.filter((folder) => folder.favourite);
        for (const id of selected) {
            if (!starred.some((file) => file.id === id)) {
                selected.delete(id);   // never change something the user can't see
            }
        }
        drawBar();
        renderFolderTiles(folderBox, starredFolders, files, forFolders);
        renderFileList(list, starred, selected, {
            onOpen: (file) => openPreview(file, starred),
            onSelect: (file, checked, row) => {
                selected[checked ? "add" : "delete"](file.id);
                row.classList.toggle("is-selected", checked);
                drawBar();
            },
            onStar: actions.toggleStar,
            onShare: FEATURES.sharing && actions.share,
            menuItems: (file) => actions.menuItems(file, starred),
        });
        folderSection.hidden = starredFolders.length === 0;
        fileSection.hidden = starred.length === 0;
        empty.hidden = starredFolders.length + starred.length > 0;
        empty.textContent = EMPTY[tab];
    }

    function drawBar() {
        const chosen = () => files.filter((file) => selected.has(file.id));
        drawSelectionBar(bar, selected.size, {
            onMove: FEATURES.folders && (() => actions.moveFiles(chosen())),
            onDelete: () => actions.deleteFiles(chosen()),
            onClear: () => {
                selected.clear();
                draw();
            },
        });
    }

    main.append(pageHead("Favourites", { note: "Everything with a star. In My files it is always at the top." }),
        ...(FEATURES.folders ? [tabs(TABS, tab, (id) => {
            tab = id;
            draw();
        })] : []), problem, folderSection, fileSection, empty);
    await refresh();
}
