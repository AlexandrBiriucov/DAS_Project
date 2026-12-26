// "My files" page (files.html): menu, search, file types, list, preview, upload, delete.
// Folders, stars, new names and sharing are examples from js/demo.js until the backend has them; hidden by js/features.js.
import { api } from "../api.js";
import { askText, confirmDialog, openDialog } from "../components/dialog.js";
import { renderFileList } from "../components/file-list.js";
import { openPreview } from "../components/preview.js";
import { openShareDialog } from "../components/share-dialog.js";
import { renderSidebar } from "../components/sidebar.js";
import { sampleToast, toast } from "../components/toast.js";
import { renderTypeTiles } from "../components/type-tiles.js";
import { button, icon, iconButton, progressBar, sampleBadge } from "../components/ui.js";
import { uploadAll } from "../components/upload-queue.js";
import { demo } from "../demo.js";
import { $, clear, el, formatBytes, hideMessage, setBusy, showMessage } from "../dom.js";
import { FEATURES } from "../features.js";
import { SORTS, sortFiles } from "../file-sort.js";
import { fileTypeOf } from "../file-types.js";
import { slideIn, slideOut } from "../motion.js";
import { setupViews } from "../router.js";
import { play, setupSounds } from "../sound.js";
import { userViews } from "./views.js";

setupSounds();

const uploadForm = $("#upload-form");
const uploadButton = $("button[type=submit]", uploadForm);
const uploadInfo = $("#upload-info");
const uploadError = $("#upload-error");
const uploads = $("#uploads");
const fileInput = $("#file-input");
const fileName = $("#file-name");
const dropzone = $("#dropzone");
const description = uploadForm.elements.description;

const search = $("#search");
const tiles = $("#type-tiles");
const list = $("#file-list");
const listError = $("#list-error");
const loading = $("#files-loading");
const empty = $("#files-empty");
const count = $("#file-count");
const sortSelect = $("#sort");
const selection = $("#selection");

let files = [];                 // all files of the user, as the server sent them
let folders = [];
let openFolder = null;          // a folder id, or null for the top level
const chosenTypes = new Set();  // file type ids; empty = all types
const selected = new Set();     // ids of the ticked files
let sortId = SORTS[0].id;       // an id from file-sort.js

// ---------- list ----------

/** Loads the list from the server and draws it. */
async function refreshList() {
    hideMessage(listError);
    try {
        const known = new Set(files.map((file) => file.id));
        files = await api.listFiles();
        draw();
        slideIn([...list.children].filter((row) => !known.has(row.dataset.id)));   // only the new ones
    } catch (error) {
        showMessage(listError, error.message);
    } finally {
        loading.hidden = true;
    }
}

/** Draws the folders, the tiles and the files that match the search and the chosen types. Asks the server nothing. */
function draw() {
    const all = files.map(demo.withExtras);
    const text = search.value.trim().toLowerCase();
    // a search looks everywhere, otherwise only the open folder is shown
    const here = text ? all : all.filter((file) => file.folder === openFolder);
    for (const type of chosenTypes) {
        if (!here.some((file) => fileTypeOf(file.title).id === type)) {
            chosenTypes.delete(type);   // e.g. the last file of that type was just deleted
        }
    }
    const visible = sortFiles(here.filter((file) =>
        (chosenTypes.size === 0 || chosenTypes.has(fileTypeOf(file.title).id))
        && `${file.title} ${file.description || ""}`.toLowerCase().includes(text)), sortId);
    for (const id of selected) {
        if (!visible.some((file) => file.id === id)) {
            selected.delete(id);        // never delete or move something the user can't see
        }
    }

    drawFolders(all);
    drawSelection();
    renderTypeTiles(tiles, here, {
        activeIds: chosenTypes,
        onToggle: (id) => {
            chosenTypes[chosenTypes.has(id) ? "delete" : "add"](id);
            draw();
        },
    });
    renderFileList(list, visible, selected, {
        onOpen: (file) => openPreview(file, visible),
        onSelect: (file, checked) => {
            selected[checked ? "add" : "delete"](file.id);
            list.querySelector(`[data-id="${CSS.escape(file.id)}"]`).classList.toggle("is-selected", checked);
            drawSelection();
        },
        onStar: FEATURES.favourites && toggleStar,
        onShare: FEATURES.sharing && share,
        menuItems: (file) => [
            { icon: "eye", label: "Preview", onClick: () => openPreview(file, visible) },
            FEATURES.rename && { icon: "edit", label: "Rename", onClick: () => rename(file) },
            FEATURES.folders && { icon: "folder", label: "Move to folder", onClick: () => move([file.id]) },
            FEATURES.favourites && { icon: file.starred ? "star-on" : "star", label: file.starred ? "Remove star" : "Add star", onClick: () => toggleStar(file) },
            FEATURES.sharing && { icon: "share", label: "Share", onClick: () => share(file) },
            { icon: "trash", label: "Delete", danger: true, onClick: () => deleteFiles([file]) },
        ].filter(Boolean),
    });
    count.textContent = String(visible.length);
    empty.hidden = visible.length > 0;
    empty.textContent = files.length === 0 ? "No files yet. Upload your first one."
        : here.length === 0 ? "No files in here." : "No files match.";
}

