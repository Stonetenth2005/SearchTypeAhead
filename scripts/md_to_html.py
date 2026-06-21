#!/usr/bin/env python3
"""Render a Markdown file to a self-contained, print-styled HTML file.

Images are inlined as base64 data URIs so the HTML (and the resulting PDF) is
fully portable. Used to produce REPORT.pdf via headless Chrome.
"""
import base64
import mimetypes
import os
import re
import sys

import markdown

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)

CSS = """
@page { size: A4; margin: 16mm 14mm; }
* { box-sizing: border-box; }
body { font: 11pt/1.5 "Segoe UI", Arial, sans-serif; color: #1a1a1a; max-width: 100%; }
h1 { font-size: 22pt; color: #1f4e79; border-bottom: 3px solid #1f4e79; padding-bottom: 6px; }
h2 { font-size: 15pt; color: #1f4e79; margin-top: 22px; border-bottom: 1px solid #ccc; padding-bottom: 3px; page-break-after: avoid; }
h3 { font-size: 12pt; color: #2a5a8a; margin-top: 16px; page-break-after: avoid; }
p, li { font-size: 11pt; }
a { color: #1f4e79; text-decoration: none; }
code { font-family: Consolas, "Courier New", monospace; background: #f3f4f6; padding: 1px 4px; border-radius: 3px; font-size: 9.5pt; }
pre { background: #0b1222; color: #d6e4ff; padding: 12px; border-radius: 6px; overflow-x: auto; page-break-inside: avoid; }
pre code { background: none; color: inherit; padding: 0; font-size: 7.6pt; line-height: 1.25; white-space: pre; }
table { border-collapse: collapse; width: 100%; margin: 12px 0; font-size: 9.5pt; page-break-inside: avoid; }
th, td { border: 1px solid #cbd5e1; padding: 6px 9px; text-align: left; vertical-align: top; }
th { background: #e8eef6; color: #1f4e79; }
tr:nth-child(even) td { background: #f7f9fc; }
img { max-width: 100%; border: 1px solid #cbd5e1; border-radius: 6px; }
blockquote { border-left: 4px solid #1f4e79; margin: 10px 0; padding: 4px 14px; background: #f4f7fb; color: #333; }
h1 + table img, h2 + table img { max-width: 100%; }
"""


def inline_images(html: str) -> str:
    def repl(m):
        src = m.group(1)
        if src.startswith("data:") or src.startswith("http"):
            return m.group(0)
        path = os.path.normpath(os.path.join(ROOT, src))
        if not os.path.exists(path):
            return m.group(0)
        mime = mimetypes.guess_type(path)[0] or "image/png"
        with open(path, "rb") as f:
            b64 = base64.b64encode(f.read()).decode()
        return m.group(0).replace(src, f"data:{mime};base64,{b64}")

    return re.sub(r'<img[^>]*src="([^"]+)"', repl, html)


def main():
    md_path = sys.argv[1] if len(sys.argv) > 1 else os.path.join(ROOT, "REPORT.md")
    out_path = sys.argv[2] if len(sys.argv) > 2 else os.path.join(ROOT, "REPORT.html")

    with open(md_path, encoding="utf-8") as f:
        text = f.read()

    body = markdown.markdown(text, extensions=["tables", "fenced_code", "toc", "sane_lists"])
    body = inline_images(body)

    html = f"<!doctype html><html><head><meta charset='utf-8'><style>{CSS}</style></head><body>{body}</body></html>"
    with open(out_path, "w", encoding="utf-8") as f:
        f.write(html)
    print("Wrote", out_path)


if __name__ == "__main__":
    main()
