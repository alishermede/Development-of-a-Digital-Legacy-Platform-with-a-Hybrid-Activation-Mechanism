import { defineConfig } from "vite";
import { realpathSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { mockPlugin } from "./dev/mock-server.mjs";
import { integrityPlugin } from "./dev/integrity.mjs";
export default defineConfig(({ mode }) => ({
  plugins: [
    ...(mode === "mock" ? [mockPlugin()] : []),
    {
      name: "production-owner-entry",
      apply: "build",
      transformIndexHtml: {
        order: "pre",
        handler(html, context) {
          return mode !== "mock" && context.path === "/index.html"
            ? html.replace('src="/src/main.tsx"', 'src="/src/connected.tsx"')
            : html;
        },
      },
    },
    integrityPlugin(),
  ],
  resolve: {
    alias: {
      // Component tests name it in their first line: @vitest-environment mura-dom.
      "vitest-environment-mura-dom": fileURLToPath(
        new URL("./src/test-environment.ts", import.meta.url),
      ),
    },
  },
  server: {
    host: "127.0.0.1",
    fs: {
      allow: [
        fileURLToPath(new URL(".", import.meta.url)),
        fileURLToPath(new URL("../crypto-core", import.meta.url)),
        realpathSync(
          fileURLToPath(
            new URL(
              "./node_modules/@fontsource-variable/golos-text",
              import.meta.url,
            ),
          ),
        ),
      ],
    },
    ...(mode === "mock" ? {} : { proxy: { "/api": "http://127.0.0.1:8080" } }),
  },
  build: {
    rollupOptions: {
      input: {
        owner: "index.html",
        mini: "mini.html",
        connected: "connected.html",
        checkin: "checkin.html",
      },
    },
  },
}));
