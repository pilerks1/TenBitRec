// Compares two 16-bit RGB PNGs from harness.exe: node png-diff.js a.png b.png
const fs = require("fs"), zlib = require("zlib");
function read(file) {
    const b = fs.readFileSync(file), data = [];
    let width, height;
    for (let p = 8; p < b.length;) {
        const n = b.readUInt32BE(p), type = b.toString("latin1", p + 4, p + 8);
        if (type === "IHDR") {
            width = b.readUInt32BE(p + 8); height = b.readUInt32BE(p + 12);
            if (b[p + 16] !== 16 || b[p + 17] !== 2 || b[p + 20] !== 0) throw new Error(`${file}: not a 16-bit RGB PNG`);
        }
        if (type === "IDAT") data.push(b.subarray(p + 8, p + 8 + n));
        p += 12 + n;
    }
    const raw = zlib.inflateSync(Buffer.concat(data)), stride = width * 6, out = Buffer.alloc(stride * height);
    for (let y = 0; y < height; y++) {
        const filter = raw[y * (stride + 1)], row = y * (stride + 1) + 1;
        for (let i = 0; i < stride; i++) {
            const k = y * stride + i, left = i > 5 ? out[k - 6] : 0, up = y ? out[k - stride] : 0, corner = i > 5 && y ? out[k - stride - 6] : 0;
            let predicted = 0;
            if (filter === 1) predicted = left;
            else if (filter === 2) predicted = up;
            else if (filter === 3) predicted = (left + up) >> 1;
            else if (filter === 4) {
                const a = Math.abs(up - corner), c = Math.abs(left - corner), d = Math.abs(left + up - 2 * corner);
                predicted = a <= c && a <= d ? left : c <= d ? up : corner;
            }
            out[k] = raw[row + i] + predicted;
        }
    }
    return { width, height, out };
}
const [a, b] = process.argv.slice(2, 4).map(read);
if (a.width !== b.width || a.height !== b.height) throw new Error(`Sizes differ: ${a.width}x${a.height} and ${b.width}x${b.height}`);
const bins = { same: 0, "up to 16": 0, "up to 64 (one 10-bit step)": 0, "up to 256 (one 8-bit step)": 0, "over 256": 0 };
let max = 0, sum = 0;
for (let i = 0; i < a.out.length; i += 2) {
    const d = Math.abs(a.out.readUInt16BE(i) - b.out.readUInt16BE(i));
    if (d > max) max = d;
    sum += d;
    bins[d === 0 ? "same" : d <= 16 ? "up to 16" : d <= 64 ? "up to 64 (one 10-bit step)" : d <= 256 ? "up to 256 (one 8-bit step)" : "over 256"]++;
}
const samples = a.out.length / 2;
console.log(`${a.width}x${a.height}, of 65535: max ${max}, mean ${(sum / samples).toFixed(3)}`);
for (const [name, n] of Object.entries(bins)) console.log(`  ${name}: ${((100 * n) / samples).toFixed(4)}%`);
