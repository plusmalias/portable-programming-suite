import { cpp } from "@codemirror/lang-cpp";
import { css } from "@codemirror/lang-css";
import { go } from "@codemirror/lang-go";
import { html } from "@codemirror/lang-html";
import { java } from "@codemirror/lang-java";
import { javascript } from "@codemirror/lang-javascript";
import { json } from "@codemirror/lang-json";
import { markdown } from "@codemirror/lang-markdown";
import { php } from "@codemirror/lang-php";
import { python } from "@codemirror/lang-python";
import { rust } from "@codemirror/lang-rust";
import { sql } from "@codemirror/lang-sql";
import { xml } from "@codemirror/lang-xml";
import { yaml } from "@codemirror/lang-yaml";
import { kotlin, csharp, dart } from "@codemirror/legacy-modes/mode/clike";
import { dockerFile } from "@codemirror/legacy-modes/mode/dockerfile";
import { groovy } from "@codemirror/legacy-modes/mode/groovy";
import { properties } from "@codemirror/legacy-modes/mode/properties";
import { ruby } from "@codemirror/legacy-modes/mode/ruby";
import { shell } from "@codemirror/legacy-modes/mode/shell";
import { swift } from "@codemirror/legacy-modes/mode/swift";
import { toml } from "@codemirror/legacy-modes/mode/toml";

const modern = {
  js: () => javascript({ jsx: true }), mjs: () => javascript(), cjs: () => javascript(), jsx: () => javascript({ jsx: true }),
  ts: () => javascript({ typescript: true }), tsx: () => javascript({ typescript: true, jsx: true }),
  py: python, fam: python, html, htm: html, vue: html, svelte: html, css, scss: css, json, md: markdown, java, go, rs: rust, php, sql, xml, svg: xml, yml: yaml, yaml,
  c: cpp, h: cpp, cc: cpp, cpp, hpp: cpp, ino: cpp,
};
const legacy = { kt: kotlin, kts: kotlin, cs: csharp, dart, gradle: groovy, groovy, rb: ruby, sh: shell, bash: shell, swift, toml, properties, ini: properties, env: properties };

/** Highlighting for a file name. Unknown kinds are plain text. */
export function languageFor(path, StreamLanguage) {
  const name = path.split("/").pop().toLowerCase();
  if (name === "dockerfile") return StreamLanguage.define(dockerFile);
  const ext = name.includes(".") ? name.split(".").pop() : "";
  if (Object.hasOwn(modern, ext)) return modern[ext]();
  if (Object.hasOwn(legacy, ext)) return StreamLanguage.define(legacy[ext]);
  return [];
}

/** Follows the file's own indentation. New files get the usual one for their kind. */
export function detectIndent(path, text) {
  let tabs = 0; const widths = {};
  for (const line of text.split("\n", 400)) {
    if (line.startsWith("\t")) tabs++;
    else { const n = line.match(/^ +(?=\S)/)?.[0].length; if (n >= 2 && n <= 8) widths[n] = (widths[n] || 0) + 1; }
  }
  const spaces = Object.keys(widths).map(Number);
  if (tabs > Object.values(widths).reduce((a, b) => a + b, 0)) return "\t";
  if (spaces.length) return " ".repeat(Math.min(...spaces) <= 2 ? 2 : Math.min(...spaces));
  const ext = path.split(".").pop().toLowerCase();
  if (["go"].includes(ext) || /makefile$/i.test(path)) return "\t";
  return " ".repeat(["js", "jsx", "ts", "tsx", "json", "html", "css", "yml", "yaml", "vue", "svelte"].includes(ext) ? 2 : 4);
}
