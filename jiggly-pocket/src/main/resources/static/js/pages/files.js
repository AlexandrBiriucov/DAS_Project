// "My files" page (files.html): who am I, list, upload, download, delete, logout.
import { api } from "../api.js";
import { renderFileList } from "../components/file-list.js";
import { $, formatBytes, hideMessage, setBusy, showMessage } from "../dom.js";

const DESCRIPTION_MAX = 500;   // same limit as the server

const emailLabel = $("#user-email");
const logoutButton = $("#logout-button");

const uploadForm = $("#upload-form");
const uploadButton = $("button[type=submit]", uploadForm);
const uploadInfo = $("#upload-info");
const uploadError = $("#upload-error");
const fileInput = $("#file-input");
const fileName = $("#file-name");
const dropzone = $("#dropzone");
const description = uploadForm.elements.description;
const counter = $("#description-counter");

const list = $("#file-list");
const listError = $("#list-error");
const loading = $("#files-loading");
const empty = $("#files-empty");
const count = $("#file-count");

// ---------- list ----------

async function refreshList() {
    hideMessage(listError);
    try {
        const files = await api.listFiles();
        renderFileList(list, files, { onDelete: deleteFile });
        count.textContent = String(files.length);
        empty.hidden = files.length > 0;
    } catch (error) {
        showMessage(listError, error.message);
    } finally {
        loading.hidden = true;
    }
}

// ---------- delete ----------

async function deleteFile(file, button) {
    // confirm() shows plain text, never HTML
    if (!window.confirm(`Delete "${file.title}"?\n\nThe encrypted file is removed for good.`)) {
        return;
    }
    hideMessage(uploadInfo);
    setBusy(button, true, "Deleting…");
    try {
        await api.deleteFile(file.id);
    } catch (error) {
        showMessage(listError, error.message);   // e.g. "Not found"
        setBusy(button, false);
        return;
    }
    await refreshList();
}

// ---------- upload ----------

function showChosenFile() {
    const file = fileInput.files[0];
    fileName.textContent = file ? `${file.name} (${formatBytes(file.size)})` : "Choose a file or drop it here";
}

function updateCounter() {
    counter.textContent = `${description.value.length} / ${DESCRIPTION_MAX}`;
}

fileInput.addEventListener("change", showChosenFile);
description.addEventListener("input", updateCounter);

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

    setBusy(uploadButton, true, "Encrypting…");
    try {
        await api.uploadFile(file, description.value.trim());
        uploadForm.reset();
        showChosenFile();
        updateCounter();
        showMessage(uploadInfo, `"${file.name}" uploaded and encrypted.`, "success");
        await refreshList();
    } catch (error) {
        // the server decides: 400 bad name/description, 413 too large, 415 type not allowed
        showMessage(uploadError, error.message);
    } finally {
        setBusy(uploadButton, false);
    }
});

// ---------- logout ----------

logoutButton.addEventListener("click", async () => {
    setBusy(logoutButton, true, "Logging out…");
    try {
        await api.logout();
    } finally {
        window.location.assign("/");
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
    emailLabel.textContent = me.email;
    await refreshList();
}

start();
