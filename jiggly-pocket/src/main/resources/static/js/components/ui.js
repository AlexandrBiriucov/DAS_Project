// Small building blocks used by every page. Text always goes through el(), so it's shown as text, never as HTML.
import { el } from "../dom.js";
import { fileTypeOf } from "../file-types.js";

export function icon(name) {
    return el("span", { class: `icon icon--${name}` });
}

/** kind: "primary", "danger" or nothing. */
export function button(label, { iconName, kind, small, onClick, type = "button" } = {}) {
    const node = el("button", {
        class: `btn${kind ? ` btn--${kind}` : ""}${small ? " btn--small" : ""}`, attrs: { type },
    }, iconName ? icon(iconName) : null, label);
    if (onClick) {
        node.addEventListener("click", () => onClick(node));
    }
    return node;
}

/** A button with only an icon; `label` is read by screen readers and shown as a tooltip. */
export function iconButton(iconName, label, { onClick, pressed, className = "" } = {}) {
    const node = el("button", {
        class: `icon-btn ${className}`.trim(),
        attrs: { type: "button", title: label, "aria-label": label, "aria-pressed": pressed === undefined ? null : String(pressed) },
    }, icon(iconName));
    if (onClick) {
        node.addEventListener("click", () => onClick(node));
    }
    return node;
}

/** Marks everything that comes from js/demo.js, so nobody takes it for a working feature. */
export function sampleBadge() {
    return el("span", { class: "chip chip--sample", text: "Sample", attrs: { title: "Example only: the server part doesn't exist yet, nothing is saved" } });
}

/** kind: "ok", "bad" or nothing. */
export function chip(text, kind) {
    return el("span", { class: `chip${kind ? ` chip--${kind}` : ""}`, text });
}

export function pageHead(title, { note, sample, actions = [] } = {}) {
    return el("header", { class: "page-head" },
        el("div", {},
            el("div", { class: "page-head__title" }, el("h1", { class: "dash__title", text: title }), sample ? sampleBadge() : null),
            note ? el("p", { class: "muted page-head__note", text: note }) : null),
        el("div", { class: "actions" }, ...actions));
}

export function card(title, { sample, action } = {}, ...children) {
    return el("section", { class: "card section" },
        title ? el("div", { class: "card__head" }, el("h2", { class: "section-title", text: title }), sample ? sampleBadge() : null, action) : null,
        ...children);
}

/** Buttons of which one is active. onChange(id) is called on a click; the caller draws again. */
export function tabs(items, activeId, onChange) {
    const buttons = items.map(({ id, label }) => {
        const tab = el("button", { class: "tab", text: label, attrs: { type: "button", "aria-pressed": String(id === activeId) } });
        tab.addEventListener("click", () => {
            buttons.forEach((other) => other.setAttribute("aria-pressed", String(other === tab)));
            onChange(id);
        });
        return tab;
    });
    return el("div", { class: "tabs" }, ...buttons);
}

/** The colored square with the icon of a file type. */
export function fileIcon(fileName) {
    const type = fileTypeOf(fileName).id;
    return el("span", { class: `file-row__icon type--${type}` }, icon(type));
}

/** One line of a list: square on the left, two lines of text, buttons on the right. */
export function row({ left, title, sub, bad }, ...actions) {
    return el("li", { class: "file-row" }, left,
        el("div", {},
            el("h3", { class: `file-row__title${bad ? " is-bad" : ""}`, text: title }),
            sub ? el("p", { class: "file-row__meta", text: sub }) : null),
        el("div", { class: "file-row__actions" }, ...actions));
}

export function plainIcon(name) {
    return el("span", { class: "file-row__icon file-row__icon--plain" }, icon(name));
}

export function list(rows, emptyText) {
    return rows.length > 0 ? el("ul", { class: "file-list" }, ...rows) : el("p", { class: "empty", text: emptyText });
}

/** A number with a label, like "14 files". */
export function numberTile(label, value, iconName) {
    return el("div", { class: "number-tile" }, icon(iconName),
        el("span", { class: "number-tile__value", text: value }), el("span", { class: "muted small", text: label }));
}

/** "Previous / Page 1 of 3 / Next" under a list; nothing if there is only one page. onGo(page) loads another one. */
export function pager({ page, totalPages, onGo }) {
    if (totalPages <= 1) {
        return null;
    }
    const previous = button("Previous", { small: true, onClick: () => onGo(page - 1) });
    const next = button("Next", { small: true, onClick: () => onGo(page + 1) });
    previous.disabled = page === 0;
    next.disabled = page + 1 >= totalPages;
    return el("div", { class: "actions actions--split" }, previous,
        el("span", { class: "muted small", text: `Page ${page + 1} of ${totalPages}` }), next);
}

export function alertBox(text) {
    return el("p", { class: "alert alert--error", text, attrs: { role: "alert" } });
}

export function progressBar(value, max, label) {
    return el("progress", { class: "progress", attrs: { value, max, "aria-label": label } });
}

let passwordFields = 0;

/** A password input with "Show"; call setupPasswordToggles(form) (password-toggle.js) when it's on the page. */
export function passwordField(label, attrs) {
    const id = `password-field-${++passwordFields}`;
    return el("div", { class: "field" }, el("label", { class: "field__label", text: label, attrs: { for: id } }),
        el("div", { class: "password" },
            el("input", { attrs: { id, type: "password", required: true, maxlength: 128, ...attrs } }),
            el("button", { class: "password__toggle", text: "Show", attrs: { type: "button", "aria-controls": id, hidden: true } })));
}

export function field(label, attrs) {
    return el("label", { class: "field" }, el("span", { class: "field__label", text: label }), el("input", { attrs }));
}
