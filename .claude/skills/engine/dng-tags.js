// Prints every tag of a DNG/TIFF, one per line: node dng-tags.js photo.dng
const b = require("fs").readFileSync(process.argv[2]);
const le = b.toString("latin1", 0, 2) === "II";
const u16 = (o) => (le ? b.readUInt16LE(o) : b.readUInt16BE(o));
const u32 = (o) => (le ? b.readUInt32LE(o) : b.readUInt32BE(o));
const i32 = (o) => (le ? b.readInt32LE(o) : b.readInt32BE(o));
const size = { 1: 1, 2: 1, 3: 2, 4: 4, 5: 8, 6: 1, 7: 1, 8: 2, 9: 4, 10: 8, 11: 4, 12: 8, 13: 4 };
const value = (type, o) => {
    switch (type) {
        case 3: return u16(o);
        case 4: case 13: return u32(o);
        case 5: return u32(o) / u32(o + 4);
        case 9: return i32(o);
        case 10: return i32(o) / i32(o + 4);
        case 11: return le ? b.readFloatLE(o) : b.readFloatBE(o);
        case 12: return le ? b.readDoubleLE(o) : b.readDoubleBE(o);
        default: return b[o];
    }
};
const names = {
    254: "NewSubfileType", 256: "ImageWidth", 257: "ImageLength", 258: "BitsPerSample", 259: "Compression",
    262: "PhotometricInterpretation", 271: "Make", 272: "Model", 274: "Orientation", 277: "SamplesPerPixel", 305: "Software",
    322: "TileWidth", 323: "TileLength", 330: "SubIFDs", 33421: "CFARepeatPatternDim", 33422: "CFAPattern", 33434: "ExposureTime",
    33437: "FNumber", 34665: "ExifIFD", 34855: "ISO", 50706: "DNGVersion", 50708: "UniqueCameraModel", 50713: "BlackLevelRepeatDim",
    50714: "BlackLevel", 50717: "WhiteLevel", 50719: "DefaultCropOrigin", 50720: "DefaultCropSize", 50721: "ColorMatrix1",
    50722: "ColorMatrix2", 50723: "CameraCalibration1", 50724: "CameraCalibration2", 50727: "AnalogBalance", 50728: "AsShotNeutral",
    50730: "BaselineExposure", 50778: "CalibrationIlluminant1", 50779: "CalibrationIlluminant2", 50829: "ActiveArea",
    50964: "ForwardMatrix1", 50965: "ForwardMatrix2", 51008: "OpcodeList1", 51009: "OpcodeList2", 51022: "OpcodeList3", 51041: "NoiseProfile",
};
const queue = [u32(4)], seen = new Set();
while (queue.length) {
    const ifd = queue.shift();
    if (!ifd || seen.has(ifd)) continue;
    seen.add(ifd);
    console.log(`IFD at ${ifd}`);
    const count = u16(ifd);
    for (let i = 0; i < count; i++) {
        const e = ifd + 2 + i * 12, tag = u16(e), type = u16(e + 2), n = u32(e + 4);
        const at = n * size[type] > 4 ? u32(e + 8) : e + 8;
        const shown = Math.min(n, 16);
        const text = type === 2
            ? b.toString("latin1", at, at + Math.min(n, 60)).replace(/\0/g, "")
            : Array.from({ length: shown }, (_, k) => +value(type, at + k * size[type]).toPrecision(6)).join(" ") + (n > shown ? " ..." : "");
        console.log(`  ${tag} ${names[tag] ?? ""} [${n}] ${text}`);
        if (tag === 330 || tag === 34665) for (let k = 0; k < n; k++) queue.push(u32(at + k * 4));
    }
    queue.push(u32(ifd + 2 + count * 12));
}
