// The screens behind the menu that live inside files.html and settings.html (js/router.js).
// A new screen = one entry in userViews() + one line in the menu (js/components/sidebar.js).
import { api } from "../api.js";
import { confirmDialog } from "../components/dialog.js";
import { openPreview } from "../components/preview.js";
import { sampleToast } from "../components/toast.js";
import { button, card, chip, fileIcon, icon, iconButton, list, numberTile, pageHead, plainIcon, row, tabs } from "../components/ui.js";
import { demo } from "../demo.js";
import { clear, el, formatDate } from "../dom.js";
import { securityLogView, usersView } from "./admin-views.js";

const LATEST = 5;

export function userViews(me) {
    const isAdmin = me.role === "ADMIN";
    return {
        home: { title: "Home", render: (main) => renderHome(main, me) },
        shared: { title: "Shared", render: renderShared },
        favourites: { title: "Favourites", render: renderFavourites },
        recent: { title: "Recent", render: renderRecent },
        trash: { title: "Trash", render: renderTrash },
        screens: { title: "All screens", render: renderScreens },
        users: usersView(!isAdmin),
        "security-log": securityLogView,
    };
}

function linkTo(href, text) {
    return el("a", { class: "small card__link", text, attrs: { href } });
}

/** The user's real files, or a message in `main` when the server refuses. */
async function loadFiles(main) {
    try {
        return (await api.listFiles()).map(demo.withExtras);
    } catch (error) {
        main.append(el("p", { class: "alert alert--error", text: error.message, attrs: { role: "alert" } }));
        return [];
    }
}

function fileRow(file, files, ...actions) {
    return row({ left: fileIcon(file.title), title: file.title, sub: formatDate(file.createdAt) },
        iconButton("eye", `Preview ${file.title}`, { onClick: () => openPreview(file, files) }), ...actions);
}

function eventRow(event) {
    return row({ left: plainIcon(event.icon), title: event.text, sub: formatDate(event.at), bad: event.bad });
}

// ---------- home ----------

async function renderHome(main, me) {
    main.append(pageHead("Home", { actions: [el("a", { class: "btn btn--primary", attrs: { href: "/files.html" } }, icon("upload"), "Upload")] }));
    const files = await loadFiles(main);
    const [shared, events] = await Promise.all([demo.listSharedWithMe(), demo.listEvents()]);
    const latest = files.slice(0, LATEST);   // the server sends the newest first
    main.append(
        el("div", { class: "number-tiles" },
            numberTile(files.length === 1 ? "file" : "files", files.length, "files"),
            numberTile("favourites (sample)", files.filter((file) => file.starred).length, "star"),
            numberTile("shared with you (sample)", shared.length, "share"),
            numberTile("two-factor login", me.twoFactorEnabled ? "On" : "Off", "phone")),
        el("div", { class: "columns" },
            card("Latest files", { action: linkTo("/files.html", "All files") },
                list(latest.map((file) => fileRow(file, latest)), "No files yet. Upload your first one.")),
            card("Security", { action: linkTo("/settings.html", "Settings") }, el("ul", { class: "status-list" },
                el("li", {}, icon("lock"), "Files are encrypted"),
                el("li", { class: me.twoFactorEnabled ? "" : "is-off" }, icon("phone"), me.twoFactorEnabled ? "2FA is on" : "2FA is off: turn it on in Settings"))),
            card("Recent activity", { sample: true, action: linkTo("/files.html#recent", "Show all") }, list(events.slice(0, 3).map(eventRow), "Nothing yet.")),
            card("Shared with you", { sample: true, action: linkTo("/files.html#shared", "Show all") },
                list(shared.slice(0, 3).map((file) => row({ left: fileIcon(file.title), title: file.title, sub: `from ${file.owner}` })), "Nothing yet."))));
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

// ---------- favourites: real files, the star itself is only kept in this tab ----------

async function renderFavourites(main) {
    main.append(pageHead("Favourites", { sample: true, note: "Files with a star in My files. Until the server can store them, they are gone after a reload." }));
    const box = el("div", {});
    main.append(box);
    const files = await loadFiles(main);
    function draw() {
        const starred = files.map(demo.withExtras).filter((file) => file.starred);
        clear(box);
        box.append(list(starred.map((file) => fileRow(file, starred, iconButton("star-on", `Remove ${file.title} from favourites`, {
            pressed: true, onClick: async () => {
                await demo.setStarred(file.id, false);
                draw();
            },
        }))), "No favourites yet. Click a star in My files."));
    }
    draw();
}

// ---------- recent ----------

async function renderRecent(main) {
    const events = await demo.listEvents();
    const box = el("div", {});
    const draw = (kind) => box.replaceChildren(list(events.filter((event) => kind === "all" || event.kind === kind).map(eventRow), "Nothing yet."));
    main.append(pageHead("Recent", { sample: true, note: "What happened in your account lately." }),
        tabs([{ id: "all", label: "All" }, { id: "files", label: "Files" }, { id: "sharing", label: "Sharing" }, { id: "logins", label: "Logins" }], "all", draw), box);
    draw("all");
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
        ["Home", "/files.html#home", PARTLY, "Files and 2FA are real, sharing and activity are not"],
        ["My files", "/files.html", PARTLY, "Upload, preview, search, download and delete are real. Folders, stars, renaming and sharing are not"],
        ["Shared", "/files.html#shared", SAMPLE, "Shared with me and by me"],
        ["Favourites", "/files.html#favourites", SAMPLE, "Files with a star"],
        ["Recent", "/files.html#recent", SAMPLE, "Uploads, sharing, logins"],
        ["Trash", "/files.html#trash", SAMPLE, "Restore or delete for good"],
    ]],
    ["Account and admin", [
        ["Settings", "/settings.html", PARTLY, "Themes, sound and 2FA are real. Sessions, password and deleting the account are not"],
        ["Users (admin)", "/files.html#users", SAMPLE, "Example data here. A real admin sees the real accounts in the menu"],
        ["Security log (admin)", "/files.html#security-log", SAMPLE, "Logins, refused logins, admin actions"],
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
