// Screens for people who aren't logged in, inside index.html: the start page (/#start) and a shared link (/#link).
import { button, card, field, fileIcon, icon, sampleBadge } from "../components/ui.js";
import { sampleToast } from "../components/toast.js";
import { el, safeLogo } from "../dom.js";
import { FEATURES } from "../features.js";

const PROMISES = [
    ["lock", "Encrypted storage", "Every file is encrypted with AES-256 before it is saved."],
    ["phone", "Two-factor login", "Add a code from your phone to your password."],
    ["user", "Only yours", "Nobody else can open your files, not even an admin."],
];

function brand() {
    return el("a", { class: "brand", attrs: { href: "/#start" } }, safeLogo(), "Jiggly");
}

function renderStart(main) {
    main.classList.add("start");
    main.append(
        el("header", { class: "start__top" }, brand(), el("a", { class: "btn", text: "Log in", attrs: { href: "/" } })),
        el("div", { class: "start__hero" },
            el("div", { class: "section" },
                el("h1", { text: "Your files, locked for everyone else" }),
                el("p", { class: "muted start__lead", text: "Jiggly encrypts every file before it is saved. Only you can open it." }),
                el("div", { class: "actions" }, el("a", { class: "btn btn--primary", text: "Create account", attrs: { href: "/register.html" } }))),
            el("div", { class: "start__safe" }, safeLogo())),
        el("div", { class: "start__features" }, ...PROMISES.map(([name, title, text]) =>
            el("section", { class: "section" }, icon(name), el("h2", { class: "section-title", text: title }), el("p", { class: "muted", text })))));
}

function renderLink(main) {
    main.classList.add("auth");
    const form = el("form", { class: "form", attrs: { method: "post" } },
        field("Password of the link", { type: "text", name: "password", required: true, maxlength: 128, autocomplete: "off" }),
        button("Open file", { kind: "primary", iconName: "lock", type: "submit" }));
    const box = card("Someone sent you a file", { sample: true },
        el("p", { class: "muted", text: "This link has a password. Ask the person who sent it. In this example any text works." }), form);
    form.addEventListener("submit", (event) => {
        event.preventDefault();
        box.replaceChildren(
            el("div", { class: "card__head" }, el("h1", { class: "section-title", text: "Your file is ready" }), sampleBadge()),
            el("div", { class: "file-row" }, fileIcon("lab-4-report.pdf"),
                el("div", {}, el("p", { class: "file-row__title", text: "lab-4-report.pdf" }), el("p", { class: "file-row__meta", text: "1.2 MB · from bob@example.com" }))),
            button("Download", { kind: "primary", iconName: "download", onClick: () => sampleToast("There is no real file here.") }));
    });
    main.append(el("div", { class: "auth__panel section" }, brand(), box));
}

export const PUBLIC_VIEWS = {
    start: { title: "Your files, locked for everyone else", render: renderStart },
    ...(FEATURES.shareLinks && { link: { title: "Shared file", render: renderLink } }),
};
