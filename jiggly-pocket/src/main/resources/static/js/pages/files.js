// "My files" page (files.html): menu, search, file types, list, upload, delete.
import { api } from "../api.js";
import { renderFileList } from "../components/file-list.js";
import { renderSidebar } from "../components/sidebar.js";
import { renderTypeTiles } from "../components/type-tiles.js";
import { $, el, formatBytes, hideMessage, setBusy, showMessage } from "../dom.js";
import { SORTS, sortFiles } from "../file-sort.js";
import { fileTypeOf } from "../file-types.js";

const uploadForm = $("#upload-form");
const uploadButton = $("button[type=submit]", uploadForm);
const uploadInfo = $("#upload-info");
const uploadError = $("#upload-error");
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

let files = [];            // all files of the user, as the server sent them
let chosenType = null;     // a file type id, or null for all types
let sortId = SORTS[0].id;  // an id from file-sort.js

// ---------- list ----------

/** Loads the list from the server and draws it. */
async function refreshList() {
    hideMessage(listError);
    try {
        files = await api.listFiles();
        draw();
    } catch (error) {
        showMessage(listError, error.message);
    } finally {
        loading.hidden = true;
    }
}

/** Draws the tiles and the files that match the search and the chosen type. Asks the server nothing. */
function draw() {
    if (!files.some((file) => fileTypeOf(file.title).id === chosenType)) {
        chosenType = null;   // e.g. the last file of that type was just deleted
    }
    const text = search.value.trim().toLowerCase();
    const visible = files.filter((file) =>
        (chosenType === null || fileTypeOf(file.title).id === chosenType)
        && `${file.title} ${file.description || ""}`.toLowerCase().includes(text));

    renderTypeTiles(tiles, files, {
        activeId: chosenType,
        onSelect: (id) => {
            chosenType = id;
            draw();
        },
    });
    renderFileList(list, sortFiles(visible, sortId), { onDelete: deleteFile });
    count.textContent = String(visible.length);
    empty.hidden = visible.length > 0;
    empty.textContent = files.length === 0 ? "No files yet. Upload your first one." : "No files match.";
}

search.addEventListener("input", draw);

// "Sort" menu: one option per entry in file-sort.js
sortSelect.append(...SORTS.map((sort) => el("option", { text: sort.label, attrs: { value: sort.id } })));
sortSelect.value = sortId;
sortSelect.addEventListener("change", () => {
    sortId = sortSelect.value;
    draw();
});

// ---------- delete ----------

async function deleteFile(file, button) {
    // confirm() shows plain text, never HTML
    if (!window.confirm(`Delete "${file.title}"?\n\nThe encrypted file is removed for good.`)) {
        return;
    }
    hideMessage(uploadInfo);
    button.disabled = true;
    try {
        await api.deleteFile(file.id);
    } catch (error) {
        showMessage(listError, error.message);   // e.g. "Not found"
        button.disabled = false;
        return;
    }
    await refreshList();
}

// ---------- upload ----------

function showChosenFile() {
    const file = fileInput.files[0];
    fileName.textContent = file ? `${file.name} (${formatBytes(file.size)})` : "Choose a file or drop it here";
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

    const file = fileInput.files[0];
    if (!file) {
        showMessage(uploadError, "Choose a file first.");
        return;
    }

    setBusy(uploadButton, true, "Uploading…");
    try {
        await api.uploadFile(file, description.value.trim());
        uploadForm.reset();
        showChosenFile();
        showMessage(uploadInfo, `"${file.name}" uploaded.`, "success");
        await refreshList();
    } catch (error) {
        // the server decides: 400 bad name/description, 413 too large, 415 type not allowed
        showMessage(uploadError, error.message);
    } finally {
        setBusy(uploadButton, false);
    }
});

// ---------- start ----------

async function start() {
    let me;
    try {
        me = await api.me();   // 401 -> api.js sends the user to the login page
    } catch {
        return;
    }
    renderSidebar($("#sidebar"), me);
    $("#two-factor").classList.toggle("is-off", !me.twoFactorEnabled);
    $("#two-factor-text").textContent = me.twoFactorEnabled ? "2FA is on" : "2FA is off";
    await refreshList();
}

start();
