// Run from the repository root with Python Markdown installed.
import { chromium } from "playwright";
import { execFileSync } from "node:child_process";
const html = execFileSync(
  process.env.PYTHON || "python",
  ["-m", "markdown", "-x", "tables", "docs/REPORT.md"],
  { encoding: "utf8" },
);
const browser = await chromium.launch({ channel: process.env.CHROME });
try {
  const page = await browser.newPage();
  await page.setContent(`<!doctype html><title>CHRONOS AI | Technical report</title><style>
 body {font: 11pt/1.48 Georgia,serif;color:#132338;margin:0}
 h1,h2,th{font-family:Arial,sans-serif;color:#123957}
 h1{font-size:26pt;line-height:1.1;border-top:6px solid #168e87;padding-top:18px}
 h2{font-size:14pt;break-after:avoid;margin:18px 0 4px}
 p{orphans:3;widows:3;margin:6px 0 11px}
 h1+p{font:10pt Arial;color:#17685e}
 table{width:100%;break-inside:avoid;border-collapse:collapse;font:10pt/1.4 Arial;margin:15px 0}
 tr:nth-child(odd){background:#edf5f6}td,th{padding:6px;text-align:right;border-bottom:1px solid #bad1d5}
 td:first-child,th:first-child{text-align:left}
 a{color:#116b70}
 </style>${html}`);
  await page.pdf({
    path: "docs/REPORT.pdf",
    format: "A4",
    printBackground: true,
    displayHeaderFooter: true,
    headerTemplate: "<span></span>",
    footerTemplate:
      '<div style="margin:auto;width:82%;color:#315064;font:9px Arial">CHRONOS AI　 /　 SYSTEMS RESEARCH <span style="float:right" class="pageNumber"></span></div>',
    margin: { top: "18mm", bottom: "20mm", left: "19mm", right: "19mm" },
  });
} finally {
  await browser.close();
}
