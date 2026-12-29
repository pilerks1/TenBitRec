// Measures source structure against the AGENTS.md size and placement rules.
// Usage: node check-structure.js [--all] [path ...]
// With no arguments it checks files changed since HEAD plus untracked files.
// --all checks every tracked file and omits the under-50-line list, which is mostly small contracts.
const fs = require("fs");
const path = require("path");
const { execSync } = require("child_process");

const root = execSync("git rev-parse --show-toplevel", { encoding: "utf8" }).trim();
const git = (cmd) => execSync(`git ${cmd}`, { cwd: root, encoding: "utf8" }).split("\n").filter(Boolean);

const CODE = /\.(kt|cpp|h|slang)$/;
const FILE_MIN = 50, FILE_MAX = 250, FUN_MAX = 50, DOC_MIN = 5 * 1024, DOC_MAX = 20 * 1024;
const APPROVED_LARGE = ["CameraViewModel.kt", "CameraControlCoordinator.kt", "CameraXSessionManager.kt"];
const EXEMPT_DOCS = ["AGENTS.md", "README.md"];
const GENERIC_NAME = /(Utils|Helpers?|Shared|Wrapper)\.\w+$/;
// [path prefix, forbidden import pattern, rule]
const IMPORT_RULES = [
    ["camera/camera2/", /^import androidx\.camera\./, "camera2 must not import CameraX"],
    ["camera/camera2/", /^import androidx\.compose\./, "camera2 must not import Compose"],
    ["camera/camera2/", /^import androidx\.lifecycle\.ViewModel/, "camera2 must not import ViewModels"],
    ["data/storage/", /^import androidx\.camera\./, "data/storage must not import CameraX"],
    ["engine/core/", /^#include\s*[<"](android\/|jni\.h)/, "engine/core must stay portable (no Android/JNI headers)"],
    ["cpp/engine/", /^#include\s*[<"](\.\.\/)*desktop\//, "the engine must not include the desktop app"],
];

function selectFiles(args) {
    const all = args.includes("--all");
    const paths = args.filter((a) => a !== "--all");
    let files;
    if (paths.length) files = git(`ls-files -co --exclude-standard -- ${paths.map((p) => `"${p}"`).join(" ")}`);
    else if (all) files = git("ls-files -co --exclude-standard");
    else files = [...git("diff --name-only HEAD"), ...git("ls-files --others --exclude-standard")];
    return [...new Set(files)].filter((f) => !f.includes("third_party/") && fs.existsSync(path.join(root, f)));
}

// Replaces comments and string/char literal contents with spaces, keeping newlines and offsets.
function stripCode(src) {
    let out = "", i = 0;
    const blank = (s) => s.replace(/[^\n]/g, " ");
    while (i < src.length) {
        const two = src.slice(i, i + 2), three = src.slice(i, i + 3);
        let end = -1;
        if (two === "//") end = src.indexOf("\n", i) === -1 ? src.length : src.indexOf("\n", i);
        else if (two === "/*") end = (src.indexOf("*/", i + 2) + 1 || src.length - 1) + 1;
        else if (three === '"""') end = (src.indexOf('"""', i + 3) + 1 || src.length - 2) + 2;
        else if (src[i] === '"' || (src[i] === "'" && !/[0-9a-fA-F]/.test(src[i - 1] ?? ""))) { // 1'000 is a number
            const q = src[i];
            let j = i + 1;
            while (j < src.length && src[j] !== q && src[j] !== "\n") j += src[j] === "\\" ? 2 : 1;
            end = j + 1;
        }
        if (end > i) { out += blank(src.slice(i, end)); i = end; } else { out += src[i]; i++; }
    }
    return out;
}

// Returns functions longer than FUN_MAX lines.
function longFunctions(src, ext) {
    const code = stripCode(src);
    const bodies = ext === ".kt" ? kotlinBodies(code) : nativeBodies(code);
    const lineAt = (pos) => code.slice(0, pos).split("\n").length;
    return bodies
        .map((f) => ({ name: f.name, line: lineAt(f.start), lines: lineAt(f.end) - lineAt(f.start) + 1 }))
        .filter((f) => f.lines > FUN_MAX);
}

// C++ and Slang function definitions, as { name, start, end }. Walks the braces and looks inside
// namespaces and types; every other block after a parameter list is a function body.
function nativeBodies(code) {
    const bodies = [];
    const text = code.replace(/^[ \t]*#.*(\\\r?\n.*)*/gm, (s) => s.replace(/[^\n]/g, " ")); // preprocessor lines
    let headStart = 0;
    for (let i = 0; i < text.length; i++) {
        if (text[i] === ";" || text[i] === "}") { headStart = i + 1; continue; }
        if (text[i] !== "{") continue;
        const head = text.slice(headStart, i);
        const isScope = /^\s*(inline\s+)?namespace\b|\bextern\s*$/.test(head) || (/\b(class|struct|union|enum)\b/.test(head) && !head.includes("("));
        if (isScope) { headStart = i + 1; continue; }
        let end = i + 1;
        for (let depth = 1; end < text.length && depth > 0; end++) { if (text[end] === "{") depth++; else if (text[end] === "}") depth--; }
        const name = head.replace(/\[\[.*?\]\]|\[[^\]]*\]/gs, (s) => " ".repeat(s.length)).match(/([~\w:]+|operator\s*\S+?)\s*(<[^()]*>)?\s*\(/);
        // A member initializer list may hold braces of its own; the body is the last block of the definition.
        const next = text.slice(end).match(/^\s*(,|\{)/);
        if (name && !next && !/=\s*$/.test(head)) bodies.push({ name: name[1], start: headStart + head.search(/\S/), end });
        i = end - 1;
        if (!next) headStart = end;
    }
    return bodies;
}

// Kotlin functions with a block body, as { name, start, end }.
function kotlinBodies(code) {
    const bodies = [];
    for (const m of code.matchAll(/\bfun\b[^(]*?(\w+)\s*\(/g)) {
        let i = m.index + m[0].length, depth = 1;
        while (i < code.length && depth > 0) { if (code[i] === "(") depth++; else if (code[i] === ")") depth--; i++; }
        // Find the body start after the parameter list, stopping at an expression body or the next declaration.
        let body = -1;
        while (i < code.length) {
            const c = code[i];
            if (c === "{") { body = i; break; }
            if (c === "=") break;
            if (c === "\n") {
                const next = code.slice(i + 1).match(/^\s*(\S+)/);
                if (!next || !/^[:{=]|^where\b/.test(next[1])) break;
            }
            i++;
        }
        if (body < 0) continue;
        let j = body + 1, braces = 1;
        while (j < code.length && braces > 0) { if (code[j] === "{") braces++; else if (code[j] === "}") braces--; j++; }
        bodies.push({ name: m[1], start: m.index, end: j });
    }
    return bodies;
}

function main() {
    const args = process.argv.slice(2);
    const wholeRepo = args.includes("--all");
    const files = selectFiles(args);
    const report = { size: [], funcs: [], names: [], imports: [], folders: [], docs: [] };
    const folders = new Set();

    for (const rel of files) {
        const abs = path.join(root, rel), base = path.basename(rel), ext = path.extname(rel);
        if (rel.endsWith(".md") && !EXEMPT_DOCS.includes(base)) {
            const kb = fs.statSync(abs).size;
            if (kb < DOC_MIN || kb > DOC_MAX) report.docs.push(`${rel}: ${(kb / 1024).toFixed(1)} KB (target 5-20 KB)`);
            continue;
        }
        if (!CODE.test(rel)) continue;
        folders.add(path.dirname(rel));
        const src = fs.readFileSync(abs, "utf8");
        const n = src.split("\n").length - (src.endsWith("\n") ? 1 : 0);
        if (n > FILE_MAX) report.size.push(`${rel}: ${n} lines (over ${FILE_MAX})${APPROVED_LARGE.includes(base) ? " [approved exception]" : ""}`);
        else if (n < FILE_MIN && !wholeRepo) report.size.push(`${rel}: ${n} lines (under ${FILE_MIN}; fine if a small independent contract)`);
        for (const f of longFunctions(src, ext)) report.funcs.push(`${rel}:${f.line} ${f.name}: ${f.lines} lines`);
        if (GENERIC_NAME.test(base)) report.names.push(`${rel}: generic file name`);
        const norm = rel.replace(/\\/g, "/");
        for (const [prefix, pattern, rule] of IMPORT_RULES) {
            if (!norm.includes(prefix)) continue;
            src.split("\n").forEach((line, k) => { if (pattern.test(line.trim())) report.imports.push(`${rel}:${k + 1} ${rule}: ${line.trim()}`); });
        }
    }

    // Debug/release source sets mirror main's packages for one-file overrides, so they are exempt.
    for (const dir of [...folders].filter((d) => !/app[\\/]src[\\/](debug|release)[\\/]/.test(d))) {
        const entries = fs.readdirSync(path.join(root, dir), { withFileTypes: true });
        const code = entries.filter((e) => e.isFile() && CODE.test(e.name));
        if (code.length === 1 && !entries.some((e) => e.isDirectory())) report.folders.push(`${dir}/: only ${code[0].name}`);
    }

    const sections = [
        ["Import/placement rule violations", report.imports],
        ["File size (aim 50-250 lines)", report.size],
        [`Functions over ${FUN_MAX} lines (review; cohesive Compose and ordered camera transactions are acceptable)`, report.funcs],
        ["Generic file names", report.names],
        ["Single-file folders", report.folders],
        ["Doc size", report.docs],
    ];
    console.log(`Checked ${files.length} file(s).`);
    for (const [title, items] of sections) if (items.length) console.log(`\n## ${title}\n` + items.map((s) => `- ${s}`).join("\n"));
    if (sections.every(([, items]) => !items.length)) console.log("No findings.");
}

main();
