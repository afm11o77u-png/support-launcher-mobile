import { defineConfig } from "vite";
import { VitePWA } from "vite-plugin-pwa";

export default defineConfig(({ mode }) => {
  const isAndroidEmbed = mode === "android";
  return {
    base: isAndroidEmbed ? "./" : "/support-launcher-mobile/",
    plugins: [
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
              globPatterns: ["**/*.{js,css,html,svg,png,webmanifest,ico}"],
              maximumFileSizeToCacheInBytes: 5 * 1024 * 1024,
            },
          }),
    ],
  };
});
