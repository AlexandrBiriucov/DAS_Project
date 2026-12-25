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

// ---------- account ----------

const events = [
    { kind: "sharing", icon: "share", text: "You shared thesis-draft.pdf with bob@example.com", at: ago(40) },
    { kind: "sharing", icon: "share", text: "bob@example.com shared lab-4-report.pdf with you", at: ago(130) },
    { kind: "files", icon: "upload", text: "You uploaded team-photo.jpg", at: ago(220) },
    { kind: "logins", icon: "device", text: "Login from Chrome, Windows", at: ago(230) },
    { kind: "logins", icon: "alert", text: "Wrong password, login refused (Firefox, Linux)", at: ago(DAY + 60), bad: true },
    { kind: "files", icon: "trash", text: "You deleted blurry-photo.jpg", at: ago(4 * DAY) },
];
const sessions = [
    { id: "d1", device: "Chrome, Windows", place: "192.0.2.10", lastActive: ago(0), current: true },
    { id: "d2", device: "Safari, iPhone", place: "192.0.2.44", lastActive: ago(3 * 60), current: false },
    { id: "d3", device: "Firefox, Linux", place: "198.51.100.7", lastActive: ago(2 * DAY), current: false },
];

// ---------- admin ----------

const users = [
    ["alice@example.com", "USER", true, false, 14], ["admin@example.com", "ADMIN", true, false, 0],
    ["bob@example.com", "USER", false, false, 6], ["carol@example.com", "USER", true, false, 21],
    ["dave@example.com", "USER", false, false, 0], ["mallory@example.com", "USER", false, true, 2],
].map(([email, role, twoFactorEnabled, locked, fileCount], i) =>
    ({ id: `u${i}`, email, role, twoFactorEnabled, locked, fileCount, createdAt: ago((i + 3) * 5 * DAY) }));
const securityLog = [
    { at: ago(12), event: "Account locked", account: "mallory@example.com", from: "admin@example.com", kind: "admin", ok: true },
    { at: ago(14), event: "Wrong password", account: "mallory@example.com", from: "Firefox, Linux", kind: "logins", ok: false },
    { at: ago(16), event: "Wrong 2FA code", account: "alice@example.com", from: "Chrome, Windows", kind: "logins", ok: false },
    { at: ago(230), event: "Login", account: "alice@example.com", from: "Chrome, Windows", kind: "logins", ok: true },
    { at: ago(DAY), event: "2FA turned on", account: "carol@example.com", from: "Safari, iPhone", kind: "account", ok: true },
];

function removeFrom(list, id) {
    const at = list.findIndex((entry) => entry.id === id);
    if (at >= 0) {
        list.splice(at, 1);
    }
    return answer(null);
}

function setLocked(id, locked) {
    users.find((user) => user.id === id).locked = locked;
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

    listEvents: () => answer(events),
    storage: () => answer({ usedMb: 120, limitMb: 500 }),
    listSessions: () => answer(sessions),
    endSession: (id) => removeFrom(sessions, id),
    endOtherSessions: () => {
        sessions.splice(0, sessions.length, ...sessions.filter((session) => session.current));
        return answer(null);
    },

    // same names and results as the real admin requests in js/api.js; used only to show the page to non-admins
    adminStats: () => answer({
        users: users.length,
        locked: users.filter((user) => user.locked).length,
        withTwoFactor: users.filter((user) => user.twoFactorEnabled).length,
        files: users.reduce((sum, user) => sum + user.fileCount, 0),
    }),
    adminUsers: (search) => {
        const found = users.filter((user) => user.email.includes(search.toLowerCase()));
        return answer({ users: found, page: 0, totalPages: 1, totalUsers: found.length });
    },
    lockUser: (id) => setLocked(id, true),
    unlockUser: (id) => setLocked(id, false),
    listSecurityLog: () => answer(securityLog),
};
