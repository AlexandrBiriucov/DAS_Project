// "Sound on / Sound off" in the menu: turns the interface sounds off from any page.
import { clear, el } from "../dom.js";
import { onSoundChange, setSound, soundSettings } from "../sound.js";

export function soundButton() {
    const button = el("button", { class: "nav-item", attrs: { type: "button", "data-sound": "none" } });
    const draw = () => {
        const on = soundSettings().sound;
        clear(button);
        button.append(el("span", { class: `icon icon--${on ? "sound" : "mute"}` }),
            el("span", { class: "nav-item__label", text: on ? "Sound on" : "Sound off" }));
    };
    button.addEventListener("click", () => setSound(!soundSettings().sound));
    onSoundChange(draw);
    draw();
    return button;
}
