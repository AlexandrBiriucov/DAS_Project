// Settings card "Sound and motion": sounds, sounds on hover, volume, animations.
import { el } from "../dom.js";
import { motionOn, setMotion } from "../motion.js";
import { onSoundChange, play, setHoverSound, setSound, setVolume, soundSettings } from "../sound.js";

/** The rows of the card: container.append(...feelSettings()). */
export function feelSettings() {
    const sound = toggle((on) => setSound(on));
    const hover = toggle((on) => {
        setHoverSound(on);
        play(on ? "on" : "off");
    });
    const motion = toggle((on) => {
        setMotion(on);
        play(on ? "on" : "off");
    });
    const volume = el("input", { class: "slider", attrs: { type: "range", min: 0, max: 100, step: 5 } });
    volume.addEventListener("change", () => {
        setVolume(Number(volume.value));
        play("click");
    });

    const draw = () => {
        const now = soundSettings();
        sound.checked = now.sound;
        hover.checked = now.hover;
        volume.value = String(now.volume);
        hover.disabled = !now.sound;
        volume.disabled = !now.sound;
    };
    onSoundChange(draw);
    draw();
    motion.checked = motionOn();

    return [
        row("Sounds", sound),
        row("Sound when the mouse is over a button", hover),
        row("Volume", volume),
        row("Animations", motion),
    ];
}

function toggle(onChange) {
    const input = el("input", { class: "toggle", attrs: { type: "checkbox", role: "switch" } });
    input.addEventListener("change", () => onChange(input.checked));
    return input;
}

function row(text, control) {
    return el("label", { class: "setting" }, el("span", { text }), control);
}
