// Sort orders for the file list ("Sort" menu on the files page).
// Display only: the server always sends newest first, this only reorders what is already loaded.
// A new order = one entry in SORTS (the menu shows them in this order; the first one is the default).

const NAMES = new Intl.Collator(undefined, { sensitivity: "base", numeric: true });   // "a2" before "a10", "A" = "a"

const byName = (a, b) => NAMES.compare(a.title, b.title);
const time = (file) => Date.parse(file.createdAt) || 0;

export const SORTS = [
    { id: "newest", label: "Newest first", compare: (a, b) => time(b) - time(a) },
    { id: "oldest", label: "Oldest first", compare: (a, b) => time(a) - time(b) },
    { id: "name", label: "Name A–Z", compare: byName },
    { id: "name-desc", label: "Name Z–A", compare: (a, b) => byName(b, a) },
];

/** A sorted copy of `files` (the list itself is not changed), files with a star first. Unknown id → the default order. */
export function sortFiles(files, sortId) {
    const sort = SORTS.find((entry) => entry.id === sortId) || SORTS[0];
    return [...files].sort((a, b) => Number(b.favourite) - Number(a.favourite) || sort.compare(a, b));   // stable: equal entries keep the server's order
}
