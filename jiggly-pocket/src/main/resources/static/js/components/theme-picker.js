// The theme cards on the Settings page. A new theme = one line in THEMES + one block of colors in css/base.css.
import { el, safeLogo } from "../dom.js";
import { spreadFrom } from "../motion.js";
import { savePref } from "../prefs.js";

const THEMES = [
    { id: "calm", label: "Calm" },
    { id: "neon", label: "Neon" },
    { id: "ocean", label: "Ocean" },
    { id: "plum", label: "Plum" },
    { id: "light", label: "Light" },
    { id: "sand", label: "Sand" },
];
const STEP = { ArrowRight: 1, ArrowDown: 1, ArrowLeft: -1, ArrowUp: -1 };

export function themePicker() {
    const root = document.documentElement;   // <html data-theme="...">, the colors are in css/base.css
    const cards = THEMES.map(({ id, label }) => el("button", {
        class: "theme-card",
        attrs: { type: "button", role: "radio", "data-theme": id, "data-sound": "safe" },
    }, safeLogo(), label));

    const draw = () => {
        const current = cards.find((card) => card.dataset.theme === root.dataset.theme) ?? cards[0];
        for (const card of cards) {
            card.setAttribute("aria-checked", String(card === current));
            card.tabIndex = card === current ? 0 : -1;   // Tab reaches the chosen card, the arrow keys the others
        }
    };
    const choose = (card) => {
        if (card.dataset.theme === root.dataset.theme) {
            return;
        }
        savePref("theme", card.dataset.theme);
        spreadFrom(card, () => {
            root.dataset.theme = card.dataset.theme;
            draw();
        });
    };

    cards.forEach((card, i) => {
        card.addEventListener("click", () => choose(card));
        card.addEventListener("keydown", (event) => {
            if (event.key in STEP) {
                event.preventDefault();
                const next = cards[(i + STEP[event.key] + cards.length) % cards.length];
                next.focus();
                next.click();
            }
        });
    });
    draw();
    return el("div", { class: "theme-picker", attrs: { role: "radiogroup", "aria-label": "Theme" } }, cards);
}
