import { mkdir, readFile, stat, writeFile } from "node:fs/promises";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const repoRoot = path.resolve(__dirname, "..");
const manifestPath = path.join(__dirname, "emulatorjs-assets.json");

function parseArgs(argv) {
  let outDir = path.join(repoRoot, ".cache", "emulatorjs");
  let force = false;
  for (let i = 0; i < argv.length; i += 1) {
    const arg = argv[i];
    if (arg === "--force") {
      force = true;
    } else if (arg === "--out" && argv[i + 1]) {
      outDir = path.resolve(repoRoot, argv[i + 1]);
      i += 1;
    }
  }
  return { outDir, force };
}

async function fileExistsNonEmpty(filePath) {
  try {
    const info = await stat(filePath);
    return info.isFile() && info.size > 0;
  } catch {
    return false;
  }
}

async function downloadWithRetry(url, attempts = 3) {
  let lastError = null;
  for (let attempt = 1; attempt <= attempts; attempt += 1) {
    try {
      const res = await fetch(url);
      if (!res.ok) {
        throw new Error(`HTTP ${res.status} ${res.statusText}`);
      }
      const buf = Buffer.from(await res.arrayBuffer());
      if (buf.byteLength === 0) {
        throw new Error("Empty response body");
      }
      return buf;
    } catch (error) {
      lastError = error;
      if (attempt < attempts) {
        await new Promise((r) => setTimeout(r, 500 * attempt));
      }
    }
  }
  throw lastError ?? new Error(`Failed to fetch ${url}`);
}

async function main() {
  const { outDir, force } = parseArgs(process.argv.slice(2));
  const manifest = JSON.parse(await readFile(manifestPath, "utf8"));
  const cdnBaseUrl = manifest.cdnBaseUrl.endsWith("/") ? manifest.cdnBaseUrl : `${manifest.cdnBaseUrl}/`;
  const files = manifest.files;

  if (!Array.isArray(files) || files.length === 0) {
    throw new Error("emulatorjs-assets.json has no files listed.");
  }

  let downloaded = 0;
  let skipped = 0;
  let totalBytes = 0;

  for (const relPath of files) {
    const destPath = path.join(outDir, ...relPath.split("/"));
    if (!force && (await fileExistsNonEmpty(destPath))) {
      const info = await stat(destPath);
      totalBytes += info.size;
      skipped += 1;
      continue;
    }

    const url = `${cdnBaseUrl}${relPath}`;
    process.stdout.write(`Downloading ${relPath}... `);
    const bytes = await downloadWithRetry(url);
    await mkdir(path.dirname(destPath), { recursive: true });
    await writeFile(destPath, bytes);
    totalBytes += bytes.byteLength;
    downloaded += 1;
    process.stdout.write(`${(bytes.byteLength / 1024).toFixed(1)} KB\n`);
  }

  console.log(
    `EmulatorJS assets ready in ${path.relative(repoRoot, outDir)} (${downloaded} downloaded, ${skipped} cached, ${(totalBytes / (1024 * 1024)).toFixed(2)} MB total).`,
  );
}

main().catch((error) => {
  console.error("Failed to fetch EmulatorJS assets:", error);
  process.exit(1);
});
