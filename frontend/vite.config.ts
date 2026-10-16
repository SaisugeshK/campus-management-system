import { defineConfig } from "vitest/config";
import react from "@vitejs/plugin-react";

// Development: Vite serves the UI and proxies API calls to Spring Boot on :8080.
// Production: the built files are copied into the Spring Boot JAR and served from the same URL.
export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: {
      "/api": { target: "http://localhost:8080", changeOrigin: false },
      "/management": { target: "http://localhost:8080" },
    },
  },
  build: {
    outDir: "dist",
    assetsDir: "assets",
    sourcemap: false,
    chunkSizeWarningLimit: 900,
  },
  test: {
    environment: "node",
    include: ["src/**/*.test.ts"],
  },
});
