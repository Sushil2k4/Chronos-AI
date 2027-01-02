import { chromium } from "playwright";
import assert from "node:assert/strict";
import { createServer } from "node:http";
import { readFile } from "node:fs/promises";

const app = createServer(async (req, res) => {
  try {
    const name = ["/trials.json", "/lab.html", "/phase2.json"].includes(req.url) ? req.url.slice(1) : "index.html";
    res.setHeader(
      "Content-Type",
      name.endsWith("json") ? "application/json" : "text/html; charset=utf-8",
    );
    res.end(await readFile(new URL("../docs/" + name, import.meta.url)));
  } catch {
    res.writeHead(500).end();
  }
});
if (!process.env.DEMO_URL)
  await new Promise((resolve) => app.listen(0, "127.0.0.1", resolve));
const browser = await chromium.launch({ channel: process.env.CHROME });
try {
  const url = process.env.DEMO_URL || "http://127.0.0.1:" + app.address().port;
  const a = await browser.newPage(),
    b = await browser.newPage({ viewport: { width: 375, height: 812 } });
  for (const page of [a, b]) {
    const response = await page.goto(url);
    assert(response.ok(), response.status().toString());
    await page.locator(".row").first().waitFor({ timeout: 12000 });
    assert.equal(await page.locator(".row").count(), 7);
    assert(
      await page.evaluate(
        () => document.documentElement.scrollWidth <= innerWidth,
      ),
    );
  }
  await a.selectOption("#study", "planner");
  assert.equal(await a.locator(".row").count(), 5);
  assert.equal(await b.locator("#study").inputValue(), "retention");
  await a.locator("#threshold").press("End");
  assert.match(await a.locator("#trade").innerText(), /1 SQL call · 12 hours/);
  await b.reload();
  await b.locator(".row").first().waitFor();
  await b.route("**/trials.json", (route) => route.abort());
  await b.reload();
  await b.getByText(/Trial data unavailable/).waitFor();
  for (const page of [a,b]) {
    await page.goto(new URL("lab.html",url).href);
    await page.locator(".metric").first().waitFor({timeout:12000});
    await page.selectOption("#case","WARM");
    assert.match(await page.locator("#result").innerText(),/EXACT\s+0/);
    for (const name of ["Controller","Models","Prefetch","Cluster"]) {
      await page.getByRole("button",{name}).click();
      await page.waitForFunction(key => document.querySelector('button[aria-pressed=true]')?.textContent === key,name);
      assert(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),name);
    }
    await page.selectOption("#nodes","2");
    await page.locator("summary").click();
    await page.reload();
    await page.locator("#nodes").waitFor();
  }
  console.log(
    "Passed isolated desktop, mobile, refresh, planning and failure checks",
    url,
  );
} finally {
  await browser.close();
  app.close();
}
