import fs from "node:fs";
import path from "node:path";
import zlib from "node:zlib";
import { fileURLToPath } from "node:url";

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const outDir = path.join(root, "public", "icons");
fs.mkdirSync(outDir, { recursive: true });

function crc32(buf) {
  let crc = ~0;
  for (const byte of buf) {
    crc ^= byte;
    for (let i = 0; i < 8; i++) crc = (crc >>> 1) ^ (0xedb88320 & -(crc & 1));
  }
  return ~crc >>> 0;
}

function chunk(type, data) {
  const typeBuf = Buffer.from(type);
  const len = Buffer.alloc(4);
  len.writeUInt32BE(data.length);
  const crc = Buffer.alloc(4);
  crc.writeUInt32BE(crc32(Buffer.concat([typeBuf, data])));
  return Buffer.concat([len, typeBuf, data, crc]);
}

function png(size) {
  const stride = size * 4 + 1;
  const raw = Buffer.alloc(stride * size);
  for (let y = 0; y < size; y++) {
    raw[y * stride] = 0;
    for (let x = 0; x < size; x++) {
      const nx = (x + 0.5) / size;
      const ny = (y + 0.5) / size;
      const inset = 0.06;
      const radius = 0.18;
      const ax = nx < inset + radius ? inset + radius : nx > 1 - inset - radius ? 1 - inset - radius : nx;
      const ay = ny < inset + radius ? inset + radius : ny > 1 - inset - radius ? 1 - inset - radius : ny;
      const outside =
        (nx < inset + radius || nx > 1 - inset - radius || ny < inset + radius || ny > 1 - inset - radius) &&
        Math.hypot(nx - ax, ny - ay) > radius;
      let r = 15;
      let g = 118;
      let b = 110;
      let a = outside ? 0 : 255;
      const dx = nx - 0.5;
      const dy = ny - 0.5;
      if (!outside && Math.hypot(dx, dy) < 0.28) {
        r = 232;
        g = 247;
        b = 242;
      }
      const px = nx - 0.42;
      const py = (ny - 0.5) * 1.15;
      if (!outside && px >= 0 && px < 0.26 && Math.abs(py) < (0.26 - px) * 0.95) {
        r = 15;
        g = 90;
        b = 82;
      }
      const offset = y * stride + 1 + x * 4;
      raw[offset] = r;
      raw[offset + 1] = g;
      raw[offset + 2] = b;
      raw[offset + 3] = a;
    }
  }
  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(size, 0);
  ihdr.writeUInt32BE(size, 4);
  ihdr[8] = 8;
  ihdr[9] = 6;
  return Buffer.concat([
    Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]),
    chunk("IHDR", ihdr),
    chunk("IDAT", zlib.deflateSync(raw)),
    chunk("IEND", Buffer.alloc(0)),
  ]);
}

for (const size of [192, 512]) {
  fs.writeFileSync(path.join(outDir, `icon-${size}.png`), png(size));
}
console.log("icons written");
