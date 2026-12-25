// "Share a file" window. Example only until the backend has sharing: it uses js/demo.js.
import { demo } from "../demo.js";
import { clear, el } from "../dom.js";
import { openDialog } from "./dialog.js";
import { sampleToast } from "./toast.js";
import { button, field, iconButton, list, plainIcon, row } from "./ui.js";

const EXPIRY = ["1 day", "7 days", "30 days"];

export async function openShareDialog(file, onChange) {
    const sharing = await demo.sharing(file.id);
    const people = el("div", {});
    const link = el("div", { class: "section" });

    async function save(message) {
        await demo.saveSharing(file.id, sharing);
        draw();
        onChange();
        sampleToast(message);
    }

    const email = field("Email of a Jiggly user", { type: "email", name: "email", required: true, maxlength: 254, autocomplete: "off", placeholder: "bob@example.com" });
    const addForm = el("form", { class: "form form--row", attrs: { method: "post" } }, email, button("Add", { kind: "primary", type: "submit" }));
    addForm.addEventListener("submit", (event) => {
        event.preventDefault();
        const person = addForm.elements.email.value.trim();
        if (!sharing.people.includes(person)) {
            sharing.people.push(person);
        }
        addForm.reset();
        save("Access added.");
    });

    function linkForm() {
        const expires = el("select", { class: "sort__select", attrs: { name: "expires" } }, ...EXPIRY.map((text) => el("option", { text })));
        const form = el("form", { class: "form", attrs: { method: "post" } },
            el("label", { class: "setting" }, el("span", { text: "Expires after" }), expires),
            el("label", { class: "setting" }, el("span", { text: "Ask for a password" }), el("input", { class: "toggle", attrs: { type: "checkbox", role: "switch", name: "password" } })),
            el("label", { class: "setting" }, el("span", { text: "Only one download" }), el("input", { class: "toggle", attrs: { type: "checkbox", role: "switch", name: "once" } })),
            button("Create link", { iconName: "link", type: "submit" }));
        form.addEventListener("submit", (event) => {
            event.preventDefault();
            sharing.link = { expires: expires.value, password: form.elements.password.checked, once: form.elements.once.checked };
            save("Link created.");
        });
        return form;
    }

    function linkInfo() {
        const { expires, password, once } = sharing.link;
        const rules = [`Expires after ${expires}`, password ? "password" : null, once ? "one download" : null].filter(Boolean).join(" · ");
        return el("ul", { class: "file-list" }, row({ left: plainIcon("link"), title: "Link is active", sub: rules },
            el("a", { class: "btn btn--small", text: "See the page", attrs: { href: "/#link", target: "_blank", rel: "noopener" } }),
            iconButton("trash", "Delete the link", {
                className: "icon-btn--danger", onClick: () => {
                    sharing.link = null;
                    save("Link deleted.");
                },
            })));
    }

    function draw() {
        clear(people);
        people.append(list(sharing.people.map((person) => row({ left: plainIcon("user"), title: person, sub: "Can view and download" },
            button("Remove", {
                small: true, kind: "danger", onClick: () => {
                    sharing.people.splice(sharing.people.indexOf(person), 1);
                    save("Access removed.");
                },
            }))), "Only you can open this file."));
        clear(link);
        link.append(sharing.link ? linkInfo() : linkForm());
    }

    draw();
    openDialog("Share a file", { sample: true }, el("p", { class: "dialog__name", text: file.title }),
        addForm, people, el("h3", { class: "section-title", text: "Or with a link" }), link);
}
