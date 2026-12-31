import { defineConfig, loadEnv } from "vite";
import { VitePWA } from "vite-plugin-pwa";
import { bundleEmulatorJsPlugin } from "./scripts/emulatorjs-vite-plugin.mjs";

export default defineConfig(({ mode }) => {
  const isAndroidEmbed = mode === "android";
  const env = loadEnv(mode, ".", "");
  const webBasePath = env.VITE_BASE_PATH?.trim() || "/support-launcher-mobile/";
  return {
    base: isAndroidEmbed ? "./" : webBasePath,
    plugins: [
      ...(isAndroidEmbed ? [] : [bundleEmulatorJsPlugin()]),
      VitePWA({
        disable: isAndroidEmbed,
        registerType: "autoUpdate",
        includeAssets: ["favicon.svg", "icons/icon-192.png", "icons/icon-512.png"],
        manifest: {
          name: "サポートランチャー",
          short_name: "サポラン",
          description: "YouTube・メモ・手順書・FC/SFCゲームを Google ドライブで PC と同期するスマホ版サポートランチャー",
          lang: "ja",
          start_url: "./",
          scope: "./",
          display: "standalone",
          orientation: "any",
          background_color: "#0e1412",
          theme_color: "#0f766e",
          icons: [
            { src: "icons/icon-192.png", sizes: "192x192", type: "image/png", purpose: "any" },
            { src: "icons/icon-512.png", sizes: "512x512", type: "image/png", purpose: "any" },
            { src: "icons/icon-512.png", sizes: "512x512", type: "image/png", purpose: "maskable" },
          ],
        },
        workbox: {
          navigateFallback: "index.html",
          globPatterns: ["**/*.{js,css,html,svg,png,webmanifest,ico,wasm,data,json}"],
          maximumFileSizeToCacheInBytes: 16 * 1024 * 1024,
          runtimeCaching: [
            {
              urlPattern: /\/emulatorjs\/.*/i,
              handler: "CacheFirst",
              options: {
                cacheName: "emulatorjs-assets-v1",
                cacheableResponse: {
                  statuses: [0, 200],
                },
                expiration: {
                  maxEntries: 64,
                  maxAgeSeconds: 60 * 60 * 24 * 365,
                },
              },
            },
          ],
        },
      }),
    ],
  };
});
