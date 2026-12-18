import { defineConfig } from "vite";
import { mockPlugin } from "./dev/mock-server.mjs";
export default defineConfig(({ mode }) => ({
  plugins: mode === "mock" ? [mockPlugin()] : [],
  server: {
    host: "127.0.0.1",
    ...(mode === "mock" ? {} : { proxy: { "/api": "http://127.0.0.1:8080" } }),
  },
  build: {
    rollupOptions: {
      input: {
        owner: "index.html",
        mini: "mini.html",
        connected: "connected.html",
      },
    },
  },
}));
