// One colored tile per file type, with the number of files. Several can be on at once; none = all types.
import { clear, el } from "../dom.js";
import { FILE_TYPES, OTHER_TYPE, fileTypeOf } from "../file-types.js";

/** `activeIds` = a Set of the chosen types; onToggle(id) is called on a click. */
export function renderTypeTiles(container, files, { activeIds, onToggle }) {
    const count = (type) => files.filter((file) => fileTypeOf(file.title).id === type.id).length;
    const types = count(OTHER_TYPE) > 0 ? [...FILE_TYPES, OTHER_TYPE] : FILE_TYPES;

    clear(container);
    for (const type of types) {
        const number = count(type);
        const tile = el("button", {
            class: `tile type--${type.id}`,
            attrs: { type: "button", "aria-pressed": String(activeIds.has(type.id)), disabled: number === 0 },
        },
            el("span", { class: `icon icon--${type.id}` }),
            el("span", { class: "tile__label", text: type.label }),
            el("span", { class: "tile__count", text: number === 1 ? "1 file" : `${number} files` }));
        tile.addEventListener("click", () => onToggle(type.id));
        container.append(tile);
    }
}
