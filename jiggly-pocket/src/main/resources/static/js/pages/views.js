// The screens behind the menu that live inside files.html and settings.html (js/router.js).
// A new screen = one entry in userViews() + one line in the menu (js/components/sidebar.js).
import { api } from "../api.js";
import { confirmDialog } from "../components/dialog.js";
import { openPreview } from "../components/preview.js";
import { sampleToast, toast } from "../components/toast.js";
import { alertBox, button, chip, fileIcon, iconButton, list, pageHead, pager, plainIcon, row, tabs } from "../components/ui.js";
import { demo } from "../demo.js";
import { clear, el, formatDate } from "../dom.js";
import { deviceName, eventInfo } from "../events.js";
import { FEATURES } from "../features.js";
import { securityLogView, usersView } from "./admin-views.js";
import { renderHome } from "./home.js";

export function userViews(me) {
    if (me.role === "ADMIN") {   // admins have no files, and only they get answers for these two from the server
        return { users: usersView, "security-log": securityLogView };
    }
    return {
        home: { title: "Home", render: (main) => renderHome(main, me) },
        recent: { title: "Recent", render: renderRecent },
        ...(FEATURES.sharing && { shared: { title: "Shared", render: renderShared } }),
        ...(FEATURES.favourites && { favourites: { title: "Favourites", render: renderFavourites } }),
        ...(FEATURES.trash && { trash: { title: "Trash", render: renderTrash } }),
        ...(FEATURES.allScreens && { screens: { title: "All screens", render: renderScreens } }),
    };
}

/** The user's real files, or a message in `main` when the server refuses. */
async function loadFiles(main) {
    try {
        return (await api.listFiles()).map(demo.withExtras);
    } catch (error) {
        main.append(alertBox(error.message));
        return [];
    }
}

function fileRow(file, files, ...actions) {
    return row({ left: fileIcon(file.title), title: file.title, sub: formatDate(file.createdAt) },
        iconButton("eye", `Preview ${file.title}`, { onClick: () => openPreview(file, files) }), ...actions);
}

function eventRow(event) {
    const { text, icon: name, bad } = eventInfo(event.type);
    const who = event.byAdmin ? "By an admin" : deviceName(event);
    return row({ left: plainIcon(name), title: text, sub: `${who} · ${formatDate(event.createdAt)}`, bad });
}

// ---------- shared ----------

async function renderShared(main) {
    const box = el("div", {});
    let side = "with-me";
    async function draw() {
        const rows = side === "with-me"
            ? (await demo.listSharedWithMe()).map((file) => row(
                { left: fileIcon(file.title), title: file.title, sub: `from ${file.owner} · ${formatDate(file.createdAt)}` },
                iconButton("download", `Download ${file.title}`, { onClick: () => sampleToast("There is no real file here.") })))
            : (await demo.listSharedByMe()).map((file) => row(
                { left: fileIcon(file.title), title: file.title, sub: `${file.with} · ${formatDate(file.createdAt)}` },
                button("Stop sharing", {
                    small: true, kind: "danger", onClick: async () => {
                        await demo.stopSharing(file.id);
                        await draw();
                        sampleToast("Sharing stopped.");
                    },
                })));
        clear(box);
        box.append(list(rows, "Nothing is shared here."));
    }
    main.append(pageHead("Shared", { sample: true, note: "Share a file with the share button in My files." }),
        tabs([{ id: "with-me", label: "Shared with me" }, { id: "by-me", label: "Shared by me" }], side, (id) => {
            side = id;
            draw();
        }), box);
    await draw();
}

// ---------- favourites ----------

async function renderFavourites(main) {
    const box = el("div", {});
    main.append(pageHead("Favourites", { note: "Files with a star in My files. There they are always at the top." }), box);

    async function draw() {
        const problem = el("div", {});
        const starred = (await loadFiles(problem)).filter((file) => file.favourite);
        box.replaceChildren(problem, list(starred.map((file) => fileRow(file, starred, iconButton("star-on", `Remove ${file.title} from favourites`, {
            pressed: true, onClick: async () => {
                try {
                    await api.setFavourite(file.id, false);
                } catch (error) {
                    toast(error.message, "error");
                }
                await draw();
            },
        }))), "No favourites yet. Click a star in My files."));
    }
    await draw();
}

// ---------- recent ----------

// "Sharing" comes back as a tab when sharing exists: one line here and a Kind in AuditEventType
const RECENT_TABS = [{ id: "all", label: "All" }, { id: "ACCOUNT", label: "Logins and security" }, { id: "FILES", label: "Files" }];