search.addEventListener("input", draw);

// "Sort" menu: one option per entry in file-sort.js
sortSelect.append(...SORTS.map((sort) => el("option", { text: sort.label, attrs: { value: sort.id } })));
sortSelect.value = sortId;
sortSelect.addEventListener("change", () => {
    sortId = sortSelect.value;
    draw();
});

// ---------- selected files ----------

function drawSelection() {
    selection.hidden = selected.size === 0;
    clear(selection);
    if (selected.size === 0) {
        return;
    }
    selection.append(
        el("strong", { class: "selection__count", text: `${selected.size} selected` }),
        ...(FEATURES.folders ? [button("Move", { iconName: "folder", small: true, onClick: () => move([...selected]) })] : []),
        button("Delete", {
            iconName: "trash", small: true, kind: "danger",
            onClick: () => deleteFiles(files.filter((file) => selected.has(file.id)).map(demo.withExtras)),
        }),
        iconButton("close", "Clear selection", {
            onClick: () => {
                selected.clear();
                draw();
            },
        }));
}

// ---------- examples (js/demo.js): folders, stars, names, sharing ----------

function drawFolders(all) {
    if (!FEATURES.folders) {
        return;
    }
    const head = $("#folders-head");
    const current = folders.find((folder) => folder.id === openFolder);
    head.replaceChildren(el("h2", { class: "section-title", text: current ? `Folder: ${current.name}` : "Folders" }), sampleBadge());
    const enter = (id) => {
        openFolder = id;
        draw();
    };
    const tile = (name, note, iconName, id) => {
        const node = el("button", { class: "folder", attrs: { type: "button" } }, icon(iconName),
            el("span", { class: "folder__name", text: name }), el("span", { class: "muted small", text: note }));
        node.addEventListener("click", () => enter(id));
        return node;
    };
    $("#folders").replaceChildren(...(current
        ? [tile("Back to all files", "", "restore", null)]
        : folders.map((folder) => {
            const inside = all.filter((file) => file.folder === folder.id).length;
            return tile(folder.name, inside === 1 ? "1 file" : `${inside} files`, "folder", folder.id);
        })));
}

async function createFolder() {
    const name = await askText({ title: "New folder", label: "Name", action: "Create", sample: true });
    if (name) {
        await demo.createFolder(name);
        folders = await demo.listFolders();
        draw();
        sampleToast("Folder created.");
    }
}

function move(ids) {
    const target = (name, folderId) => button(name, {
        iconName: "folder", onClick: async () => {
            dialog.close();
            await demo.moveFiles(ids, folderId);
            selected.clear();
            draw();
            sampleToast("Moved.");
        },
    });
    const dialog = openDialog("Move to folder", { sample: true }, el("div", { class: "form" },
        ...(openFolder ? [target("No folder", null)] : []),
        ...folders.filter((folder) => folder.id !== openFolder).map((folder) => target(folder.name, folder.id))));
}

async function rename(file) {
    const name = await askText({ title: "Rename file", label: "New name", value: file.title, action: "Rename", sample: true });
    if (!name || name === file.title) {
        return;
    }
    if (fileTypeOf(name).id !== fileTypeOf(file.title).id) {
        toast("The ending (.png, .pdf, ...) must stay the same.", "error");
        return;
    }
    await demo.renameFile(file.id, name);
    draw();
    sampleToast("Renamed.");
}

