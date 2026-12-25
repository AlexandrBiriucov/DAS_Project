// Applies the saved theme before the page is drawn, so a light page never flashes dark first.
// That's why this is a normal script in <head> and not a module (modules run only after the HTML is read).
// The cookies "theme" and "motion" hold nothing private; the server ignores them. A theme name that css/base.css
// doesn't know gives the default colors. The choices are made on the Settings page (theme-picker.js, feel-settings.js).
(() => {
    const cookie = (name) => document.cookie.split("; ").find((part) => part.startsWith(`${name}=`))?.slice(name.length + 1);
    const root = document.documentElement;
    const theme = cookie("theme") ?? "calm";
    root.dataset.theme = theme === "dark" ? "neon" : theme;   // "dark" is the old name of neon

    // no choice yet: as set in the operating system ("reduce motion")
    const reduced = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
    root.dataset.motion = cookie("motion") ?? (reduced ? "off" : "on");
})();