async function renderRecent(main) {
    const box = el("div", { class: "section" });
    let request = 0;

    async function load(kind, page) {
        const mine = ++request;
        let content;
        try {
            const { events, totalPages } = await api.listActivity(kind, page);
            content = [list(events.map(eventRow), "Nothing yet."), pager({ page, totalPages, onGo: (other) => load(kind, other) })];
        } catch (error) {
            content = [alertBox(error.message)];
        }
        if (mine === request) {   // otherwise another tab was clicked meanwhile
            box.replaceChildren(...content.filter(Boolean));
        }
    }

    main.append(pageHead("Recent", { note: "What happened in your account in the last 90 days. File names are never recorded. Something that wasn't you? Change your password." }),
        tabs(RECENT_TABS, "all", (kind) => load(kind, 0)), box);
    await load("all", 0);
}

// ---------- trash ----------

async function renderTrash(main) {
    const box = el("div", {});
    const empty = button("Empty trash", {
        kind: "danger", iconName: "trash", onClick: async () => {
            if (await confirmDialog({ title: "Empty trash?", text: "All files in the trash are deleted for good.", action: "Delete all", sample: true })) {
                await demo.emptyTrash();
                await draw();
                sampleToast("Trash emptied.");
            }
        },
    });
    async function draw() {
        const files = await demo.listTrash();
        empty.disabled = files.length === 0;
        clear(box);
        box.append(list(files.map((file) => row(
            { left: fileIcon(file.title), title: file.title, sub: `Deleted ${formatDate(file.deletedAt)} · ${file.daysLeft} days left` },
            button("Restore", {
                small: true, iconName: "restore", onClick: async () => {
                    await demo.restoreFile(file.id);
                    await draw();
                    sampleToast("File restored.");
                },
            }),
            iconButton("trash", `Delete ${file.title} for good`, {
                className: "icon-btn--danger", onClick: async () => {
                    if (await confirmDialog({ title: "Delete for good?", text: `"${file.title}" can't be restored afterwards.`, action: "Delete", sample: true })) {
                        await demo.deleteForGood(file.id);
                        await draw();
                        sampleToast("File deleted.");
                    }
                },
            }))), "The trash is empty."));
    }
    main.append(pageHead("Trash", {
        sample: true, actions: [empty],
        note: "Planned: deleted files stay here for 30 days. Today a file deleted in My files is gone at once.",
    }), box);
    await draw();
}

// ---------- all screens: the whole site at a glance ----------

const WORKS = ["ok", "Works"];
const PARTLY = [undefined, "Partly"];
const SAMPLE = ["sample", "Sample"];
const SCREENS = [
    ["Before the login", [
        ["Start page", "/#start", SAMPLE, "What Jiggly is. Not linked from anywhere yet"],
        ["Log in", "/?expired=1", WORKS, "With the 2FA step and the \"session ended\" message. Log out first"],
        ["Register", "/register.html", WORKS, "Create an account"],
        ["Shared link", "/#link", SAMPLE, "Open a file without an account"],
    ]],
    ["Files", [
        ["Home", "/files.html#home", PARTLY, "Files, 2FA and activity are real, sharing is not"],
        ["My files", "/files.html", PARTLY, "Upload, preview, search, download and delete are real. Stars and renaming too. Folders and sharing are not"],
        ["Shared", "/files.html#shared", SAMPLE, "Shared with me and by me"],
        ["Favourites", "/files.html#favourites", WORKS, "Files with a star"],
        ["Recent", "/files.html#recent", WORKS, "Logins, security and file actions"],
        ["Trash", "/files.html#trash", SAMPLE, "Restore or delete for good"],
    ]],
    ["Account", [
        ["Settings", "/settings.html", PARTLY, "Everything is real except deleting the account"],
    ]],
];

function renderScreens(main) {
    main.append(pageHead("All screens", { note: "The whole site at a glance, only while we build it." }),
        ...SCREENS.map(([title, screens]) => el("section", { class: "section" },
            el("h2", { class: "section-title", text: title }),
            el("div", { class: "screens" }, ...screens.map(([name, href, [kind, state], note]) =>
                el("a", { class: "screen", attrs: { href } },
                    el("span", { class: "card__head" }, el("span", { class: "section-title", text: name }), chip(state, kind)),
                    el("span", { class: "muted small", text: note })))))));
}