async function toggleStar(file) {
    await demo.setStarred(file.id, !file.starred);
    draw();
}

function share(file) {
    openShareDialog(file, draw);
}

// ---------- delete (real) ----------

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
    hideMessage(uploadInfo);
    const problems = [];
    const leaving = [];
    for (const file of chosen) {
        try {
            await api.deleteFile(file.id);
            selected.delete(file.id);
            play("remove");
            const row = list.querySelector(`[data-id="${CSS.escape(file.id)}"]`);
            if (row) {
                leaving.push(slideOut(row));   // the next file is deleted meanwhile, never after the animation
            }
        } catch (error) {
            problems.push(`${file.title}: ${error.message}`);   // e.g. "Not found"
        }
    }
    await Promise.all(leaving);
    await refreshList();
    if (problems.length > 0) {
        showMessage(listError, problems.join(" · "));
        play("error");
    }
}

// ---------- upload ----------

function showChosenFile() {
    const chosen = [...fileInput.files];
    const size = formatBytes(chosen.reduce((sum, file) => sum + file.size, 0));
    fileName.textContent = chosen.length === 0 ? "Choose files or drop them here"
        : `${chosen.length === 1 ? chosen[0].name : `${chosen.length} files`} (${size})`;
}

fileInput.addEventListener("change", showChosenFile);

// drag & drop: only a visual highlight; the drop itself lands on the (invisible) file input
for (const type of ["dragenter", "dragover"]) {
    dropzone.addEventListener(type, () => dropzone.classList.add("is-dragover"));
}
for (const type of ["dragleave", "drop"]) {
    dropzone.addEventListener(type, () => dropzone.classList.remove("is-dragover"));
}

uploadForm.addEventListener("submit", async (event) => {
    event.preventDefault();
    hideMessage(uploadInfo);
    hideMessage(uploadError);

    const chosen = [...fileInput.files];
    if (chosen.length === 0) {
        showMessage(uploadError, "Choose a file first.");
        return;
    }

    setBusy(uploadButton, true, "Uploading…");
    // the server decides about each file: 400 bad name/description, 413 too large, 415 type not allowed
    const { done, failed } = await uploadAll(uploads, chosen, description.value.trim());
    setBusy(uploadButton, false);
    uploadForm.reset();
    showChosenFile();
    if (done > 0) {
        showMessage(uploadInfo, done === 1 ? "1 file uploaded." : `${done} files uploaded.`, "success");
        await refreshList();
    }
    if (failed > 0) {
        showMessage(uploadError, failed === 1 ? "1 file was not uploaded, see below." : `${failed} files were not uploaded, see below.`);
    }
    play(failed > 0 ? "error" : "done");
});

// ---------- start ----------

function drawStorage(storage) {
    $("#storage").hidden = false;
    $("#storage").append(el("div", { class: "card__head" }, el("h2", { class: "section-title", text: "Storage" }), sampleBadge()),
        progressBar(storage.usedMb, storage.limitMb, "Used storage"),
        el("p", { class: "muted small", text: `${storage.usedMb} of ${storage.limitMb} MB used` }));
}

async function start() {
    let me;
    try {
        me = await api.me();   // 401 -> api.js sends the user to the login page
    } catch {
        return;
    }
    if (me.role === "ADMIN") {   // admins have no files (the server refuses them)
        window.location.replace("/settings.html#users");
        return;
    }
    renderSidebar($("#sidebar"), me);
    $("#two-factor").classList.toggle("is-off", !me.twoFactorEnabled);
    $("#two-factor-text").textContent = me.twoFactorEnabled ? "2FA is on" : "2FA is off";

    if (FEATURES.folders) {
        $("#folders-section").hidden = false;
        $("#files-actions").append(button("New folder", { iconName: "plus", onClick: createFolder }));
        folders = await demo.listFolders();
    }
    if (FEATURES.storage) {
        drawStorage(await demo.storage());
    }
    setupViews({ own: $("#files-view"), container: $("#view"), views: userViews(me) });
    window.addEventListener("hashchange", () => {
        if (window.location.hash === "") {
            draw();   // e.g. a star was removed on the Favourites screen
        }
    });
    await refreshList();
}

start();
