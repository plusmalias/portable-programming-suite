import test from "node:test";
import assert from "node:assert/strict";
import { EditorState } from "@codemirror/state";
import { StreamLanguage } from "@codemirror/language";
import { languageFor, detectIndent } from "../src/languages.js";

test("every supported file type loads", () => {
  for (const f of ["a.js", "a.tsx", "a.py", "application.fam", "a.html", "a.css", "a.json", "a.md", "A.java", "a.go", "a.rs", "a.php", "a.sql", "a.xml", "a.yml", "a.c", "a.kt", "a.sh", "a.toml", "Dockerfile", "a.swift", "a.rb", "build.gradle"]) {
    const ext = languageFor(f, StreamLanguage);
    assert.notDeepEqual(ext, [], f);
    EditorState.create({ doc: "x", extensions: [ext] });
  }
});

test("odd names are plain text", () => {
  for (const f of ["README", "a.constructor", "a.__proto__", "x.unknown", ".gitignore"]) assert.deepEqual(languageFor(f, StreamLanguage), [], f);
});

test("indentation follows the file", () => {
  assert.equal(detectIndent("a.py", "if x:\n  y\n  z\n"), "  ");
  assert.equal(detectIndent("a.c", "int f() {\n\treturn 1;\n}\n"), "\t");
  assert.equal(detectIndent("a.js", "a(\n    b,\n        c)\n"), "    ");
  assert.equal(detectIndent("a.py", ""), "    ");
  assert.equal(detectIndent("a.json", ""), "  ");
  assert.equal(detectIndent("Makefile", ""), "\t");
});
