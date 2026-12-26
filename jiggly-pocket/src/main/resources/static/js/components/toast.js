// Short messages in the corner that go away by themselves.
import { el } from "../dom.js";
import { play } from "../sound.js";

const VISIBLE_MS = 4500;
let box = null;

function container() {
    if (!box) {
        // a popover is drawn above open dialogs too
        box = el("div", { class: "toasts", attrs: { role: "status", popover: "manual" } });
        document.body.append(box);
    }
    return box;
}

/** kind: "success" or "error". */
export function toast(text, kind = "success") {
    const node = el("p", { class: `alert alert--${kind} toast`, text });
    const parent = container();
    if (parent.showPopover) {
        if (parent.matches(":popover-open")) {
            parent.hidePopover();
        }
        parent.showPopover();
    }
    parent.replaceChildren(node);   // only the newest one, they would cover the page
    play(kind === "error" ? "error" : "done");
    window.setTimeout(() => {
        node.remove();
        if (parent.childElementCount === 0) {
            parent.hidePopover?.();
        }
    }, VISIBLE_MS);
}

/** For actions of js/demo.js: says clearly that nothing really happened on the server. */
export function sampleToast(text) {
    toast(`${text} Example only: nothing was saved.`);
}
