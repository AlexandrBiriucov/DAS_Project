// The menu on the left, the same on every logged-in page.
// A new page = one new line in PAGES (and the page in PUBLIC_STATIC_FILES in SecurityConfig).
// Themes, sound and motion are on the settings page; the sound can be turned off here too.
import { api } from "../api.js";
import { $, clear, el, safeLogo } from "../dom.js";
import { FEATURES } from "../features.js";
import { openFolderId } from "../folders.js";
import { soundButton } from "./sound-button.js";

// `feature`: only shown when it's switched on in js/features.js. `role`: only shown to that role. Just for looks: the server checks the role on every request itself.
const PAGES = [
    { href: "/files.html", label: "My files", icon: "files", role: "USER" },
    { href: "/settings.html", label: "Settings", icon: "settings" },
];

/** Fills <nav id="sidebar"> for the logged-in `user` ({id, email, role, twoFactorEnabled}). */
export function renderSidebar(nav, user) {
    user = { role: "USER", ...user };   // a server without roles doesn't send one
    clear(nav);
    const pages = PAGES.filter((page) => (!page.role || page.role === user.role) && (!page.feature || FEATURES[page.feature]));
    nav.append(
        el("a", { class: "brand", attrs: { href: pages[0].href } },
            el("img", { attrs: { src: "/img/logo.svg", alt: "", width: 28, height: 28 } }), "Jiggly"),
        ...pages.map(pageLink),
        el("div", { class: "sidebar__bottom" },
            el("p", { class: "sidebar__user", text: user.email }),
            logoutButton()));
    $(".brand img", nav).replaceWith(safeLogo());   // drawn in the colors of the theme
    $(".sidebar__bottom", nav).prepend(soundButton());
}

// Screens inside a page (/files.html#shared, see js/router.js), in the menu between "My files" and "Settings".
PAGES.splice(1, 0,
    { href: "/files.html#shared", label: "Shared", icon: "share", role: "USER", feature: "sharing" },
    { href: "/files.html#favourites", label: "Favourites", icon: "star", role: "USER", feature: "favourites" },
    { href: "/files.html#recent", label: "Recent", icon: "clock", role: "USER" },
    { href: "/files.html#trash", label: "Trash", icon: "trash", role: "USER", feature: "trash" },
    { href: "/settings.html#users", label: "Users", icon: "users", role: "ADMIN" },
    { href: "/settings.html#security-log", label: "Security log", icon: "log", role: "ADMIN" });
PAGES.unshift({ href: "/files.html#home", label: "Home", icon: "home", role: "USER" });
PAGES.push({ href: "/files.html#screens", label: "All screens", icon: "grid", role: "USER", feature: "allScreens" });

window.addEventListener("hashchange", () => {
    for (const link of document.querySelectorAll(".sidebar a.nav-item")) {
        link.toggleAttribute("aria-current", false);
        if (isCurrent(link.getAttribute("href"))) {
            link.setAttribute("aria-current", "page");
        }
    }
});

function isCurrent(href) {
    const hash = openFolderId() ? "" : window.location.hash;   // an open folder belongs to "My files"
    return window.location.pathname + hash === href;
}

function pageLink({ href, label, icon }) {
    const current = isCurrent(href);
    return el("a", { class: "nav-item", attrs: { href, "aria-current": current ? "page" : null } },
        el("span", { class: `icon icon--${icon}` }), label);
}

function logoutButton() {
    const button = el("button", { class: "nav-item", attrs: { type: "button" } },
        el("span", { class: "icon icon--logout" }), el("span", { class: "nav-item__label", text: "Log out" }));
    button.addEventListener("click", async () => {
        button.disabled = true;
        try {
            await api.logout();
        } finally {
            window.location.assign("/");
        }
    });
    return button;
}
