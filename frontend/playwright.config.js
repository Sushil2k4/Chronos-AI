import { defineConfig } from "@playwright/test";
export default defineConfig({
  use: {
    channel: process.env.CHROME,
    baseURL: process.env.APP_URL || "http://127.0.0.1:5173",
    viewport: { width: 1360, height: 930 },
  },
  webServer: process.env.APP_URL
    ? undefined
    : { command: "npm run dev", url: "http://127.0.0.1:5173" },
});
