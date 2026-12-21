import test from "node:test";
import assert from "node:assert/strict";
import { themeSpec, buildTheme, makeState, lineAnchor } from "../src/editor.js";

test("dark and light search panel themes style inputs, buttons, checkboxes and close target", () => {
  const dark = themeSpec({ dark: true, size: 16 });
  const light = themeSpec({ dark: false, size: 13 });

  assert.equal(dark["&"].fontSize, "16px");
  assert.equal(light["&"].fontSize, "13px");
  assert.equal(dark[".cm-panels"].backgroundColor, "#1f2a25");
  assert.equal(light[".cm-panels"].backgroundColor, "#e3ebe7");

  // Focus border matches Material primary token without WebView's orange default outline.
  assert.equal(dark[".cm-panel .cm-textfield"].outline, "none");
  assert.equal(dark[".cm-panel .cm-textfield:focus"].borderColor, "#5fe0a8");
  assert.equal(dark[".cm-panel .cm-textfield:focus"].outline, "none");
  assert.equal(light[".cm-panel .cm-textfield:focus"].borderColor, "#0b6b49");
  assert.equal(light[".cm-panel .cm-textfield:focus"].outline, "none");

  // Overrides CodeMirror's default linear-gradient button fill.
  assert.equal(dark[".cm-panel .cm-button"].backgroundImage, "none");
  assert.equal(light[".cm-panel .cm-button"].backgroundImage, "none");
  assert.equal(dark[".cm-panel .cm-button"].minHeight, "36px");

  // Checkboxes align inline with labels instead of inheriting 36px input min-height.
  assert.equal(dark[".cm-panel.cm-search label"].display, "inline-flex");
  assert.equal(dark[".cm-panel.cm-search input[type=\"checkbox\"]"].accentColor, "#5fe0a8");
  assert.equal(light[".cm-panel.cm-search input[type=\"checkbox\"]"].accentColor, "#0b6b49");
  assert.equal(dark[".cm-panel.cm-search input[type=\"checkbox\"]"].width, "18px");
  assert.equal(dark[".cm-panel.cm-search input[type=\"checkbox\"]"].minHeight, "18px");

  // 36x36px accessible close button with explicit high-contrast foreground in both themes.
  const darkClose = dark[".cm-panel.cm-search button[name=\"close\"]"];
  const lightClose = light[".cm-panel.cm-search button[name=\"close\"]"];
  assert.equal(darkClose.width, "36px");
  assert.equal(darkClose.height, "36px");
  assert.equal(darkClose.color, "#e6ede9");
  assert.equal(lightClose.width, "36px");
  assert.equal(lightClose.height, "36px");
  assert.equal(lightClose.color, "#17201b");
});

test("editor state builds cleanly with dark/light themes and computes clamped line anchors", () => {
  const sDark = makeState("src/app.py", "one\ntwo\nthree\n", { dark: true, size: 15 });
  const sLight = makeState("src/app.kt", "fun main() {}\n", { dark: false, size: 12 });
  assert.equal(sDark.doc.lines, 4);
  assert.equal(sLight.doc.lines, 2);
  assert.equal(buildTheme({ dark: true, size: 14 }).length, 2);
  assert.equal(buildTheme({ dark: false, size: 14 }).length, 2);

  assert.equal(lineAnchor(sDark, 0), null);
  assert.equal(lineAnchor(sDark, -3), null);
  assert.equal(lineAnchor(sDark, 1), 0);
  assert.equal(lineAnchor(sDark, 2), 4);
  assert.equal(lineAnchor(sDark, 999), sDark.doc.line(4).from);
});
