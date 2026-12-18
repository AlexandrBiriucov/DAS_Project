// The file types shown as tiles and icons. A new type = one new entry here,
// plus its icon and colors (.icon--<id> and .type--<id> in components.css).
// Only for display, taken from the file name; the server checks the real type from the bytes.

export const FILE_TYPES = [
    { id: "image", label: "Images", extensions: ["png", "jpg", "jpeg", "gif"] },
    { id: "pdf", label: "PDFs", extensions: ["pdf"] },
    { id: "text", label: "Text", extensions: ["txt"] },
];

/** Everything else, e.g. a text file without an extension. */
export const OTHER_TYPE = { id: "other", label: "Other", extensions: [] };

export function fileTypeOf(fileName) {
    const dot = fileName.lastIndexOf(".");
    const extension = dot < 0 ? "" : fileName.slice(dot + 1).toLowerCase();
    return FILE_TYPES.find((type) => type.extensions.includes(extension)) || OTHER_TYPE;
}
