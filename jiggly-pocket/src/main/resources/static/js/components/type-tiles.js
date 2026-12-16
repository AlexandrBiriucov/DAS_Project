// One colored tile per file type, with the number of files. Clicking a tile shows only that type.
import { clear, el } from "../dom.js";
import { FILE_TYPES, OTHER_TYPE, fileTypeOf } from "../file-types.js";

/** `activeId` = the chosen type or null; onSelect(id or null) is called on a click. */
export function renderTypeTiles(container, files, { activeId, onSelect }) {
    const count = (type) => files.filter((file) => fileTypeOf(file.title).id === type.id).length;
    const types = count(OTHER_TYPE) > 0 ? [...FILE_TYPES, OTHER_TYPE] : FILE_TYPES;

    clear(container);
    for (const type of types) {
        const active = type.id === activeId;
        const number = count(type);
        const tile = el("button", {
            class: `tile type--${type.id}`,
            attrs: { type: "button", "aria-pressed": String(active), disabled: number === 0 },
        },
            el("span", { class: `icon icon--${type.id}` }),
            el("span", { class: "tile__label", text: type.label }),
            el("span", { class: "tile__count", text: number === 1 ? "1 file" : `${number} files` }));
        tile.addEventListener("click", () => onSelect(active ? null : type.id));   // a second click shows all again
        container.append(tile);
    }
}
