import { test, expect } from "@playwright/test";
test("inspect overlap, compare policies and handle outage", async ({
  page,
  request,
}) => {
  const res = await request.post("/api/policies/select?policy=AI", {
    headers: { "X-Chronos": "1" },
  });
  expect(res.ok()).toBeTruthy();
  await page.goto("/");
  await page.getByText("▶ Run query").click();
  await expect(page.locator(".miss")).toHaveCount(24);
  await page.getByText("Shift +6h").click();
  await expect(page.locator(".hit")).toHaveCount(18);
  await expect(page.locator(".miss")).toHaveCount(6);
  await expect(page.getByText("● Connected")).toBeVisible();
  if (process.env.SCREENSHOT)
    await page.screenshot({ path: "../assets/inspector.png", fullPage: true });
  await page.getByText("Cache entries").click();
  await expect(page.locator("tbody tr")).toHaveCount(30);
  await page.getByText("Benchmark lab").click();
  await expect(
    page.getByText("Recorded PostgreSQL trial", { exact: false }),
  ).toBeVisible();
  await page.getByText("Run trial").click();
  await expect(page.getByText("Live trial", { exact: false })).toBeVisible({
    timeout: 20000,
  });
  await expect(page.locator("tbody tr")).toHaveCount(5);
  await page.setViewportSize({ width: 390, height: 844 });
  await page.getByText("Query inspector").first().click();
  expect(
    await page.evaluate(() => document.body.scrollWidth),
  ).toBeLessThanOrEqual(390);
  await page.route("**/api/query", (r) => r.abort());
  await page.getByText("▶ Run query").click();
  await expect(page.getByRole("alert")).toBeVisible();
  await expect(page.locator(".hit")).toHaveCount(0);
});
test("planning and pressure diagnostics", async ({ page }) => {
  await page.goto("/");
  await page.getByText("● Connected").waitFor();
  await page.getByLabel("Planner · resets cache").selectOption("DP");
  await page.getByLabel("Policy · resets cache").selectOption("AI_NEIGHBOR");
  await page.getByLabel("Window (hours)").selectOption("168");
  await page.getByText("▶ Run query").click();
  await expect(page.getByText("DP · Execution plan")).toBeVisible();
  await page.getByText("Cache entries").click();
  await page.locator("summary").click();
  await expect(page.locator("details tbody tr")).toHaveCount(64);
  await page.getByText("Model & design").click();
  await expect(page.getByText("Window length drift")).toBeVisible();
});
