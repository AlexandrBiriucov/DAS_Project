// Folders in the address and their order. An open folder is /files.html#folder/<id>, so the browser's Back button and a
// reload work. The address holds only the random id, never the name; the server decides whose folder it is.

const NAMES = new Intl.Collator(undefined, { sensitivity: "base", numeric: true });
const IN_ADDRESS = /^#folder\/([0-9a-f-]{36})$/;

export const MY_FILES_URL = "/files.html#";

export function folderUrl(id) {
    return `${MY_FILES_URL}folder/${encodeURIComponent(id)}`;
}

/** The id of the open folder, or null: My files, or another screen. */
export function openFolderId(hash = window.location.hash) {
    return hash.match(IN_ADDRESS)?.[1] ?? null;
}

/** A sorted copy: folders with a star first, then by name. */
export function sortFolders(folders) {
    return [...folders].sort((a, b) => Number(b.favourite) - Number(a.favourite) || NAMES.compare(a.name, b.name));
}

export function filesInFolder(files, folder) {
    return files.filter((file) => file.folderId === folder.id).length;
}

export function countText(count) {
    return count === 1 ? "1 file" : `${count} files`;
}
