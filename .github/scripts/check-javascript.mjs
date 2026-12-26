// Finds JavaScript files that a browser couldn't even start: syntax errors, a name declared twice, an import of a file
// or a name that doesn't exist. The Java tests can't see that, they don't run any JavaScript.
// The files are only read and connected with each other, never run. Used by .github/workflows/ci.yml:
//   node --experimental-vm-modules .github/scripts/check-javascript.mjs
import { readdirSync, readFileSync } from "node:fs";
import { dirname, join } from "node:path/posix";
import { SourceTextModule } from "node:vm";

const ROOT = "jiggly-pocket/src/main/resources/static";

const files = readdirSync(ROOT, { recursive: true }).map((name) => name.replaceAll("\\", "/")).filter((name) => name.endsWith(".js"));
const problems = [];

for (const file of files) {
    const loaded = new Map();   // new for every file, so that one broken file doesn't hide another
    const load = (path) => {
        if (!loaded.has(path)) {
            const code = readFileSync(join(ROOT, path), "utf8");
            try {
                loaded.set(path, new SourceTextModule(code, { identifier: path }));
            } catch (error) {
                throw new Error(`${error.message} (in ${path})`);   // may be an imported file, not `file` itself
            }
        }
        return loaded.get(path);
    };
    try {
        // "../dom.js" is relative to the importing file, "/js/dom.js" to the folder static/
        await load(file).link((wanted, from) => load(wanted.startsWith("/") ? wanted.slice(1) : join(dirname(from.identifier), wanted)));
    } catch (error) {
        problems.push(`${file}: ${error.message}`);
    }
}

if (files.length === 0) {
    problems.push(`No JavaScript files found in ${ROOT}`);   // the folder was moved: a green check would mean nothing
}
problems.forEach((problem) => console.error(problem));
console.log(`${files.length} files checked, ${problems.length} with problems`);
process.exitCode = problems.length === 0 ? 0 : 1;
