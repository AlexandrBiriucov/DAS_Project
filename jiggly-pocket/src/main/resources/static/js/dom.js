// The only way pages build or change the DOM.
// Text always goes in with textContent (or as a text node), so user data such as file names
// and descriptions is shown as text and can never become HTML or script.

const FORBIDDEN_ATTRIBUTE = /^(on|style$|srcdoc$)/i;
const SCRIPT_URL = /^\s*(javascript|data|vbscript):/i;

/**
 * Creates an element.
 *   el("p", { class: "muted", text: file.description })
 *   el("a", { class: "btn", text: "Download", attrs: { href: url, download: true } })
 *   el("li", { class: "row" }, child1, child2, "plain text")
 * Refuses on...= / style / srcdoc attributes and script URLs, so no inline code can sneak in.
 */
export function el(tag, options = {}, ...children) {
    const node = document.createElement(tag);
    const { class: className, text, attrs } = options;
    if (className) {
        node.className = className;
    }
    if (text !== undefined && text !== null) {
        node.textContent = String(text);
    }
    for (const [name, value] of Object.entries(attrs || {})) {
        if (FORBIDDEN_ATTRIBUTE.test(name)) {
            throw new Error(`Refused attribute: ${name}`);
        }
        if (value === false || value === null || value === undefined) {
            continue;
        }
        const stringValue = value === true ? "" : String(value);
        if ((name === "href" || name === "src") && SCRIPT_URL.test(stringValue)) {
            throw new Error(`Refused URL in ${name}`);
        }
        node.setAttribute(name, stringValue);
    }
    for (const child of children.flat()) {
        if (child === null || child === undefined || child === false) {
            continue;
        }
        node.append(child instanceof Node ? child : document.createTextNode(String(child)));
    }
    return node;
}

const SVG = "http://www.w3.org/2000/svg";

/** The logo. Unlike an <img> it takes the colors of the theme around it (--safe-* in css/base.css). */
export function safeLogo() {
    const svg = document.createElementNS(SVG, "svg");
    svg.setAttribute("class", "safe");
    svg.setAttribute("aria-hidden", "true");
    const use = document.createElementNS(SVG, "use");
    use.setAttribute("href", "/img/logo.svg#safe");
    svg.append(use);
    return svg;
}

/** document.querySelector that fails loudly when the page and the script disagree. */
export function $(selector, root = document) {
    const node = root.querySelector(selector);
    if (!node) {
        throw new Error(`Missing element: ${selector}`);
    }
    return node;
}

export function clear(node) {
    node.replaceChildren();
}

/** Shows a message box (`kind` = "error" or "success"). The text is set with textContent. */
export function showMessage(box, text, kind = "error") {
    box.textContent = text;
    box.classList.remove("alert--error", "alert--success");
    box.classList.add(`alert--${kind}`);
    box.hidden = false;
}

export function hideMessage(box) {
    box.textContent = "";
    box.hidden = true;
}

/** Disables a button while a request runs and shows a short "busy" label. */
export function setBusy(button, busy, busyText = "Please wait…") {
    button.setAttribute("aria-busy", String(busy));
    if (busy) {
        button.dataset.label = button.textContent;
        button.textContent = busyText;
        button.disabled = true;
    } else {
        button.textContent = button.dataset.label || button.textContent;
        button.disabled = false;
    }
}

const DATE_FORMAT = new Intl.DateTimeFormat(undefined, { dateStyle: "medium", timeStyle: "short" });

export function formatDate(iso) {
    const date = new Date(iso);
    return Number.isNaN(date.getTime()) ? "" : DATE_FORMAT.format(date);
}

export function formatBytes(bytes) {
    if (bytes < 1024) {
        return `${bytes} B`;
    }
    if (bytes < 1024 * 1024) {
        return `${(bytes / 1024).toFixed(1)} KB`;
    }
    return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}
