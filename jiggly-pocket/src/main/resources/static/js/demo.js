// SAMPLE DATA for screens whose backend doesn't exist yet. Nothing here talks to the server and nothing is saved:
// it lives in this tab and is gone after a reload. Everything on screen that comes from here carries sampleBadge().
//
// The names, folders and stars are never sent anywhere. To connect a feature: add its request to js/api.js with the same name and result, use `api` instead of `demo`
// in the page, delete it here. When this file is empty, delete it.

const MINUTE = 60_000;
const DAY = 24 * 60;

const ago = (minutes) => new Date(Date.now() - minutes * MINUTE).toISOString();
const answer = (value) => Promise.resolve(structuredClone(value));   // like a server: a promise and a copy

let nextId = 100;

// ---------- files: folders, favourites, names, sharing (kept by the id of a real file) ----------

const folders = [{ id: "f1", name: "Documents" }, { id: "f2", name: "University" }, { id: "f3", name: "Photos" }];
const folderOf = new Map();
const names = new Map();
const starred = new Set();
const shares = new Map();   // file id → { people: [email], link: null | {expires, password, limit} }

const sharedWithMe = [
    { id: "s1", title: "lab-4-report.pdf", owner: "bob@example.com", createdAt: ago(130) },
    { id: "s2", title: "network-diagram.png", owner: "carol@example.com", createdAt: ago(2 * DAY) },
    { id: "s3", title: "meeting-notes.txt", owner: "bob@example.com", createdAt: ago(6 * DAY) },
];
const sharedByMe = [
    { id: "b1", title: "thesis-draft.pdf", with: "bob@example.com", createdAt: ago(40) },
    { id: "b2", title: "team-photo.jpg", with: "Link, expires in 5 days, password", createdAt: ago(3 * DAY) },
];
const trash = [
    { id: "t1", title: "old-notes.txt", deletedAt: ago(90), daysLeft: 30 },
    { id: "t2", title: "blurry-photo.jpg", deletedAt: ago(4 * DAY), daysLeft: 26 },
    { id: "t3", title: "invoice-november.pdf", deletedAt: ago(10 * DAY), daysLeft: 20 },
];

function removeFrom(list, id) {
    const at = list.findIndex((entry) => entry.id === id);
    if (at >= 0) {
        list.splice(at, 1);
    }
    return answer(null);
}

export const demo = {
    /** A real file from the server plus what only exists here: name, folder, star, sharing. */
    withExtras: (file) => ({
        ...file,
        title: names.get(file.id) ?? file.title,
        folder: folderOf.get(file.id) ?? null,
        starred: starred.has(file.id),
        sharedCount: (shares.get(file.id)?.people.length ?? 0) + (shares.get(file.id)?.link ? 1 : 0),
    }),

    listFolders: () => answer(folders),
    createFolder: (name) => {
        folders.push({ id: `f${nextId++}`, name });
        return answer(null);
    },
    moveFiles: (fileIds, folderId) => {
        fileIds.forEach((id) => (folderId ? folderOf.set(id, folderId) : folderOf.delete(id)));
        return answer(null);
    },
    renameFile: (id, name) => {
        names.set(id, name);
        return answer(null);
    },
    setStarred: (id, on) => {
        starred[on ? "add" : "delete"](id);
        return answer(null);
    },

    sharing: (fileId) => answer(shares.get(fileId) ?? { people: [], link: null }),
    saveSharing: (fileId, sharing) => {
        shares.set(fileId, structuredClone(sharing));
        return answer(null);
    },
    listSharedWithMe: () => answer(sharedWithMe),
    listSharedByMe: () => answer(sharedByMe),
    stopSharing: (id) => removeFrom(sharedByMe, id),

    listTrash: () => answer(trash),
    restoreFile: (id) => removeFrom(trash, id),
    deleteForGood: (id) => removeFrom(trash, id),
    emptyTrash: () => {
        trash.length = 0;
        return answer(null);
    },

    storage: () => answer({ usedMb: 120, limitMb: 500 }),
};
