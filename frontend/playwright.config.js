import { defineConfig } from "@playwright/test";
export default defineConfig({
  use: {
    channel: process.env.CHROME,
    baseURL: process.env.APP_URL || "http://127.0.0.1:5173",
    viewport: { width: 1360, height: 930 },
  },
  webServer: process.env.APP_URL
    ? undefined
    : [
        ...(process.env.LOCAL_JAR === "true"
          ? [{
              command: "java -Xmx256m -jar ../backend/target/chronos-0.3.0.jar --server.address=127.0.0.1",
              url: "http://127.0.0.1:8080/api/load",
              timeout: 90000,
            }]
          : []),
        { command: "npm run dev", url: "http://127.0.0.1:5173" },
      ],
});
