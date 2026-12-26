// Several screens in one HTML page, chosen by the part after # in the address: /files.html#shared.
// The name is only looked up in the page's own list, it's never put into the page; an unknown name shows the page itself.
import { clear, el } from "./dom.js";

/**
 * own   - the element with the page's own content (shown without a known #name)
 * views - {name: {title, render(main)}}; render fills a fresh <main>
 */
export function setupViews({ own, container, views }) {
    const ownTitle = document.title;

    function show() {
        const name = window.location.hash.slice(1);
        const view = Object.hasOwn(views, name) ? views[name] : null;
        own.hidden = view !== null;
        container.hidden = view === null;
        clear(container);
        document.title = view ? `${view.title} — Jiggly` : ownTitle;
        if (view) {
            // a new <main> each time: a slow answer for the old screen can't write into the new one
            const main = el("main", { class: "dash__main" });
            container.append(main);
            view.render(main);
        }
        window.scrollTo(0, 0);
    }

    window.addEventListener("hashchange", show);
    show();
}
