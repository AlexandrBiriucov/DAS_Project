// The Home screen (/files.html#home): the safe with the state of the account, the latest files and the favourites.
// Everything is real data; only "Shared with you" is a sample, hidden until sharing exists (js/features.js).
import { api } from "../api.js";
import { openPreview } from "../components/preview.js";
import { toast } from "../components/toast.js";
import { alertBox, button, card, fileIcon, icon, iconButton, list, row } from "../components/ui.js";
import { uploadAll } from "../components/upload-queue.js";
import { demo } from "../demo.js";
import { el, formatDate, safeLogo } from "../dom.js";
import { eventInfo } from "../events.js";
import { FEATURES } from "../features.js";
import { play } from "../sound.js";

const LATEST = 5;
const WARN_DAYS = 7;   // failed attempts older than this are not shown here any more, only in Recent

export async function renderHome(main, me) {
    const title = el("h1", { class: "vault__title", text: "Your safe" });
    const text = el("p", { text: "Loading…" });
    const problem = el("div", {});
    const uploads = el("ul", { class: "uploads" });
    const latest = el("div", { class: "home__files" });
    const favourites = el("div", { class: "home__files" });

    async function refresh() {
        let files;
        try {
            files = (await api.listFiles()).map(demo.withExtras);
            problem.replaceChildren();
        } catch (error) {
            text.textContent = "";
            problem.replaceChildren(alertBox(error.message));
            return;
        }
        title.textContent = files.length === 0 ? "Your safe is empty" : `${files.length} ${files.length === 1 ? "file" : "files"} under lock`;
        text.textContent = files.length === 0
            ? "Add your first file. It is encrypted before it is saved, and other users can never open it."
            : "Every file is encrypted before it is saved, and other users can never open it.";
        latest.replaceChildren(fileList(files.slice(0, LATEST), "Your newest files will be here."));   // the server sends the newest first
        favourites.replaceChildren(fileList(files.filter((file) => file.favourite).slice(0, LATEST), "Click a star next to a file to keep it here."));
    }

    function fileList(files, emptyText) {
        return list(files.map((file) => row({ left: fileIcon(file.title), title: file.title, sub: formatDate(file.createdAt) },
            FEATURES.favourites && iconButton(file.favourite ? "star-on" : "star",
                file.favourite ? `Remove ${file.title} from favourites` : `Add ${file.title} to favourites`,
                { pressed: file.favourite, onClick: () => toggleStar(file) }),
            iconButton("eye", `Preview ${file.title}`, { onClick: () => openPreview(file, files) }))), emptyText);
    }

    async function toggleStar(file) {
        try {
            await api.setFavourite(file.id, !file.favourite);
        } catch (error) {
            toast(error.message, "error");   // e.g. "Not found": deleted in another window
        }
        await refresh();
    }

    main.append(
        el("section", { class: "vault" },
            el("div", { class: "vault__text" }, title, text, problem,
                el("div", { class: "actions" }, ...uploadControl(uploads, refresh),
                    el("a", { class: "btn", attrs: { href: "/files.html" } }, icon("files"), "All files")),
                uploads),
            el("div", { class: "vault__pic" }, safeLogo()),
            el("div", { class: "facts" }, twoFactorFact(me), devicesFact(), attemptsFact())),
        el("div", { class: `home__lists${FEATURES.favourites ? "" : " home__lists--one"}` },
            section("Latest files", "/files.html", "All files", latest),
            FEATURES.favourites && section("Favourites", "/files.html#favourites", "Show all", favourites)));
    if (FEATURES.sharing) {
        main.append(await sharedCard());
    }
    await refresh();
}

function section(title, href, linkText, content) {
    return el("section", { class: "section" },
        el("div", { class: "card__head" }, el("h2", { class: "section-title", text: title }),
            el("a", { class: "small card__link", text: linkText, attrs: { href } })),
        content);
}

/** The button opens the file window right here; every file is checked by the server as on My files. */
function uploadControl(uploads, refresh) {
    const input = el("input", { attrs: { type: "file", multiple: true, hidden: true, accept: ".png,.jpg,.jpeg,.gif,.pdf,.txt", "aria-label": "Files to upload" } });
    const start = button("Upload files", { iconName: "upload", kind: "primary", onClick: () => input.click() });
    input.addEventListener("change", async () => {
        const chosen = [...input.files];
        if (chosen.length === 0) {
            return;
        }
        start.disabled = true;
        const { done, failed } = await uploadAll(uploads, chosen, "");
        start.disabled = false;
        input.value = "";   // so the same file can be chosen again
        play(failed > 0 ? "error" : "done");
        uploads.querySelectorAll(".is-done").forEach((line) => line.remove());   // refused files stay with their reason
        if (done > 0) {
            toast(done === 1 ? "1 file uploaded." : `${done} files uploaded.`);
        }
        await refresh();
    });
    return [start, input];
}

// ---------- the three facts under the safe ----------

/** Returns the link and a function that fills it. */
function fact(iconName, href) {
    const sign = icon(iconName);
    const title = el("strong", { text: "Checking…" });
    const note = el("span", { class: "muted small" });
    const node = el("a", { class: "fact", attrs: { href } }, sign, title, note);
    return {
        node,
        fill(titleText, noteText, { bad = false, iconName: other = iconName } = {}) {
            sign.className = `icon icon--${other}`;
            title.textContent = titleText;
            note.textContent = noteText;
            node.classList.toggle("is-bad", bad);
        },
    };
}

function twoFactorFact(me) {
    const { node, fill } = fact("phone", "/settings.html");
    if (me.twoFactorEnabled) {
        fill("Two-factor login on", "A code is needed to log in");
    } else {
        fill("Two-factor login off", "Turn it on in Settings", { bad: true });
    }
    return node;
}

function devicesFact() {
    const { node, fill } = fact("device", "/settings.html");
    api.listSessions()
        .then(({ length }) => fill(length === 1 ? "1 device logged in" : `${length} devices logged in`,
            length === 1 ? "Only this one" : "Not all yours? Log them out"))
        .catch((error) => fill("Devices", error.message));
    return node;
}

function attemptsFact() {
    const { node, fill } = fact("check", "/files.html#recent");
    api.listActivity("ACCOUNT", 0)
        .then(({ events, totalPages }) => {
            const since = Date.now() - WARN_DAYS * 24 * 60 * 60 * 1000;
            const recent = events.filter((event) => new Date(event.createdAt).getTime() >= since);
            const failed = recent.filter((event) => eventInfo(event.type).bad);
            const more = totalPages > 1 && recent.length === events.length;   // this page doesn't reach back far enough
            if (failed.length === 0) {
                fill("No failed attempts", more ? "In your latest logins" : `In the last ${WARN_DAYS} days`);
            } else {
                const number = `${failed.length}${more ? "+" : ""}`;
                fill(number === "1" ? "1 failed attempt" : `${number} failed attempts`, `Last one ${formatDate(failed[0].createdAt)}`, { bad: true, iconName: "alert" });
            }
        })
        .catch((error) => fill("Activity", error.message));
    return node;
}

// ---------- sample until sharing exists ----------

async function sharedCard() {
    const shared = await demo.listSharedWithMe();
    return card("Shared with you", { sample: true, action: el("a", { class: "small card__link", text: "Show all", attrs: { href: "/files.html#shared" } }) },
        list(shared.slice(0, 3).map((file) => row({ left: fileIcon(file.title), title: file.title, sub: `from ${file.owner}` })), "Nothing yet."));
}
