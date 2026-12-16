// Applies the saved theme before the page is drawn, so a light page never flashes dark first.
// That's why this is a normal script in <head> and not a module (modules run only after the HTML is read).
// The choice is in the cookie "theme" (light or dark). It holds nothing private; the server ignores it.
// The switch itself: js/components/theme-switch.js.
(() => {
    const light = document.cookie.split("; ").includes("theme=light");
    document.documentElement.dataset.theme = light ? "light" : "dark";
})();
