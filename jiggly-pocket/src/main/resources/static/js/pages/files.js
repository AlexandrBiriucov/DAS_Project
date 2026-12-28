// "My files" page (files.html): menu, search, file types, list, preview, upload, delete.
// An open folder is the same page with the files of that folder: /files.html#folder/<id> (js/folders.js).
// Sharing and storage are examples from js/demo.js until the backend has them; hidden by js/features.js.
import { api } from "../api.js";
import { drawSelectionBar, fileActions } from "../components/file-actions.js";
import { renderFileList } from "../components/file-list.js";
import { createFolder, folderActions } from "../components/folder-actions.js";
import { renderFolderTiles, starButton } from "../components/folder-tiles.js";
import { menuButton } from "../components/menu.js";
import { openPreview } from "../components/preview.js";
import { renderSidebar } from "../components/sidebar.js";
import { toast } from "../components/toast.js";
import { renderTypeTiles } from "../components/type-tiles.js";
import { button, progressBar, sampleBadge } from "../components/ui.js";
import { uploadAll } from "../components/upload-queue.js";
import { demo } from "../demo.js";
import { $, el, formatBytes, hideMessage, setBusy, showMessage } from "../dom.js";
import { FEATURES } from "../features.js";
import { SORTS, sortFiles } from "../file-sort.js";
import { fileTypeOf } from "../file-types.js";
import { filesInFolder, MY_FILES_URL, openFolderId } from "../folders.js";
import { slideIn } from "../motion.js";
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
const pageActions = $("#files-actions");

let files = [];                 // all files of the user, as the server sent them
let folders = [];
let openFolder = null;          // the id of the open folder, or null: My files
const chosenTypes = new Set();  // file type ids; empty = all types
const selected = new Set();     // ids of the ticked files
let sortId = SORTS[0].id;       // an id from file-sort.js

// rename, star, delete, ...: the same as on the Favourites screen
const actions = fileActions({
    list, refresh: refreshList, redraw: draw, folders: () => folders,
    onDeleting: () => hideMessage(uploadInfo),   // "1 file uploaded" is old news now
    onProblem: (text) => showMessage(listError, text),
});
const forFolders = folderActions({
    refresh: refreshList,
    onDeleted: (folder) => {
        if (folder.id === openFolder) {
            leaveFolder();
        }
    },
});

// ---------- list ----------

/** Loads files and folders from the server and draws them. */
async function refreshList() {
    hideMessage(listError);
    try {
        const known = new Set(files.map((file) => file.id));
        [files, folders] = await Promise.all([api.listFiles(), FEATURES.folders ? api.listFolders() : []]);
        if (openFolder && !folders.some((folder) => folder.id === openFolder)) {
            toast("This folder doesn't exist any more.", "error");
            leaveFolder();
        }
        draw();
        slideIn([...list.children].filter((row) => !known.has(row.dataset.id)));   // only the new ones
    } catch (error) {
        showMessage(listError, error.message);
    } finally {
        loading.hidden = true;
    }
}

/** Draws everything that fits to the open folder, the search and the chosen types. Asks the server nothing. */
function draw() {
    const current = folders.find((folder) => folder.id === openFolder);
    const text = search.value.trim().toLowerCase();
    // a search looks in all folders and then says where a file is; otherwise only the open folder is shown
    const here = files.map(demo.withExtras).filter((file) => text || file.folderId === openFolder)
        .map((file) => ({ ...file, folderName: text ? folders.find((folder) => folder.id === file.folderId)?.name : null }));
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

    drawHead(current);
    drawFolders(text);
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
        onSelect: (file, checked, row) => {
            selected[checked ? "add" : "delete"](file.id);
            row.classList.toggle("is-selected", checked);
            drawSelection();
        },
        onStar: FEATURES.favourites && actions.toggleStar,
        onShare: FEATURES.sharing && actions.share,
        menuItems: (file) => actions.menuItems(file, visible),
    });
    $("#list-title").textContent = text ? "Found in all files" : "Files";
    count.textContent = String(visible.length);
    empty.hidden = visible.length > 0;
    empty.textContent = files.length === 0 ? "No files yet. Upload your first one."
        : here.length > 0 || text ? "No files match."
            : current ? "This folder is empty. Upload files here, or move some in from My files." : "All your files are in folders.";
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
    const chosen = () => files.filter((file) => selected.has(file.id));
    drawSelectionBar(selection, selected.size, {
        onMove: FEATURES.folders && (() => actions.moveFiles(chosen())),
        onDelete: () => actions.deleteFiles(chosen()),
        onClear: () => {
            selected.clear();
            draw();
        },
    });
}

// ---------- folders ----------

/** Title and buttons: of My files, or of the open folder. */
function drawHead(current) {
    const title = $("#files-title");
    title.textContent = current ? current.name : "My files";
    title.classList.toggle("dash__title--name", Boolean(current));
    $("#folder-back").hidden = !current;
    $("#upload-title").textContent = current ? "Add files to this folder" : "Add files";
    if (current) {
        pageActions.replaceChildren(starButton(current, forFolders),
            menuButton(`More actions for ${current.name}`, forFolders.menuItems(current, filesInFolder(files, current))));
    } else {
        pageActions.replaceChildren(...(FEATURES.folders ? [button("New folder", { iconName: "plus", onClick: addFolder })] : []));
    }
}

/** The tiles, only on the top level. A search shows the folders with a matching name. */
function drawFolders(text) {
    const shown = text ? folders.filter((folder) => folder.name.toLowerCase().includes(text)) : openFolder ? [] : folders;
    $("#folders-section").hidden = shown.length === 0;
    renderFolderTiles($("#folders"), shown, files, forFolders);
}

async function addFolder() {
    const folder = await createFolder();
    if (folder) {
        toast(`Folder "${folder.name}" created.`);
        await refreshList();
    }
}

/** Back to My files, without the folder in the browser's history: Back can't lead to a deleted folder. */
function leaveFolder() {
    openFolder = null;
    window.location.replace(MY_FILES_URL);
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
    const { done, failed } = await uploadAll(uploads, chosen, description.value.trim(), openFolder);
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

/** The results of the last upload belong to the folder it was made in; a running one stays visible. */
function forgetUploads() {
    if (!uploadButton.disabled) {
        hideMessage(uploadInfo);
        hideMessage(uploadError);
        uploads.replaceChildren();
    }
}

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
        openFolder = openFolderId();
    }
    if (FEATURES.storage) {
        drawStorage(await demo.storage());
    }
    setupViews({ own: $("#files-view"), container: $("#view"), views: userViews(me) });
    window.addEventListener("hashchange", () => {
        openFolder = FEATURES.folders ? openFolderId() : null;
        if (openFolder || window.location.hash === "") {   // otherwise another screen is shown
            search.value = "";
            selected.clear();
            chosenTypes.clear();
            forgetUploads();
            draw();          // at once with what is already here ...
            refreshList();   // ... then fresh, e.g. a star was removed on the Favourites screen
        }
    });
    await refreshList();
}

start();
