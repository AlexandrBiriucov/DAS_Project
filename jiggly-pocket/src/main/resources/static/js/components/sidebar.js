// The menu on the left, the same on every logged-in page.
// A new page = one new line in PAGES (and the page in PUBLIC_STATIC_FILES in SecurityConfig).
// The theme switch is on the settings page.
import { api } from "../api.js";
import { clear, el } from "../dom.js";

// `role`: only shown to that role. Just for looks: the server checks the role on every request itself.
const PAGES = [
    { href: "/files.html", label: "My files", icon: "files", role: "USER" },
    { href: "/settings.html", label: "Settings", icon: "settings" },
];

/** Fills <nav id="sidebar"> for the logged-in `user` ({id, email, role, twoFactorEnabled}). */
export function renderSidebar(nav, user) {
    clear(nav);
    const pages = PAGES.filter((page) => !page.role || page.role === user.role);
    nav.append(
        el("a", { class: "brand", attrs: { href: pages[0].href } },
            el("img", { attrs: { src: "/img/logo.svg", alt: "", width: 28, height: 28 } }), "Jiggly"),
        ...pages.map(pageLink),
        el("div", { class: "sidebar__bottom" },
            el("p", { class: "sidebar__user", text: user.email }),
            logoutButton()));
}

function pageLink({ href, label, icon }) {
    const current = window.location.pathname === href;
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
