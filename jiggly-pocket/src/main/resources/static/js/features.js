// Which planned features are visible. `false`: its menu entry, screens, cards and buttons are hidden, because the server
// part doesn't exist yet and they would only show sample data (js/demo.js).
//
// A feature is finished → set it to true. To look at the screens while building: set it to true, but don't commit that.
// This is no protection: everybody can read and change it in the browser. What counts is what the server allows.
export const FEATURES = {
    rename: false,
    favourites: false,
    folders: false,
    trash: false,
    storage: false,
    deleteAccount: false,
    sharing: false,       // with other users: the Shared screen and the share buttons
    shareLinks: false,    // the page of a shared link: /#link
    allScreens: false,    // the overview for us, never true on the real server
};
