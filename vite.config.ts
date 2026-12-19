import { defineConfig } from "vite";
import { VitePWA } from "vite-plugin-pwa";

const base = process.env.VITE_BASE || "/support-launcher-mobile/";
const isAndroidEmbed = process.env.VITE_ANDROID_EMBED === "1";

export default defineConfig({
  base,
  plugins: isAndroidEmbed
    ? []
    : [
        VitePWA({
      registerType: "autoUpdate",
      includeAssets: ["favicon.svg", "icons/icon-192.png", "icons/icon-512.png"],
      manifest: {
        name: "サポートランチャー",
        short_name: "サポラン",
        description: "YouTube・メモ・手順書を Google ドライブで PC と同期するスマホ版サポートランチャー",
        lang: "ja",
        start_url: "./",
        scope: "./",
        display: "standalone",
        orientation: "portrait",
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
      },
    }),
  ],
});
