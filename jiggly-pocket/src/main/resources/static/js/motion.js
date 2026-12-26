// Animations started from code (rows of the file list, the theme change). Hover and press effects are pure CSS: css/motion.css.
// On/off is <html data-motion="on|off">, set by js/theme.js before the page is drawn.
import { savePref } from "./prefs.js";

const root = document.documentElement;
const EASE_OUT = "cubic-bezier(0.2, 0.9, 0.3, 1)";
const MAX_STEPS = 10;   // with a long list the last rows must not wait for seconds

export function motionOn() {
    return root.dataset.motion !== "off";
}

export function setMotion(on) {
    root.dataset.motion = on ? "on" : "off";
    savePref("motion", root.dataset.motion);
}

/** New rows slide in, one shortly after the other. */
export function slideIn(nodes) {
    if (!motionOn()) {
        return;
    }
    nodes.forEach((node, i) => node.animate(
        { opacity: [0, 1], transform: ["translateY(12px)", "none"] },
        { duration: 320, delay: Math.min(i, MAX_STEPS) * 45, easing: EASE_OUT, fill: "backwards" }));
}

/**
 * A deleted row slides away. Resolves when it's gone, so the list can be drawn again, and never later than after a
 * moment: browsers pause animations in a hidden tab, and nothing important may wait for that.
 */
export async function slideOut(node) {
    if (!motionOn()) {
        return;
    }
    const duration = 200;
    const animation = node.animate({ opacity: [1, 0], transform: ["none", "translateX(60px) scale(0.96)"] },
        { duration, easing: EASE_OUT, fill: "forwards" });
    await Promise.race([
        animation.finished.catch(() => {}),   // the row was removed in the meantime: nothing left to animate
        new Promise((resolve) => window.setTimeout(resolve, duration * 2)),
    ]);
}

/** Runs `change` (which switches the colors); the new colors spread in a circle from the middle of `source`. */
export async function spreadFrom(source, change) {
    if (!motionOn() || !document.startViewTransition) {
        change();
        return;
    }
    const box = source.getBoundingClientRect();
    const x = box.x + box.width / 2;
    const y = box.y + box.height / 2;
    const radius = Math.hypot(Math.max(x, window.innerWidth - x), Math.max(y, window.innerHeight - y));
    try {
        await document.startViewTransition(change).ready;
        root.animate(
            { clipPath: [`circle(0 at ${x}px ${y}px)`, `circle(${radius}px at ${x}px ${y}px)`] },
            { duration: 520, easing: "ease-out", pseudoElement: "::view-transition-new(root)" });
    } catch {
        // the browser skipped the animation (e.g. hidden tab); `change` runs anyway
    }
}
