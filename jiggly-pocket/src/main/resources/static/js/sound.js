// Short interface sounds. The browser makes them itself (Web Audio), so there are no audio files and the CSP stays as it is.
// A new sound = one line in SOUNDS. A button with another sound than the click: attribute data-sound="<name>";
// data-sound="none": the button's own code plays something.
import { readPref, savePref } from "./prefs.js";

// notes of a sound: [start (s), from (Hz), to (Hz), length (s), loudness, wave]
const SOUNDS = {
    hover: [[0, 900, 900, 0.025, 0.1, "sine"]],
    click: [[0, 420, 180, 0.06, 0.5, "triangle"], [0, 1500, 900, 0.018, 0.14, "sine"]],
    on: [[0, 380, 380, 0.06, 0.35, "triangle"], [0.07, 570, 570, 0.1, 0.35, "triangle"]],
    off: [[0, 570, 570, 0.06, 0.35, "triangle"], [0.07, 380, 380, 0.1, 0.35, "triangle"]],
    done: [[0, 523, 523, 0.1, 0.3, "triangle"], [0.09, 659, 659, 0.1, 0.3, "triangle"], [0.18, 784, 784, 0.24, 0.32, "triangle"]],
    error: [[0, 220, 200, 0.1, 0.45, "triangle"], [0.13, 170, 150, 0.16, 0.45, "triangle"]],
    remove: [[0, 260, 90, 0.16, 0.55, "triangle"]],
    safe: [[0, 170, 110, 0.07, 0.2, "square"], [0.1, 120, 70, 0.13, 0.6, "triangle"]],
};
const PRESSABLE = "button, a, .dropzone";
const SILENCE = 0.0001;   // exponential ramps can't reach 0
const CHANGED = "jiggly:sound";

const savedVolume = Number(readPref("volume") ?? 60);
const settings = {
    sound: readPref("sound") !== "off",
    hover: readPref("hover") === "on",   // off by default: it gets tiring quickly
    volume: savedVolume >= 0 && savedVolume <= 100 ? savedVolume : 60,
};
let audio = null;

export function soundSettings() {
    return { ...settings };
}

export function setSound(on) {
    if (!on) {
        play("off");   // still heard, then it's quiet
    }
    settings.sound = on;
    savePref("sound", on ? "on" : "off");
    if (on) {
        play("on");
    }
    document.dispatchEvent(new CustomEvent(CHANGED));
}

export function setHoverSound(on) {
    settings.hover = on;
    savePref("hover", on ? "on" : "off");
}

export function setVolume(percent) {
    settings.volume = percent;
    savePref("volume", percent);
}

/** Calls `listener` when the sound was turned on or off anywhere on the page. */
export function onSoundChange(listener) {
    document.addEventListener(CHANGED, listener);
}

export function play(name) {
    const loudness = (settings.volume / 100) ** 2 * 0.6;
    if (!settings.sound || loudness === 0) {
        return;
    }
    if (!audio) {
        if (name === "hover" || !window.AudioContext) {
            return;   // browsers allow sound only after the first click on the page
        }
        audio = new AudioContext();
    }
    audio.resume().catch(() => {});
    SOUNDS[name].forEach((note) => playNote(note, loudness));
}

function playNote([start, from, to, length, gain, wave], loudness) {
    const time = audio.currentTime + start;
    const tone = audio.createOscillator();
    const level = audio.createGain();
    tone.type = wave;
    tone.frequency.setValueAtTime(from, time);
    tone.frequency.exponentialRampToValueAtTime(to, time + length);
    level.gain.setValueAtTime(SILENCE, time);
    level.gain.exponentialRampToValueAtTime(gain * loudness, time + 0.005);
    level.gain.exponentialRampToValueAtTime(SILENCE, time + length);
    tone.connect(level).connect(audio.destination);
    tone.start(time);
    tone.stop(time + length + 0.02);
}

/** Once per page: everything that can be pressed gets its sound, also elements added later. */
export function setupSounds() {
    document.addEventListener("click", (event) => {
        const name = event.target.closest(PRESSABLE)?.dataset.sound ?? "click";
        if (event.target.closest(PRESSABLE) && Object.hasOwn(SOUNDS, name)) {
            play(name);
        }
    });
    document.addEventListener("pointerover", (event) => {
        const target = settings.hover && event.pointerType === "mouse" && event.target.closest(PRESSABLE);
        if (target && !target.contains(event.relatedTarget)) {
            play("hover");
        }
    });
}
