// Draws a QR code on a <canvas>, fully in the browser.
// The library (js/lib/qrcodegen.js, Project Nayuki, MIT) only computes the grid of dark and light squares;
// this file paints them. Nothing is sent anywhere: no online QR service (the CSP would block it anyway).
import { QrCode } from "../lib/qrcodegen.js";

const QUIET_ZONE = 4;   // light border, in squares; scanners need it (QR standard: 4)
const SCALE = 6;        // canvas pixels per square; CSS scales the canvas to its display size

/** Paints `text` as a QR code on `canvas`. Colors come from --qr-dark / --qr-light in css/base.css. */
export function drawQrCode(canvas, text) {
    const qr = QrCode.encodeText(text, QrCode.Ecc.MEDIUM);
    const squares = qr.size + QUIET_ZONE * 2;
    canvas.width = squares * SCALE;
    canvas.height = squares * SCALE;

    const styles = getComputedStyle(document.documentElement);
    const context = canvas.getContext("2d");
    context.fillStyle = styles.getPropertyValue("--qr-light").trim();
    context.fillRect(0, 0, canvas.width, canvas.height);
    context.fillStyle = styles.getPropertyValue("--qr-dark").trim();
    for (let y = 0; y < qr.size; y++) {
        for (let x = 0; x < qr.size; x++) {
            if (qr.getModule(x, y)) {
                context.fillRect((x + QUIET_ZONE) * SCALE, (y + QUIET_ZONE) * SCALE, SCALE, SCALE);
            }
        }
    }
}

/** Wipes the canvas, e.g. when the QR code holds a secret that must leave the page. */
export function clearQrCode(canvas) {
    canvas.width = 0;    // resizing a canvas erases everything on it
    canvas.height = 0;
}
