import { createReadStream, existsSync, readFileSync, statSync } from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const repoRoot = path.resolve(__dirname, "..");
const manifestPath = path.join(__dirname, "emulatorjs-assets.json");
const cacheDir = path.join(repoRoot, ".cache", "emulatorjs");

const CONTENT_TYPES = {
  ".js": "application/javascript; charset=utf-8",
  ".css": "text/css; charset=utf-8",
  ".json": "application/json; charset=utf-8",
  ".wasm": "application/wasm",
  ".data": "application/octet-stream",
};

function readManifestFiles() {
  const raw = JSON.parse(readFileSync(manifestPath, "utf8"));
  return Array.isArray(raw.files) ? raw.files : [];
}

/**
 * Bundles self-hosted EmulatorJS files into dist/emulatorjs/ for Web builds only.
 * Never enabled in `--mode android` so Android APK size is completely unaffected.
 */
export function bundleEmulatorJsPlugin() {
  let basePath = "/";

  return {
    name: "bundle-emulatorjs-web",
    configResolved(config) {
      basePath = config.base.endsWith("/") ? config.base : `${config.base}/`;
    },
    configureServer(server) {
      const prefix = `${basePath}emulatorjs/`;
      server.middlewares.use((req, res, next) => {
        const reqUrl = (req.url || "").split("?")[0];
        if (!reqUrl.startsWith(prefix)) {
          next();
          return;
        }
        const rel = decodeURIComponent(reqUrl.slice(prefix.length));
        if (!rel || rel.includes("..")) {
          next();
          return;
        }
        const filePath = path.join(cacheDir, ...rel.split("/"));
        if (!existsSync(filePath) || !statSync(filePath).isFile()) {
          next();
          return;
        }
        const ext = path.extname(filePath).toLowerCase();
        res.setHeader("Content-Type", CONTENT_TYPES[ext] || "application/octet-stream");
        createReadStream(filePath).pipe(res);
      });
    },
    generateBundle() {
      const files = readManifestFiles();
      for (const relPath of files) {
        const srcPath = path.join(cacheDir, ...relPath.split("/"));
        if (!existsSync(srcPath)) {
          throw new Error(
            `Missing EmulatorJS asset: ${relPath}. Run "npm run fetch:emulatorjs" before building the Web version.`,
          );
        }
        const source = new Uint8Array(readFileSync(srcPath));
        this.emitFile({
          type: "asset",
          fileName: `emulatorjs/${relPath}`,
          source,
        });
      }
    },
  };
}
