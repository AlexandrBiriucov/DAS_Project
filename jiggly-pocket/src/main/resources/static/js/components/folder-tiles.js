// The folders as tiles: a click opens one, the star and the "..." menu are on the right.
import { el } from "../dom.js";
import { countText, filesInFolder, folderUrl, sortFolders } from "../folders.js";
import { menuButton } from "./menu.js";
import { icon, iconButton } from "./ui.js";

/** `files`: all files of the user, only to count them. `actions`: from folderActions(). */
export function renderFolderTiles(box, folders, files, actions) {
    box.replaceChildren(...sortFolders(folders).map((folder) => {
        const count = filesInFolder(files, folder);
        return el("div", { class: "folder" }, icon("folder"),
            el("a", { class: "folder__link", attrs: { href: folderUrl(folder.id) } },
                el("span", { class: "folder__name", text: folder.name, attrs: { title: folder.name } }),
                el("span", { class: "muted small", text: count === 0 ? "Empty" : countText(count) })),
            starButton(folder, actions),
            menuButton(`More actions for ${folder.name}`, actions.menuItems(folder, count)));
    }));
}

export function starButton(folder, actions) {
    return iconButton(folder.favourite ? "star-on" : "star", `Favourite: ${folder.name}`,
        { pressed: folder.favourite, onClick: () => actions.toggleStar(folder) });
}
