// Button that switches between the dark and the light theme and remembers the choice in this browser.
// It stands alone, so it can be put on any page: container.append(themeSwitch()).
// `className` picks the look: "btn" (a normal button, settings page) or "nav-item" (a menu entry).
import { clear, el } from "../dom.js";

const ONE_YEAR = 60 * 60 * 24 * 365;   // seconds

export function themeSwitch(className = "btn") {
    const root = document.documentElement;   // <html data-theme="...">, the colors are in css/base.css
    const button = el("button", { class: className, attrs: { type: "button" } });

    const draw = () => {
        const light = root.dataset.theme === "light";
        clear(button);
        button.append(el("span", { class: `icon icon--${light ? "moon" : "sun"}` }),
            el("span", { class: "nav-item__label", text: light ? "Dark theme" : "Light theme" }));
    };

    button.addEventListener("click", () => {
        const next = root.dataset.theme === "light" ? "dark" : "light";
        root.dataset.theme = next;
        document.cookie = `theme=${next}; Path=/; Max-Age=${ONE_YEAR}; SameSite=Strict`;
        draw();
    });

    draw();
    return button;
}
